package studio.audio

import android.content.Context
import android.graphics.Typeface
import android.os.Build
import androidx.annotation.FontRes
import androidx.annotation.RequiresApi
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.*
import android.graphics.fonts.Font as PlatformFont
import android.graphics.fonts.FontFamily as PlatformFamily
import android.graphics.fonts.FontStyle as PlatformStyle

val LocalNumericFont = compositionLocalOf<FontFamily> { FontFamily.Monospace }

// Each family is resolved only when first displayed. Real variable weights are
// used for headings and labels. All font files and OFL notices ship in the APK.
enum class StudioFont(
    private val caption: StudioLabel,
    @param:FontRes val resource: Int,
    @param:FontRes val bold: Int = 0,
    @param:FontRes val cyrillic: Int = 0,
    val variable: Boolean = bold == 0 && resource != 0
) {
    SYSTEM(StudioLabel("Системный", "System", "Системний"), 0),
    TEKTUR(StudioLabel("Tektur"), R.font.tektur),
    TIKTOK_SANS(StudioLabel("TikTok Sans"), R.font.tiktoksans),
    MONTSERRAT_ALTERNATES(StudioLabel("Montserrat Alternates"), R.font.montserratalternates, R.font.montserratalternates_bold),
    RUBIK_GLITCH(StudioLabel("Rubik Glitch"), R.font.rubikglitch, variable = false),
    TINY5(StudioLabel("Tiny5"), R.font.tiny5),
    SN_PRO(StudioLabel("SN Pro"), R.font.snpro),
    JURA(StudioLabel("Jura"), R.font.jura),
    RUBIK_BUBBLES(StudioLabel("Rubik Bubbles"), R.font.rubikbubbles, variable = false),
    GEIST(StudioLabel("Geist"), R.font.geist),
    HANDJET(StudioLabel("Handjet"), R.font.handjet),
    OSWALD(StudioLabel("Oswald"), R.font.oswald),
    RUBIK_WET_PAINT(StudioLabel("Rubik Wet Paint"), R.font.rubikwetpaint, variable = false),
    GABRIELA(StudioLabel("Gabriela"), R.font.gabriela, variable = false),
    PACIFICO(StudioLabel("Pacifico"), R.font.pacifico, variable = false),
    MONOCRAFT(StudioLabel("Monocraft"), R.font.monocraft, R.font.monocraft_bold),
    JETBRAINS(StudioLabel("JetBrains Mono"), R.font.jetbrainsmono),
    FIRA(StudioLabel("Fira Code"), R.font.firacode),
    PLEX(StudioLabel("IBM Plex Mono"), R.font.ibmplexmono, R.font.ibmplexmono_bold),
    SPACE(StudioLabel("Space Grotesk"), R.font.spacegrotesk, cyrillic = R.font.onest),
    INTER(StudioLabel("Inter"), R.font.inter),
    MANROPE(StudioLabel("Manrope"), R.font.manrope),
    OUTFIT(StudioLabel("Outfit"), R.font.outfit, cyrillic = R.font.manrope),
    ORBITRON(StudioLabel("Orbitron"), R.font.orbitron, cyrillic = R.font.unbounded),
    EXO(StudioLabel("Exo 2"), R.font.exo2),
    RAJDHANI(StudioLabel("Rajdhani"), R.font.rajdhani, R.font.rajdhani_bold, R.font.exo2),
    OXANIUM(StudioLabel("Oxanium"), R.font.oxanium, cyrillic = R.font.exo2),
    AUDIOWIDE(StudioLabel("Audiowide"), R.font.audiowide, cyrillic = R.font.unbounded, variable = false),
    RUBIK(StudioLabel("Rubik"), R.font.rubik),
    NUNITO(StudioLabel("Nunito"), R.font.nunito),
    UNBOUNDED(StudioLabel("Unbounded"), R.font.unbounded),
    RUSSO(StudioLabel("Russo One"), R.font.russoone, variable = false),
    COMFORTAA(StudioLabel("Comfortaa"), R.font.comfortaa),
    ONEST(StudioLabel("Onest"), R.font.onest);

    val title: String get() = caption.text

    @OptIn(ExperimentalTextApi::class)
    val family: FontFamily by lazy {
        when {
            this == SYSTEM -> FontFamily.SansSerif
            cyrillic != 0 && Build.VERSION.SDK_INT >= 29 -> FontFamily(
                PairedFont(this, FontWeight.Normal), PairedFont(this, FontWeight.SemiBold),
                PairedFont(this, FontWeight.Bold)
            )
            bold != 0 -> FontFamily(Font(resource), Font(bold, weight = FontWeight.Bold))
            !variable -> FontFamily(Font(resource))
            else -> FontFamily(listOf(400, 500, 600, 700).map { weight ->
                Font(
                    resource, weight = FontWeight(weight),
                    variationSettings = FontVariation.Settings(FontVariation.weight(weight))
                )
            })
        }
    }
}

// Compose's font list chooses a face by weight, not by character. Use Android's
// real glyph fallback chain so a mixed Russian/Latin title retains its styling.
@RequiresApi(29)
private class PairedFont(
    val face: StudioFont,
    override val weight: FontWeight
) : AndroidFont(FontLoadingStrategy.Blocking, Loader, FontVariation.Settings()) {
    override val style = FontStyle.Normal

    private object Loader : TypefaceLoader {
        override fun loadBlocking(context: Context, font: AndroidFont): Typeface {
            font as PairedFont
            val weight = font.weight.weight
            val face = font.face
            val resource = if (weight >= 600 && face.bold != 0) face.bold else face.resource
            return runCatching {
                fun family(@FontRes id: Int, variable: Boolean): PlatformFamily {
                    val builder = PlatformFont.Builder(context.resources, id)
                    if (variable) builder.setFontVariationSettings("'wght' $weight").setWeight(weight)
                    return PlatformFamily.Builder(builder.build()).build()
                }
                Typeface.CustomFallbackBuilder(family(resource, face.variable))
                    .addCustomFallback(family(face.cyrillic, true))
                    .setSystemFallback("sans-serif")
                    .setStyle(PlatformStyle(weight, PlatformStyle.FONT_SLANT_UPRIGHT))
                    .build()
            }.getOrElse { context.resources.getFont(resource) }
        }

        override suspend fun awaitLoad(context: Context, font: AndroidFont) = loadBlocking(context, font)
    }
}
