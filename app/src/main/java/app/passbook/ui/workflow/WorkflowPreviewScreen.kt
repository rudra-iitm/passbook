package app.passbook.ui.workflow

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.passbook.ui.Card
import app.passbook.ui.ChoiceChip
import app.passbook.ui.Gap
import app.passbook.ui.Glyph
import app.passbook.ui.LineIcon
import app.passbook.ui.LocalPb
import app.passbook.ui.PbSpace
import app.passbook.ui.PbType
import app.passbook.ui.PrimaryButton
import app.passbook.ui.Progress
import app.passbook.ui.Screen
import app.passbook.ui.T
import app.passbook.ui.section
import kotlinx.coroutines.delay

/** The seven off-path cases of the reference: stage, headline, detail, action label, and whether the run is empty rather than failed. */
private class Case(val name: String, val stage: WorkflowStage, val headline: String, val detail: String, val action: String, val state: OpState)
private val cases = listOf(
    Case("Slow operation", WorkflowStage.SyncingGmail, "Sync is taking longer", "Your inbox is still syncing.", "Continue preview", OpState.Running),
    Case("Empty inbox", WorkflowStage.SyncingGmail, "Your inbox is empty", "There are no messages to process.", "Replay demo", OpState.Empty),
    Case("No attachments", WorkflowStage.FindingAttachments, "No attachments found", "These messages contain no files to upload.", "Replay demo", OpState.Empty),
    Case("Connection failed", WorkflowStage.ConnectingGmail, "Connection failed", "The inbox connection was interrupted.", "Retry connection", OpState.Failed),
    Case("Expired access", WorkflowStage.ConnectingDrive, "Drive access expired", "Reconnect Drive to resume this step.", "Reconnect Drive", OpState.Failed),
    Case("Upload failed", WorkflowStage.UploadingToDrive, "Upload interrupted", "invoice.pdf is ready to retry.", "Retry upload", OpState.Failed),
    Case("Parsing failed", WorkflowStage.ParsingWithGemini, "Parsing interrupted", "Your uploaded file is ready to process again.", "Retry parsing", OpState.Failed),
)

private const val STAGE_MS = 3600L

/**
 * Every stage with sample data, a stage picker, a play timer and the off-path cases.
 * Everything simulated lives here: the timer, the sample file names and the made-up progress never reach a real run.
 */
@Composable
fun WorkflowPreviewScreen(onBack: () -> Unit) {
    val c = LocalPb.current
    var index by rememberSaveable { mutableIntStateOf(0) }
    var playing by rememberSaveable { mutableStateOf(false) }
    var caseName by rememberSaveable { mutableStateOf<String?>(null) }
    val case = cases.firstOrNull { it.name == caseName }
    val stage = WorkflowStage.entries[index]

    // The demo clock: one stage every 3.6 seconds, stopping on the last.
    LaunchedEffect(playing) {
        while (playing) {
            delay(STAGE_MS)
            if (index < 11) index++
            if (index == 11) playing = false
        }
    }
    // Simulated upload progress, so the determinate bar can be seen moving.
    var sim by rememberSaveable { mutableFloatStateOf(0f) }
    LaunchedEffect(index, caseName) {
        sim = 0f
        if (stage == WorkflowStage.UploadingToDrive && case == null) while (sim < 1f) { delay(120); sim = (sim + 0.035f).coerceAtMost(1f) }
    }

    val sample = SceneLabels.Sample
    val status = if (case != null) WorkflowStatus(case.stage, case.state, headline = case.headline, detail = case.detail, labels = sample, progressLabel = if (case.state == OpState.Running) "Still syncing" else null)
    else when (stage) {
        WorkflowStage.ReadingEmails -> WorkflowStatus(stage, progress = 8f / 12f, detail = "Reading message 8 of 12.", progressLabel = "8 of 12 messages", labels = sample)
        WorkflowStage.FindingAttachments -> WorkflowStatus(stage, progressLabel = "Finding attachments", labels = sample)
        WorkflowStage.PreparingFiles -> WorkflowStatus(stage, progress = 2f / 3f, detail = "Preparing three documents for upload.", progressLabel = "2 of 3 documents", labels = sample)
        WorkflowStage.UploadingToDrive -> WorkflowStatus(stage, progress = sim, detail = "Sending invoice.pdf to your Drive folder.", progressLabel = "invoice.pdf · ${(sim * 100).toInt()}%", labels = sample)
        WorkflowStage.ParsingWithGemini -> WorkflowStatus(stage, detail = "Extracting the vendor, date, and total from your invoice.", progressLabel = "Parsing invoice.pdf", labels = sample)
        WorkflowStage.OrganizingResults -> WorkflowStatus(stage, progressLabel = "Filing 3 documents", labels = sample)
        WorkflowStage.SyncingGmail -> WorkflowStatus(stage, progressLabel = "Collecting messages", labels = sample)
        WorkflowStage.Complete -> WorkflowStatus(stage, OpState.Done, detail = "12 messages read and 3 documents processed.", labels = sample,
            totals = listOf("Messages" to "12", "Documents" to "3", "Failed" to "0"))
        else -> WorkflowStatus(stage, if (stage.connected) OpState.Done else OpState.Running, labels = sample)
    }

    Screen(c.toneNeutral, "Workflow preview", root = false, onBack = onBack) {
        item(key = "note") { T("Sample data. Nothing here reads your mail or changes anything.", PbType.caption, c.inkMuted) }
        // The two smaller forms the same coins take elsewhere: the sync sheet's row and the one-coin wait.
        item(key = "small") {
            Card {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s4)) {
                    androidx.compose.foundation.layout.Box(Modifier.weight(1f)) { CoinArc(OpState.Running, null, mark = Mark.Gmail, width = 168.dp) }
                    app.passbook.ui.Loader(22.dp, c.ink); app.passbook.ui.Loader(28.dp, c.accent); app.passbook.ui.Loader(22.dp, c.gain)
                }
            }
        }
        item(key = "hero") {
            Card {
                WorkflowStatusCard(status, action = if (case != null) ({ PrimaryButton(case.action, { caseName = null; if (case.state == OpState.Empty) { index = 0 } }) }) else null)
                Gap(PbSpace.s4)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                    PrimaryButton(if (playing) "Pause" else if (index == 11) "Replay flow" else "Play flow", {
                        if (playing) playing = false else { if (index == 11 || case != null) index = 0; caseName = null; playing = true }
                    }, Modifier.weight(1f))
                    FilledTonalIconButton(onClick = { playing = false; caseName = null; index = (index - 1).coerceAtLeast(0) }, enabled = index > 0, modifier = Modifier.semantics { contentDescription = "Previous stage" }) {
                        LineIcon(Glyph.Back, if (index > 0) c.ink else c.inkFaint, 20.dp)
                    }
                    FilledTonalIconButton(onClick = { playing = false; caseName = null; index = (index + 1).coerceAtMost(11) }, enabled = index < 11, modifier = Modifier.semantics { contentDescription = "Next stage" }) {
                        LineIcon(Glyph.Chevron, if (index < 11) c.ink else c.inkFaint, 20.dp)
                    }
                }
                Gap(PbSpace.s4)
                Progress((index + 1) / 12f, label = "Demo stage ${index + 1} of 12")
            }
        }
        section("Workflow stages")
        item(key = "cases") {
            LazyRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                item { ChoiceChip("Normal flow", case == null, { caseName = null }) }
                items(cases) { k -> ChoiceChip(k.name, k.name == caseName, { playing = false; caseName = k.name; index = k.stage.ordinal }) }
            }
        }
        item(key = "groups") {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val columns = if (maxWidth >= 840.dp) 4 else if (maxWidth >= 520.dp) 2 else 1
                Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
                    WorkflowGroup.entries.chunked(columns).forEach { rowGroups ->
                        Row(horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
                            rowGroups.forEach { g ->
                                Card(Modifier.weight(1f), padded = false) {
                                    T(g.title, PbType.bodyStrong, modifier = Modifier.padding(start = PbSpace.s4, top = PbSpace.s3, bottom = PbSpace.s1))
                                    WorkflowStage.entries.filter { it.group == g }.forEach { s ->
                                        val on = s == stage && case == null
                                        ListItem(
                                            headlineContent = { Text(s.title, style = if (on) PbType.bodyStrong else PbType.body) },
                                            leadingContent = { RadioButton(selected = on, onClick = null) },
                                            colors = ListItemDefaults.colors(containerColor = Color.Transparent, headlineColor = c.ink),
                                            modifier = Modifier.clip(CircleShape).selectable(selected = on, role = Role.RadioButton) { playing = false; caseName = null; index = s.ordinal },
                                        )
                                    }
                                    Gap(PbSpace.s2)
                                }
                            }
                            repeat(columns - rowGroups.size) { Column(Modifier.weight(1f)) {} }
                        }
                    }
                }
            }
        }
    }
}
