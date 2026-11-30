package app.passbook.ui.workflow

import androidx.compose.ui.draw.drawBehind
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.passbook.ui.Field
import app.passbook.ui.Gap
import app.passbook.ui.Loader
import app.passbook.ui.LocalPb
import app.passbook.ui.PbData
import app.passbook.ui.PbMotion
import app.passbook.ui.PbSpace
import app.passbook.ui.PbType
import app.passbook.ui.T
import app.passbook.ui.WavyBar

/** True when the phone is set to remove animations. Everything here then holds its resting pose. */
@Composable
fun reducedMotion(): Boolean = app.passbook.ui.reducedMotion()

// ---- Service marks, drawn on a 64-unit grid ----

private fun svg(d: String): Path = PathParser().parsePathString(d).toPath()

private val gmail by lazy {
    listOf(
        svg("M4 17h9v34H6q-2 0-2-2z") to Color(0xFF4285F4), svg("M51 17h9v32q0 2-2 2h-7z") to Color(0xFF34A853),
        svg("M4 14l7-3 21 16 21-16 7 3v9L32 44 4 23z") to Color(0xFFEA4335), svg("M4 15q0-7 7-4l2 2v17l-9-7z") to Color(0xFFC5221F),
        svg("M51 13l2-2q7-3 7 4v8l-9 7z") to Color(0xFFFBBC04),
    )
}
private val drive by lazy {
    listOf(svg("M22 6h19L13 55 3 39z") to Color(0xFF0F9D58), svg("M22 6h19l20 33H41z") to Color(0xFFFBBC04), svg("M22 39h39L51 55H13z") to Color(0xFF4285F4))
}
private val gemini by lazy { svg("M32 1Q36 28 63 32Q36 36 32 63Q28 36 1 32Q28 28 32 1Z") }
private val geminiBrush = Brush.linearGradient(listOf(Color(0xFF9D68DC), Color(0xFF4285F4), Color(0xFFAD83CD)), Offset(0f, 0f), Offset(64f, 64f))
private val sheet by lazy { svg("M16 6h22l12 12v36q0 4-4 4H16q-4 0-4-4V10q0-4 4-4z") }
private val sheetLines by lazy { svg("M21 32h22M21 41h22M21 50h13") }
private val tick by lazy { svg("M19 33l9 9 17-19") }

/** Which service a moment belongs to: its mark sits in the middle of the ring. */
enum class Mark { Gmail, Drive, Gemini, Files }

private fun DrawScope.drawMark(which: Mark, ink: Color) {
    val k = size.minDimension / 64f
    withTransform({ scale(k, k, Offset.Zero) }) {
        when (which) {
            Mark.Gmail -> gmail.forEach { (p, c) -> drawPath(p, c) }
            Mark.Drive -> drive.forEach { (p, c) -> drawPath(p, c) }
            Mark.Gemini -> drawPath(gemini, geminiBrush)
            Mark.Files -> { drawPath(sheet, ink, style = Stroke(4f, join = StrokeJoin.Round)); drawPath(sheetLines, ink, style = Stroke(4f, cap = StrokeCap.Round)) }
        }
    }
}

/** A service mark drawn [size] units square with its top-left corner at the origin. */
internal fun DrawScope.drawMarkAt(which: Mark, size: Float, ink: Color) {
    val k = size / 64f
    withTransform({ scale(k, k, Offset.Zero) }) {
        when (which) {
            Mark.Gmail -> gmail.forEach { (p, c) -> drawPath(p, c) }
            Mark.Drive -> drive.forEach { (p, c) -> drawPath(p, c) }
            Mark.Gemini -> drawPath(gemini, geminiBrush)
            Mark.Files -> { drawPath(sheet, ink, style = Stroke(4f, join = StrokeJoin.Round)); drawPath(sheetLines, ink, style = Stroke(4f, cap = StrokeCap.Round)) }
        }
    }
}

/**
 * One stage's drawn scene, on the card's own surface. Scenes change by fading through, each with its own clock, so the one
 * leaving keeps moving while the next arrives and the stage is never empty.
 * Decorative: the words beneath carry the meaning, so it is hidden from screen readers.
 */
@Composable
fun StoryScene(stage: WorkflowStage, state: OpState, modifier: Modifier = Modifier) {
    val c = LocalPb.current
    val still = reducedMotion()
    val hue = if (state == OpState.Failed || state == OpState.Empty) c.stale else if (stage == WorkflowStage.Complete || stage.connected) c.gain else hueOf(stage.group)
    AnimatedContent(Triple(stage, state, hue), modifier.fillMaxWidth().aspectRatio(STORY_W / STORY_H).clearAndSetSemantics { }, transitionSpec = {
        val ms = if (still) 0 else 260
        fadeIn(tween(ms, delayMillis = ms / 3)) togetherWith fadeOut(tween(ms))
    }, label = "story") { (shown, shownState, shownHue) ->
        var t by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
        if (!still) LaunchedEffect(Unit) {
            val start = androidx.compose.runtime.withFrameNanos { it }
            while (true) androidx.compose.runtime.withFrameNanos { t = (it - start) / 1_000_000_000f }
        }
        Canvas(Modifier.fillMaxWidth().aspectRatio(STORY_W / STORY_H)) {
            val k = size.width / STORY_W
            withTransform({ scale(k, k, Offset.Zero) }) { Story(this, c, shownHue, t, still).draw(shown, shownState) }
        }
    }
}

private fun markOf(stage: WorkflowStage): Mark = when (stage) {
    WorkflowStage.ConnectingDrive, WorkflowStage.DriveConnected, WorkflowStage.UploadingToDrive -> Mark.Drive
    WorkflowStage.PreparingFiles -> Mark.Files
    WorkflowStage.ParsingWithGemini, WorkflowStage.OrganizingResults -> Mark.Gemini
    else -> Mark.Gmail
}

/**
 * The picture of work in progress: the service's mark on a disc, a ring around it, and a soft light behind.
 *  - Running: an arc circles the ring and the light breathes.
 *  - Done: the arc closes into a full ring in the gain colour and a tick is drawn on a badge at its corner.
 *  - Failed or empty: the ring is whole, still, and in the caution colour.
 * After the centre-mark-in-a-ring of Speak's "Putting it all together" and the glow of Beside's setup page.
 * Decorative: the words beside it carry the meaning, so it is hidden from screen readers.
 */
@Composable
fun SyncOrbit(mark: Mark, state: OpState, hue: Color, modifier: Modifier = Modifier, size: Dp = 148.dp) {
    val c = LocalPb.current
    val still = reducedMotion()
    val running = state == OpState.Running
    val done = state == OpState.Done
    val ringColor by animateColorAsState(when (state) { OpState.Done -> c.gain; OpState.Failed, OpState.Empty -> c.stale; else -> hue }, tween(if (still) 0 else 360), label = "ring")
    // How much of the ring is filled: a quarter while circling, all of it once the work has ended.
    val sweep by animateFloatAsState(if (running) 84f else 360f, if (still) tween(0) else tween(520, easing = PbMotion.standard), label = "sweep")
    val loop = rememberInfiniteTransition(label = "orbit")
    val turn = if (still || !running) 0f else loop.animateFloat(0f, 360f, infiniteRepeatable(tween(1150, easing = LinearEasing)), label = "turn").value
    val breath = if (still || !running) 1f else loop.animateFloat(0.9f, 1.08f, infiniteRepeatable(tween(1500, easing = PbMotion.standard), RepeatMode.Reverse), label = "breath").value
    val badge = remember { Animatable(0f) }
    LaunchedEffect(done) { if (done) { if (still) badge.snapTo(1f) else badge.animateTo(1f, PbMotion.spatial()) } else badge.snapTo(0f) }
    val drawn = remember { Animatable(0f) }
    LaunchedEffect(done) { if (done) { if (still) drawn.snapTo(1f) else { drawn.snapTo(0f); drawn.animateTo(1f, tween(360, delayMillis = 140, easing = PbMotion.standard)) } } else drawn.snapTo(0f) }

    Box(modifier.size(size).clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val r = this.size.minDimension / 2f
            val centre = Offset(r, r)
            // The light behind: the ring's own colour, fading out before the edge.
            drawCircle(Brush.radialGradient(listOf(ringColor.copy(alpha = 0.34f), ringColor.copy(alpha = 0.10f), Color.Transparent), centre, r * breath), r * breath, centre)
            val ringR = r * 0.66f
            val w = 4.dp.toPx()
            drawCircle(c.surfaceRaised, ringR, centre, style = Stroke(w))
            val box = Size(ringR * 2, ringR * 2); val at = Offset(centre.x - ringR, centre.y - ringR)
            drawArc(ringColor, -90f + turn, sweep, false, at, box, style = Stroke(w, cap = StrokeCap.Round))
            // A fainter arc opposite the first while circling, so the motion reads as two things chasing rather than one spinning.
            if (running) drawArc(ringColor.copy(alpha = 0.35f), 90f + turn, sweep * 0.5f, false, at, box, style = Stroke(w, cap = StrokeCap.Round))
            drawCircle(c.surface, r * 0.50f, centre)
            drawCircle(c.hairline, r * 0.50f, centre, style = Stroke(1.dp.toPx()))
            // The badge: a filled circle where the ring meets four o'clock, and the tick drawn stroke by stroke.
            if (badge.value > 0f) {
                val b = Offset(centre.x + ringR * 0.72f, centre.y + ringR * 0.72f)
                val br = r * 0.19f * badge.value
                drawCircle(c.bg, br + 3.dp.toPx(), b)
                drawCircle(c.gain, br, b)
                val part = Path()
                PathMeasure().apply { setPath(tick, false); getSegment(0f, length * drawn.value, part, true) }
                val k = br * 2f / 64f
                withTransform({ translate(b.x - br, b.y - br); scale(k, k, Offset.Zero) }) { drawPath(part, c.bg, style = Stroke(7f, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
            }
        }
        // One service's mark gives way to the next by shrinking out as the new one grows in.
        AnimatedContent(mark, transitionSpec = {
            if (still) fadeIn(tween(0)) togetherWith fadeOut(tween(0))
            else (fadeIn(tween(220, delayMillis = 90)) + scaleIn(PbMotion.spatial(), initialScale = 0.7f)) togetherWith (fadeOut(tween(120)) + scaleOut(tween(120), targetScale = 0.7f))
        }, label = "mark") { m ->
            Canvas(Modifier.size(size * 0.26f)) { drawMark(m, c.ink) }
        }
    }
}

/** The picture alone, for a page that already says what is happening in its own words (the Drive backup card). */
@Composable
fun WorkflowScene(stage: WorkflowStage, state: OpState, labels: SceneLabels, modifier: Modifier = Modifier, panel: Boolean = true) = StoryScene(stage, state, modifier)

@Composable
private fun hueOf(group: WorkflowGroup): Color = PbData.hues(LocalPb.current).let { h ->
    when (group) { WorkflowGroup.Connections -> h[0]; WorkflowGroup.Inbox -> h[3]; WorkflowGroup.Files -> h[1]; WorkflowGroup.Results -> h[4] }
}

private val stepNames = mapOf(
    WorkflowGroup.Connections to "Connect", WorkflowGroup.Inbox to "Collect bank mail",
    WorkflowGroup.Files to "Open statements", WorkflowGroup.Results to "Read and file",
)

private enum class StepState { Done, Active, Pending, Stopped }

/** The mark at the head of a step: a drawn tick once done, the loading shape while active, an empty ring before. */
@Composable
private fun StepMark(state: StepState, hue: Color) {
    val c = LocalPb.current
    val still = reducedMotion()
    AnimatedContent(state, transitionSpec = {
        if (still) fadeIn(tween(0)) togetherWith fadeOut(tween(0))
        else (fadeIn(tween(160)) + scaleIn(PbMotion.spatial(), initialScale = 0.6f)) togetherWith fadeOut(tween(100))
    }, contentAlignment = Alignment.Center, label = "step") { s ->
        Box(Modifier.size(26.dp), contentAlignment = Alignment.Center) {
            when (s) {
                StepState.Active -> Loader(26.dp, hue)
                else -> {
                    val drawn = remember { Animatable(if (still) 1f else 0f) }
                    LaunchedEffect(Unit) { if (s == StepState.Done && !still) drawn.animateTo(1f, tween(300, delayMillis = 80, easing = PbMotion.standard)) }
                    Canvas(Modifier.size(22.dp)) {
                        val r = size.minDimension / 2f
                        when (s) {
                            StepState.Done -> {
                                drawCircle(c.gain, r)
                                val part = Path()
                                PathMeasure().apply { setPath(tick, false); getSegment(0f, length * drawn.value, part, true) }
                                withTransform({ scale(size.minDimension / 64f, size.minDimension / 64f, Offset.Zero) }) { drawPath(part, c.bg, style = Stroke(7f, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
                            }
                            StepState.Stopped -> { drawCircle(c.stale, r, style = Stroke(2.dp.toPx())); drawLine(c.stale, Offset(r * 0.6f, r), Offset(r * 1.4f, r), 2.dp.toPx(), StrokeCap.Round) }
                            else -> drawCircle(c.inkFaint.copy(alpha = 0.5f), r - 1.dp.toPx(), style = Stroke(2.dp.toPx()))
                        }
                    }
                }
            }
        }
    }
}

/**
 * A run of work, shown whole: the picture, what is happening now in a sentence, and the four steps of a run being ticked off.
 *  - The picture is the service being worked with, in a ring that circles while work is under way and closes when it ends.
 *  - The headline and its line change by fading through, so a new stage reads as the same thing continuing.
 *  - The steps are a short list (after Yazio's "fine-tuning your plan"): finished ones carry a tick that is drawn in, the current
 *    one the loading shape and its count, the rest an empty ring.
 *  - A real fraction gives one determinate bar for the whole run; with no total there is no bar at all.
 * The words are a polite live region: a screen reader announces each new stage once, without interrupting.
 * [action] is the slot for the app's own retry or reconnect control.
 */
@Composable
fun WorkflowStatusCard(status: WorkflowStatus, modifier: Modifier = Modifier, panel: Boolean = true, action: (@Composable () -> Unit)? = null) {
    val c = LocalPb.current
    val still = reducedMotion()
    val stage = status.stage
    val running = status.state == OpState.Running
    val finished = stage == WorkflowStage.Complete && status.state == OpState.Done
    // A connection that has just succeeded gets its moment: the ring closes and the tick is drawn, then the next stage sets it circling again.
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        StoryScene(stage, status.state)
        // Where the run has got to: one short segment for each of its four chapters, the current one named.
        Row(Modifier.padding(top = PbSpace.s1, bottom = PbSpace.s3), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            WorkflowGroup.entries.forEach { g ->
                val reached = finished || g.ordinal <= stage.group.ordinal
                val here = !finished && g == stage.group
                val fill by animateColorAsState(if (finished) c.gain else if (here) hueOf(g) else if (reached) c.ink.copy(alpha = 0.6f) else c.surfaceRaised, PbMotion.effects(), label = "seg")
                val width by androidx.compose.animation.core.animateDpAsState(if (here) 28.dp else 10.dp, PbMotion.spatial(), label = "seg-w")
                Box(Modifier.size(width = width, height = 4.dp).clearAndSetSemantics { }.drawBehindPill(fill))
            }
            T(if (finished) "Done" else stepNames.getValue(stage.group), PbType.caption.copy(fontWeight = FontWeight.Medium), c.inkMuted, Modifier.padding(start = PbSpace.s1), maxLines = 1)
        }
        AnimatedContent(status.headline to status.detail, Modifier.fillMaxWidth().heightIn(min = 84.dp)
            .clearAndSetSemantics { liveRegion = LiveRegionMode.Polite; contentDescription = status.headline + ". " + status.detail },
            transitionSpec = {
                if (still) fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                else (fadeIn(tween(220, delayMillis = 90)) + slideInVertically(PbMotion.spatial()) { it / 4 }) togetherWith (fadeOut(tween(110)) + slideOutVertically(tween(110)) { -it / 5 })
            }, contentAlignment = Alignment.TopCenter, label = "words") { (headline, detail) ->
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                androidx.compose.foundation.text.BasicText(headline, style = PbType.title.copy(color = c.ink, textAlign = TextAlign.Center), maxLines = 2)
                Gap(PbSpace.s1)
                androidx.compose.foundation.text.BasicText(detail, style = PbType.body.copy(color = c.inkMuted, textAlign = TextAlign.Center), maxLines = 2)
            }
        }
        if (running && status.progressLabel != null) T(status.progressLabel, PbType.caption.copy(fontFeatureSettings = "tnum"), c.inkMuted, maxLines = 1)
        // Its place is kept whether or not it is drawn, so nothing beneath it moves from stage to stage.
        if (!finished && status.state != OpState.Failed && status.state != OpState.Empty) Box(Modifier.fillMaxWidth().height(28.dp), contentAlignment = Alignment.Center) {
            if (running && status.progress != null) WavyBar(status.progress, Modifier.semantics { contentDescription = status.headline })
        }
        if (status.totals.isNotEmpty()) {
            Gap(PbSpace.s3)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
                status.totals.take(3).forEach { (label, value) -> Field(label, value, Modifier.weight(1f)) }
            }
        }
        if (!finished && status.state != OpState.Failed && status.state != OpState.Empty) T("You can leave this page. The sync carries on.", PbType.caption, c.inkFaint)
        if (action != null) { Gap(PbSpace.s3); action() }
    }
}

private fun Modifier.drawBehindPill(color: Color): Modifier = this.drawBehind { drawRoundRect(color, cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2f)) }
