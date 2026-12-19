package app.passbook.ui

import app.passbook.data.MoneyTime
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
fun dailyClose(points: List<TrendPoint>, zone: java.time.ZoneId = MoneyTime.zone): List<TrendPoint> {
    val out = ArrayList<TrendPoint>()
    var lastDay: java.time.LocalDate? = null
    for (p in points) {
        val day = java.time.Instant.ofEpochMilli(p.at).atZone(zone).toLocalDate()
        if (day == lastDay) out[out.lastIndex] = p else { out += p; lastDay = day }
    }
    return out
}

/**
 * Where a trend's points sit in its plot, worked out apart from the drawing so it is tested. [xs] run from the left edge and [ys]
 * up from the bottom, each 0..1; [baseline], when there is one, is where ₹0 sits on the scale of [ys].
 *  - Two or more points are placed by time, and by value between the lowest and the highest. A flat run sits at mid-height, and
 *    points that share one instant at mid-width: nothing is divided by a span or a range of nothing.
 *  - One point has no span and no range to scale by. It sits mid-width, as far above ₹0 (or below it) as the plot is tall, with ₹0
 *    as the baseline: a single reading (the 1st of a month, a new account) is a dot over a line, not a mark in the corner of an
 *    empty box.
 *  - No points leave only the baseline, at mid-height, so the chart keeps its place until there is something to draw.
 *
 * [path] is what the line is drawn through. For most charts that is the points themselves, joined point to point. A balance is
 * drawn in [steps]: it does not slide from one known day to the next, it stays where it was until the next payment and then
 * jumps, so the line holds level to each point's moment and rises or falls there. A straight line between two points a month
 * apart would show a balance on every day between them that the account never had.
 */
internal class TrendPlot(val xs: List<Float>, val ys: List<Float>, val baseline: Float?, val steps: Boolean = false) {
    /** The corners of the drawn line, left to right, each as x and y in 0..1. A corner that would repeat the one before it is left out. */
    val path: List<Pair<Float, Float>> get() {
        val out = ArrayList<Pair<Float, Float>>()
        fun corner(x: Float, y: Float) { if (out.lastOrNull() != (x to y)) out += x to y }
        for (i in xs.indices) {
            if (steps && i > 0) corner(xs[i], ys[i - 1])   // held level until this point's moment
            corner(xs[i], ys[i])
        }
        return out
    }

    companion object {
        /**
         * Which point a finger at [x] (0..1 across the plot) reads. On a line, the nearest in time. On [steps], the last point at
         * or before the finger: the value that was holding on that day, not one the balance had yet to reach.
         */
        fun pick(points: List<TrendPoint>, x: Float, steps: Boolean = false): Int? {
            if (points.isEmpty()) return null
            val t0 = points.first().at; val span = (points.last().at - t0).coerceAtLeast(1L)
            val want = t0 + (span * x.coerceIn(0f, 1f).toDouble()).toLong()
            return if (steps) points.indexOfLast { it.at <= want }.coerceAtLeast(0) else points.indices.minBy { abs(points[it].at - want) }
        }

        fun of(points: List<TrendPoint>, steps: Boolean = false): TrendPlot {
            if (points.isEmpty()) return TrendPlot(emptyList(), emptyList(), 0.5f, steps)
            if (points.size == 1) {
                val v = points[0].value
                return TrendPlot(listOf(0.5f), listOf(if (v > 0) 1f else if (v < 0) 0f else 0.5f), if (v > 0) 0f else if (v < 0) 1f else 0.5f, steps)
            }
            // In floating point from the start: a span of years in milliseconds, or a range of crores in paise, must not overflow on the way.
            val t0 = points.first().at.toDouble(); val span = points.last().at - t0
            val lo = points.minOf { it.value }.toDouble(); val range = points.maxOf { it.value } - lo
            return TrendPlot(
                points.map { if (span > 0) ((it.at - t0) / span).toFloat().coerceIn(0f, 1f) else 0.5f },
                points.map { if (range > 0) ((it.value - lo) / range).toFloat().coerceIn(0f, 1f) else 0.5f }, null, steps)
        }
    }
}

private fun DrawScope.trend(plot: TrendPlot, color: Color, top: Float, bottom: Float, stroke: Float, fill: Boolean, solid: Boolean = false, right: Float = size.width, seen: Boolean = false): List<Offset> {
    fun place(x: Float, y: Float) = Offset(right * x, bottom - y * (bottom - top))
    val at = plot.xs.indices.map { place(plot.xs[it], plot.ys[it]) }
    // One reading has no line through it: the caller marks the last point, which is that reading, and that dot is all of it.
    if (at.size < 2) return at
    // Drawn through the plot's corners, which for a balance are steps ([TrendPlot.path]); the points themselves are what is returned.
    val corners = plot.path.map { (x, y) -> place(x, y) }
    val line = Path().apply { moveTo(corners[0].x, corners[0].y); corners.drop(1).forEach { lineTo(it.x, it.y) } }
    if (seen) {
        // A few readings with nothing known between them: each is a dot, and a faint dashed line only leads the eye from one to the
        // next. No wash under it either, which would give the gaps a floor and a ceiling they do not have.
        drawPath(line, color.copy(alpha = 0.5f), style = Stroke(stroke * 0.6f, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(stroke * 1.6f, stroke * 2.4f))))
        at.forEach { drawCircle(color, stroke * 1.3f, it) }
        return at
    }
    if (fill) {
        val area = Path().apply { addPath(line); lineTo(at.last().x, size.height); lineTo(at[0].x, size.height); close() }
        // A wash under the line, strongest at the line and gone at the floor: it gives the line weight without becoming a block of colour.
        drawPath(area, Brush.verticalGradient(listOf(color.copy(alpha = if (solid) 0.34f else 0.20f), color.copy(alpha = 0f)), startY = top, endY = size.height))
    }
    drawPath(line, color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    return at
}


/**
 * The full-size trend. Touch and drag across it to read any point: [onSelect] reports the point under the finger
 * and null when the finger lifts, so the caller can show that value in place of the headline figure.
 * A drag that starts sideways belongs to the chart; a vertical one still scrolls the page.
 *
 * [steps] is for a balance (an account's, what a card is owed, the bank total): the line holds level between payments and jumps at
 * each one. Left off, the points are joined directly, which suits a value that does move between readings (a fund's price).
 *
 * [seen] is for a handful of readings with nothing known between them (the prices met on the days a fund was bought): each is drawn
 * as a dot and they are joined by a faint dashed line, so the picture claims no more than the readings do.
 */
@Composable
fun TrendChart(
    points: List<TrendPoint>, description: String, modifier: Modifier = Modifier, height: Dp = 208.dp,
    color: Color = LocalPb.current.accent, zeroLine: Boolean = false, solid: Boolean = false, axis: Boolean = false, onSelect: (TrendPoint?) -> Unit = {},
    steps: Boolean = false, seen: Boolean = false,
) {
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val c = LocalPb.current
    var selected by remember(points) { mutableStateOf<Int?>(null) }
    val plot = remember(points, steps) { TrendPlot.of(points, steps) }
    val report by rememberUpdatedState(onSelect)
    // A light tick each time the finger crosses onto another day, as a ruler's marks would be felt: it says the figure above changed.
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    fun pick(x: Float, width: Float) {
        if (width <= 0f) return
        val i = TrendPlot.pick(points, x / width, steps) ?: return
        if (i != selected) { selected = i; haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.SegmentFrequentTick); report(points[i]) }
    }
    fun clear() { if (selected != null) { selected = null; report(null) } }

    Column(modifier.fillMaxWidth().semantics { contentDescription = description }) {
        Canvas(
            Modifier.fillMaxWidth().height(height)
                .pointerInput(points, axis, steps) { val w = { size.width - if (axis) 44.dp.toPx() else 0f }; detectTapGestures(onPress = { pick(it.x, w()); tryAwaitRelease(); clear() }) }
                .pointerInput(points, axis, steps) {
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
            // One reading, or none yet: ₹0 is drawn, dashed, so a lone dot is read against something and an empty chart is not a blank box.
            plot.baseline?.let { b ->
                val y = bottom - b * (bottom - top)
                drawLine(c.borderControl.copy(alpha = 0.5f), Offset(0f, y), Offset(right, y), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())))
            }
            val at = trend(plot, color, top, bottom, 2.5.dp.toPx(), fill = true, solid = solid, right = right, seen = seen)
            val i = selected
            if (i != null && i < at.size) {
                drawLine(c.ink.copy(alpha = 0.35f), Offset(at[i].x, 0f), Offset(at[i].x, size.height), 1.dp.toPx())
                drawCircle(c.bg, 7.dp.toPx(), at[i]); drawCircle(color, 5.dp.toPx(), at[i])
            } else at.lastOrNull()?.let { drawCircle(color, 4.dp.toPx(), it) }
        }
        Row(Modifier.fillMaxWidth().padding(top = PbSpace.s1)) {
            // One reading is one day: named once, under its dot, not at both ends of an axis that runs from a day to itself.
            if (points.size == 1) T(Dates.dayMonth(points[0].at), PbType.caption.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center), c.inkMuted, Modifier.weight(1f).padding(end = if (axis) 44.dp else 0.dp), maxLines = 1)
            else {
                T(points.firstOrNull()?.let { Dates.dayMonth(it.at) } ?: " ", PbType.caption, c.inkMuted, Modifier.weight(1f), maxLines = 1)
                T(points.lastOrNull()?.let { Dates.dayMonth(it.at) } ?: " ", PbType.caption, c.inkMuted, maxLines = 1)
            }
        }
    }
}

/**
 * The bars of [DayBars] in one sentence, from the figures they are drawn from: how many days ended ahead and how many behind, and
 * the best and the heaviest day by name. "Each day's net over 3 days: 1 ended ahead, 2 behind. Best 1 Dec, plus 50,000 rupees.
 * Heaviest 3 Dec, minus 18,000 rupees." Each day comes with the name it is said by.
 */
internal fun dayBarsSpoken(days: List<Pair<String, Long>>): String {
    if (days.isEmpty()) return "Each day's net: nothing to show yet."
    fun one(d: Pair<String, Long>) = "${d.first}, ${Spoken.amount(d.second, sign = true)}"
    if (days.size == 1) return "Net on ${one(days[0])}."
    val ahead = days.count { it.second > 0 }; val behind = days.count { it.second < 0 }; val level = days.size - ahead - behind
    val best = days.maxBy { it.second }; val worst = days.minBy { it.second }
    return "Each day's net over ${days.size} days: $ahead ended ahead, $behind behind" + (if (level > 0) ", $level level" else "") + "." +
        (if (best.second > 0) " Best ${one(best)}." else "") + (if (worst.second < 0) " Heaviest ${one(worst)}." else "")
}

/**
 * One bar per day: up for a day that ended ahead, down for a day that ended behind. Heights share one (square-root) scale.
 * [says] is the chart as a sentence ([dayBarsSpoken]): a picture with no words is a hole in the page to a screen reader.
 */
@Composable
fun DayBars(days: List<Pair<String, Long>>, modifier: Modifier = Modifier, height: Dp = 96.dp, says: String = dayBarsSpoken(days)) {
    val c = LocalPb.current
    Canvas(modifier.fillMaxWidth().height(height).clearAndSetSemantics { contentDescription = says }) {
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
