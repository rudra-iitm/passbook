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
    private fun tones(c: PbColors) = listOf(c.toneHome, c.toneTxn, c.toneInvest, c.toneSources)
    private fun lab(p: OrbPalette, i: Int) = Triple(p.stops[i * 3], p.stops[i * 3 + 1], p.stops[i * 3 + 2])
    private fun hueOf(argb: Int): Float { val l = FloatArray(3); OkLab.fromArgb(argb, l); return OkLab.hue(l[1], l[2]) }
    private fun hueDist(a: Float, b: Float) = abs(((a - b + 540f) % 360f) - 180f)

    @Test fun okLabRoundTripsSrgb() {
        val out = FloatArray(3); val s = FloatArray(3)
        for (argb in listOf(0xFFA3ADFF.toInt(), 0xFF2E2A8C.toInt(), 0xFF0C5158.toInt(), 0xFFFFFFFF.toInt(), 0xFF000000.toInt(), 0xFF7F3FA0.toInt())) {
            OkLab.fromArgb(argb, out)
            assertEquals(argb, OkLab.toArgb(out[0], out[1], out[2], s))
        }
    }

    @Test fun theGradientSamplesAreThePagesToneAtTheTopAndItsGroundAtTheBar() {
        for (c in listOf(InkColors, PaperColors)) for (tone in tones(c)) {
            val g = OrbPalette.screenGradient(c.bg.toArgb(), tone.toArgb(), c.accent.toArgb())
            // The accent companion glow leans it a little (most on paper Sources, 13°).
            assertTrue("top hue near the tone", hueDist(hueOf(g[0]), hueOf(tone.toArgb())) < 15f)
            assertEquals(c.bg.toArgb(), g[1])
        }
    }

    @Test fun eachPagesOrbIsDominatedByThatPagesHue() {
        // Home indigo-violet, Transactions blue, Investments violet-magenta, Sources teal-cyan: within 20° of the page's tone.
        for (c in listOf(InkColors, PaperColors)) for (tone in tones(c)) {
            val p = OrbPalette.fromTheme(c, tone)
            val (_, a, b) = lab(p, 0)
            assertTrue("dominant ${OkLab.hue(a, b)} vs tone ${hueOf(tone.toArgb())}", hueDist(OkLab.hue(a, b), hueOf(tone.toArgb())) <= 20f)
            // Its analogous neighbours sit either side of it, and the rich shade shares its hue.
            assertTrue(hueDist(OkLab.hue(lab(p, 5).second, lab(p, 5).third), OkLab.hue(a, b)) < 8f)
        }
    }

    @Test fun theSharedAccentIsOneStopInSixOnEveryPage() {
        for (c in listOf(InkColors, PaperColors)) for (tone in tones(c)) {
            val p = OrbPalette.fromTheme(c, tone)
            val (_, a, b) = lab(p, OrbPalette.ACCENT)
            assertTrue(hueDist(OkLab.hue(a, b), hueOf(c.accent.toArgb())) < 4f)
            assertEquals(6, p.size)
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

    @Test fun theInteriorIsDeepOnInkAndASoftTintOnPaper() {
        for (tone in tones(InkColors)) assertTrue(OrbPalette.fromTheme(InkColors, tone).deep[0] < 0.25f)
        for (tone in tones(PaperColors)) { val d = OrbPalette.fromTheme(PaperColors, tone).deep; assertTrue(d[0] > 0.83f && OkLab.chroma(d[1], d[2]) > 0.02f) }
    }

    @Test fun aGradualChangeOfPageColourGivesAGradualChangeOfOrbColour() {
        val c = InkColors
        val from = FloatArray(3); val to = FloatArray(3)
        OkLab.fromArgb(OrbPalette.screenGradient(c.bg.toArgb(), c.toneHome.toArgb(), c.accent.toArgb())[0], from)
        OkLab.fromArgb(OrbPalette.screenGradient(c.bg.toArgb(), c.toneSources.toArgb(), c.accent.toArgb())[0], to)
        var prev: OrbPalette? = null
        for (k in 0..100) {
            val t = k / 100f
            val top = OkLab.toArgb(from[0] + (to[0] - from[0]) * t, from[1] + (to[1] - from[1]) * t, from[2] + (to[2] - from[2]) * t, FloatArray(3))
            val p = OrbPalette.fromScreen(top, c.bg.toArgb(), c.accent.toArgb(), c.inkMuted.toArgb(), dark = true)
            prev?.let { q -> for (i in p.stops.indices) assertTrue("stop value $i jumped at $t", abs(p.stops[i] - q.stops[i]) < 0.04f) }
            prev = p
        }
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

class OrbFrameTest {
    private fun circ(a: Float, b: Float, period: Float): Float { val d = abs(a - b) % period; return minOf(d, period - d) }

    /**
     * Ten minutes at 120 Hz, changing mood every 7 s and page every 11 s: no output may move more than a small amount between
     * two consecutive frames. A wrap, a reset, a stepped target or an unsmoothed palette change would show here as a jump.
     */
    @Test fun everyOutputMovesSmoothlyAt120HzForTenMinutesThroughMoodAndPageChanges() {
        val f = OrbFrame()
        val pages = listOf(InkColors.toneHome, InkColors.toneTxn, InkColors.toneInvest, InkColors.toneSources).map { OrbPalette.fromTheme(InkColors, it) }
        val dt = 1000.0 / 120.0
        var t = 0.0; var mood = OrbMood.Idle; var page = pages[0]
        f.advance(dt, mood, page, 1f, 1f, { 0.5f }, false)
        var lobes = f.lobes.copyOf(); var pal = f.pal.copyOf()
        var turn = f.colourTurn; var stripe = f.stripePhase; var sx = f.sx; var sy = f.sy; var bright = f.bright; var sat = f.sat
        val worst = FloatArray(8)
        while (t < 600_000.0) {
            t += dt
            mood = OrbMood.entries[((t / 7_000.0).toInt()) % OrbMood.entries.size]
            page = pages[((t / 11_000.0).toInt()) % pages.size]
            f.advance(dt, mood, page, 1f, 1f, { (0.5 + 0.5 * kotlin.math.sin(t / 300.0)).toFloat() }, false)
            for (i in lobes.indices) worst[0] = maxOf(worst[0], abs(f.lobes[i] - lobes[i]))
            for (i in pal.indices) worst[1] = maxOf(worst[1], abs(f.pal[i] - pal[i]))
            worst[2] = maxOf(worst[2], circ(f.colourTurn, turn, 1f))
            worst[3] = maxOf(worst[3], circ(f.stripePhase, stripe, TAU.toFloat()))
            worst[4] = maxOf(worst[4], abs(f.sx - sx), abs(f.sy - sy))
            worst[5] = maxOf(worst[5], abs(f.bright - bright))
            worst[6] = maxOf(worst[6], abs(f.sat - sat))
            lobes = f.lobes.copyOf(); pal = f.pal.copyOf(); turn = f.colourTurn; stripe = f.stripePhase; sx = f.sx; sy = f.sy; bright = f.bright; sat = f.sat
        }
        // The palette's bound is the largest: it crosses a whole page change in the pages' own 220 ms, so it moves as fast as the
        // page glow does, but on the eased curve, never in a step (a step would be the whole distance, ~0.3, in one frame).
        val limits = floatArrayOf(0.01f, 0.06f, 0.003f, 0.05f, 0.012f, 0.02f, 0.02f)
        val names = listOf("lobes", "palette", "colour turn", "stripe phase", "squash", "brightness", "saturation")
        for (i in names.indices) assertTrue("${names[i]} moved ${worst[i]} in one 1/120 s frame", worst[i] < limits[i])
    }

    @Test fun thePaletteEasesWithThePagesCrossFadeNeverStepping() {
        val f = OrbFrame()
        val a = OrbPalette.fromTheme(InkColors, InkColors.toneHome); val b = OrbPalette.fromTheme(InkColors, InkColors.toneSources)
        f.advance(16.0, OrbMood.Idle, a, 1f, 1f, { 0f }, false)
        val start = f.pal.copyOf()
        f.advance(1.0, OrbMood.Idle, b, 1f, 1f, { 0f }, false)
        // One millisecond in, it has barely begun; at the pages' 220 ms it has arrived.
        for (i in start.indices) assertTrue(abs(f.pal[i] - start[i]) < 0.01f)
        repeat(30) { f.advance(8.0, OrbMood.Idle, b, 1f, 1f, { 0f }, false) }
        for (i in 0 until OrbPalette.STOPS * 3) assertEquals(b.stops[i], f.pal[i], 1e-4f)
    }

    @Test fun stillDrawsTheTargetAtOnceAndMovesNothing() {
        val f = OrbFrame()
        val a = OrbPalette.fromTheme(InkColors, InkColors.toneHome)
        f.advance(0.0, OrbMood.Idle, a, 1f, 1f, { 0f }, true)
        val lobes = f.lobes.copyOf()
        f.advance(0.0, OrbMood.Pressed, a, 1f, 1f, { 0f }, true)
        assertTrue(lobes.contentEquals(f.lobes))
        assertTrue(f.bright < 0.7f)
    }
}

class FrameRateVotesTest {
    @Test fun theFirstOrbToAnimateAsksForNormalAndTheLastToStopRestoresTheViewsOwnRequest() {
        val v = FrameRateVotes()
        assertEquals(FrameRateVotes.NORMAL, v.start(Float.NaN)!!, 0f)
        // A second orb on the same View (the gallery shows two) changes nothing, and its stop restores nothing.
        assertEquals(null, v.start(FrameRateVotes.NORMAL))
        assertEquals(null, v.stop())
        assertTrue(v.stop()!!.isNaN())
        // A stray stop after everything stopped is ignored.
        assertEquals(null, v.stop())
    }

    @Test fun aViewsOwnRequestSurvivesAnOrbAnimatingOnIt() {
        val v = FrameRateVotes()
        v.start(-4f)
        assertEquals(-4f, v.stop()!!, 0f)
    }

    @Test fun theRequestIsMadeOnlyWhereThePlatformHasIt() {
        assertFalse(FrameRateVotes.applies(34))
        assertTrue(FrameRateVotes.applies(35))
        assertTrue(FrameRateVotes.applies(37))
    }
}
