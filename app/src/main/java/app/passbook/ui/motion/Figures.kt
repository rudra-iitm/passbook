package app.passbook.ui.motion

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import app.passbook.ui.Amount
import app.passbook.ui.LocalPb
import app.passbook.ui.Money
import app.passbook.ui.Spoken
import kotlin.math.abs
import kotlin.math.roundToInt

/** Timing of a rolling figure. [Default] is what ships; the playground compares others. */
data class RollSpec(val millis: Int = 420, val staggerMillis: Int = 28, val easing: androidx.compose.animation.core.Easing = Emphasized) {
    companion object {
        /** Material 3's emphasized-decelerate: arrives quickly and settles, so the new figure is readable almost at once. */
        val Emphasized = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
        val Default = RollSpec()
    }
}

/**
 * The characters of a figure as the app writes it: the whole rupees grouped the Indian way, with the sign and paise apart, so a
 * rolling figure and a still [Amount] say exactly the same thing. Kept public for its test.
 */
data class FigureParts(val sign: String, val whole: String, val paise: String?) {
    companion object {
        fun of(minor: Long, showPaise: Boolean, showSign: Boolean): FigureParts = FigureParts(
            sign = if (minor < 0) "−\u200A" else if (showSign && minor > 0) "+\u200A" else "",  // a hair space: a word space set the sign adrift at hero size
            whole = Money.groupIndian(if (showPaise) abs(minor) / 100 else Money.rupees(minor)),
            paise = if (showPaise) ".%02d".format(abs(minor) % 100) else null,
        )
    }

    /**
     * Which places differ between [before] and this, counted from the right (0 = units), so a figure that gains a digit rolls the
     * places that changed and slides the new one in, instead of shifting every digit one place.
     */
    fun changedFromRight(before: FigureParts): Set<Int> {
        val a = before.whole.reversed(); val b = whole.reversed()
        return (0 until maxOf(a.length, b.length)).filter { a.getOrNull(it) != b.getOrNull(it) }.toSet()
    }
}

/**
 * A money figure that changes in place. When [minor] changes, only the places that differ roll: up for a larger figure, down for a
 * smaller one, units first and each place a beat later, so the eye reads the change the way it reads an odometer. A figure never
 * shows a number that is not the old or the new one (a count-up passes through hundreds of amounts the ledger never held).
 *
 * The first figure a page shows appears at once; only a change rolls. With "remove animations" on it is a plain [Amount].
 * Read aloud as the amount, as [Amount] is. Digits are tabular so the figure's width does not wobble while it rolls; a figure too
 * wide for its slot is drawn smaller, never cut.
 */
@Composable
fun RollingAmount(
    minor: Long, style: TextStyle, modifier: Modifier = Modifier, showPaise: Boolean = false, showSign: Boolean = false,
    tint: Color? = null, spec: RollSpec = RollSpec.Default, still: Boolean = app.passbook.ui.reducedMotion(),
) {
    if (still) { Amount(minor, style, modifier, showSign = showSign, showPaise = showPaise, tint = tint); return }
    val c = LocalPb.current
    val parts = FigureParts.of(minor, showPaise, showSign)
    // The direction of the last change, worked out in the composition that sees it, so every place rolls the same way.
    val last = remember { object { var value = minor; var up = true } }
    if (last.value != minor) { last.up = minor > last.value; last.value = minor }
    val up = last.up
    val ink = style.copy(color = tint ?: c.ink, fontFeatureSettings = "tnum")
    val muted = ink.copy(color = tint ?: c.inkMuted, fontWeight = FontWeight.Medium)
    // Each place is its own run of text, so the style's tracking (tight, on the large figures) falls at a run's ends, where it is
    // trimmed, never between two digits. Each place is pulled in by it here instead, so a rolling figure is set as tightly as a still one.
    val track = with(androidx.compose.ui.platform.LocalDensity.current) {
        if (style.letterSpacing.isEm) (style.fontSize.toPx() * style.letterSpacing.value).roundToInt() else if (style.letterSpacing.isSp) style.letterSpacing.toPx().roundToInt() else 0
    }
    val tracked = if (track == 0) Modifier else Modifier.layout { m, cons ->
        val p = m.measure(cons)
        layout((p.width + track).coerceAtLeast(0), p.height) { p.place(0, 0) }
    }
    Row(
        modifier.shrinkToFit().clearAndSetSemantics { contentDescription = Spoken.amount(minor, showPaise, showSign) },
    ) {
        if (parts.sign.isNotEmpty()) BasicText(parts.sign, style = muted, modifier = Modifier.alignByBaseline())
        // Raised as the still figure raises it, so the two read the same.
        BasicText("₹", style = muted.copy(fontSize = style.fontSize * 0.55f), modifier = Modifier.alignByBaseline().graphicsLayer { translationY = -size.height * 0.55f })
        val chars = parts.whole
        chars.forEachIndexed { i, ch ->
            val fromRight = chars.length - 1 - i
            // Keyed by place, so the units stay the units when a figure gains a digit.
            androidx.compose.runtime.key(fromRight) {
                AnimatedContent(
                    targetState = ch,
                    modifier = Modifier.alignByBaseline().then(tracked),
                    transitionSpec = {
                        val delay = fromRight * spec.staggerMillis
                        val inT = tween<androidx.compose.ui.unit.IntOffset>(spec.millis, delay, spec.easing)
                        val dir = if (up) 1 else -1
                        (slideInVertically(inT) { h -> dir * h } + fadeIn(tween(spec.millis / 2, delay))) togetherWith
                            (slideOutVertically(tween(spec.millis, delay, spec.easing)) { h -> -dir * h } + fadeOut(tween(spec.millis / 2, delay))) using
                            SizeTransform(clip = true)
                    },
                    label = "place",
                ) { shown -> BasicText(shown.toString(), style = ink) }
            }
        }
        parts.paise?.let { BasicText(it, style = muted.copy(fontSize = style.fontSize * 0.6f), modifier = Modifier.alignByBaseline()) }
    }
}

/** Measures without a width limit and, if wider than the slot, draws the content scaled down to fit it, from its leading edge. */
private fun Modifier.shrinkToFit(): Modifier = layout { measurable, constraints ->
    val p = measurable.measure(constraints.copy(minWidth = 0, maxWidth = Constraints.Infinity))
    val max = constraints.maxWidth
    if (!constraints.hasBoundedWidth || p.width <= max) layout(p.width, p.height) { p.place(0, 0) }
    else {
        val s = max.toFloat() / p.width
        layout(max, (p.height * s).roundToInt()) { p.placeWithLayer(0, 0) { scaleX = s; scaleY = s; transformOrigin = TransformOrigin(0f, 0f) } }
    }
}

