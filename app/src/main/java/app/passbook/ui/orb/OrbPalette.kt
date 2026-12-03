package app.passbook.ui.orb

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import app.passbook.ui.PbColors

/**
 * The orb's colours: five stops in OKLab that sweep round the form as a closed loop, violet → magenta → indigo → cyan →
 * periwinkle → violet. Every hue comes from the theme's own tokens: violet from Investments, magenta from Ask's dusk rose, indigo
 * from Home, cyan from Sources, periwinkle from the accent. On ink they are rich and luminous; on paper deeper, so the rim holds on
 * white. [deep] is the see-through interior (a dark indigo on ink, a soft tinted fill on paper); [muted] is what the colours drain
 * toward in the Error state.
 *
 * A tab's tone tints the whole set by [IDENTITY_TINT]: each stop keeps its lightness and chroma and moves that far toward the tab's
 * hue, so the orb belongs to the page while staying itself.
 */
@Immutable
class OrbPalette internal constructor(internal val stops: FloatArray, internal val muted: FloatArray, internal val deep: FloatArray, val dark: Boolean) {
    internal val size: Int get() = stops.size / 3

    /** A stop as an opaque ARGB colour. */
    internal fun argb(i: Int): Int = OkLab.toArgb(stops[i * 3], stops[i * 3 + 1], stops[i * 3 + 2], FloatArray(3))

    override fun equals(other: Any?): Boolean = other is OrbPalette && other.dark == dark && other.stops.contentEquals(stops) && other.muted.contentEquals(muted) && other.deep.contentEquals(deep)
    override fun hashCode(): Int = stops.contentHashCode() * 31 + dark.hashCode()

    companion object {
        const val STOPS = 5
        /** How far a tab's hue pulls the palette: enough to belong to the page, not enough to lose the orb's identity. */
        const val IDENTITY_TINT = 0.28f

        /** The palette for a theme and, optionally, the tone of the tab the bar is on. */
        fun fromTheme(c: PbColors, tone: Color? = null, tint: Float = IDENTITY_TINT): OrbPalette = derive(
            dark = OkLab.luminance(c.bg.toArgb()) < 0.5, accent = c.accent.toArgb(), home = c.toneHome.toArgb(), invest = c.toneInvest.toArgb(),
            sources = c.toneSources.toArgb(), ask = c.toneAsk.toArgb(), muted = c.inkMuted.toArgb(), tone = tone?.toArgb(), tint = tint,
        )

        // Per stop (violet, magenta, indigo, cyan, periwinkle): lightness and chroma, on ink then on paper. Chroma is asked for
        // generously and trimmed to sRGB per hue, so each colour is as rich as the screen can show at that lightness.
        private val inkL = floatArrayOf(0.6f, 0.66f, 0.56f, 0.78f, 0.66f)
        private val inkC = floatArrayOf(0.27f, 0.26f, 0.25f, 0.15f, 0.22f)
        private val paperL = floatArrayOf(0.47f, 0.52f, 0.42f, 0.55f, 0.52f)
        private val paperC = floatArrayOf(0.24f, 0.22f, 0.22f, 0.12f, 0.2f)

        /** Pure: the palette from ARGB tokens. [tone] null leaves the identity untinted. */
        internal fun derive(dark: Boolean, accent: Int, home: Int, invest: Int, sources: Int, ask: Int, muted: Int, tone: Int?, tint: Float = IDENTITY_TINT): OrbPalette {
            val lab = FloatArray(3)
            fun hueOf(argb: Int): Float { OkLab.fromArgb(argb, lab); return OkLab.hue(lab[1], lab[2]) }
            val hues = floatArrayOf(hueOf(invest), hueOf(ask), hueOf(home), hueOf(sources), hueOf(accent))
            val L = if (dark) inkL else paperL; val C = if (dark) inkC else paperC
            val out = FloatArray(STOPS * 3)
            val toneHue = tone?.let { hueOf(it) }
            val t = FloatArray(3)
            for (i in 0 until STOPS) {
                OkLab.lch(L[i], C[i], hues[i], C[i], out, i * 3)
                if (toneHue != null && tint > 0f) {
                    // The same lightness and chroma at the tab's hue, mixed in OKLab: the colour leans, it does not jump hue families.
                    OkLab.lch(L[i], C[i], toneHue, C[i], t)
                    for (k in 0..2) out[i * 3 + k] += (t[k] - out[i * 3 + k]) * tint
                    // The mix of two in-gamut colours can sit just outside sRGB; trim its chroma (same L and hue) so nothing clips.
                    val a = out[i * 3 + 1]; val b = out[i * 3 + 2]; val ch = OkLab.chroma(a, b)
                    OkLab.lch(out[i * 3], ch, OkLab.hue(a, b), ch, out, i * 3)
                }
            }
            val m = FloatArray(3); OkLab.fromArgb(muted, m)
            val d = FloatArray(3)
            // The interior: a deep violet between Home's indigo and Investments' violet on ink; a pale tint of it on paper.
            val deepHue = (hueOf(home) + hueOf(invest)) / 2
            OkLab.lch(if (dark) 0.17f else 0.9f, if (dark) 0.1f else 0.05f, toneHue?.let { (deepHue * 3 + it) / 4 } ?: deepHue, 0.15f, d)
            return OrbPalette(out, m, d, dark)
        }
    }
}
