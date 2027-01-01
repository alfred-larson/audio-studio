package studio.audio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp

// Keep Material's focus, keyboard, back and button layout behaviour. Only the
// surface changes. A dialog's local coordinates do not belong to the editor.
@Composable
internal fun StudioDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable (() -> Unit)? = null,
    title: @Composable (() -> Unit)? = null,
    text: @Composable () -> Unit,
    shape: Shape = AlertDialogDefaults.shape,
    containerColor: Color = AlertDialogDefaults.containerColor
) {
    val a = LocalAppearance.current
    val blur = overlayBlur()
    val rim = if (a.liquidGlass) Modifier.insetGlass(overlayTint(blur), a.radius.dp, project = false) else Modifier
    AlertDialog(
        onDismissRequest = onDismissRequest,
        modifier = rim,
        shape = if (a.liquidGlass || a.expressive) MaterialTheme.shapes.large else shape,
        containerColor = when {
            a.liquidGlass -> Color.Transparent
            a.expressive -> MaterialTheme.colorScheme.surfaceContainer
            else -> containerColor
        },
        title = title,
        text = {
            OverlayWindow(blur)
            text()
        },
        confirmButton = confirmButton,
        dismissButton = dismissButton
    )
}

@Composable
internal fun StudioMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    containerColor: Color = MenuDefaults.containerColor,
    content: @Composable ColumnScope.() -> Unit
) {
    val a = LocalAppearance.current
    val glass = a.liquidGlass
    DropdownMenu(
        expanded, onDismissRequest,
        modifier = if (glass) Modifier.insetGlass(overlayTint(0), project = false) else Modifier,
        shape = if (glass || a.expressive) MaterialTheme.shapes.medium else MenuDefaults.shape,
        containerColor = when {
            glass -> Color.Transparent
            a.expressive -> MaterialTheme.colorScheme.surfaceContainerHighest
            else -> containerColor
        },
        shadowElevation = if (glass) 0.dp else MenuDefaults.ShadowElevation,
        content = content
    )
}

// Parent rows own the click, selected state and accessible role. The mark
// stays at the same size as a passive Material checkbox or radio button.
@Composable
internal fun StudioChoiceMark(checked: Boolean, modifier: Modifier = Modifier, radio: Boolean = false) {
    val a = LocalAppearance.current
    if (!a.liquidGlass) {
        if (radio) RadioButton(checked, null, modifier) else Checkbox(checked, null, modifier)
        return
    }
    val c = MaterialTheme.colorScheme
    val lens = rememberControlLens()
    val on = controlSpring(if (checked) 1f else 0f)
    val radius = if (radio) 10.dp else 6.dp
    Box(modifier.padding(2.dp).size(20.dp).sceneLens(lens)
        .drawBehind {
            val t = on.value.coerceIn(0f, 1f)
            lens.draw(this, lerp(c.onSurface.copy(.08f), c.primary.copy(a.actionTint), t),
                radius = radius.toPx())
        }
        .border(1.dp, if (checked) c.primary.copy(.55f) else c.onSurface.copy(.45f),
            RoundedCornerShape(radius)), contentAlignment = Alignment.Center
    ) {
        val mark = Modifier.graphicsLayer {
            val t = on.value.coerceIn(0f, 1.12f)
            alpha = t.coerceAtMost(1f)
            scaleX = t
            scaleY = t
        }
        if (radio) Box(mark.size(8.dp).background(c.onPrimary, CircleShape))
        else StudioIcon(Glyph.Check, null, mark.size(16.dp), c.onPrimary)
    }
}
