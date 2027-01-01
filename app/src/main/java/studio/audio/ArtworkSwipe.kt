package studio.audio

import android.graphics.Bitmap
import androidx.compose.animation.core.EaseInOut
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

internal const val COVER_THRESHOLD = .18f

// The sign is the direction of the finger. A leftward drag reveals the next track.
internal fun coverStep(drag: Float, hasNext: Boolean): Int = when {
    drag <= -COVER_THRESHOLD && hasNext -> -1
    drag >= COVER_THRESHOLD -> 1
    else -> 0
}

internal fun coverTravel(drag: Float, hasPrevious: Boolean, hasNext: Boolean): Float {
    val distance = drag.coerceIn(-1f, 1f)
    return if (distance > 0f && !hasPrevious || distance < 0f && !hasNext) distance * .12f else distance
}

// Tilting an opted-in phone can reveal a sleeve, never advance playback.
// As the finger reaches the next song the sensor contribution goes to zero.
internal fun coverPeek(drag: Float, tilt: Float, hasPrevious: Boolean, hasNext: Boolean): Float {
    if (tilt == 0f || tilt > 0 && !hasPrevious || tilt < 0 && !hasNext) return drag
    val peek = (tilt * .30f).coerceIn(-.15f, .15f)
    return drag + peek * (1f - abs(drag))
}

// On a transport step, the newly selected cover starts on the side it
// occupied in the queue. A finger swipe has already brought it to the centre.
internal fun coverEntrance(from: String?, seed: String, previous: String?, following: String?,
                           swipedTo: String?): Float = when {
    from == null || from == seed || swipedTo == seed -> 0f
    from == following && from != previous -> -1f
    else -> 1f
}

private class SleeveFrame(val uri: String, val image: Bitmap?)
private class CoverHistory {
    var last: SleeveFrame? = null
    var swipedTo: String? = null
}

@Composable
internal fun ArtworkSwipe(
    vm: StudioViewModel, edge: Dp, seed: String, previous: String?, following: String?,
    onChange: () -> Unit
) {
    val left = previous?.takeUnless { it == seed }
    val right = following?.takeUnless { it == seed }
    val image = vm.artwork.bitmap ?: rememberLibraryArt(vm, seed)
    val leftArt = left?.let { rememberLibraryArt(vm, it) }
    val rightArt = if (left == right) leftArt else right?.let { rememberLibraryArt(vm, it) }
    val appearance = LocalAppearance.current
    val simple = LocalVisualMode.current.simple
    val duration = if (simple) 0 else appearance.duration(175)
    val scene = LocalGlassPanes.current
    val tilt = !simple && appearance.tiltActive
    val haptics = rememberPixelHaptics()
    val onStep by rememberUpdatedState(onChange)
    val description = appText(R.string.ui_track_artwork)
    val shape = RoundedCornerShape(if (appearance.expressive) 10 else 8)
    val scheme = MaterialTheme.colorScheme
    val surface = Modifier.fillMaxSize()
        .then(if (simple || edge < 82.dp) Modifier else Modifier.shadow(9.dp, shape))
        .clip(shape).background(scheme.surfaceVariant).border(1.dp, scheme.onSurface.copy(.09f), shape)
    val history = remember { CoverHistory() }
    val frame = remember(seed, image) { SleeveFrame(seed, image) }
    SideEffect {
        history.last = frame
        if (history.swipedTo == seed) history.swipedTo = null
    }
    // Keep the touch surface stationary. Texture and rotation move only in
    // graphicsLayer; dragging does not recompose the player on every frame.
    key(seed) {
        val scope = rememberCoroutineScope()
        val entrance = remember {
            if (duration == 0) 0f else coverEntrance(history.last?.uri, seed, left, right, history.swipedTo)
        }
        var outgoing by remember { mutableStateOf(history.last.takeIf { entrance != 0f }) }
        var offset by remember { mutableFloatStateOf(entrance) }
        var tiltGain by remember { mutableFloatStateOf(if (tilt && history.swipedTo == seed) 0f else 1f) }
        val displayed = remember(scene, tilt, left, right) {
            derivedStateOf {
                if (tilt) coverPeek(offset, scene.pose.x * tiltGain, left != null, right != null) else offset
            }
        }
        var settling by remember { mutableStateOf<Job?>(null) }
        suspend fun slide(to: Float) {
            val ms = (duration * abs(to - offset).coerceIn(.55f, 1f)).roundToInt()
            if (ms > 0) animate(offset, to, animationSpec = tween(ms)) { value, _ -> offset = value }
            offset = to
        }
        LaunchedEffect(seed) {
            if (outgoing != null) {
                settling = launch {
                    // This is a full width traversal. Use a gentler curve
                    // than the short settling motion at the end of a drag.
                    animate(entrance, 0f, animationSpec = tween(appearance.duration(260), easing = EaseInOut)) {
                        value, _ -> offset = value
                    }
                    outgoing = null
                }
            } else if (tiltGain == 0f) {
                animate(0f, 1f, animationSpec = tween(duration)) { value, _ -> tiltGain = value }
            }
        }
        fun release(step: Int) {
            settling?.cancel()
            settling = scope.launch {
                val target = if (step < 0) right else left
                if (step != 0 && target != null) slide(step.toFloat())
                val next = if (step == 0) null else
                    vm.lineup.adjacent(vm.currentTrackUri, step < 0, vm.repeatMode == RepeatMode.PLAYLIST)
                if (step != 0 && !vm.busy && (vm.currentTrackUri ?: vm.source?.name.orEmpty()) == seed &&
                    next?.uri == (if (step < 0) following else previous)) {
                    haptics.click()
                    history.swipedTo = target
                    if (target != null) onStep()
                    if (step < 0) vm.nextTrack() else vm.previousTrack()
                    // Leave the incoming sleeve in place during loading. A
                    // failed or cancelled load returns to the original song.
                    if (target != null) snapshotFlow { vm.pendingTrack?.uri }.first { it != target }
                }
                if (vm.currentTrackUri == seed || vm.currentTrackUri == null) {
                    history.swipedTo = null
                    slide(0f)
                }
            }
        }
        val gestures = Modifier.pointerInput(vm.busy, duration, previous, following, vm.lineup.isNotEmpty()) {
            if (vm.busy || vm.lineup.isEmpty()) return@pointerInput
            var drag = 0f
            var dragging = false
            try {
                detectHorizontalDragGestures(
                    onDragStart = {
                        settling?.cancel()
                        outgoing = null
                        dragging = true
                        drag = 0f
                    },
                    onDragCancel = { dragging = false; release(0) },
                    onDragEnd = { dragging = false; release(coverStep(drag, following != null)) }
                ) { event, dx ->
                    event.consume()
                    drag = (drag + dx / size.width.coerceAtLeast(1)).coerceIn(-1f, 1f)
                    offset = coverTravel(drag, left != null, right != null)
                }
            } finally {
                if (dragging) offset = 0f
            }
        }
        Box(Modifier.size(edge).then(gestures).semantics { contentDescription = description }) {
            val side by remember(displayed) { derivedStateOf { displayed.value.compareTo(0f) } }
            val old = outgoing
            val incoming = old?.uri ?: if (side > 0) left else right
            if (side != 0 && incoming != null) {
                val neighbor = if (old != null) old.image else if (side > 0) leftArt else rightArt
                Sleeve(incoming, neighbor, Modifier.graphicsLayer {
                    val p = abs(displayed.value)
                    translationX = -side * size.width * (1f - p)
                    alpha = (p * 12f).coerceAtMost(1f)
                    if (!simple) {
                        rotationZ = -side * (1f - p) * 3f
                        scaleX = .92f + .08f * p
                        scaleY = scaleX
                    }
                }.then(surface))
            }
            Sleeve(seed, image, Modifier.graphicsLayer {
                val distance = displayed.value
                val p = abs(distance)
                translationX = distance * (size.width + 12.dp.toPx())
                alpha = ((1f - p) * 6f).coerceAtMost(1f)
                if (!simple) {
                    rotationZ = distance * 8f
                    scaleX = 1f - .08f * p
                    scaleY = scaleX
                }
            }.then(surface))
        }
    }
}

@Composable
private fun Sleeve(seed: String, image: Bitmap?, modifier: Modifier) {
    if (image == null) GeneratedCover(seed, modifier)
    else Image(remember(image) { image.asImageBitmap() }, null, modifier, contentScale = ContentScale.Crop)
}
