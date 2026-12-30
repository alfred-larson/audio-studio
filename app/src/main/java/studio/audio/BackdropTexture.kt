package studio.audio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.graphics.drawable.BitmapDrawable
import android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES
import android.opengl.GLES30.*
import android.opengl.GLUtils
import android.opengl.Matrix
import android.os.Handler
import android.view.Surface
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ContentDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Owned entirely by the existing EGL thread. The decoder writes to a texture,
 * so the same snow, glass and blur passes work for every background. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class BackdropTexture(
    private val context: Context,
    private val media: BackdropMedia,
    private val handler: Handler,
    private val redraw: () -> Unit,
    private val failed: () -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + handler.asCoroutineDispatcher())
    private val video = media.kind == BackdropKind.VIDEO
    private val target = if (video) GL_TEXTURE_EXTERNAL_OES else GL_TEXTURE_2D
    // Keep photos out of the texture units used by the scene render targets,
    // blur and fluid simulation. External video has its own binding target.
    private val unit = if (video) 0 else 5
    private val texture = IntArray(1)
    private val matrix = FloatArray(16)
    private val crop = FloatArray(2)
    private var aspect = 0f
    private var stream: SurfaceTexture? = null
    private var output: Surface? = null
    private var player: ExoPlayer? = null
    private var pending = false
    private var ready = false
    private var closed = false
    private val timeout = Runnable { if (!closed && !ready) failed() }
    private fun shader(name: String) = context.assets.open("visuals/$name").bufferedReader().use { it.readText() }
    private val program = GlProgram(shader("screen.vert"),
        "#version 300 es\n" + (if (video) "#define VIDEO\n" else "") + shader("backdrop.glsl"))
    private val source = program.getUniformLocation("uSource")
    private val viewport = program.getUniformLocation("uViewport")
    private val transform = program.getUniformLocation("uMatrix")
    private val base = program.getUniformLocation("uBase")

    fun start() {
        glGenTextures(1, texture, 0)
        glActiveTexture(GL_TEXTURE0 + unit)
        glBindTexture(target, texture[0])
        if (video) setFiltering() else glTexParameteri(target, GL_TEXTURE_MAX_LEVEL, 0)
        glActiveTexture(GL_TEXTURE0)
        GlUtil.checkGlError()
        handler.postDelayed(timeout, 18_000L)
        if (video) startVideo() else loadPhoto()
    }

    private fun setFiltering() {
        glTexParameteri(target, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
        glTexParameteri(target, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(target, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(target, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
    }

    private fun loadPhoto() {
        scope.launch {
            try {
                // Coil applies EXIF rotation before upload. Limit both dimensions
                // even for very wide panoramas and skip disk and memory caches.
                val max = IntArray(1)
                glGetIntegerv(GL_MAX_TEXTURE_SIZE, max, 0)
                val size = minOf(3072, max[0])
                val request = ImageRequest.Builder(context).data(media.uri)
                    .size(size, size).scale(Scale.FIT).precision(Precision.INEXACT).allowHardware(false)
                    .bitmapConfig(Bitmap.Config.ARGB_8888)
                    .memoryCachePolicy(CachePolicy.DISABLED).diskCachePolicy(CachePolicy.DISABLED)
                    .networkCachePolicy(CachePolicy.DISABLED).build()
                val bitmap = (context.imageLoader.execute(request).drawable as? BitmapDrawable)?.bitmap
                    ?: error("No image")
                ensureActive()
                if (closed) return@launch
                glActiveTexture(GL_TEXTURE0 + unit)
                try {
                    glBindTexture(target, texture[0])
                    GLUtils.texImage2D(target, 0, bitmap, 0)
                    GlUtil.checkGlError()
                } finally {
                    glActiveTexture(GL_TEXTURE0)
                }
                aspect = bitmap.width.toFloat() / bitmap.height
                Matrix.setIdentityM(matrix, 0)
                matrix[5] = -1f
                matrix[13] = 1f
                ready = true
                handler.removeCallbacks(timeout)
                redraw()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (!closed) failed()
            }
        }
    }

    private fun startVideo() {
        val surfaceTexture = SurfaceTexture(texture[0])
        stream = surfaceTexture
        surfaceTexture.setOnFrameAvailableListener({
            if (!closed) {
                pending = true
                redraw()
            }
        }, handler)
        val surface = Surface(surfaceTexture)
        output = surface
        val decoder = ExoPlayer.Builder(context).setLooper(handler.looper).build()
        player = decoder
        // No audio decoder, focus request, captions, media session or network data source.
        decoder.trackSelectionParameters = decoder.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
        decoder.volume = 0f
        decoder.repeatMode = Player.REPEAT_MODE_ONE
        decoder.setVideoSurface(surface)
        decoder.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (closed || videoSize.width <= 0 || videoSize.height <= 0) return
                aspect = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                redraw()
            }
            override fun onPlayerError(error: PlaybackException) {
                if (!closed) failed()
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (!closed && playbackState == Player.STATE_READY &&
                    !decoder.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)) failed()
            }
        })
        val factory = ProgressiveMediaSource.Factory(DataSource.Factory { ContentDataSource(context) })
        decoder.setMediaSource(factory.createMediaSource(MediaItem.fromUri(media.uri)))
        decoder.prepare()
        decoder.play()
    }

    fun draw(width: Int, height: Int, background: Int): Boolean {
        if (pending && aspect > 0f) {
            pending = false
            glActiveTexture(GL_TEXTURE0)
            stream?.apply {
                updateTexImage()
                getTransformMatrix(matrix)
            }
            ready = true
            handler.removeCallbacks(timeout)
        }
        if (!ready) return false
        backdropCrop(aspect, width.toFloat() / height, crop)
        glActiveTexture(GL_TEXTURE0 + unit)
        glBindTexture(target, texture[0])
        // The sampled bitmap has no mip chain. Bind the level-zero filter
        // after changing the render target, including on the very first frame.
        if (!video) setFiltering()
        glActiveTexture(GL_TEXTURE0)
        program.use()
        glUniform1i(source, unit)
        glUniformMatrix4fv(transform, 1, false, matrix, 0)
        glUniform4f(viewport, 1f / width, 1f / height, crop[0], crop[1])
        glUniform3f(base, ((background shr 16) and 255) / 255f, ((background shr 8) and 255) / 255f,
            (background and 255) / 255f)
        glDrawArrays(GL_TRIANGLES, 0, 3)
        return true
    }

    fun close() {
        closed = true
        handler.removeCallbacks(timeout)
        scope.cancel()
        stream?.setOnFrameAvailableListener(null)
        runCatching { player?.release() }
        output?.release()
        stream?.release()
        glDeleteTextures(1, texture, 0)
        runCatching { program.delete() }
    }
}
