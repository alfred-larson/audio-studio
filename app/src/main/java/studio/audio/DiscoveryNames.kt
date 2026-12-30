package studio.audio

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

private val mediaExt = Regex("""(?i)\.(?:mp3|wav|m4a|opus|flac|aac|ogg|oga|mp4|webm|mka|aiff?|wma)$""")
private val marks = Regex("""\p{Mn}+""")
private val gaps = Regex("""[^\p{L}\p{N}]+""")
private val space = Regex("""\s+""")
private val separator = Regex("""\s+[-‐‑–—−~|]\s+""")
private val labels = Regex("""(?i)\s*[(\[]\s*(?:(?:www\.)?[\w.-]+\.(?:mn|ru|net|com|org|io)|(?:offici[ae]l\s*)?(?:music\s*)?(?:audio|video|visuali[sz]er|animated music video|lyric[s]?(?: and translation| video)?|HD|HQ|4K|vocals|instrumental version|explicit|remastered|remaster|\d+\s*kbps|prod\.? |feat\.? |ft\.? )[^)\]]*)[)\]]""")
private val exports = Regex("""(?i)(?:\s+[-–—]\s+edite\d?d(?:\s*\(\d+\))?|\s+\(\d{1,2}\)|\s*\[[A-Za-z0-9_-]{11}])$""")
private val collab = Regex("""(?i)\s+(?:ft\.?|feat\.?|featuring|x|&|with|w/)\s+""")
private val ordinal = Regex("""(?i)^(?:\d{1,3}[.)]\s+|s\d{1,2}\s*e\d{1,3}\s+|\d{1,2}\s+-\s+(?=.*\s+-\s+))""")
private val guest = Regex("""(?i)\s*\(w/?\s+[^()]+\)$""")
private val trailingTags = Regex("""(?:\s+#[^\s#]{2,}){2,}\s*$""")
private val releaseBanner = Regex("""(?i)\s+out now (?:on|in) (?:spotify|soundcloud|all platforms)[!.\s]*$""")
private val videoVariant = Regex("""(?i)\s*[(\[][^\])]{0,80}(?:edit|version|flip|versus|\bvs\.?|rework)[^\])]*[)\]]""")
private val dangerousInput = Regex("""(?i)(?:[\p{Cc}]|://|(?:https?|content|file|ftp):|(?:^|[\s?&])(?:token|access_token|key|auth|userid|signature)=|\\\\)""")
private val topic = Regex("""(?i)\s+[-–—]\s+topic$""")
private val badSource = Regex("""(?i)(?:[\\/@#?=]|(?:https?|content|file|ftp):|(?:^|\s)(?:voice|voice note|recording|recorder|memo|voicemail|call recording|диктофон|запись|разговор|аудиозапись|запись звонка|screenrec|audiostudio|whatsapp|telegram|unknown artist|неизвестный исполнитель|ringtone|ptt|untitled|export|mixdown|aud-\d+)(?:\s|$)|\d{7,})""", RegexOption.IGNORE_CASE)
private val altMix = Regex("""(?i)(?:\s*[-–—(\[]\s*(?:slowed|speed ?up|sped ?up|nightcore|bass boosted|8d audio|reverb|loop|pitched|original mix|radio edit|radio version|album version|single version)\b.*$|\s+(?:nightcorebot|sped up|slowed)(?:\s+.*)?$)""")
private val soundtrack = Regex("""(?i)\s*[(\[][^\])]{0,80}(?:soundtrack|\bost\b|remix|cover|\bmix\b|remaster|кавер|radio (?:version|edit))[^\])]*[)\]]""", RegexOption.IGNORE_CASE)
private val noMusic = Regex("""(?i)(?:^|[^\p{L}\d])(?:reaction|reacts? to|type beat|tutorial|how to|karaoke|interview|podcast|review|explained|tier list|walkthrough|gameplay|full album|full playlist|extended loop|tracklist|compilation|full showcase|unnerfed|meme song|clip compilation|but just the|but it.s only|fanmade boss|with lyrics|synthv cover|cover by|vocal cover|cover with lyrics|playthrough|boss fight|footage|guitar tutorial|notes order is reversed|but the notes|but every|in reverse|meme compilation|full play ?back|sped up ver|music reaction|dance practice|tutorial video|tiktok ver|ultra slowed|geometry dash|midi download|bass boosted|sped ?up|speed ?up|slowed|reverb|8d audio|one hour|\d+ ?(?:hours?|hrs?|часа?)|edit audio|tiktok version|nightcore|фанатский бой|кавер на|туториал|реакция|обзор|прохождение|интервью|караоке|подборка|ускоренная|замедленная|альбом целиком)(?:[^\p{L}\d]|$)""", RegexOption.IGNORE_CASE)
internal val discoveryVideoId = Regex("""[a-zA-Z0-9_-]{11}""")
internal fun tasteKey(text: String): String = Normalizer.normalize(text.lowercase(Locale.ROOT).replace('ё','е'), Normalizer.Form.NFD)
    .replace(marks,"").replace(gaps,"")
private fun clean(text: String): String = text.take(260).replace(exports, "").replace('_',' ').replace(labels," ").replace(space," ")
    .trim().replace(exports, "").replace(ordinal, "").trim(' ','-','–','—','|','~')
private fun baseTitle(text: String) = tasteKey(text.replace(altMix, "")
    .replace(soundtrack, "").replace(videoVariant, "").split(collab, 2).first())
private fun credit(value: String) = value.trim().replace(topic,"").trim()
private fun unknown(value: String) = value.isEmpty() || value.equals("<unknown>",true) ||
    value.equals("unknown artist",true) || value.equals("YouTube",true) || value.equals("Various Artists",true)

internal data class TasteSong(
    val artist: String, val title: String, val seconds: Int = 0, val id: String = "",
    val listing: SiteTrack? = null
) {
    val author = tasteKey(credit(artist).split(collab,2).first())
    val work = tasteKey(title)
    val base = baseTitle(title).ifBlank { work }
    val key = "$author:$base"
    val query get() = "$artist $title".trim()
    val canQuery = !unknown(artist) && artist.length in 2..75 && title.length in 2..125 &&
        author.isNotBlank() && work.length >= 2 && author != work && (seconds == 0 || seconds in 32..900) && !badSource.containsMatchIn(query) &&
        author.any(Char::isLetter) && !query.any(Char::isISOControl)
    val resolved = if (listing == null) id.matches(discoveryVideoId) else
        id == listing.key && listing.id > 0 && (listing.site == SearchSite.SOUNDCLOUD ||
            listing.site == SearchSite.BANDCAMP && (listing.bandId ?: 0) > 0)
    val asCandidate = resolved && work.isNotEmpty() && !unknown(artist) &&
        seconds in 35..610 && title.length in 1..160 && !noMusic.containsMatchIn(title) && !noMusic.containsMatchIn(artist) &&
        !title.contains("://") && !artist.contains("://") && author.isNotBlank() &&
        !title.any(Char::isISOControl) && !artist.any(Char::isISOControl) && artist.length in 1..110
}

internal data class TasteSeed(
    val song: TasteSong, val liked: Boolean = false, val recent: Int = -1, val origin: CatalogOrigin? = null
)
internal data class TasteInput(
    val name: String, val artist: String = "", val taggedTitle: String = "", val seconds: Int = 0,
    val liked: Boolean = false, val recent: Int = -1, val origin: CatalogOrigin? = null
)

private fun splitTitle(title: String): List<String> {
    val split = title.split(separator,2)
    if (split.size == 2 || title.count { it=='-' } != 1) return split
    val left = title.substringBefore('-').trim()
    val right = title.substringAfter('-').trim()
    // E.g. an underscore-separated artist followed by a single tight separator.
    return if (left.contains(' ') && left.length in 3..55 && right.length in 3..70 &&
        right.first().isUpperCase()) listOf(left, right) else split
}
private fun cleanPair(t: String, creator: String, seconds: Int, id: String, trust: Boolean, reverse: Boolean): TasteSong {
    val artist = credit(creator).takeUnless(::unknown).orEmpty()
    val both = splitTitle(t)
    var a = artist
    var b = t
    if (both.size==2) {
        val (left,right) = both
        val k = tasteKey(artist)
        when {
            k.isNotEmpty() && tasteKey(left)==k -> b = right
            k.isNotEmpty() && tasteKey(right)==k -> b = left
            !trust && reverse -> { a=right; b=left }
            !trust -> { a=left; b=right }
        }
    }
    if (a.length >= 3 && b.startsWith("$a-",true)) b=b.drop(a.length+1)
    return TasteSong(a.trim(),b.replace(ordinal,"").trim(' ','-','–','—'),seconds,id)
}

internal fun tasteInputs(inputs: List<TasteInput>, checkActive: () -> Unit = {}): List<TasteSeed> {
    val counts = hashMapOf<String,Int>()
    fun note(word:String, count:Int) {
        val k=tasteKey(word)
        if(k.isNotEmpty()) counts[k]=(counts[k]?:0)+count
    }
    val pairs = hashSetOf<String>()
    val raw=inputs.mapIndexed { i,item ->
        if (i%128==0) checkActive()
        if (dangerousInput.containsMatchIn(item.name) || dangerousInput.containsMatchIn(item.artist) ||
            dangerousInput.containsMatchIn(item.taggedTitle)) return@mapIndexed "" to ""
        val filename=clean(item.name.substringAfterLast('/').substringAfterLast('\\').replace(mediaExt,""))
        val t=clean(item.taggedTitle).ifBlank { filename }.replace(guest,"")
        val a=credit(item.artist.take(120)).takeUnless(::unknown).orEmpty()
        if(a.isNotEmpty()) note(a,4)
        val pair=splitTitle(t)
        if(pair.size==2 && pairs.add(pair.joinToString(":") { tasteKey(it) })) pair.forEach { note(it,1) }
        t to a
    }
    val distinct=linkedMapOf<String,TasteSeed>()
    for ((i,item) in inputs.withIndex()) {
        if(i%128==0) checkActive()
        val (t,a)=raw[i]
        val p=splitTitle(t)
        val reverse=p.size==2 && (counts[tasteKey(p[1])]?:0)>(counts[tasteKey(p[0])]?:0)
        val song=cleanPair(t,a,item.seconds,"",a.isNotBlank(),reverse)
        if (song.work.isBlank()) continue
        val old=distinct[song.key]
        val recent = when {item.recent<0 -> old?.recent ?: -1
            old==null || old.recent<0 -> item.recent
            else -> minOf(item.recent,old.recent)}
        distinct[song.key]=TasteSeed(if(old!=null && old.song.seconds>0) old.song else song,
            old?.liked==true || item.liked, recent, item.origin ?: old?.origin)
    }
    return distinct.values.toList()
}

internal fun youtubeMusicSong(artist:String,title:String,seconds:Int,id:String,official:Boolean) =
    catalogSong(artist, title, seconds, id, official)

internal fun catalogSong(artist:String,title:String,seconds:Int,id:String,official:Boolean): TasteSong {
    // Underscores and emoticons are part of catalogue titles, unlike file-name separators.
    val cleanTitle = title.take(260).replace(labels, " ").replace(space, " ").trim()
        .replace(trailingTags, "").replace(releaseBanner, "").replace(topic, "").trim()
    return cleanPair(cleanTitle,artist.take(100),seconds,id,official,false)
}

internal fun matchingVideo(seed:TasteSong, options:List<TasteSong>): TasteSong? {
    if(seed.id.matches(discoveryVideoId))return seed
    return matchingRecording(seed, options.filter { it.id.matches(discoveryVideoId) })
}

internal fun matchingRecording(seed: TasteSong, options: List<TasteSong>): TasteSong? {
    return options.mapNotNull { option ->
        if (!option.resolved) return@mapNotNull null
        val artist=option.author
        val exact=seed.work==option.work && seed.author==artist
        val flipped=seed.work==artist && seed.author==option.work
        val same=seed.author==artist && seed.base==option.base && seed.base.length>=3
        val joined=tasteKey(seed.query)==tasteKey(option.title)
        if(!exact && !flipped && !same && !joined)return@mapNotNull null
        val gap = durationGap(seed.seconds, option.seconds)
        if (!matchesLength(seed.seconds, gap)) return@mapNotNull null
        val score=(if(exact) 100 else if(flipped) 96 else if(joined) 86 else 65) +
            (if (gap==null) 0 else 13-minOf(gap,13)) - (if(noMusic.containsMatchIn(option.title)) 26 else 0)
        option to score
    }.maxByOrNull { it.second }?.first
}

internal fun durationGap(seed: Int, candidate: Int) =
    if (seed > 0 && candidate > 0) abs(seed - candidate) else null

internal fun matchesLength(seconds: Int, gap: Int?) = gap == null || gap <= maxOf(9, seconds / 10)
