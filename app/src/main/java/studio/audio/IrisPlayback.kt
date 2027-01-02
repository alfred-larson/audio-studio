package studio.audio

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle

@Composable
internal fun PlaybackButton(
    vm: StudioViewModel, enabled: Boolean, onClick: () -> Unit, modifier: Modifier, diameter: Dp,
    content: @Composable () -> Unit
) {
    val a = LocalAppearance.current
    if (!a.iris || a.buttonStyle != ButtonStyle.FILLED || vm.source == null) {
        StudioActionButton(enabled, onClick, modifier, playing = vm.shouldPlay, content = content)
        return
    }
    val colors = MaterialTheme.colorScheme
    val start = vm.start
    val span = (vm.end - start).coerceAtLeast(1L)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var visible by remember { mutableStateOf(false) }
    val running = visible && vm.playing
    // The engine clock already excludes cut material and accounts for speed.
    // Read the changing time in the indicator only, never in the button row.
    val position = remember(vm.source?.pcm, running) { mutableLongStateOf(vm.playerPosition()) }
    LaunchedEffect(running, lifecycle, position) {
        if (running) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) withFrameNanos { position.longValue = vm.playerPosition() }
        }
    }
    Box(modifier.onVisibilityChanged(minFractionVisible = 0f) { visible = it },
        contentAlignment = Alignment.Center) {
        val motion = running && a.animations && !LocalVisualMode.current.simple
        IrisProgress(Modifier.matchParentSize().padding(1.dp), colors, diameter, motion) {
            val frame = if (running) position.longValue else vm.cursor
            ((frame - start).toFloat() / span).coerceIn(0f, 1f)
        }
        IconButton(onClick, Modifier.matchParentSize(), enabled = enabled,
            colors = IconButtonDefaults.iconButtonColors(contentColor = colors.primary), content = content)
    }
}

@Composable
internal fun IrisProgress(
    modifier: Modifier, colors: ColorScheme, diameter: Dp, animate: Boolean, progress: () -> Float
) {
    val width = with(LocalDensity.current) { (diameter * .084f).toPx() }
    val stroke = remember(width) { Stroke(width, cap = StrokeCap.Round) }
    CircularWavyProgressIndicator(
        progress = progress, modifier = modifier.clearAndSetSemantics {},
        color = colors.primary, trackColor = colors.primary.copy(.35f),
        stroke = stroke, trackStroke = stroke, gapSize = diameter * .072f,
        wavelength = diameter * .30f, waveSpeed = if (animate) 22.dp else 0.dp
    )
}
