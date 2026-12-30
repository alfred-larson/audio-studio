package studio.audio

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.junit.Test

class AppearanceModesTests {
    @Test fun panelBlurIsOptionalAndIndependentOfLiquidGlass() {
        val bank = preferences()
        val store = AppearanceStore(bank)
        val original = store.load()
        check(original.panelBlur == 0 && original.blurDp == 0f)
        val plain = original.copy(liquidGlass = false)
        check(!plain.panelEffects)
        for (glass in listOf(false, true)) {
            val edited = original.copy(panelBlur = 73, liquidGlass = glass)
            store.save(edited)
            check(store.load() == edited && edited.panelEffects)
            for (mode in listOf(VisualMode.POWER_SAVING, VisualMode.COOLING)) {
                check(!edited.forDisplay(mode).panelEffects)
                check(store.load().panelBlur == 73)
            }
            store.save(edited.copy(panelBlur = 0))
            check(store.load().panelEffects == glass)
        }
        bank.edit().putInt("look_panel_blur", 504).apply()
        check(store.load().blurDp == 32f)
        bank.edit().putInt("look_panel_blur", -9).apply()
        check(store.load().panelBlur == 0)
    }

    private fun checkGlass(a: Appearance) {
        check(a.liquidGlass && a.glassDepth == 180 && a.glassDispersion == 100)
        check(a.glassHighlights == 100 && a.glassRimWidth == 164 && a.glassTint == 33)
        check(a.palette.opacity == 84 && a.radius == 32 && a.borders)
    }

    @Test fun firstLaunchUsesDarkLavender() {
        val a = AppearanceStore(preferences()).load()
        check(a == Appearance.defaults() && a.dark)
        check(a.palette == Palette(StudioLook.LAVENDER, accent = 0xd0bfff, start = 0x0b081b,
            end = 0x24174a, panel = 0x100d22, text = 0xfcfaff, icons = 0xe0d5ff,
            gradient = GradientMode.DIAGONAL, opacity = 84, dark = true))
        checkGlass(a)
        with(a.visuals) {
            check(enabled && style == VisualStyle.FLUID && version.title == "6.15")
            check(style.presets[preset].title == "Лаванда")
            check(response == 200 && brightness == 90 && speed == 200 && fps == 120)
            check(matchTheme && hue == 0)
        }
        check(a.coverTint && a.snow && a.snowDensity == 250 && a.snowSpeed == 300)
        check(a.buttonStyle == ButtonStyle.FILLED && a.buttonRadius == 32)
        check(a.iconStyle == IconStyle.ROUNDED && a.iconScale == 100)
        check(a.animations && a.animationSpeed == 50 && a.duration(100) == 200)
        check(a.textScale == 100 && a.font == StudioFont.UNBOUNDED)
        check(a.forDisplay(VisualMode.NORMAL) == a)
        for (mode in listOf(VisualMode.POWER_SAVING, VisualMode.COOLING)) {
            val simple = a.forDisplay(mode)
            check(!simple.snow && !simple.visuals.enabled && !simple.liquidGlass)
            check(a.snow && a.visuals.enabled && a.liquidGlass)
        }
    }

    @Test fun lightKeepsItsPaletteAndSharesTheGlassPreset() {
        val a = Appearance.defaults()
        val light = a.toggleMode()
        checkGlass(light)
        check(!light.dark && light.palette == Palette(StudioLook.LAVENDER))
        check(!light.snow && light.visuals.response == 100 && light.visuals.speed == 100)
        check(light.toggleMode() == a)
        check(light.withLook(StudioLook.LAVENDER) == light)
        val amoled = a.withLook(StudioLook.AMOLED)
        check(!amoled.snow && !amoled.liquidGlass)
        check(amoled.toggleMode().toggleMode() == amoled)
        check(amoled.withLook(StudioLook.LAVENDER) == a)
        val edited = a.copy(textScale = 110, animations = false, night = a.night.copy(accent = 0xffeedd))
        val ocean = edited.withLook(StudioLook.DEEP_SEA)
        check(!ocean.snow && ocean.visuals.response == 100 && ocean.visuals.speed == 100)
        check(ocean.textScale == 110 && !ocean.animations)
    }

    @Test fun pairedEditsSurviveSavingAndSwitching() {
        val night = Appearance.defaults().copy(snow = false, glassDepth = 120, font = StudioFont.RUBIK)
        val day = night.toggleMode().let { it.copy(day = it.day.copy(accent = 0x443399), glassTint = 48) }
        val bank = preferences()
        AppearanceStore(bank).save(night)
        val restored = day.toggleMode(AppearanceStore(bank).load())
        check(restored == night.copy(day = day.day))
        AppearanceStore(bank).save(day)
        check(restored.toggleMode(AppearanceStore(bank).load()) == day)
        check(restored.toggleMode(night) == restored.toggleMode())
    }

    @Test fun oldProfilesUpgradeWithoutLosingEdits() {
        for (dark in listOf(false, true)) {
            val old = Appearance.defaults().toggleMode().copy(
                dark = dark, glassDepth = 28, glassDispersion = 10, glassHighlights = 70,
                glassRimWidth = 14, glassTint = 62
            )
            val bank = preferences()
            val store = AppearanceStore(bank)
            fun upgrade(value: Appearance): Appearance {
                store.save(value)
                bank.edit().putInt("look_revision", 624).apply()
                return store.load()
            }
            val custom = old.copy(glassTint = 47, snowSpeed = 280, animations = false)
            check(upgrade(old) == Appearance.lavender(dark))
            check(upgrade(custom) == custom)
            val other = old.withLook(StudioLook.NEON)
            check(upgrade(other) == other)
            store.save(old)
            check(store.load() == old)
        }
    }

    // The local Android SDK only supplies interfaces. Model the key/value
    // calls made by AppearanceStore without a device or external test library.
    private fun preferences(): SharedPreferences {
        val entries = mutableMapOf<String, Any?>()
        val types = arrayOf(SharedPreferences::class.java, SharedPreferences.Editor::class.java)
        return Proxy.newProxyInstance(javaClass.classLoader, types) { proxy, method, args ->
            when (method.name) {
                "getString", "getBoolean", "getInt" -> entries.getOrDefault(args[0] as String, args[1])
                "contains" -> entries.containsKey(args[0] as String)
                "edit" -> proxy
                "putString", "putBoolean", "putInt" -> proxy.also { entries[args[0] as String] = args[1] }
                "apply" -> null
                else -> error(method.name)
            }
        } as SharedPreferences
    }
}
