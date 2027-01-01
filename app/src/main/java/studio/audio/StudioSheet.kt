package studio.audio

import android.os.Build
import android.view.View
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import java.util.function.Consumer

// Only this edge-to-edge window shares the backdrop's coordinate space.
// Popups, file confirmations and nested sheets have their own windows.
internal val LocalGlassSheet = staticCompositionLocalOf<View?> { null }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun StudioSheet(
    onDismissRequest: () -> Unit,
    overBackdrop: Boolean = false,
    dragHandle: @Composable () -> Unit = { BottomSheetDefaults.DragHandle() },
    content: @Composable ColumnScope.() -> Unit
) {
    val a = LocalAppearance.current
    val c = MaterialTheme.colorScheme
    val project = overBackdrop && a.panelEffects
    val sheet = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )
    val safe = WindowInsets.safeDrawing.union(WindowInsets.statusBarsIgnoringVisibility)
        .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
    // Outside the draggable anchors so the handle also stays below the camera
    // when the IME reduces the available height. Material handles the IME once.
    val bounds = Modifier.windowInsetsPadding(safe).padding(top = 6.dp)
    val radius = a.radius.dp
    val blur = if (overBackdrop) 0 else overlayBlur()
    val tint = when {
        a.expressive -> c.surfaceContainer
        !a.liquidGlass -> if (overBackdrop) c.surface else BottomSheetDefaults.ContainerColor
        overBackdrop -> studioPanelColor.copy(alpha = studioPanelColor.alpha + .09f)
        else -> overlayTint(blur)
    }
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = bounds,
        sheetState = sheet,
        shape = if (a.liquidGlass || a.expressive) RoundedCornerShape(topStart = radius, topEnd = radius)
            else BottomSheetDefaults.ExpandedShape,
        containerColor = tint,
        contentColor = c.onSurface,
        scrimColor = if (overBackdrop) c.background.copy(if (a.liquidGlass) .08f else .26f)
            else BottomSheetDefaults.ScrimColor,
        tonalElevation = 0.dp,
        contentWindowInsets = { WindowInsets.navigationBars.only(WindowInsetsSides.Bottom) },
        dragHandle = {
            // Material applies the drag offset inside its outer modifier.
            // The handle moves in the same coordinate space as the controls.
            if (project) Box(
                Modifier.fillMaxWidth().sheetProjection(a.radius.toFloat()),
                contentAlignment = Alignment.Center
            ) { dragHandle() } else dragHandle()
        }
    ) {
        OverlayWindow(blur, systemBars = true)
        CompositionLocalProvider(LocalGlassSheet provides if (project) LocalView.current else null) { content() }
    }
}

// Smaller overlays have live editor content underneath. Use platform blur
// where available and strengthen the tint when Android disables it at runtime.
@Composable
internal fun overlayBlur(): Int {
    val a = LocalAppearance.current
    if (!a.liquidGlass || a.panelBlur <= 0 || Build.VERSION.SDK_INT < 31) return 0
    val manager = LocalView.current.context.getSystemService(WindowManager::class.java)
    var supported by remember(manager) { mutableStateOf(manager.isCrossWindowBlurEnabled) }
    DisposableEffect(manager) {
        val listener = Consumer<Boolean> { supported = it }
        manager.addCrossWindowBlurEnabledListener(listener)
        onDispose { manager.removeCrossWindowBlurEnabledListener(listener) }
    }
    return if (supported) with(LocalDensity.current) { (9f + a.blurDp).dp.roundToPx() } else 0
}

@Composable
internal fun overlayTint(blur: Int): Color {
    val tint = LocalAppearance.current.glassTint
    return MaterialTheme.colorScheme.surface.copy(
        alpha = if (blur > 0) .56f + .002f * tint else .89f + .0007f * tint)
}

@Composable
internal fun OverlayWindow(blur: Int, systemBars: Boolean = false) {
    if (blur == 0 && !systemBars) return
    val view = LocalView.current
    val window = (view.parent as? DialogWindowProvider)?.window ?: return
    val dark = LocalAppearance.current.dark
    DisposableEffect(window, dark, blur, systemBars) {
        if (systemBars) WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
        if (Build.VERSION.SDK_INT >= 31 && blur > 0) {
            window.attributes = window.attributes.apply {
                flags = flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
                setBlurBehindRadius(blur)
            }
        }
        onDispose {
            if (blur > 0) window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
        }
    }
}

@Composable
private fun Modifier.sheetProjection(radius: Float): Modifier {
    val scene = LocalGlassPanes.current
    val dp = LocalDensity.current.density
    val key = remember { Any() }
    DisposableEffect(scene, key) { onDispose { scene.sheet(key, null) } }
    return onGloballyPositioned {
        val root = it.findRootCoordinates().size
        // The library fills the space below the handle, including during
        // a partial drag or a keyboard resize. Only the top edge is rounded.
        val origin = it.positionInRoot()
        val rect = Rect(origin.x / dp, origin.y / dp, (origin.x + it.size.width) / dp, root.height / dp)
        scene.sheet(key, rect, root.width / dp, root.height / dp, radius)
    }
}

// Inset surfaces stay inside the same hit target and accessibility node.
@Composable
internal fun Modifier.studioFill(
    material: Color,
    tint: Color = MaterialTheme.colorScheme.primary.copy(.12f),
    radius: Dp = (LocalAppearance.current.radius * .75f).dp
): Modifier = if (LocalAppearance.current.liquidGlass) insetGlass(tint, radius) else background(material)

@Composable
internal fun Modifier.insetGlass(
    tint: Color = MaterialTheme.colorScheme.primary.copy(.12f),
    radius: Dp = (LocalAppearance.current.radius * .75f).dp,
    project: Boolean = true
): Modifier {
    if (!LocalAppearance.current.liquidGlass) return this
    val lens = rememberControlLens(project)
    return sceneLens(lens).drawBehind {
        lens.draw(this, tint, radius = radius.toPx())
    }
}
