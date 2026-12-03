package app.passbook.ui.orb

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import app.passbook.ui.PbColors

/**
 * The orb's colours: five stops in OKLab that the surface flows through, in order teal, periwinkle, lavender, violet, indigo, so
 * the middle of the range (where most of the surface sits) is the orb's own lavender–periwinkle and the ends are accents. Derived
 * from the theme's tokens, lifted in lightness to read on the bar's ground: light and moderately chromatic on ink, mid-tone and a
 * little richer on paper. [muted] is what the colours drain toward in the Error state (the theme's muted ink).
 *
 * A tab's tone tints the whole set by [IDENTITY_TINT]: each stop keeps its lightness and chroma and moves that far toward the tab's
 * hue, so Home leans indigo, Transactions blue, Investments violet and Sources teal, while every tab still reads as the same orb.
 */
@Immutable
class OrbPalette internal constructor(internal val stops: FloatArray, internal val muted: FloatArray, val dark: Boolean) {
    internal val size: Int get() = stops.size / 3

    /** A stop as an opaque ARGB colour. */
    internal fun argb(i: Int): Int = OkLab.toArgb(stops[i * 3], stops[i * 3 + 1], stops[i * 3 + 2], FloatArray(3))

    override fun equals(other: Any?): Boolean = other is OrbPalette && other.dark == dark && other.stops.contentEquals(stops) && other.muted.contentEquals(muted)
    override fun hashCode(): Int = stops.contentHashCode() * 31 + dark.hashCode()

    companion object {
        const val STOPS = 5
        /** How far a tab's hue pulls the palette: enough to belong to the page, not enough to lose the orb's identity. */
        const val IDENTITY_TINT = 0.28f

        /** The palette for a theme and, optionally, the tone of the tab the bar is on. */
        fun fromTheme(c: PbColors, tone: Color? = null, tint: Float = IDENTITY_TINT): OrbPalette = derive(
            dark = OkLab.luminance(c.bg.toArgb()) < 0.5, accent = c.accent.toArgb(), home = c.toneHome.toArgb(), invest = c.toneInvest.toArgb(),
            sources = c.toneSources.toArgb(), muted = c.inkMuted.toArgb(), tone = tone?.toArgb(), tint = tint,
        )

        // Per stop: lightness and chroma cap, on ink then on paper. Ink keeps L in 0.70–0.84 so the thinnest edge still clears the bar;
        // paper sits at 0.46–0.60 so it holds 3:1 on white. Teal is kept low in chroma: a hint, not a second identity.
        private val inkL = floatArrayOf(0.76f, 0.76f, 0.82f, 0.72f, 0.70f)
        private val inkC = floatArrayOf(0.08f, 0.14f, 0.10f, 0.15f, 0.15f)
        private val paperL = floatArrayOf(0.56f, 0.52f, 0.60f, 0.50f, 0.46f)
        private val paperC = floatArrayOf(0.075f, 0.15f, 0.11f, 0.15f, 0.16f)

        /** Pure: the palette from ARGB tokens. [tone] null leaves the identity untinted. */
        internal fun derive(dark: Boolean, accent: Int, home: Int, invest: Int, sources: Int, muted: Int, tone: Int?, tint: Float = IDENTITY_TINT): OrbPalette {
            val lab = FloatArray(3)
            fun hueOf(argb: Int): Float { OkLab.fromArgb(argb, lab); return OkLab.hue(lab[1], lab[2]) }
            val hAccent = hueOf(accent); val hInvest = hueOf(invest)
            // Lavender sits between periwinkle and violet: the mean of the two hues (both in the blue–purple half, so no wrap).
            val hues = floatArrayOf(hueOf(sources), hAccent, (hAccent + hInvest) / 2f, hInvest, hueOf(home))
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
            return OrbPalette(out, m, dark)
        }
    }
}
