package studio.audio

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/** One pass over new PCM. Merge adjacent bins as the track grows, keeping memory bounded. */
internal class StreamWaveform {
    private val bins = FloatArray(4096 * 3)
    private var used = 0
    private var framesPerBin = 32
    private var readFrames = 0L
    private val bytes = ByteArray(64 * 1024)
    private val samples = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()

    fun read(pcm: File, frames: Long, checkActive: () -> Unit): FloatArray {
        require(frames >= readFrames)
        RandomAccessFile(pcm, "r").use { file ->
            file.seek(readFrames * 8)
            while (readFrames < frames) {
                checkActive()
                val count = minOf(frames - readFrames, bytes.size / 8L).toInt()
                file.readFully(bytes, 0, count * 8)
                for (i in 0 until count) {
                    if (readFrames == used.toLong() * framesPerBin) {
                        if (used == bins.size / 3) compact()
                        used++
                    }
                    val bin = (used - 1) * 3
                    val left = samples[i * 2]
                    val right = samples[i * 2 + 1]
                    bins[bin] = maxOf(bins[bin], left, right)
                    bins[bin + 1] = minOf(bins[bin + 1], left, right)
                    bins[bin + 2] += (left * left + right * right) * .5f
                    readFrames++
                }
            }
        }
        val snapshot = bins.copyOf(used * 3)
        for (i in 0 until used) {
            val count = minOf(framesPerBin.toLong(), frames - i.toLong() * framesPerBin)
            snapshot[i * 3 + 2] = sqrt(snapshot[i * 3 + 2] / count.toFloat())
        }
        return snapshot
    }

    private fun compact() {
        used /= 2
        for (i in 0 until used * 3 step 3) {
            bins[i] = maxOf(bins[2 * i], bins[2 * i + 3])
            bins[i + 1] = minOf(bins[2 * i + 1], bins[2 * i + 4])
            bins[i + 2] = bins[2 * i + 2] + bins[2 * i + 5]
        }
        bins.fill(0f, used * 3)
        framesPerBin *= 2
    }
}
