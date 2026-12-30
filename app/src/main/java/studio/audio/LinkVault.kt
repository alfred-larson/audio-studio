package studio.audio

import android.content.Context
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class RemoteAudio(
    val uri: Uri,
    val privateSource: Boolean = false,
    val authorization: AudioAuthorization? = null
)

/** One atomic, encrypted URL map per installation. A playlist with thousands
 * of entries still takes a single Keystore write. No URL is sent to FFmpeg. */
internal class LinkVault(context: Context) {
    private val store = AtomicFile(File(context.noBackupFilesDir, "stream-links.v1"))
    private val mutex = Mutex()

    private fun key(create: Boolean): SecretKey {
        val ks = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        check(create)
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).run {
            init(spec)
            generateKey()
        }
    }

    private fun read(): JSONObject {
        val bytes = try {
            store.readFully()
        } catch (_: FileNotFoundException) {
            return JSONObject()
        }
        check(bytes.size >= IV_SIZE + 16)
        val cipher = Cipher.getInstance(MODE)
        cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, bytes, 0, IV_SIZE))
        return JSONObject(cipher.doFinal(bytes, IV_SIZE, bytes.size - IV_SIZE).toString(Charsets.UTF_8))
    }

    private fun write(links: JSONObject) {
        if (links.length() == 0) {
            store.delete()
            return
        }
        val cipher = Cipher.getInstance(MODE)
        cipher.init(Cipher.ENCRYPT_MODE, key(true))
        val data = cipher.doFinal(links.toString().toByteArray())
        val iv = cipher.iv
        check(iv.size == IV_SIZE)
        val out = store.startWrite()
        try {
            out.write(iv)
            out.write(data)
            store.finishWrite(out)
        } catch (error: Throwable) {
            store.failWrite(out)
            throw error
        }
    }

    private suspend fun <T> access(block: (JSONObject) -> T): T = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                block(read())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error(appText(R.string.ui_couldnt_access_saved_links_on_this_device))
            }
        }
    }

    suspend fun put(entries: List<StreamEntry>, feed: PlaylistFeed? = null) = access { links ->
        if (feed != null) links.put(feed.key, feed.address.toString())
        for (entry in entries) links.put(entry.track.uri, entry.url.toString())
        write(links)
    }

    suspend fun playlist(key: String): PlaylistFeed? = access { links ->
        if (feedKey(key) == null) null else playlistLink(links.optString(key))
            ?.let(PlaylistFeed::create)?.takeIf { it.key == key }
    }

    suspend fun forget(id: String) {
        if (!id.startsWith(LINK_REF) && feedKey(id) == null) return
        access { links -> if (links.remove(id) != null) write(links) }
    }

    suspend fun searchAccounts(): List<SearchAccess> = access { links ->
        buildList {
            links.optJSONObject(SERVER)?.let {
                add(SearchAccess(ServerAccess.fromVault(it), it.optBoolean("inSearch")))
            }
            links.optJSONObject(JELLY)?.let {
                add(SearchAccess(JellyServer.fromVault(it, BuildConfig.VERSION_NAME), it.optBoolean("inSearch")))
            }
        }
    }

    suspend fun searchSettings(current: List<SearchAccess>, enabled: Set<ServerKind>) = access { links ->
        for (source in current) {
            val name = if (source.kind == ServerKind.JELLY) JELLY else SERVER
            val stored = links.getJSONObject(name)
            val expected = source.target.forVault()
            // Never opt a new account in from an earlier settings dialog.
            for (field in expected.keys()) check(stored.getString(field) == expected.getString(field))
            stored.put("inSearch", source.kind in enabled)
        }
        write(links)
    }

    suspend fun connection(): ServerAccess? = access { links ->
        links.optJSONObject(SERVER)?.let(ServerAccess::fromVault)
    }

    suspend fun saveConnection(connection: ServerAccess?) = access { links ->
        if (connection == null) links.remove(SERVER) else links.put(SERVER, connection.forVault())
        write(links)
    }

    suspend fun jellyfin(): JellyServer? = access { links ->
        links.optJSONObject(JELLY)?.let { JellyServer.fromVault(it, BuildConfig.VERSION_NAME) }
    }

    suspend fun saveJellyfin(connection: JellyServer?) = access { links ->
        if (connection == null) links.remove(JELLY) else links.put(JELLY, connection.forVault())
        write(links)
    }

    suspend fun web(): WebFolders? = access { links ->
        links.optJSONObject(WEB)?.let(WebFolders::fromVault)
    }

    suspend fun saveWeb(folder: WebFolders?) = access { links ->
        if (folder == null) links.remove(WEB) else links.put(WEB, folder.forVault())
        write(links)
    }

    suspend fun resolve(track: LibraryTrack): RemoteAudio {
        if (track.uri.startsWith(JELLY_REF)) {
            val (url, authorization) = requireNotNull(jellyfin()?.stream(track.uri)) {
                appText(R.string.ui_connect_your_jellyfin_account_in_search)
            }
            return RemoteAudio(Uri.parse(url.toString()), privateSource = true, authorization)
        }
        if (track.uri.startsWith(DAV_REF)) {
            val (url, authorization) = requireNotNull(web()?.stream(track.uri)) {
                appText(R.string.ui_connect_your_webdav_folder_in_search)
            }
            return RemoteAudio(Uri.parse(url.toString()), privateSource = true, authorization)
        }
        val url = when {
            track.uri.startsWith(LINK_REF) -> access { links -> audioLink(links.optString(track.uri)) }
            track.uri.startsWith(ARCHIVE_REF) -> ArchiveIndex.streamUrl(track.uri)
            track.uri.startsWith(SERVER_REF) -> requireNotNull(connection()?.streamUrl(track.uri)) {
                appText(R.string.ui_connect_your_server_in_search)
            }
            else -> null
        }
        requireNotNull(url) { appText(R.string.ui_link_unavailable_add_the_track_again) }
        return RemoteAudio(Uri.parse(url.toString()), privateSource = track.uri.startsWith(SERVER_REF))
    }

    private companion object {
        const val JELLY = "jellyfin"
        const val WEB = "webdav"
        const val SERVER = "open-subsonic"
        const val PROVIDER = "AndroidKeyStore"
        const val ALIAS = "studio.audio.stream-links.v1"
        const val MODE = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
    }
}
