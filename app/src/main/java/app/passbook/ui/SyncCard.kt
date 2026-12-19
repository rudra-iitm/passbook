package app.passbook.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.passbook.ui.workflow.Mark
import app.passbook.ui.workflow.drawMarkAt

/**
 * The Gmail sync as one ordinary card that keeps its size and shape from start to finish. Chosen from three concepts tried in the
 * debug sync lab (a rail of the four parts, a pipeline of mail to ledger, and the page's own figures doing the counting): this keeps
 * the third's idea, that the figures the owner cares about are the progress, with the first's rail as the card's own divider.
 *
 * - The header says what is happening: the service's mark (Gmail, then the statements' or the ledger's), a title and one line.
 *   Words change by sliding, so a new state reads as the same card moving on rather than a new screen.
 * - The divider is the progress. At rest it is a hairline; while a run goes it parts into the run's four parts, each filling as its
 *   work is counted; a finished run fills it in green and it closes back into the hairline. A stopped run leaves it showing where.
 * - Under it, the figures (emails read, transactions, statements that add up) change where they are, digit by digit, as the run
 *   really moves them. Nothing is drawn that the sync has not reported.
 *
 * It is drawn as [Card] is, so it is a card of the page and not a widget on it.
 */
internal data class SyncCard(
    val title: String,
    val caption: String,
    val mark: Mark,
    val badge: Badge,
    /** The button at rest, or null while a run goes or a finished run's end is shown. */
    val action: String?,
    /** The part of the run going on, in [SourcesHero.stages]; null at rest. */
    val stage: Int? = null,
    /** How far through [stage]; null when the part is not counted. */
    val fraction: Float? = null,
    /** A run that stopped: the part it stopped in. */
    val stoppedAt: Int? = null,
    /** A run that just finished: the divider is full, in green. */
    val finished: Boolean = false,
    /** The caption is something the owner has to do. */
    val attention: Boolean = false,
) {
    enum class Badge { None, Tick, Attention }
}

/**
 * The card for the sync's state. [counted]: the part's work counted so far, as done to total. [finished]: a finished run's end is
 * being shown, with [added] transactions when known. [stoppedAt]: the part a run stopped in, when it stopped.
 */
internal fun syncCardOf(
    hero: SourcesHero.State, caption: String, attention: Boolean, action: String?, counted: Pair<Int, Int>?,
    finished: Boolean, added: Int?, stoppedAt: Int? = null, parsing: Boolean = false,
): SyncCard {
    val stage = hero.stage
    return when {
        stage != null -> {
            val s = stage.coerceIn(0, SourcesHero.stages.lastIndex)
            val connecting = s == 0 && counted == null && hero.fraction == null && hero.caption.startsWith("Asking Google")
            SyncCard(if (connecting) "Connecting" else SourcesHero.stages[s], hero.caption, SyncCoins.mark(s, parsing), SyncCard.Badge.None, null,
                stage = s, fraction = hero.fraction ?: counted?.takeIf { it.second > 0 }?.let { it.first.toFloat() / it.second })
        }
        finished -> SyncCard(
            when { added == null || added <= 0 -> "Nothing new"; added == 1 -> "1 new transaction"; else -> "$added new transactions" },
            "Synced just now", Mark.Gmail, SyncCard.Badge.Tick, null, finished = true,
        )
        else -> SyncCard(hero.title, caption, Mark.Gmail,
            when { attention -> SyncCard.Badge.Attention; hero.title == SourcesHero.UP_TO_DATE -> SyncCard.Badge.Tick; else -> SyncCard.Badge.None },
            action, stoppedAt = stoppedAt, attention = attention)
    }
}

/** The names of the banks read, in a few words beside their logos: "Kaveri, Sahyadri +1". Null when none is known. */
internal fun bankLine(banks: List<String>): String? {
    if (banks.isEmpty()) return null
    val short = banks.map { it.removeSuffix(" Bank").trim() }
    return short.take(2).joinToString(", ") + if (short.size > 2) " +${short.size - 2}" else ""
}

/**
 * Draws [card]. [spoken] is what a screen reader hears while a run goes; [onAction] is the button at rest. [figures], when given, is
 * the row of figures under the divider (see [SyncFigure]).
 */
@Composable
internal fun SyncCardView(card: SyncCard, spoken: String, onAction: () -> Unit, modifier: Modifier = Modifier, figures: (@Composable RowScope.() -> Unit)? = null) {
    val c = LocalPb.current
    val running = card.stage != null
    Card(modifier, padded = false) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 80.dp).padding(horizontal = PbSpace.s4, vertical = PbSpace.s3)
                .then(if (running) Modifier.clearAndSetSemantics { contentDescription = spoken; liveRegion = LiveRegionMode.Polite } else Modifier),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3),
        ) {
            BadgedMark(card.mark, card.badge, 44.dp)
            Column(Modifier.weight(1f)) {
                SlideText(card.title, PbType.heading.copy(fontWeight = FontWeight.SemiBold), c.ink, Modifier.semantics { heading() })
                SlideText(card.caption, PbType.caption, if (card.attention) c.stale else c.inkMuted)
            }
            // The same place holds the button at rest and how far through the run is while it goes, so nothing beside it moves.
            AnimatedContent(card.action to card.stage, transitionSpec = { fadeIn(tween(200, 60)) togetherWith fadeOut(tween(120)) using SizeTransform(clip = false) },
                contentAlignment = Alignment.CenterEnd, label = "sync-trailing") { (action, stage) ->
                when {
                    action != null -> androidx.compose.material3.FilledTonalButton(onClick = onAction, modifier = Modifier.heightIn(min = PbSpace.s8),
                        colors = androidx.compose.material3.ButtonDefaults.filledTonalButtonColors(containerColor = c.surfaceRaised, contentColor = c.ink)) {
                        T(action, PbType.control, c.ink, maxLines = 1)
                    }
                    stage != null -> T("${stage + 1} of ${SourcesHero.stages.size}", PbType.caption.copy(fontFeatureSettings = "tnum"), c.inkMuted, maxLines = 1)
                    else -> Box(Modifier.size(1.dp))
                }
            }
        }
        SyncRail(card, Modifier.padding(horizontal = PbSpace.s4))
        if (figures != null) Row(Modifier.fillMaxWidth().padding(vertical = PbSpace.s1), content = figures)
    }
}

/**
 * The card's divider as the run's progress: a hairline at rest; while a run goes, the four parts, each filling as far as its work is
 * counted, with a short light moving along the part going on when its work is not counted; green and whole as a run finishes.
 */
@Composable
private fun SyncRail(card: SyncCard, modifier: Modifier = Modifier) {
    val c = LocalPb.current
    val calm = reducedMotion()
    val parts = SourcesHero.stages.size
    val open = card.stage != null || card.finished || card.stoppedAt != null
    val apart by animateFloatAsState(if (open && !card.finished) 1f else 0f, if (calm) snap() else spring(dampingRatio = 1f, stiffness = 260f), label = "rail-apart")
    val thick by animateFloatAsState(if (open) 1f else 0f, if (calm) snap() else tween(PbMotion.medium, easing = PbMotion.standard), label = "rail-thick")
    val fills = (0 until parts).map { i ->
        val target = when {
            card.finished -> 1f
            card.stoppedAt != null -> if (i <= card.stoppedAt) 1f else 0f
            card.stage == null -> 0f
            i < card.stage -> 1f
            i == card.stage -> card.fraction ?: 0f
            else -> 0f
        }
        animateFloatAsState(target, if (calm) snap() else spring(dampingRatio = 1f, stiffness = 160f), label = "rail-$i").value
    }
    val done by animateColorAsState(if (card.finished) c.gain else c.ink, if (calm) snap() else tween(PbMotion.medium), label = "rail-done")
    // A part going on whose work is not counted still says it is going: a short light moving along it, never a spinner.
    val sweeping = card.stage != null && card.fraction == null && !calm
    val sweep = if (!sweeping) 0f else rememberInfiniteTransition(label = "rail-sweep")
        .animateFloat(0f, 1f, infiniteRepeatable(tween(1300, easing = LinearEasing), RepeatMode.Restart), label = "rail-sweep-at").value
    Canvas(modifier.fillMaxWidth().height(4.dp)) {
        val h = 1.dp.toPx() + (3.dp.toPx() - 1.dp.toPx()) * thick
        val y = (size.height - h) / 2f
        val gap = 4.dp.toPx() * apart
        val w = (size.width - gap * (parts - 1)) / parts
        // Rounded ends only while the parts stand apart: joined, they make one unbroken line.
        val r = CornerRadius(h / 2f * apart)
        for (i in 0 until parts) {
            val x = i * (w + gap)
            drawRoundRect(c.ink.copy(alpha = 0.08f + 0.04f * thick), Offset(x, y), Size(w, h), r)
            val stopped = card.stoppedAt == i
            val tint = when { stopped -> c.stale; card.stoppedAt != null -> c.inkMuted; else -> done }
            if (fills[i] > 0f) drawRoundRect(tint, Offset(x, y), Size(w * fills[i], h), r)
            if (sweeping && card.stage == i) {
                val len = w * 0.32f; val at = x - len + (w + len) * sweep
                val from = at.coerceAtLeast(x); val to = (at + len).coerceAtMost(x + w)
                if (to > from) drawRoundRect(c.ink.copy(alpha = 0.55f), Offset(from, y), Size(to - from, h), r)
            }
        }
    }
}

/**
 * One figure under the sync card's divider: a label, the figure (which rolls digit by digit when it changes) and a short line under
 * it. [live]: the run is moving this figure now; its line then says how, in green. [value] is read here, so a figure counting
 * redraws alone.
 */
@Composable
internal fun RowScope.SyncFigure(label: String, value: () -> String?, sub: String, live: Boolean, onClick: () -> Unit) {
    val c = LocalPb.current
    val tileMin = 96.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale
    val subTint by animateColorAsState(if (live) c.gain else c.inkMuted, tween(PbMotion.medium), label = "fig-sub")
    Column(
        Modifier.weight(1f).widthIn(min = tileMin).clip(RoundedCornerShape(PbRadius.md)).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = PbSpace.s4, vertical = PbSpace.s3),
    ) {
        T(label, PbType.caption, c.inkMuted, maxLines = 1)
        val v = value()
        Box(Modifier.padding(top = 2.dp)) {
            if (v == null) T("—", PbType.heading.copy(fontWeight = FontWeight.SemiBold), c.inkMuted, Modifier.semantics { contentDescription = "Not known" })
            else RollingText(v, PbType.heading.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"), c.ink)
        }
        SlideText(sub, PbType.caption, subTint)
    }
}

/**
 * Text that rolls character by character, like an odometer: only the digits that changed move, up when the figure rises and down
 * when it falls. Heard as the whole text, once.
 */
@Composable
internal fun RollingText(text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    if (reducedMotion()) { T(text, style, color, modifier, maxLines = 1); return }
    Row(modifier.semantics(mergeDescendants = true) {}.clearAndSetSemantics { contentDescription = Spoken.text(text) }) {
        text.forEachIndexed { i, ch ->
            // Keyed from the right, so the units stay the units when the figure gains a digit.
            key(text.length - i) {
                AnimatedContent(ch, transitionSpec = {
                    val up = targetState > initialState
                    val move = spring<androidx.compose.ui.unit.IntOffset>(dampingRatio = 0.86f, stiffness = 520f)
                    (slideInVertically(move) { if (up) it else -it } + fadeIn(tween(150))) togetherWith
                        (slideOutVertically(move) { if (up) -it else it } + fadeOut(tween(110))) using SizeTransform(clip = true)
                }, label = "roll") { T(it.toString(), style, color, maxLines = 1) }
            }
        }
    }
}

/** A line that changes by sliding: the old words leave upward as the new arrive. With less motion asked for, it simply changes. */
@Composable
internal fun SlideText(text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier, maxLines: Int = 2) {
    val calm = reducedMotion()
    AnimatedContent(text, modifier, transitionSpec = {
        if (calm) fadeIn(snap()) togetherWith fadeOut(snap())
        else (slideInVertically(tween(280, easing = PbMotion.standard)) { it / 3 } + fadeIn(tween(220, 50))) togetherWith
            (slideOutVertically(tween(200, easing = PbMotion.standard)) { -it / 3 } + fadeOut(tween(120))) using SizeTransform(clip = false)
    }, label = "slide") { T(it, style, color, maxLines = maxLines) }
}

/** The service's mark on its white tile, with the state's badge at its corner: a tick, or the amber mark that asks for the owner. */
@Composable
internal fun BadgedMark(mark: Mark, badge: SyncCard.Badge, size: Dp) {
    val c = LocalPb.current
    val calm = reducedMotion()
    Box(Modifier.clearAndSetSemantics { }) {
        AnimatedContent(mark, transitionSpec = { if (calm) fadeIn(snap()) togetherWith fadeOut(snap()) else fadeIn(tween(220)) togetherWith fadeOut(tween(160)) }, label = "mark") { MarkTile(it, size) }
        val shown by animateFloatAsState(if (badge == SyncCard.Badge.None) 0f else 1f, if (calm) snap() else spring(dampingRatio = 0.55f, stiffness = 420f), label = "badge")
        if (badge != SyncCard.Badge.None || shown > 0.01f) Box(
            Modifier.align(Alignment.BottomEnd).offset(x = 5.dp, y = 5.dp).size(22.dp)
                .graphicsLayer { scaleX = shown; scaleY = shown; alpha = shown.coerceIn(0f, 1f) }.clip(CircleShape).background(c.glass).padding(2.dp),
        ) {
            if (badge == SyncCard.Badge.Attention) ProofMark(ProofTone.Off, 18.dp) else SolidTick(c.gain, c.glass, 18.dp)
        }
    }
}

/** A filled disc in [disc] with a tick in [mark]. */
@Composable
internal fun SolidTick(disc: Color, mark: Color, size: Dp) {
    Box(Modifier.size(size).drawBehind {
        val r = this.size.minDimension / 2f
        drawCircle(disc, r)
        val q = r * 0.5f; val w = (r * 0.17f).coerceAtLeast(1.5.dp.toPx())
        val a = Offset(center.x - q * 0.78f, center.y + q * 0.02f); val b = Offset(center.x - q * 0.18f, center.y + q * 0.58f); val e = Offset(center.x + q * 0.82f, center.y - q * 0.52f)
        drawLine(mark, a, b, w, StrokeCap.Round); drawLine(mark, b, e, w, StrokeCap.Round)
    })
}

/** A service's mark on a white tile, rounded like an app icon, lifted a little off the card. */
@Composable
internal fun MarkTile(mark: Mark, size: Dp) {
    val shape = RoundedCornerShape(size * 0.3f)
    Box(Modifier.size(size).shadow(4.dp, shape, ambientColor = Color.Black.copy(alpha = 0.25f), spotColor = Color.Black.copy(alpha = 0.25f))
        .clip(shape).background(Color.White).drawBehind {
            val art = this.size.minDimension * 0.58f
            translate((this.size.width - art) / 2f, (this.size.height - art) / 2f) { drawMarkAt(mark, art, Color(0xFF14141C)) }
        })
}

/** How long a finished run's end is shown ("5 new transactions", the divider full and green) before the card goes back to rest. */
internal const val SYNC_DONE_MS = 1_600L
