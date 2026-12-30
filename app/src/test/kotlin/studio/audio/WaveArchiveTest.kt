package studio.audio

import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipInputStream
import kotlin.random.Random

fun main() = runBlocking {
    val total = 90415L
    val marks = CueList.EMPTY.add(120, total).add(30211, total).add(74501, total)
        .add(81010, total).add(total - 1, total)
        .change(120, "Первый", 1)
        .change(30211, "Круг/Мир", 2)
        .change(74501, "../..\\file?*:|x", 3)
    val raw = defaultParams()
    val pieces = wavePieces(marks, 120, 81010, raw, 81010 - 120L)
    check(pieces.size == 3 && pieces.first().file == "01 - Первый.wav")
    check(pieces[1] == WavePiece("02 - Круг Мир.wav", 74501 - 30211L))
    check(pieces.none { '/' in it.file || '\\' in it.file || '?' in it.file })
    val reversed = wavePieces(marks, 120, 81010, raw.copyOf().apply { this[Param.REVERSE] = 1.0 }, 81010 - 120L)
    check(reversed.map { it.frames } == pieces.asReversed().map { it.frames })
    check(reversed.last().file == "03 - Первый.wav")
    val random = Random(82)
    val source = random.nextBytes(pieces.sumOf { it.bytes }.toInt())
    val output = ByteArrayOutputStream()
    var last = 0f
    val length = writeWaveArchive(source.inputStream(), output, pieces) { f, index ->
        check(f in last..1f && index in 1..3)
        last = f
    }
    check(last == 1f && length == output.size().toLong())
    val merged = ByteArrayOutputStream()
    ZipInputStream(output.toByteArray().inputStream()).use { input ->
        for (piece in pieces) {
            check(input.nextEntry.name == piece.file)
            val bytes = input.readBytes()
            check(bytes.size.toLong() == piece.bytes + 58)
            val wav = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            check(wav.getInt(4) == bytes.size - 8 && wav.getShort(20).toInt() == 3)
            check(wav.getShort(22).toInt() == 2 && wav.getInt(24) == SAMPLE_RATE)
            check(wav.getShort(34).toInt() == 32 && wav.getInt(46).toLong() == piece.frames)
            check(wav.getInt(54).toLong() == piece.bytes)
            merged.write(bytes, 58, bytes.size - 58)
        }
        check(input.nextEntry.name == "Audio Studio.m3u8")
        val playlist = input.readBytes().toString(Charsets.UTF_8)
        check(playlist.lines().filter { it.isNotBlank() && !it.startsWith('#') } == pieces.map { it.file })
        check(input.nextEntry == null)
    }
    check(source.contentEquals(merged.toByteArray()))
    for (n in listOf(0, 100, source.size - 1, source.size + 1)) {
        check(runCatching {
            writeWaveArchive(source.copyOf(n).inputStream(), ByteArrayOutputStream(), pieces) { _, _ -> }
        }.isFailure)
    }
    check(!WavePiece("long.wav", 536870906L).fitsRiff)
    check(WavePiece("long.wav", 536870905L).fitsRiff)
    val job = launch {
        writeWaveArchive(source.inputStream(), ByteArrayOutputStream(), pieces) { _, i ->
            check(i == 1)
            cancel()
        }
        error("Writer must honor cancellation")
    }
    job.join()
    check(job.isCancelled)
    repeat(4_000) {
        val params = defaultParams().apply {
            this[Param.SPEED] = random.nextDouble(.25, 2.0)
            this[Param.SWEEP] = if (random.nextBoolean()) 1.0 else 0.0
            this[Param.SWEEP_FROM] = random.nextDouble(.25, 2.0)
            this[Param.SWEEP_TO] = random.nextDouble(.25, 2.0)
            this[Param.SWEEP_PERIOD] = random.nextDouble(.5, 60.0)
            this[Param.SWEEP_HOLD] = random.nextDouble(0.0, 1.0)
            this[Param.REVERSE] = if (random.nextBoolean()) 1.0 else 0.0
        }
        val start = random.nextLong(0, 30210L)
        val end = random.nextLong(74503L, total + 1)
        val tail = random.nextLong(2000L)
        val size = params.outputFrames(end - start) + tail
        val parts = wavePieces(marks, start, end, params, size)
        check(parts.sumOf { it.frames } == size)
        check(parts.all { it.fitsRiff })
        val reverse = params[Param.REVERSE] > .5
        val cut = if (reverse) end - 30211 else 30211 - start
        check(parts.runningFold(0L) { frames, part -> frames + part.frames }.contains(params.outputFrames(cut)))
    }
    println("WAV archive: byte-exact reconstruction, 4000 trims with sweep and reverse, tail, ZIP, M3U8 and cancellation OK")
}
