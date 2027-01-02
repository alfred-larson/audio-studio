package studio.audio

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.junit.Test

class AppearanceModesTests {
    @Test fun fullColorThemesKeepTheOriginalGalleryOrderAndGlassSettings() {
        check(StudioLook.entries.take(4) == listOf(
            StudioLook.LAVENDER, StudioLook.AMOLED, StudioLook.PRISM, StudioLook.ONYX
        ))
        checkGlassLook(StudioLook.PRISM, VisualStyle.PRISM)
        checkGlassLook(StudioLook.ONYX, VisualStyle.ONYX)
        checkGlassLook(StudioLook.BAD_TRIP, VisualStyle.BAD_TRIP)
    }

    @Test fun badTripRetainsEverySceneAcrossGlassMaterialDayAndNight() {
        val store = AppearanceStore(preferences())
        val original = Appearance.defaults()
        val theme = original.withLook(StudioLook.BAD_TRIP)
        check(!original.badTrip && theme.badTrip)
        check(theme.visuals.shader == "bad-trip" && theme.visuals.preset == 0)
        val scenes = theme.visuals.style.presets
        check(scenes.map { it.x } == (0..5).map { it.toFloat() })
        for (preset in scenes.indices) {
            val tuned = theme.copy(visuals = theme.visuals.copy(preset = preset, response = 146, speed = 83))
            val material = tuned.copy(liquidGlass = false)
            check(material.expressive && !material.iridescentGlass && !material.iris)
            check(material.toggleMode().expressive)
            check(material.copy(liquidGlass = true) == tuned)
            for (mode in listOf(material, material.toggleMode())) {
                store.save(mode)
                check(store.load() == mode)
                check(mode.withLook(StudioLook.AMOLED).expressive)
                check(mode.withLook(StudioLook.LAVENDER) == Appearance.lavender(mode.dark))
            }
        }
    }

    private fun checkGlassLook(theme: StudioLook, style: VisualStyle) {
        val store = AppearanceStore(preferences())
        val night = Appearance.defaults().withLook(theme)
        check(night == Appearance.defaults().withLook(StudioLook.AMOLED).withLook(theme))
        check(night.toggleMode().toggleMode() == night)
        for (look in listOf(night, night.toggleMode())) {
            check(look.iridescentGlass && !look.expressive && !look.particles)
            check(look.palette == theme.palette(look.dark))
            check(look.visuals.enabled && look.visuals.brightness > 0 && !look.visuals.matchTheme)
            check(look.visuals.style == style && look.visuals.shader == style.shader)
            check(!look.visuals.simulated && look.visuals.fps == 120)
            for (preset in style.presets.indices) {
                val tuned = look.copy(visuals = look.visuals.copy(preset = preset, speed = 135, hue = -25))
                store.save(tuned)
                check(store.load() == tuned)
            }
            check(!look.copy(liquidGlass = false).iridescentGlass)
            check(!look.forDisplay(VisualMode.POWER_SAVING).iridescentGlass)
            check(!look.forDisplay(VisualMode.COOLING).visuals.enabled)
            check(look.withLook(StudioLook.LAVENDER) == Appearance.lavender(look.dark))
            val black = look.withLook(StudioLook.AMOLED)
            check(black.expressive && black.visuals.brightness == 0 && !black.iridescentGlass)
        }
    }

    @Test fun selectingIridescentThemesEnablesTheirBackgroundButDoesNotOverrideLaterEdits() {
        val old = Appearance.defaults()
        val custom = old.copy(animations = false, textScale = 112, iconScale = 95,
            visuals = old.visuals.copy(enabled = false, fps = 90, nativeResolution = false))
        val store = AppearanceStore(preferences())
        for (theme in listOf(StudioLook.PRISM, StudioLook.ONYX, StudioLook.BAD_TRIP)) {
            val next = custom.withLook(theme)
            check(!next.animations && next.textScale == 112 && next.iconScale == 95)
            check(next.visuals.enabled && next.visuals.fps == 90 && !next.visuals.nativeResolution)
            store.save(next.copy(visuals = next.visuals.copy(enabled = false)))
            check(!store.load().toggleMode().visuals.enabled)
        }
    }

    @Test fun irisKeepsItsSolidSurfacesAndDoesNotLeakIntoAmoled() {
        val store = AppearanceStore(preferences())
        val initial = Appearance.defaults()
        val iris = initial.withLook(StudioLook.ONYX).withLook(StudioLook.IRIS)
        check(iris == initial.withLook(StudioLook.IRIS))
        check(iris.withLook(StudioLook.AMOLED) == initial.withLook(StudioLook.AMOLED))
        for (mode in listOf(iris, iris.toggleMode())) {
            check(mode.iris && mode.expressive && !mode.liquidGlass)
            check(mode.palette.opacity == 100 && !mode.borders && !mode.panelEffects)
            check(mode.visuals.brightness == 0 && !mode.particles && mode.font == StudioFont.MANROPE)
            check(mode.typeScale == 1.2f && mode.textScale == 100)
            check(mode.withLook(StudioLook.AMOLED).typeScale == 1f)
            check(mode.copy(textScale = 125).typeScale == 1.5f)
            check(!mode.copy(liquidGlass = true).iris)
            store.save(mode)
            check(store.load() == mode)
        }
    }

    @Test fun amoledKeepsItsBlackBackdropAfterRestartAndManualEditsWin() {
        val store = AppearanceStore(preferences())
        val dark = Appearance.defaults().withLook(StudioLook.AMOLED)
        check(dark.expressive && !dark.copy(liquidGlass = true).expressive)
        check(dark.visuals.brightness == 0 && dark.palette.start == 0 && !dark.particles)
        for (profile in listOf(dark, dark.toggleMode())) {
            for (brightness in listOf(0, 7, 10, 78, 100)) {
                val edited = profile.copy(visuals = profile.visuals.copy(brightness = brightness))
                store.save(edited)
                check(store.load() == edited)
            }
        }
    }

    @Test fun panelEntrySurvivesAppearanceChangesAndClampsInvalidPreferences() {
        val bank = preferences()
        val store = AppearanceStore(bank)
        check(!store.load().panelEntry.enabled)
        val custom = PanelEntry(true, PanelDirection.SCROLL, PanelCurve.SPRING, 467, 82, 91)
        store.save(Appearance.defaults().copy(panelEntry = custom))
        val loaded = store.load()
        check(loaded.panelEntry == custom)
        check(loaded.toggleMode().panelEntry == custom)
        for (look in StudioLook.entries) check(loaded.withLook(look).panelEntry == custom)
        bank.edit().putInt("look_entry_ms", 0).putInt("look_entry_travel", 200)
            .putInt("look_entry_gap", -1).putString("look_entry_curve", "missing").apply()
        check(store.load().panelEntry == custom.copy(durationMs = 100, travel = 100, staggerMs = 0,
            curve = PanelCurve.EASE_OUT))
    }

    @Test fun savedVerticalEntrancesFollowScrollAndKeepTheirTiming() {
        val bank = preferences()
        val store = AppearanceStore(bank)
        val motion = PanelEntry(true, PanelDirection.SCROLL, PanelCurve.BACK, 761, 77, 21)
        store.save(Appearance.defaults().copy(panelEntry = motion))
        for (direction in listOf("ABOVE", "BELOW", "SCROLL")) {
            bank.edit().putString("look_entry_direction", direction).apply()
            check(store.load().panelEntry == motion)
        }
        for (direction in PanelDirection.entries) {
            bank.edit().putString("look_entry_direction", direction.name).apply()
            check(store.load().panelEntry == motion.copy(direction = direction))
        }
    }

    @Test fun panelMotionRequiresExplicitOptInEvenAfterUpgradingFrom631() {
        val bank = preferences()
        val store = AppearanceStore(bank)
        check(!Appearance.defaults().tiltActive && !store.load().tiltActive)
        bank.edit().putBoolean("look_panel_tilt", true).putInt("look_parallax", 69).apply()
        val migrated = store.load()
        check(!migrated.tiltActive && migrated.parallax == 69)
        store.save(migrated.copy(panelTilt = true))
        check(store.load().tiltActive && store.load().parallax == 69)
        store.save(store.load().copy(panelTilt = false))
        check(!store.load().tiltActive)
    }

    @Test fun panelTiltSwitchPreservesStrengthAcrossThemesAndRestarts() {
        val store = AppearanceStore(preferences())
        val off = Appearance.defaults().copy(panelTilt = false, parallax = 61)
        store.save(off)
        val restored = store.load()
        check(restored == off && !restored.tiltActive)
        for (next in listOf(restored.toggleMode(), restored.withLook(StudioLook.NEON),
            restored.withLook(StudioLook.ICE).withLook(StudioLook.LAVENDER))) {
            check(!next.tiltActive && next.parallax == 61)
            check(next.copy(panelTilt = true).tiltActive)
        }
        check(!Appearance.defaults().copy(animations = false).tiltActive)
        check(!Appearance.defaults().forDisplay(VisualMode.POWER_SAVING).tiltActive)
    }

    @Test fun motionChoicesSurviveRestartAndRestWhilePowerSaving() {
        val bank = preferences()
        val store = AppearanceStore(bank)
        check(store.load().particleStyle == ParticleStyle.SNOW && store.load().parallax == 35)
        for (effect in ParticleStyle.entries) {
            val chosen = Appearance.defaults().copy(particleStyle = effect, parallax = 67)
            store.save(chosen)
            check(store.load() == chosen)
            for (mode in listOf(VisualMode.POWER_SAVING, VisualMode.COOLING)) {
                val simple = chosen.forDisplay(mode)
                check(!simple.particles && simple.parallax == 0)
                check(store.load() == chosen)
            }
        }
        bank.edit().putString("look_particle_style", "future").putInt("look_parallax", -1).apply()
        check(store.load().particleStyle == ParticleStyle.SNOW && store.load().parallax == 0)
    }

    @Test fun onlyUnmodifiedLavenderGlassMovesToTheNewOptics() {
        for (dark in listOf(false, true)) {
            val bank = preferences()
            val store = AppearanceStore(bank)
            val preset = Appearance.lavender(dark)
            val previous = preset.copy(glassDepth = 180, glassDispersion = 100,
                glassRimWidth = 164, glassTint = 33, panelBlur = 25)
            store.save(previous)
            check(store.load() == previous)
            bank.edit().putInt("look_revision", 627).apply()
            check(store.load() == preset)
            for (custom in listOf(previous.copy(panelBlur = 0), previous.copy(glassDepth = 150),
                previous.copy(glassTint = 46), previous.copy(liquidGlass = false))) {
                store.save(custom)
                bank.edit().putInt("look_revision", 627).apply()
                check(store.load() == custom)
            }
        }
    }

    @Test fun panelBlurIsOptionalAndIndependentOfLiquidGlass() {
        val bank = preferences()
        val store = AppearanceStore(bank)
        val original = store.load()
        check(original.panelBlur == 2 && original.blurDp in 0.63f..0.65f)
        val plain = original.copy(liquidGlass = false, panelBlur = 0)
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

    @Test fun onlyLavenderDefaultsToBlurAndAnExplicitZeroIsRemembered() {
        val bank = preferences()
        val store = AppearanceStore(bank)
        for (dark in listOf(false, true)) {
            val lavender = Appearance.lavender(dark)
            check(lavender.panelBlur == 2 && lavender.toggleMode().panelBlur == 2)
            store.save(lavender.copy(panelBlur = 0))
            check(store.load().panelBlur == 0)
            for (look in StudioLook.entries) {
                val applied = lavender.withLook(look)
                val expected = if (look == StudioLook.LAVENDER) 2 else 0
                check(applied.panelBlur == expected)
                store.save(applied)
                bank.edit().remove("look_panel_blur").apply()
                check(store.load().panelBlur == expected)
            }
        }
    }

    private fun checkGlass(a: Appearance) {
        check(a.liquidGlass && a.glassDepth == 82 && a.glassDispersion == 32)
        check(a.glassHighlights == 100 && a.glassRimWidth == 24 && a.glassTint == 30)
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
        check(a.coverTint && a.particles && a.particleDensity == 250 && a.particleSpeed == 300)
        check(a.buttonStyle == ButtonStyle.FILLED && a.buttonRadius == 32)
        check(a.iconStyle == IconStyle.ROUNDED && a.iconScale == 100)
        check(a.animations && a.animationSpeed == 50 && a.duration(100) == 200)
        check(a.textScale == 100 && a.font == StudioFont.UNBOUNDED)
        check(a.forDisplay(VisualMode.NORMAL) == a)
        for (mode in listOf(VisualMode.POWER_SAVING, VisualMode.COOLING)) {
            val simple = a.forDisplay(mode)
            check(!simple.particles && !simple.visuals.enabled && !simple.liquidGlass)
            check(a.particles && a.visuals.enabled && a.liquidGlass)
        }
    }

    @Test fun lightKeepsItsPaletteAndSharesTheGlassPreset() {
        val a = Appearance.defaults()
        val light = a.toggleMode()
        checkGlass(light)
        check(!light.dark && light.palette == Palette(StudioLook.LAVENDER))
        check(!light.particles && light.visuals.response == 100 && light.visuals.speed == 100)
        check(light.toggleMode() == a)
        check(light.withLook(StudioLook.LAVENDER) == light)
        val amoled = a.withLook(StudioLook.AMOLED)
        check(!amoled.particles && !amoled.liquidGlass)
        check(amoled.toggleMode().toggleMode() == amoled)
        check(amoled.withLook(StudioLook.LAVENDER) == a)
        val edited = a.copy(textScale = 110, animations = false, night = a.night.copy(accent = 0xffeedd))
        val ocean = edited.withLook(StudioLook.DEEP_SEA)
        check(!ocean.particles && ocean.visuals.response == 100 && ocean.visuals.speed == 100)
        check(ocean.textScale == 110 && !ocean.animations)
    }

    @Test fun pairedEditsSurviveSavingAndSwitching() {
        val night = Appearance.defaults().copy(particles = false, glassDepth = 120, font = StudioFont.RUBIK)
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
            val custom = old.copy(glassTint = 47, particleSpeed = 280, animations = false)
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
                "remove" -> proxy.also { entries.remove(args[0] as String) }
                "putString", "putBoolean", "putInt" -> proxy.also { entries[args[0] as String] = args[1] }
                "apply" -> null
                else -> error(method.name)
            }
        } as SharedPreferences
    }
}
