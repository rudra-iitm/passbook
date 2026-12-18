package app.passbook.ui.motion

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import app.passbook.ui.InkColors
import app.passbook.ui.PbColors
import app.passbook.ui.PbMotion
import kotlin.math.PI
import kotlin.math.sin

/**
 * The light behind the top of a page, while Passbook is working.
 *
 * Studied from Google Gemini's app (docs/MOTION_RESEARCH.md): there the glow is a *state*, not decoration. It blooms into the top of
 * the screen while the model is working and settles back when the answer lands. Passbook does the same with the page's own tone:
 * at rest a page has its still backdrop ([app.passbook.ui.backdrop]); while mail is fetched, statements read or the ledger rebuilt,
 * a few soft lights drift slowly behind the header, and fade out when the work is done. The figures in front never move.
 *
 * Cost: one frame clock while working, read only in the draw phase, so nothing recomposes per frame; three radial gradients per frame;
 * updates at most [AmbientSpec.fps] times a second, since paths that take 15–25 s to go round gain nothing from 120 Hz.
 * With "remove animations" on, the lights do not drift: the page shows the same glow held still, so the state is still said.
 */
data class AmbientSpec(
    /** 0..1+ scales the lights' opacity. 1 is the shipped value; the playground compares others. */
    val intensity: Float = 1f,
    /** Seconds for the slowest light to go round its path. Shorter reads as busy; longer than ~25 s reads as still. */
    val periodSeconds: Float = 18f,
    /** How many lights: 2 reads as a pair of spots, 4 starts to look like a mesh gradient. */
    val lights: Int = 3,
    val fps: Int = 30,
    /** How long the lights take to come and go. Long and eased, so starting a sync does not flash. */
    val fadeMillis: Int = 1100,
) {
    companion object { val Default = AmbientSpec() }
}

object Ambient {
    /**
     * The lights' colours for a page tone, made only from tokens: the tone leaning to the accent, to the gain teal, and a mix of
     * the two. One hue family per page, so the glow reads as light on that page and not as a rainbow.
     */
    fun hues(tone: Color, c: PbColors): List<Color> = listOf(
        lerp(tone, c.accent, 0.55f),
        lerp(tone, c.gain, 0.62f),
        lerp(c.accent, c.gain, 0.40f),
        lerp(tone, c.stale, 0.35f),
    )

    /**
     * Where light [i] is at [seconds], as fractions of the width and of the lit height. Each light runs its own Lissajous path with
     * periods that are not multiples of each other, so the picture never visibly repeats.
     */
    fun position(i: Int, seconds: Float, periodSeconds: Float): Offset {
        val p = periodSeconds.coerceAtLeast(2f)
        val ax = p * (1f + 0.31f * i)
        val ay = p * (1.37f + 0.23f * i)
        val x = 0.5f + 0.42f * sin(2 * PI * seconds / ax + i * 2.1).toFloat()
        val y = 0.12f + 0.16f * sin(2 * PI * seconds / ay + i * 1.3).toFloat()
        return Offset(x, y)
    }

    /** How much of the lights' strength a theme takes: light on paper needs less to be seen and more restraint to stay readable. */
    fun strength(c: PbColors): Float = if (c === InkColors) 0.62f else 0.46f

    /**
     * Draws the lights at strength [energy] (0 = none). Kept apart from the modifier so the playground and a screenshot test can
     * draw a chosen moment.
     */
    fun DrawScope.drawLights(tone: Color, c: PbColors, energy: Float, seconds: Float, spec: AmbientSpec = AmbientSpec.Default) {
        if (energy <= 0f) return
        val h = minOf(size.height, 560.dp.toPx())
        val hues = hues(tone, c)
        val alpha = (strength(c) * spec.intensity * energy).coerceIn(0f, 1f)
        repeat(spec.lights.coerceIn(1, hues.size)) { i ->
            val at = position(i, seconds, spec.periodSeconds)
            val center = Offset(size.width * at.x, h * at.y)
            val radius = size.width * (0.62f + 0.08f * sin(seconds / spec.periodSeconds * 2 * PI.toFloat() + i).toFloat())
            val hue = hues[i]
            // Several stops falling off roughly as a Gaussian: a two-stop gradient shows a visible ring at its edge.
            drawRect(
                Brush.radialGradient(
                    0f to hue.copy(alpha = alpha), 0.35f to hue.copy(alpha = alpha * 0.62f), 0.65f to hue.copy(alpha = alpha * 0.22f), 1f to Color.Transparent,
                    center = center, radius = radius,
                ),
                size = size.copy(height = h),
            )
        }
    }
}

/**
 * [base] (the page's still backdrop) with the working lights over it while [working]. At rest this draws exactly [base] and starts
 * no clock, so a page at rest costs what it did before.
 */
@Composable
fun Modifier.ambientLight(tone: Color, c: PbColors, working: Boolean, spec: AmbientSpec = AmbientSpec.Default, still: Boolean = app.passbook.ui.reducedMotion()): Modifier {
    val energy by animateFloatAsState(if (working) 1f else 0f, tween(spec.fadeMillis, easing = PbMotion.standard), label = "ambient")
    val clock = remember { mutableLongStateOf(0L) }
    val active = energy > 0f && !still
    LaunchedEffect(active, spec.fps) {
        if (!active) return@LaunchedEffect
        val start = withFrameNanos { it }
        val step = 1_000_000_000L / spec.fps.coerceIn(1, 120)
        var last = 0L
        while (true) withFrameNanos { now -> if (now - last >= step) { last = now; clock.longValue = now - start } }
    }
    return drawBehind {
        // Held still at a fixed moment when motion is off: the glow still says "working".
        val seconds = if (still) 4f else clock.longValue / 1e9f
        with(Ambient) { drawLights(tone, c, energy, seconds, spec) }
    }
}
