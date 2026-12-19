package app.passbook.ui.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.passbook.ui.LocalPb
import app.passbook.ui.PbColors
import app.passbook.ui.PbMotion

/**
 * One shape language for "how sure is this", after Linear's status icons (docs/MOTION_RESEARCH.md): a ring whose fill is the
 * progress. Dashed and empty is "nothing has checked this yet"; a ring filling is "checked in part"; a filled disc with a tick is
 * "confirmed"; a cross is "left out". The shape says the state before the colour does, so it reads without colour too.
 */
enum class Assurance(val fill: Float, val mark: Mark, val dashed: Boolean, val words: String) {
    /** Only the alert has been read; no statement covers this day yet. */
    Unchecked(0f, Mark.None, dashed = true, words = "Not checked against a statement yet"),
    /** Something needs the owner: a choice the rules would not make alone. */
    NeedsLook(0f, Mark.None, dashed = false, words = "Needs a look"),
    /** Checked in part: a statement covers it but has not been shown to add up. */
    Partial(0.5f, Mark.None, dashed = false, words = "In a statement that does not add up yet"),
    /** On the bank's own statement, and that statement adds up. */
    Confirmed(1f, Mark.Tick, dashed = false, words = "Confirmed by the bank statement"),
    /** Left out of the totals: a statement proved it did not happen, or the owner said so. */
    LeftOut(0f, Mark.Cross, dashed = false, words = "Left out of the totals");

    enum class Mark { None, Tick, Cross }

    fun color(c: PbColors): Color = when (this) {
        Unchecked -> c.inkFaint
        NeedsLook -> c.stale
        Partial -> c.stale
        Confirmed -> c.gain
        LeftOut -> c.inkFaint
    }
}

/**
 * The glyph for [state], [size] across. A change of state is shown, not cut to: the ring fills on a spring and the tick draws
 * itself after it, so a payment that becomes confirmed during a sync visibly becomes so. With "remove animations" on it changes at
 * once. Read aloud as the state's words.
 */
@Composable
fun AssuranceGlyph(state: Assurance, modifier: Modifier = Modifier, size: Dp = 16.dp, still: Boolean = app.passbook.ui.reducedMotion(),
    /** False where words beside the glyph already say its state, so a screen reader does not hear it twice. */
    spoken: Boolean = true) {
    val c = LocalPb.current
    val color = state.color(c)
    val fill by animateFloatAsState(state.fill, if (still) tween(0) else spring(dampingRatio = 0.85f, stiffness = 380f), label = "fill")
    // The mark draws from nothing each time the state's mark changes, a beat after the fill has mostly arrived.
    val markDraw = remember(state.mark) { Animatable(if (still || state.mark == Assurance.Mark.None) 1f else 0f) }
    LaunchedEffect(state.mark, still) { if (!still && markDraw.value < 1f) markDraw.animateTo(1f, tween(PbMotion.medium, delayMillis = 90, easing = PbMotion.standard)) }
    val tint by androidx.compose.animation.animateColorAsState(color, PbMotion.effects(), label = "tint")
    val onFill = c.bg
    Canvas(modifier.size(size).then(if (spoken) Modifier.semantics { contentDescription = state.words } else Modifier)) {
        val stroke = (size.toPx() / 10f).coerceAtLeast(1.25f)
        val r = this.size.minDimension / 2f - stroke / 2f
        val center = Offset(this.size.width / 2f, this.size.height / 2f)
        val dash = if (state.dashed) PathEffect.dashPathEffect(floatArrayOf(r * 0.42f, r * 0.36f)) else null
        drawCircle(tint, r, center, style = Stroke(stroke, pathEffect = dash))
        if (fill > 0f) {
            val inner = r - stroke * 1.4f
            if (fill >= 0.999f) drawCircle(tint, r, center)
            else drawArc(tint, -90f, 360f * fill, useCenter = true, topLeft = Offset(center.x - inner, center.y - inner), size = Size(inner * 2, inner * 2))
        }
        val p = markDraw.value
        when (state.mark) {
            Assurance.Mark.Tick -> trimmed(Path().apply {
                moveTo(center.x - r * 0.42f, center.y + r * 0.02f); lineTo(center.x - r * 0.10f, center.y + r * 0.34f); lineTo(center.x + r * 0.46f, center.y - r * 0.30f)
            }, p)?.let { drawPath(it, if (fill >= 0.999f) onFill else tint, style = Stroke(stroke * 1.15f, cap = StrokeCap.Round)) }
            Assurance.Mark.Cross -> {
                val a = r * 0.36f
                trimmed(Path().apply { moveTo(center.x - a, center.y - a); lineTo(center.x + a, center.y + a) }, (p * 2f).coerceAtMost(1f))?.let { drawPath(it, tint, style = Stroke(stroke, cap = StrokeCap.Round)) }
                trimmed(Path().apply { moveTo(center.x + a, center.y - a); lineTo(center.x - a, center.y + a) }, (p * 2f - 1f).coerceIn(0f, 1f))?.let { drawPath(it, tint, style = Stroke(stroke, cap = StrokeCap.Round)) }
            }
            Assurance.Mark.None -> Unit
        }
    }
}

/** The first [fraction] of [path], or null for none of it. */
private fun trimmed(path: Path, fraction: Float): Path? {
    if (fraction <= 0f) return null
    if (fraction >= 1f) return path
    val m = PathMeasure().apply { setPath(path, false) }
    return Path().also { m.getSegment(0f, m.length * fraction, it, true) }
}
