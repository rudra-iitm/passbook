package app.passbook.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.atan2
import kotlin.math.sqrt

/** The arithmetic of a donut, apart from the drawing so it is tested: where each slice starts and ends, and which one a tap is on. */
object DonutMath {
    /** Each slice's start and sweep in degrees, clockwise from twelve o'clock. Slices of nothing take no room. */
    fun arcs(values: List<Long>): List<Pair<Float, Float>> {
        val total = values.filter { it > 0 }.sum().toFloat()
        var at = 0f
        return values.map { v -> val sweep = if (total <= 0f || v <= 0) 0f else v / total * 360f; (at to sweep).also { at += sweep } }
    }

    /** The slice under a point [dx], [dy] from the centre, or null in the hole or outside the ring ([inner] to [outer], as radii). */
    fun sliceAt(values: List<Long>, dx: Float, dy: Float, inner: Float, outer: Float): Int? {
        val r = sqrt(dx * dx + dy * dy)
        if (r < inner || r > outer) return null
        // Clockwise from twelve o'clock, as the arcs are drawn.
        val deg = ((Math.toDegrees(atan2(dx.toDouble(), -dy.toDouble())) + 360.0) % 360.0).toFloat()
        return arcs(values).indexOfFirst { (start, sweep) -> sweep > 0f && deg >= start && deg < start + sweep }.takeIf { it >= 0 }
    }

    /** A whole-number share, half up; never "0%" for a slice that has something. */
    fun percent(v: Long, total: Long): Int = if (total <= 0 || v <= 0) 0 else maxOf(1, Math.round(v * 100.0 / total).toInt())

    /**
     * The ring in words, from the figures it is drawn from: what its centre shows (the total under [centreLabel], or the slice
     * [chosen]), then each slice's name, amount and share. "Chart of shares. In all, 9,000 rupees. Groceries, 6,000 rupees, 67
     * percent; Travel, 3,000 rupees, 33 percent."
     */
    fun spoken(slices: List<Pair<String, Long>>, chosen: Int?, centreLabel: String): String {
        val total = slices.sumOf { it.second }
        val on = chosen?.let { slices.getOrNull(it) }
        val centre = if (on != null) "${on.first} chosen, ${Spoken.amount(on.second)}, ${percent(on.second, total)} percent of ${Spoken.amount(total)}" else "$centreLabel, ${Spoken.amount(total)}"
        val each = slices.joinToString("; ") { (name, minor) -> "$name, ${Spoken.amount(minor)}, ${percent(minor, total)} percent" }
        return "Chart of shares. $centre." + if (each.isEmpty()) "" else " $each."
    }
}

data class Slice(val label: String, val minor: Long, val color: Color)

/**
 * Shares of a whole as a ring, drawn with the app's own Canvas and colours. Tapping a slice chooses it (tapping it again, or the hole,
 * lets go); the centre says the chosen slice's amount and share, or the total. Read aloud in one stop ([DonutMath.spoken]): what the
 * centre shows, then every slice with its amount and share. The list beside it chooses too, for anyone who cannot aim at a slice.
 */
@Composable
fun Donut(slices: List<Slice>, selected: Int?, onSelect: (Int?) -> Unit, modifier: Modifier = Modifier, diameter: Dp = 184.dp, centreLabel: String = "In all") {
    val c = LocalPb.current
    val total = slices.sumOf { it.minor }
    val values = slices.map { it.minor }
    val words = DonutMath.spoken(slices.map { it.label to it.minor }, selected, centreLabel)
    // The ring is a drawing and the words at its centre are part of it: all of it is said here, once, and none of it piece by piece.
    Box(modifier.size(diameter).clearAndSetSemantics { contentDescription = words }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(diameter).pointerInput(values) {
            detectTapGestures { p ->
                val outer = size.width / 2f; val inner = outer - 34.dp.toPx()
                val hit = DonutMath.sliceAt(values, p.x - outer, p.y - outer, inner, outer)
                onSelect(if (hit == null || hit == selected) null else hit)
            }
        }) {
            val stroke = 26.dp.toPx(); val wide = 34.dp.toPx()
            val inset = wide / 2f
            val box = Size(size.width - wide, size.height - wide)
            if (total <= 0) { drawArc(c.surfaceRaised, 0f, 360f, false, Offset(inset, inset), box, style = Stroke(stroke)); return@Canvas }
            DonutMath.arcs(values).forEachIndexed { i, (start, sweep) ->
                if (sweep <= 0f) return@forEachIndexed
                val on = selected == i
                val gap = if (sweep > 4f) 1.2f else 0f
                drawArc(slices[i].color.copy(alpha = if (selected == null || on) 1f else 0.3f), start - 90f + gap / 2, sweep - gap, false, Offset(inset, inset), box,
                    style = Stroke(if (on) wide else stroke, cap = StrokeCap.Butt))
            }
        }
        Column(Modifier.padding(horizontal = 44.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val s = selected?.let { slices.getOrNull(it) }
            T(s?.label ?: centreLabel, PbType.caption.copy(textAlign = TextAlign.Center), c.inkMuted, maxLines = 2)
            Amount(s?.minor ?: total, PbType.heading.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), showPaise = false)
            if (s != null) T("${DonutMath.percent(s.minor, total)}%", PbType.caption.copy(fontFeatureSettings = "tnum"), c.inkMuted, maxLines = 1)
        }
    }
}
