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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import app.passbook.ui.LocalPb
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

private const val COINS = 11
private const val ARC_FROM = 205f      // degrees, measured anticlockwise from three o'clock: the left foot of the horseshoe
private const val ARC_SPAN = 230f      // swept clockwise over the top to the right foot
private const val SWEEP_S = 1.5f       // a wave's journey along the arc
private const val CYCLE_S = 3.1f       // a wave and the rest after it

/**
 * A horseshoe of coins. Each coin has a bright face and a dim one and turns over in space to show the other.
 *
 * With a known [progress] the coins turn bright one by one from the left, so the row is the progress bar. Without one, a wave runs
 * along the row turning every coin over, rests, and runs again. When the work is [OpState.Done] every coin is bright and a tick is
 * drawn in the middle; when it has failed or found nothing, every coin lies dim.
 * A hairline inside the row follows the same journey. Decorative: the words beneath carry the meaning.
 */
@Composable
fun CoinArc(state: OpState, progress: Float?, modifier: Modifier = Modifier) {
    val c = LocalPb.current
    val still = reducedMotion()
    val nowState by rememberUpdatedState(state)
    val nowProgress by rememberUpdatedState(progress)
    val turn = remember { FloatArray(COINS) }           // each coin's angle, in half-turns: even shows the bright face
    val clock = remember { floatArrayOf(0f, 0f, 0f) }   // seconds running, hairline length 0..1, tick drawn 0..1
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
        clock[1] = line(0f); clock[2] = if (state == OpState.Done) 1f else 0f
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
            clock[2] += ((if (nowState == OpState.Done) 1f else 0f) - clock[2]) * (1f - exp(-dt * 6f))
            frame = clock[0]
        }
    }

    val bright = c.ink
    val dim = lerp(c.bg, c.ink, 0.26f)
    val rim = lerp(c.bg, c.ink, 0.52f)
    val hair = c.ink.copy(alpha = 0.42f)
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
            if (clock[1] > 0.004f && fade > 0f) drawArc(hair.copy(alpha = hair.alpha * fade), startAngle = 360f - ARC_FROM + 25f, sweepAngle = 360f * clock[1], useCenter = false,
                topLeft = Offset(mid.x - inner, mid.y - inner), size = Size(inner * 2, inner * 2), style = Stroke(1.25.dp.toPx(), cap = StrokeCap.Round))

            if (clock[2] > 0.02f) {
                val tick = Path().apply { moveTo(mid.x - inner * 0.36f, mid.y + inner * 0.02f); lineTo(mid.x - inner * 0.08f, mid.y + inner * 0.30f); lineTo(mid.x + inner * 0.40f, mid.y - inner * 0.28f) }
                val drawn = Path()
                PathMeasure().apply { setPath(tick, false); getSegment(0f, length * clock[2].coerceIn(0f, 1f), drawn, true) }
                drawPath(drawn, bright, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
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
                    val base = if (face >= 0f) bright else dim
                    drawOval(lerp(base, rim, 0.30f * tilt), Offset(at.x - w, at.y - h), Size(w * 2, h * 2))
                }
            }
        }
    }
}

/** How tall the rim's straight band is, as a share of the coin's height: full when the coin is edge-on, nothing when it lies flat. */
private fun faceBand(w: Float, r: Float): Float = (1f - (w / r).coerceIn(0f, 1f)).let { it * it }
