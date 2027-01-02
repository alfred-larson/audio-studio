package studio.audio

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun PresetsPanel(vm: StudioViewModel) {
    val library = vm.savedEffects
    var creating by rememberSaveable { mutableStateOf(false) }
    var browsing by rememberSaveable { mutableStateOf(false) }
    if (creating) PresetNameDialog(library, vm.params) { creating = false }
    if (browsing) PresetBrowser(vm) { browsing = false }
    val current = if (vm.bypass) null else presets.entries.firstOrNull { it.value.contentEquals(vm.params) }?.key

    StudioCard {
        val a = LocalAppearance.current
        SectionTitle(appText(R.string.ui_presets), appText(R.string.ui_quick_effect_settings))
        Spacer(Modifier.height(if (a.iris) 6.dp else 14.dp))
        ChoiceRow(choices = presets.keys.toList(), selected = current, scrollable = true, onSelect = vm::preset)
        val compact = androidx.compose.ui.platform.LocalWindowInfo.current.containerDpSize.width.value /
            androidx.compose.ui.platform.LocalDensity.current.fontScale < if (a.iris) 300 else 370
        val save = appText(R.string.ui_save)
        val mine = appText(if (compact) R.string.ui_mine else R.string.ui_my_presets)
        val extra = if (compact && save.length > mine.length + 2) .22f else 0f
        val group = a.expressive
        val support = if (group && a.buttonStyle == ButtonStyle.FILLED) ButtonStyle.TONAL else a.buttonStyle
        val height = if (group && !a.iris) Modifier.heightIn(min = 48.dp) else Modifier
        val labelSize = if (a.iris) 14.sp else 13.sp
        Row(Modifier.fillMaxWidth().padding(top = if (a.iris) 0.dp else 8.dp),
            horizontalArrangement = Arrangement.spacedBy(if (group) ButtonGroupDefaults.ConnectedSpaceBetween else 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            StudioButton(onClick = { creating = true }, enabled = library.ready,
                join = ButtonJoin.START, modifier = Modifier.weight(1f + extra).then(height), contentPadding = PaddingValues(4.dp)) {
                FittedLabel(save, maximum = labelSize)
            }
            StudioButton(onClick = { browsing = true }, enabled = library.ready,
                style = support, join = ButtonJoin.MIDDLE,
                modifier = Modifier.weight(1f - extra).then(height), contentPadding = PaddingValues(4.dp)) {
                FittedLabel(mine, maximum = labelSize)
            }
            if (group) StudioActionButton(onClick = vm::reset, modifier = Modifier.size(if (a.iris) 40.dp else 48.dp),
                join = ButtonJoin.END, style = support) {
                StudioIcon(Glyph.RestartAlt, appText(R.string.ui_reset_effects))
            } else StudioToolButton(onClick = vm::reset) {
                StudioIcon(Glyph.RestartAlt, appText(R.string.ui_reset_effects))
            }
        }
    }
}

private fun presetInfo(p: DoubleArray): String = buildString {
    val sweep = SpeedSweep.active(p)
    if (sweep?.drawn == true) {
        append(appText(R.string.ui_curve))
        append(formatted(sweep.points.min(), .01))
        append("–")
        append(formatted(sweep.points.max(), .01))
    } else if (sweep != null) {
        append(appText(R.string.ui_swing))
        append(formatted(p[Param.SWEEP_FROM], .01))
        append(" ↔ ")
        append(formatted(p[Param.SWEEP_TO], .01))
    } else append(formatted(p[Param.SPEED], .001))
    append("× · ")
    append(appText(R.string.ui_volume, formatted(p[Param.VOLUME], .1)))
}

@Composable
private fun PresetNameDialog(
    library: EffectLibrary,
    parameters: DoubleArray,
    editing: SoundPreset? = null,
    imported: SoundPreset? = null,
    close: () -> Unit
) {
    var name by rememberSaveable(editing?.name, imported?.name) {
        mutableStateOf(editing?.name ?: imported?.name.orEmpty())
    }
    val duplicate = library.duplicate(name)
    val existing = duplicate != null && duplicate !== editing
    val enabled = library.ready && (!existing || editing == null) && SoundPreset.cleanName(name).isNotBlank()
    fun save() {
        if (enabled && library.save(name, parameters, editing ?: duplicate)) close()
    }
    StudioDialog(
        onDismissRequest = close,
        title = { Text(when {
            imported != null -> appText(R.string.ui_import_preset)
            editing != null -> appText(R.string.ui_edit_name)
            else -> appText(R.string.ui_new_preset)
        }) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(presetInfo(parameters), style = MaterialTheme.typography.bodyMedium)
                StudioTextField(
                    value = name, onValueChange = { name = it.take(SoundPreset.NAME_LIMIT) },
                    singleLine = true, label = { Text(appText(R.string.ui_name)) }, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (!existing) save() }),
                    isError = existing && editing != null
                )
                Text(when {
                    existing && editing == null -> appText(R.string.ui_effect_presets_a_preset_with_this_name_already_exists)
                    existing -> appText(R.string.ui_a_preset_with_this_name_already_exists)
                    imported != null -> appText(R.string.ui_it_will_appear_in_my_presets_apply)
                    else -> appText(R.string.ui_saves_your_audio_settings_trim_points_stay)
                }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(onClick = ::save, enabled = enabled) {
                Text(if (existing && editing == null) appText(R.string.ui_replace) else appText(R.string.ui_save))
            }
        },
        dismissButton = { TextButton(onClick = close) { Text(appText(R.string.ui_cancel)) } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PresetBrowser(vm: StudioViewModel, close: () -> Unit) {
    val library = vm.savedEffects
    val colors = MaterialTheme.colorScheme
    var content by rememberSaveable { mutableStateOf<String?>(null) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            close()
            library.readFile(uri)
        }
    }
    val write = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val text = content
        content = null
        if (uri != null && text != null) {
            close()
            library.writeFile(uri, text)
        }
    }
    var rename by remember { mutableStateOf<SoundPreset?>(null) }
    var removal by remember { mutableStateOf<SoundPreset?>(null) }
    rename?.let { preset ->
        PresetNameDialog(library, preset.values, editing = preset) { rename = null }
    }
    removal?.let { preset ->
        StudioDialog(
            onDismissRequest = { removal = null },
            title = { Text(appText(R.string.ui_delete_preset)) },
            text = { Text(preset.name) },
            confirmButton = { TextButton(onClick = { library.delete(preset); removal = null }) { Text(appText(R.string.ui_delete)) } },
            dismissButton = { TextButton(onClick = { removal = null }) { Text(appText(R.string.ui_cancel)) } }
        )
    }
    StudioSheet(onDismissRequest = close) {
        LazyColumn(Modifier.navigationBarsPadding().fillMaxWidth(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 22.dp)) {
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(appText(R.string.ui_my_presets), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    IconButton(onClick = close) { StudioIcon(Glyph.Close, appText(R.string.ui_close_presets)) }
                }
                TextButton(onClick = {
                    vm.pickDocument { open.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }
                }) {
                    StudioIcon(Glyph.FolderOpen, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(7.dp))
                    Text(appText(R.string.ui_import_from_file))
                }
                if (library.items.isEmpty()) {
                    Text(appText(R.string.ui_save_your_sound_settings_or_open_an),
                        color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
            }
            items(library.items, key = { it.name }) { preset ->
                var menu by remember { mutableStateOf(false) }
                Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                    .clickable { vm.applyPreset(preset); close() }.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(42.dp).clip(CircleShape).background(colors.primaryContainer),
                        contentAlignment = Alignment.Center) {
                        StudioIcon(if (preset.values.contentEquals(vm.params) && !vm.bypass) Glyph.Check else Glyph.Tune,
                            null, Modifier.size(23.dp), colors.primary)
                    }
                    Spacer(Modifier.width(12.dp))
                    TrackLabels(Modifier.weight(1f), preset.name, presetInfo(preset.values))
                    Box {
                        IconButton(onClick = { menu = true }) { StudioIcon(Glyph.More, appText(R.string.ui_options_for_preset, preset.name)) }
                        StudioMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text(appText(R.string.ui_export_to_file)) }, onClick = {
                                menu = false
                                content = preset.export()
                                vm.pickDocument({ content = null }) {
                                    write.launch("AudioStudio-" + preset.name.mediaLabel() + ".json")
                                }
                            })
                            DropdownMenuItem(text = { Text(appText(R.string.ui_rename)) }, onClick = { menu = false; rename = preset })
                            DropdownMenuItem(text = { Text(appText(R.string.ui_delete)) }, onClick = { menu = false; removal = preset })
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun EditorFeedback(library: EffectLibrary, messages: SnackbarHostState) {
    val notice = library.notice
    LaunchedEffect(notice) {
        if (notice != null) {
            messages.showSnackbar(notice.text)
            library.dismiss(notice)
        }
    }
    library.incoming?.let { entry ->
        PresetNameDialog(library, entry.values, imported = entry, close = library::cancelImport)
    }
}
