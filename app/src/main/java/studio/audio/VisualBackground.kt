package studio.audio

import android.content.Context
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.widget.FrameLayout
import android.view.TextureView
import android.graphics.PixelFormat
import android.opengl.EGL14
import android.opengl.GLES30.*
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.util.Log
import android.util.LruCache
import android.view.Choreographer
import android.view.Display
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewTreeObserver
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.media3.common.C
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.UnstableApi
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.exp
import kotlin.math.roundToInt

class VisualStats {
    var status by mutableStateOf("")
        internal set
}

internal fun severeHeat(status: Int) =
    Build.VERSION.SDK_INT >= 29 && status >= PowerManager.THERMAL_STATUS_SEVERE

@Composable
internal fun thermalStatus(): Int {
    if (Build.VERSION.SDK_INT < 29) return 0
    val power = LocalView.current.context.getSystemService(PowerManager::class.java)
    var status by remember(power) { mutableIntStateOf(power.currentThermalStatus) }
    LifecycleStartEffect(power) {
        val listener = PowerManager.OnThermalStatusChangedListener { status = it }
        power.addThermalStatusListener(listener)
        onStopOrDispose { power.removeThermalStatusListener(listener) }
    }
    return status
}

internal object VisualCapture {
    @Volatile var active = false
        private set
    private var users = 0

    fun start() {
        if (++users == 1) {
            NativeAudio.enableVisuals(true)
            active = true
        }
    }

    fun stop() {
        if (--users == 0) {
            active = false
            NativeAudio.enableVisuals(false)
        }
    }
}

@Suppress("DEPRECATION")
@androidx.annotation.OptIn(UnstableApi::class)
private fun Display?.hdrTransfers(): List<Int> {
    if (this == null || Build.VERSION.SDK_INT < 33) return emptyList()
    val types = if (Build.VERSION.SDK_INT >= 34) mode.supportedHdrTypes
        else hdrCapabilities?.supportedHdrTypes ?: return emptyList()
    return buildList {
        if (Display.HdrCapabilities.HDR_TYPE_HDR10 in types || Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS in types) add(C.COLOR_TRANSFER_ST2084)
        if (Display.HdrCapabilities.HDR_TYPE_HLG in types) add(C.COLOR_TRANSFER_HLG)
    }
}

@Composable
fun StudioBackdrop(vm: StudioViewModel, thermal: Int) {
    val mode = LocalVisualMode.current
    // Leaving the animated branch releases its EGL surface and unregisters
    // the background's audio capture. No render loop runs behind this box.
    if (mode.simple) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        SideEffect {
            vm.visualStats.status = if (mode == VisualMode.COOLING) appText(R.string.ui_device_cooling_down)
                else appText(R.string.ui_power_saving)
        }
        return
    }
    val selected = vm.backdrop.selected
    val theme = LocalAppearance.current
    val appearance = remember(theme, selected) {
        // A zero-brightness wallpaper is a solid palette, even when the
        // controls still need the panel shader. Don't run an invisible effect.
        if (selected == null && theme.visuals.brightness > 0) theme
        else theme.copy(visuals = theme.visuals.copy(enabled = false, hdr = false))
    }
    // Reduce background pixel cost under heat without lowering the window refresh rate.
    val scaleLimit = when {
        thermal >= PowerManager.THERMAL_STATUS_MODERATE -> 60
        thermal >= PowerManager.THERMAL_STATUS_LIGHT -> 75
        else -> 100
    }
    val panes = LocalGlassPanes.current
    val v = appearance.visuals
    val lifecycle = LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val visible = lifecycle.value.isAtLeast(Lifecycle.State.STARTED)
    var lensFailed by remember { mutableStateOf(false) }
    var hdrFailed by remember(v.hdr, v.enabled) { mutableStateOf(false) }
    var failed by remember(v.enabled, v.style, v.hdr, selected) { mutableStateOf(false) }
    val animated = visible && (selected != null || (v.enabled && v.brightness > 0) || appearance.panelEffects) && !failed
    val display = LocalView.current.display
    val hdr = if (animated && v.enabled && v.hdr && !hdrFailed) display.hdrTransfers() else emptyList()
    // The view can outlive a style change. A deferred failure must update the
    // current style's state, even if the EGL surface was created much earlier.
    val onFailure by rememberUpdatedState<() -> Unit>({
        when {
            selected != null -> vm.backdrop.failed(selected)
            hdr.isNotEmpty() -> hdrFailed = true
            else -> failed = true
        }
    })
    // A static, sharp backdrop can share the UI display list. All moving
    // scenes and soft panels stay on the separate GL thread instead.
    val frameGlass = Build.VERSION.SDK_INT >= 33 && appearance.panelEffects &&
        !appearance.tiltActive && appearance.panelBlur == 0 && !v.enabled &&
        !appearance.sceneParticles && selected?.kind != BackdropKind.VIDEO &&
        hdr.isEmpty() && !lensFailed
    val palette = appearance.palette
    val tint = when {
        !animated -> 1f
        selected != null -> 1f - v.brightness.coerceIn(10, 100) * .01f
        !v.enabled -> 0f
        else -> 1f - v.brightness * (if (appearance.dark) .01f else .008f)
    }
    val brush = remember(palette, tint) { palette.backgroundBrush(tint) }
    Box(Modifier.fillMaxSize()) {
        if (animated) {
            if (v.enabled && v.response > 0) {
                LifecycleStartEffect(vm) {
                    VisualCapture.start()
                    onStopOrDispose { VisualCapture.stop() }
                }
            }
            key(hdr, frameGlass, selected) {
                AndroidView(
                    modifier = Modifier.matchParentSize(),
                    factory = { context ->
                        BackgroundSurface(context, selected, vm.backdrop).also {
                            it.initialize(appearance, hdr, vm.visualStats, panes, frameGlass) {
                                if (frameGlass) lensFailed = true else onFailure()
                            }
                        }
                    },
                    onRelease = { it.release() },
                    update = { it.configure(appearance, scaleLimit) }
                )
            }
        } else {
            SideEffect {
                vm.visualStats.status = if (failed) appText(R.string.ui_static_background_opengl_unavailable) else ""
            }
        }
        Box(Modifier.matchParentSize().background(brush))
        BackgroundParticles(
            enabled = visible && appearance.particles,
            style = appearance.particleStyle,
            palette = appearance.palette,
            densityPercent = appearance.particleDensity,
            speedPercent = appearance.particleSpeed,
            fps = v.fps,
            scene = if (animated && appearance.sceneParticles) panes else null,
            modifier = Modifier.matchParentSize()
        )
    }
}

// A lens must sample the entire scene, including every kind of particle.
// A Canvas fallback is only needed when there is no active GL scene.
internal val Appearance.sceneParticles get() = particles && (panelEffects || visuals.enabled)

// Keep the window buffers at the View's size. Only an internal render target
// changes resolution under load. Text and controls never enter this pass.
@androidx.annotation.OptIn(UnstableApi::class)
private class BackgroundSurface(
    context: Context,
    private val media: BackdropMedia?,
    private val store: BackdropStore
) : FrameLayout(context), SurfaceHolder.Callback,
    TextureView.SurfaceTextureListener {
    private var screen: SurfaceView? = null
    private var texture: TextureView? = null
    private var suppliedSurface: Surface? = null
    private var lens: FrameGlass? = null
    private var disposed = false
    private lateinit var appearance: Appearance
    private var hdr = emptyList<Int>()
    private lateinit var stats: VisualStats
    private lateinit var panes: GlassPanes
    private lateinit var fallback: () -> Unit
    private var renderer: BackgroundRenderer? = null
    private var scalePercent = 100
    private var scaleLimit = 100
    private var streak = 0
    private var boundsPending = false
    private val poseChanged: () -> Unit = {
        if (texture == null && appearance.panelEffects &&
            !appearance.visuals.enabled && !appearance.sceneParticles) {
            // Animated scenes already sample the latest pose at vsync.
            renderer?.redraw()
        }
    }
    // Compose can move a whole list while reusing the AndroidView's display
    // list. Its dispatchDraw is therefore not a frame boundary for glass.
    // Submit positions before the window draws. A single main-queue callback
    // also covers changes during draw (control lenses) and cached traversals.
    private var windowTree: ViewTreeObserver? = null
    private val beforeDraw = ViewTreeObserver.OnPreDrawListener {
        submitBounds()
        true
    }
    private var posted = false
    private val afterLayout = Runnable {
        posted = false
        submitBounds()
    }
    private val boundsChanged: () -> Unit = {
        if (!disposed && renderer != null) {
            boundsPending = true
            if (!posted) posted = post(afterLayout)
        }
    }

    fun initialize(options: Appearance, useHdr: List<Int>, diagnostics: VisualStats,
                   glass: GlassPanes, frameGlass: Boolean, onFailure: () -> Unit) {
        appearance = options
        hdr = useHdr
        stats = diagnostics
        panes = glass
        fallback = onFailure
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        isFocusable = false
        isClickable = false
        if (Build.VERSION.SDK_INT >= 33 && frameGlass) {
            try {
                lens = FrameGlass(context.assets)
                texture = TextureView(context).also {
                    it.isOpaque = true
                    it.surfaceTextureListener = this
                    addView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
                }
            } catch (error: Exception) {
                rejectLens(error)
            }
        } else {
            screen = SurfaceView(context).also {
                it.holder.setFormat(if (hdr.isNotEmpty()) PixelFormat.RGBA_1010102 else PixelFormat.RGBA_8888)
                it.holder.addCallback(this)
                if (hdr.isNotEmpty() && Build.VERSION.SDK_INT >= 35) runCatching { it.setDesiredHdrHeadroom(2f) }
                addView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            }
        }
    }

    private fun rejectLens(error: Exception) {
        Log.w("StudioVisuals", "Frame glass unavailable, switching to GLES", error)
        post { if (!disposed) fallback() }
    }

    private fun submitBounds() {
        if (!boundsPending || disposed || renderer == null) return
        boundsPending = false
        val snapshot = panes.publish()
        if (texture != null && Build.VERSION.SDK_INT >= 33) {
            try {
                lens?.apply(this, snapshot, appearance)
            } catch (error: Exception) {
                rejectLens(error)
            }
        } else if (!appearance.visuals.enabled && !appearance.sceneParticles) {
            renderer?.redraw()
        }
    }

    fun configure(next: Appearance, maxScale: Int) {
        if (appearance === next && scaleLimit == maxScale) return
        val fpsChanged = appearance.visuals.fps != next.visuals.fps ||
            appearance.visuals.enabled != next.visuals.enabled || appearance.particles != next.particles
        val resolutionChanged = appearance.visuals.nativeResolution != next.visuals.nativeResolution || scaleLimit != maxScale
        appearance = next
        scaleLimit = maxScale
        renderer?.appearance = next
        if (texture != null) boundsChanged()
        renderer?.redraw()
        if (fpsChanged || resolutionChanged) {
            streak = 0
            scalePercent = maxScale
            resize(width, height)
            requestRate()
        }
    }

    private fun requestRate() {
        val surface = suppliedSurface ?: screen?.holder?.surface ?: return
        if (Build.VERSION.SDK_INT >= 30 && surface.isValid) {
            runCatching {
                val rate = if ((appearance.visuals.enabled || appearance.particles) && appearance.visuals.fps == 120) 120f else 0f
                surface.setFrameRate(rate, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT)
            }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        resize(w, h)
    }

    private fun resize(w: Int, h: Int) {
        if (w < 1 || h < 1 || disposed) return
        // SurfaceView supplies its first valid dimensions in surfaceChanged.
        val surface = suppliedSurface ?: screen?.holder?.surface?.takeIf { renderer != null } ?: return
        if (!surface.isValid) return
        attachScene(surface, w, h)
        if (texture != null) boundsChanged()
    }

    private fun report(fps: Int, w: Int, h: Int, transfer: Int) {
        val screen = display
        val mode = when {
            transfer == C.COLOR_TRANSFER_ST2084 -> appText(R.string.ui_hdr_bt_2020_pq_10_bit)
            transfer == C.COLOR_TRANSFER_HLG -> appText(R.string.ui_hdr_bt_2020_hlg_10_bit)
            appearance.visuals.hdr -> if (screen.hdrTransfers().isEmpty()) appText(R.string.ui_sdr_display_doesnt_report_hdr10_hlg)
                else appText(R.string.ui_sdr_egl_didnt_provide_10_bit_hdr)
            else -> "SDR"
        }
        val headroom = if (transfer != C.COLOR_TRANSFER_SDR && Build.VERSION.SDK_INT >= 34 && screen?.isHdrSdrRatioAvailable == true) {
            String.format(Locale.getDefault(), " · HDR/SDR ×%.2f", screen.hdrSdrRatio)
        } else ""
        val rate = if (fps == 0) appText(R.string.ui_static_background) else "$fps FPS"
        val glass = if (texture != null) " · AGSL" else ""
        stats.status = "$mode · $w × $h · $rate$headroom$glass"
        if (appearance.visuals.nativeResolution || scaleLimit < 100 || !appearance.visuals.enabled) return
        val target = minOf(appearance.visuals.fps.toFloat(), screen?.refreshRate ?: 60f)
        streak = when {
            fps < target * .88f -> minOf(streak, 0) - 1
            fps >= target * .98f -> maxOf(streak, 0) + 1
            else -> 0
        }
        val next = when {
            streak <= -3 -> maxOf(75, scalePercent - 5)
            streak >= 6 -> minOf(100, scalePercent + 5)
            else -> scalePercent
        }
        if (next != scalePercent) {
            scalePercent = next
            streak = 0
            resize(width, height)
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        requestRate()
        stats.status = appText(R.string.ui_preparing_background)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        attachScene(holder.surface, width, height)
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        if (disposed) return
        suppliedSurface = Surface(surface)
        stats.status = appText(R.string.ui_preparing_background)
        requestRate()
        resize(width, height)
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) =
        resize(width, height)

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        detachScene()
        return true
    }

    private fun attachScene(surface: Surface, width: Int, height: Int) {
        if (width <= 0 || height <= 0 || disposed) return
        val worker = renderer ?: BackgroundRenderer(context.applicationContext, surface, hdr, appearance, panes, texture == null,
            media = media,
            onMedia = { source, success -> post {
                if (renderer === source && media != null) {
                    if (success) store.shown(media) else store.failed(media)
                }
            } },
            onReport = { source, fps, w, h, transfer ->
                post { if (renderer === source) report(fps, w, h, transfer) }
            },
            onFailure = { source -> post { if (renderer === source) fallback() } }
        ).also {
            renderer = it
            windowTree = viewTreeObserver.also { it.addOnPreDrawListener(beforeDraw) }
            panes.onBoundsChanged = boundsChanged
            panes.onPoseChanged = poseChanged
            if (texture == null) panes.publish() else boundsChanged()
        }
        worker.resize(width, height, this.width.coerceAtLeast(1) / resources.displayMetrics.density, scalePercent)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) = detachScene()

    fun release() {
        disposed = true
        screen?.holder?.removeCallback(this)
        texture?.surfaceTextureListener = null
        detachScene()
    }

    private fun detachScene() {
        val old = renderer
        renderer = null
        // A detached view can already return a different observer.
        windowTree?.takeIf { it.isAlive }?.removeOnPreDrawListener(beforeDraw)
        windowTree = null
        removeCallbacks(afterLayout)
        posted = false
        boundsPending = false
        if (panes.onBoundsChanged === boundsChanged) panes.onBoundsChanged = null
        if (panes.onPoseChanged === poseChanged) panes.onPoseChanged = null
        old?.stop()
        suppliedSurface?.release()
        suppliedSurface = null
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
private class BackgroundRenderer(
    private val app: Context,
    private val surface: Surface,
    private val hdr: List<Int>,
    @Volatile var appearance: Appearance,
    private val panes: GlassPanes,
    private val bakeGlass: Boolean,
    private val media: BackdropMedia?,
    private val onMedia: (BackgroundRenderer, Boolean) -> Unit,
    private val onReport: (BackgroundRenderer, Int, Int, Int, Int) -> Unit,
    private val onFailure: (BackgroundRenderer) -> Unit
) : Choreographer.FrameCallback {
    private val assets = app.assets
    private var backdrop: BackdropTexture? = null
    private var firstMediaFrame = true
    private val thread = HandlerThread("Studio-visuals").apply { start() }
    private val handler = Handler(thread.looper)
    private var display = EGL14.EGL_NO_DISPLAY
    private var context = EGL14.EGL_NO_CONTEXT
    private var window = EGL14.EGL_NO_SURFACE
    private var outputWidth = 0
    private var outputHeight = 0
    private var resolution = 100
    private var verifySize = 0
    private val eglSize = IntArray(2)
    private var width = 0
    private var height = 0
    private var widthDp = 0f
    private var previous = 0L
    private var next = 0L
    private var start = 0L
    private var frames = 0
    private var time = 0.0
    private var lastSound = 0L
    private var lastBass = 0f
    private var pulseAt = 0L
    private var pulseStrength = 0f
    private var pulseAge = 2f
    private var transfer = C.COLOR_TRANSFER_SDR
    private val input = FloatArray(7)
    private val audio = FloatArray(input.size)
    private val motion = LiquidMotion()
    private val programs = object : LruCache<String, Program>(3) {
        override fun entryRemoved(evicted: Boolean, key: String, oldValue: Program, newValue: Program?) {
            runCatching { oldValue.gl.delete() }
        }
    }
    private val fluids = mutableMapOf<VisualVersion, FluidMetal>()
    private var fluidUnavailable = false
    private var lens: GlProgram? = null
    private var blur: PanelBlur? = null
    private var particles: GlProgram? = null
    private val particleUniforms = IntArray(4)
    private var snowTexture = 0
    private val sprites = FloatArray(95 * 4)
    private val lensUniforms = IntArray(11)
    private var nodes = 0
    private var texture = 0
    private var framebuffer = 0
    private var textureWidth = 0
    private var textureHeight = 0
    private var current = appearance.visuals
    private var incoming: VisualOptions? = null
    private var fade = 0f
    private var scheduled = false
    @Volatile private var stopped = false

    private var renderedBounds: FloatArray? = null
    // Geometry changes must not submit another buffer between two vsyncs.
    // The animation loop consumes the latest layout directly. A static
    // backdrop only needs to wake once, even during a burst of updates.
    private val requestFrame = Runnable { scheduleFrame() }

    fun redraw() {
        handler.removeCallbacks(requestFrame)
        handler.post(requestFrame)
    }

    private fun scheduleFrame(delayMs: Long = 0) {
        if (scheduled || stopped || window == EGL14.EGL_NO_SURFACE) return
        scheduled = true
        Choreographer.getInstance().postFrameCallbackDelayed(this, delayMs)
    }

    private fun setOutput(w: Int, h: Int) {
        outputWidth = w
        outputHeight = h
        width = maxOf(1, w * resolution / 100)
        height = maxOf(1, h * resolution / 100)
    }

    private fun verifyWindowSize(): Boolean {
        if (!EGL14.eglQuerySurface(display, window, EGL14.EGL_WIDTH, eglSize, 0) ||
            !EGL14.eglQuerySurface(display, window, EGL14.EGL_HEIGHT, eglSize, 1)) return false
        val w = eglSize[0]
        val h = eglSize[1]
        if (w < 1 || h < 1 || (w == outputWidth && h == outputHeight)) return false
        setOutput(w, h)
        return true
    }

    fun resize(w: Int, h: Int, dp: Float, percent: Int) {
        handler.post {
            if (stopped) return@post
            try {
                resolution = percent
                setOutput(w, h)
                widthDp = dp
                if (window == EGL14.EGL_NO_SURFACE) {
                    display = GlUtil.getDefaultEglDisplay()
                    val config = arrayOfNulls<android.opengl.EGLConfig>(1)
                    val count = IntArray(1)
                    val red = if (hdr.isEmpty()) 8 else 10
                    val attrs = intArrayOf(
                        EGL14.EGL_RENDERABLE_TYPE, 0x40, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                        EGL14.EGL_RED_SIZE, red, EGL14.EGL_GREEN_SIZE, red, EGL14.EGL_BLUE_SIZE, red,
                        EGL14.EGL_ALPHA_SIZE, if (hdr.isEmpty()) 8 else 2, EGL14.EGL_NONE
                    )
                    check(EGL14.eglChooseConfig(display, attrs, 0, config, 0, 1, count, 0) && count[0] > 0) { "No GLES 3 EGL config for RGBA $red" }
                    context = EGL14.eglCreateContext(display, config[0], EGL14.EGL_NO_CONTEXT,
                        intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
                    check(context != EGL14.EGL_NO_CONTEXT)
                    for (candidate in hdr.ifEmpty { listOf(C.COLOR_TRANSFER_SDR) }) {
                        val space = when (candidate) {
                            C.COLOR_TRANSFER_ST2084 -> intArrayOf(0x309d, 0x3340, EGL14.EGL_NONE)
                            C.COLOR_TRANSFER_HLG -> intArrayOf(0x309d, 0x3540, EGL14.EGL_NONE)
                            else -> intArrayOf(EGL14.EGL_NONE)
                        }
                        window = EGL14.eglCreateWindowSurface(display, config[0], surface, space, 0)
                        if (window != EGL14.EGL_NO_SURFACE) {
                            transfer = candidate
                            break
                        }
                        Log.w("StudioVisuals", "EGL transfer $candidate: 0x${EGL14.eglGetError().toString(16)}")
                    }
                    check(window != EGL14.EGL_NO_SURFACE) { "No EGL window for transfers $hdr" }
                    GlUtil.focusEglSurface(display, context, window, w, h)
                    if (media != null) {
                        backdrop = BackdropTexture(app, media, handler, { scheduleFrame() }, { onMedia(this, false) })
                        backdrop?.start()
                    }
                    if (hdr.isNotEmpty()) {
                        val bits = IntArray(1)
                        glGetIntegerv(GL_RED_BITS, bits, 0)
                        check(bits[0] >= 10) { "EGL window is ${bits[0]}-bit" }
                    }
                }
                // During rotation the consumer may still be showing the last
                // pre-rotation buffer. Verify again as the new buffers arrive.
                verifyWindowSize()
                verifySize = 3
                next = 0L
                scheduleFrame()
            } catch (error: Exception) {
                fail(error)
            }
        }
    }

    private fun fail(error: Exception) {
        if (stopped) return
        Log.e("StudioVisuals", "Background surface unavailable", error)
        onFailure(this)
    }

    override fun doFrame(now: Long) {
        scheduled = false
        if (stopped) return
        val a = appearance
        val options = a.visuals
        val animated = options.enabled || a.sceneParticles
        try {
            val bounds = panes.bounds
            val layoutChanged = bakeGlass && a.panelEffects && renderedBounds !== bounds
            if (!animated || layoutChanged || now + 400_000L >= next) {
                val interval = 1_000_000_000L / options.fps
                next = (if (layoutChanged || now - next > interval * 2) now else next) + interval
                val dt = if (previous == 0L) 0f else ((now - previous) * 1e-9f).coerceIn(0f, .067f)
                previous = now
                if (options.enabled && options.response > 0 && NativeAudio.readVisuals(input)) {
                    lastSound = now
                    if (input[6] > .30f && input[6] - lastBass > .10f && now - pulseAt > 125_000_000L) {
                        pulseAt = now
                        pulseStrength = input[6]
                    }
                    lastBass = input[6]
                }
                if (now - lastSound > 48_000_000L) input.fill(0f)
                val rise = 1f - exp(-dt / .016f)
                val release = 1f - exp(-dt / .095f)
                for (i in audio.indices) {
                    val target = input[i] * options.response * .01f
                    val blend = when {
                        i == 6 -> if (target > audio[i]) rise else release
                        i == 4 || i == 5 || target < audio[i] -> release
                        else -> rise
                    }
                    audio[i] += (target - audio[i]) * blend
                }
                time += dt * (options.speed * .01f) * (.78f + .24f * audio[1] + .17f * audio[3])
                if (options.enabled && (options.style == VisualStyle.PRISM || options.style == VisualStyle.ONYX ||
                        current.style == VisualStyle.PRISM || current.style == VisualStyle.ONYX)) {
                    motion.advance(dt, options.speed * .01f, audio)
                }
                if (a.badTrip && options.enabled && a.animations) {
                    panes.tripPhase.floatValue = tripPhase(time, audio[1], audio[6])
                }
                pulseAge = ((now - pulseAt) * 1e-9f).coerceIn(0f, 2f)
                if (options.enabled && (options.simulated || current.simulated || incoming?.simulated == true)) {
                    if (options.simulated && !fluidUnavailable && options.version !in fluids) {
                        try {
                            val turbulent = options.version == VisualVersion.TURBULENT
                            val shader = if (turbulent) "fluid-step614.glsl" else "fluid-step.glsl"
                            fluids[options.version] = FluidMetal(source("screen.vert"), source(shader), width, height, turbulent)
                        } catch (error: Exception) {
                            Log.w("StudioVisuals", "Fluid targets unavailable; using procedural metal", error)
                            // A lost context can keep returning errors. Let the
                            // render loop's failure handler release it in that case.
                            var pending = 0
                            while (glGetError() != GL_NO_ERROR) {
                                check(++pending < 16) { "Persistent OpenGL errors after fluid setup" }
                            }
                            fluidUnavailable = true
                        }
                    }
                    val speed = options.speed * .01f
                    if (options.simulated) fluids[options.version]?.advance(dt, speed, audio)
                    if (current.simulated && (!options.simulated || current.version != options.version)) {
                        fluids[current.version]?.advance(dt, speed, audio)
                    }
                }
                renderedBounds = bounds
                val glass = bakeGlass && a.panelEffects && bounds.size >= GLASS_HEADER + FLOATS_PER_PANE && bounds[0] > 0f && bounds[1] > 0f
                val scaled = width != outputWidth || height != outputHeight
                if (glass || scaled) bindScene() else {
                    glBindFramebuffer(GL_FRAMEBUFFER, 0)
                    if (texture != 0) releaseScene()
                }
                glDisable(GL_SCISSOR_TEST)
                glViewport(0, 0, width, height)
                glClear(GL_COLOR_BUFFER_BIT)
                val drewMedia = backdrop?.draw(width, height, a.palette.start) == true
                if (!drewMedia) drawTransition(a, dt)
                if (incoming == null && fluids.isNotEmpty() && (!options.enabled || !options.simulated || fluids.size > 1)) {
                    fluids.entries.removeAll { (version, fluid) ->
                        val unused = !options.enabled || !options.simulated || version != options.version
                        if (unused) fluid.close()
                        unused
                    }
                }
                if (a.sceneParticles) panes.particles?.let { drawParticles(it, a, dt) }
                if (glass) drawGlass(a, bounds)
                else if (scaled) {
                    glBindFramebuffer(GL_DRAW_FRAMEBUFFER, 0)
                    glBlitFramebuffer(0, 0, width, height, 0, 0, outputWidth, outputHeight,
                        GL_COLOR_BUFFER_BIT, GL_LINEAR)
                    glBindFramebuffer(GL_FRAMEBUFFER, 0)
                }
                if (stopped) return
                check(EGL14.eglSwapBuffers(display, window)) { "EGL swap: ${EGL14.eglGetError()}" }
                if (firstMediaFrame && drewMedia) {
                    firstMediaFrame = false
                    onMedia(this, true)
                    // A still image can be uploaded before the SurfaceView
                    // finishes its first layout. Present once more, then idle.
                    if (!animated && media?.kind == BackdropKind.PHOTO) scheduleFrame()
                }
                if (verifySize > 0) {
                    verifySize--
                    if (verifyWindowSize() && !animated) scheduleFrame()
                }
                if (!animated) {
                    onReport(this, 0, width, height, transfer)
                    start = 0L
                    frames = 0
                    return
                }
                if (start == 0L) start = now else frames++
                if (now - start >= 1_000_000_000L) {
                    onReport(this, (frames * 1e9 / (now - start)).roundToInt(), width, height, transfer)
                    start = now
                    frames = 0
                }
            }
            // Static glass only needs a new frame when its bounds or appearance change.
            scheduleFrame(maxOf(0L, (next - System.nanoTime()) / 1_000_000L - 16L))
        } catch (error: Exception) {
            fail(error)
        }
    }

    private fun drawTransition(a: Appearance, dt: Float) {
        val duration = if (a.visuals.enabled) a.duration(420) else 0
        val options = a.visuals
        if (duration == 0) {
            incoming = null
            current = options
        } else if (incoming != null && options.sameEffect(current)) {
            // Reverse the same blend in place when the previous swatch is tapped again.
            current = checkNotNull(incoming)
            incoming = options
            fade = 1f - fade
        } else {
            val showing = incoming ?: current
            if (!options.sameEffect(showing)) {
                if (incoming != null && fade > .5f) current = showing
                incoming = options
                fade = 0f
            }
        }
        draw(current, a)
        val target = incoming ?: return
        fade = minOf(1f, fade + dt * 1000 / duration)
        val alpha = fade * fade * (3 - 2 * fade)
        glEnable(GL_BLEND)
        glBlendColor(0f, 0f, 0f, alpha)
        glBlendFunc(GL_CONSTANT_ALPHA, GL_ONE_MINUS_CONSTANT_ALPHA)
        draw(target, a)
        glDisable(GL_BLEND)
        if (fade >= 1f) {
            current = target
            incoming = null
        }
    }

    private fun source(file: String) = assets.open("visuals/$file").bufferedReader().use { it.readText() }

    private fun releaseScene() {
        blur?.close()
        blur = null
        glDeleteFramebuffers(1, intArrayOf(framebuffer), 0)
        glDeleteTextures(1, intArrayOf(texture), 0)
        framebuffer = 0
        texture = 0
        textureWidth = 0
        textureHeight = 0
    }

    private fun bindScene() {
        if (texture == 0) {
            val id = IntArray(1)
            glGenTextures(1, id, 0)
            texture = id[0]
            glGenFramebuffers(1, id, 0)
            framebuffer = id[0]
            glBindTexture(GL_TEXTURE_2D, texture)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        }
        glBindFramebuffer(GL_FRAMEBUFFER, framebuffer)
        if (width != textureWidth || height != textureHeight) {
            val wide = transfer != C.COLOR_TRANSFER_SDR
            glBindTexture(GL_TEXTURE_2D, texture)
            glTexImage2D(GL_TEXTURE_2D, 0, if (wide) GL_RGB10_A2 else GL_RGBA8, width, height, 0,
                GL_RGBA, if (wide) GL_UNSIGNED_INT_2_10_10_10_REV else GL_UNSIGNED_BYTE, null)
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0)
            check(glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE)
            textureWidth = width
            textureHeight = height
        }
    }

    private fun drawParticles(physics: ParticlePhysics, a: Appearance, dt: Float) {
        val count = physics.count(a.particleDensity)
        physics.advance(dt * a.particleSpeed * .01f, widthDp, widthDp * height / width, count,
            panes.gravity, panes.scrollDp, dt)
        for (i in 0 until count) {
            val p = physics.particles[i]
            sprites[i * 4] = p.x
            sprites[i * 4 + 1] = p.y
            val flake = physics.style == ParticleStyle.SNOW && p.crystal >= 0
            sprites[i * 4 + 2] = p.radius / widthDp * (if (flake) -1f else 1f)
            sprites[i * 4 + 3] = when {
                flake -> SnowCrystals.pose(p.crystal, p.sway, p.alpha)
                physics.style == ParticleStyle.PIXELS -> PixelStar.frames[p.starFrame] + p.alpha * .5f
                else -> p.alpha
            }
        }
        val dark = a.dark
        val program = particles ?: GlProgram(source("particles.vert"), source("particles.frag")).also {
            it.use()
            particleUniforms[0] = it.getUniformLocation("uSprites[0]")
            particleUniforms[1] = it.getUniformLocation("uStyle")
            particleUniforms[2] = it.getUniformLocation("uSize")
            particleUniforms[3] = it.getUniformLocation("uColor")
            glUniform1i(it.getUniformLocation("uSnow"), 5)
            particles = it
        }
        if (physics.style == ParticleStyle.SNOW && snowTexture == 0) {
            // Dedicated unit, like the immutable scene noise on unit 4.
            val id = IntArray(1)
            glGenTextures(1, id, 0)
            snowTexture = id[0]
            glActiveTexture(GL_TEXTURE5)
            glBindTexture(GL_TEXTURE_2D, snowTexture)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
            android.opengl.GLUtils.texImage2D(GL_TEXTURE_2D, 0, SnowCrystals.atlas, 0)
            glGenerateMipmap(GL_TEXTURE_2D)
            glActiveTexture(GL_TEXTURE0)
        }
        program.use()
        glUniform4fv(particleUniforms[0], count, sprites, 0)
        glUniform1i(particleUniforms[1], physics.style.code)
        glUniform2f(particleUniforms[2], width.toFloat(), height.toFloat())
        val color = particleUniforms[3]
        // The scene is already encoded; use SDR white (203 nits) for HDR particles.
        when (transfer) {
            C.COLOR_TRANSFER_ST2084 -> if (dark) glUniform3f(color, .581f, .581f, .581f) else glUniform3f(color, .362f, .382f, .437f)
            C.COLOR_TRANSFER_HLG -> if (dark) glUniform3f(color, .75f, .75f, .75f) else glUniform3f(color, .348f, .382f, .489f)
            else -> {
                val rgb = physics.style.rgb(a.palette)
                glUniform3f(color, (rgb shr 16) / 255f, (rgb shr 8 and 255) / 255f, (rgb and 255) / 255f)
            }
        }
        glEnable(GL_BLEND)
        glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ZERO, GL_ONE)
        glDrawArraysInstanced(GL_TRIANGLE_STRIP, 0, 4, count)
        glDisable(GL_BLEND)
    }

    private fun drawGlass(a: Appearance, bounds: FloatArray) {
        val radius = a.blurDp * minOf(width / bounds[0], height / bounds[1])
        val filtered = if (radius > 0f) {
            val filter = blur ?: PanelBlur(source("screen.vert"), source("panel-blur.frag"),
                transfer != C.COLOR_TRANSFER_SDR).also { blur = it }
            filter.filter(texture, width, height, radius)
        } else {
            blur?.close()
            blur = null
            texture
        }
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
        glViewport(0, 0, outputWidth, outputHeight)
        val program = lens ?: GlProgram(source("glass.vert"), source("glass.glsl")).also {
            lensUniforms[0] = it.getUniformLocation("uLayout")
            lensUniforms[1] = it.getUniformLocation("iResolution")
            lensUniforms[2] = it.getUniformLocation("uOptics")
            lensUniforms[3] = it.getUniformLocation("uPanels[0]")
            lensUniforms[4] = it.getUniformLocation("uClip[0]")
            lensUniforms[5] = it.getUniformLocation("uFiltered")
            lensUniforms[6] = it.getUniformLocation("uLean")
            lensUniforms[7] = it.getUniformLocation("uRotation")
            lensUniforms[8] = it.getUniformLocation("uProfile[0]")
            lensUniforms[9] = it.getUniformLocation("uAnchor[0]")
            lensUniforms[10] = it.getUniformLocation("uFade")
            lens = it
        }
        program.use()
        val count = (bounds.size - GLASS_HEADER) / FLOATS_PER_PANE
        glUniform4f(lensUniforms[0], bounds[0], bounds[1], a.radius.toFloat(), count.toFloat())
        glUniform2f(lensUniforms[1], outputWidth.toFloat(), outputHeight.toFloat())
        if (a.liquidGlass) glUniform4f(lensUniforms[2], a.glassDepth * .01f, a.glassDispersion * .01f,
            a.glassHighlights * if (transfer == C.COLOR_TRANSFER_SDR) .0038f else .0012f, a.glassRimWidth.toFloat())
        else glUniform4f(lensUniforms[2], 0f, 0f, 0f, 0f)
        glUniform2f(lensUniforms[10], bounds[2], bounds[3])
        glUniform4fv(lensUniforms[3], count, bounds, GLASS_HEADER)
        glUniform4fv(lensUniforms[4], count, bounds, GLASS_HEADER + count * 4)
        glUniform2fv(lensUniforms[8], count, bounds, GLASS_HEADER + count * 8)
        glUniform3fv(lensUniforms[9], count, bounds, GLASS_HEADER + count * 10)
        val pose = panes.pose
        glUniform3f(lensUniforms[6], pose.shiftX, pose.px, pose.py)
        glUniform3f(lensUniforms[7], pose.xx, pose.yx, pose.yy)
        glActiveTexture(GL_TEXTURE0)
        glBindTexture(GL_TEXTURE_2D, texture)
        glActiveTexture(GL_TEXTURE1)
        glBindTexture(GL_TEXTURE_2D, filtered)
        glUniform1i(lensUniforms[5], 1)
        glActiveTexture(GL_TEXTURE0)
        // One instanced draw, including all visible control lenses.
        glDrawArraysInstanced(GL_TRIANGLE_STRIP, 0, 4, count + 1)
    }

    // Units 0–3 belong to the scene and fluid simulation. This texture stays
    // immutable and bound to unit 4 for the lifetime of this EGL context.
    private fun ensureNodes() {
        if (nodes != 0) return
        val id = IntArray(1)
        glGenTextures(1, id, 0)
        nodes = id[0]
        glActiveTexture(GL_TEXTURE4)
        glBindTexture(GL_TEXTURE_2D, nodes)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA16F, SceneNoise.SIZE, SceneNoise.SIZE,
            0, GL_RGBA, GL_FLOAT, SceneNoise.pixels())
        glActiveTexture(GL_TEXTURE0)
        GlUtil.checkGlError()
    }

    private fun draw(options: VisualOptions, a: Appearance) {
        val fluid = if (options.simulated && a.visuals.enabled) fluids[options.version] else null
        val key = when {
            !a.visuals.enabled -> "static"
            options.simulated && fluid == null -> "mercury"
            else -> options.shader
        }
        val program = programs.get(key) ?: run {
            val define = when (transfer) {
                C.COLOR_TRANSFER_ST2084 -> "\n#define OUTPUT_HDR\n"
                C.COLOR_TRANSFER_HLG -> "\n#define OUTPUT_HDR\n#define OUTPUT_HLG\n"
                else -> "\n"
            }
            val shader = source("common.glsl") + define + source("$key.glsl") + "\n" + source("finish.glsl")
            Program(GlProgram(source("screen.vert"), shader), key).also {
                if (it.nodes >= 0) ensureNodes()
                programs.put(key, it)
            }
        }
        fluid?.bind()
        program.draw(width, height, time, options.style.presets[options.preset], audio, motion.values,
            a, pulseAge, pulseStrength, fluid?.fraction ?: 0f)
    }

    fun stop() {
        stopped = true
        val done = CountDownLatch(1)
        handler.post {
            try {
                Choreographer.getInstance().removeFrameCallback(this)
                backdrop?.close()
                programs.evictAll()
                if (nodes != 0) glDeleteTextures(1, intArrayOf(nodes), 0)
                if (snowTexture != 0) glDeleteTextures(1, intArrayOf(snowTexture), 0)
                if (texture != 0) releaseScene()
                runCatching { lens?.delete() }
                runCatching { particles?.delete() }
                for (fluid in fluids.values) fluid.close()
                if (display != EGL14.EGL_NO_DISPLAY) {
                    // This display is shared with Android's UI renderer.
                    EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                    if (window != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, window)
                    if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                    EGL14.eglReleaseThread()
                }
            } finally {
                thread.quitSafely()
                done.countDown()
            }
        }
        // SurfaceHolder requires rendering to finish before surfaceDestroyed returns.
        done.await(800, TimeUnit.MILLISECONDS)
    }

    private class Program(val gl: GlProgram, val key: String) {
        val nodes = gl.getUniformLocation("uNodes")
        private val drift = gl.getUniformLocation("uDrift")
        private val offsets = FloatArray(4)
        private val resolution = gl.getUniformLocation("iResolution")
        private val time = gl.getUniformLocation("iTime")
        private val response = gl.getUniformLocation("uAudio")
        private val stereo = gl.getUniformLocation("uStereo")
        private val beat = gl.getUniformLocation("uBeat")
        private val flow = gl.getUniformLocation("uFlow")
        private val ripple = gl.getUniformLocation("uRipple")
        private val liquid = gl.getUniformLocation("uLiquid")
        private val previous = gl.getUniformLocation("uPrevious")
        private val fraction = gl.getUniformLocation("uFraction")
        private val tints = IntArray(3) { gl.getUniformLocation("uTints[$it]") }
        private val grade = gl.getUniformLocation("uGrade")
        private val night = gl.getUniformLocation("uNight")
        private var colors: Appearance? = null
        private val material = gl.getUniformLocation("uParams")
        private val first = gl.getUniformLocation("uColorA")
        private val second = gl.getUniformLocation("uColorB")
        private val third = gl.getUniformLocation("uColorC")
        private val fourth = gl.getUniformLocation("uColorD")
        private var bound: VisualPreset? = null

        private fun color(location: Int, rgb: Int) {
            glUniform3f(location, (rgb shr 16) / 255f, (rgb shr 8 and 255) / 255f, (rgb and 255) / 255f)
        }

        private fun bindTheme(a: Appearance) {
            val p = a.palette
            val v = a.visuals
            glUniform1f(night, if (a.dark) 1f else 0f)
            val hsv = FloatArray(3)
            for ((i, rgb) in intArrayOf(p.start, p.accent, if (p.gradient == GradientMode.SOLID) p.start else p.end).withIndex()) {
                Color.colorToHSV(rgb, hsv)
                hsv[1] = minOf(.92f, 1.65f * hsv[1])
                hsv[2] = 1f
                color(tints[i], Color.HSVToColor(hsv) and 0xffffff)
            }
            val angle = Math.toRadians(v.hue.toDouble())
            glUniform3f(grade, if (v.matchTheme) 1f else 0f, kotlin.math.cos(angle).toFloat(), kotlin.math.sin(angle).toFloat())
            colors = a
        }

        fun draw(w: Int, h: Int, phase: Double, preset: VisualPreset, sound: FloatArray, motion: FloatArray,
                 a: Appearance, pulseAge: Float, pulseStrength: Float, blend: Float) {
            gl.use()
            if (key == "static") {
                if (colors !== a) {
                    val p = a.palette
                    color(first, p.start)
                    color(second, p.end)
                    glUniform4f(material, p.gradient.ordinal.toFloat(), 0f, 0f, 0f)
                    colors = a
                }
                glUniform2f(resolution, w.toFloat(), h.toFloat())
                glDrawArrays(GL_TRIANGLES, 0, 3)
                return
            }
            if (colors !== a) bindTheme(a)
            if (bound !== preset) {
                color(first, preset.first)
                color(second, preset.second)
                color(third, preset.third)
                color(fourth, preset.fourth)
                glUniform4f(material, preset.x, preset.y, preset.z, preset.w)
                bound = preset
            }
            glUniform2f(resolution, w.toFloat(), h.toFloat())
            val seconds = phase * preset.speed
            if (nodes >= 0) glUniform1i(nodes, 4)
            if (drift >= 0) {
                SceneNoise.motion(key, seconds, offsets)
                glUniform4fv(drift, 1, offsets, 0)
            }
            // With the drift separated, all remaining angular frequencies
            // in these programs share this period (including finish.glsl).
            val clock = when (key) {
                "warp", "warp610" -> SceneNoise.wrap(seconds, 2 * Math.PI)
                "prism", "onyx" -> SceneNoise.wrap(seconds, 20 * Math.PI)
                "bad-trip" -> SceneNoise.wrap(seconds, 12 * Math.PI)
                "aurora", "aurora610" -> SceneNoise.wrap(seconds, 200 * Math.PI)
                "nebula" -> SceneNoise.wrap(seconds, 400 * Math.PI)
                else -> seconds.toFloat()
            }
            glUniform1f(time, clock)
            if (flow >= 0) glUniform4fv(flow, 1, motion, 0)
            glUniform4f(response, sound[0], sound[1], sound[2], sound[3])
            glUniform2f(stereo, sound[4], sound[5])
            glUniform1f(beat, sound[6])
            glUniform1i(liquid, 2)
            glUniform1i(previous, 3)
            glUniform1f(fraction, blend)
            glUniform2f(ripple, pulseAge, (pulseStrength * a.visuals.response * .01f).coerceIn(0f, 1.3f))
            glDrawArrays(GL_TRIANGLES, 0, 3)
        }
    }
}
