package studio.audio

import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.StringReader
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale
import javax.xml.parsers.SAXParserFactory

internal class WebFolder(val segment: String, val title: String)

internal class WebPage(
    val path: List<String>,
    val folders: List<WebFolder>,
    val tracks: List<LibraryTrack>
) {
    fun filter(query: String): WebPage {
        val term = searchKey(query)
        if (query.isBlank()) return this
        val matching = folders.filter {
            if (term.isBlank()) query.trim() in it.title else term in searchKey(it.title)
        }
        return WebPage(path, matching, tracks.matches(query))
    }
}

/** Read-only WebDAV access to a folder explicitly provided by its owner.
 * The address and application password are written only to the local vault. */
internal class WebFolders private constructor(
    private val root: HttpUrl,
    val user: String,
    private val password: String
) {
    companion object {
        const val MAX_XML = 6 * 1024 * 1024

        private val requestBody = """<?xml version="1.0" encoding="utf-8"?>
            <d:propfind xmlns:d="DAV:"><d:prop>
            <d:displayname/><d:resourcetype/><d:getcontenttype/>
            </d:prop></d:propfind>""".trimIndent()
            .toRequestBody("application/xml; charset=utf-8".toMediaType())

        private fun segment(value: String) = value.isNotBlank() && value.length <= 768 &&
            value != "." && value != ".." && value.none { it.isISOControl() || it == '/' || it == '\\' }

        private fun encode(data: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(data)
        private fun normalized(url: HttpUrl) = url.pathSegments.dropLastWhile { it.isEmpty() }

        private fun validUrl(url: HttpUrl) = url.isHttps && url.username.isEmpty() &&
            url.password.isEmpty() && url.query == null && url.fragment == null &&
            normalized(url).all(::segment)

        fun connect(address: String, login: String, key: String): WebFolders {
            val text = address.trim()
            val name = login.trim()
            require(text.length in 9..4096 && text.startsWith("https://", true) &&
                text.none { it.isISOControl() || it == '\\' }) { localText("Нужна HTTPS-ссылка на папку WebDAV", "Enter an HTTPS link to a WebDAV folder", "Введіть HTTPS-посилання на папку WebDAV") }
            val url = text.toHttpUrlOrNull()
            require(url != null && validUrl(url)) { localText("Проверьте адрес папки WebDAV. Логин и пароль вводятся отдельно", "Check the WebDAV folder address. Enter your username and password separately", "Перевірте адресу папки WebDAV. Введіть ім’я користувача й пароль окремо") }
            require(name.length <= 255 && name.none { it.isISOControl() || it == ':' } &&
                key.length <= 2048 && key.none { it.isISOControl() } && name.isBlank() == key.isEmpty()) {
                localText("Укажите логин и пароль приложения или оставьте оба поля пустыми", "Enter your username and app password or leave both blank", "Введіть ім’я користувача й пароль застосунку або залиште обидва поля порожніми")
            }
            val folder = if (url.encodedPath.endsWith('/')) url else url.newBuilder().addPathSegment("").build()
            return WebFolders(folder, name, key)
        }

        fun fromVault(json: JSONObject) = connect(json.getString("base"), json.getString("user"), json.getString("key"))
    }

    val host get() = root.host
    val address get() = root.toString()
    private val grant = if (user.isEmpty()) null else Credentials.basic(user, password, Charsets.UTF_8)
    private val prefix = DAV_REF + encode(MessageDigest.getInstance("SHA-256")
        .digest("$root\n$user".toByteArray())).take(26) + "/"

    fun forVault() = JSONObject().put("base", address).put("user", user).put("key", password)

    private fun child(path: List<String>, folder: Boolean): HttpUrl {
        require(path.size <= 96 && path.all(::segment))
        val builder = root.newBuilder()
        path.forEach { builder.addPathSegment(it) }
        if (folder && path.isNotEmpty()) builder.addPathSegment("")
        return builder.build().also { require(it.toString().length <= 8192) }
    }

    fun request(path: List<String>): Request {
        val url = child(path, true)
        return Request.Builder().url(url).method("PROPFIND", requestBody)
            .header("Depth", "1").header("Accept", "application/xml, text/xml")
            .tag(AudioAuthorization::class.java, grant?.let { AudioAuthorization(url, it) })
            .build()
    }

    fun stream(id: String): Pair<HttpUrl, AudioAuthorization?>? = runCatching {
        require(id.startsWith(prefix) && id.length <= 8192)
        val token = id.removePrefix(prefix)
        val relative = Base64.getUrlDecoder().decode(token).toString(Charsets.UTF_8)
        require(encode(relative.toByteArray()) == token)
        val path = relative.split('/')
        require(path.isNotEmpty() && path.last().substringAfterLast('.', "").lowercase(Locale.ROOT) in audioExtensions)
        val url = child(path, false)
        url to grant?.let { AudioAuthorization(url, it) }
    }.getOrNull()

    fun page(path: List<String>, xml: String): WebPage {
        val base = child(path, true)
        val parent = normalized(base)
        val directories = linkedMapOf<String, WebFolder>()
        val songs = linkedMapOf<String, LibraryTrack>()
        WebDavXml.read(xml) { href, display, folder, type ->
            if (href.length !in 1..8192 || href.any { it == '\\' || it.isISOControl() }) return@read
            val url = base.resolve(href) ?: return@read
            if (url.host != base.host || url.port != base.port || !validUrl(url)) return@read
            val parts = normalized(url)
            // Exclude the collection itself, deeper descendants and sibling folders.
            if (parts.size != parent.size + 1 || !parts.subList(0, parent.size).equals(parent)) return@read
            val leaf = parts.last()
            if (leaf.startsWith('.')) return@read
            val title = display.mediaLabel(150).ifEmpty { leaf.mediaLabel(150) }
            if (title.isBlank()) return@read
            if (folder) {
                directories.putIfAbsent(leaf, WebFolder(leaf, title))
            } else {
                val extension = leaf.substringAfterLast('.', "").lowercase(Locale.ROOT)
                if (extension !in audioExtensions || url.encodedPath.endsWith('/') ||
                    type.startsWith("image/", true) || type.startsWith("text/", true)) return@read
                val relative = (path + leaf).joinToString("/")
                val id = prefix + encode(relative.toByteArray())
                if (id.length > 8192) return@read
                val label = title.withoutAudioExtension().ifBlank { localText("Аудио", "Audio", "Аудіо") }
                songs.putIfAbsent(leaf, LibraryTrack(
                    uri = id, name = "$label.$extension",
                    folder = "WebDAV · $host", album = path.lastOrNull()?.mediaLabel(160).orEmpty()
                ))
            }
        }
        return WebPage(path, directories.values.sortedBy { it.title.lowercase(Locale.ROOT) },
            songs.values.sortedBy { it.title.lowercase(Locale.ROOT) })
    }
}

/** Parse an already size-bounded UTF-8 response. Only properties from a
 * successful DAV:propstat are trusted. Never resolve DTDs or external entities. */
private class WebDavXml(
    private val accept: (href: String, name: String, folder: Boolean, type: String) -> Unit
) : DefaultHandler() {
    companion object {
        private val success = Regex("""HTTP/\d+(?:\.\d+)?\s+2\d\d(?:\s+.*)?""", RegexOption.IGNORE_CASE)

        fun read(xml: String, accept: (String, String, Boolean, String) -> Unit) {
            require(xml.length <= WebFolders.MAX_XML && "<!DOCTYPE" !in xml && "<!ENTITY" !in xml &&
                '\u0000' !in xml) { localText("Не удалось прочитать папку WebDAV", "Couldn’t read this WebDAV folder", "Не вдалося прочитати папку WebDAV") }
            val handler = WebDavXml(accept)
            try {
                val parser = SAXParserFactory.newInstance().apply { isNamespaceAware = true }.newSAXParser()
                val reader = parser.xmlReader
                reader.entityResolver = handler
                reader.contentHandler = handler
                reader.errorHandler = handler
                reader.parse(InputSource(StringReader(xml.removePrefix("\ufeff"))))
            } catch (_: Exception) {
                error(localText("Не удалось прочитать папку WebDAV", "Couldn’t read this WebDAV folder", "Не вдалося прочитати папку WebDAV"))
            }
        }
    }

    private val tags = ArrayList<String>(12)
    private val text = StringBuilder()
    private var href = ""
    private var name = ""
    private var folder = false
    private var type = ""
    private var valid = false
    private var status = ""
    private var propertyName = ""
    private var propertyType = ""
    private var collection = false

    override fun resolveEntity(publicId: String?, systemId: String?): InputSource =
        throw SAXException("External entity")

    override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
        require(tags.size < 48)
        val tag = if (uri == "DAV:") localName else ""
        tags.add(tag)
        text.clear()
        if (tags.size == 1) require(tag == "multistatus")
        if (tags.size == 2 && tag == "response") {
            href = ""
            name = ""
            type = ""
            folder = false
            valid = false
        } else if (tags.size == 3 && tag == "propstat") {
            status = ""
            propertyName = ""
            propertyType = ""
            collection = false
        } else if (tags.size == 6 && tag == "collection" && tags[4] == "resourcetype" && tags[3] == "prop") {
            collection = true
        }
    }

    override fun characters(ch: CharArray, start: Int, length: Int) {
        require(text.length + length <= 16384)
        text.append(ch, start, length)
    }

    override fun endElement(uri: String, localName: String, qName: String) {
        val tag = tags.last()
        if (tags.size >= 2 && tags[1] == "response") {
            when {
                tags.size == 3 && tag == "href" -> href = text.trim().toString()
                tags.size == 4 && tags[2] == "propstat" && tag == "status" -> status = text.trim().toString()
                tags.size == 5 && tags[2] == "propstat" && tags[3] == "prop" -> when (tag) {
                    "displayname" -> propertyName = text.trim().toString()
                    "getcontenttype" -> propertyType = text.trim().toString()
                }
                tags.size == 3 && tag == "propstat" && success.matches(status) -> {
                    valid = true
                    if (propertyName.isNotBlank()) name = propertyName
                    if (propertyType.isNotBlank()) type = propertyType
                    if (collection) folder = true
                }
                tags.size == 2 && valid && href.isNotBlank() -> accept(href, name, folder, type)
            }
        }
        text.clear()
        tags.removeAt(tags.lastIndex)
    }
}
