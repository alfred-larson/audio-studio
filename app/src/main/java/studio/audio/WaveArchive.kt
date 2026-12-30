package studio.audio

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** A section owns an exact half-open range of the finished stereo float render. */
internal data class WavePiece(val file: String, val frames: Long) {
    val bytes get() = frames * 8L
    val fitsRiff get() = frames in 1..((0xffffffffL - 50L) / 8L)
}

/** Render once, then cut. The speed curve, resampler, gain, delay and reverb
 * never restart at a marker. Retain the original region names under reverse.
 * Account for the measured end of the render, including its optional tail. */
internal fun wavePieces(
    marks: CueList, start: Long, end: Long, params: DoubleArray, totalFrames: Long
): List<WavePiece> {
    if (start >= end || totalFrames < 1L) return emptyList()
    val reverse = params[Param.REVERSE] > .5
    val positions = buildList {
        add(start)
        for (point in marks.entries) if (point.frame > start && point.frame < end) add(point.frame)
        add(end)
    }
    val sections = (0 until positions.lastIndex).toList()
    val width = maxOf(2, sections.size.toString().length)
    return buildList {
        var offset = 0L
        for (i in if (reverse) sections.asReversed() else sections) {
            val position = positions[i]
            val through = if (reverse) end - position else positions[i + 1] - start
            val stop = if (through == end - start) totalFrames else
                minOf(totalFrames, params.outputFrames(through))
            if (stop <= offset) continue
            val label = marks.at(position)?.label ?: localText("Начало", "Start", "Початок")
            val name = label.mediaLabel(CueList.NAME_LIMIT).trim(' ', '.').ifBlank { localText("Фрагмент", "Clip", "Фрагмент") }
            val number = (size + 1).toString().padStart(width, '0')
            add(WavePiece("$number - $name.wav", stop - offset))
            offset = stop
        }
    }
}

/** RIFF/WAVE PCM float, stereo, 48 kHz. WAVE_FORMAT_IEEE_FLOAT requires
 * WAVEFORMATEX and a fact chunk. Android ABIs here produce little-endian PCM. */
private fun WavePiece.header(): ByteArray {
    require(fitsRiff) { localText("Один фрагмент больше 4 ГБ. Разделите его ещё одной меткой", "A clip is larger than 4 GB. Add another marker to split it", "Фрагмент перевищує 4 ГБ. Додайте ще одну мітку для поділу") }
    return ByteBuffer.allocate(58).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray())
        putInt((bytes + 50L).toInt())
        put("WAVEfmt ".toByteArray())
        putInt(18)
        putShort(3)
        putShort(2)
        putInt(SAMPLE_RATE)
        putInt(SAMPLE_RATE * 8)
        putShort(8)
        putShort(32)
        putShort(0)
        put("fact".toByteArray())
        putInt(4)
        putInt(frames.toInt())
        put("data".toByteArray())
        putInt(bytes.toInt())
    }.array()
}

private class ArchiveSink(private val sink: OutputStream) : OutputStream() {
    var count = 0L
        private set
    override fun write(b: Int) {
        sink.write(b)
        count++
    }
    override fun write(b: ByteArray, off: Int, len: Int) {
        sink.write(b, off, len)
        count += len
    }
    override fun flush() = sink.flush()
}

/** Include a relative playlist so an extracted set plays in order. Never store
 * an external URL, project path, connection name or credential in the ZIP. */
internal suspend fun writeWaveArchive(
    input: InputStream,
    output: OutputStream,
    pieces: List<WavePiece>,
    progress: (fraction: Float, index: Int) -> Unit
): Long {
    require(pieces.size > 1) { localText("Для разделения нужна метка внутри выделения", "Add a marker inside the selection to split it", "Для поділу додайте мітку всередині виділеного фрагмента") }
    require(pieces.all { it.fitsRiff }) { localText("Разделите фрагменты больше 4 ГБ дополнительными метками", "Add more markers to split clips larger than 4 GB", "Щоб розділити фрагменти понад 4 ГБ, додайте ще мітки") }
    val total = pieces.sumOf { it.bytes }
    val buffer = ByteArray(256 * 1024)
    val context = currentCoroutineContext()
    val sink = ArchiveSink(output)
    val playlist = StringBuilder("#EXTM3U\n")
    var written = 0L
    var lastProgress = -1
    ZipOutputStream(sink.buffered(256 * 1024)).use { zip ->
        zip.setLevel(Deflater.NO_COMPRESSION)
        for ((i, piece) in pieces.withIndex()) {
            context.ensureActive()
            zip.putNextEntry(ZipEntry(piece.file))
            zip.write(piece.header())
            var remaining = piece.bytes
            while (remaining > 0) {
                context.ensureActive()
                val count = input.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
                if (count <= 0) throw EOFException(localText("Не удалось прочитать обработанный звук", "Couldn’t read processed audio", "Не вдалося прочитати оброблене аудіо"))
                zip.write(buffer, 0, count)
                remaining -= count
                written += count
                val percent = (100L * written / total).toInt()
                if (percent != lastProgress || remaining == 0L) {
                    progress(written.toFloat() / total, i + 1)
                    lastProgress = percent
                }
            }
            zip.closeEntry()
            val seconds = String.format(Locale.US, "%.6f", piece.frames.toDouble() / SAMPLE_RATE)
            playlist.append("#EXTINF:$seconds,").append(piece.file.removeSuffix(".wav")).append('\n')
                .append(piece.file).append('\n')
        }
        check(input.read() == -1) { localText("Длина обработанного звука изменилась", "The length of the processed audio changed", "Тривалість обробленого аудіо змінилася") }
        context.ensureActive()
        zip.putNextEntry(ZipEntry("Audio Studio.m3u8"))
        zip.write(playlist.toString().toByteArray())
        zip.closeEntry()
    }
    return sink.count
}
