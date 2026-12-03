/*
 * The sphere sampling (a golden-angle spiral) and the nearest-neighbour mesh are adapted from Thinking Orbs by Yogesh, MIT License,
 * Copyright (c) 2026 Yogesh (https://thinkingorbs.com): `distribute` and `nearest` in OrbCore.kt and the `mesh` render in
 * renders.ts. The full notice is in docs/licenses/ThinkingOrbs-MIT.txt.
 */
package app.passbook.ui.orb

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

internal const val TAU = (2 * PI)
private val GOLDEN = PI * (3 - sqrt(5.0))
private val SQRT2 = sqrt(2.0); private val SQRT3 = sqrt(3.0); private val SQRT5 = sqrt(5.0); private val PHI = (1 + sqrt(5.0)) / 2

/** Pure geometry for the orb: where the points sit, which are joined, and the smooth fields that move and colour them. */
internal object OrbGeometry {
    /** [n] points spread evenly over the unit sphere on a golden-angle spiral, [turn] radians round the axis, into x, y, z. */
    fun sphere(n: Int, x: FloatArray, y: FloatArray, z: FloatArray, turn: Double = 0.0, jitter: Double = 0.0) {
        // Jitter, as a fraction of the mean spacing, breaks the spiral's lattice so the mesh reads as grown rather than gridded.
        val j = jitter * sqrt(4 * PI / maxOf(n, 1))
        for (i in 0 until n) {
            val yy = 1 - (2 * (i + 0.5)) / n
            val r = sqrt(1 - yy * yy)
            val th = i * GOLDEN + turn
            var px = r * cos(th); var py = yy; var pz = r * sin(th)
            if (j > 0) {
                px += j * (hash(i * 3.0) - 0.5) * 2; py += j * (hash(i * 3.0 + 1) - 0.5) * 2; pz += j * (hash(i * 3.0 + 2) - 0.5) * 2
                val l = sqrt(px * px + py * py + pz * pz); px /= l; py /= l; pz /= l
            }
            x[i] = px.toFloat(); y[i] = py.toFloat(); z[i] = pz.toFloat()
        }
    }

    /** A fixed pseudo-random number in 0..1 for [v] (the usual sine hash): the same on every run and every device. */
    fun hash(v: Double): Double { val s = sin(v * 127.1 + 311.7) * 43758.5453; return s - kotlin.math.floor(s) }

    /**
     * Every pair of points where one is among the other's [k] nearest, each pair once, as a flat array [i0, j0, i1, j1, …]. Built
     * once per orb, on the undeformed sphere, so the mesh keeps its topology while the surface moves.
     */
    fun neighbourPairs(x: FloatArray, y: FloatArray, z: FloatArray, n: Int, k: Int): IntArray {
        val seen = HashSet<Long>()
        val out = ArrayList<Int>()
        val idx = IntArray(k); val d = FloatArray(k)
        for (i in 0 until n) {
            var filled = 0
            for (j in 0 until n) {
                if (j == i) continue
                val dx = x[i] - x[j]; val dy = y[i] - y[j]; val dz = z[i] - z[j]
                val e = dx * dx + dy * dy + dz * dz
                if (filled == k && e >= d[k - 1]) continue
                var at = if (filled < k) filled++ else k - 1
                while (at > 0 && d[at - 1] > e) { d[at] = d[at - 1]; idx[at] = idx[at - 1]; at-- }
                d[at] = e; idx[at] = j
            }
            for (m in 0 until filled) {
                val a = minOf(i, idx[m]); val b = maxOf(i, idx[m])
                if (seen.add(a.toLong() * n + b)) { out += a; out += b }
            }
        }
        return out.toIntArray()
    }

    // Phase rates in rad per ms of the orb's clock. All mutually incommensurate (√2, √3, √5, φ), so the sum never repeats.
    private const val R = 0.00021
    private val shapeRates = doubleArrayOf(R, R * SQRT2, R * PHI, R * SQRT3, R * SQRT5 * 0.8, R * PI / 2, R * 2.2 * SQRT3, R * 2.0 * PHI)
    private val colourRates = doubleArrayOf(0.00033, 0.00033 * SQRT2 * 0.9)
    const val PHASES = 11

    /**
     * The field's phases for a moment, each reduced into 0..2π on its own (as a double, before any float math), so arbitrarily
     * long runs keep full precision and no phase is ever multiplied after wrapping: the fields stay continuous for any time.
     * [shapeMs], [colourMs] and [flowMs] are the orb's three clocks (each advances at its own, spring-smoothed rate).
     */
    fun phases(shapeMs: Double, colourMs: Double, flowMs: Double, out: FloatArray) {
        for (i in shapeRates.indices) out[i] = ((shapeMs * shapeRates[i]) % TAU).toFloat()
        out[8] = ((colourMs * colourRates[0]) % TAU).toFloat()
        out[9] = ((colourMs * colourRates[1]) % TAU).toFloat()
        out[10] = ((flowMs * 0.0042) % TAU).toFloat()
    }

    // The axis Processing flows along: up and a little toward the viewer's right.
    private const val AX = 0.28f; private const val AY = 0.92f; private const val AZ = 0.27f

    /**
     * Radial displacement at unit point (x, y, z), about −1..1: three low-frequency sinusoidal fields over a domain gently warped
     * by three more (a curl-like swirl), plus a finer field weighted by [detail] and a travelling band along one axis weighted by
     * [dir]. Smooth in space and in every phase.
     */
    fun field(x: Float, y: Float, z: Float, p: FloatArray, detail: Float, dir: Float): Float {
        val wx = x + 0.32f * sin(1.3f * y + p[0])
        val wy = y + 0.32f * sin(1.3f * z + p[1])
        val wz = z + 0.32f * sin(1.3f * x + p[2])
        var f = 0.50f * sin(1.9f * wx + p[0]) * cos(1.7f * wy - p[2]) +
            0.32f * sin(2.3f * wy + p[1] + 1.1f) * cos(2.1f * wz + p[3]) +
            0.22f * sin(2.9f * wz - p[4] + 2.0f) * cos(2.6f * wx + p[5])
        if (detail > 0.001f) f += detail * 0.55f * sin(4.6f * wx + 3.1f * wy + p[6]) * sin(4.9f * wz - p[7])
        if (dir > 0.001f) f += dir * 0.6f * sin(5f * (x * AX + y * AY + z * AZ) - p[10])
        return f
    }

    /** Where in the palette (0..1) the surface is at (x, y, z): a slow field that drifts across the sphere with the colour clock. */
    fun colour(x: Float, y: Float, z: Float, p: FloatArray, dir: Float): Float {
        var s = 0.62f * sin(1.4f * x + 0.9f * y + p[8]) + 0.46f * sin(1.8f * z - 1.1f * x + p[9])
        if (dir > 0.001f) s = s * (1 - 0.4f * dir) + dir * 0.4f * sin(3f * (x * AX + y * AY + z * AZ) - p[10])
        return (0.5f + 0.5f * s).coerceIn(0f, 1f)
    }
}
