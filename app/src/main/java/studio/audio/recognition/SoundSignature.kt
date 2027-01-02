package studio.audio.recognition

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.zip.CRC32

/** Binary format adapted from shazamio-core 2.1.0 (MIT), see assets/licenses/shazamio-core.txt. */
internal class SoundSignature private constructor(val uri: String, val millis: Int) {
    companion object {
        const val RATE = 16_000
        const val MAX_SAMPLES = 12 * RATE

        fun encode(peaks: IntArray, sampleCount: Int): SoundSignature? {
            require(sampleCount in RATE..MAX_SAMPLES && peaks.size % 2 == 0)
            // Very weak input or a player which has disabled playback capture.
            if (peaks.size < 16) return null
            val data = ByteBuffer.allocate(104 + 5 * peaks.size).order(ByteOrder.LITTLE_ENDIAN)
            data.putInt(0xcafe2580.toInt()).putInt(0).putInt(0).putInt(0x94119c00.toInt())
            data.putInt(0).putInt(0).putInt(0).putInt(3 shl 27)
            data.putInt(0).putInt(0).putInt(sampleCount + 3_840).putInt(0x007c0000)
            data.putInt(0x40000000).putInt(0)
            for (band in 0..3) {
                var start = 0
                var previous = 0
                for (i in peaks.indices step 2) {
                    if (peaks[i] ushr 16 != band) continue
                    if (start == 0) {
                        data.putInt(0x60030040 + band).putInt(0)
                        start = data.position()
                    }
                    val frame = peaks[i] and 0xffff
                    val skip = frame - previous
                    require(skip >= 0)
                    if (skip >= 255) data.put(0xff.toByte()).putInt(frame).put(0)
                    else data.put(skip.toByte())
                    data.putShort((peaks[i + 1] ushr 16).toShort()).putShort(peaks[i + 1].toShort())
                    previous = frame
                }
                if (start == 0) continue
                data.putInt(start - 4, data.position() - start)
                while (data.position() % 4 != 0) data.put(0)
            }
            val size = data.position()
            data.putInt(8, size - 48).putInt(52, size - 48)
            val check = CRC32().apply { update(data.array(), 8, size - 8) }
            data.putInt(4, check.value.toInt())
            val text = Base64.getEncoder().encodeToString(data.array().copyOf(size))
            return SoundSignature("data:audio/vnd.shazam.sig;base64,$text", sampleCount / 16)
        }
    }
}
