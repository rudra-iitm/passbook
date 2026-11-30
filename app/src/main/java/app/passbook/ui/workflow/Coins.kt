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
import androidx.compose.ui.semantics.clearAndSetSemantics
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
private const val FLIGHT_S = 1.5f      // the plane's flight when the service changes

private val GOLD = Color(0xFFF2B84B)

// A paper plane on a 20-unit grid, nose toward +x.
private val planeBody = Path().apply { moveTo(12f, 0f); lineTo(-10f, -9f); lineTo(-5f, 0f); lineTo(-10f, 9f); close() }
private val planeFold = Path().apply { moveTo(12f, 0f); lineTo(-5f, 0f); lineTo(-10f, 9f); close() }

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
fun CoinArc(state: OpState, progress: Float?, modifier: Modifier = Modifier, mark: Mark? = null, hue: Color? = null) {
    val c = LocalPb.current
    val still = reducedMotion()
    val nowState by rememberUpdatedState(state)
    val nowProgress by rememberUpdatedState(progress)
    // What the middle coin should carry: a service's mark, the tick once everything is done, or nothing.
    val nowFace by rememberUpdatedState(if (state == OpState.Done && mark == null) TICK else mark?.ordinal ?: NONE)
    val centre = remember { intArrayOf(NONE, NONE) }      // the face showing, and the face being turned to
    val route = remember { FloatArray(10) }               // the plane's five waypoints for this flight, in row-radii from the middle
    val flip = remember { floatArrayOf(0f) }              // 0 at rest, rising to 1 as the middle coin turns over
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

    if (still) {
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

    // Coins are gold whatever the step; one that has failed or found nothing lies dull.
    val tone by animateColorAsState(if (state == OpState.Failed || state == OpState.Empty) lerp(c.bg, c.ink, 0.45f) else GOLD, tween(if (still) 0 else 520), label = "coin-hue")
    val bright = tone
    val dim = lerp(c.bg, tone, 0.20f)
    val rim = lerp(c.bg, tone, 0.50f)
    val paper = c.ink
    val paperRim = lerp(c.bg, c.ink, 0.52f)
    val hair = GOLD.copy(alpha = 0.5f)
    Box(modifier.fillMaxWidth().clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(width = 236.dp, height = 176.dp)) {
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
                val u = ((lap - 0.28f) / 0.44f).coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
                val phi = u * PI.toFloat()
                val tilt = sin(phi)
                val big = ring * 0.37f * (1f + 0.12f * tilt)
                val w = big * abs(cos(phi))
                val thick = big * 0.16f * tilt
                val quiet = nowState == OpState.Failed || nowState == OpState.Empty
                if (thick > 0.3f) {
                    drawOval(paperRim, Offset(mid.x - w + thick, mid.y - big), Size(w * 2, big * 2))
                    drawRect(paperRim, Offset(mid.x, mid.y - big * faceBand(w, big)), Size(thick, big * 2 * faceBand(w, big)))
                }
                drawOval(lerp(if (quiet) paperRim else paper, paperRim, 0.30f * tilt), Offset(mid.x - w, mid.y - big), Size(w * 2, big * 2))
                val art = big * 1.06f
                val shown = if (lap in 0.0001f..0.5f) centre[0] else if (lap > 0.5f) centre[1] else centre[0]
                withTransform({ scale(w / big, 1f, mid); translate(mid.x - art / 2f, mid.y - art / 2f) }) {
                    if (shown == TICK) drawPath(Path().apply { moveTo(art * 0.24f, art * 0.52f); lineTo(art * 0.43f, art * 0.70f); lineTo(art * 0.78f, art * 0.32f) }, c.bg, style = Stroke(art * 0.10f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    else if (shown != NONE) drawMarkAt(Mark.entries[shown], art, c.bg)
                }
            }
            if (lap > 0f) {
                val e = lap * lap * (3f - 2f * lap)
                val show = (lap / 0.14f).coerceAtMost(1f) * ((1f - lap) / 0.14f).coerceAtMost(1f)
                fun at(u: Float) = along(route, u).let { Offset(mid.x + it.x * ring, mid.y + it.y * ring) }
                // The trail: the stretch just flown, fading toward its tail.
                var from = at((e - 0.20f).coerceAtLeast(0f))
                for (n in 1..12) {
                    val to = at((e - 0.20f + 0.20f * n / 12f).coerceAtLeast(0f))
                    drawLine(GOLD.copy(alpha = show * 0.9f * n / 12f), from, to, strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
                    from = to
                }
                val p = at(e)
                val ahead = at((e + 0.01f).coerceAtMost(1f)).let { if (it == p) p + (p - at(e - 0.01f)) else it }
                val heading = atan2(ahead.y - p.y, ahead.x - p.x) * 180f / PI.toFloat()
                val k = r * 0.105f * (0.6f + 0.4f * show)
                withTransform({ translate(p.x, p.y); rotate(heading, Offset.Zero); scale(k, k, Offset.Zero) }) {
                    drawPath(planeBody, paper.copy(alpha = show))
                    drawPath(planeFold, paperRim.copy(alpha = show))
                }
            }

            for (i in 0 until COINS) {
                val deg = ARC_FROM - ARC_SPAN * i / (COINS - 1)
                val a = deg * PI.toFloat() / 180f
                val at = Offset(mid.x + ring * cos(a), mid.y - ring * sin(a))
                val phi = turn[i] * PI.toFloat()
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
                    // Lit from the upper left: a paler crown and a deeper foot, then a struck ring just inside the edge.
                    drawOval(Brush.linearGradient(listOf(lerp(base, Color.White, if (face >= 0f) 0.42f else 0.10f), base, lerp(base, Color.Black, 0.22f)), Offset(at.x - w, at.y - h), Offset(at.x + w, at.y + h)), Offset(at.x - w, at.y - h), Size(w * 2, h * 2))
                    drawOval(lerp(base, Color.Black, if (face >= 0f) 0.22f else 0.30f), Offset(at.x - w * 0.70f, at.y - h * 0.70f), Size(w * 1.40f, h * 1.40f), style = Stroke(1.dp.toPx()))
                }
            }
        }
    }
}

/** How tall the rim's straight band is, as a share of the coin's height: full when the coin is edge-on, nothing when it lies flat. */
private fun faceBand(w: Float, r: Float): Float = (1f - (w / r).coerceIn(0f, 1f)).let { it * it }

/**
 * A fresh flight path: in from outside the row, two or three turns around the middle, and out again somewhere else.
 * Angles and distances are drawn at random, so no two swaps fly the same way.
 */
private fun newRoute(route: FloatArray) {
    val way = if (Random.nextBoolean()) 1f else -1f
    var a = Random.nextFloat() * 2f * PI.toFloat()
    for (n in 0 until 5) {
        val far = if (n == 0 || n == 4) 1.45f else 0.42f + Random.nextFloat() * 0.38f
        route[n * 2] = far * cos(a); route[n * 2 + 1] = far * sin(a) * (if (n == 0 || n == 4) 0.8f else 1f)
        a += way * (1.1f + Random.nextFloat() * 1.3f)
    }
}

/** The point [u] of the way along a smooth curve through the route's waypoints (Catmull-Rom). */
private fun along(route: FloatArray, u: Float): Offset {
    val x = u.coerceIn(0f, 1f) * 4f
    val i = x.toInt().coerceAtMost(3)
    val t = x - i
    fun pt(n: Int) = n.coerceIn(0, 4).let { Offset(route[it * 2], route[it * 2 + 1]) }
    val p0 = pt(i - 1); val p1 = pt(i); val p2 = pt(i + 1); val p3 = pt(i + 2)
    fun mix(a: Float, b: Float, c2: Float, d: Float) = 0.5f * (2f * b + (c2 - a) * t + (2f * a - 5f * b + 4f * c2 - d) * t * t + (3f * b - a - 3f * c2 + d) * t * t * t)
    return Offset(mix(p0.x, p1.x, p2.x, p3.x), mix(p0.y, p1.y, p2.y, p3.y))
}
