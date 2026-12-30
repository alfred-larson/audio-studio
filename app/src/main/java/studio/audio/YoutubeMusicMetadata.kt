package studio.audio

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal class DiscoveryHttpError(val code: Int, val retrySeconds: Long? = null) : IOException("YouTube Music HTTP $code")

/** Public catalog metadata only. No account, cookies, audio, recommendations history or file paths. */
internal class YoutubeMusicMetadata(
    private val http: OkHttpClient = OkHttpClient.Builder().connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(9, TimeUnit.SECONDS).callTimeout(13,TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()
) {
    private val type = "application/json; charset=utf-8".toMediaType()
    private val configPath = "watchEndpoint/watchEndpointMusicSupportedConfigs/watchEndpointMusicConfig/musicVideoType"
    private val cardFields = "musicCardShelfRenderer(title/runs/text,subtitle/runs/text,onTap(watchEndpoint/videoId,$configPath))"
    private val itemFields = "musicResponsiveListItemRenderer(playlistItemData/videoId,flexColumns/musicResponsiveListItemFlexColumnRenderer/text/runs/text,navigationEndpoint(watchEndpoint/videoId,$configPath))"
    private val searchFields = "contents/tabbedSearchResultsRenderer/tabs/tabRenderer/content/sectionListRenderer/contents($cardFields,itemSectionRenderer/contents/$itemFields,musicShelfRenderer/contents/$itemFields)"
    private val nextFields = "contents/singleColumnMusicWatchNextResultsRenderer/tabbedRenderer/watchNextTabbedResultsRenderer/tabs/tabRenderer/content/musicQueueRenderer/content/playlistPanelRenderer/contents/playlistPanelVideoRenderer(videoId,title/runs/text,shortBylineText/runs/text,lengthText/runs/text,navigationEndpoint/$configPath)"

    internal suspend fun call(
        path: String, data: JSONObject, fields: String, continuation: String? = null, watchInfo: Boolean = false
    ): JSONObject {
        require(path == "search" || path == "next")
        val site = if (watchInfo) "https://www.youtube.com" else "https://music.youtube.com"
        val client = JSONObject().put("clientName", if (watchInfo) "WEB" else "WEB_REMIX")
            .put("clientVersion", if (watchInfo) "2.20261213.01.00" else "1.20261213.16.00").put("hl","en")
        data.put("context",JSONObject().put("client",client))
        val url = "$site/youtubei/v1/$path?prettyPrint=false&fields=$fields".toHttpUrl().newBuilder()
        if (continuation != null) {
            // YouTube already escapes base64 padding in continuation values.
            url.addEncodedQueryParameter("continuation", continuation)
        }
        val request = Request.Builder().url(url.build())
            .header("User-Agent","Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Mobile Safari/537.36")
            .header("Origin",site).header("Referer","$site/").header("Accept-Language","en-US,en;q=0.9")
            .post(data.toString().toRequestBody(type)).build()
        return suspendCancellableCoroutine { continuation ->
            val call=http.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) { continuation.resumeWithException(e) }
                override fun onResponse(call: Call, response: Response) {
                    val parsed=try {
                        response.use {
                            if (!it.isSuccessful) throw DiscoveryHttpError(it.code, it.header("Retry-After")?.toLongOrNull())
                            val body=it.body ?: throw IOException("Empty response")
                            if(body.source().request(512*1024L+1)) throw IOException("Metadata too large")
                            JSONObject(body.string())
                        }
                    } catch(e:Exception) {
                        continuation.resumeWithException(e)
                        return
                    }
                    continuation.resume(parsed)
                }
            })
        }
    }

    suspend fun find(song:TasteSong): TasteSong? {
        if(song.id.matches(discoveryVideoId))return song
        if(!song.canQuery)return null
        return matchingVideo(song, lookup(song.query))
    }

    internal suspend fun lookup(query: String): List<TasteSong> {
        require(query.isNotBlank() && query.length <= 204 && !query.any(Char::isISOControl))
        val response = call("search", JSONObject().put("query", query), searchFields)
        if (!response.has("contents")) throw IOException(localText("Нет данных поиска", "No search data", "Немає даних пошуку"))
        return discoverySearch(response)
    }

    suspend fun related(video:String): List<TasteSong> {
        require(video.matches(discoveryVideoId))
        val request=JSONObject().put("videoId",video).put("playlistId","RDAMVM$video").put("isAudioOnly",true)
        val json = call("next", request, nextFields)
        if (!json.has("contents")) throw IOException(localText("Нет данных о похожих треках", "No related track data", "Немає даних про схожі треки"))
        return discoveryQueue(json).filter { it.id != video && it.asCandidate }
    }

    fun close() {
        http.dispatcher.executorService.shutdown()
        http.connectionPool.evictAll()
    }
}

internal fun JSONObject?.obj(vararg keys:String): JSONObject? {
    var o=this
    for(k in keys)o=o?.optJSONObject(k)
    return o
}
internal inline fun JSONArray?.objects(fn:(JSONObject)->Unit) {
    if(this!=null)for(i in 0 until length())optJSONObject(i)?.let(fn)
}
private fun JSONObject.parts(key:String):List<String> = buildList {
    optJSONObject(key)?.optJSONArray("runs").objects { row ->
        val s=row.optString("text","").trim()
        if(s.isNotEmpty() && s!="•")add(s)
    }
}
private fun JSONObject?.official() = obj("watchEndpoint","watchEndpointMusicSupportedConfigs","watchEndpointMusicConfig")
    ?.optString("musicVideoType")=="MUSIC_VIDEO_TYPE_ATV"

internal fun clockValue(text:String):Int {
    val p=text.split(':')
    if(p.size !in 2..3)return 0
    var sec=0
    for(n in p) sec=sec*60+(n.toIntOrNull()?.takeIf{it in 0..99} ?:return 0)
    return sec
}

internal fun discoverySearch(json:JSONObject):List<TasteSong> {
    val songs= arrayListOf<TasteSong>()
    fun extract(row:JSONObject) {
        val card=row.optJSONObject("musicCardShelfRenderer")
        val item=card ?: row.optJSONObject("musicResponsiveListItemRenderer") ?:return
        val nav=item.optJSONObject(if(card!=null)"onTap" else "navigationEndpoint")
        val id=nav.obj("watchEndpoint")?.optString("videoId","")?.takeIf{it.isNotBlank()}
            ?:item.obj("playlistItemData")?.optString("videoId","") ?:return
        if(!id.matches(discoveryVideoId))return
        val columns= arrayListOf<List<String>>()
        if(card!=null) {
            columns.add(card.parts("title"))
            columns.add(card.parts("subtitle"))
        }else item.optJSONArray("flexColumns").objects { c ->
            c.optJSONObject("musicResponsiveListItemFlexColumnRenderer")?.let { columns.add(it.parts("text")) }
        }
        val text=columns.firstOrNull()?.joinToString(" ").orEmpty()
        val info=columns.drop(1).flatten()
        val artist=info.firstOrNull{ it!="Song" && it!="Video" && it!="Single" }.orEmpty()
        val len=info.maxOfOrNull(::clockValue)?:0
        songs.add(youtubeMusicSong(artist,text,len,id,nav.official() || info.firstOrNull()=="Song"))
    }
    json.obj("contents","tabbedSearchResultsRenderer")?.optJSONArray("tabs").objects { tab ->
        tab.obj("tabRenderer","content","sectionListRenderer")?.optJSONArray("contents").objects { s ->
            extract(s)
            for(name in listOf("itemSectionRenderer","musicShelfRenderer"))s.obj(name)?.optJSONArray("contents").objects { extract(it) }
        }
    }
    return songs.distinctBy{it.id}
}

internal fun discoveryQueue(json:JSONObject):List<TasteSong> = buildList {
    val tabs=json.obj("contents","singleColumnMusicWatchNextResultsRenderer","tabbedRenderer","watchNextTabbedResultsRenderer")?.optJSONArray("tabs")
    tabs.objects { tab ->
        val rows=tab.obj("tabRenderer","content","musicQueueRenderer","content","playlistPanelRenderer")?.optJSONArray("contents")
        rows.objects { row ->
            val v=row.optJSONObject("playlistPanelVideoRenderer") ?:return@objects
            val id=v.optString("videoId","")
            if(id.matches(discoveryVideoId)) add(youtubeMusicSong(
                v.parts("shortBylineText").firstOrNull().orEmpty(),v.parts("title").joinToString(" "),
                clockValue(v.parts("lengthText").firstOrNull().orEmpty()),id,v.obj("navigationEndpoint").official()))
        }
    }
}.distinctBy{it.id}
