package app.passbook.ui.orb

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

internal const val TAU = (2 * PI)
private val SQRT2 = sqrt(2.0); private val SQRT3 = sqrt(3.0); private val SQRT5 = sqrt(5.0); private val PHI = (1 + sqrt(5.0)) / 2

/**
 * Pure geometry for the orb: a core and six lobes, each a translucent sphere, fused into one soft lobed form. The lobes drift
 * over the core and swell and shrink on their own incommensurate phases, so the form never repeats; the whole turns slowly.
 */
internal object OrbGeometry {
    const val LOBES = 7
    /** Per lobe in [lobes]' output: centre x, centre y (y up), radius, depth z (−1 back … 1 front), stripe axis x, y, z, weight. */
    const val STRIDE = 8

    // Phase rates in rad per ms of the orb's clock. All mutually incommensurate (√2, √3, √5, φ), so the sum never repeats.
    private const val R = 0.00021
    private val shapeRates = doubleArrayOf(R, R * SQRT2, R * PHI, R * SQRT3, R * SQRT5 * 0.8, R * PI / 2, R * 2.2 * SQRT3, R * 2.0 * PHI)
    private val colourRates = doubleArrayOf(0.00033, 0.00033 * SQRT2 * 0.9)
    const val PHASES = 11

    /**
     * The phases for a moment, each reduced into 0..2π on its own (as a double, before any float math), so arbitrarily long runs
     * keep full precision and no phase is ever multiplied after wrapping: everything built on them stays continuous for any time.
     * [shapeMs], [colourMs] and [flowMs] are the orb's three clocks (each advances at its own, spring-smoothed rate).
     */
    fun phases(shapeMs: Double, colourMs: Double, flowMs: Double, out: FloatArray) {
        for (i in shapeRates.indices) out[i] = ((shapeMs * shapeRates[i]) % TAU).toFloat()
        out[8] = ((colourMs * colourRates[0]) % TAU).toFloat()
        out[9] = ((colourMs * colourRates[1]) % TAU).toFloat()
        out[10] = ((flowMs * 0.0042) % TAU).toFloat()
    }

    // The six lobes' resting directions (polar, azimuth), spread round the core but deliberately irregular.
    private val theta0 = floatArrayOf(0.55f, 1.25f, 1.95f, 1.05f, 2.35f, 1.6f)
    private val phi0 = floatArrayOf(0.3f, 1.45f, 2.6f, 3.9f, 4.75f, 5.75f)

    /**
     * Where the core and lobes are, seen from the front, in units of the orb's radius, into [out] ([LOBES] × [STRIDE]). [amp] is
     * the mood's displacement (0.075 at Idle): it sets how far lobes stand out. [yaw], [wobble] and [rollPhase] turn the whole;
     * each is its own phase, wrapped on its own, and none is multiplied after wrapping. Smooth in every
     * input, so the form only ever flows.
     */
    fun lobes(p: FloatArray, amp: Float, yaw: Double, wobble: Double, rollPhase: Double, out: FloatArray) {
        val pitch = 0.32 + 0.16 * sin(wobble); val roll = 0.10 * sin(rollPhase + 1.0)
        val cyaw = cos(yaw).toFloat(); val syaw = sin(yaw).toFloat()
        val cp = cos(pitch).toFloat(); val sp = sin(pitch).toFloat()
        val cr = cos(roll).toFloat(); val sr = sin(roll).toFloat()
        val a = (amp / 0.075f).coerceIn(0f, 2.2f)
        for (i in 0 until LOBES) {
            val o = i * STRIDE
            var x: Float; var y: Float; var z: Float; var r: Float; var w: Float
            if (i == 0) {
                // The core: the form's centre, a little smaller as the lobes stand further out.
                x = 0f; y = 0f; z = 0f; r = 0.78f - 0.04f * a; w = 0.8f
            } else {
                val k = i - 1
                val th = theta0[k] + 0.28f * sin(p[k % 8] + k)
                val ph = phi0[k] + 0.45f * sin(p[(k + 3) % 8] + 2f * k)
                val s = 0.5f + 0.5f * sin(p[(k + 5) % 8] + 1.3f * k)
                // Lobes sit mostly inside the core and swell past its edge, so the outline is lumpy but reads as one form.
                val dist = 0.22f + 0.15f * a * s
                x = dist * sin(th) * cos(ph); y = dist * cos(th); z = dist * sin(th) * sin(ph)
                r = 0.5f + 0.1f * s; w = 0.5f + 0.5f * s
            }
            // Stripe axis: up and well toward the viewer, so slices across it are seen as curves, not flat lines; leaning a
            // little differently per lobe. The renderers use the core's, which turns with the form.
            var ax = 0.3f + 0.14f * sin(i * 2.1f); var ay = 0.62f; var az = 0.72f + 0.1f * cos(i * 1.7f)
            val al = sqrt(ax * ax + ay * ay + az * az); ax /= al; ay /= al; az /= al
            // Turn both into view: yaw, then pitch, then roll.
            val x1 = x * cyaw + z * syaw; val z1 = -x * syaw + z * cyaw
            val y2 = y * cp - z1 * sp; val z2 = y * sp + z1 * cp
            val x3 = x1 * cr - y2 * sr; val y3 = x1 * sr + y2 * cr
            val bx1 = ax * cyaw + az * syaw; val bz1 = -ax * syaw + az * cyaw
            val by2 = ay * cp - bz1 * sp; val bz2 = ay * sp + bz1 * cp
            val bx3 = bx1 * cr - by2 * sr; val by3 = bx1 * sr + by2 * cr
            val f = PERSPECTIVE / (PERSPECTIVE - z2)
            out[o] = x3 * f; out[o + 1] = y3 * f; out[o + 2] = r * f; out[o + 3] = (z2 / 0.6f).coerceIn(-1f, 1f)
            out[o + 4] = bx3; out[o + 5] = by3; out[o + 6] = bz2; out[o + 7] = w
        }
    }

    /** Camera distance in radii: a gentle perspective, enough that nearer lobes read nearer. */
    private const val PERSPECTIVE = 4.2f
}
