package app.passbook.ui.orb

import app.passbook.ui.PbMotion
import kotlin.math.min
import kotlin.math.sin

/**
 * Everything about the orb that moves, advanced frame by frame from the display's frame time, and nothing that draws: so its
 * motion can be checked in a plain unit test. Time is kept in doubles and every phase is reduced on its own before it reaches a
 * float or the shader, so the motion keeps full precision however long the orb runs. All outputs are continuous in time: mood
 * parameters move on critically damped springs, the palette eases (on the same 220 ms curve the pages cross-fade with, so orb and
 * page glow change together), and every angle is passed as a wrapped phase that is only ever used inside sin/cos or fract.
 *
 * Allocation-free after construction.
 */
internal class OrbFrame {
    // Motion: current values, velocities and targets of every parameter.
    val value = FloatArray(OrbMotion.COUNT)
    private val velocity = FloatArray(OrbMotion.COUNT)
    private val target = FloatArray(OrbMotion.COUNT)
    val ph = FloatArray(OrbGeometry.PHASES)
    val lobes = FloatArray(OrbGeometry.LOBES * OrbGeometry.STRIDE)

    // Palette (OKLab stops + muted + deep): where it was when the current change began, where it is going, where it is now.
    val pal = FloatArray(PAL)
    private val palFrom = FloatArray(PAL)
    private val palTo = FloatArray(PAL)
    private var palMs = PALETTE_MS
    var palette: OrbPalette? = null; private set

    // Clocks (ms of the orb's own time, which a mood can slow) and the turning phases.
    private var shapeMs = 41_000.0; private var colourMs = 23_000.0; private var flowMs = 0.0; private var pulseMs = 0.0; private var stripeMs = 0.0
    private var yaw = 0.9; private var wobble = 0.4; private var rollPhase = 2.2
    private var shown = OrbMood.Idle; private var shownMs = 0.0

    // Outputs, read by the renderers after [advance].
    var colourTurn = 0f; private set      // 0..1, where the colour loop stands
    var stripePhase = 0f; private set     // 0..2π, drift of the striations
    var stripeFreq = 0f; private set      // striations per radian of the surface coordinate
    var sx = 1f; private set; var sy = 1f; private set   // squash
    var bright = 1f; private set
    var sat = 1f; private set

    init { OrbMotion.targets(OrbMood.Idle, 0.0, value) }

    /**
     * Moves the orb on by [dtMs] (the frame-to-frame gap, already capped by the caller) toward [requested] and [p]. With [still]
     * nothing moves: Idle shape, the mood in colour and brightness only, the palette at its target.
     */
    fun advance(dtMs: Double, requested: OrbMood, p: OrbPalette, intensity: Float, speed: Float, level: () -> Float, still: Boolean) {
        // Mood: the requested one, except that a press is held long enough to be seen.
        val next = if (shown == OrbMood.Pressed && requested != OrbMood.Pressed && shownMs < OrbMotion.PRESS_HOLD_MS) OrbMood.Pressed else requested
        if (next != shown) { shown = next; shownMs = 0.0 } else shownMs += dtMs
        OrbMotion.targets(shown, shownMs, target)
        // The level is read only while listening matters: a () -> Float call boxes its result, so reading it always would allocate.
        target[OrbMotion.LEVEL] = if (target[OrbMotion.LISTEN] > 0f || value[OrbMotion.LISTEN] > 0.001f) level().coerceIn(0f, 1f) * target[OrbMotion.LISTEN] else 0f

        if (p !== palette) {
            val first = palette == null
            palette = p
            pal.copyInto(palFrom)
            p.stops.copyInto(palTo); p.muted.copyInto(palTo, MUTED); p.deep.copyInto(palTo, DEEP)
            if (first) { palTo.copyInto(pal); palMs = PALETTE_MS } else palMs = 0.0
        }

        if (still) {
            OrbMotion.targets(OrbMood.Idle, 0.0, value)
            value[OrbMotion.SAT] = target[OrbMotion.SAT]; value[OrbMotion.BRIGHT] = target[OrbMotion.BRIGHT]; value[OrbMotion.MESH] = target[OrbMotion.MESH]
            // Without the squash to show it, a press is a clear dim of the still frame.
            if (shown == OrbMood.Pressed) value[OrbMotion.BRIGHT] = 0.62f
            palTo.copyInto(pal); palMs = PALETTE_MS
        } else if (dtMs > 0) {
            val dt = (dtMs / 1000).toFloat()
            OrbMotion.step(value, velocity, target, dt)
            if (palMs < PALETTE_MS) {
                palMs = min(palMs + dtMs, PALETTE_MS)
                OrbMotion.blend(palFrom, palTo, PbMotion.standard.transform((palMs / PALETTE_MS).toFloat()), pal)
            }
            val rate = dtMs * speed * value[OrbMotion.TIME]
            shapeMs += rate * (1 + 0.9 * (value[OrbMotion.DETAIL] - 0.12))
            colourMs += rate * value[OrbMotion.FLOW]
            flowMs += rate; pulseMs += rate
            stripeMs += rate * (1 + 1.5 * value[OrbMotion.DETAIL] + value[OrbMotion.DIR])
            // Slow, steady turns on three incommensurate periods (about 21 s, 12.7 s and 7.9 s), each wrapped on its own.
            val turn = rate * value[OrbMotion.ROT] * TAU
            yaw = (yaw + turn / 21_000.0) % TAU
            wobble = (wobble + turn / 12_727.9) % TAU
            rollPhase = (rollPhase + turn / 7_866.3) % TAU
        }

        OrbGeometry.phases(shapeMs, colourMs, flowMs, ph)
        val pulse = 0.5f + 0.5f * sin((pulseMs % 1_700.0) / 1_700.0 * TAU).toFloat()
        val amp = value[OrbMotion.AMP] * (0.6f + 0.4f * intensity) * (1f + value[OrbMotion.PULSE] * 0.7f * pulse * pulse) + value[OrbMotion.LEVEL] * 0.09f
        OrbGeometry.lobes(ph, amp, yaw, wobble, rollPhase, lobes)

        val breath = 1f + 0.022f * sin((shapeMs % 6_300.0) / 6_300.0 * TAU).toFloat()
        val s = value[OrbMotion.SCALE]
        // A press squashes: shorter and a little wider, as something soft would.
        sx = (1f + (1f - s) * 0.45f) * breath * (s * 0.35f + 0.65f); sy = s * breath
        bright = (value[OrbMotion.BRIGHT] * (0.75f + 0.25f * intensity) * (1f + value[OrbMotion.PULSE] * 0.1f * pulse)).coerceIn(0f, 1.4f)
        sat = value[OrbMotion.SAT].coerceIn(0f, 1f)
        colourTurn = (ph[8] / TAU).toFloat()
        stripePhase = ((stripeMs * 0.0011) % TAU).toFloat()
        stripeFreq = 44f + 22f * value[OrbMotion.DETAIL] + 6f * value[OrbMotion.DIR]
    }

    companion object {
        const val MUTED = OrbPalette.STOPS * 3
        const val DEEP = MUTED + 3
        const val PAL = DEEP + 3
        /** The pages' own cross-fade (MainActivity's tab `fade`): 220 ms on the standard curve. The palette eases with it. */
        const val PALETTE_MS = 220.0
    }
}
