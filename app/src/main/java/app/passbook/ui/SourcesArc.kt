package app.passbook.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import app.passbook.ui.workflow.Mark
import app.passbook.ui.workflow.drawMarkAt
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

// The horseshoe, as the workflow coins draw it: twelve coins from the left foot, over the top, to the right foot, around a white coin
// carrying the service's mark. Sizes are those of the 236dp workflow row.
private const val ARC_FROM = 205f
private const val ARC_SPAN = 230f
private val ARC_W = 236.dp
private val FULL_H = 176.dp
private val COIN = 34.dp           // a coin, 0.068 of the row's width each side of its centre
private val RING = 100.dp          // the row's radius
private val MIDDLE = 74.dp         // the middle coin at full size
private val COMPACT = 56.dp        // the middle coin alone, when idle
private val COMPACT_H = 64.dp

/** Where the finishing coins go: the tiles' figures, in root pixels, and the row's own origin. Written on layout, read while falling. */
internal class FallTargets {
    val x = FloatArray(3) { Float.NaN }
    val y = FloatArray(3) { Float.NaN }
    var originX = 0f
    var originY = 0f
}

/**
 * A run's end, as the row plays it. [tileOf] gives each coin the tile it falls into (-1: it stays). [fall] runs 0 to 1 while the
 * coins are in the air.
 */
internal class Finish(val tileOf: IntArray, val fall: Animatable<Float, *>)

enum class ArcBadge { None, Tick, Attention }

/** A soft spring for the whole row opening and closing: the same family as [PbMotion.spatial], slower, for a larger move. */
internal fun <T> arcSpring() = spring<T>(dampingRatio = 0.82f, stiffness = 320f)

/**
 * The row of coins at the top of Sources. [open] is 0 for the compact mark (the middle coin alone, 56dp) and 1 for the full arc; it
 * is read during layout, so the row opens and closes without the page recomposing. Each coin turns over on a spring to light; the
 * banks found in the mail sit on the coins in [banks] order. TalkBack hears the row as one sentence, [spoken].
 */
@Composable
internal fun SourcesArc(
    mode: SyncCoins.Mode, coins: SyncCoins.Coins, stage: Int?, mark: Mark, badge: ArcBadge, banks: List<String>, spoken: String,
    open: () -> Float, zoom: () -> Float, finish: Finish?, targets: FallTargets, sweepKey: Int, modifier: Modifier = Modifier,
) {
    val c = LocalPb.current
    val still = reducedMotion()
    val density = androidx.compose.ui.platform.LocalDensity.current
    val n = SyncCoins.COINS
    val per = SyncCoins.PER_STAGE

    // Each coin's angle in radians: 0 shows the bright face, PI the dim one. A coin lights by turning over on a spatial spring; several
    // lighting at once go one after another.
    val turns = remember { List(n) { Animatable(if (it < coins.lit || coins.failed == it) 0f else PI.toFloat()) } }
    LaunchedEffect(coins.lit, coins.failed, still) {
        // Closed up, the coins are out of sight: they take their new faces at once, so the row opens already showing the truth.
        val hidden = open() < 0.12f
        var queued = 0
        for (i in 0 until n) {
            val want = if (i < coins.lit || coins.failed == i) 0f else PI.toFloat()
            val t = turns[i]
            if (t.targetValue == want && !t.isRunning && t.value == want) continue
            if (still || hidden) { t.snapTo(want); continue }
            // Coins lighting together go one after another, left to right; going dark (a new run) they turn together.
            val delayMs = if (want == 0f) queued++ * 70L else 0L
            launch { kotlinx.coroutines.delay(delayMs); t.animateTo(want, PbMotion.spatial()) }
        }
    }

    // One soft light along the row each time a part of the run is finished.
    val sweep = remember { Animatable(1f) }
    LaunchedEffect(sweepKey) {
        if (sweepKey == 0 || still) return@LaunchedEffect
        sweep.snapTo(0f)
        sweep.animateTo(1f, spring(dampingRatio = 1f, stiffness = Spring.StiffnessVeryLow))
    }

    // The coin waiting on work of unknown size breathes; the ring it sends out travels away from it.
    val pulse: State<Float> = if (coins.pulse != null && !still) rememberInfiniteTransition(label = "pulse")
        .animateFloat(0f, 1f, infiniteRepeatable(tween(1500, easing = PbMotion.standard), RepeatMode.Restart), label = "pulse-t")
    else remember { mutableStateOf(0.35f) }

    // The middle coin turns over to change its mark, flipping at the edge-on moment.
    var shown by remember { mutableStateOf(mark) }
    val midTurn = remember { Animatable(0f) }
    LaunchedEffect(mark, still) {
        if (mark == shown) return@LaunchedEffect
        if (still) { shown = mark; return@LaunchedEffect }
        midTurn.animateTo(PI.toFloat() / 2f, PbMotion.spatialFast())
        shown = mark
        midTurn.snapTo(-PI.toFloat() / 2f)
        midTurn.animateTo(0f, PbMotion.spatial())
    }

    // Colours, worked out once per theme: a hue for each part of the run, from the app's own data hues, and the dim face from the
    // Sources tone.
    val hues = PbData.hues(c)
    val stageHue = remember(c) { listOf(hues[3], hues[7], hues[0], hues[4]) }
    val dim = remember(c) { lerp(c.toneSources, c.ink, if (c.bg.luminance() > 0.5f) 0.10f else 0.16f) }
    val dimRim = remember(c) { lerp(dim, c.bg, 0.35f) }
    val off = mode == SyncCoins.Mode.Off
    val coinPx = with(density) { COIN.toPx() }
    // Light from the crown of each coin, dark at its foot: one brush for every coin, made once.
    val shade = remember(coinPx) { Brush.verticalGradient(0f to Color.White.copy(alpha = 0.24f), 0.45f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.28f), startY = 0f, endY = coinPx) }
    val dimShade = remember(coinPx) { Brush.verticalGradient(0f to Color.White.copy(alpha = 0.05f), 1f to Color.Black.copy(alpha = 0.18f), startY = 0f, endY = coinPx) }
    val stale = c.stale
    val bg = c.bg
    val gain = c.gain
    val failedNow by rememberUpdatedState(coins.failed)
    val pulseAt by rememberUpdatedState(coins.pulse)
    val partialNow by rememberUpdatedState(coins.partial)
    val litCount by rememberUpdatedState(coins.lit)
    val modeNow by rememberUpdatedState(mode)
    // Banks already known when the page opens are simply there; only banks found while it is open land.
    val firstBanks = remember { banks.toSet() }

    Layout(
        content = {
            for (i in 0 until n) {
                val hue = stageHue[i / per]
                Box(
                    Modifier.size(COIN).drawBehind {
                        val phi = turns[i].value
                        val face = cos(phi)
                        val r = size.minDimension / 2f
                        val failed = failedNow == i
                        val bright = face >= 0f
                        // The coin's edge, seen as it turns: a sliver of rim beside the face, on the side turning toward you.
                        val tilt = sin(phi)
                        val edge = (r * 0.28f * tilt) / maxOf(abs(face), 0.2f)
                        if (abs(tilt) > 0.05f) drawCircle(if (bright || failed) lerp(hue, Color.Black, 0.35f) else dimRim, r, center.copy(x = center.x + edge))
                        var base = when {
                            failed -> stale
                            bright && !off -> hue
                            else -> dim
                        }
                        // The next coin of counted work glows toward its colour as the work toward it gets done.
                        if (!bright && !failed && i == litCount && partialNow > 0f) base = lerp(dim, hue, 0.12f + 0.38f * partialNow)
                        if (!failed && pulseAt == i) {
                            val t = pulse.value
                            val breath = sin(t * PI.toFloat())
                            base = lerp(dim, hue, 0.18f + 0.32f * breath)
                            // The ring it sends out, fading as it travels.
                            if (!still) drawCircle(hue.copy(alpha = 0.55f * (1f - t)), r * (1f + 0.7f * t), center, style = Stroke(1.5.dp.toPx()))
                            else drawCircle(hue.copy(alpha = 0.45f), r * 1.25f, center, style = Stroke(1.5.dp.toPx()))
                        }
                        drawCircle(base, r, center)
                        drawCircle(if (bright && !off || failed) shade else dimShade, r, center)
                        if (failed) {
                            // An exclamation mark, in the page's ground colour.
                            val w = r * 0.20f
                            drawLine(bg, Offset(center.x, center.y - r * 0.48f), Offset(center.x, center.y + r * 0.10f), w, StrokeCap.Round)
                            drawCircle(bg, w * 0.62f, Offset(center.x, center.y + r * 0.42f))
                        }
                        // The light passing along the row once a part finishes.
                        val s = sweep.value
                        if (s < 1f && bright && !failed) {
                            val d = s * (n + 4) - 2f - i
                            val g = exp(-d * d / 1.6f)
                            if (g > 0.02f) drawCircle(Color.White.copy(alpha = 0.42f * g), r, center)
                        }
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    val bank = banks.getOrNull(i)
                    // The coin where a run stopped shows its "!" rather than a bank.
                    if (bank != null && !off && coins.failed != i) BankOnCoin(bank, bank in firstBanks, { cos(turns[i].value) >= 0f || failedNow == i }, still)
                }
            }
            // The middle coin: white in both themes, since every mark is drawn to sit on white.
            Box(Modifier.size(MIDDLE).drawBehind {
                val r = size.minDimension / 2f
                val lightPage = bg.luminance() > 0.5f
                drawCircle(if (modeNow == SyncCoins.Mode.Off) lerp(Color.White, bg, 0.55f) else Color.White, r, center)
                if (lightPage) drawCircle(Color(0xFF9A9AA6).copy(alpha = 0.55f), r, center, style = Stroke(1.dp.toPx()))
                val art = r * 1.06f
                withTransform({ translate(center.x - art / 2f, center.y - art / 2f) }) {
                    drawMarkAt(shown, art, Color(0xFF14141C))
                }
                if (modeNow == SyncCoins.Mode.Off) drawCircle(bg.copy(alpha = 0.45f), r, center)
            })
            // Its badge: a tick when everything is up to date, the amber ring when something needs you. Drawn at the compact size.
            Box(Modifier.size(20.dp).drawBehind {
                val r = size.minDimension / 2f
                when (badge) {
                    ArcBadge.None -> {}
                    ArcBadge.Tick -> {
                        drawCircle(bg, r, center); drawCircle(gain, r - 1.5.dp.toPx(), center)
                        val k = r * 0.5f; val w = 2.dp.toPx()
                        drawLine(bg, Offset(center.x - k * 0.75f, center.y + k * 0.02f), Offset(center.x - k * 0.18f, center.y + k * 0.55f), w, StrokeCap.Round)
                        drawLine(bg, Offset(center.x - k * 0.18f, center.y + k * 0.55f), Offset(center.x + k * 0.80f, center.y - k * 0.50f), w, StrokeCap.Round)
                    }
                    ArcBadge.Attention -> {
                        drawCircle(bg, r, center); drawCircle(stale, r - 1.5.dp.toPx(), center)
                        val w = 2.dp.toPx()
                        drawLine(bg, Offset(center.x, center.y - r * 0.45f), Offset(center.x, center.y + r * 0.08f), w, StrokeCap.Round)
                        drawCircle(bg, w * 0.6f, Offset(center.x, center.y + r * 0.42f))
                    }
                }
            })
        },
        modifier = modifier
            .clearAndSetSemantics { contentDescription = spoken }
            .onGloballyPositioned { val p = it.positionInRoot(); targets.originX = p.x; targets.originY = p.y },
    ) { measurables, constraints ->
        val loose = Constraints()
        val placeables = measurables.map { it.measure(loose) }
        val o = open().coerceIn(0f, 1.06f)
        val oc = o.coerceIn(0f, 1f)
        val z = zoom()
        val w = ARC_W.roundToPx().coerceAtMost(constraints.maxWidth)
        val compactH = COMPACT_H.toPx()
        val h = (compactH + (FULL_H.toPx() * z - compactH) * oc).toInt()
        layout(w, h) {
            val coin = COIN.toPx()
            val ring = RING.toPx() * o * z
            // At full size the arc's centre sits low in its box; compact, the middle coin is centred in its smaller one.
            val cx = w / 2f
            val cy = compactH / 2f + ((coin / 2f + RING.toPx() + 2.dp.toPx()) * z - compactH / 2f) * oc
            val fall = finish?.fall?.value ?: 0f
            for (i in 0 until n) {
                // Coins wind out from the left foot one by one as the row opens, each to its own place.
                val own = ((o - i * 0.35f / n) / 0.65f).coerceIn(0f, 1.06f)
                val deg = ARC_FROM - ARC_SPAN * (i / (n - 1f)) * own.coerceAtMost(1f)
                val a = deg * PI.toFloat() / 180f
                var x = cx + ring * cos(a)
                var y = cy - ring * sin(a)
                var scale = own.coerceAtMost(1f) * z
                var alpha = (own * 2.5f).coerceIn(0f, 1f)
                val tile = finish?.tileOf?.getOrNull(i) ?: -1
                if (tile >= 0 && !targets.x[tile].isNaN() && fall > 0f) {
                    // Released, a coin hops a little and drops into its tile's figure, shrinking as it lands.
                    val delay = 0.22f * (i % 4) / 3f + 0.06f * (i / 4)
                    val q = ((fall - delay) / (1f - 0.34f)).coerceIn(0f, 1f)
                    val tx = targets.x[tile] - targets.originX
                    val ty = targets.y[tile] - targets.originY
                    val ex = q * q * (3f - 2f * q)
                    x += (tx - x) * ex
                    y += (ty - y) * q * q - 28.dp.toPx() * 4f * q * (1f - q)
                    scale *= 1f - 0.45f * q
                    alpha *= if (q > 0.82f) (1f - q) / 0.18f else 1f
                }
                val p = placeables[i]
                p.placeWithLayer((x - p.width / 2f).toInt(), (y - p.height / 2f).toInt()) {
                    val phi = turns[i].value
                    val lift = 1f + 0.10f * abs(sin(phi))
                    scaleX = scale * abs(cos(phi)).coerceAtLeast(0.02f) * lift
                    scaleY = scale * lift
                    this.alpha = alpha
                }
            }
            val mid = placeables[n]
            val m = (COMPACT.toPx() + (MIDDLE.toPx() * z - COMPACT.toPx()) * oc) / MIDDLE.toPx()
            mid.placeWithLayer((cx - mid.width / 2f).toInt(), (cy - mid.height / 2f).toInt()) {
                scaleX = m * abs(cos(midTurn.value)).coerceAtLeast(0.02f)
                scaleY = m
            }
            val badgeP = placeables[n + 1]
            val br = COMPACT.toPx() / 2f
            badgeP.placeWithLayer((cx + br * 0.62f - badgeP.width / 2f).toInt(), (cy + br * 0.62f - badgeP.height / 2f).toInt()) {
                this.alpha = (1f - oc * 2.5f).coerceIn(0f, 1f)
                scaleX = this.alpha.coerceAtLeast(0.6f); scaleY = scaleX
            }
        }
    }
}

/** A bank's logo on a coin: the app's own Logo (so the web-logo setting holds), round, landing with a small spring when found. */
@Composable
private fun BankOnCoin(name: String, already: Boolean, bright: () -> Boolean, still: Boolean) {
    val landed = remember(name) { Animatable(if (still || already) 1f else 0f) }
    LaunchedEffect(name) { if (landed.value < 1f) landed.animateTo(1f, PbMotion.spatial()) }
    // The logo sits on its own disc in the card colour, inside a band of the coin's colour, so a bank's monogram reads on any coin
    // and the coin still shows whether it is lit.
    val size = COIN - 7.dp
    val ground = LocalPb.current.surface
    Box(
        Modifier.size(size).graphicsLayer {
            scaleX = landed.value; scaleY = landed.value
            alpha = (if (bright()) 1f else 0.42f) * landed.value.coerceIn(0f, 1f)
        }.clip(CircleShape).background(ground),
        contentAlignment = Alignment.Center,
    ) { Logo(Brands.bank(name), name, size) }
}
