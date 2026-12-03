package app.passbook.ui.orb

import kotlin.math.exp

/** What the assistant is doing, as the orb shows it. Changes between moods are always continuous: nothing snaps or restarts. */
enum class OrbMood { Idle, Pressed, Thinking, Processing, Responding, Listening, Error }

/**
 * The orb's visual parameters, each a value that follows its target on a critically damped spring every frame. A mood only sets
 * targets ([targets]); the current values travel there at their own pace ([OMEGA]), so going from any mood to any other is smooth,
 * and interrupting a change mid-way simply turns it around.
 */
internal object OrbMotion {
    const val AMP = 0        // surface displacement, fraction of the radius
    const val DETAIL = 1     // weight of the higher-frequency field: more facets, busier surface
    const val ROT = 2        // rotation rate multiplier
    const val FLOW = 3       // colour flow speed multiplier
    const val MESH = 4       // striation brightness multiplier
    const val SCALE = 5      // overall scale (press compresses)
    const val SAT = 6        // 1 = full palette, 0 = drained to the muted ink
    const val DIR = 7        // weight of the directional flow (Processing)
    const val PULSE = 8      // weight of the rhythmic amplitude pulse (Responding)
    const val LISTEN = 9     // how much the input level drives amplitude (Listening)
    const val RIPPLE = 10    // press ripple
    const val TIME = 11      // global time rate (Error slows everything)
    const val BRIGHT = 12    // overall brightness (press dims slightly)
    const val LEVEL = 13     // smoothed input level, target is level() × LISTEN
    const val COUNT = 14

    /** Spring stiffness (rad/s) per parameter: press is quick, everything mood-related is unhurried (settles in about a second). */
    val OMEGA = floatArrayOf(4.5f, 4f, 3.5f, 3.5f, 5f, 30f, 3.5f, 4f, 4f, 6f, 20f, 3.5f, 14f, 14f)

    /** How long Error holds before it eases back to Idle, in ms of the orb's own clock. */
    const val ERROR_HOLD_MS = 1500.0

    /** A press shorter than this still shows: the compression is held for at least this long, in ms. */
    const val PRESS_HOLD_MS = 130.0

    private val idle = floatArrayOf(0.075f, 0.12f, 1f, 1f, 1f, 1f, 1f, 0f, 0f, 0f, 0f, 1f, 1f, 0f)

    /** The targets for [mood], [sinceMs] after it began, written into [out] (size [COUNT]). */
    fun targets(mood: OrbMood, sinceMs: Double, out: FloatArray) {
        idle.copyInto(out)
        when (mood) {
            OrbMood.Idle -> Unit
            OrbMood.Pressed -> { out[SCALE] = 0.9f; out[RIPPLE] = 1f; out[BRIGHT] = 0.86f; out[AMP] = 0.1f }
            OrbMood.Thinking -> { out[DETAIL] = 0.85f; out[MESH] = 1.35f; out[FLOW] = 2.6f; out[ROT] = 1.5f; out[AMP] = 0.1f; out[BRIGHT] = 1.06f }
            OrbMood.Processing -> { out[DIR] = 1f; out[FLOW] = 2.0f; out[ROT] = 1.2f; out[DETAIL] = 0.35f; out[MESH] = 1.2f }
            OrbMood.Responding -> { out[PULSE] = 1f; out[AMP] = 0.1f; out[FLOW] = 1.6f; out[MESH] = 1.2f; out[BRIGHT] = 1.06f }
            OrbMood.Listening -> { out[LISTEN] = 1f; out[FLOW] = 1.3f }
            OrbMood.Error -> if (sinceMs < ERROR_HOLD_MS) { out[SAT] = 0.12f; out[TIME] = 0.35f; out[ROT] = 0.5f; out[BRIGHT] = 0.8f; out[AMP] = 0.05f }
        }
    }

    /**
     * One step of a critically damped spring for every parameter: exact for any [dtSec], so a long frame cannot overshoot or blow
     * up. Values and velocities are updated in place.
     */
    fun step(value: FloatArray, velocity: FloatArray, target: FloatArray, dtSec: Float) {
        for (i in 0 until COUNT) {
            val w = OMEGA[i]
            val x0 = value[i] - target[i]
            val v0 = velocity[i]
            val e = exp(-w * dtSec)
            val k = v0 + w * x0
            value[i] = target[i] + (x0 + k * dtSec) * e
            velocity[i] = (v0 - w * k * dtSec) * e
        }
    }

    /** One critically damped spring step for a free array of values (the palette), all at stiffness [w]. */
    fun stepAll(value: FloatArray, velocity: FloatArray, target: FloatArray, w: Float, dtSec: Float) {
        val e = exp(-w * dtSec)
        for (i in value.indices) {
            val x0 = value[i] - target[i]; val v0 = velocity[i]; val k = v0 + w * x0
            value[i] = target[i] + (x0 + k * dtSec) * e
            velocity[i] = (v0 - w * k * dtSec) * e
        }
    }

    /** Whether the orb should run its frame loop. Anything else draws one still frame (or holds the last one). */
    fun shouldAnimate(resumed: Boolean, paused: Boolean, reducedMotion: Boolean): Boolean = resumed && !paused && !reducedMotion
}
