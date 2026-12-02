package app.passbook.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/** Colour tokens from the Passbook design system (tokens.json v2). Names match the token names. */
data class PbColors(
    val bg: Color, val surface: Color, val glass: Color, val bar: Color, val surfaceRaised: Color, val hairline: Color,
    val borderControl: Color, val ink: Color, val inkMuted: Color, val inkFaint: Color,
    val accent: Color, val onAccent: Color, val accentSoft: Color,
    val gain: Color, val gainSoft: Color, val loss: Color, val lossSoft: Color, val stale: Color, val staleSoft: Color,
    val scrim: Color,
    val toneNeutral: Color, val toneHome: Color, val toneTxn: Color, val toneInvest: Color, val toneSources: Color, val toneWarn: Color,
    /**
     * The outline of a card and the floating bar, and the bar's shadow. On ink a card's fill alone separates it from the page, so
     * both are clear; on paper a white card on an off-white page needs a hairline, and the bar a soft shadow over the cards.
     */
    val edge: Color = Color.Transparent, val barShadow: Color = Color.Transparent,
    /** Ask Passbook's own glow: a dusk rose no tab uses, so the conversation reads as a place of its own. */
    val toneAsk: Color = Color(0xFF4C1F3F),
)

val InkColors = PbColors(
    bg = Color(0xFF07070A), surface = Color(0xFF16161B), glass = Color(0xFF16161B), bar = Color(0xFF202027),
    surfaceRaised = Color(0x17FFFFFF), hairline = Color(0x14FFFFFF), borderControl = Color(0xFF8A8F9A),
    ink = Color(0xFFFFFFFF), inkMuted = Color(0xFFA9ACB8), inkFaint = Color(0xFF9296A3),
    accent = Color(0xFFA3ADFF), onAccent = Color(0xFF0B0E33), accentSoft = Color(0xFF20244F),
    gain = Color(0xFF4CC9B0), gainSoft = Color(0xFF10302B), loss = Color(0xFFFF8F6B), lossSoft = Color(0xFF3A1E16),
    stale = Color(0xFFF0B354), staleSoft = Color(0xFF33270F), scrim = Color(0x99000000),
    toneNeutral = Color(0xFF2A2D36), toneHome = Color(0xFF2E2A8C), toneTxn = Color(0xFF123F7A),
    toneInvest = Color(0xFF5A2470), toneSources = Color(0xFF0C5158), toneWarn = Color(0xFF43310F),
)

val PaperColors = PbColors(
    bg = Color(0xFFF2F2EF), surface = Color(0xFFFFFFFF), glass = Color(0xFFFFFFFF), bar = Color(0xFFFFFFFF),
    surfaceRaised = Color(0x0F000000), hairline = Color(0x1A000000), borderControl = Color(0xFF7A7A76),
    ink = Color(0xFF131416), inkMuted = Color(0xFF595B61), inkFaint = Color(0xFF5F6167),
    accent = Color(0xFF3F4BD8), onAccent = Color(0xFFFFFFFF), accentSoft = Color(0xFFE4E6FB),
    gain = Color(0xFF0B7A6B), gainSoft = Color(0xFFDDF3EE), loss = Color(0xFFB8401A), lossSoft = Color(0xFFFBE6DE),
    stale = Color(0xFF8A5A00), staleSoft = Color(0xFFF8ECD2), scrim = Color(0x6616171C),
    toneNeutral = Color(0xFFDFE0DC), toneHome = Color(0xFFD6D8F6), toneTxn = Color(0xFFCFDCF3),
    toneInvest = Color(0xFFE3D3EE), toneSources = Color(0xFFCDE6E8), toneWarn = Color(0xFFF3E3C0),
    edge = Color(0x17000000), barShadow = Color(0x33000000), toneAsk = Color(0xFFEBD3E1),
)

/**
 * The family every style uses: Google Sans Flex, bundled (open-licensed, see docs/licenses), so the app is set in the same face on
 * every phone. It is one variable file; each weight the styles use is a setting of its weight axis.
 */
object PbFont {
    @OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
    val sans: FontFamily by lazy {
        runCatching {
            FontFamily(listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold).map { w ->
                androidx.compose.ui.text.font.Font(app.passbook.R.font.google_sans_flex, w, variationSettings = androidx.compose.ui.text.font.FontVariation.Settings(androidx.compose.ui.text.font.FontVariation.weight(w.weight)))
            })
        }.getOrDefault(FontFamily.Default)
    }
}

/**
 * Type styles, named as in the design system. Weight carries hierarchy sparingly: figures and titles are medium to semibold and
 * get their presence from size and tight tracking, so a page of money does not read as a page of bold.
 */
object PbType {
    private val sans get() = PbFont.sans
    /** The one figure a page is about, set alone on the page. */
    val amountDisplay get() = TextStyle(fontFamily = sans, fontSize = 60.sp, lineHeight = 64.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.04).em)
    val amountHero get() = TextStyle(fontFamily = sans, fontSize = 46.sp, lineHeight = 52.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.03).em)
    val amountLg get() = TextStyle(fontFamily = sans, fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.025).em)
    val titleRoot get() = TextStyle(fontFamily = sans, fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.025).em)
    val title get() = TextStyle(fontFamily = sans, fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.015).em)
    val section get() = TextStyle(fontFamily = sans, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.01).em)
    /** The name of a card, in sentence case: says what the card is without shouting. */
    val cardTitle get() = TextStyle(fontFamily = sans, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.005).em)
    val heading get() = TextStyle(fontFamily = sans, fontSize = 17.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold)
    /** A sentence meant to be read, not scanned: the Home summary. */
    val lead get() = TextStyle(fontFamily = sans, fontSize = 18.sp, lineHeight = 26.sp, fontWeight = FontWeight.Normal, letterSpacing = (-0.005).em)
    val body get() = TextStyle(fontFamily = sans, fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.Normal)
    val bodyStrong get() = TextStyle(fontFamily = sans, fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
    val control get() = TextStyle(fontFamily = sans, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.01.em)
    val caption get() = TextStyle(fontFamily = sans, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.01.em)
    val label get() = TextStyle(fontFamily = sans, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.08.em)
    /** An amount at the end of a list row. Tabular figures, so a column of amounts lines up digit under digit. */
    val rowAmount get() = TextStyle(fontFamily = sans, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum")
    /** A figure in a table or a total line: bodyStrong with tabular figures. */
    val figure get() = TextStyle(fontFamily = sans, fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum")
    val source get() = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal)
}

object PbSpace { val s1 = 4.dp; val s2 = 8.dp; val s3 = 12.dp; val s4 = 16.dp; val s5 = 24.dp; val s6 = 32.dp; val s8 = 48.dp }
/**
 * Corners: sm for badges and small fills inside a row, md for fields, controls and any block nested inside a card, lg for cards,
 * xl for sheets. A nested block is always rounded (md), never square, so it reads as sitting inside its card.
 */
object PbRadius { val sm = 8.dp; val md = 12.dp; val lg = 20.dp; val xl = 28.dp }

/** Hues for parts of a whole (categories in a bar). Chosen to stay apart from each other and from the gain and loss colours. */
object PbData {
    private val onInk = listOf(Color(0xFFA3ADFF), Color(0xFFFFC857), Color(0xFFFF8FC0), Color(0xFF63D2E8), Color(0xFFC79BFF), Color(0xFFA5E07A), Color(0xFFFFA07A), Color(0xFF7FB5FF))
    private val onPaper = listOf(Color(0xFF3F4BD8), Color(0xFFB07800), Color(0xFFCB3F7F), Color(0xFF0E8CA6), Color(0xFF7A3FD0), Color(0xFF3F8A1E), Color(0xFFC2542A), Color(0xFF1F6FD0))
    fun hues(c: PbColors): List<Color> = if (c === InkColors) onInk else onPaper
    /** The hue a name always gets, so the same payee, fund or category is the same colour wherever it appears. */
    fun hueFor(name: String, c: PbColors): Color = hues(c).let { it[Math.floorMod(name.trim().lowercase().hashCode(), it.size)] }
}

/**
 * Motion tokens. Things that move or resize use a spring (they can be interrupted and keep their speed); things that only fade use a
 * short tween. The values follow Material 3 Expressive's standard scheme: spatial springs overshoot slightly, effects never do.
 */
object PbMotion {
    const val short = 150          // ms: presses, selection
    const val medium = 300         // ms: content changing size, things appearing
    const val long = 460           // ms: a workflow stage entering
    val standard = androidx.compose.animation.core.CubicBezierEasing(0.2f, 0f, 0f, 1f)
    /** Position and size: a tab indicator, a pressed card, a sheet. */
    fun <T> spatial() = androidx.compose.animation.core.spring<T>(dampingRatio = 0.9f, stiffness = 700f)
    fun <T> spatialFast() = androidx.compose.animation.core.spring<T>(dampingRatio = 0.9f, stiffness = 1400f)
    /** Colour and opacity: never overshoots. */
    fun <T> effects() = androidx.compose.animation.core.spring<T>(dampingRatio = 1f, stiffness = 1600f)
}

val LocalPb = staticCompositionLocalOf { InkColors }

/** The Passbook tokens expressed as a Material 3 colour scheme, so every Material component picks them up without per-call colours. */
private fun scheme(c: PbColors, dark: Boolean): androidx.compose.material3.ColorScheme {
    val base = if (dark) androidx.compose.material3.darkColorScheme() else androidx.compose.material3.lightColorScheme()
    return base.copy(
        primary = c.accent, onPrimary = c.onAccent, primaryContainer = c.accentSoft, onPrimaryContainer = c.accent,
        secondary = c.gain, onSecondary = c.bg, secondaryContainer = c.surfaceRaised, onSecondaryContainer = c.ink,
        tertiary = c.stale, onTertiary = c.bg, tertiaryContainer = c.staleSoft, onTertiaryContainer = c.stale,
        error = c.loss, onError = c.bg, errorContainer = c.lossSoft, onErrorContainer = c.loss,
        background = c.bg, onBackground = c.ink, surface = c.surface, onSurface = c.ink, surfaceVariant = c.surfaceRaised, onSurfaceVariant = c.inkMuted,
        surfaceContainerLowest = c.bg, surfaceContainerLow = c.surface, surfaceContainer = c.surface, surfaceContainerHigh = c.surface, surfaceContainerHighest = c.surface,
        outline = c.borderControl, outlineVariant = c.hairline, scrim = c.scrim, inverseSurface = c.ink, inverseOnSurface = c.bg, inversePrimary = c.accentSoft,
    )
}

private val shapes = androidx.compose.material3.Shapes(
    extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(PbRadius.sm), small = androidx.compose.foundation.shape.RoundedCornerShape(PbRadius.sm),
    medium = androidx.compose.foundation.shape.RoundedCornerShape(PbRadius.md), large = androidx.compose.foundation.shape.RoundedCornerShape(PbRadius.lg),
    extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(PbRadius.xl),
)

private val typography get() = androidx.compose.material3.Typography(
    displaySmall = PbType.amountHero, headlineLarge = PbType.titleRoot, headlineMedium = PbType.title, headlineSmall = PbType.section,
    titleLarge = PbType.section, titleMedium = PbType.heading, titleSmall = PbType.bodyStrong,
    bodyLarge = PbType.body, bodyMedium = PbType.body, bodySmall = PbType.caption,
    labelLarge = PbType.control, labelMedium = PbType.caption, labelSmall = PbType.label,
)

/** Dark ("ink") is the default; "paper" is used only when the phone is set to light. Material 3 is themed from the same tokens. */
@Composable
fun PassbookTheme(dark: Boolean = true, content: @Composable () -> Unit) {
    val c = if (dark) InkColors else PaperColors
    CompositionLocalProvider(LocalPb provides c) {
        androidx.compose.material3.MaterialTheme(colorScheme = scheme(c, dark), shapes = shapes, typography = typography, content = content)
    }
}

