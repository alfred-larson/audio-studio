package studio.audio

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.roundToInt

private enum class AppearanceTab(private val caption: StudioLabel) {
    THEMES(StudioLabel("Темы", "Themes", "Теми")), BACKGROUND(StudioLabel("Фон", "Background", "Фон")), CONTROLS(StudioLabel("Вид", "Style", "Вигляд")), FONTS(StudioLabel("Шрифты", "Fonts", "Шрифти"));

    val title: String get() = caption.text
}

@Composable
private fun AuthorCredit() {
    val context = LocalContext.current
    val links = LocalUriHandler.current
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        Text(localText("Автор", "Author", "Автор") + " · Alfred Larson",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = {
            try {
                links.openUri("https://github.com/alfred-larson")
            } catch (_: Exception) {
                Toast.makeText(context, appText(R.string.ui_couldnt_open_this_link), Toast.LENGTH_SHORT).show()
            }
        }) {
            StudioIcon(Glyph.Link, null, Modifier.size(16.dp))
            Spacer(Modifier.width(5.dp))
            Text("GitHub", fontSize = 12.sp)
        }
    }
}

@Composable
private fun PowerSavingControl(vm: StudioViewModel) {
    ToggleRow(appText(R.string.ui_power_saving), vm.powerSaving, Glyph.BatterySaver, vm::changePowerSaving)
    Hint(when (LocalVisualMode.current) {
        VisualMode.COOLING -> if (vm.powerSaving) appText(R.string.ui_your_phone_is_cooling_down_power_saving)
            else appText(R.string.ui_your_phone_is_cooling_down_visual_effects)
        VisualMode.POWER_SAVING -> appText(R.string.ui_solid_background_without_snow_or_glass_the)
        VisualMode.NORMAL -> appText(R.string.ui_turns_off_visual_effects_the_waveform_and)
    })
}

@Composable
fun AppearancePanel(vm: StudioViewModel, padding: PaddingValues) {
    val a = vm.appearance
    val context = LocalContext.current
    var pendingKind by rememberSaveable { mutableStateOf(BackdropKind.PHOTO) }
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        if (uri != null) vm.backdrop.choose(pendingKind, uri)
    }
    fun choose(kind: BackdropKind) {
        pendingKind = kind
        val filter = if (kind == BackdropKind.VIDEO) PickVisualMedia.VideoOnly else PickVisualMedia.ImageOnly
        try {
            picker.launch(PickVisualMediaRequest(filter))
        } catch (_: android.content.ActivityNotFoundException) {
            Toast.makeText(context, localText("Галерея недоступна", "Gallery unavailable", "Галерея недоступна"),
                Toast.LENGTH_SHORT).show()
        }
    }
    val simple = LocalVisualMode.current.simple
    val usableWidth = LocalConfiguration.current.screenWidthDp / LocalDensity.current.fontScale
    val columns = when {
        usableWidth < 306 -> 1
        usableWidth >= 600 -> 3
        else -> 2
    }
    val tabs = rememberSaveableStateHolder()
    var selected by rememberSaveable { mutableStateOf(AppearanceTab.THEMES) }
    val haptics = rememberPixelHaptics()
    Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 720.dp).fillMaxSize()) {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp).studioGlass(),
                color = studioPanelColor,
                shape = MaterialTheme.shapes.large,
                border = studioPanelBorder
            ) {
                AppearanceTabs(selected) { tab ->
                    if (tab != selected) {
                        haptics.click()
                        selected = tab
                    }
                }
            }
            Box(Modifier.weight(1f).clipToBounds()) {
                val tab = selected
                tabs.SaveableStateProvider(tab.name) {
                    PanelColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        when (tab) {
                            AppearanceTab.BACKGROUND -> {
                                item("power-saving") { StudioCard { PowerSavingControl(vm) } }
                                if (simple) {
                                    item("solid") {
                                        StudioCard {
                                            ColorRow(appText(R.string.ui_background_color), a.palette.start) {
                                                vm.changeAppearance(a.withPalette(a.palette.copy(start = it)))
                                            }
                                            Hint(appText(R.string.ui_your_effect_settings_are_saved))
                                        }
                                    }
                                } else {
                                    item("visuals") { VisualChooser(a, vm.backdrop, ::choose, vm::changeAppearance) }
                                    item("particles") {
                                        StudioCard {
                                            ToggleRow(appText(R.string.ui_background_particles), a.particles) { vm.changeAppearance(a.copy(particles = it)) }
                                            if (a.particles) {
                                                ChoiceRow(ParticleStyle.entries.map { it.title }, a.particleStyle.title) { caption ->
                                                    vm.changeAppearance(a.copy(particleStyle = ParticleStyle.entries.first { it.title == caption }))
                                                }
                                                SettingSlider(appText(R.string.ui_background_particles_density), a.particleDensity, 10..250) {
                                                    vm.changeAppearance(a.copy(particleDensity = it))
                                                }
                                                SettingSlider(appText(R.string.ui_background_particles_speed), a.particleSpeed, 25..300) {
                                                    vm.changeAppearance(a.copy(particleSpeed = it))
                                                }
                                            } else if (!a.visuals.enabled && vm.backdrop.selected == null) {
                                                Hint(appText(R.string.ui_the_background_is_static_change_colors_and))
                                            }
                                        }
                                    }
                                    if (a.visuals.enabled && vm.backdrop.selected == null) {
                                        item("render") { RenderControls(vm) }
                                    }
                                }
                            }
                            AppearanceTab.THEMES -> {
                                item("language") { StudioLanguagePicker() }
                                themeGallery(a, columns, vm::toggleTheme, vm::changeAppearance)
                                item("coverTint") {
                                    StudioCard {
                                        ToggleRow(appText(R.string.ui_match_player_colors_to_artwork), a.coverTint) {
                                            vm.changeAppearance(a.copy(coverTint = it))
                                        }
                                        Hint(appText(R.string.ui_the_player_adapts_its_background_and_buttons))
                                    }
                                }
                                item("colors") { PaletteControls(a.palette) { vm.changeAppearance(a.withPalette(it)) } }
                                item("background-mixes") {
                                    StudioCard {
                                        val tasks = vm.discoveryTasks
                                        ToggleRow(appText(R.string.ui_background_mixes), tasks.enabled, Glyph.Headphones, tasks::enable)
                                        Hint(appText(R.string.ui_background_mixes_info))
                                    }
                                }
                                item("author") { AuthorCredit() }
                            }
                            AppearanceTab.CONTROLS -> {
                                item("layout") { LayoutEntry(vm) }
                                item("panels") { PanelControls(a, vm::changeAppearance) }
                                item("buttons") { ButtonControls(a, vm::changeAppearance) }
                                if (a.animations && !simple) {
                                    item("panel-entry") {
                                        EntryControls(a.panelEntry) { vm.changeAppearance(a.copy(panelEntry = it)) }
                                    }
                                }
                                item("animations") {
                                    StudioCard {
                                        ToggleRow(appText(R.string.ui_haptic_feedback), vm.hapticsEnabled, onChange = vm::changeHaptics)
                                        ToggleRow(appText(R.string.ui_interface_animations), a.animations) {
                                            vm.changeAppearance(a.copy(animations = it))
                                        }
                                        if (a.animations) {
                                            SettingSlider(appText(R.string.ui_animation_speed), a.animationSpeed, 50..200) {
                                                vm.changeAppearance(a.copy(animationSpeed = it))
                                            }
                                        }
                                    }
                                }
                            }
                            AppearanceTab.FONTS -> {
                                item("size") {
                                    StudioCard {
                                        SectionTitle(appText(R.string.ui_font_library), appText(R.string.ui_all_fonts_work_offline))
                                        Spacer(Modifier.height(12.dp))
                                        SettingSlider(appText(R.string.ui_text_size), a.textScale, 85..125) {
                                            vm.changeAppearance(a.copy(textScale = it))
                                        }
                                    }
                                }
                                items(StudioFont.entries, key = { it.name }, contentType = { "font" }) { font ->
                                    FontSample(font, a.font == font) {
                                        haptics.click()
                                        vm.changeAppearance(a.copy(font = font))
                                    }
                                }
                            }
                        }
                        item("reset") { ResetAppearance(vm) }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppearanceTabs(current: AppearanceTab, select: (AppearanceTab) -> Unit) {
    val tabs = AppearanceTab.entries
    val measurer = LocalStudioMeasurer.current
    val style = LocalTextStyle.current.copy(fontWeight = FontWeight.SemiBold)
    BoxWithConstraints(Modifier.fillMaxWidth().padding(4.dp)) {
        val density = LocalDensity.current
        fun widths(size: Int) = tabs.map { tab ->
            val label = measurer.measure(tab.title, style.copy(fontSize = size.sp), maxLines = 1)
            with(density) { maxOf(48.dp.toPx(), label.size.width + 14.dp.toPx()) }
        }
        val available = constraints.maxWidth
        val normal = widths(13)
        val compact = normal.sum() > available
        val measured = if (compact) widths(12) else normal
        val columns = if (measured.sum() <= available) tabs.size else 2
        Column(Modifier.fillMaxWidth().selectableGroup()) {
            for (row in tabs.chunked(columns)) {
                val extra = ((available - row.sumOf { measured[it.ordinal].toDouble() }) / columns)
                    .toFloat().coerceAtLeast(0f)
                StudioSegments(row.map { measured[it.ordinal] + extra }, row.indexOf(current),
                    Role.Tab, 44.dp, { select(row[it]) }) { index, ink ->
                    Text(row[index].title, style = style, fontSize = if (compact) 12.sp else 13.sp, color = ink)
                }
            }
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun SettingSlider(
    title: String, value: Int, range: IntRange, unit: String = "%", onChange: (Int) -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), fontSize = 14.sp)
        Spacer(Modifier.width(6.dp))
        Text("$value$unit", fontFamily = LocalNumericFont.current, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
    }
    StudioSlider(
        value = value.toFloat(),
        onValueChange = { raw -> onChange(raw.roundToInt().coerceIn(range)) },
        valueRange = range.first.toFloat()..range.last.toFloat(),
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = title }
    )
}

// Keep the full-colour backgrounds together without moving the older presets.
private val visualRows = VisualStyle.entries
    .partition { it == VisualStyle.PRISM || it == VisualStyle.ONYX || it == VisualStyle.BAD_TRIP }
    .let { (films, others) -> others.chunked(3) + listOf(films) }

@Composable
private fun VisualChooser(
    a: Appearance,
    backdrop: BackdropStore,
    choose: (BackdropKind) -> Unit,
    update: (Appearance) -> Unit
) {
    val v = a.visuals
    val haptics = rememberPixelHaptics()
    StudioCard {
        val theme = localText("Тема", "Theme", "Тема")
        val photo = localText("Фото", "Photo", "Фото")
        val video = localText("Видео", "Video", "Відео")
        val active = backdrop.selected?.kind
        val selected = when (active) {
            BackdropKind.PHOTO -> photo
            BackdropKind.VIDEO -> video
            null -> theme
        }
        ChoiceRow(listOf(theme, photo, video), selected) { choice ->
            haptics.click()
            when (choice) {
                theme -> backdrop.useTheme()
                video -> choose(BackdropKind.VIDEO)
                photo -> choose(BackdropKind.PHOTO)
            }
        }
        if (backdrop.unavailable) {
            Text(localText("Не удалось открыть фон. Выберите другой файл.",
                "Couldn’t open this background. Choose another file.",
                "Не вдалося відкрити фон. Виберіть інший файл."),
                color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
        }
        if (active != null) {
            TextButton(onClick = { choose(active) }) {
                StudioIcon(Glyph.FolderOpen, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (active == BackdropKind.VIDEO) localText("Заменить видео", "Change video", "Замінити відео")
                    else localText("Заменить фото", "Change photo", "Замінити фото"))
            }
            if (active == BackdropKind.VIDEO) {
                Hint(localText("Видео повторяется без звука.", "The video loops without sound.",
                    "Відео повторюється без звуку."))
            }
            SettingSlider(appText(R.string.ui_background_brightness), v.brightness.coerceAtLeast(10), 10..100) {
                update(a.copy(visuals = v.copy(brightness = it)))
            }
            return@StudioCard
        }
        ToggleRow(appText(R.string.ui_music_visualizer), v.enabled) {
            update(a.copy(visuals = v.copy(enabled = it)))
        }
        if (v.enabled) {
            Spacer(Modifier.height(6.dp))
            SectionTitle(appText(R.string.ui_background_style))
            Spacer(Modifier.height(10.dp))
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (group in visualRows) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (style in group) {
                            val selected = style == v.style
                            val shape = MaterialTheme.shapes.small
                            val border = if (selected) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, shape)
                                else Modifier
                            Box(
                                Modifier.weight(1f).heightIn(min = 84.dp).clip(shape).then(border)
                                    .selectable(selected, role = Role.RadioButton) {
                                        if (!selected) {
                                            haptics.click()
                                            update(a.copy(visuals = v.copy(style = style, preset = 0, version = VisualVersion.CURRENT)))
                                        }
                                    }
                            ) {
                                VisualSwatch(style, a.dark, Modifier.matchParentSize())
                                Box(Modifier.matchParentSize().background(
                                    Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .85f)))
                                ))
                                if (selected) {
                                    SelectionMark(Modifier.align(Alignment.TopEnd).padding(5.dp))
                                }
                                Text(
                                    style.title, color = Color.White, fontWeight = FontWeight.SemiBold,
                                    fontSize = 11.sp, lineHeight = 14.sp,
                                    modifier = Modifier.align(Alignment.BottomStart).padding(start = 7.dp, top = 29.dp, end = 7.dp, bottom = 7.dp)
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            val versions = v.style.versions
            if (versions.size > 1) {
                Hint(appText(R.string.ui_effect_version))
                ChoiceRow(versions.map { it.title }, v.version.title) { label ->
                    update(a.copy(visuals = v.copy(version = versions.first { it.title == label })))
                }
            }
            Hint(appText(R.string.ui_preset))
            val presets = remember(v.style) { v.style.presets.map { it.title } }
            ChoiceRow(presets, presets[v.preset], scrollable = v.style == VisualStyle.BAD_TRIP) {
                update(a.copy(visuals = v.copy(preset = presets.indexOf(it))))
            }
            Spacer(Modifier.height(4.dp))
            SettingSlider(appText(R.string.ui_music_response), v.response, 0..200) {
                update(a.copy(visuals = v.copy(response = it)))
            }
            Hint(appText(R.string.ui_bass_makes_the_background_pulse_mids_shape))
        }
    }
}

@Composable
private fun RenderControls(vm: StudioViewModel) {
    val a = vm.appearance
    val v = a.visuals
    fun change(options: VisualOptions) = vm.changeAppearance(a.copy(visuals = options))
    StudioCard {
        SectionTitle(appText(R.string.ui_image))
        VisualStatus(vm.visualStats)
        ToggleRow(appText(R.string.ui_use_theme_colors), v.matchTheme) { change(v.copy(matchTheme = it)) }
        SettingSlider(appText(R.string.ui_hue_shift), v.hue, -180..180, "°") { change(v.copy(hue = it)) }
        SettingSlider(appText(R.string.ui_background_brightness), v.brightness, 0..100) { change(v.copy(brightness = it)) }
        SettingSlider(appText(R.string.ui_motion_speed), v.speed, 25..200) { change(v.copy(speed = it)) }
        ToggleRow(appText(R.string.ui_use_screen_resolution), v.nativeResolution) { change(v.copy(nativeResolution = it)) }
        if (!v.nativeResolution) Hint(appText(R.string.ui_adjust_background_resolution_automatically_to_maintain_the))
        Hint(appText(R.string.ui_frame_rate_limit))
        ChoiceRow(listOf("60 FPS", "90 FPS", "120 FPS"), "${v.fps} FPS") {
            change(v.copy(fps = it.substringBefore(' ').toInt()))
        }
        ToggleRow(appText(R.string.ui_hdr_background), v.hdr) { change(v.copy(hdr = it)) }
        Hint(appText(R.string.ui_hdr_brightens_highlights_on_compatible_displays_text))
    }
}

@Composable
private fun VisualStatus(stats: VisualStats) {
    Spacer(Modifier.height(4.dp))
    Hint(stats.status)
}

@Composable
private fun SelectionMark(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier.size(21.dp).background(colors.primary, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        StudioIcon(Glyph.Check, null, Modifier.size(14.dp), colors.onPrimary)
    }
}

@Composable
private fun PaletteControls(p: Palette, change: (Palette) -> Unit) {
    val simple = LocalVisualMode.current.simple
    StudioCard {
        SectionTitle(if (simple) appText(R.string.ui_colors) else appText(R.string.ui_colors_and_gradient))
        if (!simple) {
            ChoiceRow(GradientMode.entries.map { it.title }, p.gradient.title) { label ->
                change(p.copy(gradient = GradientMode.entries.first { it.title == label }))
            }
            Box(Modifier.fillMaxWidth().height(38.dp).clip(MaterialTheme.shapes.small).background(p.backgroundBrush()))
            Spacer(Modifier.height(8.dp))
        }
        ColorRow(appText(R.string.ui_background), p.start, first = true) { change(p.copy(start = it)) }
        if (!simple && p.gradient != GradientMode.SOLID) {
            ColorRow(appText(R.string.ui_second_color), p.end) { change(p.copy(end = it)) }
        }
        ColorRow(appText(R.string.ui_accent), p.accent) { change(p.copy(accent = it)) }
        ColorRow(appText(R.string.ui_panels), p.panel) { change(p.copy(panel = it)) }
        ColorRow(appText(R.string.ui_icons), p.icons) { change(p.copy(icons = it)) }
        ColorRow(appText(R.string.ui_text), p.text, last = true) { change(p.copy(text = it)) }
        Spacer(Modifier.height(6.dp))
        Hint(appText(R.string.ui_contrast_adjusts_automatically_for_text_and_controls))
    }
}

private fun hex(rgb: Int) = String.format(Locale.ROOT, "%06X", rgb)

@Composable
private fun ColorRow(
    title: String, value: Int, first: Boolean = false, last: Boolean = false, onConfirm: (Int) -> Unit
) {
    var editing by rememberSaveable { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().trackSurface(first, last, false).clickable { editing = true }
            .then(if (LocalAppearance.current.expressive) Modifier.padding(horizontal = 12.dp) else Modifier)
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, Modifier.weight(1f), fontSize = 14.sp)
        Text("#${hex(value)}", fontFamily = LocalNumericFont.current, fontSize = 12.sp)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.size(28.dp).background(rgb(value), CircleShape)
            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape))
    }
    if (editing) {
        ColorEditor(title, value, { editing = false }) {
            onConfirm(it)
            editing = false
        }
    }
}

@Composable
private fun ColorEditor(title: String, initial: Int, dismiss: () -> Unit, confirm: (Int) -> Unit) {
    var text by rememberSaveable { mutableStateOf(hex(initial)) }
    val parsed = text.takeIf { it.length == 6 }?.toIntOrNull(16)
    val color = parsed ?: initial
    StudioDialog(
        onDismissRequest = dismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Box(Modifier.fillMaxWidth().height(52.dp).clip(MaterialTheme.shapes.medium).background(rgb(color)))
                Spacer(Modifier.height(12.dp))
                StudioTextField(
                    value = text,
                    onValueChange = {
                        text = it.uppercase(Locale.ROOT).filter { ch -> ch in '0'..'9' || ch in 'A'..'F' }.take(6)
                    },
                    prefix = { Text("#") },
                    label = { Text("HEX") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Characters, keyboardType = KeyboardType.Ascii
                    ),
                    isError = parsed == null
                )
                Spacer(Modifier.height(14.dp))
                for ((index, label) in listOf(appText(R.string.ui_red), appText(R.string.ui_green), appText(R.string.ui_blue)).withIndex()) {
                    val shift = 16 - 8 * index
                    SettingSlider(label, (color shr shift) and 255, 0..255, "") { channel ->
                        text = hex((color and (255 shl shift).inv()) or (channel shl shift))
                    }
                }
            }
        },
        confirmButton = {
            StudioButton(enabled = parsed != null, onClick = { confirm(color) }) {
                Text(appText(R.string.ui_apply))
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(appText(R.string.ui_cancel)) } }
    )
}

@Composable
private fun PanelControls(a: Appearance, update: (Appearance) -> Unit) {
    StudioCard {
        SectionTitle(appText(R.string.ui_panels))
        if (!LocalVisualMode.current.simple) {
            ToggleRow("Liquid Glass", a.liquidGlass) { update(a.copy(liquidGlass = it)) }
            if (a.liquidGlass) {
                SettingSlider(appText(R.string.ui_refraction), a.glassDepth, 0..180) { update(a.copy(glassDepth = it)) }
                SettingSlider(appText(R.string.ui_chromatic_aberration), a.glassDispersion, 0..100) { update(a.copy(glassDispersion = it)) }
                SettingSlider(appText(R.string.ui_edge_highlight), a.glassHighlights, 0..100) { update(a.copy(glassHighlights = it)) }
                SettingSlider(appText(R.string.ui_rim_width), a.glassRimWidth, 8..164, " dp") { update(a.copy(glassRimWidth = it)) }
                SettingSlider(appText(R.string.ui_glass_tint), a.glassTint, 0..100) { update(a.copy(glassTint = it)) }
            }
            Spacer(Modifier.height(6.dp))
            SettingSlider(appText(R.string.ui_opacity), a.palette.opacity, 42..100) {
                update(a.withPalette(a.palette.copy(opacity = it)))
            }
            SettingSlider(localText("Блюр", "Blur", "Блюр"), a.panelBlur, 0..100) { update(a.copy(panelBlur = it)) }
        }
        SettingSlider(appText(R.string.ui_corner_radius), a.radius, 0..32, " dp") { update(a.copy(radius = it)) }
        ToggleRow(appText(R.string.ui_panel_borders), a.borders) { update(a.copy(borders = it)) }
        if (!LocalVisualMode.current.simple && a.animations) {
            ToggleRow(localText("Наклон плашек", "Panel tilt", "Нахил панелей"), a.panelTilt) {
                update(a.copy(panelTilt = it, parallax = if (it && a.parallax == 0) 35 else a.parallax))
            }
            if (a.panelTilt) {
                SettingSlider(localText("3D-параллакс", "3D parallax", "3D-паралакс"), a.parallax, 0..100) {
                    update(a.copy(parallax = it))
                }
            }
        }
    }
}

@Composable
private fun ButtonControls(a: Appearance, update: (Appearance) -> Unit) {
    StudioCard {
        SectionTitle(appText(R.string.ui_buttons))
        ChoiceRow(ButtonStyle.entries.map { it.title }, a.buttonStyle.title) { label ->
            update(a.copy(buttonStyle = ButtonStyle.entries.first { it.title == label }))
        }
        SettingSlider(appText(R.string.ui_button_corner_radius), a.buttonRadius, 0..32, " dp") { update(a.copy(buttonRadius = it)) }
        SectionTitle(appText(R.string.ui_icons))
        ChoiceRow(IconStyle.entries.map { it.title }, a.iconStyle.title) { label ->
            update(a.copy(iconStyle = IconStyle.entries.first { it.title == label }))
        }
        SettingSlider(appText(R.string.ui_icon_size), a.iconScale, 80..125) { update(a.copy(iconScale = it)) }
    }
}

@Composable
private fun FontSample(font: StudioFont, selected: Boolean, choose: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val expressive = LocalAppearance.current.expressive
    Surface(
        modifier = Modifier.fillMaxWidth().studioGlass().selectable(selected, role = Role.RadioButton, onClick = choose),
        color = if (selected) colors.primaryContainer else studioPanelColor,
        contentColor = colors.onSurface,
        shape = MaterialTheme.shapes.large,
        border = if (selected) BorderStroke(1.5.dp, colors.primary) else studioPanelBorder
    ) {
        Row(Modifier.padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
            if (expressive) {
                Box(Modifier.size(48.dp).background(if (selected) colors.primary else colors.primaryContainer,
                    if (selected) CircleShape else MaterialTheme.shapes.medium),
                    contentAlignment = Alignment.Center) {
                    Text("Aa", fontFamily = font.family, fontWeight = FontWeight.SemiBold, fontSize = 17.sp,
                        color = if (selected) colors.onPrimary else colors.onPrimaryContainer, maxLines = 1)
                }
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(font.title, fontFamily = font.family, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                Spacer(Modifier.height(6.dp))
                Text(appText(R.string.ui_audio_stereo_48_khz_01_24), fontFamily = font.family,
                    fontSize = 13.sp, color = colors.onSurfaceVariant)
            }
            if (selected) SelectionMark()
        }
    }
}

@Composable
private fun ResetAppearance(vm: StudioViewModel) {
    var confirm by rememberSaveable { mutableStateOf(false) }
    StudioCard {
        TextButton(onClick = { confirm = true }, modifier = Modifier.fillMaxWidth()) {
            StudioIcon(Glyph.RestartAlt, null, Modifier.size(19.dp))
            Spacer(Modifier.width(8.dp))
            Text(appText(R.string.ui_appearance_panel_reset_appearance))
        }
    }
    if (confirm) {
        StudioDialog(
            onDismissRequest = { confirm = false },
            title = { Text(appText(R.string.ui_reset_appearance)) },
            text = { Text(appText(R.string.ui_restore_the_default_background_colors_and_fonts)) },
            confirmButton = {
                StudioButton(onClick = { confirm = false; vm.resetAppearance() }) {
                    Text(appText(R.string.ui_reset))
                }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(appText(R.string.ui_cancel)) } }
        )
    }
}
