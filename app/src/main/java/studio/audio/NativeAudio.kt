package studio.audio

import java.nio.ByteBuffer

object NativeAudio {
    init {
        System.loadLibrary("studio")
    }

    external fun open(path: String): Long
    external fun close(handle: Long)

    /** On success next owns the outgoing session. Never close previous again. */
    external fun follow(previous: Long, next: Long, frames: Int): Boolean

    external fun configure(
        handle: Long,
        params: DoubleArray,
        start: Long,
        end: Long,
        loop: Boolean,
        tail: Long,
        immediate: Boolean,
        growing: Boolean,
        cutAt: Long,
        cutFrames: Long,
        stemPath: String?,
        laneValues: DoubleArray?,
        laneWindows: LongArray?,
        audible: Int
    )

    external fun seek(handle: Long, position: Long)

    external fun process(
        handle: Long,
        buffer: ByteBuffer,
        frames: Int
    ): Int

    external fun position(handle: Long): Double
    external fun peak(handle: Long): Double
    external fun scanBlock(handle: Long): Int
    external fun scanResult(handle: Long): DoubleArray

    external fun tempo(path: String): DoubleArray?
    external fun musicPeaks(samples: ShortArray): IntArray?
    external fun waveform(handle: Long, points: Int): FloatArray
    external fun eqCurve(params: DoubleArray, points: Int): FloatArray

    external fun openOutput(handle: Long): Boolean
    external fun outputLevel(handle: Long, gain: Float)
    external fun pump(handle: Long): Int
    external fun playedPosition(handle: Long): Long
    external fun outputPeak(handle: Long): Float
    external fun outputRms(handle: Long): Float
    external fun underruns(handle: Long): Int
    external fun enableSpectrum(enabled: Boolean)
    external fun readScope(destination: FloatArray): Boolean
    external fun readSpectrum(destination: FloatArray): Boolean
    external fun enableVisuals(enabled: Boolean)
    external fun readVisuals(destination: FloatArray): Boolean
    external fun previewPcm(buffer: ByteBuffer, offset: Int, length: Int, channels: Int, rate: Int)
}

data class EngineConfig(
    val params: DoubleArray,
    val start: Long,
    val end: Long,
    val loop: Boolean = false,
    val keepTail: Boolean = true,
    val growing: Boolean = false,
    // Positions, fades and speed automation use the joined timeline. Only
    // the PCM reader skips these original source frames.
    val cutAt: Long = 0L,
    val cutFrames: Long = 0L,
    val stems: StemRender? = null
) {
    val tailFrames: Long
        get() = if (keepTail) stems?.tail ?: effectTail(params) else 0L

    val outputFrames: Long
        get() = params.outputFrames(end - start) + tailFrames

    fun applyTo(handle: Long, immediate: Boolean) {
        NativeAudio.configure(
            handle,
            params,
            start,
            end,
            loop,
            tailFrames,
            immediate,
            growing,
            cutAt,
            cutFrames,
            stems?.folder,
            stems?.effects,
            stems?.windows,
            stems?.audible ?: 0
        )
    }
}
