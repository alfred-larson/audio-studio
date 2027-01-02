package studio.audio

// Local, offline presets. Paper Shaders (Apache-2.0) and Shabon FX (MIT)
// parameters adapted to a portrait canvas and audio input; see assets/licenses.
// Four RGB stops are followed by speed and the shader's four material parameters.
class VisualPreset(
    private val caption: StudioLabel,
    val first: Int, val second: Int, val third: Int, val fourth: Int,
    val speed: Float,
    val x: Float, val y: Float, val z: Float, val w: Float
) {
    val title: String get() = caption.text
}

enum class VisualVersion(val title: String) {
    CURRENT("6.15"), TURBULENT("6.14"), FOIL("6.13"), DROPLET("6.12"), CLASSIC("6.11"), ORIGINAL("6.10")
}

enum class VisualStyle(
    val title: String,
    val shader: String,
    private val preview: Int?,
    vararg val presets: VisualPreset
) {
    // Shabon FX LiquidMetalBlob: studio metal, thin-film chrome and broad waves.
    METAL("Liquid Metal", "mercury", R.drawable.visual_metal,
        VisualPreset(StudioLabel("Backdrop"), 0x070c18, 0x7183a5, 0xe9f2ff, 0xffffff, .62f, 0f, 1.5f, .10f, 90f),
        VisualPreset(StudioLabel("Noir"), 0x020204, 0x202126, 0x9496a1, 0xf3f4fd, .44f, 0f, 1.5f, 0f, 90f),
        VisualPreset(StudioLabel("Stripes"), 0x030f24, 0x2c5d72, 0x8feefa, 0xffffff, .32f, 0f, 6f, .40f, 0f)
    ),
    CHROME("Iridescent Chrome", "mercury", R.drawable.visual_chrome,
        VisualPreset(StudioLabel("Opal"), 0x090b29, 0x748aff, 0x30fff6, 0xff81dd, .44f, 1f, 1.65f, .26f, 70f),
        VisualPreset(StudioLabel("Titanium"), 0x091322, 0x4d83dd, 0xb9ffd5, 0xffbf79, .35f, 1f, 1.1f, .42f, 116f),
        VisualPreset(StudioLabel("Oil slick"), 0x0d0623, 0xf248cd, 0xffb03f, 0x39eae9, .37f, 1f, 2.45f, .38f, 42f)
    ),
    // Paper Waves: shape, frequency, amplitude, spacing.
    HOLOGRAM("Holographic Waves", "waves", R.drawable.visual_hologram,
        VisualPreset(StudioLabel("Prism"), 0x0d092d, 0x915aff, 0x4dfbfc, 0xff87d3, .46f, 2.25f, .20f, 1f, 1.25f),
        VisualPreset(StudioLabel("Groovy"), 0x1d0a30, 0xea528b, 0xff896b, 0xfcfcee, .52f, 3f, .20f, .25f, 1.17f),
        VisualPreset(StudioLabel("Tangled up"), 0x06161a, 0x133a41, 0xc2d8b6, 0x54f1cd, .38f, 2.07f, .44f, .57f, 1.05f)
    ),
    // Paper Warp: distortion, swirl, shape scale, softness.
    FLUID("Rainbow Fluid", "warp", R.drawable.visual_fluid,
        VisualPreset(StudioLabel("Spectrum"), 0x3625c1, 0x26fae9, 0xffcd6c, 0xff3288, 1.35f, .25f, .8f, .42f, 1f),
        VisualPreset(StudioLabel("Live Ink"), 0x111314, 0x9faeab, 0xf3fee7, 0xf3fee7, 1.2f, .25f, .8f, .28f, .1f),
        VisualPreset(StudioLabel("Passion"), 0x3b1515, 0x954751, 0xffc085, 0xef628f, 1.6f, .09f, .90f, .25f, 1f),
        VisualPreset(StudioLabel("Лаванда", "Lavender", "Лаванда"), 0x2d274a, 0x7867eb, 0xc476ff, 0xa2c8ff, 1.15f, .18f, .72f, .24f, 1.1f)
    ),
    // Shabon FX: layers / scale / density plus each preset's light settings.
    AURORA("Aurora", "aurora", R.drawable.visual_aurora,
        VisualPreset(StudioLabel("Borealis"), 0x00e5a0, 0x6c63ff, 0x00b4d8, 0x020a24, .65f, 5f, 1f, .8f, .07f),
        VisualPreset(StudioLabel("Polar night"), 0x4255ff, 0x39edff, 0xbb57ff, 0x070524, .5f, 4f, 1.16f, 1.2f, -.10f),
        VisualPreset(StudioLabel("Solstice"), 0xff6888, 0xffba70, 0xc64cff, 0x15032a, .74f, 5f, 1.25f, 1.05f, .22f)
    ),
    PLASMA("Neon Plasma", "plasma", R.drawable.visual_plasma,
        VisualPreset(StudioLabel("Neon"), 0xff6b9d, 0x6c63ff, 0x00e5a0, 0x130630, .50f, 1.8f, 1.55f, .5f, .035f),
        VisualPreset(StudioLabel("Laser"), 0x00ffc3, 0x0060fb, 0xfe40dd, 0x020d2c, .7f, 2.4f, 2.2f, .65f, .026f),
        VisualPreset(StudioLabel("Ultraviolet"), 0x8744fc, 0x240752, 0xff479e, 0x11031c, .38f, 1.3f, 2.6f, .37f, .06f)
    ),
    RIBBONS("Metallic Waves", "mercury", R.drawable.visual_ribbons,
        VisualPreset(StudioLabel("Cobalt"), 0x02072e, 0x2257d3, 0x35d5ff, 0xebfaff, .37f, 2f, 1.6f, .10f, 38f),
        VisualPreset(StudioLabel("Rose gold"), 0x220613, 0xaa3e65, 0xff9967, 0xffefd7, .33f, 2f, 1.2f, .21f, 66f),
        VisualPreset(StudioLabel("Jade"), 0x00181e, 0x028c79, 0x48faba, 0xf3ffae, .40f, 2f, 2.1f, .15f, 112f)
    ),
    PARTICLES("Particles", "particles", R.drawable.visual_particles,
        VisualPreset(StudioLabel("Stardust"), 0xf7fbff, 0x51d5ff, 0x8d51f8, 0x060a21, .60f, 20f, .15f, .65f, .8f),
        VisualPreset(StudioLabel("Fireflies"), 0xfffe96, 0xff8a35, 0xb32440, 0x1b0213, .86f, 14f, .2f, .85f, .55f),
        VisualPreset(StudioLabel("Deep sky"), 0xbcfaff, 0x3c59fc, 0x22f3d9, 0x030823, .38f, 32f, .1f, .5f, 1.1f)
    ),
    // Paper Mesh Gradient: distortion, swirl, palette size, orientation.
    MESH("Mesh Gradient", "mesh", R.drawable.visual_mesh,
        VisualPreset(StudioLabel("Bloom"), 0xe0eaff, 0x241d9a, 0xf75092, 0x9f50d3, .56f, .8f, .1f, 4f, 0f),
        VisualPreset(StudioLabel("Purple"), 0xaaa7d7, 0x3c2b8e, 0xaaa7d7, 0x3c2b8e, .6f, 1f, 1f, 2f, 0f),
        VisualPreset(StudioLabel("Beach"), 0xbcecf6, 0x00aaff, 0x00f7ff, 0xffd447, .22f, .8f, .35f, 4f, 1f)
    ),
    GALAXY("Nebula Galaxy", "nebula", R.drawable.visual_galaxy,
        VisualPreset(StudioLabel("Andromeda"), 0xffcbb1, 0x726cff, 0xe655a3, 0x050419, .5f, 0f, .52f, 3f, .42f),
        VisualPreset(StudioLabel("Blue dust"), 0xe5faff, 0x4ca3fa, 0x904cf7, 0x050b21, .46f, 0f, .64f, 2f, .57f),
        VisualPreset(StudioLabel("Ember cloud"), 0xffc374, 0xcd564e, 0x814fe1, 0x17091e, .53f, 0f, .45f, 4f, .50f)
    ),
    ECLIPSE("Event Horizon", "nebula", R.drawable.visual_eclipse,
        VisualPreset(StudioLabel("Accretion"), 0xffd49d, 0xff7034, 0x9951f4, 0x0d051a, .53f, 1f, .51f, 3f, .37f),
        VisualPreset(StudioLabel("Blue eclipse"), 0xbbf6ff, 0x3487f2, 0x46ffe1, 0x030921, .66f, 1f, .47f, 2f, .52f),
        VisualPreset(StudioLabel("Red giant"), 0xffb98a, 0xe64569, 0x903c58, 0x1b050f, .43f, 1f, .58f, 4f, .27f)
    ),
    CAUSTICS("Deepwater Glass", "caustics", R.drawable.visual_caustics,
        VisualPreset(StudioLabel("Lagoon"), 0x88faed, 0x2852a5, 0x74c9ff, 0x020e2e, .43f, 4.3f, .7f, .82f, 0f),
        VisualPreset(StudioLabel("Sunken gold"), 0xfff0ac, 0x9b6343, 0x858dcb, 0x230f18, .38f, 3.2f, .75f, .88f, .43f),
        VisualPreset(StudioLabel("Moonpool"), 0xc3eeff, 0x4d409c, 0x917dff, 0x080820, .41f, 5f, .67f, .7f, .79f)
    ),
    BLOB("Mercury Droplet", "metal", R.drawable.visual_blob,
        VisualPreset(StudioLabel("Silver"), 0x070c18, 0x7183a5, 0xe9f2ff, 0xffffff, .62f, 0f, 1.5f, .10f, 90f),
        VisualPreset(StudioLabel("Opal"), 0x090b29, 0x748aff, 0x30fff6, 0xff81dd, .44f, 1f, 1.65f, .26f, 70f),
        VisualPreset(StudioLabel("Rose gold"), 0x220613, 0xaa3e65, 0xff9967, 0xffefd7, .33f, 2f, 1.2f, .21f, 66f)
    ),
    FOIL("Flowing Foil", "mercury", R.drawable.visual_foil,
        VisualPreset(StudioLabel("Silver"), 0x070c18, 0x7183a5, 0xe9f2ff, 0xffffff, .62f, 0f, 1.5f, .10f, 90f),
        VisualPreset(StudioLabel("Opal"), 0x090b29, 0x748aff, 0x30fff6, 0xff81dd, .44f, 1f, 1.65f, .26f, 70f),
        VisualPreset(StudioLabel("Cobalt"), 0x02072e, 0x2257d3, 0x35d5ff, 0xebfaff, .37f, 2f, 1.6f, .10f, 38f)
    ),
    // Fold scale, crease softness, reflected light intensity and starting phase.
    PRISM("Prism Flow", "prism", R.drawable.visual_prism,
        VisualPreset(StudioLabel("Фуксия", "Fuchsia", "Фуксія"), 0x7202af, 0xff00c6, 0xff690d, 0x1dffdd, .34f, .94f, 1.2f, 1f, 0f),
        VisualPreset(StudioLabel("Лагуна", "Lagoon", "Лагуна"), 0x29078b, 0x2459ff, 0x00eab9, 0xff7ad4, .30f, .90f, 1.5f, .87f, 3.2f),
        VisualPreset(StudioLabel("Коралл", "Coral", "Корал"), 0x7a0d5c, 0xff3159, 0xffaa28, 0xad8cff, .32f, 1f, 1.35f, .92f, 6.4f)
    ),
    // Surface scale, relief, key light and starting phase.
    ONYX("Liquid Onyx", "onyx", R.drawable.visual_onyx,
        VisualPreset(StudioLabel("Аметист", "Amethyst", "Аметист"), 0x020106, 0x360437, 0x9421ff, 0xff039f, .32f, 1f, 1f, 1f, 1.12f),
        VisualPreset(StudioLabel("Кобальт", "Cobalt", "Кобальт"), 0x01030a, 0x0d1d52, 0x4150ff, 0x00f5ff, .28f, .92f, .96f, 1.04f, 3.6f),
        VisualPreset(StudioLabel("Рубин", "Ruby", "Рубін"), 0x090103, 0x390619, 0xff204c, 0xff8231, .31f, .87f, 1.1f, .96f, 6.1f)
    ),
    // One continuous sequence or a single scene. The last four controls are
    // scene, scale, chroma and phase. The chooser draws its own moving swatch.
    BAD_TRIP("Bad Trip", "bad-trip", null,
        VisualPreset(StudioLabel("Все сцены", "All scenes", "Усі сцени"), 0x32f5ff, 0xc2ff46, 0xff279f, 0x864aff, 1.2f, 0f, 1f, 1f, 0f),
        VisualPreset(StudioLabel("Нити", "Filaments", "Нитки"), 0xff460a, 0xffdd12, 0x43fff7, 0xff4092, 1.2f, 1f, 1f, 1f, 0f),
        VisualPreset(StudioLabel("Кислота", "Acid", "Кислота"), 0x70ff0a, 0x00ffbd, 0x0085ff, 0x942aff, 1.2f, 2f, 1f, 1f, 0f),
        VisualPreset(StudioLabel("Ленты", "Ribbons", "Стрічки"), 0xff3594, 0xffdf25, 0x38ff76, 0x1bd9ff, 1.2f, 3f, 1f, 1f, 0f),
        VisualPreset(StudioLabel("Глитч", "Glitch", "Глітч"), 0xff387a, 0xff8323, 0x11fff9, 0xc537ff, 1.2f, 4f, 1f, 1f, 0f),
        VisualPreset(StudioLabel("Вихрь", "Vortex", "Вихор"), 0x4f65ff, 0x75ff33, 0xff2360, 0xffcd04, 1.2f, 5f, 1f, 1f, 0f)
    );

    fun thumbnail(dark: Boolean) = if (this == ONYX && !dark) R.drawable.visual_onyx_day else preview

    val simulated get() = this == METAL || this == CHROME || this == RIBBONS
    val versions get() = when (this) {
        METAL, CHROME, RIBBONS -> VisualVersion.entries
        HOLOGRAM, FLUID, AURORA, PLASMA, PARTICLES, MESH -> listOf(VisualVersion.CURRENT, VisualVersion.ORIGINAL)
        else -> listOf(VisualVersion.CURRENT)
    }
}
