package studio.audio

import android.content.SharedPreferences
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf

enum class StudioLook(
    private val caption: StudioLabel, val dark: Boolean, val accent: Int, val start: Int,
    val end: Int, val panel: Int, val opacity: Int
) {
    LAVENDER(StudioLabel("Лаванда", "Lavender", "Лаванда"), false, 0x4b3995, 0xfbfaff, 0xe9e6ff, 0xffffff, 84),
    AMOLED(StudioLabel("AMOLED"), true, 0xf5f5f5, 0x000000, 0x000000, 0x000000, 86),
    PRISM(StudioLabel("Призма", "Prism", "Призма"), true, 0xffdff5, 0x41085e, 0x861348, 0x46043f, 76),
    ONYX(StudioLabel("Оникс", "Onyx", "Онікс"), true, 0xefcdff, 0x06010c, 0x25051f, 0x12051d, 74),
    IRIS(StudioLabel("Ирис", "Iris", "Ірис"), true, 0xcb98ff, 0x2a0c36, 0x2a0c36, 0x351343, 100),
    BAD_TRIP(StudioLabel("Bad Trip"), true, 0xc2ff46, 0x070819, 0x1b0b30, 0x0a0919, 84),
    MIDNIGHT(StudioLabel("Полночь", "Midnight", "Опівніч"), true, 0xadcaff, 0x071125, 0x180f30, 0x080e20, 72),
    NEON(StudioLabel("Неон", "Neon", "Неон"), true, 0x4aface, 0x001d26, 0x230539, 0x030f19, 76),
    HOLOGRAPHIC(StudioLabel("Голограмма", "Hologram", "Голограма"), true, 0xd9b7ff, 0x290d49, 0x032644, 0x150d2f, 68),
    GLASS(StudioLabel("Стекло", "Glass", "Скло"), true, 0xd3f7ff, 0x173b4b, 0x241733, 0x0d1a26, 54),
    SUNSET(StudioLabel("Закат", "Sunset", "Захід сонця"), true, 0xffb184, 0x451728, 0x110b29, 0x230f1b, 76),
    PEARL(StudioLabel("Жемчуг", "Pearl", "Перлина"), false, 0x4f5168, 0xfffcfa, 0xdfe7ef, 0xfffefe, 92),
    ICE(StudioLabel("Лёд", "Ice", "Крига"), false, 0x005974, 0xe0f3ff, 0xd8fff6, 0xf7fdff, 76),
    TITANIUM(StudioLabel("Титан", "Titanium", "Титан"), true, 0xc3dbf3, 0x0b121a, 0x213447, 0x141b24, 79),
    DEEP_SEA(StudioLabel("Глубина", "Depth", "Глибина"), true, 0x72f4d8, 0x030f26, 0x063b3d, 0x0a2230, 61),
    ORBITAL(StudioLabel("Орбита", "Orbit", "Орбіта"), true, 0xffc28f, 0x090716, 0x38212a, 0x1c1220, 73),
    PORCELAIN(StudioLabel("Фарфор", "Porcelain", "Порцеляна"), false, 0x745637, 0xfff8ef, 0xf0e3ce, 0xfffbf4, 82),
    MERCURY(StudioLabel("Ртуть", "Mercury", "Ртуть"), true, 0xd7e9f4, 0x090d14, 0x20323c, 0x101b23, 73),
    AFTERGLOW(StudioLabel("Заря", "Dawn", "Світанок"), true, 0xffbb95, 0x240d24, 0x4f2324, 0x29121a, 74),
    FROST(StudioLabel("Иней", "Frost", "Іній"), false, 0x255c76, 0xe9f7fe, 0xcbe5f1, 0xf3fbff, 81);

    val title: String get() = caption.text
    internal val iridescent get() = this == PRISM || this == ONYX || this == BAD_TRIP
    internal val expressive get() = this == AMOLED || this == IRIS || this == BAD_TRIP
}

enum class GradientMode(private val caption: StudioLabel) {
    SOLID(StudioLabel("Один цвет", "Solid", "Один колір")), VERTICAL(StudioLabel("Вертикаль", "Vertical", "Вертикаль")), DIAGONAL(StudioLabel("Диагональ", "Diagonal", "Діагональ")), RADIAL(StudioLabel("Сияние", "Glow", "Сяйво"));

    val title: String get() = caption.text
}

enum class ButtonStyle(private val caption: StudioLabel) {
    FILLED(StudioLabel("Заливка", "Filled", "Заливка")), TONAL(StudioLabel("Тон", "Tonal", "Відтінок")), OUTLINE(StudioLabel("Контур", "Outline", "Контур"));

    val title: String get() = caption.text
}

enum class IconStyle(private val caption: StudioLabel) {
    ROUNDED(StudioLabel("Мягкие", "Rounded", "М’які")), OUTLINED(StudioLabel("Контур", "Outline", "Контур")), SHARP(StudioLabel("Прямые", "Sharp", "Гострі"));

    val title: String get() = caption.text
}

@Immutable
data class Palette(
    val look: StudioLook,
    val accent: Int = look.accent,
    val start: Int = look.start,
    val end: Int = look.end,
    val panel: Int = look.panel,
    val text: Int = if (look.dark) 0xf5f6ff else 0x171723,
    val icons: Int = look.accent,
    val gradient: GradientMode = if (start == end) GradientMode.SOLID else GradientMode.DIAGONAL,
    val opacity: Int = look.opacity,
    val dark: Boolean = look.dark
)

// Each pair has its own pigments. A simple inverse tends to turn tinted shadows
// grey, and the same highlight colour needs different contrast in daylight.
internal fun StudioLook.palette(dark: Boolean): Palette {
    val base = Palette(this)
    if (this == StudioLook.PRISM && dark) return base.copy(text = 0xfffbff, icons = 0xfff4fc)
    if (this == StudioLook.ONYX && dark) return base.copy(text = 0xfff8ff, icons = 0xf9ecff)
    if (this == StudioLook.IRIS && dark) return base.copy(text = 0xf5e1ff, icons = 0xdab0ff)
    if (this == StudioLook.BAD_TRIP && dark) return base.copy(text = 0xfcfaff, icons = 0x78faff)
    if (this.dark == dark) return base
    fun pair(accent: Int, start: Int, end: Int, panel: Int, ink: Int, icons: Int = accent) =
        Palette(this, accent, start, end, panel, ink, icons, dark = dark)
    return when (this) {
        StudioLook.LAVENDER -> pair(0xd0bfff, 0x0b081b, 0x24174a, 0x100d22, 0xfcfaff, 0xe0d5ff)
        StudioLook.AMOLED -> pair(0x151519, 0xf7f7f8, 0xf7f7f8, 0xffffff, 0x141418)
        StudioLook.PRISM -> pair(0x791755, 0xffe0ef, 0xffebcf, 0xfff4f8, 0x27082e, 0x4b0b49)
        StudioLook.ONYX -> pair(0x511277, 0xf3e4ff, 0xffdaee, 0xfcf4ff, 0x1b0528, 0x3d0d52)
        StudioLook.IRIS -> pair(0x220832, 0xc482ff, 0xc482ff, 0xd9acff, 0x100416, 0x271136)
        StudioLook.BAD_TRIP -> pair(0x4714ba, 0xece4ff, 0xc6fff3, 0xfffaff, 0x11072d, 0x5b168d)
        StudioLook.MIDNIGHT -> pair(0x354eaa, 0xe9f3ff, 0xe6e1fa, 0xf9fbff, 0x141e3a)
        StudioLook.NEON -> pair(0x006155, 0xe0fff3, 0xe5effd, 0xf6fffc, 0x062b2e, 0x5545a8)
        StudioLook.HOLOGRAPHIC -> pair(0x733099, 0xfce6ff, 0xcbeaff, 0xfffaff, 0x351b45, 0x5049ac)
        StudioLook.GLASS -> pair(0x2c546f, 0xd9f5ff, 0xeadcfb, 0xf7fdff, 0x18263c)
        StudioLook.SUNSET -> pair(0x9c3542, 0xffe6ce, 0xefd8ff, 0xfff9f4, 0x3f1b30, 0x95365c)
        StudioLook.PEARL -> pair(0xd2d8e9, 0x14151e, 0x292b38, 0x1c1d26, 0xf7f7fc)
        StudioLook.ICE -> pair(0x7ceadf, 0x071921, 0x093444, 0x0b202e, 0xecffff)
        StudioLook.TITANIUM -> pair(0x365370, 0xf3f7fa, 0xd1dcef, 0xf8fafd, 0x172b3b)
        StudioLook.DEEP_SEA -> pair(0x005963, 0xd6fff6, 0xd0e3ff, 0xf2ffff, 0x092e39)
        StudioLook.ORBITAL -> pair(0x954313, 0xfff2d6, 0xeadffb, 0xfff9ee, 0x371c19)
        StudioLook.PORCELAIN -> pair(0xf1c397, 0x17110f, 0x302525, 0x261c19, 0xfff6eb)
        StudioLook.MERCURY -> pair(0x405467, 0xf9fdff, 0xd3e0e6, 0xfbfcff, 0x162327)
        StudioLook.AFTERGLOW -> pair(0x993551, 0xfff2dd, 0xffd5dd, 0xfff9f7, 0x431c2e)
        StudioLook.FROST -> pair(0x9ee0ff, 0x10182c, 0x1d384b, 0x142232, 0xeeffff)
    }
}

@Immutable
data class VisualOptions(
    val enabled: Boolean = true,
    val style: VisualStyle = VisualStyle.HOLOGRAM,
    val preset: Int = 0,
    val response: Int = 100,
    val brightness: Int = 78,
    val hdr: Boolean = false,
    val speed: Int = 100,
    val fps: Int = 120,
    val matchTheme: Boolean = true,
    val hue: Int = 0,
    val nativeResolution: Boolean = true,
    val version: VisualVersion = VisualVersion.CURRENT
) {
    val simulated get() = style.simulated && (version == VisualVersion.CURRENT || version == VisualVersion.TURBULENT)
    val shader get() = when (version) {
        VisualVersion.ORIGINAL -> if (style.simulated) "metal610" else "${style.shader}610"
        VisualVersion.CLASSIC -> "metal611"
        VisualVersion.DROPLET -> "metal"
        VisualVersion.FOIL -> "mercury"
        VisualVersion.TURBULENT -> "fluid-metal614"
        VisualVersion.CURRENT -> if (style.simulated) "fluid-metal" else style.shader
    }

    fun sameEffect(other: VisualOptions) = style == other.style && preset == other.preset && version == other.version
}

@Immutable
data class Appearance(
    val dark: Boolean = true,
    val night: Palette = Palette(StudioLook.MIDNIGHT),
    val day: Palette = Palette(StudioLook.PEARL),
    val visuals: VisualOptions = VisualOptions(),
    val particles: Boolean = false,
    val particleStyle: ParticleStyle = ParticleStyle.SNOW,
    val particleDensity: Int = 100,
    val particleSpeed: Int = 100,
    val font: StudioFont = StudioFont.SYSTEM,
    val textScale: Int = 100,
    val radius: Int = 20,
    val borders: Boolean = true,
    val coverTint: Boolean = false,
    val buttonStyle: ButtonStyle = ButtonStyle.FILLED,
    val buttonRadius: Int = 28,
    val iconStyle: IconStyle = IconStyle.ROUNDED,
    val iconScale: Int = 100,
    val animations: Boolean = true,
    val animationSpeed: Int = 100,
    val liquidGlass: Boolean = false,
    val glassDepth: Int = 100,
    val glassDispersion: Int = 65,
    val glassHighlights: Int = 70,
    val glassTint: Int = 52,
    val glassRimWidth: Int = 34,
    val panelBlur: Int = 0,
    val panelTilt: Boolean = false,
    val parallax: Int = 35,
    val panelEntry: PanelEntry = PanelEntry()
) {
    val palette get() = if (dark) night else day
    internal val iridescentGlass get() = liquidGlass && palette.look.iridescent
    internal val iris get() = !liquidGlass && palette.look == StudioLook.IRIS
    internal val badTrip get() = palette.look == StudioLook.BAD_TRIP
    // Apply the theme's type size independently of the saved accessibility scale.
    internal val typeScale get() = textScale / 100f * when {
        iris -> 1.20f
        badTrip -> 1.12f
        else -> 1f
    }
    val panelEffects get() = liquidGlass || panelBlur > 0
    val tiltActive get() = panelTilt && animations && parallax > 0
    val blurDp get() = panelBlur.coerceIn(0, 100) * .32f

    fun withPalette(value: Palette): Appearance =
        if (value.dark) copy(dark = true, night = value) else copy(dark = false, day = value)

    fun toggleMode(saved: Appearance? = null): Appearance {
        val other = if (dark) day else night
        val next = withPalette(if (other.look == palette.look) other else palette.look.palette(!dark))
        if (palette.look != StudioLook.LAVENDER) return next
        // Lavender has different motion and particles in each mode. Keep the two
        // colour palettes current even when restoring the other mode's edits.
        val pair = saved?.takeIf { it.dark == next.dark && it.palette.look == StudioLook.LAVENDER }
            ?: lavender(next.dark)
        return pair.copy(day = next.day, night = next.night, panelTilt = panelTilt, parallax = parallax, panelEntry = panelEntry)
    }

    fun withLook(look: StudioLook): Appearance {
        val design = when (look) {
            StudioLook.LAVENDER -> return lavender(dark).copy(panelTilt = panelTilt, parallax = parallax, panelEntry = panelEntry)
            StudioLook.AMOLED, StudioLook.IRIS -> LookDesign(VisualStyle.PARTICLES, 0, 0, glass = false)
            StudioLook.PRISM -> LookDesign(VisualStyle.PRISM, 0, 96, depth = 64, split = 23, tint = 36, width = 19)
            StudioLook.ONYX -> LookDesign(VisualStyle.ONYX, 0, 100, depth = 72, split = 22, tint = 18, width = 21)
            StudioLook.BAD_TRIP -> LookDesign(VisualStyle.BAD_TRIP, 0, 100, depth = 86, split = 42, tint = 74, width = 18)
            StudioLook.MIDNIGHT -> LookDesign(VisualStyle.AURORA, 1, 62, tint = 68)
            StudioLook.NEON -> LookDesign(VisualStyle.PLASMA, 1, 64, split = 38, tint = 72)
            StudioLook.HOLOGRAPHIC -> LookDesign(VisualStyle.HOLOGRAM, 0, 67, split = 52, width = 26)
            StudioLook.GLASS -> LookDesign(VisualStyle.CAUSTICS, 2, 70, depth = 50, split = 19, tint = 59, width = 24)
            StudioLook.SUNSET -> LookDesign(VisualStyle.FLUID, 2, 82, depth = 38, split = 20)
            StudioLook.PEARL -> LookDesign(VisualStyle.MESH, 0, 62, split = 5, tint = 61)
            StudioLook.ICE -> LookDesign(VisualStyle.CHROME, 0, 71, split = 12)
            StudioLook.TITANIUM -> LookDesign(VisualStyle.CHROME, 1, 66, depth = 26, split = 4, width = 12)
            StudioLook.DEEP_SEA -> LookDesign(VisualStyle.CAUSTICS, 0, 78, depth = 46, width = 28)
            StudioLook.ORBITAL -> LookDesign(VisualStyle.ECLIPSE, 0, 76, depth = 24, tint = 70)
            StudioLook.PORCELAIN -> LookDesign(VisualStyle.RIBBONS, 1, 64, depth = 23, split = 6)
            StudioLook.MERCURY -> LookDesign(VisualStyle.METAL, 0, 67, split = 4, width = 22)
            StudioLook.AFTERGLOW -> LookDesign(VisualStyle.AURORA, 2, 74, tint = 62)
            StudioLook.FROST -> LookDesign(VisualStyle.MESH, 2, 74, depth = 28, split = 8)
        }
        // Neither the snow nor the boosted motion belongs to the next look.
        // Keep the user's rendering, layout and accessibility preferences.
        val source = if (palette.look == StudioLook.LAVENDER || palette.look.iridescent || look.iridescent ||
            palette.look == StudioLook.IRIS || look == StudioLook.IRIS) Appearance(
            dark = dark, textScale = textScale, iconScale = iconScale, animations = animations,
            panelTilt = panelTilt, parallax = parallax, panelEntry = panelEntry,
            visuals = visuals.copy(response = 100, speed = 100)
        ) else this
        return source.copy(
            day = look.palette(false), night = look.palette(true),
            visuals = source.visuals.copy(enabled = look.iridescent || source.visuals.enabled,
                style = design.style, preset = design.preset, matchTheme = !look.iridescent, hue = 0,
                version = VisualVersion.CURRENT, brightness = design.brightness),
            font = when (look) {
                StudioLook.IRIS -> StudioFont.MANROPE
                StudioLook.BAD_TRIP -> StudioFont.ONEST
                else -> StudioFont.UNBOUNDED
            },
            radius = if (look.expressive) 26 else 32, buttonRadius = 32,
            iconStyle = IconStyle.ROUNDED, buttonStyle = ButtonStyle.FILLED, liquidGlass = design.glass,
            borders = look != StudioLook.IRIS, glassDepth = design.depth, glassDispersion = design.split,
            glassHighlights = if (look.iridescent) 100 else source.glassHighlights,
            glassTint = design.tint, glassRimWidth = design.width
        )
    }

    companion object {
        fun defaults() = lavender(dark = true)

        internal fun lavender(dark: Boolean) = Appearance(
            dark = dark, day = StudioLook.LAVENDER.palette(false), night = StudioLook.LAVENDER.palette(true),
            coverTint = dark,
            visuals = VisualOptions(
                style = VisualStyle.FLUID, preset = 3, brightness = 90,
                response = if (dark) 200 else 100, speed = if (dark) 200 else 100
            ),
            particles = dark, particleDensity = if (dark) 250 else 100, particleSpeed = if (dark) 300 else 100,
            liquidGlass = true, glassDepth = 82, glassDispersion = 32, glassHighlights = 100,
            glassRimWidth = 24, glassTint = 30, panelBlur = 2,
            radius = 32, buttonRadius = 32, font = StudioFont.UNBOUNDED,
            animationSpeed = if (dark) 50 else 100
        )
    }

    fun duration(ms: Int) = if (animations) ms * 100 / animationSpeed else 0

    // Only the theme receives this copy. All edits and saves use the user's
    // original palette and settings, including while the effects are paused.
    internal fun forDisplay(mode: VisualMode): Appearance {
        if (!mode.simple) return this
        return withPalette(palette.copy(gradient = GradientMode.SOLID, opacity = 100))
            .copy(visuals = visuals.copy(enabled = false, hdr = false), particles = false, liquidGlass = false, panelBlur = 0, parallax = 0)
    }
}

private data class LookDesign(
    val style: VisualStyle, val preset: Int, val brightness: Int,
    val depth: Int = 33, val split: Int = 14, val tint: Int = 65, val width: Int = 18,
    val glass: Boolean = true
)

val LocalAppearance = compositionLocalOf { Appearance.defaults() }

internal enum class VisualMode {
    NORMAL, POWER_SAVING, COOLING;

    val simple get() = this != NORMAL
}

internal val LocalVisualMode = compositionLocalOf { VisualMode.NORMAL }

// Keep the two 6.02 keys; switching between light and dark should also restore
// the user's last palette in that mode. Never include these keys in DSP presets.
class AppearanceStore(private val prefs: SharedPreferences) {
    private inline fun <reified E : Enum<E>> readEnum(key: String, default: E): E {
        val saved = prefs.getString("look_$key", null)
        return enumValues<E>().firstOrNull { it.name == saved } ?: default
    }

    private fun number(key: String, default: Int, range: IntRange = 0..0xffffff) =
        prefs.getInt("look_$key", default).coerceIn(range)

    private fun readPalette(key: String, default: Palette): Palette {
        val look = readEnum(key, default.look)
        val base = look.palette(default.dark)
        val saved = base.copy(
            accent = number("${key}_accent", base.accent),
            start = number("${key}_start", base.start),
            end = number("${key}_end", base.end),
            panel = number("${key}_panel", base.panel),
            text = number("${key}_text", base.text),
            icons = number("${key}_icons", base.icons),
            gradient = readEnum("${key}_gradient", base.gradient),
            opacity = number("${key}_opacity", base.opacity, 42..100)
        )
        // 6.22 generated a grey night palette for Lavender. Upgrade an exact
        // match only; changing even one swatch keeps that whole custom palette.
        if (look != StudioLook.LAVENDER || prefs.getInt("look_revision", 0) >= 624) return saved
        val old = if (default.dark) {
            Palette(look, 0xb3abd2, 0x202021, 0x2e2e33, 0x0f0f0f, 0xf5f6ff, 0xb3abd2, opacity = 84, dark = true)
        } else {
            Palette(look, 0x4b3995, 0xfbfaff, 0xe9e6ff, 0xffffff, 0x171723, 0x4b3995, opacity = 84)
        }
        val previous = if (default.dark) {
            Palette(look, 0xcbb1ff, 0x100c20, 0x2d1f4a, 0x1d152f, 0xf7f1ff, 0xd6c0ff, opacity = 90, dark = true)
        } else {
            Palette(look, 0x6040ba, 0xf7f4ff, 0xded7ff, 0xfefcff, 0x24183f, 0x6345aa, opacity = 90)
        }
        return if (saved == old || saved == previous) base else saved
    }

    fun load(): Appearance {
        val revision = prefs.getInt("look_revision", 0)
        val dark = prefs.getBoolean("dark", !prefs.contains("look_day"))
        val preset = Appearance.lavender(dark)
        // The 6.24–6.26 stock profiles had the same effects in both modes.
        // Also use their values for missing keys in older preference files.
        val previous = Appearance.lavender(false).copy(
            dark = dark, glassDepth = 28, glassDispersion = 10, glassHighlights = 70,
            glassTint = 62, glassRimWidth = 14
        )
        val a = if (revision < 627) previous else preset
        val v = a.visuals
        val style = readEnum("style", v.style)
        val night = readPalette("night", a.night)
        val day = readPalette("day", a.day)
        val lavender = (if (dark) night else day).look == StudioLook.LAVENDER
        val loaded = a.copy(
            night = night, day = day,
            visuals = v.copy(
                enabled = prefs.getBoolean("look_visuals", v.enabled),
                style = style,
                preset = number("preset", v.preset, style.presets.indices),
                response = number("response", v.response, 0..200),
                brightness = number("brightness", v.brightness, 0..100),
                hdr = prefs.getBoolean("look_hdr", v.hdr),
                speed = number("speed", v.speed, 25..200),
                fps = number("fps", v.fps).takeIf { it == 60 || it == 90 || it == 120 } ?: v.fps,
                matchTheme = prefs.getBoolean("look_match_theme", v.matchTheme),
                hue = number("hue", v.hue, -180..180),
                nativeResolution = prefs.getBoolean("look_native", v.nativeResolution),
                version = readEnum("visual_version", v.version).takeIf { it in style.versions } ?: v.version
            ),
            particles = prefs.getBoolean("winter_snow", a.particles),
            particleStyle = readEnum("particle_style", ParticleStyle.SNOW),
            particleDensity = number("density", a.particleDensity, 10..250),
            particleSpeed = number("snow_speed", a.particleSpeed, 25..300),
            font = readEnum("font", a.font),
            textScale = number("text_scale", a.textScale, 85..125),
            radius = number("radius", a.radius, 0..32),
            borders = prefs.getBoolean("look_borders", a.borders),
            coverTint = prefs.getBoolean("look_cover_tint", a.coverTint),
            buttonStyle = readEnum("buttons", a.buttonStyle),
            buttonRadius = number("button_radius", a.buttonRadius, 0..32),
            iconStyle = readEnum("icons", a.iconStyle),
            iconScale = number("icon_scale", a.iconScale, 80..125),
            animations = prefs.getBoolean("look_animations", a.animations),
            animationSpeed = number("animation_speed", a.animationSpeed, 50..200),
            liquidGlass = prefs.getBoolean("look_liquid_glass", a.liquidGlass),
            glassDepth = number("glass_depth", a.glassDepth, 0..180),
            glassDispersion = number("glass_dispersion", a.glassDispersion, 0..100),
            glassHighlights = number("glass_highlights", a.glassHighlights, 0..100),
            glassTint = number("glass_tint", a.glassTint, 0..100),
            glassRimWidth = number("glass_rim_width", a.glassRimWidth, 8..164),
            panelBlur = number("panel_blur", if (lavender) preset.panelBlur else 0, 0..100),
            // 6.30.1 wrote its on-by-default value even on unrelated edits.
            // Only a new explicit opt-in should start the motion sensor.
            panelTilt = prefs.getBoolean("look_panel_tilt_opt_in", false),
            parallax = number("parallax", a.parallax, 0..100),
            panelEntry = PanelEntry(
                enabled = prefs.getBoolean("look_entry", false),
                direction = readEnum("entry_direction", a.panelEntry.direction),
                curve = readEnum("entry_curve", a.panelEntry.curve),
                durationMs = number("entry_ms", a.panelEntry.durationMs, 100..1000),
                travel = number("entry_travel", a.panelEntry.travel, 5..100),
                staggerMs = number("entry_gap", a.panelEntry.staggerMs, 0..150)
            )
        )
        if (!lavender) return loaded
        // Upgrade the complete old preset only. A changed optical value, including
        // an explicit zero blur, means the listener has tuned this material.
        if (revision in 627 until 631 && loaded.liquidGlass && loaded.glassDepth == 180 &&
            loaded.glassDispersion == 100 && loaded.glassHighlights == 100 &&
            loaded.glassRimWidth == 164 && loaded.glassTint == 33 && loaded.panelBlur == 25) {
            return loaded.copy(glassDepth = preset.glassDepth, glassDispersion = preset.glassDispersion,
                glassRimWidth = preset.glassRimWidth, glassTint = preset.glassTint, panelBlur = preset.panelBlur)
        }
        if (revision >= 627) return loaded
        val migrated = if (revision < 624) migrateLegacy(loaded, previous) else loaded
        // Retain every edited slider. A custom swatch on either side is kept
        // even when the remaining settings match the old preset exactly.
        if (migrated == previous.copy(day = migrated.day, night = migrated.night)) {
            return preset.copy(day = migrated.day, night = migrated.night)
        }
        return migrated
    }

    private fun migrateLegacy(loaded: Appearance, a: Appearance): Appearance {
        // A custom rim, for example, shouldn't prevent migration of the stock font.
        val usedDefault = loaded.font == StudioFont.ONEST &&
            loaded.radius == 26 && loaded.buttonRadius == 28
        val stockGlass = loaded.glassDepth == 32 && loaded.glassTint == 82
        val stockFluid = loaded.visuals.style == VisualStyle.FLUID &&
            loaded.visuals.preset == 3 && loaded.visuals.brightness == 66
        return loaded.copy(
            font = if (usedDefault) a.font else loaded.font,
            radius = if (usedDefault) a.radius else loaded.radius,
            buttonRadius = if (usedDefault) a.buttonRadius else loaded.buttonRadius,
            glassDepth = if (stockGlass) a.glassDepth else loaded.glassDepth,
            glassTint = if (stockGlass) a.glassTint else loaded.glassTint,
            visuals = if (stockFluid) loaded.visuals.copy(brightness = a.visuals.brightness) else loaded.visuals
        )
    }

    private fun SharedPreferences.Editor.palette(mode: String, p: Palette) {
        val key = "look_$mode"
        putString(key, p.look.name)
        putInt("${key}_accent", p.accent)
        putInt("${key}_start", p.start)
        putInt("${key}_end", p.end)
        putInt("${key}_panel", p.panel)
        putInt("${key}_text", p.text)
        putInt("${key}_icons", p.icons)
        putString("${key}_gradient", p.gradient.name)
        putInt("${key}_opacity", p.opacity)
    }

    fun save(a: Appearance) {
        prefs.edit().apply {
            putBoolean("dark", a.dark)
            palette("night", a.night)
            palette("day", a.day)
            val v = a.visuals
            putBoolean("look_cover_tint", a.coverTint)
            putBoolean("look_visuals", v.enabled)
            putString("look_style", v.style.name)
            putString("look_visual_version", v.version.name)
            putInt("look_preset", v.preset)
            putInt("look_response", v.response)
            putInt("look_brightness", v.brightness)
            putBoolean("look_hdr", v.hdr)
            putInt("look_speed", v.speed)
            putInt("look_fps", v.fps)
            putBoolean("look_match_theme", v.matchTheme)
            putInt("look_hue", v.hue)
            putBoolean("look_native", v.nativeResolution)
            putBoolean("look_liquid_glass", a.liquidGlass)
            putInt("look_revision", 631)
            putInt("look_glass_depth", a.glassDepth)
            putInt("look_glass_dispersion", a.glassDispersion)
            putInt("look_glass_highlights", a.glassHighlights)
            putInt("look_glass_tint", a.glassTint)
            putInt("look_glass_rim_width", a.glassRimWidth)
            putInt("look_panel_blur", a.panelBlur)
            putInt("look_parallax", a.parallax)
            putBoolean("look_panel_tilt_opt_in", a.panelTilt)
            putBoolean("look_entry", a.panelEntry.enabled)
            putString("look_entry_direction", a.panelEntry.direction.name)
            putString("look_entry_curve", a.panelEntry.curve.name)
            putInt("look_entry_ms", a.panelEntry.durationMs)
            putInt("look_entry_travel", a.panelEntry.travel)
            putInt("look_entry_gap", a.panelEntry.staggerMs)
            putBoolean("winter_snow", a.particles)
            putString("look_particle_style", a.particleStyle.name)
            putInt("look_density", a.particleDensity)
            putInt("look_snow_speed", a.particleSpeed)
            putString("look_font", a.font.name)
            putInt("look_text_scale", a.textScale)
            putInt("look_radius", a.radius)
            putBoolean("look_borders", a.borders)
            putString("look_buttons", a.buttonStyle.name)
            putInt("look_button_radius", a.buttonRadius)
            putString("look_icons", a.iconStyle.name)
            putInt("look_icon_scale", a.iconScale)
            putBoolean("look_animations", a.animations)
            putInt("look_animation_speed", a.animationSpeed)
        }.apply()
    }
}
