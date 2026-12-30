package studio.audio

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.*

@Composable
fun StudioButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
    content: @Composable RowScope.() -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val style = LocalAppearance.current.buttonStyle
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = studioButtonShape,
        contentPadding = contentPadding,
        colors = when (style) {
            ButtonStyle.FILLED -> ButtonDefaults.buttonColors()
            ButtonStyle.TONAL -> ButtonDefaults.buttonColors(
                containerColor = colors.primaryContainer, contentColor = colors.onPrimaryContainer
            )
            ButtonStyle.OUTLINE -> ButtonDefaults.buttonColors(
                containerColor = Color.Transparent, contentColor = colors.primary
            )
        },
        border = if (style == ButtonStyle.OUTLINE) {
            BorderStroke(1.dp, if (enabled) colors.primary else colors.outline)
        } else null,
        content = content
    )
}

@Composable
fun StudioCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth().studioGlass(),
        shape = MaterialTheme.shapes.large,
        color = studioPanelColor,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        border = studioPanelBorder
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            content = content
        )
    }
}

@Composable
fun SectionTitle(title: String, subtitle: String? = null, icon: Glyph? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) SectionIcon(icon)
        Text(text = title, style = MaterialTheme.typography.titleMedium)
    }

    if (subtitle != null) {
        Spacer(Modifier.height(4.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
internal fun SectionIcon(icon: Glyph) {
    StudioIcon(icon, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
    Spacer(Modifier.width(12.dp))
}

@Composable
fun RowScope.EffectHeading(title: String, icon: Glyph) {
    SectionIcon(icon)
    Text(title, Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
fun ExpandableSection(
    title: String,
    icon: Glyph,
    initiallyOpen: Boolean = false,
    expanded: MutableState<Boolean>? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val local = rememberSaveable(title) { mutableStateOf(initiallyOpen) }
    var open by (expanded ?: local)
    val haptic = rememberPixelHaptics()

    val duration = LocalAppearance.current.duration(210)
    Surface(
        modifier = Modifier.fillMaxWidth().studioGlass(),
        color = studioPanelColor,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = MaterialTheme.shapes.large,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        border = studioPanelBorder
    ) {
        Column(if (duration > 0) Modifier.animateContentSize(tween(duration)) else Modifier) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        open = !open
                        haptic.click()
                    }
                    .heightIn(min = 58.dp)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                EffectHeading(title, icon)

                StudioIcon(
                    imageVector = if (open) Glyph.Remove else Glyph.Add,
                    contentDescription = if (open) appText(R.string.ui_collapse) else appText(R.string.ui_expand),
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(20.dp)
                )
            }

            if (open) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    content = content
                )
            }
        }
    }
}

@Composable
fun ToggleRow(title: String, checked: Boolean, icon: Glyph? = null, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) SectionIcon(icon)
        Text(text = title, modifier = Modifier.weight(1f), fontSize = 14.sp)

        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedTrackColor = MaterialTheme.colorScheme.primary,
                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant,
                uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                uncheckedBorderColor = MaterialTheme.colorScheme.outline
            )
        )
    }
}

@Composable
fun ParamToggle(vm: StudioViewModel, id: Int, title: String) {
    ToggleRow(
        title = title,
        checked = vm.params[id] > 0.5,
        onChange = { vm.toggle(id, it) }
    )
}

fun decimalCount(step: Double): Int {
    return when {
        step >= 1.0 -> 0
        step >= 0.1 -> 1
        step >= 0.01 -> 2
        else -> 3
    }
}

fun formatted(value: Double, step: Double): String {
    return String.format(Locale.US, "%.${decimalCount(step)}f", value)
}

@Composable
fun NumberDialog(
    title: String,
    current: Double,
    min: Double,
    max: Double,
    step: Double,
    unit: String,
    onDismiss: () -> Unit,
    onConfirm: (Double) -> Unit
) {
    var text by remember { mutableStateOf(formatted(current, step)) }

    val parsed = text.replace(',', '.').toDoubleOrNull()
    val valid = parsed != null && parsed.isFinite() && parsed >= min && parsed <= max

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    suffix = { Text(unit) },
                    isError = !valid,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(10.dp))

                Text(
                    text = "$min — $max $unit",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (min < 0) {
                    TextButton(
                        onClick = {
                            text = if (text.startsWith("-")) text.drop(1) else "-$text"
                        }
                    ) {
                        Text(appText(R.string.ui_change_sign))
                    }
                }
            }
        },
        confirmButton = {
            StudioButton(
                enabled = valid,
                onClick = { parsed?.let(onConfirm) }
            ) {
                Text(appText(R.string.ui_apply))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(appText(R.string.ui_cancel)) }
        }
    )
}

@Composable
fun AudioSlider(control: Control, value: Double, finished: () -> Unit = {}, onChange: (Double) -> Unit) {
    var editing by remember { mutableStateOf(false) }

    val haptics = rememberPixelHaptics()

    val sliderHaptics = remember(
        haptics,
        control.id,
        control.min,
        control.max
    ) {
        SliderHaptics(
            haptics = haptics,
            min = control.min,
            max = control.max,
            neutral = neutralValue(control.id)
        )
    }

    val display = remember(value, control.step) {
        formatted(value, control.step)
    }

    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(text = control.title, fontSize = 14.sp, modifier = Modifier.weight(1f))

            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = MaterialTheme.shapes.extraSmall,
                modifier = Modifier.clickable { editing = true }
            ) {
                Text(
                    text = "$display ${control.unit}",
                    fontFamily = LocalNumericFont.current,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                )
            }
        }

        Slider(
            value = value.toFloat().coerceIn(control.min.toFloat(), control.max.toFloat()),
            onValueChange = { raw ->
                val rounded = (
                    round(raw.toDouble() / control.step) * control.step
                    ).coerceIn(control.min, control.max)

                if (rounded != value) {
                    sliderHaptics.move(value, rounded)
                    onChange(rounded)
                }
            },
            onValueChangeFinished = {
                sliderHaptics.finish()
                finished()
            },
            valueRange = control.min.toFloat()..control.max.toFloat(),
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.outline
            ),
            modifier = Modifier.fillMaxWidth().height(42.dp)
        )
    }

    if (editing) {
        NumberDialog(
            title = control.title,
            current = value,
            min = control.min,
            max = control.max,
            step = control.step,
            unit = control.unit,
            onDismiss = { editing = false },
            onConfirm = {
                onChange(it)
                finished()
                editing = false
            }
        )
    }
}

@Composable
fun ParamSlider(vm: StudioViewModel, control: Control) {
    AudioSlider(
        control = control,
        value = vm.value(control.id),
        finished = vm::finishEdit,
        onChange = { vm.drag(control.id, it) }
    )
}

@Composable
fun ControlGroup(vm: StudioViewModel, controls: List<Control>) {
    controls.forEach { control ->
        key(control.id) {
            ParamSlider(vm, control)
        }
    }
}

@Composable
fun ChoiceRow(
    choices: List<String>,
    selected: String? = null,
    onSelect: (String) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val buttonStyle = LocalAppearance.current.buttonStyle
    val filled = buttonStyle == ButtonStyle.FILLED
    val outline = buttonStyle == ButtonStyle.OUTLINE
    @Composable
    fun Chip(title: String) {
        FilterChip(
            selected = title == selected,
            onClick = { onSelect(title) },
            label = { Text(text = title, fontSize = 13.sp) },
            shape = studioButtonShape,
            border = if (title == selected && outline) BorderStroke(1.5.dp, scheme.primary)
                else if (title == selected) null else BorderStroke(1.dp, scheme.outline),
            colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = if (filled) scheme.primary else if (outline) {
                    scheme.primary.copy(alpha = .08f)
                } else scheme.primaryContainer,
                selectedLabelColor = if (filled) scheme.onPrimary else scheme.primary
            )
        )
    }

    val row = Modifier.fillMaxWidth().padding(vertical = 6.dp)
    if (selected == null) {
        LazyRow(row, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(choices, key = { it }) { Chip(it) }
        }
    } else {
        FlowRow(row, horizontalArrangement = Arrangement.spacedBy(8.dp), maxItemsInEachRow = if (choices.size == 6) 3 else choices.size) {
            choices.forEach { Chip(it) }
        }
    }
}

@Composable
fun Selection(
    title: String,
    value: String,
    choices: List<String>,
    onSelect: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = title, fontSize = 14.sp, modifier = Modifier.weight(1f))

        Box {
            StudioButton(onClick = { expanded = true }) {
                Text(value)
            }

            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                containerColor = MaterialTheme.colorScheme.surface
            ) {
                choices.forEach { item ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = item,
                                fontWeight = if (item == value) {
                                    FontWeight.Bold
                                } else {
                                    FontWeight.Normal
                                }
                            )
                        },
                        onClick = {
                            expanded = false
                            onSelect(item)
                        }
                    )
                }
            }
        }
    }
}


fun neutralValue(id: Int): Double? {
    return when (id) {
        Param.SPEED, Param.SWEEP_FROM, Param.SWEEP_TO, in Param.PATH_FIRST until Param.PATH_END -> 1.0
        Param.PITCH -> 0.0
        Param.VOLUME -> 100.0
        Param.BASS -> 0.0
        Param.PAN -> 0.0
        Param.WIDTH -> 100.0
        Param.REVERB_WIDTH -> 100.0
        Param.PHASE -> 0.0
        Param.ORBIT_ARC -> 180.0
        Param.X, Param.Y, Param.Z -> 0.0
        Param.MAKEUP -> 0.0
        in 48 until Param.EQ_END -> {
            if ((id - 48) % 3 == 1) 0.0 else null
        }
        else -> null
    }
}
