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
        for (tone in tones(InkColors)) {
            val p = OrbPalette.fromTheme(InkColors, tone)
            for (i in 0 until p.size) assertTrue(lab(p, i).first in 0.54f..0.8f)
            assertTrue("ink interior is deep", p.deep[0] < 0.25f)
        }
        for (tone in tones(PaperColors)) {
            val p = OrbPalette.fromTheme(PaperColors, tone)
            for (i in 0 until p.size) assertTrue(lab(p, i).first in 0.4f..0.58f)
            assertTrue("paper interior is a soft tinted fill", p.deep[0] > 0.85f && OkLab.chroma(p.deep[1], p.deep[2]) > 0.02f)
        }
    }

    @Test fun tabBlendsStayInTheCoolHalfAndTheCoreStaysVioletIndigoPeriwinkle() {
        for (c in listOf(InkColors, PaperColors)) for (tone in tones(c)) {
            val p = OrbPalette.fromTheme(c, tone)
            // Cyan through violet to magenta: never into green, yellow or orange.
            for (i in 0 until p.size) { val (_, a, b) = lab(p, i); val h = OkLab.hue(a, b); assertTrue("stop $i hue $h tone $tone", h in 180f..360f) }
            // Violet, indigo and periwinkle carry the form's body colour on every tab.
            for (i in listOf(0, 2, 4)) { val (_, a, b) = lab(p, i); val h = OkLab.hue(a, b); assertTrue("core stop $i hue $h tone $tone", h in 245f..335f) }
        }
    }

    @Test fun theStopsAreRichNotPastel() {
        // The reference is saturated; at least three stops carry real chroma in each theme.
        for (c in listOf(InkColors, PaperColors)) {
            val p = OrbPalette.fromTheme(c)
            assertTrue((0 until p.size).count { val (_, a, b) = lab(p, it); OkLab.chroma(a, b) > 0.15f } >= 3)
        }
    }

    @Test fun aTabLeansThePaletteTowardItsHueByAboutAQuarter() {
        val plain = OrbPalette.fromTheme(InkColors)
        val teal = OrbPalette.fromTheme(InkColors, InkColors.toneSources)
        val t = FloatArray(3); OkLab.fromArgb(InkColors.toneSources.toArgb(), t)
        val toneHue = OkLab.hue(t[1], t[2])
        fun dist(h: Float) = abs(((h - toneHue + 540f) % 360f) - 180f)
        val (_, a0, b0) = lab(plain, 4); val (_, a1, b1) = lab(teal, 4)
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
    private val ph = FloatArray(OrbGeometry.PHASES)
    private val out = FloatArray(OrbGeometry.LOBES * OrbGeometry.STRIDE)
    private fun at(t: Double, amp: Float = 0.075f): FloatArray {
        OrbGeometry.phases(t, t * 1.3, t, ph)
        OrbGeometry.lobes(ph, amp, t * 3e-4 % TAU, t * 4.9e-4 % TAU, t * 7.9e-4 % TAU, out)
        return out.copyOf()
    }

    @Test fun phasesStayInRangeForAnyTime() {
        for (t in listOf(0.0, 1e3, 1e5, 1e7, 1e9, 1e11)) {
            OrbGeometry.phases(t, t, t, ph)
            for (p in ph) assertTrue(p >= 0f && p < TAU.toFloat() + 1e-4f)
        }
    }

    @Test fun theLobesMoveContinuouslyOverLongRunsAndAcrossEveryPhaseWrap() {
        // Frame by frame through windows up to 10^7 ms (and beyond): every lobe value changes a little per frame and its change
        // changes even less, so nothing wraps, resets or jumps.
        for (start in listOf(0.0, 9_999.0, 1e5, 1e6, 1e7 - 30_000, 1e7, 1e9)) {
            var prev2 = at(start - 16.0); var prev = at(start); var t = start
            repeat(3000) {
                t += 16.0
                val v = at(t)
                for (i in v.indices) {
                    assertTrue("jump at $t [$i]: ${abs(v[i] - prev[i])}", abs(v[i] - prev[i]) < 0.02f)
                    assertTrue("kink at $t [$i]", abs(v[i] - 2 * prev[i] + prev2[i]) < 0.002f)
                }
                prev2 = prev; prev = v
            }
        }
    }

    @Test fun theFormStaysInsideItsBoxAtEveryMoodsAmplitude() {
        for (amp in listOf(0f, 0.05f, 0.075f, 0.1f, 0.16f)) {
            var t = 0.0
            repeat(2000) {
                val v = at(t, amp)
                for (i in 0 until OrbGeometry.LOBES) {
                    val o = i * OrbGeometry.STRIDE
                    val reach = sqrt(v[o] * v[o] + v[o + 1] * v[o + 1]) + v[o + 2]
                    // In orb radii: drawn at 0.6 of the box, with a 0.2 margin, a reach of 1.2 radii stays inside what is drawn.
                    assertTrue("reach $reach at amp $amp", reach < 1.2f)
                    assertTrue(v[o + 7] in 0f..1f && v[o + 3] in -1f..1f)
                }
                assertEquals(0f, v[0], 1e-6f); assertEquals(0f, v[1], 1e-6f)
                t += 997.0
            }
        }
    }

    @Test fun aLargerAmplitudeOnlyPushesLobesFurtherOut() {
        val calm = at(55_555.0, 0.05f); val busy = at(55_555.0, 0.12f)
        for (i in 1 until OrbGeometry.LOBES) {
            val o = i * OrbGeometry.STRIDE
            val d0 = sqrt(calm[o] * calm[o] + calm[o + 1] * calm[o + 1]); val d1 = sqrt(busy[o] * busy[o] + busy[o + 1] * busy[o + 1])
            assertTrue(d1 >= d0 - 1e-4f)
        }
    }

    @Test fun theFormDoesNotRepeatOnAnyOneComponentsPeriod() {
        val base = 123_456.0
        val periods = listOf(0.00021, 0.00021 * sqrt(2.0), 0.00021 * (1 + sqrt(5.0)) / 2, 0.00021 * sqrt(3.0)).map { TAU / it }
        for (p in periods) {
            val a = at(base); val b = at(base + p)
            assertTrue("repeats after $p ms", a.indices.maxOf { abs(a[it] - b[it]) } > 0.02f)
        }
    }
}
