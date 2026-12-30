package studio.audio

import android.content.Context

import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import java.nio.ByteBuffer

@androidx.media3.common.util.UnstableApi
internal class OnlinePreview(
    private val context: Context,
    private val onPrepared: () -> Unit,
    private val onState: (Boolean) -> Unit,
    private val onError: (String) -> Unit
) {

    private var player: ExoPlayer? = null

    fun start(stream: OnlineStream, renewBeforePlayback: (() -> Unit)? = null) {
        release()

        val sourceFactory = DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(20000)
            .setDefaultRequestProperties(stream.headers)

        val item = MediaItem.fromUri(stream.url)

        val source = if (stream.hls) HlsMediaSource.Factory(sourceFactory).createMediaSource(item)
            else ProgressiveMediaSource.Factory(sourceFactory).createMediaSource(item)

        val builder = ExoPlayer.Builder(context.applicationContext)
        if (VisualCapture.active) builder.setRenderersFactory(PreviewRenderers(context.applicationContext))
        val preview = builder.build()

        player = preview

        preview.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build(),
            true
        )

        preview.setHandleAudioBecomingNoisy(true)

        preview.addListener(
            object : Player.Listener {
                private var started = false

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (player === preview && playbackState == Player.STATE_READY) onPrepared()
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    if (isPlaying) started = true
                    if (player === preview) onState(isPlaying)
                }

                override fun onPlayerError(error: PlaybackException) {
                    if (player !== preview) return
                    val code = generateSequence<Throwable>(error) { it.cause }.take(8)
                        .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
                        .firstOrNull()?.responseCode
                    if (code == 403 && !started && renewBeforePlayback != null) {
                        release()
                        renewBeforePlayback()
                        return
                    }
                    release()
                    onError(if (code != null) "Media response code: $code" else appText(R.string.ui_preview_failed))
                }
            }
        )

        preview.setMediaSource(source)
        preview.prepare()
        preview.play()
    }

    fun toggle() {
        val p = player ?: return

        if (p.isPlaying) {
            p.pause()
        } else {
            if (p.playbackState == Player.STATE_ENDED) p.seekTo(0L)
            p.play()
        }
    }

    fun release() {
        val old = player
        player = null
        old?.release()
        onState(false)
    }
}

// Preview playback bypasses the editor. Observe a read-only copy of Media3's
// decoded buffers, without changing its samples, data sources or audio focus.
@androidx.media3.common.util.UnstableApi
private class PreviewRenderers(context: Context) : DefaultRenderersFactory(context) {
    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean
    ): AudioSink {
        val tap = TeeAudioProcessor(object : TeeAudioProcessor.AudioBufferSink {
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
        return DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(enableFloatOutput)
            .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
            .setAudioProcessors(arrayOf(tap))
            .build()
    }
}
