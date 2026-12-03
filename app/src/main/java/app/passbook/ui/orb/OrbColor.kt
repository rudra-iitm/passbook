package app.passbook.ui.orb

import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * OKLab (Björn Ottosson's perceptual space), so the orb's colours mix and lift evenly: a lerp halfway between two colours looks
 * halfway, and raising L brightens without shifting hue. Pure functions on ARGB ints and float triples, allocation-free on the
 * per-frame paths (the `out` arrays are the caller's).
 */
internal object OkLab {
    fun toLinear(c: Float): Float = if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).toDouble().pow(2.4).toFloat()
    fun toGamma(c: Float): Float = if (c <= 0.0031308f) c * 12.92f else (1.055 * c.toDouble().pow(1 / 2.4) - 0.055).toFloat()

    /** An sRGB colour into [out] at [o] as L, a, b. */
    fun fromArgb(argb: Int, out: FloatArray, o: Int = 0) {
        val r = toLinear(((argb shr 16) and 0xFF) / 255f)
        val g = toLinear(((argb shr 8) and 0xFF) / 255f)
        val b = toLinear((argb and 0xFF) / 255f)
        val l = cbrt(0.4122214708f * r + 0.5363325363f * g + 0.0514459929f * b)
        val m = cbrt(0.2119034982f * r + 0.6806995451f * g + 0.1073969566f * b)
        val s = cbrt(0.0883024619f * r + 0.2817188376f * g + 0.6299787005f * b)
        out[o] = 0.2104542553f * l + 0.7936177850f * m - 0.0040720468f * s
        out[o + 1] = 1.9779984951f * l - 2.4285922050f * m + 0.4505937099f * s
        out[o + 2] = 0.0259040371f * l + 0.7827717662f * m - 0.8086757660f * s
    }

    /** Linear sRGB of an OKLab colour into [out] (0..2), unclamped, so callers can tell whether it is inside the gamut. */
    fun linear(L: Float, a: Float, b: Float, out: FloatArray) {
        val l = L + 0.3963377774f * a + 0.2158037573f * b
        val m = L - 0.1055613458f * a - 0.0638541728f * b
        val s = L - 0.0894841775f * a - 1.2914855480f * b
        val l3 = l * l * l; val m3 = m * m * m; val s3 = s * s * s
        out[0] = 4.0767416621f * l3 - 3.3077115913f * m3 + 0.2309699292f * s3
        out[1] = -1.2684380046f * l3 + 2.6097574011f * m3 - 0.3413193965f * s3
        out[2] = -0.0041960863f * l3 - 0.7034186147f * m3 + 1.7076147010f * s3
    }

    fun inGamut(L: Float, a: Float, b: Float, scratch: FloatArray = FloatArray(3)): Boolean {
        linear(L, a, b, scratch)
        val e = 1e-4f
        return scratch.all { it >= -e && it <= 1f + e }
    }

    /** An OKLab colour as an opaque ARGB int; channels are clamped (callers keep colours in gamut, so this only trims rounding). */
    fun toArgb(L: Float, a: Float, b: Float, scratch: FloatArray): Int {
        linear(L, a, b, scratch)
        val r = (toGamma(scratch[0].coerceIn(0f, 1f)) * 255f + 0.5f).toInt()
        val g = (toGamma(scratch[1].coerceIn(0f, 1f)) * 255f + 0.5f).toInt()
        val bl = (toGamma(scratch[2].coerceIn(0f, 1f)) * 255f + 0.5f).toInt()
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
    }

    fun chroma(a: Float, b: Float): Float = sqrt(a * a + b * b)
    /** Hue in degrees, 0..360. */
    fun hue(a: Float, b: Float): Float = ((Math.toDegrees(atan2(b, a).toDouble()) + 360.0) % 360.0).toFloat()

    /**
     * A colour at lightness [L] and the hue of ([a], [b]), with chroma [c] (capped at [cap]) reduced until it is inside sRGB, so
     * nothing is clipped on screen. Written into [out] at [o].
     */
    fun lch(L: Float, c: Float, hueDeg: Float, cap: Float, out: FloatArray, o: Int = 0) {
        val h = Math.toRadians(hueDeg.toDouble())
        var lo = 0f; var hi = minOf(c, cap)
        val ch = cos(h).toFloat(); val sh = sin(h).toFloat()
        val scratch = FloatArray(3)
        if (!inGamut(L, hi * ch, hi * sh, scratch)) {
            repeat(24) { val mid = (lo + hi) / 2; if (inGamut(L, mid * ch, mid * sh, scratch)) lo = mid else hi = mid }
            hi = lo
        }
        out[o] = L; out[o + 1] = hi * ch; out[o + 2] = hi * sh
    }

    /** WCAG relative luminance of an ARGB colour. */
    fun luminance(argb: Int): Double {
        val r = toLinear(((argb shr 16) and 0xFF) / 255f); val g = toLinear(((argb shr 8) and 0xFF) / 255f); val b = toLinear((argb and 0xFF) / 255f)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    fun contrast(x: Int, y: Int): Double {
        val a = luminance(x); val b = luminance(y)
        return (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
    }
}
