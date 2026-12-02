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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import app.passbook.ui.workflow.Mark
import app.passbook.ui.workflow.drawMarkAt
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

// The horseshoe: twelve coins from the left foot, over the top, to the right foot, around a white coin carrying the service's mark.
// Sizes are those of the full 236dp row; a smaller row scales every one of them.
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

/** A soft spring for the whole row opening and closing: the same family as [PbMotion.spatial], slower, for a larger move. */
internal fun <T> arcSpring() = spring<T>(dampingRatio = 0.82f, stiffness = 320f)

/**
 * What the row has on screen, which follows the real state rather than jumping to it: [shown] is the fraction drawn (see
 * [SyncCoins.shownStep]). A caller that plays a run's end waits on [caughtUp] before holding the full row; nothing else waits on it.
 */
internal class ArcShown {
    var shown by mutableFloatStateOf(0f)
    var target by mutableFloatStateOf(0f)
    /** False until the row is first drawn: a row that appears mid-run starts at the truth, and only changes after that are caught up. */
    var started = false
    val caughtUp: Boolean get() = abs(shown - target) < 1e-3f
}

/**
 * The app's one progress picture: a row of coins round a white coin carrying the mark of what is being worked with. It is the row at
 * the top of Sources, the sync sheet's, and every other long wait's (see [WorkArc]).
 *
 * Progress reads three ways at once, all from the same fraction: lit coins are bright and in colour, unlit ones faint and grey; a
 * thin track inside the coins fills in the proof tone (amber up to a stop); and the coin being worked on stands a little larger.
 * Work of unknown size lights nothing it has not earned: the next coin breathes and a short segment runs along the track. The coins
 * are plain discs; nothing is drawn around them.
 *
 * [coins] says which are lit, which one breathes and which one is the amber stop ([SyncCoins]); the row shows them catching up
 * ([display], [SyncCoins.shownStep]). [open] is 0 for the compact mark (the middle coin alone, 56dp at full [width]) and 1 for the
 * full arc; it is read during layout, so the row opens and closes without the page recomposing. The banks in [banks] sit on the coins
 * in order. [finish] and [targets] play a run's end into the Sources tiles. TalkBack hears the row as one sentence, [spoken].
 */
@Composable
internal fun ProgressArc(
    coins: SyncCoins.Coins, mark: Mark, spoken: String, modifier: Modifier = Modifier,
    mode: SyncCoins.Mode = SyncCoins.Mode.Running, badge: ArcBadge = ArcBadge.None, banks: List<String> = emptyList(),
    open: () -> Float = { 1f }, zoom: () -> Float = { 1f }, finish: Finish? = null, targets: FallTargets? = null,
    width: Dp = ARC_W, display: ArcShown = remember { ArcShown() },
) {
    val k = width / ARC_W
    val coinDp = COIN * k
    val c = LocalPb.current
    val still = reducedMotion()
    val n = SyncCoins.COINS
    val per = SyncCoins.PER_STAGE

    // The shown fraction moves toward the real one every frame until it gets there. Closed up, the row is out of sight and simply
    // takes the truth, so it opens already showing it.
    val target = SyncCoins.fractionOf(coins)
    if (!display.started) { display.started = true; display.shown = target }
    display.target = target
    val stillNow by rememberUpdatedState(still)
    LaunchedEffect(display) {
        var last = -1L
        snapshotFlow { display.target }.collect {
            while (!display.caughtUp) {
                androidx.compose.runtime.withFrameMillis { t ->
                    val dt = if (last < 0) 16f else (t - last).coerceIn(0, 64).toFloat()
                    last = t
                    display.shown = SyncCoins.shownStep(display.shown, display.target, dt, stillNow || open() < 0.12f)
                }
            }
            last = -1L
        }
    }
    val shownLit by remember { derivedStateOf { SyncCoins.litAt(display.shown) } }
    val running = mode == SyncCoins.Mode.Running
    val breathing = coins.pulse != null && shownLit < n
    // The coin being worked on: the stop, else the next one while a run or a piece of work goes.
    val current = coins.failed ?: if (running && shownLit < n && (shownLit > 0 || target > 0f || breathing)) shownLit else null

    // Each coin's angle in radians: 0 shows the bright face, PI the dim one. A coin lights by turning over as the fill passes it.
    val turns = remember { List(n) { Animatable(if (it < SyncCoins.litAt(display.shown) || coins.failed == it) 0f else PI.toFloat()) } }
    LaunchedEffect(shownLit, coins.failed, still) {
        val hidden = open() < 0.12f
        for (i in 0 until n) {
            val want = if (i < shownLit || coins.failed == i) 0f else PI.toFloat()
            val t = turns[i]
            if (t.targetValue == want && !t.isRunning && t.value == want) continue
            if (still || hidden) { t.snapTo(want); continue }
            launch { t.animateTo(want, PbMotion.spatial()) }
        }
    }
    // The coin being worked on stands a little larger, on a spring.
    val grow = List(n) { i -> androidx.compose.animation.core.animateFloatAsState(if (i == current) 1.12f else 1f, if (still) androidx.compose.animation.core.snap() else spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow), label = "coin-grow") }

    // Work of unknown size: the next coin's opacity breathes between 0.3 and 0.7, and a short segment runs along the track.
    val wave: State<Float> = if (breathing && !still) rememberInfiniteTransition(label = "wait")
        .animateFloat(0f, 1f, infiniteRepeatable(tween(1400, easing = androidx.compose.animation.core.LinearEasing), RepeatMode.Restart), label = "wait-t")
    else remember { mutableStateOf(-1f) }

    // The middle coin turns over to change its mark, flipping at the edge-on moment.
    var shownMark by remember { mutableStateOf(mark) }
    val midTurn = remember { Animatable(0f) }
    LaunchedEffect(mark, still) {
        if (mark == shownMark) return@LaunchedEffect
        if (still) { shownMark = mark; return@LaunchedEffect }
        midTurn.animateTo(PI.toFloat() / 2f, PbMotion.spatialFast())
        shownMark = mark
        midTurn.snapTo(-PI.toFloat() / 2f)
        midTurn.animateTo(0f, PbMotion.spatial())
    }

    // A hue for each part of the run, from the app's own data hues.
    val hues = PbData.hues(c)
    val stageHue = remember(c) { listOf(hues[3], hues[7], hues[0], hues[4]) }
    val lightPage = c.bg.luminance() > 0.5f
    val neutral = if (lightPage) Color(0xFF6B6F7A) else Color(0xFF8A8E99)
    val off = mode == SyncCoins.Mode.Off
    val stale = c.stale
    val bg = c.bg
    val gain = c.gain
    val faintTrack = c.ink.copy(alpha = if (lightPage) 0.10f else 0.12f)
    val failedNow by rememberUpdatedState(coins.failed)
    val breathingNow by rememberUpdatedState(breathing)
    val modeNow by rememberUpdatedState(mode)
    // How bright coin [i] is drawn, 0.28 (unlit) to 1 (lit), read while drawing.
    fun level(i: Int): Float {
        val lit = SyncCoins.litAt(display.shown)
        return when {
            failedNow == i -> 1f
            off -> 0.22f
            cos(turns[i].value) >= 0f -> 1f
            breathingNow && i == lit -> if (still || wave.value < 0f) 0.6f else 0.5f - 0.2f * cos(wave.value * 2f * PI.toFloat())
            i == lit -> 0.28f + 0.22f * (display.shown * n - lit).coerceIn(0f, 1f)
            else -> 0.28f
        }
    }
    // Banks already known when the page opens are simply there; only banks found while it is open land.
    val firstBanks = remember { banks.toSet() }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val compactPx = with(density) { COMPACT_H.toPx() } * k
    val coinPx = with(density) { coinDp.toPx() }
    // Where the arc's centre sits and its radius, for the coins and for the track drawn under them.
    fun centreY(oc: Float, z: Float): Float = compactPx / 2f + ((coinPx / 2f + with(density) { (RING + 2.dp).toPx() } * k) * z - compactPx / 2f) * oc

    Layout(
        content = {
            for (i in 0 until n) {
                val hue = stageHue[i / per]
                Box(
                    Modifier.size(coinDp).drawBehind {
                        val phi = turns[i].value
                        val face = cos(phi)
                        val r = size.minDimension / 2f
                        val failed = failedNow == i
                        val a = level(i)
                        val base = when { failed -> stale; off -> neutral; a >= 0.999f -> hue; else -> lerp(neutral, hue, 0.35f) }
                        // The coin's edge, seen only while it turns: a sliver beside the face, on the side turning toward you.
                        val tilt = sin(phi)
                        if (abs(tilt) > 0.05f) {
                            val edge = (r * 0.28f * tilt) / maxOf(abs(face), 0.2f)
                            drawCircle(lerp(base, Color.Black, 0.35f).copy(alpha = a), r, center.copy(x = center.x + edge))
                        }
                        drawCircle(base.copy(alpha = a), r, center)
                        if (failed) {
                            // An exclamation mark, in the page's ground colour.
                            val w = r * 0.20f
                            drawLine(bg, Offset(center.x, center.y - r * 0.48f), Offset(center.x, center.y + r * 0.10f), w, StrokeCap.Round)
                            drawCircle(bg, w * 0.62f, Offset(center.x, center.y + r * 0.42f))
                        }
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    val bank = banks.getOrNull(i)
                    // The coin where a run stopped shows its "!" rather than a bank.
                    if (bank != null && !off && coins.failed != i) BankOnCoin(bank, coinDp, bank in firstBanks, { level(i) }, still)
                }
            }
            // The middle coin: white in both themes, since every mark is drawn to sit on white.
            Box(Modifier.size(MIDDLE * k).drawBehind {
                val r = size.minDimension / 2f
                drawCircle(if (modeNow == SyncCoins.Mode.Off) lerp(Color.White, bg, 0.55f) else Color.White, r, center)
                if (lightPage) drawCircle(Color(0xFF9A9AA6).copy(alpha = 0.55f), r, center, style = Stroke(1.dp.toPx()))
                val art = r * 1.06f
                withTransform({ translate(center.x - art / 2f, center.y - art / 2f) }) {
                    drawMarkAt(shownMark, art, Color(0xFF14141C))
                }
                if (modeNow == SyncCoins.Mode.Off) drawCircle(bg.copy(alpha = 0.45f), r, center)
            })
            // Its badge: a tick when everything is up to date, the amber ring when something needs you. Drawn at the compact size.
            Box(Modifier.size(20.dp * k).drawBehind {
                val r = size.minDimension / 2f
                when (badge) {
                    ArcBadge.None -> {}
                    ArcBadge.Tick -> {
                        drawCircle(bg, r, center); drawCircle(gain, r - 1.5.dp.toPx(), center)
                        val q = r * 0.5f; val w = 2.dp.toPx()
                        drawLine(bg, Offset(center.x - q * 0.75f, center.y + q * 0.02f), Offset(center.x - q * 0.18f, center.y + q * 0.55f), w, StrokeCap.Round)
                        drawLine(bg, Offset(center.x - q * 0.18f, center.y + q * 0.55f), Offset(center.x + q * 0.80f, center.y - q * 0.50f), w, StrokeCap.Round)
                    }
                    ArcBadge.Attention -> {
                        drawCircle(bg, r, center); drawCircle(stale, r - 1.5.dp.toPx(), center)
                        val w = 2.dp.toPx()
                        drawLine(bg, Offset(center.x, center.y - r * 0.45f), Offset(center.x, center.y + r * 0.08f), w, StrokeCap.Round)
                        drawCircle(bg, w * 0.6f, Offset(center.x, center.y + r * 0.42f))
                    }
                }
            })
            // The track, under the coins and just inside them: faint for the whole row, solid as far as the work has got.
            Box(Modifier.drawBehind {
                val o = open().coerceIn(0f, 1.06f)
                val oc = o.coerceIn(0f, 1f)
                val z = zoom()
                val fall = finish?.fall?.value ?: 0f
                val show = ((oc - 0.85f) / 0.15f).coerceIn(0f, 1f) * (1f - fall * 3f).coerceIn(0f, 1f)
                if (show <= 0f || off) return@drawBehind
                val ring = RING.toPx() * k * o * z
                val rt = ring - coinPx * z / 2f - 7.dp.toPx() * k * z
                val cx = size.width / 2f
                val cy = centreY(oc, z)
                val box = androidx.compose.ui.geometry.Rect(cx - rt, cy - rt, cx + rt, cy + rt)
                val stroke = 3.dp.toPx() * k
                val perIdx = ARC_SPAN / (n - 1f)
                // An index along the row (coin centres at 0..11) as a sweep angle from the track's start, half a coin before the first.
                val startIdx = -0.45f; val endIdx = n - 1 + 0.45f
                val startDeg = -(ARC_FROM - startIdx * perIdx)
                fun arc(from: Float, to: Float, colour: Color) {
                    val a = from.coerceIn(startIdx, endIdx); val b = to.coerceIn(startIdx, endIdx)
                    if (b - a <= 0.001f) return
                    drawArc(colour, startDeg + (a - startIdx) * perIdx, (b - a) * perIdx, false, box.topLeft, box.size, style = Stroke(stroke, cap = StrokeCap.Round))
                }
                arc(startIdx, endIdx, faintTrack.copy(alpha = faintTrack.alpha * show))
                val fillTo = display.shown * n - 0.5f
                val fillColour = if (failedNow != null) stale else gain
                if (display.shown > 0f) arc(startIdx, if (display.shown >= 0.999f) endIdx else fillTo, fillColour.copy(alpha = show))
                if (breathingNow) {
                    // Amount unknown: a short piece runs over the next coin's stretch, or rests on it with animations off.
                    val from = SyncCoins.litAt(display.shown) - 0.5f
                    val w = wave.value
                    if (still || w < 0f) arc(from, from + 1f, gain.copy(alpha = 0.6f * show))
                    else { val head = from - 0.6f + 2.4f * w; arc(maxOf(from, head - 0.9f), minOf(from + 1.8f, head), gain.copy(alpha = 0.75f * show)) }
                }
            })
        },
        modifier = modifier
            .clearAndSetSemantics { contentDescription = spoken }
            .then(if (targets == null) Modifier else Modifier.onGloballyPositioned { val p = it.positionInRoot(); targets.originX = p.x; targets.originY = p.y }),
    ) { measurables, constraints ->
        val loose = Constraints()
        val placeables = measurables.dropLast(1).map { it.measure(loose) }
        val o = open().coerceIn(0f, 1.06f)
        val oc = o.coerceIn(0f, 1f)
        val z = zoom()
        // Closed up, the row is only as wide as its middle coin, so it can sit beside words; open, the arc's own width.
        val compactH = compactPx
        val w = (compactH + (ARC_W.toPx() * k - compactH) * oc).toInt().coerceAtMost(constraints.maxWidth)
        val h = (compactH + (FULL_H.toPx() * k * z - compactH) * oc).toInt()
        val track = measurables.last().measure(Constraints.fixed(w, h))
        layout(w, h) {
            track.place(0, 0)
            val coin = coinDp.toPx()
            val ring = RING.toPx() * k * o * z
            // At full size the arc's centre sits low in its box; compact, the middle coin is centred in its smaller one.
            val cx = w / 2f
            val cy = centreY(oc, z)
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
                if (tile >= 0 && targets != null && !targets.x[tile].isNaN() && fall > 0f) {
                    // Released, a coin hops a little and drops into its tile's figure, shrinking as it lands.
                    val delay = 0.22f * (i % 4) / 3f + 0.06f * (i / 4)
                    val q = ((fall - delay) / (1f - 0.34f)).coerceIn(0f, 1f)
                    val tx = targets.x[tile] - targets.originX
                    val ty = targets.y[tile] - targets.originY
                    val ex = q * q * (3f - 2f * q)
                    x += (tx - x) * ex
                    y += (ty - y) * q * q - 28.dp.toPx() * k * 4f * q * (1f - q)
                    scale *= 1f - 0.45f * q
                    alpha *= if (q > 0.82f) (1f - q) / 0.18f else 1f
                }
                val p = placeables[i]
                p.placeWithLayer((x - p.width / 2f).toInt(), (y - p.height / 2f).toInt()) {
                    val phi = turns[i].value
                    val lift = 1f + 0.10f * abs(sin(phi))
                    val g = grow[i].value
                    scaleX = scale * abs(cos(phi)).coerceAtLeast(0.02f) * lift * g
                    scaleY = scale * lift * g
                    this.alpha = alpha
                }
            }
            val mid = placeables[n]
            val m = (COMPACT.toPx() + (MIDDLE.toPx() * z - COMPACT.toPx()) * oc) / MIDDLE.toPx()  // a share of the middle coin, so the same at any width
            mid.placeWithLayer((cx - mid.width / 2f).toInt(), (cy - mid.height / 2f).toInt()) {
                scaleX = m * abs(cos(midTurn.value)).coerceAtLeast(0.02f)
                scaleY = m
            }
            val badgeP = placeables[n + 1]
            val br = COMPACT.toPx() * k / 2f
            badgeP.placeWithLayer((cx + br * 0.62f - badgeP.width / 2f).toInt(), (cy + br * 0.62f - badgeP.height / 2f).toInt()) {
                this.alpha = (1f - oc * 2.5f).coerceIn(0f, 1f)
                scaleX = this.alpha.coerceAtLeast(0.6f); scaleY = scaleX
            }
        }
    }
}

/**
 * The row for one piece of work that is not a sync (a model download, a backup, a restore, a workflow stage): [fraction] lights the
 * coins as it is really done, null breathes the next coin, and the row never goes back while [key] stays the same. [OpState.Done]
 * lights every coin and turns the middle one over to a tick; [OpState.Failed] holds what was lit and shows the amber coin.
 */
@Composable
internal fun WorkArc(
    fraction: Float?, mark: Mark, state: app.passbook.ui.workflow.OpState, spoken: String, modifier: Modifier = Modifier,
    width: Dp = ARC_W, key: Any? = null,
) {
    val floor = remember(key) { intArrayOf(0) }
    val coins = when (state) {
        app.passbook.ui.workflow.OpState.Done -> SyncCoins.full
        app.passbook.ui.workflow.OpState.Failed -> SyncCoins.failedAt(floor[0])
        app.passbook.ui.workflow.OpState.Empty -> SyncCoins.Coins(0)
        app.passbook.ui.workflow.OpState.Running -> SyncCoins.ofFraction(fraction, floor[0])
    }
    androidx.compose.runtime.SideEffect { if (state == app.passbook.ui.workflow.OpState.Running) floor[0] = coins.lit }
    ProgressArc(
        coins, if (state == app.passbook.ui.workflow.OpState.Done) Mark.Tick else mark, spoken, modifier,
        mode = if (state == app.passbook.ui.workflow.OpState.Failed) SyncCoins.Mode.Stopped else SyncCoins.Mode.Running,
        width = width,
    )
}

/**
 * A bank's logo on a coin: the app's own Logo (so the web-logo setting holds), filling the coin edge to edge, landing with a small
 * spring when found. Lit, it is in full colour; unlit it is faint and grey, with the coin ([level] 0.28 to 1).
 */
@Composable
private fun BankOnCoin(name: String, coin: Dp, already: Boolean, level: () -> Float, still: Boolean) {
    val landed = remember(name) { Animatable(if (still || already) 1f else 0f) }
    LaunchedEffect(name) { if (landed.value < 1f) landed.animateTo(1f, PbMotion.spatial()) }
    Box(
        Modifier.size(coin).graphicsLayer {
            scaleX = landed.value; scaleY = landed.value
            alpha = level().coerceIn(0f, 1f) * landed.value.coerceIn(0f, 1f)
        }.drawWithContent {
            // Colour comes back with light: an unlit coin's logo is grey.
            val sat = ((level() - 0.28f) / 0.72f).coerceIn(0f, 1f)
            if (sat >= 0.999f) { drawContent(); return@drawWithContent }
            val paint = androidx.compose.ui.graphics.Paint().apply {
                colorFilter = androidx.compose.ui.graphics.ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(sat) })
            }
            drawIntoCanvas { cv -> cv.saveLayer(androidx.compose.ui.geometry.Rect(Offset.Zero, size), paint); drawContent(); cv.restore() }
        }.clip(CircleShape),
        contentAlignment = Alignment.Center,
    ) { Logo(Brands.bank(name), name, coin) }
}
