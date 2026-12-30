package studio.audio

/** Stable codes only. Project files, presets and layout keys never depend on display labels. */
internal enum class StudioLanguage(val tag: String, val nativeName: String) {
    RU("ru", "Русский"),
    EN("en", "English"),
    UK("uk", "Українська");

    companion object {
        @Volatile
        var current = RU

        fun from(tag: String?): StudioLanguage = entries.firstOrNull { it.tag == tag } ?: RU

        /** The OS preference here is the explicit per-app setting, never the device default. */
        fun atLaunch(app: String?, saved: String?, device: () -> String): StudioLanguage {
            fun known(code: String?) = entries.firstOrNull { it.tag == code }
            return known(app) ?: known(saved) ?: from(device())
        }
    }
}

/** JVM-only models also run outside Android. Resolve their captions on access, including enum entries. */
class StudioLabel internal constructor(
    private val ru: String,
    private val en: String = ru,
    private val uk: String = ru
) {
    val text: String get() = localText(ru, en, uk)
}

internal fun localText(ru: String, en: String, uk: String): String = when (StudioLanguage.current) {
    StudioLanguage.RU -> ru
    StudioLanguage.EN -> en
    StudioLanguage.UK -> uk
}
