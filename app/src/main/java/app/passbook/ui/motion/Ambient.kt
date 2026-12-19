package app.passbook.ui.motion

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import app.passbook.ui.InkColors
import app.passbook.ui.PbColors
import app.passbook.ui.PbMotion
import kotlin.math.PI
import kotlin.math.sin

/**
 * The light behind every page: one shared light, the same on every page, after Google Gemini's glow.
 *
 * It is always moving and always changing colour, so it is plainly alive: a few soft lights in Gemini's colours (blue, violet, pink,
 * teal) flow across the top of the page, each turning through the palette as it goes, with a haze rising behind the floating bar.
 * While Passbook works (a sync, a question being answered) the lights brighten, reach further down the page and grow.
 *
 * Every page reads the same clock ([AmbientTime]), so moving from one page to another the light carries on where it was rather than
 * starting again. Cost: one frame clock read only in the draw phase, so nothing recomposes per frame; five gradients per frame, at
 * most [AmbientSpec.fps] times a second; it stops with the app in the background. With "remove animations" on it is drawn still.
 */
data class AmbientSpec(
    /** 0..1+ scales the lights' opacity. 1 is the shipped value; the playground compares others. */
    val intensity: Float = 1f,
    /** Seconds for the slowest light to go round its path while syncing. At rest it is [restSlowdown] times longer. */
    val periodSeconds: Float = 6.5f,
    /** How many lights: 2 reads as a pair of spots, 4 starts to look like a mesh gradient. */
    val lights: Int = 4,
    val fps: Int = 30,
    val restFps: Int = 30,
    /** How much slower the lights go at rest: slow enough to be felt rather than watched. */
    val restSlowdown: Float = 1f,
    /** The lights' strength at rest, as a share of their strength while syncing. */
    val restEnergy: Float = 0.85f,
    /** How long the change between rest and sync takes. Long and eased, so starting a sync does not flash. */
    val fadeMillis: Int = 1100,
) {
    companion object { val Default = AmbientSpec() }
}

/**
 * The app's accent, following the page light ([Ambient]). The light's colour is turned into an accent at a fixed lightness and
 * strength (OKLab), so text in it reads the same on every colour: light on ink, deep on paper. [step] moves [STEPS_PER_HUE] times per
 * colour (about seven times a second), not every frame, so what reads the accent while composing is rebuilt only that often; colours
 * are worked out once per step and theme and kept.
 */
object LiveAccent {
    const val STEPS_PER_HUE = 12
    /** Where the accent stands in the turn of colours, or -1 while the light is still (the designed accent is used). */
    val step = androidx.compose.runtime.mutableIntStateOf(-1)
    private val cache = HashMap<Long, Color>()

    fun accent(c: PbColors): Color = at(c, step.intValue, soft = false)
    fun soft(c: PbColors): Color = at(c, step.intValue, soft = true)

    /** The solid button fill: the light's colour at a depth where white text reads (OKLab lightness 0.52, about 5:1 on white). */
    fun fill(c: PbColors): Color {
        val s = step.intValue
        if (s < 0) return if (c === InkColors) Color(0xFF4F5AE0) else c.accentBase
        return cache.getOrPut((s.toLong() shl 2) or (if (c === InkColors) 2L else 0L) or (1L shl 40)) {
            val lab = FloatArray(3); app.passbook.ui.orb.OkLab.fromArgb(wash(c, s).toArgb(), lab)
            val out = FloatArray(3); app.passbook.ui.orb.OkLab.lch(0.52f, 0.17f, app.passbook.ui.orb.OkLab.hue(lab[1], lab[2]), 0.17f, out)
            Color(app.passbook.ui.orb.OkLab.toArgb(out[0], out[1], out[2], FloatArray(3)))
        }
    }

    /** The light's own colour at [step], as the wash draws it. */
    fun wash(c: PbColors, step: Int): Color = Ambient.colourAt(Ambient.hues(c), step / STEPS_PER_HUE.toFloat())

    fun at(c: PbColors, s: Int, soft: Boolean): Color {
        if (s < 0) return if (soft) c.accentSoftBase else c.accentBase
        val dark = c === InkColors
        val key = (s.toLong() shl 2) or (if (dark) 2L else 0L) or (if (soft) 1L else 0L)
        return cache.getOrPut(key) {
            val lab = FloatArray(3); app.passbook.ui.orb.OkLab.fromArgb(wash(c, s).toArgb(), lab)
            val hue = app.passbook.ui.orb.OkLab.hue(lab[1], lab[2])
            // Lightness and strength from the designed accent: periwinkle on ink, indigo on paper, and their tonal fills.
            val (L, C) = when { dark && !soft -> 0.8f to 0.14f; dark -> 0.32f to 0.08f; !soft -> 0.5f to 0.18f; else -> 0.92f to 0.045f }
            val out = FloatArray(3); app.passbook.ui.orb.OkLab.lch(L, C, hue, C, out)
            Color(app.passbook.ui.orb.OkLab.toArgb(out[0], out[1], out[2], FloatArray(3)))
        }
    }

    /** Moves the accent to the light's moment [seconds]. */
    fun follow(seconds: Float) {
        val total = STEPS_PER_HUE * 7
        val s = Math.floorMod((seconds / Ambient.SECONDS_PER_HUE * STEPS_PER_HUE).toInt(), total)
        if (s != step.intValue) step.intValue = s
    }
}

/** The one clock every page's light reads, so the light is at the same moment on every page. Seconds of light, and how hard it works. */
object AmbientTime {
    val seconds = mutableFloatStateOf(0f)
    val work = mutableFloatStateOf(0f)
    @Volatile internal var origin = -1L
}

object Ambient {
    /**
     * The colours the light runs through, in order, after Gemini's own wash: blue, teal, green, yellow, orange, magenta, violet, and
     * round to blue. Each sits well beside the next, so the change between them never passes through a muddy hue. On paper they are
     * a little deeper, so they still show on white. The same on every page.
     */
    fun hues(c: PbColors): List<Color> = if (c === InkColors)
        listOf(Color(0xFF2F6BFF), Color(0xFF12B5C9), Color(0xFF22B35E), Color(0xFFE3C21C), Color(0xFFF07A22), Color(0xFFE0407F), Color(0xFF8B55F2))
    else listOf(Color(0xFF2E62F0), Color(0xFF0EA5B8), Color(0xFF1FA055), Color(0xFFD9B10E), Color(0xFFE86C14), Color(0xFFD63674), Color(0xFF7D49E6))

    /** Seconds the wash spends on each colour, change included. Seven colours make one turn in about eleven seconds. */
    const val SECONDS_PER_HUE = 1.6f

    /** The light's own colour as one tone, for what sits on it (the sync's shape, the figures under it): its blue leaning violet. */
    fun tone(c: PbColors): Color = lerp(hues(c)[0], hues(c)[6], 0.3f)

    /**
     * The wash's colour at [phase], counted in colours: 0 is the first, 1.5 is halfway from the second to the third. Eased at each
     * step, so a colour holds a moment before the next comes in, as Gemini's does.
     */
    fun colourAt(hues: List<Color>, phase: Float): Color {
        val k = kotlin.math.floor(phase).toInt()
        val f = phase - k
        val eased = f * f * (3f - 2f * f)
        return lerp(hues[Math.floorMod(k, hues.size)], hues[Math.floorMod(k + 1, hues.size)], eased)
    }

    /**
     * Where light [i] is at [seconds], as fractions of the width and of the lit height. Each light runs its own Lissajous path with
     * periods that are not multiples of each other, so the picture never visibly repeats.
     */
    fun position(i: Int, seconds: Float, periodSeconds: Float): Offset {
        val p = periodSeconds.coerceAtLeast(2f)
        val ax = p * (1f + 0.31f * i)
        val ay = p * (1.37f + 0.23f * i)
        // Wide sweeps, past the edges, so the flow is seen and not only felt.
        val x = 0.5f + 0.55f * sin(2 * PI * seconds / ax + i * 2.1).toFloat()
        val y = 0.22f + 0.26f * sin(2 * PI * seconds / ay + i * 1.3).toFloat()
        return Offset(x, y)
    }

    /** How much of the lights' strength a theme takes: light on paper needs less to be seen and more restraint to stay readable. */
    fun strength(c: PbColors): Float = if (c === InkColors) 0.78f else 0.5f

    /** Light [i]'s colour at [seconds]: the wash's colour a little ahead or behind, so the patches inside it differ slightly. */
    @Suppress("UNUSED_PARAMETER")
    fun hueAt(hues: List<Color>, i: Int, seconds: Float, work: Float): Color = colourAt(hues, seconds / SECONDS_PER_HUE + 0.45f * (i - 1))

    /**
     * Draws the light at [work] (0 = at rest, 1 = working) at moment [seconds], after Gemini's wash: one broad band of colour from the
     * top of the page, brightest at the top edge and gone a little past the middle, whose colour turns all the time. A new colour
     * sweeps in from one side and crosses the page, so the change is seen as flow. Inside it a few soft patches move, lighter and
     * darker, so it reads as light and not as a flat fill. Kept apart from the modifier so the playground can draw a chosen moment.
     */
    fun DrawScope.drawAurora(c: PbColors, work: Float, seconds: Float, spec: AmbientSpec = AmbientSpec.Default, area: androidx.compose.ui.geometry.Size = size) {
        val size = area
        val hues = hues(c)
        val dark = c === InkColors
        val energy = spec.restEnergy + (1.15f - spec.restEnergy) * work
        val alpha = (strength(c) * spec.intensity * energy).coerceIn(0f, 1f)
        // How far down the wash reaches: a little under half the page at rest, two thirds while working.
        // In whole pixels: a band ending part-way through a pixel row leaves that row half covered, and the fade below (DstIn) only
        // half applies there, so the row showed the wash at full strength as a thin line across the page.
        val reach = kotlin.math.floor(size.height * (0.48f + 0.2f * work))
        val phase = seconds / SECONDS_PER_HUE
        // The sweep: across the width the colour is up to [lag] colours behind, the lag itself rocking slowly from one side to the
        // other, so each new colour comes in from the left on one turn and from the right on another.
        val lag = 0.55f * sin(seconds / 5.3f).toFloat()
        val stops = 6
        val across = Array(stops + 1) { k ->
            val x = k / stops.toFloat()
            (x) to colourAt(hues, phase - lag * (x - 0.5f) * 2f)
        }
        // The layer and the fade run a few pixels past [reach], where the fade is already nothing, so no edge row is left unfaded.
        val bounds = androidx.compose.ui.geometry.Rect(0f, 0f, size.width, reach + 4f)
        drawContext.canvas.saveLayer(bounds, androidx.compose.ui.graphics.Paint())
        drawRect(Brush.horizontalGradient(*across.map { (x, col) -> x to col.copy(alpha = alpha) }.toTypedArray(), startX = 0f, endX = size.width), size = size.copy(height = reach))
        // Patches of the same light, a little ahead in colour, drifting through the wash.
        repeat(spec.lights.coerceIn(0, 6)) { i ->
            val at = position(i, seconds, spec.periodSeconds)
            val center = Offset(size.width * at.x, reach * (0.15f + 0.5f * at.y))
            val radius = size.width * (0.42f + 0.1f * sin(seconds / spec.periodSeconds * 2 * PI.toFloat() + i).toFloat())
            val hue = hueAt(hues, i, seconds, work)
            // Every other patch darkens instead of lighting: Gemini's wash is mottled, not even.
            val tint = if (i % 2 == 0) lerp(hue, Color.White, if (dark) 0.12f else 0.3f) else lerp(hue, c.bg, 0.55f)
            drawRect(
                Brush.radialGradient(0f to tint.copy(alpha = alpha * 0.7f), 0.5f to tint.copy(alpha = alpha * 0.3f), 1f to Color.Transparent, center = center, radius = radius),
                size = size.copy(height = reach),
            )
        }
        // Fade the whole band from full at the top to nothing at [reach], in several steps so there is no visible edge.
        drawRect(
            Brush.verticalGradient(0f to Color.Black, 0.3f to Color.Black.copy(alpha = 0.85f), 0.6f to Color.Black.copy(alpha = 0.4f), 0.82f to Color.Black.copy(alpha = 0.12f), 1f to Color.Transparent, startY = 0f, endY = reach),
            size = size.copy(height = reach + 4f), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
        )
        drawContext.canvas.restore()
        // A low glow behind the floating bar, in the colour the wash is turning to next.
        val haze = (180.dp.toPx() + 140.dp.toPx() * work).coerceAtMost(size.height)
        val glow = colourAt(hues, phase + 1.5f)
        val hazeAlpha = (strength(c) * spec.intensity * (0.32f + 0.4f * work)).coerceIn(0f, 1f)
        drawRect(
            Brush.verticalGradient(0f to Color.Transparent, 0.6f to glow.copy(alpha = hazeAlpha * 0.4f), 1f to glow.copy(alpha = hazeAlpha), startY = size.height - haze, endY = size.height),
            topLeft = Offset(0f, size.height - haze), size = size.copy(height = haze),
        )
    }

    /**
     * Gemini's four-pointed sparkle, a few of them across the top of the page at fixed places, each growing and fading on its own
     * beat as [t] runs 0 to 1. Drawn in the light's own hues made pale, so it belongs to the page it is on.
     */
    fun DrawScope.drawSparkles(c: PbColors, t: Float) {
        val hues = hues(c)
        val spots = listOf(0.18f to 0.10f, 0.78f to 0.07f, 0.52f to 0.17f, 0.30f to 0.25f, 0.88f to 0.21f, 0.66f to 0.30f, 0.10f to 0.33f)
        val band = minOf(size.height, 560.dp.toPx())
        spots.forEachIndexed { i, (x, y) ->
            val start = i * 0.07f
            val local = ((t - start) / 0.55f).coerceIn(0f, 1f)
            if (local <= 0f || local >= 1f) return@forEachIndexed
            val grow = sin(PI * local).toFloat()
            val r = (7.dp.toPx() + (i % 3) * 3.dp.toPx()) * grow
            val center = Offset(size.width * x, band * y - band * 0.06f * local)
            val color = lerp(hues[i % hues.size], Color.White, if (c === InkColors) 0.55f else 0.15f).copy(alpha = grow * 0.9f)
            val star = androidx.compose.ui.graphics.Path().apply {
                moveTo(center.x, center.y - r)
                quadraticTo(center.x, center.y, center.x + r, center.y)
                quadraticTo(center.x, center.y, center.x, center.y + r)
                quadraticTo(center.x, center.y, center.x - r, center.y)
                quadraticTo(center.x, center.y, center.x, center.y - r)
                close()
            }
            drawPath(star, color)
        }
    }

    /** The aurora as it was first drawn, lights only, at strength [energy]: kept for the playground's comparisons. */
    fun DrawScope.drawLights(c: PbColors, energy: Float, seconds: Float, spec: AmbientSpec = AmbientSpec.Default) {
        if (energy > 0f) drawAurora(c, energy, seconds, spec.copy(restEnergy = 0f))
    }
}

/**
 * The shared light behind a page ([Ambient.drawAurora]): always flowing and changing colour, brighter while [working]. Every page reads
 * the one clock, [AmbientTime], so the light does not start again when the page changes.
 */
@Composable
fun Modifier.ambientLight(
    c: PbColors, working: Boolean, spec: AmbientSpec = AmbientSpec.Default, still: Boolean = app.passbook.ui.reducedMotion(),
    /** Changes when a sync has just finished cleanly: the light blooms once and a few sparkles rise and fade. Null for none. */
    finished: Any? = null,
): Modifier {
    val work by animateFloatAsState(if (working) 1f else 0f, tween(spec.fadeMillis, easing = PbMotion.standard), label = "aurora")
    AmbientTime.work.floatValue = work
    // The one moment of delight, as Gemini keeps its sparkle for a welcome: a sync that ended well blooms once, over about a second
    // and a half. Not on the first frame (a page opened after the sync ended does not celebrate it) and not with motion removed.
    val bloom = remember { androidx.compose.animation.core.Animatable(0f) }
    val seen = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(finished) {
        if (seen.floatValue == 0f) { seen.floatValue = 1f; return@LaunchedEffect }
        if (finished == null || still) return@LaunchedEffect
        bloom.snapTo(0f)
        bloom.animateTo(1f, tween(1500, easing = androidx.compose.animation.core.LinearEasing))
        bloom.snapTo(0f)
    }
    LaunchedEffect(still, spec) {
        // With motion removed the light holds still, and so does the accent, at its designed colour.
        if (still) { LiveAccent.step.intValue = -1; return@LaunchedEffect }
        // The frames of an endless animation, so a test (and anything else that waits for the page to settle) knows not to wait for
        // it. The time is taken from the frame clock itself, so every page showing the light at once reads the same moment.
        var last = 0L
        val step = 1_000_000_000L / spec.fps.coerceIn(1, 120)
        while (true) androidx.compose.animation.core.withInfiniteAnimationFrameNanos { now ->
            if (AmbientTime.origin < 0) AmbientTime.origin = now
            if (now - last >= step) {
                last = now
                AmbientTime.seconds.floatValue = (now - AmbientTime.origin) / 1e9f
                LiveAccent.follow(AmbientTime.seconds.floatValue)
            }
        }
    }
    return drawBehind {
        // Held at a fixed moment when motion is off.
        val seconds = if (still) 4f else AmbientTime.seconds.floatValue
        val b = bloom.value
        val lift = if (b > 0f) kotlin.math.sin(PI * b).toFloat() * 0.5f else 0f
        with(Ambient) {
            drawAurora(c, work, seconds, spec.copy(intensity = spec.intensity * (1f + lift)))
            if (b > 0f) drawSparkles(c, b)
        }
    }
}
