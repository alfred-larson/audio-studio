package studio.audio

import org.json.JSONObject
import org.junit.Test
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import studio.audio.recognition.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.zip.CRC32

class SongRecognitionTest {
    private val original = IdentifiedSong("1", "First", "Artist")
    private val sample = IdentifiedSong("2", "First", "Another artist")
    private val windows = sampleWindows(145_000)

    @Test fun independentWindowsStayInsideTheSource() {
        check(sampleWindows(2999).isEmpty())
        for (duration in (3000L..100_000L step 31L) + listOf(3000L, 7999L, 8000L, 11999L, 12000L, 36000L, 8_000_000_000L, Long.MAX_VALUE)) {
            val clips = sampleWindows(duration)
            check(clips.size in 1..3)
            check(clips.all { it.startMs >= 0 && it.lengthMs in 3000..12000 && it.startMs + it.lengthMs <= duration })
            check(clips.sortedBy { it.startMs }.zipWithNext().all { (a,b) -> a.startMs + a.lengthMs <= b.startMs })
        }
        check(windows.map { it.startMs } == listOf(6_000L, 127_000L, 66_500L))
    }

    @Test fun twoDifferentSectionsCanSettleTheResult() {
        val votes = SongVotes(3)
        check(!votes.add(windows[0], original))
        check(!votes.add(windows[0], original))
        check(votes.add(windows[1], original.copy(artist = "Alias", artwork = "cover")))
        check(votes.leaders.single().votes == 2)
        check(votes.leaders.single().song.artwork == "cover")
    }

    @Test fun anyOneSectionCanBeASample() {
        for (misleading in windows.indices) {
            val votes = SongVotes(3)
            windows.forEachIndexed { i, w -> votes.add(w, if (i == misleading) sample else original) }
            check(votes.leaders == listOf(VotedSong(original, 2)))
        }
    }

    @Test fun uncertainResultsDoNotTurnIntoFalseWinners() {
        val votes = SongVotes(3)
        check(!votes.add(windows[0], original))
        check(!votes.add(windows[1], sample))
        check(votes.add(windows[2], null))
        check(votes.leaders.map { it.song.id } == listOf("1", "2"))
        val missing = SongVotes(3)
        check(!missing.add(windows.first(), null))
        check(!missing.add(windows[1], null))
        check(missing.add(windows.last(), null))
        check(missing.leaders.isEmpty())
    }

    private val peaks = (0 until 8).flatMap { listOf(if (it == 0) 5 else it + 260, (35000 shl 16) or 7000) }.toIntArray()
    private val signature = checkNotNull(SoundSignature.encode(peaks, 144_000))

    @Test fun stopOnlyOnAnUnbeatableLead() = runBlocking {
        var sends = 0
        val fast = matchWindows(windows, { _, _ -> signature }) { sends++; original }
        check(fast == SongMatches(listOf(VotedSong(original, 2)), 2) && sends == 2)
        val answers = listOf(sample, original, original).iterator()
        val revised = matchWindows(windows, { _, _ -> signature }) { answers.next() }
        check(revised == fast.copy(checked = 3))
    }

    @Test fun skipDamagedOrSilentWindows() = runBlocking {
        var sends = 0
        val result = matchWindows(windows, { i, _ ->
            when (i) {
                0 -> null
                1 -> throw RecognitionError(RecognitionIssue.FILE)
                else -> signature
            }
        }) { sends++; original }
        check(sends == 1 && result == SongMatches(listOf(VotedSong(original, 1)), 1))
        val silent = runCatching { matchWindows(windows, { _, _ -> null }) { error("Unexpected lookup") } }
        check((silent.exceptionOrNull() as RecognitionError).issue == RecognitionIssue.SILENT)
    }

    @Test fun partialResultsNeverHideAServiceLimitOrRetryIt() = runBlocking {
        var sends = 0
        val result = matchWindows(windows, { _, _ -> signature }) {
            if (++sends > 1) throw RecognitionError(RecognitionIssue.LIMITED)
            original
        }
        check(result == SongMatches(listOf(VotedSong(original, 1)), 1, RecognitionIssue.LIMITED))
        check(sends == 2)
        val unavailable = runCatching {
            matchWindows(windows, { _, _ -> signature }) { sends++; throw RecognitionError(RecognitionIssue.NETWORK) }
        }
        check((unavailable.exceptionOrNull() as RecognitionError).issue == RecognitionIssue.NETWORK && sends == 3)
    }

    @Test fun cancelledLookupsNeverPublishAnEarlierMatch() = runBlocking {
        var sends = 0
        val result = runCatching {
            matchWindows(windows, { _, _ -> signature }) {
                if (++sends > 1) throw CancellationException()
                original
            }
        }
        check(result.exceptionOrNull() is CancellationException && sends == 2)
    }

    @Test fun signatureHasCorrectTimingEncodingAndChecksum() {
        check(SoundSignature.encode(intArrayOf(), 48_000) == null)
        val value = checkNotNull(SoundSignature.encode(peaks, 192_000))
        check(value.millis == 12_000)
        val raw = Base64.getDecoder().decode(value.uri.substringAfter(','))
        val data = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        check(data.getInt(0) == 0xcafe2580.toInt())
        check(data.getInt(8) == raw.size - 48 && data.getInt(52) == raw.size - 48)
        check(data.getInt(40) == 195_840 && data.getInt(56) == 0x60030040)
        check(data.getInt(60) == 45 && raw.size % 4 == 0)
        check(raw[64].toInt() == 5 && data.getShort(65).toInt() and 0xffff == 35000)
        check(raw[69] == (-1).toByte() && data.getInt(70) == 261 && raw[74].toInt() == 0)
        check(data.getInt(4) == CRC32().apply { update(raw, 8, raw.size - 8) }.value.toInt())
    }

    @Test fun identificationDoesNotNeedCredentialsOrTrackMetadata() {
        val request = RecognitionCatalog.request(signature, 1234L)
        check(request.url.isHttps && request.url.host == "amp.shazam.com")
        check(request.headers["Authorization"] == null && request.headers["Cookie"] == null)
        val buffer = okio.Buffer()
        request.body!!.writeTo(buffer)
        val json = JSONObject(buffer.readUtf8())
        check(json.keys().asSequence().toSet() == setOf("timestamp", "signature", "timezone"))
        val data = json.getJSONObject("signature")
        check(data.length() == 3 && data.getString("uri") == signature.uri && data.getInt("samplems") == 9000)
    }

    @Test fun coverIsRestrictedAndMissingMetadataIsHandled() {
        check(RecognitionCatalog.parse("""{"matches":[]}""") == null)
        val song = RecognitionCatalog.parse("""{"track":{"title":"hi!?","subtitle":"An Artist","key":"123",
            "images":{"coverart":"http://127.0.0.1/image.png"}}}""")
        check(song?.title == "hi!?" && song.artwork == null && song.query == "An Artist hi!?")
        check(runCatching { RecognitionCatalog.parse("""{"error":"service down"}""") }.isFailure)
    }
}
