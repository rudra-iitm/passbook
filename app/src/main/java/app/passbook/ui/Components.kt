package app.passbook.ui

import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.passbook.data.TxnRow
import kotlin.math.abs
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.focus.onFocusChanged

// ---- Text ----

@Composable
fun T(text: String, style: TextStyle, color: Color = LocalPb.current.ink, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE) {
    BasicText(text, modifier, style.copy(color = color), maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}

@Composable
fun Label(text: String, modifier: Modifier = Modifier) = T(text, PbType.cardTitle, LocalPb.current.inkMuted, modifier)

/**
 * Money. The whole-rupee digits carry the weight: the sign, the rupee symbol and the paise are
 * smaller and muted. Amounts are always ink; spending is never coloured.
 */
@Composable
fun Amount(minor: Long, style: TextStyle, modifier: Modifier = Modifier, showSign: Boolean = false, showPaise: Boolean = true, tint: Color? = null, suffix: String? = null) {
    val c = LocalPb.current
    val muted = SpanStyle(color = tint ?: c.inkMuted, fontWeight = FontWeight.Medium)
    val text = buildAnnotatedString {
        if (minor < 0) withStyle(muted) { append("− ") } else if (showSign && minor > 0) withStyle(muted) { append("+ ") }
        withStyle(muted.copy(fontSize = 0.55.em, baselineShift = BaselineShift(0.55f))) { append("₹") }
        append(Money.groupIndian(if (showPaise) abs(minor) / 100 else Money.rupees(minor)))   // with no paise shown, rounded, not cut
        if (showPaise) withStyle(muted.copy(fontSize = 0.6.em)) { append(".%02d".format(abs(minor) % 100)) }
        // Words after the figure ("owed", "a month") in the muted colour and the style's own weight, so the digits stay the subject.
        if (suffix != null) withStyle(SpanStyle(color = tint ?: c.inkMuted, fontWeight = style.fontWeight)) { append(suffix) }
    }
    // A figure that does not fit its slot is drawn smaller, never cut: a clipped amount reads as a different, smaller number.
    BasicText(text, modifier.semantics { contentDescription = Money.spoken(minor, showPaise) + (suffix ?: "") }, style.copy(color = tint ?: c.ink, fontFeatureSettings = if (style.fontSize.value >= 28f) null else "tnum"), maxLines = 1,
        autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = style.fontSize * 0.5f, maxFontSize = style.fontSize, stepSize = 1.sp))
}

/**
 * A figure that may not have been read yet. Until it has, the slot keeps its size and shows a quiet bar,
 * because a "₹0" drawn for a moment reads as a real balance.
 */
@Composable
fun PendingAmount(minor: Long?, style: TextStyle, modifier: Modifier = Modifier, showSign: Boolean = false, showPaise: Boolean = true) {
    if (minor != null) { Amount(minor, style, modifier, showSign, showPaise); return }
    val c = LocalPb.current
    Box(modifier.clearAndSetSemantics { contentDescription = "Loading" }, contentAlignment = Alignment.CenterStart) {
        Amount(0, style, Modifier.alpha(0f), showPaise = false)
        Box(Modifier.size(width = 72.dp, height = 12.dp).clip(CircleShape).breathe().background(c.surfaceRaised))
    }
}

// ---- Surfaces ----

@Composable
fun Card(modifier: Modifier = Modifier, padded: Boolean = true, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalPb.current
    // Material 3 card: tonal fill, no outline, no shadow. A tappable card also gives a little under the finger, which says
    // "this whole surface is the button" better than a ripple alone.
    val colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = c.glass, contentColor = c.ink)
    val shape = RoundedCornerShape(PbRadius.lg)
    val border = if (c.edge.alpha > 0f) androidx.compose.foundation.BorderStroke(1.dp, c.edge) else null
    val inner: @Composable ColumnScope.() -> Unit = { Column(if (padded) Modifier.padding(PbSpace.s4) else Modifier, content = content) }
    if (onClick != null) {
        val source = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
        androidx.compose.material3.Card(onClick = onClick, modifier = modifier.fillMaxWidth().pressScale(source), shape = shape, colors = colors, border = border, interactionSource = source, content = inner)
    } else androidx.compose.material3.Card(modifier = modifier.fillMaxWidth(), shape = shape, colors = colors, border = border, content = inner)
}

/** Shrinks a surface a touch while it is held and springs it back on release. Skipped when the phone asks for less motion. */
@Composable
fun Modifier.pressScale(source: androidx.compose.foundation.interaction.InteractionSource, pressed: Float = 0.975f): Modifier {
    val down = source.collectIsPressedAsStateCompat()
    val calm = reducedMotion()
    val scale = androidx.compose.animation.core.animateFloatAsState(if (down && !calm) pressed else 1f, PbMotion.spatialFast(), label = "press")
    return this.graphicsLayer { scaleX = scale.value; scaleY = scale.value }
}

@Composable
private fun androidx.compose.foundation.interaction.InteractionSource.collectIsPressedAsStateCompat(): Boolean {
    val state = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(this) {
        val live = HashSet<androidx.compose.foundation.interaction.PressInteraction.Press>()
        interactions.collect { i ->
            when (i) {
                is androidx.compose.foundation.interaction.PressInteraction.Press -> live += i
                is androidx.compose.foundation.interaction.PressInteraction.Release -> live -= i.press
                is androidx.compose.foundation.interaction.PressInteraction.Cancel -> live -= i.press
            }
            state.value = live.isNotEmpty()
        }
    }
    return state.value
}

/** True when the phone's "remove animations" setting is on (animator duration scale 0). Decorative motion checks this and stays still. */
@Composable
fun reducedMotion(): Boolean {
    val context = androidx.compose.ui.platform.LocalContext.current
    return androidx.compose.runtime.remember(context) {
        android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
}

/** Size changes on a spring rather than a fixed-length tween. */
fun Modifier.animateContentSizeSpring(): Modifier = animateContentSize(PbMotion.spatial())

@Composable
fun Rule(modifier: Modifier = Modifier) = Box(modifier.fillMaxWidth().height(1.dp).background(LocalPb.current.hairline))

@Composable
fun Field(label: String, value: String, modifier: Modifier = Modifier, caption: String? = null) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(PbSpace.s1)) {
        Label(label)
        T(value, PbType.bodyStrong)
        if (caption != null) T(caption, PbType.caption, LocalPb.current.inkMuted)
    }
}

// ---- Chips and pills ----

/** A set value. Sentence case, soft fill. */
@Composable
fun Chip(text: String, modifier: Modifier = Modifier, selected: Boolean = false, onClick: (() -> Unit)? = null) {
    val c = LocalPb.current
    Box(
        modifier.heightIn(min = 36.dp).clip(CircleShape).background(if (selected) c.ink else c.surfaceRaised)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) { T(text, PbType.control, if (selected) c.bg else c.ink, maxLines = 1) }
}

/** Stands exactly where a missing value will go, so gaps read as a to-do. */
@Composable
fun PromptChip(text: String, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val c = LocalPb.current
    Box(
        modifier.heightIn(min = 36.dp).clip(CircleShape)
            .dashedBorder(c.borderControl, 18.dp)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) { T("+ $text", PbType.control, c.inkMuted, maxLines = 1) }
}

private fun Modifier.dashedBorder(color: Color, radius: Dp): Modifier = drawBehind {
    val w = 1.dp.toPx()
    drawRoundRect(
        color, topLeft = Offset(w / 2, w / 2), size = Size(size.width - w, size.height - w),
        cornerRadius = CornerRadius(radius.toPx()),
        style = Stroke(width = w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))),
    )
}

enum class PillTone { Neutral, Ok, Stale, Error }

/** Names a state in a few words. Not tappable. */
@Composable
fun Pill(text: String, tone: PillTone = PillTone.Neutral, modifier: Modifier = Modifier) {
    val c = LocalPb.current
    val (bg, fg) = when (tone) {
        PillTone.Ok -> c.gainSoft to c.gain
        PillTone.Stale -> c.staleSoft to c.stale
        PillTone.Error -> c.lossSoft to c.loss
        PillTone.Neutral -> c.surfaceRaised to c.inkMuted
    }
    // Sentence case and small: a pill states a condition, it does not shout it.
    Row(
        modifier.heightIn(min = 24.dp).clip(CircleShape).background(bg).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(fg))
        T(text.replaceFirstChar { it.uppercase() }, PbType.caption.copy(fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp), fg, maxLines = 1)
    }
}

// ---- Rows ----

@Composable
fun ListRow(title: String, modifier: Modifier = Modifier, caption: String? = null, onClick: (() -> Unit)? = null, trailing: @Composable () -> Unit = {}) {
    Row(
        modifier.fillMaxWidth().heightIn(min = PbSpace.s8)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = PbSpace.s4, vertical = PbSpace.s3),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3),
    ) {
        Column(Modifier.weight(1f)) {
            T(title, PbType.bodyStrong)
            if (caption != null) T(caption, PbType.caption, LocalPb.current.inkMuted)
        }
        trailing()
        if (onClick != null) LineIcon(Glyph.Chevron, LocalPb.current.inkFaint, 20.dp)
    }
}

/** The unedited text a transaction came from. Mono means: this is what the bank sent. */
@Composable
fun SourceBlock(origin: String, text: String, modifier: Modifier = Modifier) {
    val c = LocalPb.current
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(PbRadius.md)).background(c.surfaceRaised).padding(horizontal = PbSpace.s4, vertical = PbSpace.s3), verticalArrangement = Arrangement.spacedBy(PbSpace.s1)) {
        Label(origin)
        T(text, PbType.source)
    }
}

@Composable
fun Banner(strong: String, rest: String, tone: PillTone = PillTone.Stale, modifier: Modifier = Modifier) {
    val c = LocalPb.current
    val (bg, fg) = when (tone) { PillTone.Ok -> c.gainSoft to c.gain; PillTone.Error -> c.lossSoft to c.loss; else -> c.staleSoft to c.stale }
    val text = buildAnnotatedString { withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(strong) }; append(" "); append(rest) }
    BasicText(text, modifier.fillMaxWidth().clip(RoundedCornerShape(PbRadius.md)).background(bg).padding(horizontal = PbSpace.s4, vertical = PbSpace.s3), PbType.caption.copy(color = fg))
}

// ---- Icons: simple outline glyphs drawn on a 24-unit grid ----

enum class Glyph { Plus, Home, List, Chart, Mail, Chevron, Back, Info, Search, Filter, Hourglass, Close, Copy, Clock, Person, Gear, Bank, CardIcon, Doc, Bell, Scan, Check, Alert,
    Lock, Target, Receipt, Calendar, History, Tag, Wallet, Archive, Trash, Image, Store, Contrast, Share, Ask }

@Composable
fun LineIcon(glyph: Glyph, color: Color, size: Dp = 24.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val u = this.size.minDimension / 24f
        val p = Path()
        fun m(x: Float, y: Float) = p.moveTo(x * u, y * u)
        fun l(x: Float, y: Float) = p.lineTo(x * u, y * u)
        when (glyph) {
            Glyph.Home -> { m(4f, 11f); l(12f, 4f); l(20f, 11f); l(20f, 20f); l(15f, 20f); l(15f, 14f); l(9f, 14f); l(9f, 20f); l(4f, 20f); p.close() }
            Glyph.List -> { m(8f, 6f); l(20f, 6f); m(8f, 12f); l(20f, 12f); m(8f, 18f); l(20f, 18f); m(4f, 6f); l(4.2f, 6f); m(4f, 12f); l(4.2f, 12f); m(4f, 18f); l(4.2f, 18f) }
            Glyph.Chart -> { m(4f, 17f); l(9f, 12f); l(13f, 16f); l(20f, 8f); m(15f, 8f); l(20f, 8f); l(20f, 13f) }
            Glyph.Mail -> { m(4f, 6f); l(20f, 6f); l(20f, 18f); l(4f, 18f); p.close(); m(4f, 7f); l(12f, 13f); l(20f, 7f) }
            Glyph.Chevron -> { m(9f, 6f); l(15f, 12f); l(9f, 18f) }
            Glyph.Back -> { m(19f, 12f); l(5f, 12f); m(11f, 6f); l(5f, 12f); l(11f, 18f) }
            Glyph.Search -> { p.addOval(androidx.compose.ui.geometry.Rect(4f * u, 4f * u, 16f * u, 16f * u)); m(14.5f, 14.5f); l(20f, 20f) }
            Glyph.Filter -> { m(4f, 7f); l(20f, 7f); m(7f, 12f); l(17f, 12f); m(10f, 17f); l(14f, 17f) }
            Glyph.Hourglass -> { m(7f, 4f); l(17f, 4f); m(7f, 20f); l(17f, 20f); m(8f, 4f); l(8f, 7f); l(12f, 12f); l(16f, 7f); l(16f, 4f); m(8f, 20f); l(8f, 17f); l(12f, 12f); l(16f, 17f); l(16f, 20f) }
            Glyph.Copy -> { m(9f, 9f); l(19f, 9f); l(19f, 20f); l(9f, 20f); p.close(); m(15f, 9f); l(15f, 4f); l(5f, 4f); l(5f, 15f); l(9f, 15f) }
            Glyph.Clock -> { p.addOval(androidx.compose.ui.geometry.Rect(3.5f * u, 3.5f * u, 20.5f * u, 20.5f * u)); m(12f, 7.5f); l(12f, 12f); l(15.5f, 14f) }
            Glyph.Person -> { p.addOval(androidx.compose.ui.geometry.Rect(8f * u, 4f * u, 16f * u, 12f * u)); m(4.5f, 20f); p.cubicTo(5f * u, 15f * u, 19f * u, 15f * u, 19.5f * u, 20f * u) }
            Glyph.Gear -> {
                p.addOval(androidx.compose.ui.geometry.Rect(9f * u, 9f * u, 15f * u, 15f * u))
                for (k in 0 until 8) { val a = Math.PI / 4 * k; val cx = kotlin.math.cos(a).toFloat(); val sy = kotlin.math.sin(a).toFloat(); m(12f + cx * 6.2f, 12f + sy * 6.2f); l(12f + cx * 8.6f, 12f + sy * 8.6f) }
            }
            Glyph.Bank -> { m(4f, 9f); l(12f, 4f); l(20f, 9f); p.close(); m(6.5f, 11.5f); l(6.5f, 17f); m(12f, 11.5f); l(12f, 17f); m(17.5f, 11.5f); l(17.5f, 17f); m(4f, 20f); l(20f, 20f) }
            Glyph.CardIcon -> { m(3.5f, 6f); l(20.5f, 6f); l(20.5f, 18f); l(3.5f, 18f); p.close(); m(3.5f, 10f); l(20.5f, 10f); m(7f, 14.5f); l(10.5f, 14.5f) }
            Glyph.Doc -> { m(6f, 3.5f); l(14f, 3.5f); l(18.5f, 8f); l(18.5f, 20.5f); l(6f, 20.5f); p.close(); m(9f, 12f); l(15.5f, 12f); m(9f, 16f); l(15.5f, 16f) }
            Glyph.Bell -> { m(4.5f, 17f); l(19.5f, 17f); m(6.5f, 17f); l(6.5f, 10.5f); p.cubicTo(6.5f * u, 2.5f * u, 17.5f * u, 2.5f * u, 17.5f * u, 10.5f * u); l(17.5f, 17f); m(10.5f, 20.5f); l(13.5f, 20.5f) }
            // A frame with a line across it: something being read.
            Glyph.Scan -> { m(4f, 9f); l(4f, 5f); l(8f, 5f); m(16f, 5f); l(20f, 5f); l(20f, 9f); m(20f, 15f); l(20f, 19f); l(16f, 19f); m(8f, 19f); l(4f, 19f); l(4f, 15f); m(7.5f, 12f); l(16.5f, 12f) }
            Glyph.Plus -> { m(12f, 5f); l(12f, 19f); m(5f, 12f); l(19f, 12f) }
            Glyph.Close -> { m(6f, 6f); l(18f, 18f); m(18f, 6f); l(6f, 18f) }
            // A padlock: the body, the shackle over it, and the keyhole.
            Glyph.Lock -> { m(5f, 11f); l(19f, 11f); l(19f, 20f); l(5f, 20f); p.close(); m(8f, 11f); l(8f, 8f); p.cubicTo(8f * u, 2.8f * u, 16f * u, 2.8f * u, 16f * u, 8f * u); l(16f, 11f); m(12f, 14.5f); l(12f, 16.5f) }
            // Rings around a centre: something aimed at.
            Glyph.Target -> { p.addOval(androidx.compose.ui.geometry.Rect(3.5f * u, 3.5f * u, 20.5f * u, 20.5f * u)); p.addOval(androidx.compose.ui.geometry.Rect(8f * u, 8f * u, 16f * u, 16f * u)); m(12f, 11.9f); l(12f, 12.1f) }
            // A till receipt with a torn foot: a bill.
            Glyph.Receipt -> { m(6f, 3.5f); l(18f, 3.5f); l(18f, 20.5f); l(16f, 19f); l(14f, 20.5f); l(12f, 19f); l(10f, 20.5f); l(8f, 19f); l(6f, 20.5f); p.close(); m(9f, 8f); l(15f, 8f); m(9f, 11.5f); l(15f, 11.5f); m(9f, 15f); l(12.5f, 15f) }
            Glyph.Calendar -> { m(4f, 6f); l(20f, 6f); l(20f, 20f); l(4f, 20f); p.close(); m(4f, 10f); l(20f, 10f); m(8f, 3.5f); l(8f, 7.5f); m(16f, 3.5f); l(16f, 7.5f) }
            // A clock face drawn as a returning arrow: what comes round again.
            Glyph.History -> { p.arcTo(androidx.compose.ui.geometry.Rect(4f * u, 4f * u, 20f * u, 20f * u), 180f, 290f, true); m(1.8f, 9.6f); l(4f, 12f); l(6.4f, 9.8f); m(12f, 8f); l(12f, 12f); l(14.8f, 13.8f) }
            Glyph.Tag -> { m(4f, 4f); l(12f, 4f); l(20f, 12f); l(12f, 20f); l(4f, 12f); p.close(); p.addOval(androidx.compose.ui.geometry.Rect(7.2f * u, 7.2f * u, 9.8f * u, 9.8f * u)) }
            Glyph.Wallet -> { m(3.5f, 7f); l(20.5f, 7f); l(20.5f, 19.5f); l(3.5f, 19.5f); p.close(); m(4.5f, 7f); l(15f, 4f); l(16f, 7f); m(15f, 11f); l(20.5f, 11f); l(20.5f, 15.5f); l(15f, 15.5f); p.close() }
            // A storage box with its lid: something kept safe.
            Glyph.Archive -> { m(3.5f, 5f); l(20.5f, 5f); l(20.5f, 9f); l(3.5f, 9f); p.close(); m(5f, 9f); l(5f, 19.5f); l(19f, 19.5f); l(19f, 9f); m(10f, 12.5f); l(14f, 12.5f) }
            Glyph.Trash -> { m(4f, 7f); l(20f, 7f); m(9f, 7f); l(9f, 4.5f); l(15f, 4.5f); l(15f, 7f); m(6f, 7f); l(7f, 20f); l(17f, 20f); l(18f, 7f); m(10f, 11f); l(10f, 16.5f); m(14f, 11f); l(14f, 16.5f) }
            Glyph.Image -> { m(4f, 5f); l(20f, 5f); l(20f, 19f); l(4f, 19f); p.close(); m(4f, 16f); l(9f, 11f); l(13f, 15f); l(15.5f, 12.5f); l(20f, 17f); p.addOval(androidx.compose.ui.geometry.Rect(14.5f * u, 7.5f * u, 17.5f * u, 10.5f * u)) }
            Glyph.Check -> { m(5.5f, 12.5f); l(10f, 17f); l(18.5f, 7.5f) }
            // An exclamation mark on its own: something wants a look.
            Glyph.Alert -> { m(12f, 5.5f); l(12f, 13.5f); m(12f, 18.2f); l(12f, 18.4f) }
            // A shopping bag: who the money went to.
            Glyph.Store -> { m(6f, 8f); l(18f, 8f); l(19f, 20f); l(5f, 20f); p.close(); m(9f, 10.5f); l(9f, 7f); p.cubicTo(9f * u, 3.2f * u, 15f * u, 3.2f * u, 15f * u, 7f * u); l(15f, 10.5f) }
            // A circle half shaded: light or dark.
            Glyph.Contrast -> { p.addOval(androidx.compose.ui.geometry.Rect(3.5f * u, 3.5f * u, 20.5f * u, 20.5f * u)); m(12f, 3.5f); l(12f, 20.5f); m(12f, 8f); l(19.2f, 8f); m(12f, 12f); l(20f, 12f); m(12f, 16f); l(19.2f, 16f) }
            // An arrow leaving a tray: what goes out from the phone.
            // A speech bubble with its tail at the lower left: a question asked.
            // A rounded speech bubble holding a row of three dots: the envelope's soft footprint and the list's bullets, so it reads as one of the tabs.
            Glyph.Ask -> { m(4f, 5f); l(20f, 5f); l(20f, 16.5f); l(12f, 16.5f); l(7.5f, 20f); l(8f, 16.5f); l(4f, 16.5f); p.close(); m(8.4f, 10.75f); l(8.6f, 10.75f); m(11.9f, 10.75f); l(12.1f, 10.75f); m(15.4f, 10.75f); l(15.6f, 10.75f) }
            Glyph.Share -> { m(4.5f, 13f); l(4.5f, 20f); l(19.5f, 20f); l(19.5f, 13f); m(12f, 15f); l(12f, 4f); m(7.5f, 8.5f); l(12f, 4f); l(16.5f, 8.5f) }
            Glyph.Info -> { p.addOval(androidx.compose.ui.geometry.Rect(3.5f * u, 3.5f * u, 20.5f * u, 20.5f * u)); m(12f, 11f); l(12f, 16.5f); m(12f, 7.6f); l(12f, 7.8f) }
        }
        // Glyphs made of straight segments get their corners rounded off, so the house, the envelope and the chart line read as soft shapes.
        val soft = glyph in setOf(Glyph.Home, Glyph.Mail, Glyph.Chart, Glyph.Chevron, Glyph.Back, Glyph.Copy, Glyph.Hourglass, Glyph.Bank, Glyph.CardIcon, Glyph.Doc,
            Glyph.Lock, Glyph.Receipt, Glyph.Calendar, Glyph.Tag, Glyph.Wallet, Glyph.Archive, Glyph.Trash, Glyph.Image, Glyph.Store, Glyph.Share, Glyph.Ask)
        drawPath(p, color, style = Stroke(width = 1.75f * u, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = if (soft) PathEffect.cornerPathEffect(2.6f * u) else null))
    }
}

/**
 * For a detail screen whose row is not in the database: the ledger is rebuilt on every sync, so a transaction or account that was open
 * can stop existing. False for the first moment (the row is still loading), then true, so the screen can say so instead of staying blank.
 */
@Composable
fun rememberMissing(found: Boolean): Boolean {
    val waited = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(Unit) { kotlinx.coroutines.delay(700); waited.value = true }
    return waited.value && !found
}

@Composable
fun GoneCard(what: String) {
    Card {
        T("This $what is no longer here", PbType.heading)
        Gap(PbSpace.s2)
        T("The ledger was rebuilt from your emails and statements since this page was opened. Go back and open it again from the list.", PbType.body, LocalPb.current.inkMuted)
    }
}

@Composable
fun Gap(h: Dp) = Spacer(Modifier.height(h))

@Composable
fun GapW(w: Dp) = Spacer(Modifier.width(w))

// ---- Explanations, kept out of the way ----

/**
 * A small "i" that opens a Material bottom sheet. What a figure includes and where it came from lives here,
 * so cards can show the figure alone.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun InfoButton(title: String, lines: List<String>, modifier: Modifier = Modifier) {
    val c = LocalPb.current
    val state = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val open = state.value
    androidx.compose.material3.IconButton(onClick = { state.value = true }, modifier = modifier.size(PbSpace.s8).semantics { contentDescription = "About: $title" }) {
        LineIcon(Glyph.Info, c.inkFaint, 20.dp)
    }
    if (open) androidx.compose.material3.ModalBottomSheet(onDismissRequest = { state.value = false }, containerColor = c.surface, contentColor = c.ink) {
        Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(start = PbSpace.s5, end = PbSpace.s5, bottom = PbSpace.s6), verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            T(title, PbType.section)
            lines.forEach { T(it, PbType.body, c.inkMuted) }
        }
    }
}

/** A plain row inside a grouped card: leading tile, two lines of text, and a value at the trailing edge. */
@Composable
fun ValueRow(
    title: String, subtitle: String?, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, subtitleColor: Color? = null,
    leading: (@Composable () -> Unit)? = null, onLongClick: (() -> Unit)? = null, below: (@Composable () -> Unit)? = null, trailing: @Composable () -> Unit = {},
) {
    val c = LocalPb.current
    val press = when {
        onLongClick != null && onClick != null -> Modifier.combinedClickable(role = Role.Button, onClick = onClick, onLongClick = onLongClick, onLongClickLabel = "Select")
        onClick != null -> Modifier.clickable(role = Role.Button, onClick = onClick)
        else -> Modifier
    }
    Row(
        modifier.fillMaxWidth().heightIn(min = 68.dp).then(press).padding(horizontal = PbSpace.s4, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3),
    ) {
        if (leading != null) leading()
        Column(Modifier.weight(1f)) {
            // Two lines each: at large text sizes a single line cuts fund names and the account a payment came from.
            T(title, PbType.bodyStrong.copy(fontWeight = FontWeight.SemiBold), maxLines = 2)
            if (subtitle != null) T(subtitle, PbType.caption, subtitleColor ?: c.inkMuted, maxLines = 2)
            if (below != null) below()
        }
        trailing()
    }
}

// ---- Buttons ----

@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    PrimaryButton(text, onClick, modifier, enabled, loading = false)
}

/**
 * The main action of a card: a Material 3 filled button. While [loading] it shows an indeterminate circular indicator
 * beside its label and cannot be pressed again; its width and height do not change. A page has one main action; any other
 * button of the same size is [second], drawn tonal so the two do not compete.
 */
@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, loading: Boolean, second: Boolean = false) {
    val c = LocalPb.current
    androidx.compose.material3.Button(
        onClick = onClick, enabled = enabled && !loading, modifier = modifier.fillMaxWidth().height(56.dp), shape = CircleShape,
        colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = if (second) c.surfaceRaised else c.ink, contentColor = if (second) c.ink else c.bg, disabledContainerColor = c.surfaceRaised, disabledContentColor = c.inkMuted),
    ) {
        if (loading) {
            PulseDots(c.inkMuted)
            GapW(PbSpace.s3)
        }
        androidx.compose.material3.Text(text, style = PbType.control, maxLines = 1)
    }
}

/** A quiet action: a Material 3 text button in the accent colour. */
@Composable
fun QuietButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, danger: Boolean = false) {
    val c = LocalPb.current
    androidx.compose.material3.TextButton(onClick = onClick, enabled = enabled, modifier = modifier.heightIn(min = PbSpace.s8),
        colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = if (danger) c.loss else c.accent, disabledContentColor = c.inkMuted)) {
        androidx.compose.material3.Text(text, style = PbType.control, maxLines = 1)
    }
}

/** One of a small set of exclusive choices: a Material 3 filter chip, filled when selected. Put the set in a row with selectableGroup(). */
@Composable
fun ChoiceChip(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, leading: (@Composable () -> Unit)? = null) {
    val c = LocalPb.current
    // A light tick under the finger when a chip is chosen. Review files a row with one of these, so filing ticks too.
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val tap: () -> Unit = { haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.SegmentTick); onClick() }
    if (leading != null) {
        // With a mark in front, the chip is laid out here rather than by Material's chip, whose icon slot is sized for an 18dp glyph
        // and sets a larger mark off-centre. The mark sits a little in from the rounded end and the name is centred on it.
        val fill = androidx.compose.animation.animateColorAsState(if (selected) c.ink else c.surfaceRaised, PbMotion.effects(), label = "chip-fill").value
        Row(
            modifier.height(44.dp).clip(CircleShape).background(fill).selectable(selected = selected, role = Role.RadioButton, onClick = tap).padding(start = 8.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            leading()
            T(text, PbType.control, if (selected) c.bg else c.ink, maxLines = 1)
        }
        return
    }
    androidx.compose.material3.FilterChip(
        selected = selected, onClick = tap, modifier = modifier.heightIn(min = 36.dp), shape = CircleShape, border = null,
        label = { androidx.compose.material3.Text(text, style = PbType.control, maxLines = 1, modifier = Modifier.padding(horizontal = 2.dp)) },
        colors = androidx.compose.material3.FilterChipDefaults.filterChipColors(
            containerColor = c.surfaceRaised, labelColor = c.ink, selectedContainerColor = c.ink, selectedLabelColor = c.bg,
        ),
    )
}

/**
 * Keeps a text field in sight while it is being typed in. A field scrolls itself into view when it takes focus, but the keyboard
 * then rises and shrinks the page under it (a phone on its side keeps only a strip), so the field is brought into view again each
 * time the keyboard settles at a new height while it has focus.
 */
@Composable
fun Modifier.keepInViewWhileTyping(): Modifier {
    val requester = androidx.compose.runtime.remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    var focused by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val ime = WindowInsets.ime
    val density = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.runtime.LaunchedEffect(focused) {
        if (!focused) return@LaunchedEffect
        androidx.compose.runtime.snapshotFlow { ime.getBottom(density) }.collectLatest {
            kotlinx.coroutines.delay(60)   // once the keyboard has stopped moving
            requester.bringIntoView()
        }
    }
    return this.bringIntoViewRequester(requester).onFocusChanged { focused = it.hasFocus }
}

/**
 * The body of a bottom sheet that has fields: it ends above the keyboard, its [content] scrolls, and its [actions] (Save and the
 * like) stay below the content and above the keyboard, so the button is never hidden while typing.
 */
@Composable
fun SheetForm(actions: @Composable ColumnScope.() -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.imePadding().padding(horizontal = PbSpace.s5).padding(bottom = PbSpace.s6)) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(PbSpace.s3), content = content)
        Column(Modifier.padding(top = PbSpace.s3), verticalArrangement = Arrangement.spacedBy(PbSpace.s3), content = actions)
    }
}

/** A text field for secrets and short entries: Material 3 outlined field themed from the tokens. */
@Composable
fun EntryField(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, secret: Boolean = false, number: Boolean = false) {
    androidx.compose.material3.OutlinedTextField(
        value = value, onValueChange = onChange, singleLine = true, modifier = modifier.fillMaxWidth().keepInViewWhileTyping(),
        label = { androidx.compose.material3.Text(label) }, textStyle = PbType.body, shape = RoundedCornerShape(PbRadius.md),
        visualTransformation = if (secret) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.None, autoCorrectEnabled = false,
            keyboardType = if (secret) androidx.compose.ui.text.input.KeyboardType.Password else if (number) androidx.compose.ui.text.input.KeyboardType.Decimal else androidx.compose.ui.text.input.KeyboardType.Text),
    )
}

/** Material 3 linear progress. With a [fraction] it is determinate; with null it shows work without claiming how much. */
@Composable
fun Progress(fraction: Float?, modifier: Modifier = Modifier, label: String = "Progress") {
    val c = LocalPb.current
    WavyBar(fraction, modifier.semantics { contentDescription = label })
}

/** Material 3 Expressive wavy linear progress: the wave runs while work is going on and flattens as a determinate bar fills. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun WavyBar(fraction: Float?, modifier: Modifier = Modifier) {
    val c = LocalPb.current
    val m = modifier.fillMaxWidth()
    if (fraction != null) androidx.compose.material3.LinearWavyProgressIndicator(progress = { fraction.coerceIn(0f, 1f) }, modifier = m, color = c.accent, trackColor = c.surfaceRaised)
    else androidx.compose.material3.LinearWavyProgressIndicator(modifier = m, color = c.accent, trackColor = c.surfaceRaised)
}

/**
 * A short wait with no measurable progress: one coin turning over and over, the same coin the sync's row is made of.
 * With the phone's animations off it lies still.
 */
@Composable
fun Loader(size: Dp = 24.dp, color: Color = LocalPb.current.accent, modifier: Modifier = Modifier) {
    val c = LocalPb.current
    val still = reducedMotion()
    val clock = androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    if (!still) androidx.compose.runtime.LaunchedEffect(Unit) {
        val start = androidx.compose.runtime.withFrameNanos { it }
        while (true) androidx.compose.runtime.withFrameNanos { clock.floatValue = (it - start) / 1e9f }
    }
    androidx.compose.foundation.Canvas(modifier.size(size)) {
        val t = clock.floatValue
        // Each turn eases out of rest and back into it, with a breath between turns.
        val beat = t / 0.9f
        val whole = kotlin.math.floor(beat)
        val part = ((beat - whole) / 0.72f).coerceAtMost(1f)
        val u = part * part * (3f - 2f * part)
        val phi = (whole + u) * Math.PI.toFloat()
        val tilt = kotlin.math.abs(kotlin.math.sin(phi))
        val r = this.size.minDimension * 0.40f * (1f + 0.12f * tilt)
        val w = r * kotlin.math.abs(kotlin.math.cos(phi))
        val back = androidx.compose.ui.graphics.lerp(c.bg, color, 0.35f)
        val rim = androidx.compose.ui.graphics.lerp(c.bg, color, 0.62f)
        val thick = r * 0.26f * tilt
        if (thick > 0.3f) drawOval(rim, androidx.compose.ui.geometry.Offset(center.x - w + thick, center.y - r), androidx.compose.ui.geometry.Size(w * 2, r * 2))
        drawOval(androidx.compose.ui.graphics.lerp(if (kotlin.math.cos(phi) >= 0f) color else back, rim, 0.3f * tilt), androidx.compose.ui.geometry.Offset(center.x - w, center.y - r), androidx.compose.ui.geometry.Size(w * 2, r * 2))
    }
}


// ---- Page furniture shared by the detail pages ----

/**
 * The one figure a page is about, set alone on the page and centred, as on Home: a quiet label, the figure, and whatever
 * qualifies it beneath. Cards below it carry the detail.
 */
@Composable
fun PageHero(label: String, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null, below: @Composable ColumnScope.() -> Unit = {}, figure: @Composable () -> Unit) {
    val c = LocalPb.current
    Column(modifier.fillMaxWidth().padding(top = PbSpace.s3, bottom = PbSpace.s4), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            T(label, PbType.control, c.inkMuted, maxLines = 1)
            if (trailing != null) trailing()
        }
        Box(Modifier.padding(top = PbSpace.s1, start = PbSpace.s2, end = PbSpace.s2)) { figure() }
        below()
    }
}

/** A change, in a pill: [up] true is a gain, false a loss, null neither. The words after it are plain. */
@Composable
fun DeltaPill(strong: String, rest: String? = null, up: Boolean? = null, modifier: Modifier = Modifier) {
    val c = LocalPb.current
    val (fill, ink) = when (up) { true -> c.gainSoft to c.gain; false -> c.lossSoft to c.loss; null -> c.surfaceRaised to c.ink }
    Row(modifier.clip(CircleShape).background(fill).padding(horizontal = PbSpace.s3, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        T(strong, PbType.caption.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"), ink, maxLines = 1)
        if (rest != null) T("  $rest", PbType.caption, c.ink.copy(alpha = 0.78f), maxLines = 1)
    }
}

/** A line icon on a tile tinted with its own hue: the leading mark of a settings or navigation row. */
@Composable
fun IconTile(glyph: Glyph, hue: Color, size: Dp = 40.dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(size / 3.4f)).background(hue.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) { LineIcon(glyph, hue, size * 0.55f) }
}

/** A page with nothing on it yet: a mark, what will be here, and the one thing to do about it, centred in the space a list would fill. */
@Composable
fun EmptyState(glyph: Glyph, title: String, text: String, hue: Color = LocalPb.current.accent, action: (@Composable () -> Unit)? = null) {
    val c = LocalPb.current
    Column(Modifier.fillMaxWidth().padding(horizontal = PbSpace.s5).padding(top = PbSpace.s8, bottom = PbSpace.s5), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(88.dp).clip(CircleShape).background(hue.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) { LineIcon(glyph, hue, 36.dp) }
        Gap(PbSpace.s5)
        BasicText(title, style = PbType.section.copy(color = c.ink, textAlign = androidx.compose.ui.text.style.TextAlign.Center))
        Gap(PbSpace.s2)
        BasicText(text, style = PbType.body.copy(color = c.inkMuted, textAlign = androidx.compose.ui.text.style.TextAlign.Center))
        if (action != null) { Gap(PbSpace.s5); action() }
    }
}

/** One fact on a detail page: what it is on the left in plain words, its value on the right, and a copy button when [copy] is given. */
/** A [DetailLine] whose value is money: whole rupees, set like every other figure. */
@Composable
fun DetailAmount(label: String, minor: Long) {
    val c = LocalPb.current
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
        // A long label wraps under itself rather than being cut off; the value beside it stays on one line.
        T(label, PbType.body, c.inkMuted, Modifier.weight(1f).padding(end = PbSpace.s3), maxLines = 3)
        Amount(minor, PbType.figure, showPaise = false)
    }
}

/**
 * Copies [text] marked as sensitive: from Android 13 the system's copy preview and keyboards' clipboard suggestions do not show it.
 * Everything Passbook lets the owner copy (references, account details, answers about their money) is theirs alone.
 */
// EXTRA_IS_SENSITIVE is a string constant copied in at build time; before Android 13 the system does not look for it, and the copy is a plain one.
@android.annotation.SuppressLint("InlinedApi")
fun copySensitive(context: android.content.Context, label: String, text: String) {
    val clip = android.content.ClipData.newPlainText(label, text).apply {
        description.extras = android.os.PersistableBundle().apply { putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true) }
    }
    (context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(clip)
}

@Composable
fun DetailLine(label: String, value: String, copy: String? = null, valueColor: Color? = null) {
    val c = LocalPb.current
    val context = androidx.compose.ui.platform.LocalContext.current
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
        // A long label wraps under itself rather than being cut off; the value beside it stays on one line.
        T(label, PbType.body, c.inkMuted, Modifier.weight(1f).padding(end = PbSpace.s3), maxLines = 3)
        T(value, PbType.bodyStrong.copy(fontFeatureSettings = "tnum"), valueColor ?: c.ink, maxLines = 1)
        if (copy != null) androidx.compose.material3.IconButton(onClick = { copySensitive(context, label, copy) }, modifier = Modifier.size(PbSpace.s8).semantics { contentDescription = "Copy ${label.lowercase()}" }) { LineIcon(Glyph.Copy, c.inkMuted, 18.dp) }
    }
}

/**
 * Three dots that swell one after another: "working" inside a button, where a spinner would crowd the label.
 * In the label's own colour, so it keeps the button's contrast. Still when the phone asks for less motion.
 */
@Composable
fun PulseDots(color: Color, dot: Dp = 6.dp) {
    val still = reducedMotion()
    val t = if (still) 0.5f else androidx.compose.animation.core.rememberInfiniteTransition(label = "dots")
        .animateFloat(0f, 1f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1050, easing = androidx.compose.animation.core.LinearEasing)), label = "dots-t").value
    Row(Modifier.clearAndSetSemantics { }, horizontalArrangement = Arrangement.spacedBy(dot * 0.7f), verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { i ->
            // Each dot peaks a fifth of a cycle after the one before it.
            val phase = ((t - i * 0.18f) % 1f + 1f) % 1f
            val k = if (still) 0.6f else (1f - kotlin.math.abs(phase - 0.25f) / 0.25f).coerceIn(0f, 1f)
            Box(Modifier.size(dot).graphicsLayer { val s = 0.7f + 0.5f * k; scaleX = s; scaleY = s; alpha = 0.4f + 0.6f * k }.clip(CircleShape).background(color))
        }
    }
}

/** The Passbook mark, as on the app icon: a rounded indigo tile with a white stem and a periwinkle bowl. */
@Composable
fun PassbookMark(size: Dp = 56.dp, modifier: Modifier = Modifier) {
    androidx.compose.foundation.Canvas(modifier.size(size).clearAndSetSemantics { }) {
        val s = this.size.minDimension
        drawRoundRect(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFF4A43E0), Color(0xFF1A1766))), cornerRadius = androidx.compose.ui.geometry.CornerRadius(s * 0.26f))
        val k = s / 512f; val w = 62f * k
        val bowl = androidx.compose.ui.graphics.Path().apply {
            moveTo(189f * k, 153f * k); lineTo(262f * k, 153f * k)
            arcTo(androidx.compose.ui.geometry.Rect(186f * k, 153f * k, 338f * k, 305f * k), -90f, 180f, false); lineTo(250f * k, 305f * k)
        }
        drawPath(bowl, Color(0xFFA9B2FF), style = androidx.compose.ui.graphics.drawscope.Stroke(w, cap = androidx.compose.ui.graphics.StrokeCap.Round))
        drawLine(Color.White, androidx.compose.ui.geometry.Offset(189f * k, 153f * k), androidx.compose.ui.geometry.Offset(189f * k, 359f * k), w, androidx.compose.ui.graphics.StrokeCap.Round)
    }
}

// ---- Shared elements: a thing on one page that travels to become the same thing on the next ----

/** Set around the navigation host, and by each page that takes part. Absent in previews and on pages that do not take part. */
@OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)
val LocalShared = androidx.compose.runtime.compositionLocalOf<androidx.compose.animation.SharedTransitionScope?> { null }
val LocalPageScope = androidx.compose.runtime.compositionLocalOf<androidx.compose.animation.AnimatedVisibilityScope?> { null }

/** The last transaction row that was tapped, so its page can draw the first frame with it instead of waiting for the database. */
object TxnPeek { var row: app.passbook.data.TxnRow? = null }

/**
 * Marks this as the same object as whatever carries [key] on the page being left or entered: on navigation it travels from its
 * old place and size to its new one on a spring, rather than one fading out as another fades in. Without a host it does nothing.
 */
@OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.shared(key: String): Modifier {
    val host = LocalShared.current ?: return this
    val page = LocalPageScope.current ?: return this
    if (reducedMotion()) return this
    return with(host) { this@shared.sharedElement(rememberSharedContentState(key), page, boundsTransform = { _, _ -> androidx.compose.animation.core.spring(dampingRatio = 0.86f, stiffness = 380f) }) }
}
