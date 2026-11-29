package app.passbook.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.drawText
import app.passbook.data.Account
import app.passbook.data.TxnRow
import kotlin.math.abs

/** A value at a moment: a balance after a transaction, or a running total at the end of a day. */
data class TrendPoint(val at: Long, val value: Long)

/**
 * An account's balance over time, worked back from the balance it is known to have now: each transaction is undone in turn.
 * Only real transactions make points. When no balance is known, the line is the net change since the first transaction, starting at zero.
 * For a card the value is what is owed, as a positive figure.
 */
fun balanceSeries(a: Account, newestFirst: List<TxnRow>): List<TrendPoint> {
    val sign = if (a.kind == "card") -1 else 1
    val known = a.balanceMinor; val asOf = a.balanceAsOf
    if (known == null || asOf == null) {
        var run = 0L
        return newestFirst.asReversed().map { run += it.amountMinor; TrendPoint(it.postedAt, run * sign) }
    }
    val out = ArrayList<TrendPoint>()
    var b = known
    out += TrendPoint(asOf, b * sign)
    val past = newestFirst.filter { it.postedAt <= asOf }
    for (r in past) { out += TrendPoint(r.postedAt, b * sign); b -= r.amountMinor }
    past.lastOrNull()?.let { out += TrendPoint(it.postedAt - 3_600_000L, b * sign) }
    return out.asReversed()
}

/**
 * One point per calendar day: the last value that day reached. A transfer between two of your own accounts leaves one a minute
 * before it lands in the other, and at full resolution that minute shows as a spike in the total; a day's closing value does not.
 */
fun dailyClose(points: List<TrendPoint>, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): List<TrendPoint> {
    val out = ArrayList<TrendPoint>()
    var lastDay: java.time.LocalDate? = null
    for (p in points) {
        val day = java.time.Instant.ofEpochMilli(p.at).atZone(zone).toLocalDate()
        if (day == lastDay) out[out.lastIndex] = p else { out += p; lastDay = day }
    }
    return out
}

private fun DrawScope.trend(points: List<TrendPoint>, color: Color, top: Float, bottom: Float, stroke: Float, fill: Boolean, solid: Boolean = false, right: Float = size.width): List<Offset> {
    if (points.isEmpty()) return emptyList()
    val t0 = points.first().at; val span = (points.last().at - t0).coerceAtLeast(1L).toFloat()
    val lo = points.minOf { it.value }; val hi = points.maxOf { it.value }
    val range = (hi - lo).toFloat()
    val at = points.map { p -> Offset(right * ((p.at - t0) / span), if (range > 0f) bottom - (p.value - lo) / range * (bottom - top) else (top + bottom) / 2) }
    if (at.size == 1) { drawCircle(color, stroke * 1.5f, Offset(right / 2, at[0].y)); return at }
    val line = Path().apply { moveTo(at[0].x, at[0].y); at.drop(1).forEach { lineTo(it.x, it.y) } }
    if (fill) {
        val area = Path().apply { addPath(line); lineTo(at.last().x, size.height); lineTo(at[0].x, size.height); close() }
        // A wash under the line, strongest at the line and gone at the floor: it gives the line weight without becoming a block of colour.
        drawPath(area, Brush.verticalGradient(listOf(color.copy(alpha = if (solid) 0.34f else 0.20f), color.copy(alpha = 0f)), startY = top, endY = size.height))
    }
    drawPath(line, color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    return at
}

/** A small trend with no axes, drawn edge to edge. It shows the shape of an account at a glance; the figures are beside it. */
@Composable
fun Sparkline(points: List<TrendPoint>, modifier: Modifier = Modifier, color: Color = LocalPb.current.accent, solid: Boolean = false, fill: Boolean = true, endDot: Boolean = false) {
    val ground = LocalPb.current.bg
    Canvas(modifier.clearAndSetSemantics { }) {
        // With an end dot the line stops short of the edge, so the newest value is a visible point and not a line running off the card.
        val at = trend(points, color, 6.dp.toPx(), size.height - 10.dp.toPx(), 2.dp.toPx(), fill = fill, solid = solid, right = if (endDot) size.width - 6.dp.toPx() else size.width)
        if (endDot && at.size > 1) { drawCircle(ground, 6.dp.toPx(), at.last()); drawCircle(color, 4.dp.toPx(), at.last()) }
    }
}

/**
 * The full-size trend. Touch and drag across it to read any point: [onSelect] reports the point under the finger
 * and null when the finger lifts, so the caller can show that value in place of the headline figure.
 * A drag that starts sideways belongs to the chart; a vertical one still scrolls the page.
 */
@Composable
fun TrendChart(
    points: List<TrendPoint>, description: String, modifier: Modifier = Modifier, height: Dp = 208.dp,
    color: Color = LocalPb.current.accent, zeroLine: Boolean = false, solid: Boolean = false, axis: Boolean = false, onSelect: (TrendPoint?) -> Unit = {},
) {
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val c = LocalPb.current
    var selected by remember(points) { mutableStateOf<Int?>(null) }
    val report by rememberUpdatedState(onSelect)
    fun pick(x: Float, width: Float) {
        if (points.isEmpty() || width <= 0f) return
        val t0 = points.first().at; val span = (points.last().at - t0).coerceAtLeast(1L)
        val want = t0 + (span * (x / width).coerceIn(0f, 1f)).toLong()
        val i = points.indices.minBy { abs(points[it].at - want) }
        if (i != selected) { selected = i; report(points[i]) }
    }
    fun clear() { if (selected != null) { selected = null; report(null) } }

    Column(modifier.fillMaxWidth().semantics { contentDescription = description }) {
        Canvas(
            Modifier.fillMaxWidth().height(height)
                .pointerInput(points, axis) { val w = { size.width - if (axis) 44.dp.toPx() else 0f }; detectTapGestures(onPress = { pick(it.x, w()); tryAwaitRelease(); clear() }) }
                .pointerInput(points, axis) {
                    val w = { size.width - if (axis) 44.dp.toPx() else 0f }
                    detectHorizontalDragGestures(onDragStart = { pick(it.x, w()) }, onDragEnd = { clear() }, onDragCancel = { clear() }) { change, _ -> pick(change.position.x, w()) }
                },
        ) {
            val top = 12.dp.toPx(); val bottom = size.height - 12.dp.toPx()
            if (zeroLine && points.isNotEmpty()) {
                val lo = points.minOf { it.value }; val hi = points.maxOf { it.value }
                if (lo < 0 && hi > 0) {
                    val y = bottom - (0 - lo).toFloat() / (hi - lo) * (bottom - top)
                    drawLine(c.borderControl.copy(alpha = 0.5f), Offset(0f, y), Offset(size.width, y), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())))
                }
            }
            // With an axis, the plot gives up a strip on the right for three or four rounded values.
            val right = if (axis) size.width - 44.dp.toPx() else size.width
            if (axis && points.size > 1) {
                val lo = points.minOf { it.value }; val hi = points.maxOf { it.value }
                if (hi > lo) for (k in 0..3) {
                    val v = lo + (hi - lo) * k / 3
                    val y = bottom - (bottom - top) * k / 3f
                    val layout = measurer.measure(androidx.compose.ui.text.AnnotatedString(Money.short(v)), PbType.label.copy(color = c.inkMuted))
                    drawText(layout, topLeft = Offset(right + 8.dp.toPx(), y - layout.size.height / 2f))
                }
                drawLine(c.hairline, Offset(right, 0f), Offset(right, size.height), 1.dp.toPx())
            }
            val at = trend(points, color, top, bottom, 2.5.dp.toPx(), fill = true, solid = solid, right = right)
            val i = selected
            if (i != null && i < at.size) {
                drawLine(c.ink.copy(alpha = 0.35f), Offset(at[i].x, 0f), Offset(at[i].x, size.height), 1.dp.toPx())
                drawCircle(c.bg, 7.dp.toPx(), at[i]); drawCircle(color, 5.dp.toPx(), at[i])
            } else at.lastOrNull()?.let { drawCircle(color, 4.dp.toPx(), it) }
        }
        Row(Modifier.fillMaxWidth().padding(top = PbSpace.s1)) {
            T(points.firstOrNull()?.let { Dates.dayMonth(it.at) } ?: " ", PbType.caption, c.inkMuted, Modifier.weight(1f), maxLines = 1)
            T(points.lastOrNull()?.let { Dates.dayMonth(it.at) } ?: " ", PbType.caption, c.inkMuted, maxLines = 1)
        }
    }
}

/** One bar per day: up for a day that ended ahead, down for a day that ended behind. Heights share one (square-root) scale. */
@Composable
fun DayBars(days: List<Pair<String, Long>>, modifier: Modifier = Modifier, height: Dp = 96.dp) {
    val c = LocalPb.current
    Canvas(modifier.fillMaxWidth().height(height).clearAndSetSemantics { }) {
        if (days.isEmpty()) return@Canvas
        val peak = days.maxOf { abs(it.second) }.coerceAtLeast(1L).toFloat()
        val up = days.any { it.second > 0 }; val down = days.any { it.second < 0 }
        val zero = if (up && down) size.height / 2 else if (up) size.height else 0f
        val reach = if (up && down) size.height / 2 else size.height
        val slot = size.width / days.size
        val w = (slot * 0.62f).coerceAtMost(14.dp.toPx())
        days.forEachIndexed { i, (_, v) ->
            // Square-root scale: one very large day (a salary) would otherwise flatten every other bar to a dash.
            val h = (kotlin.math.sqrt(abs(v) / peak) * (reach - 2.dp.toPx())).coerceAtLeast(3.dp.toPx())
            val x = slot * i + (slot - w) / 2
            drawRoundRect(if (v > 0) c.gain else c.ink.copy(alpha = 0.55f), Offset(x, if (v > 0) zero - h else zero), Size(w, h), androidx.compose.ui.geometry.CornerRadius(w / 3))
        }
        drawLine(c.hairline, Offset(0f, zero), Offset(size.width, zero), 1.dp.toPx())
    }
}


/**
 * Several accounts as one line: at every moment any of them changed, the sum of what each last showed.
 * An account contributes its earliest known value before its first point, so the total does not jump when a later account begins.
 */
fun combinedSeries(series: List<List<TrendPoint>>): List<TrendPoint> {
    val live = series.filter { it.isNotEmpty() }
    if (live.isEmpty()) return emptyList()
    val times = live.flatMap { s -> s.map { it.at } }.distinct().sorted()
    val cursor = IntArray(live.size)
    return times.map { t ->
        var total = 0L
        live.forEachIndexed { i, s ->
            while (cursor[i] + 1 < s.size && s[cursor[i] + 1].at <= t) cursor[i]++
            total += s[cursor[i]].value
        }
        TrendPoint(t, total)
    }
}
