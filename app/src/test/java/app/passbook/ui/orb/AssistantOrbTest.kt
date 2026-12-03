package app.passbook.ui.orb

import androidx.compose.ui.graphics.toArgb
import app.passbook.ui.InkColors
import app.passbook.ui.PaperColors
import app.passbook.ui.PbColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class OrbPaletteTest {
    private fun tones(c: PbColors) = listOf(null, c.toneHome, c.toneTxn, c.toneInvest, c.toneSources)
    private fun lab(p: OrbPalette, i: Int) = Triple(p.stops[i * 3], p.stops[i * 3 + 1], p.stops[i * 3 + 2])

    @Test fun okLabRoundTripsSrgb() {
        val out = FloatArray(3); val s = FloatArray(3)
        for (argb in listOf(0xFFA3ADFF.toInt(), 0xFF2E2A8C.toInt(), 0xFF0C5158.toInt(), 0xFFFFFFFF.toInt(), 0xFF000000.toInt(), 0xFF7F3FA0.toInt())) {
            OkLab.fromArgb(argb, out)
            assertEquals(argb, OkLab.toArgb(out[0], out[1], out[2], s))
        }
    }

    @Test fun everyColourClearsTheGroundAndTheBarByThreeToOneInBothThemes() {
        for (c in listOf(InkColors, PaperColors)) for (tone in tones(c)) {
            val p = OrbPalette.fromTheme(c, tone)
            for (i in 0 until p.size) for (ground in listOf(c.bg, c.bar)) {
                val k = OkLab.contrast(p.argb(i), ground.toArgb())
                assertTrue("stop $i on ${if (p.dark) "ink" else "paper"} tone $tone: $k", k >= 3.0)
            }
        }
    }

    @Test fun noStopIsClippedBySrgb() {
        for (c in listOf(InkColors, PaperColors)) for (tone in tones(c)) {
            val p = OrbPalette.fromTheme(c, tone)
            for (i in 0 until p.size) { val (L, a, b) = lab(p, i); assertTrue("stop $i out of gamut", OkLab.inGamut(L, a, b)) }
        }
    }

    @Test fun lightnessIsLiftedOnInkAndHeldDownOnPaper() {
        for (tone in tones(InkColors)) { val p = OrbPalette.fromTheme(InkColors, tone); for (i in 0 until p.size) assertTrue(lab(p, i).first in 0.68f..0.86f) }
        for (tone in tones(PaperColors)) { val p = OrbPalette.fromTheme(PaperColors, tone); for (i in 0 until p.size) assertTrue(lab(p, i).first in 0.4f..0.62f) }
    }

    @Test fun tabBlendsStayInsideTheIdentityHueRangeAndTheCoreStaysLavenderPeriwinkle() {
        for (c in listOf(InkColors, PaperColors)) for (tone in tones(c)) {
            val p = OrbPalette.fromTheme(c, tone)
            for (i in 0 until p.size) { val (_, a, b) = lab(p, i); val h = OkLab.hue(a, b); assertTrue("stop $i hue $h tone $tone", h in 180f..335f) }
            // Periwinkle and lavender, the middle of the range where most of the surface sits, keep to blue-violet on every tab.
            for (i in 1..2) { val (_, a, b) = lab(p, i); val h = OkLab.hue(a, b); assertTrue("core stop $i hue $h tone $tone", h in 245f..315f) }
        }
    }

    @Test fun aTabLeansThePaletteTowardItsHueByAboutAQuarter() {
        val plain = OrbPalette.fromTheme(InkColors)
        val teal = OrbPalette.fromTheme(InkColors, InkColors.toneSources)
        val t = FloatArray(3); OkLab.fromArgb(InkColors.toneSources.toArgb(), t)
        val toneHue = OkLab.hue(t[1], t[2])
        fun dist(h: Float) = abs(((h - toneHue + 540f) % 360f) - 180f)
        val (_, a0, b0) = lab(plain, 1); val (_, a1, b1) = lab(teal, 1)
        val before = dist(OkLab.hue(a0, b0)); val after = dist(OkLab.hue(a1, b1))
        assertTrue("periwinkle moves toward teal: $before -> $after", after < before && after > before * 0.5f)
        assertFalse(plain == teal)
        assertEquals(plain, OrbPalette.fromTheme(InkColors))
    }
}

class OrbMotionTest {
    private val dt = 1f / 60f

    private fun settle(mood: OrbMood): Pair<FloatArray, FloatArray> {
        val v = FloatArray(OrbMotion.COUNT); val vel = FloatArray(OrbMotion.COUNT)
        OrbMotion.targets(mood, 0.0, v)
        return v to vel
    }

    @Test fun everyMoodToEveryOtherMovesWithoutAJump() {
        val t = FloatArray(OrbMotion.COUNT)
        for (from in OrbMood.entries) for (to in OrbMood.entries) {
            val (v, vel) = settle(from)
            val start = v.copyOf()
            OrbMotion.targets(to, 0.0, t)
            var prev = v.copyOf()
            repeat(120) {
                OrbMotion.step(v, vel, t, dt)
                for (i in 0 until OrbMotion.COUNT) {
                    val span = abs(t[i] - start[i]) + 1e-6f
                    // A critically damped spring never moves more than ~a fifth of the way in one 60 Hz frame, and never overshoots.
                    assertTrue("$from->$to param $i jumped", abs(v[i] - prev[i]) <= 0.2f * span + 1e-5f)
                    assertTrue("$from->$to param $i overshot", (v[i] - t[i]) * (start[i] - t[i]) >= -1e-5f)
                }
                prev = v.copyOf()
            }
        }
    }

    @Test fun aChangeOfMindMidwayTurnsAroundSmoothly() {
        val (v, vel) = settle(OrbMood.Idle)
        val t = FloatArray(OrbMotion.COUNT)
        OrbMotion.targets(OrbMood.Pressed, 0.0, t)
        repeat(4) { OrbMotion.step(v, vel, t, dt) }
        OrbMotion.targets(OrbMood.Idle, 0.0, t)
        var prev = v[OrbMotion.SCALE]
        repeat(60) { OrbMotion.step(v, vel, t, dt); assertTrue(abs(v[OrbMotion.SCALE] - prev) < 0.02f); prev = v[OrbMotion.SCALE] }
        assertEquals(1f, v[OrbMotion.SCALE], 0.002f)
    }

    @Test fun targetsAreReachedInTime() {
        val t = FloatArray(OrbMotion.COUNT)
        for (to in OrbMood.entries) {
            val (v, vel) = settle(OrbMood.Idle)
            val start = v.copyOf()
            OrbMotion.targets(to, 0.0, t)
            // The press lands within a quarter second; everything else within two seconds.
            repeat(15) { OrbMotion.step(v, vel, t, dt) }
            assertEquals(t[OrbMotion.SCALE], v[OrbMotion.SCALE], 0.05f * abs(t[OrbMotion.SCALE] - start[OrbMotion.SCALE]) + 1e-4f)
            repeat(105) { OrbMotion.step(v, vel, t, dt) }
            for (i in 0 until OrbMotion.COUNT) assertEquals("$to param $i", t[i], v[i], 0.03f * abs(t[i] - start[i]) + 1e-4f)
        }
    }

    @Test fun aLongFrameCannotOvershootOrBlowUp() {
        val (v, vel) = settle(OrbMood.Idle)
        val t = FloatArray(OrbMotion.COUNT); OrbMotion.targets(OrbMood.Pressed, 0.0, t)
        OrbMotion.step(v, vel, t, 1f)
        for (i in 0 until OrbMotion.COUNT) assertTrue(v[i].isFinite() && vel[i].isFinite())
        assertTrue(v[OrbMotion.SCALE] >= 0.9f - 1e-4f)
    }

    @Test fun errorHoldsThenEasesBackToIdle() {
        val idle = FloatArray(OrbMotion.COUNT); OrbMotion.targets(OrbMood.Idle, 0.0, idle)
        val err = FloatArray(OrbMotion.COUNT)
        OrbMotion.targets(OrbMood.Error, 200.0, err)
        assertTrue(err[OrbMotion.SAT] < 0.2f && err[OrbMotion.TIME] < 0.5f)
        OrbMotion.targets(OrbMood.Error, OrbMotion.ERROR_HOLD_MS + 1, err)
        assertTrue(idle.contentEquals(err))
    }

    @Test fun theOrbAnimatesOnlyWhenResumedUnpausedAndMotionIsAllowed() {
        assertTrue(OrbMotion.shouldAnimate(resumed = true, paused = false, reducedMotion = false))
        for (r in listOf(true, false)) for (p in listOf(true, false)) for (m in listOf(true, false)) {
            if (r && !p && !m) continue
            assertFalse(OrbMotion.shouldAnimate(r, p, m))
        }
    }
}

class OrbGeometryTest {
    @Test fun spherePointsAreUnitAndEvenlySpreadEvenWithJitter() {
        for (j in listOf(0.0, 0.42)) {
            val n = 84; val x = FloatArray(n); val y = FloatArray(n); val z = FloatArray(n)
            OrbGeometry.sphere(n, x, y, z, jitter = j)
            var minD = Float.MAX_VALUE
            for (i in 0 until n) {
                assertEquals(1f, sqrt(x[i] * x[i] + y[i] * y[i] + z[i] * z[i]), 1e-4f)
                for (k in i + 1 until n) { val dx = x[i] - x[k]; val dy = y[i] - y[k]; val dz = z[i] - z[k]; minD = minOf(minD, sqrt(dx * dx + dy * dy + dz * dz)) }
            }
            // Mean spacing is about 0.39 for 84 points; no two collapse together.
            assertTrue("min spacing $minD with jitter $j", minD > 0.12f)
        }
    }

    @Test fun neighbourPairsAreUniqueOrderedAndCoverEveryPoint() {
        val n = 84; val k = 3; val x = FloatArray(n); val y = FloatArray(n); val z = FloatArray(n)
        OrbGeometry.sphere(n, x, y, z, jitter = 0.42)
        val pairs = OrbGeometry.neighbourPairs(x, y, z, n, k)
        val m = pairs.size / 2
        assertTrue("pair count $m", m in (n * k / 2)..(n * k))
        val seen = HashSet<Long>(); val touched = BooleanArray(n)
        for (e in 0 until m) {
            val a = pairs[2 * e]; val b = pairs[2 * e + 1]
            assertTrue(a < b); assertTrue(seen.add(a.toLong() * n + b)); touched[a] = true; touched[b] = true
        }
        assertTrue(touched.all { it })
        // Each point's nearest neighbour is among its pairs.
        for (i in 0 until n) {
            var best = -1; var bd = Float.MAX_VALUE
            for (j in 0 until n) if (j != i) { val dx = x[i] - x[j]; val dy = y[i] - y[j]; val dz = z[i] - z[j]; val d = dx * dx + dy * dy + dz * dz; if (d < bd) { bd = d; best = j } }
            assertTrue(seen.contains(minOf(i, best).toLong() * n + maxOf(i, best)))
        }
    }

    private val ph = FloatArray(OrbGeometry.PHASES)
    private fun f(t: Double, x: Float = 0.3f, y: Float = -0.5f, z: Float = 0.81f): Float {
        OrbGeometry.phases(t, t * 1.3, t, ph)
        return OrbGeometry.field(x, y, z, ph, 0.8f, 0.6f)
    }

    @Test fun phasesStayInRangeForAnyTime() {
        for (t in listOf(0.0, 1e3, 1e5, 1e7, 1e9, 1e11)) {
            OrbGeometry.phases(t, t, t, ph)
            for (p in ph) assertTrue(p >= 0f && p < TAU.toFloat() + 1e-4f)
        }
    }

    @Test fun theFieldIsContinuousOverLongRunsAndAcrossEveryPhaseWrap() {
        // Frame by frame through windows up to 10^7 ms (and beyond): no step bigger than a smooth field allows, so no wrap or reset.
        for (start in listOf(0.0, 9_999.0, 1e5, 1e6, 1e7 - 30_000, 1e7, 1e9)) {
            var prev2 = f(start - 16.0); var prev = f(start); var t = start
            repeat(4000) {
                t += 16.0
                val v = f(t)
                // A smooth field changes a little per frame and its change changes even less; a wrap or reset breaks both.
                assertTrue("jump at $t: ${abs(v - prev)}", abs(v - prev) < 0.06f)
                assertTrue("kink at $t: ${abs(v - 2 * prev + prev2)}", abs(v - 2 * prev + prev2) < 0.004f)
                assertTrue(abs(v) < 2.2f)
                prev2 = prev; prev = v
            }
        }
    }

    @Test fun theFieldDoesNotRepeatOnAnyOneComponentsPeriod() {
        val base = 123_456.0
        val periods = listOf(0.00021, 0.00021 * sqrt(2.0), 0.00021 * (1 + sqrt(5.0)) / 2, 0.00021 * sqrt(3.0)).map { TAU / it }
        for (p in periods) {
            var diff = 0f
            for (s in 0 until 20) { val xs = -0.9f + s * 0.09f; diff = maxOf(diff, abs(f(base, xs, 0.2f, 0.3f) - f(base + p, xs, 0.2f, 0.3f))) }
            assertTrue("repeats after $p ms", diff > 0.05f)
        }
    }

    @Test fun colourStaysInTheUnitRange() {
        for (t in listOf(0.0, 5e4, 1e7)) {
            OrbGeometry.phases(t, t, t, ph)
            for (s in 0 until 50) { val c = OrbGeometry.colour(-1f + s * 0.04f, 0.3f, -0.2f, ph, 1f); assertTrue(c in 0f..1f) }
        }
    }
}
