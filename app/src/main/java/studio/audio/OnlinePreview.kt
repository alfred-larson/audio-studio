package studio.audio

import android.content.Context
import android.os.Handler
import android.os.Looper

import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import java.nio.ByteBuffer

@androidx.media3.common.util.UnstableApi
internal class OnlinePreview(private val context: Context) : PreviewOutput {
    private var player: ExoPlayer? = null
    private val callbacks = Handler(Looper.getMainLooper())
    override val positionMs get() = player?.currentPosition?.coerceAtLeast(0L) ?: 0L

    override fun start(stream: OnlineStream, positionMs: Long, state: (PreviewPhase) -> Unit,
                       error: (code: Int?, network: Boolean) -> Unit) {
        release()
        val factory = DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(10_000)
            .setReadTimeoutMs(12_000)
            .setDefaultRequestProperties(stream.headers)
        val item = MediaItem.fromUri(stream.url)
        val source = if (stream.hls) HlsMediaSource.Factory(factory)
            .setLoadErrorHandlingPolicy(PreviewLoadPolicy).createMediaSource(item)
        else ProgressiveMediaSource.Factory(factory)
            .setLoadErrorHandlingPolicy(PreviewLoadPolicy).createMediaSource(item)

        // Keep startup quick, but wait for a bigger cushion after a real underrun.
        val load = DefaultLoadControl.Builder()
            .setBufferDurationsMs(50_000, 75_000, 1_500, 5_000)
            .build()
        lateinit var preview: ExoPlayer
        val renderers = PreviewRenderers(context.applicationContext) {
            // A close-delimited response may end early without an HTTP error.
            // Media3 can keep advancing its clock through the silent tail.
            callbacks.post {
                if (player === preview && preview.playWhenReady && !preview.isCurrentMediaItemLive &&
                    prematureAudioEnd(preview.currentPosition, preview.duration, stream.excerpt)) {
                    error(null, true)
                }
            }
        }
        preview = ExoPlayer.Builder(context.applicationContext, renderers).setLoadControl(load).build()
        player = preview
        preview.setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
            true
        )
        preview.setHandleAudioBecomingNoisy(true)
        preview.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (this@OnlinePreview.player !== preview) return
                val phase = when {
                    player.playbackState == Player.STATE_ENDED -> PreviewPhase.ENDED
                    !player.playWhenReady -> PreviewPhase.PAUSED
                    player.playbackState == Player.STATE_BUFFERING -> PreviewPhase.BUFFERING
                    player.playbackState == Player.STATE_READY -> PreviewPhase.READY
                    else -> return
                }
                state(phase)
            }

            override fun onPlayerError(failure: PlaybackException) {
                if (player !== preview) return
                val code = failure.responseCode()
                val network = failure.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                    failure.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
                error(code, network)
            }
        })
        preview.setMediaSource(source, positionMs)
        preview.playWhenReady = true
        preview.prepare()
    }

    override fun toggle() {
        val p = player ?: return
        if (p.playbackState == Player.STATE_ENDED) {
            p.seekTo(0L)
            p.play()
        } else if (p.playWhenReady) p.pause() else p.play()
    }

    override fun release() {
        val old = player
        player = null
        old?.release()
    }
}

@androidx.media3.common.util.UnstableApi
private fun Throwable.responseCode() = generateSequence(this) { it.cause }.take(8)
    .filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode

@androidx.media3.common.util.UnstableApi
private object PreviewLoadPolicy : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val code = loadErrorInfo.exception.responseCode()
        // Retrying the same expired URL while the user waits cannot repair it.
        if (code != null && code in 400..499 && code != 408) return C.TIME_UNSET
        return super.getRetryDelayMsFor(loadErrorInfo)
    }
}

// Preview playback bypasses the editor. Observe a read-only copy of Media3's
// decoded buffers, without changing its samples, data sources or audio focus.
@androidx.media3.common.util.UnstableApi
private class PreviewRenderers(context: Context, private val drained: () -> Unit) : DefaultRenderersFactory(context) {
    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean
    ): AudioSink {
        val sink = DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(enableFloatOutput)
            .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
        if (VisualCapture.active) sink.setAudioProcessors(arrayOf(visualTap()))
        return object : ForwardingAudioSink(sink.build()) {
            private var ending = false
            private var reported = false

            override fun playToEndOfStream() {
                super.playToEndOfStream()
                ending = true
            }

            override fun isEnded(): Boolean {
                val done = super.isEnded()
                if (done && ending && !reported) {
                    reported = true
                    drained()
                }
                return done
            }

            override fun flush() {
                ending = false
                reported = false
                super.flush()
            }
        }
    }

    private fun visualTap() = TeeAudioProcessor(object : TeeAudioProcessor.AudioBufferSink {
        private var rate = 0
        private var channels = 0

        override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
            rate = sampleRateHz
            channels = if (encoding == C.ENCODING_PCM_16BIT) channelCount else 0
        }

        override fun handleBuffer(buffer: ByteBuffer) {
            if (VisualCapture.active && channels > 0 && buffer.isDirect) {
                NativeAudio.previewPcm(buffer, buffer.position(), buffer.remaining(), channels, rate)
            }
        }
    })
}
