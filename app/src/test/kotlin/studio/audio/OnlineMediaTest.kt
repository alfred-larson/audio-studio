package studio.audio

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Test

class OnlineMediaTest {
    private val sound = SiteTrack(SearchSite.SOUNDCLOUD, 42, "Signal", "Artist",
        "https://soundcloud.com/artist/signal", null, "", duration = 10)
    private val band = SiteTrack(SearchSite.BANDCAMP, 42, "Tone", "Artist",
        "https://artist.bandcamp.com/track/tone", null, "Album", bandId = 9876543210)
    private val video = YoutubeTrack("0123456789A", "Notes", "Artist", 10, null)

    private fun info(url: String, protocol: String = "https") =
        JSONObject().put("url", url).put("id", "42").put("protocol", protocol)

    @Test fun siteSelectionNeverResolvesByTitleOrGuessesAVideoId() {
        check(setOf(sound.key, band.key, video.key).size == 3)
        check(sound.extractorSource() == "https://api.soundcloud.com/tracks/42")
        check(band.extractorSource() == "studio-bc:9876543210:42")
        check(runCatching { band.copy(bandId = null).extractorSource() }.isFailure)
        check(runCatching { sound.copy(id = -1).extractorSource() }.isFailure)
        check(runCatching { sound.copy(site = SearchSite.YOUTUBE).extractorSource() }.isFailure)
    }

    @Test fun hlsWithoutAFileSuffixAndDirectAudioRemainDistinct() {
        val url = "https://playback.media-streaming.soundcloud.cloud/audio/42?x=a%2Bb%3D%3D&seq=1"
        val headers = JSONObject().put("Cookie", "test").put("Authorization", "ignored")
            .put("User-Agent", "Audio Studio").put("Referer", "bad\r\nX-Injected: yes")
        val media = selectedStream(sound, info(url, "m3u8_native").put("http_headers", headers))
        check(media.hls && !media.excerpt && media.url == url)
        check(media.headers == mapOf("User-Agent" to "Audio Studio"))
        check(selectedStream(sound, info("https://cdn.sndcdn.com/f.m3u8?v=test")).hls)
        check(!selectedStream(band, info("https://t4.bcbits.com/sample.mp3")).hls)
        val direct = info("https://media.googlevideo.com/a?b=.m3u8").put("id", video.id)
        check(!selectedStream(video, direct).hls)
        val manifest = info("https://manifest.googlevideo.com/api/manifest", "m3u8_native").put("id", video.id)
        check(selectedStream(video, manifest).hls)
        check(runCatching { selectedStream(video, manifest.put("id", "other")) }.isFailure)
        check(runCatching { selectedStream(video, info("https://localhost/a").put("id", video.id)) }.isFailure)
    }

    @Test fun mismatchedIdsAndInvalidDestinationsAreRejected() {
        val valid = "https://t4.bcbits.com/source"
        check(runCatching { selectedStream(band, info(valid).put("id", "41")) }.isFailure)
        check(runCatching { selectedStream(band, info(valid).put("has_drm", true)) }.isFailure)
        check(runCatching { selectedStream(sound, info(valid)) }.isFailure)
        for (url in listOf("file:///data/music", "javascript:void", "https://user:pass@t4.bcbits.com/a",
            "http://t4.bcbits.com/audio", "https://t4.bcbits.com.example.org/x", "https://localhost/a",
            "https://127.0.0.1/a", "https://t4.bcbits.com:8443/audio")) {
            check(runCatching { selectedStream(band, info(url)) }.isFailure)
        }
    }

    @Test fun previewIsLabelledAndExcludedFromTheDownloadSelection() {
        val sample = info("https://cdn.sndcdn.com/clip", "m3u8_native").put("format_id", "hls_aac_96k_preview")
        check(selectedStream(sound, sample).excerpt)
        check("!*=preview" in SITE_AUDIO && '/' !in SITE_AUDIO)
        check(SITE_PREVIEW.startsWith("$SITE_AUDIO/"))
        check(runCatching { selectedStream(sound, sample.put("format_id", "hls-aes_aac")) }.isFailure)
    }

    @Test fun siteFailuresNeverExposeSignedUrlsOrYoutubeMessages() {
        for (site in listOf(SearchSite.SOUNDCLOUD, SearchSite.BANDCAMP)) {
            for (cause in listOf("HTTP Error 403", "timeout", "HTTP Error 429", "DRM", "Unknown error")) {
                val detail = "$cause https://example.test?id=hidden"
                val text = mediaErrorText(site, detail, "Audio unavailable")
                check(text.startsWith(site.label) && "YouTube" !in text && "hidden" !in text)
            }
        }
    }

    @Test fun siteErrorsDistinguishHttpCodesFromTrackIdsAndPreviewOnlyResults() {
        fun message(text: String) = mediaErrorText(sound.site, text, "Retry")
        val fallback = message("Track 429403401 not decoded")
        check(fallback == "SoundCloud · Retry")
        check(message("HTTP Error 429") != fallback)
        check(message("Media response code: 403") == message("HTTP Error 401"))
        check(message("SoundCloud preview only") != fallback)
        check(message("SoundCloud preview only") != message("HTTP Error 403"))
    }

    @Test fun aSlowSiteStopsWithItsOwnTimeout() = runBlocking {
        val failure = runCatching { awaitYoutube<Unit>(site = sound.site, waitMs = 60) { awaitCancellation() } }
        check(failure.exceptionOrNull()?.message == "SoundCloud timeout")
    }

    @Test fun pcmSourcesKeepTheirContainerWithoutConvertingToLossyAudio() {
        for ((codec, format) in listOf("pcm_s24le" to ExportFormat.WAV, "pcm_s16be" to ExportFormat.AIFF)) {
            val probe = """{"streams":[{"codec_name":"$codec"}]}"""
            check(OriginalAudio.read(probe).format == format)
        }
    }
}
