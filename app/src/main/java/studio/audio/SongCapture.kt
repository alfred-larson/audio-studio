package studio.audio

import android.annotation.SuppressLint
import android.media.*
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Process
import android.os.SystemClock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import studio.audio.recognition.RecognitionError
import studio.audio.recognition.RecognitionIssue
import studio.audio.recognition.SoundSignature
import kotlin.math.abs
import kotlin.math.sqrt

/** Finite audio-only samples. No screen frames or capture files are created. */
internal object SongCapture {
    private const val RATE = SoundSignature.RATE
    private const val CHUNK = RATE / 25
    private const val SIZE = 9 * RATE

    @SuppressLint("MissingPermission") // Launched only after the RECORD_AUDIO grant.
    private fun recorder(projection: MediaProjection?): AudioRecord {
        val minimum = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minimum < 1) throw RecognitionError(RecognitionIssue.INPUT)
        val format = AudioFormat.Builder()
            .setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()
        val builder = AudioRecord.Builder().setAudioFormat(format).setBufferSizeInBytes(maxOf(minimum * 2, RATE))
        if (projection == null) {
            builder.setAudioSource(MediaRecorder.AudioSource.MIC)
        } else if (Build.VERSION.SDK_INT >= 29) {
            // Never fall back to the microphone if the other player forbids capture.
            builder.setAudioPlaybackCaptureConfig(AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .excludeUid(Process.myUid()).build())
        } else {
            throw RecognitionError(RecognitionIssue.PROJECTION)
        }
        return builder.build()
    }

    suspend fun read(projection: MediaProjection?, update: suspend (Float, Float) -> Unit): ShortArray {
        currentCoroutineContext().ensureActive()
        val input = recorder(projection)
        val pcm = ShortArray(SIZE)
        try {
            if (input.state != AudioRecord.STATE_INITIALIZED) throw RecognitionError(RecognitionIssue.INPUT)
            currentCoroutineContext().ensureActive()
            input.startRecording()
            if (input.recordingState != AudioRecord.RECORDSTATE_RECORDING)
                throw RecognitionError(RecognitionIssue.INPUT)
            val block = ShortArray(CHUNK)
            val started = SystemClock.elapsedRealtime()
            val waitForAudio = if (projection == null) 5_000L else 16_000L
            var lastDraw = 0L
            var count = 0
            while (count < pcm.size) {
                currentCoroutineContext().ensureActive()
                val now = SystemClock.elapsedRealtime()
                if (count == 0 && now - started >= waitForAudio) throw RecognitionError(RecognitionIssue.SILENT)
                if (now - started >= waitForAudio + 12_000L) throw RecognitionError(RecognitionIssue.INPUT)
                val n = input.read(block, 0, block.size, AudioRecord.READ_NON_BLOCKING)
                if (n < 0) throw RecognitionError(RecognitionIssue.INPUT)
                if (n == 0) {
                    delay(16)
                    continue
                }
                var peak = 0
                for (i in 0 until n) peak = maxOf(peak, abs(block[i].toInt()))
                if (count == 0 && peak < 40) continue
                val used = minOf(n, pcm.size - count)
                block.copyInto(pcm, count, 0, used)
                count += used
                if (now - lastDraw >= 40) {
                    update(count.toFloat() / pcm.size, sqrt(peak / 16384f).coerceAtMost(1f))
                    lastDraw = now
                }
            }
            return pcm
        } finally {
            try {
                if (input.recordingState == AudioRecord.RECORDSTATE_RECORDING) input.stop()
            } finally {
                input.release()
            }
        }
    }
}
