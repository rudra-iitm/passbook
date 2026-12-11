package app.passbook.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** One real observation. [x] is its position along the time range, 0..1; [y] is the value in paise. */
data class ChartPoint(val x: Float, val y: Long)

private val Gutter = 28.dp
private val PlotPad = 8.dp

/**
 * The scale of a chart measured from ₹0 ([LineChart]), worked out apart from the drawing so it is tested. [zero] is where ₹0 sits,
 * as a fraction of the plot height from the top; [rise] is how far above it a value sits, as a fraction of that height (below it
 * when negative). The scale always takes in ₹0, so one point is as good as many: it stands its own value above or below the line.
 * With nothing to scale by (no points, or every point at ₹0) the line is centred and nothing rises; no range of nothing is divided by.
 */
internal class ZeroScale(values: List<Long>) {
    private val lo = minOf(0L, values.minOrNull() ?: 0L)
    private val hi = maxOf(0L, values.maxOrNull() ?: 0L)
    private val range = hi.toFloat() - lo.toFloat()
    val zero: Float = if (range > 0f) hi / range else 0.5f
    fun rise(value: Long): Float = if (range > 0f) value / range else 0f
}

/**
 * A line over a soft area, measured from a dashed ₹0 line. Only the given points are drawn and they are
 * joined by straight segments; nothing is smoothed or filled in. The height is fixed, and with no points
 * the ₹0 line is drawn alone, so the card does not move when data arrives. One point is a dot at its value
 * over the ₹0 line, named once beneath it.
 *
 * [startLabel] and [endLabel] name the first and last point; [emptyText] is shown when the period is
 * known to have nothing in it (leave null while loading).
 */
@Composable
fun LineChart(
    points: List<ChartPoint>, startLabel: String?, endLabel: String?, description: String,
    modifier: Modifier = Modifier, height: Dp = 132.dp, emptyText: String? = null,
) {
    val c = LocalPb.current
    // Where ₹0 sits, as a fraction of the plot height from the top. Centred until there is something to scale by.
    val scale = remember(points) { ZeroScale(points.map { it.y }) }
    val zero by animateFloatAsState(scale.zero, tween(300), label = "zero")
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(points) {
        if (points.isEmpty()) reveal.snapTo(0f) else { reveal.snapTo(0f); reveal.animateTo(1f, tween(450)) }
    }
    val plot = height - PlotPad * 2

    Column(modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = description }) {
        Box(Modifier.fillMaxWidth().height(height)) {
            T("₹0", PbType.label, c.inkFaint, Modifier.width(Gutter).offset(y = PlotPad + plot * zero - 7.dp), maxLines = 1)
            Canvas(Modifier.fillMaxSize().padding(start = Gutter)) {
                val pad = PlotPad.toPx()
                val h = size.height - pad * 2
                val dotR = 4.dp.toPx()
                val left = dotR; val w = size.width - dotR * 2
                val zeroY = pad + h * zero
                drawLine(c.borderControl.copy(alpha = 0.6f), Offset(0f, zeroY), Offset(size.width, zeroY), 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())))
                if (points.isEmpty()) return@Canvas
                fun pos(p: ChartPoint) = Offset(left + w * p.x.coerceIn(0f, 1f), zeroY - scale.rise(p.y) * h)
                val at = points.map(::pos)
                clipRect(right = size.width * reveal.value) {
                    if (at.size > 1) {
                        val line = Path().apply { moveTo(at[0].x, at[0].y); at.drop(1).forEach { lineTo(it.x, it.y) } }
                        val area = Path().apply { addPath(line); lineTo(at.last().x, zeroY); lineTo(at[0].x, zeroY); close() }
                        drawPath(area, androidx.compose.ui.graphics.Brush.verticalGradient(listOf(c.accent.copy(alpha = 0.22f), c.accent.copy(alpha = 0.03f)), startY = at.minOf { it.y }, endY = zeroY.coerceAtLeast(at.minOf { it.y } + 1f)))
                        drawPath(line, c.accent, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))

                    }
                    drawCircle(c.bg, dotR + 2.dp.toPx(), at.last()); drawCircle(c.accent, dotR, at.last())
                }
            }
            if (emptyText != null && points.isEmpty()) {
                T(emptyText, PbType.caption, c.inkMuted, Modifier.align(Alignment.TopCenter).padding(start = Gutter, top = PbSpace.s4))
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = Gutter, top = PbSpace.s1)) {
            // One point is one day: named once, in the middle, not at both ends of an axis that runs from a day to itself.
            if (points.size == 1) T(startLabel ?: endLabel ?: " ", PbType.caption.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center), c.inkMuted, Modifier.weight(1f), maxLines = 1)
            else {
                T(startLabel ?: " ", PbType.caption, c.inkMuted, Modifier.weight(1f), maxLines = 1)
                T(endLabel ?: " ", PbType.caption, c.inkMuted, maxLines = 1)
            }
        }
    }
}

/** A small arrow that says which way money moved: into the account (down-left) or out of it (up-right). */
@Composable
fun FlowArrow(incoming: Boolean, color: Color, modifier: Modifier = Modifier, size: Dp = 14.dp) {
    Canvas(modifier.size(size)) {
        val s = this.size.minDimension
        val a = s * 0.2f; val b = s * 0.8f
        val p = Path()
        if (incoming) { p.moveTo(b, a); p.lineTo(a, b); p.moveTo(a, s * 0.4f); p.lineTo(a, b); p.lineTo(s * 0.6f, b) }
        else { p.moveTo(a, b); p.lineTo(b, a); p.moveTo(s * 0.4f, a); p.lineTo(b, a); p.lineTo(b, s * 0.6f) }
        drawPath(p, color, style = Stroke(s * 0.13f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
