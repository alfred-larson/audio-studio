package studio.audio

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.sp

/** Project the lens onto the input container only. Floating labels cut out
 * the rim and validation text remains below the lens, including with IME open. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StudioTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    singleLine: Boolean = false,
    label: @Composable (() -> Unit)? = null,
    placeholder: @Composable (() -> Unit)? = null,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    prefix: @Composable (() -> Unit)? = null,
    suffix: @Composable (() -> Unit)? = null,
    supportingText: @Composable (() -> Unit)? = null,
    isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    shape: Shape = OutlinedTextFieldDefaults.shape
) {
    val appearance = LocalAppearance.current
    if (appearance.expressive) {
        val c = MaterialTheme.colorScheme
        val fill = c.surfaceContainerHighest
        // The label stays inside the fill, clear of the rounded corners.
        TextField(value, onValueChange, modifier, enabled = enabled, singleLine = singleLine,
            label = label, placeholder = placeholder, leadingIcon = leadingIcon, trailingIcon = trailingIcon,
            prefix = prefix, suffix = suffix, supportingText = supportingText, isError = isError,
            visualTransformation = visualTransformation, keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions, shape = MaterialTheme.shapes.small,
            colors = TextFieldDefaults.colors(
                unfocusedContainerColor = fill, focusedContainerColor = c.secondaryContainer,
                errorContainerColor = fill, disabledContainerColor = c.surfaceContainer,
                unfocusedIndicatorColor = Color.Transparent, disabledIndicatorColor = Color.Transparent
            ))
        return
    }
    if (!appearance.liquidGlass) {
        OutlinedTextField(value, onValueChange, modifier, enabled = enabled, singleLine = singleLine,
            label = label, placeholder = placeholder, leadingIcon = leadingIcon, trailingIcon = trailingIcon,
            prefix = prefix, suffix = suffix, supportingText = supportingText, isError = isError,
            visualTransformation = visualTransformation, keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions, shape = shape)
        return
    }
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val palette = MaterialTheme.colorScheme
    val colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = Color.Transparent,
        disabledBorderColor = Color.Transparent, focusedBorderColor = palette.primary.copy(.75f))
    val inset = if (label == null) modifier else modifier.semantics(mergeDescendants = true) {}
        .padding(top = with(LocalDensity.current) { 8.sp.toDp() })
    val hint = if (isError) localText("Проверьте значение", "Check the value", "Перевірте значення") else null
    BasicTextField(
        value = value, onValueChange = onValueChange, enabled = enabled,
        modifier = inset.semantics { if (hint != null) error(hint) }
            .defaultMinSize(OutlinedTextFieldDefaults.MinWidth, OutlinedTextFieldDefaults.MinHeight),
        textStyle = LocalTextStyle.current.copy(color = if (enabled) palette.onSurface else palette.onSurface.copy(.38f)),
        singleLine = singleLine, visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions, keyboardActions = keyboardActions, interactionSource = source,
        cursorBrush = SolidColor(if (isError) palette.error else palette.primary)
    ) { inner ->
        OutlinedTextFieldDefaults.DecorationBox(
            value = value, innerTextField = inner, enabled = enabled, singleLine = singleLine,
            visualTransformation = visualTransformation, interactionSource = source,
            isError = isError, label = label, placeholder = placeholder, leadingIcon = leadingIcon,
            trailingIcon = trailingIcon, prefix = prefix, suffix = suffix, supportingText = supportingText,
            colors = colors, container = {
                val tint = when {
                    !enabled -> palette.onSurface.copy(.04f)
                    isError -> palette.error.copy(.09f)
                    focused -> palette.primary.copy(.15f)
                    else -> palette.surface.copy(.3f)
                }
                OutlinedTextFieldDefaults.Container(enabled, isError, source, Modifier.insetGlass(tint),
                    colors, MaterialTheme.shapes.medium)
            }
        )
    }
}
