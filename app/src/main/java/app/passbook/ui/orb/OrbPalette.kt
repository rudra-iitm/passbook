package app.passbook.ui.orb

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import app.passbook.ui.PbColors

/**
 * The orb's colours, taken from the page it sits on. Every root page glows with its own tone from the top (see `backdrop` in
 * Scaffold.kt) and fades to the ground by the bar; the orb carries that glow: its dominant hue is the page's top colour lifted to
 * the orb's lightness, with analogous hues either side, a lighter rim tint, a richer shade, and one small shared accent (the
 * accent's periwinkle, one stop in six) so it is the same assistant on every page. [deep], the see-through interior, comes from
 * the ground near the bar, tinted with the page's hue: so the orb echoes the page's vertical gradient, lit tone over deep ground.
 *
 * The stops form a loop that sweeps round the form, in this order: dominant, analogous +35°, light rim, accent, analogous −25°,
 * rich. [muted] is what the colours drain toward in the Error state.
 */
@Immutable
class OrbPalette internal constructor(internal val stops: FloatArray, internal val muted: FloatArray, internal val deep: FloatArray, val dark: Boolean) {
    internal val size: Int get() = stops.size / 3

    /** A stop as an opaque ARGB colour. */
    internal fun argb(i: Int): Int = OkLab.toArgb(stops[i * 3], stops[i * 3 + 1], stops[i * 3 + 2], FloatArray(3))

    override fun equals(other: Any?): Boolean = other is OrbPalette && other.dark == dark && other.stops.contentEquals(stops) && other.muted.contentEquals(muted) && other.deep.contentEquals(deep)
    override fun hashCode(): Int = stops.contentHashCode() * 31 + dark.hashCode()

    companion object {
        const val STOPS = 6
        /** Which stop is the shared identity accent. */
        const val ACCENT = 3

        /** The palette for a page whose ambient glow is [tone] (Home's when null), in the theme [c]. */
        fun fromTheme(c: PbColors, tone: Color? = null, accent: Color = c.accentBase): OrbPalette {
            val g = screenGradient(c.bg.toArgb(), (tone ?: c.toneHome).toArgb(), accent.toArgb())
            return fromScreen(g[0], g[1], accent.toArgb(), c.inkMuted.toArgb(), dark = OkLab.luminance(c.bg.toArgb()) < 0.5)
        }

        /**
         * The page's ambient gradient sampled where the orb needs it, as [top, nearBar] ARGB: what `backdrop` paints at the top of
         * the page (the vertical wash at its first stop, under the tone's radial glow centred just above the top, under the faint
         * accent companion from the top-right, all at the top-centre of a typical phone) and at the bar, where every page has
         * faded to its ground.
         */
        fun screenGradient(bg: Int, tone: Int, accent: Int): IntArray {
            val wash = mixLab(bg, tone, 0.62f)
            // Radial 1: tone at 0.95 alpha, centre 10% of the glow's height above the top, radius 1.05 widths: at the top-centre
            // of a 411 × 560 dp glow that is 0.13 of the way out. Radial 2: lerp(tone, accent, 0.45) at 0.34, from the top-right,
            // 0.76 of the way out.
            var top = over(wash, tone, 0.95f * (1f - 0.13f))
            top = over(top, mixLab(tone, accent, 0.45f), 0.34f * (1f - 0.76f))
            return intArrayOf(top, bg)
        }

        // Per stop (dominant, analogous +, light rim, accent, analogous −, rich): lightness and chroma on ink, then on paper. Chroma
        // is asked for generously and trimmed to sRGB per hue, so each colour is as rich as the screen shows at that lightness.
        private val inkL = floatArrayOf(0.62f, 0.66f, 0.8f, 0.72f, 0.6f, 0.575f)
        private val inkC = floatArrayOf(0.25f, 0.23f, 0.13f, 0.16f, 0.22f, 0.26f)
        private val paperL = floatArrayOf(0.48f, 0.5f, 0.58f, 0.52f, 0.47f, 0.42f)
        private val paperC = floatArrayOf(0.21f, 0.2f, 0.13f, 0.16f, 0.2f, 0.21f)
        private val offsets = floatArrayOf(0f, 35f, 15f, 0f, -25f, 0f)

        /** Pure: the palette from the page's gradient samples ([top], [nearBar]), the theme's [accent] and [muted] ink. */
        internal fun fromScreen(top: Int, nearBar: Int, accent: Int, muted: Int, dark: Boolean): OrbPalette {
            val lab = FloatArray(3)
            OkLab.fromArgb(top, lab); val hue = OkLab.hue(lab[1], lab[2])
            OkLab.fromArgb(accent, lab); val accentHue = OkLab.hue(lab[1], lab[2])
            val L = if (dark) inkL else paperL; val C = if (dark) inkC else paperC
            val out = FloatArray(STOPS * 3)
            for (i in 0 until STOPS) {
                val h = if (i == ACCENT) accentHue else (hue + offsets[i] + 360f) % 360f
                OkLab.lch(L[i], C[i], h, C[i], out, i * 3)
            }
            // The interior: the ground near the bar, lifted a little (ink) or kept pale (paper), carrying the page's hue.
            OkLab.fromArgb(nearBar, lab)
            val deep = FloatArray(3)
            OkLab.lch(if (dark) (lab[0] + 0.07f).coerceIn(0.14f, 0.24f) else (lab[0] - 0.06f).coerceIn(0.84f, 0.92f), if (dark) 0.1f else 0.05f, hue, 0.1f, deep)
            val m = FloatArray(3); OkLab.fromArgb(muted, m)
            return OrbPalette(out, m, deep, dark)
        }

        private fun mixLab(a: Int, b: Int, t: Float): Int {
            val x = FloatArray(3); val y = FloatArray(3); OkLab.fromArgb(a, x); OkLab.fromArgb(b, y)
            return OkLab.toArgb(x[0] + (y[0] - x[0]) * t, x[1] + (y[1] - x[1]) * t, x[2] + (y[2] - x[2]) * t, FloatArray(3))
        }

        /** [src] at [alpha] over [dst], in sRGB as the canvas composites. */
        private fun over(dst: Int, src: Int, alpha: Float): Int {
            fun ch(d: Int, s: Int, sh: Int) = ((((d shr sh) and 0xFF) * (1 - alpha) + ((s shr sh) and 0xFF) * alpha) + 0.5f).toInt().coerceIn(0, 255)
            return (0xFF shl 24) or (ch(dst, src, 16) shl 16) or (ch(dst, src, 8) shl 8) or ch(dst, src, 0)
        }
    }
}
