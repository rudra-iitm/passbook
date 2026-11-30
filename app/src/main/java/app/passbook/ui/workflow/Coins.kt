package app.passbook.ui.workflow

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.passbook.ui.LocalPb
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.random.Random
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

private const val NONE = -1
private const val TICK = -2
private const val COINS = 11
private const val ARC_FROM = 205f      // degrees, measured anticlockwise from three o'clock: the left foot of the horseshoe
private const val ARC_SPAN = 230f      // swept clockwise over the top to the right foot
private const val SWEEP_S = 1.5f       // a wave's journey along the arc
private const val CYCLE_S = 3.1f       // a wave and the rest after it
private const val STOPS = 7
private const val FLIGHT_S = 2.4f      // the plane's flight when the service changes


// A paper plane on a 20-unit grid, nose toward +x.
private val planeLeft = Path().apply { moveTo(15f, 0f); lineTo(-11f, -11f); lineTo(-5f, -1.6f); close() }
private val planeRight = Path().apply { moveTo(15f, 0f); lineTo(-11f, 11f); lineTo(-5f, 1.6f); close() }
private val planeKeel = Path().apply { moveTo(15f, 0f); lineTo(-5f, -1.6f); lineTo(-10f, 0f); lineTo(-5f, 1.6f); close() }

/**
 * A coin's colour: the row wears the colours of the mark on the middle coin, laid out along the row the way they sit in the mark.
 * Gmail's M runs blue, red, yellow, green; Drive's triangle green, yellow, blue; Gemini and Passbook shade from one end to the other.
 */
private fun coinColour(face: Int, i: Int, state: OpState, ink: Color, gain: Color): Color {
    if (state == OpState.Failed || state == OpState.Empty) return lerp(Color.Black, ink, 0.45f)
    val f = i / (COINS - 1f)
    fun shade(a: Color, b: Color, c3: Color): Color { val stops = listOf(a, b, c3); val x = f * (stops.size - 1); val n = x.toInt().coerceAtMost(stops.size - 2); return lerp(stops[n], stops[n + 1], x - n) }
    // The mark's hues at the depth of the page's own background washes: rich and a little dark, neither neon nor pastel.
    return lerp(when (face) {
        Mark.Gmail.ordinal -> when { i <= 2 -> Color(0xFF4285F4); i <= 6 -> Color(0xFFEA4335); i <= 7 -> Color(0xFFFBBC04); else -> Color(0xFF34A853) }
        Mark.Drive.ordinal -> when { i <= 3 -> Color(0xFF0F9D58); i <= 6 -> Color(0xFFFBBC04); else -> Color(0xFF4285F4) }
        Mark.Gemini.ordinal -> shade(Color(0xFF9D68DC), Color(0xFF4285F4), Color(0xFFAD83CD))
        Mark.Book.ordinal -> shade(Color(0xFF5750E6), Color(0xFF8C8AF5), Color(0xFFA9B2FF))
        TICK -> gain
        else -> ink
    }, Color(0xFF14141C), if (face == NONE || face == Mark.Files.ordinal) 0f else 0.34f)
}

/**
 * A horseshoe of coins. Each coin has a bright face and a dim one and turns over in space to show the other.
 *
 * With a known [progress] the coins turn bright one by one from the left, so the row is the progress bar. Without one, a wave runs
 * along the row turning every coin over, rests, and runs again. When the work is [OpState.Done] every coin is bright and a tick is
 * turns up on the middle coin; when it has failed or found nothing, every coin lies dim.
 * The middle coin carries the mark of whichever service the step is using, and turns over to change it.
 * A hairline inside the row follows the same journey. Decorative: the words beneath carry the meaning.
 */
@Composable
fun CoinArc(state: OpState, progress: Float?, modifier: Modifier = Modifier, mark: Mark? = null, hue: Color? = null, width: Dp = 236.dp) {
    val c = LocalPb.current
    val still = reducedMotion()
    val nowState by rememberUpdatedState(state)
    val nowProgress by rememberUpdatedState(progress)
    // What the middle coin should carry: a service's mark, the tick once everything is done, or nothing.
    val nowFace by rememberUpdatedState(if (state == OpState.Done && mark == null) TICK else mark?.ordinal ?: NONE)
    val centre = remember { intArrayOf(NONE, NONE) }      // the face showing, and the face being turned to
    val route = remember { FloatArray(STOPS * 2) }        // the plane's waypoints for this flight, in row-radii from the middle
    val flip = remember { floatArrayOf(0f) }              // 0 at rest, rising to 1 as the middle coin turns over
    val tint = remember { FloatArray(COINS * 3) { 1f } }   // each coin's colour as it is now, red green blue
    val turn = remember { FloatArray(COINS) }           // each coin's angle, in half-turns: even shows the bright face
    val clock = remember { floatArrayOf(0f, 0f) }       // seconds running, hairline length 0..1
    var frame by remember { mutableFloatStateOf(0f) }

    fun wanted(i: Int, t: Float): Boolean = when (nowState) {
        OpState.Done -> true
        OpState.Failed, OpState.Empty -> false
        OpState.Running -> nowProgress?.let { i < (it.coerceIn(0f, 1f) * COINS + 0.5f).toInt() } ?: run {
            val cycle = (t / CYCLE_S).toInt()
            val head = ((t - cycle * CYCLE_S) / SWEEP_S) * (COINS + 1) - 1f
            ((cycle + if (head >= i) 1 else 0) % 2) == 0
        }
    }
    fun line(t: Float): Float = when (nowState) {
        OpState.Done -> 1f
        OpState.Failed, OpState.Empty -> 0f
        OpState.Running -> nowProgress?.coerceIn(0f, 1f) ?: ((t % CYCLE_S) / SWEEP_S).coerceIn(0f, 1f)
    }

    val inkNow by rememberUpdatedState(c.ink)
    val gainNow by rememberUpdatedState(c.gain)
    if (still) {
        for (i in 0 until COINS) coinColour(nowFace, i, state, c.ink, c.gain).let { tint[i * 3] = it.red; tint[i * 3 + 1] = it.green; tint[i * 3 + 2] = it.blue }
        for (i in 0 until COINS) turn[i] = if (wanted(i, 0f)) 0f else 1f
        clock[1] = line(0f); centre[0] = nowFace; centre[1] = nowFace; flip[0] = 0f
    } else LaunchedEffect(Unit) {
        var last = withFrameNanos { it }
        while (true) withFrameNanos { now ->
            val dt = ((now - last) / 1e9f).coerceAtMost(0.05f); last = now
            clock[0] += dt
            val ease = 1f - exp(-dt * 8.5f)
            for (i in 0 until COINS) {
                // The nearest resting angle with the wanted face up, never turning back through a face already shown.
                var k = ceil(turn[i] - 0.5f).toInt()
                if ((k % 2 == 0) != wanted(i, clock[0])) k += 1
                turn[i] += (k - turn[i]) * ease
            }
            clock[1] += (line(clock[0]) - clock[1]) * (1f - exp(-dt * 10f))
            for (i in 0 until COINS) coinColour(centre[0], i, nowState, inkNow, gainNow).let {
                val e2 = 1f - exp(-dt * 5f)
                tint[i * 3] += (it.red - tint[i * 3]) * e2; tint[i * 3 + 1] += (it.green - tint[i * 3 + 1]) * e2; tint[i * 3 + 2] += (it.blue - tint[i * 3 + 2]) * e2
            }
            // The middle coin: when its face is out of date it turns over once, changing face as it passes edge-on.
            if (flip[0] == 0f && centre[0] != nowFace) { centre[1] = nowFace; flip[0] = 0.0001f; newRoute(route) }
            if (flip[0] > 0f) {
                flip[0] += dt / FLIGHT_S
                if (flip[0] >= 0.5f) centre[0] = centre[1]
                if (flip[0] >= 1f) flip[0] = 0f
            }
            frame = clock[0]
        }
    }

    val paper = c.ink
    val paperRim = lerp(c.bg, c.ink, 0.52f)
    // The middle coin is white in both themes, because every service's mark is drawn to sit on white; on a light page a darker rim sets it off.
    val disc = Color.White
    val discRim = Color(0xFF9A9AA6)
    val markInk = Color(0xFF14141C)
    val hair = c.ink.copy(alpha = 0.35f)
    Box(modifier.fillMaxWidth().clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(width = width, height = width * (176f / 236f))) {
            frame                                        // read, so each new frame redraws
            val r = size.width * 0.068f                  // a coin
            val ring = size.width / 2f - r - 2f          // the row's radius
            val mid = Offset(size.width / 2f, r + ring + 2f)

            // The hairline, resting inside the row. Its fade at the end of a wave lets the next one start clean.
            val resting = nowState == OpState.Running && nowProgress == null
            val fade = if (resting) (1f - ((clock[0] % CYCLE_S) - SWEEP_S - 0.5f) / 0.6f).coerceIn(0f, 1f) else 1f
            val inner = ring * 0.56f
            if (clock[1] > 0.004f && fade > 0f && flip[0] == 0f) drawArc(hair.copy(alpha = hair.alpha * fade), startAngle = 360f - ARC_FROM + 25f, sweepAngle = 360f * clock[1], useCenter = false,
                topLeft = Offset(mid.x - inner, mid.y - inner), size = Size(inner * 2, inner * 2), style = Stroke(1.25.dp.toPx(), cap = StrokeCap.Round))

            // A change of service is a short flight: a paper plane takes off beside the middle coin, flies one lap inside the row
            // drawing its trail, and the coin turns over to the new mark as the plane goes past the far side.
            val lap = flip[0]
            if (centre[0] != NONE) {
                val u = ((lap - 0.38f) / 0.24f).coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
                val phi = u * PI.toFloat()
                val tilt = sin(phi)
                val big = ring * 0.37f * (1f + 0.12f * tilt)
                val w = big * abs(cos(phi))
                val thick = big * 0.16f * tilt
                val quiet = nowState == OpState.Failed || nowState == OpState.Empty
                if (thick > 0.3f) {
                    drawOval(discRim, Offset(mid.x - w + thick, mid.y - big), Size(w * 2, big * 2))
                    drawRect(discRim, Offset(mid.x, mid.y - big * faceBand(w, big)), Size(thick, big * 2 * faceBand(w, big)))
                }
                drawOval(lerp(if (quiet) discRim else disc, discRim, 0.30f * tilt), Offset(mid.x - w, mid.y - big), Size(w * 2, big * 2))
                if (c.bg.luminance() > 0.5f) drawOval(discRim.copy(alpha = 0.55f), Offset(mid.x - w, mid.y - big), Size(w * 2, big * 2), style = Stroke(1.dp.toPx()))
                val art = big * 1.06f
                val shown = if (lap in 0.0001f..0.5f) centre[0] else if (lap > 0.5f) centre[1] else centre[0]
                withTransform({ scale(w / big, 1f, mid); translate(mid.x - art / 2f, mid.y - art / 2f) }) {
                    if (shown == TICK) drawPath(Path().apply { moveTo(art * 0.24f, art * 0.52f); lineTo(art * 0.43f, art * 0.70f); lineTo(art * 0.78f, art * 0.32f) }, markInk, style = Stroke(art * 0.10f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    else if (shown != NONE) drawMarkAt(Mark.entries[shown], art, markInk)
                }
            }
            if (lap > 0f) {
                val e = lap * lap * (3f - 2f * lap)
                val show = (lap / 0.14f).coerceAtMost(1f) * ((1f - lap) / 0.14f).coerceAtMost(1f)
                fun at(u: Float) = along(route, u).let { Offset(mid.x + it.x * ring, mid.y + it.y * ring) }
                // The trail: dashes along the stretch just flown, fading toward the tail.
                val back = 0.34f
                for (n in 0 until 34) if (n % 2 == 0) {
                    val u0 = e - back + back * n / 34f; val u1 = e - back + back * (n + 1) / 34f
                    if (u1 > 0f) drawLine(paper.copy(alpha = show * 0.75f * (n + 1) / 34f), at(u0.coerceAtLeast(0f)), at(u1), strokeWidth = 1.6.dp.toPx(), cap = StrokeCap.Round)
                }
                val p = at(e)
                val ahead = at((e + 0.01f).coerceAtMost(1f)).let { if (it == p) p + (p - at(e - 0.01f)) else it }
                val heading = atan2(ahead.y - p.y, ahead.x - p.x) * 180f / PI.toFloat()
                val k = r * 0.135f * (0.5f + 0.5f * show)
                withTransform({ translate(p.x, p.y); rotate(heading, Offset.Zero); scale(k, k, Offset.Zero) }) {
                    drawPath(planeLeft, paper.copy(alpha = show))
                    drawPath(planeRight, lerp(paper, paperRim, 0.45f).copy(alpha = show))
                    drawPath(planeKeel, paperRim.copy(alpha = show))
                }
            }

            for (i in 0 until COINS) {
                val deg = ARC_FROM - ARC_SPAN * i / (COINS - 1)
                val a = deg * PI.toFloat() / 180f
                val at = Offset(mid.x + ring * cos(a), mid.y - ring * sin(a))
                val phi = turn[i] * PI.toFloat()
                val bright = Color(tint[i * 3].coerceIn(0f, 1f), tint[i * 3 + 1].coerceIn(0f, 1f), tint[i * 3 + 2].coerceIn(0f, 1f))
                val dim = lerp(c.bg, bright, 0.24f)
                val rim = lerp(c.bg, bright, 0.5f)
                val face = cos(phi)                       // 1 bright face on, -1 dim face on, 0 edge on
                val tilt = abs(sin(phi))
                val lift = 1f + 0.10f * tilt              // a coin in mid-turn comes a little toward you
                val w = r * abs(face) * lift
                val h = r * lift
                val thick = r * 0.30f * tilt
                val side = if (sin(phi) >= 0f) 1f else -1f
                // The coin turns over along the row, so it narrows along the row's direction at that point.
                rotate(-deg + 90f, at) {
                    if (thick > 0.3f) {
                        drawOval(rim, Offset(at.x - w + thick * side, at.y - h), Size(w * 2, h * 2))
                        drawRect(rim, Offset(at.x + minOf(0f, thick * side), at.y - h * faceBand(w, r)), Size(thick, h * 2 * faceBand(w, r)))
                    }
                    val base = lerp(if (face >= 0f) bright else dim, rim, 0.30f * tilt)
                    // Lit like the page's backdrop: the colour glows at the coin's crown and sinks toward its foot.
                    drawOval(Brush.linearGradient(listOf(lerp(base, Color.White, if (face >= 0f) 0.22f else 0.04f), base, lerp(base, Color.Black, 0.30f)), Offset(at.x - w * 0.6f, at.y - h), Offset(at.x + w * 0.6f, at.y + h)), Offset(at.x - w, at.y - h), Size(w * 2, h * 2))
                }
            }
        }
    }
}

/** How tall the rim's straight band is, as a share of the coin's height: full when the coin is edge-on, nothing when it lies flat. */
private fun faceBand(w: Float, r: Float): Float = (1f - (w / r).coerceIn(0f, 1f)).let { it * it }

/**
 * A fresh flight path, the way a thrown paper plane flies: a long sweep in from one side, one loop, and a sweep out the other.
 * Which side it comes from, how high, where the loop sits, how wide it is and whether it turns over or under are all drawn at
 * random, so every flight is different but each one is a clean line.
 */
private fun newRoute(route: FloatArray) {
    val go = if (Random.nextBoolean()) 1f else -1f                 // left to right, or right to left
    val up = if (Random.nextFloat() < 0.7f) -1f else 1f            // loops over the top, sometimes under
    val lx = -0.45f + Random.nextFloat() * 0.9f
    val ly = -0.55f + Random.nextFloat() * 0.75f
    val rad = 0.34f + Random.nextFloat() * 0.22f
    fun put(n: Int, x: Float, y: Float) { route[n * 2] = x; route[n * 2 + 1] = y }
    put(0, -1.9f * go, -0.9f + Random.nextFloat() * 1.5f)
    put(1, lx - go * rad * 0.2f, ly - up * rad)                    // into the loop at its near edge
    put(2, lx + go * rad, ly)
    put(3, lx, ly + up * rad)
    put(4, lx - go * rad, ly)
    put(5, lx + go * rad * 0.2f, ly - up * rad)                    // and out where it came in
    put(6, 1.9f * go, -0.9f + Random.nextFloat() * 1.5f)
}

/** The point [u] of the way along a smooth curve through the route's waypoints (Catmull-Rom). */
private fun along(route: FloatArray, u: Float): Offset {
    val x = u.coerceIn(0f, 1f) * (STOPS - 1)
    val i = x.toInt().coerceAtMost(STOPS - 2)
    val t = x - i
    fun pt(n: Int) = n.coerceIn(0, STOPS - 1).let { Offset(route[it * 2], route[it * 2 + 1]) }
    val p0 = pt(i - 1); val p1 = pt(i); val p2 = pt(i + 1); val p3 = pt(i + 2)
    fun mix(a: Float, b: Float, c2: Float, d: Float) = 0.5f * (2f * b + (c2 - a) * t + (2f * a - 5f * b + 4f * c2 - d) * t * t + (3f * b - a - 3f * c2 + d) * t * t * t)
    return Offset(mix(p0.x, p1.x, p2.x, p3.x), mix(p0.y, p1.y, p2.y, p3.y))
}
