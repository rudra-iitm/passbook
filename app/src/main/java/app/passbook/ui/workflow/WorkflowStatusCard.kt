package app.passbook.ui.workflow

import androidx.compose.animation.togetherWith
import androidx.compose.runtime.getValue
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import app.passbook.ui.Field
import app.passbook.ui.Gap
import app.passbook.ui.LocalPb
import app.passbook.ui.PbMotion
import app.passbook.ui.PbSpace
import app.passbook.ui.PbType
import app.passbook.ui.T

/** True when the phone is set to remove animations. Illustrations then hold their resting pose. */
@Composable
fun reducedMotion(): Boolean {
    val resolver = LocalContext.current.contentResolver
    return remember(resolver) { Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
}

/**
 * The stage illustration on its pastel panel. Decorative: the words beside it carry the meaning, so it is hidden from screen readers.
 * While connecting, the one progress indicator is a Material circular indicator in the account panel's header.
 */
@Composable
fun WorkflowScene(stage: WorkflowStage, state: OpState, labels: SceneLabels, modifier: Modifier = Modifier, panel: Boolean = true) {
    val still = reducedMotion()
    // The panel's colour moves with the chapter, and one stage's picture fades into the next. A stage never opens on an empty panel:
    // the picture before it stays until the new one has arrived (Material's fade-through, without the gap).
    val tint by androidx.compose.animation.animateColorAsState(stage.group.tint, androidx.compose.animation.core.tween(if (still) 0 else 320), label = "scene-tint")
    androidx.compose.animation.AnimatedContent(
        targetState = stage to state,
        modifier = modifier.fillMaxWidth().widthIn(max = 560.dp).aspectRatio(STAGE_W / STAGE_H)
            // With no panel the illustration sits straight on the card: only its own pastel shape is behind the artwork.
            .then(if (panel) Modifier.clip(RoundedCornerShape(PbMotion.sceneCorner)).background(tint) else Modifier)
            .clearAndSetSemantics { },
        transitionSpec = {
            val ms = if (still) 0 else 320
            (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(ms)) togetherWith androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(ms)))
                .using(androidx.compose.animation.SizeTransform(clip = false))
        },
        label = "scene",
    ) { (shownStage, shownState) -> SceneCanvas(shownStage, shownState, labels, still) }
}

/** One stage's picture with its own clock, so a picture on its way out keeps moving while the next one arrives. */
@Composable
private fun SceneCanvas(stage: WorkflowStage, state: OpState, labels: SceneLabels, still: Boolean) {
    val measurer = rememberTextMeasurer(cacheSize = 96)
    var t by remember { mutableFloatStateOf(0f) }
    if (!still) LaunchedEffect(Unit) {
        val start = withFrameNanos { it }
        while (true) withFrameNanos { t = (it - start) / 1_000_000_000f }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wPx = with(LocalDensity.current) { maxWidth.toPx() }
        val k = wPx / STAGE_W
        Canvas(Modifier.fillMaxSize()) {
            withTransform({ scale(k, k, Offset.Zero) }) { Scene(this, measurer, t, still).draw(stage, state, labels) }
        }
        if (stage.connecting && state == OpState.Running) {
            val r = ConnectingIndicator
            val d = LocalDensity.current
            // Material's loading indicator, a little larger than the reference's 24 units and centred on the same spot.
            val side = with(d) { (r.width * k * 1.3f).toDp() }
            val grow = with(d) { (r.width * k * 0.15f).toDp() }
            app.passbook.ui.Loader(side, if (stage == WorkflowStage.ConnectingDrive) Color(0xFF4A7963) else Color(0xFF786480),
                Modifier.offset(with(d) { (r.left * k).toDp() } - grow, with(d) { (r.top * k).toDp() } - grow))
        }
    }
}

/**
 * The reusable workflow status: illustration, what is happening, and one progress indicator for the operation.
 *  - Connecting stages show their indicator inside the account panel, so no second bar is drawn here.
 *  - A real fraction gives a determinate bar; an unknown total gives an indeterminate one with a specific label.
 *  - Completion shows the run's totals. Failed and empty runs show no progress at all.
 * The text is a polite live region: a screen reader announces each new stage once, without interrupting.
 * [action] is the slot for the app's own retry or reconnect control.
 */
@Composable
fun WorkflowStatusCard(status: WorkflowStatus, modifier: Modifier = Modifier, panel: Boolean = true, action: (@Composable () -> Unit)? = null) {
    val c = LocalPb.current
    val stage = status.stage
    BoxWithConstraints(modifier.fillMaxWidth()) {
        // Side by side on a wide window, stacked on a phone; either way the block keeps its height from stage to stage.
        val wide = maxWidth >= 600.dp
        val words: @Composable (Modifier) -> Unit = { m ->
            Column(m) {
                T("${stage.group.title} · step ${stage.number} of 12", PbType.caption.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium), c.inkMuted)
                Gap(PbSpace.s2)
                Column(Modifier.clearAndSetSemantics { liveRegion = LiveRegionMode.Polite; contentDescription = status.headline + ". " + status.detail }) {
                    T(status.headline, PbType.title, maxLines = 2)
                    Gap(PbSpace.s1)
                    // While running, two lines are reserved so a longer message does not push the bar and the button around.
                    T(status.detail, PbType.body, c.inkMuted, maxLines = 3)
                }
                Gap(PbSpace.s3)
                // While running the indicator's place is reserved, so nothing below it moves from stage to stage. A finished run needs no such gap.
                // The bar has its place whenever a stage has one; a connecting stage shows its indicator in the panel and leaves no gap here.
                if (status.state == OpState.Running && !stage.connecting && !stage.connected && stage != WorkflowStage.Complete) Column(Modifier.fillMaxWidth().height(40.dp), verticalArrangement = Arrangement.Center) {
                    run {
                        val p = status.progress
                        app.passbook.ui.WavyBar(p, Modifier.semantics { contentDescription = status.headline })
                        if (status.progressLabel != null) { Gap(PbSpace.s2); T(status.progressLabel, PbType.caption, c.inkMuted, maxLines = 1) }
                    }
                }
                if (status.totals.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth().padding(top = PbSpace.s1), horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
                        status.totals.take(3).forEach { (label, value) -> Field(label, value, Modifier.weight(1f)) }
                    }
                }
                if (action != null) { Gap(PbSpace.s3); action() }
            }
        }
        if (wide) Row(horizontalArrangement = Arrangement.spacedBy(PbSpace.s5), verticalAlignment = Alignment.CenterVertically) {
            WorkflowScene(stage, status.state, status.labels, Modifier.weight(1.07f), panel)
            words(Modifier.weight(0.93f))
        } else Column {
            WorkflowScene(stage, status.state, status.labels, panel = panel)
            Gap(if (panel) PbSpace.s4 else PbSpace.s1)
            words(Modifier.fillMaxWidth())
        }
    }
}
