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

/**
 * The off-path cases: stage, headline, detail, action label, and whether the run is empty rather than failed. Each is something a
 * real sync can report, in the words it reports it with ([liveWorkflowStatus] and the sync's own failures).
 */
private class Case(val name: String, val stage: WorkflowStage, val headline: String, val detail: String, val action: String, val state: OpState)
private val cases = listOf(
    Case("Slow fetch", WorkflowStage.FetchingMail, "Fetching is taking longer", "Gmail has not answered yet.", "Continue preview", OpState.Running),
    Case("Nothing to read", WorkflowStage.FetchingMail, "Nothing to read yet", "Gmail was checked, and no bank or Groww email was found.", "Replay", OpState.Empty),
    Case("No statements", WorkflowStage.FindingStatements, "No statements found", "No bank or Groww email had a statement attached.", "Replay", OpState.Empty),
    Case("Offline", WorkflowStage.ConnectingGmail, "No internet connection.", "Nothing was fetched or read. Connect the phone and try again.", "Try again", OpState.Failed),
    Case("Approval needed", WorkflowStage.ConnectingGmail, "Gmail needs your approval again", "Google has asked for access to be approved once more. Until then no new email is read.", "Approve Gmail access", OpState.Failed),
    Case("Sync stopped", WorkflowStage.FetchingMail, "The sync stopped unexpectedly.", "Nothing was lost; the stored emails are unchanged.", "Try again", OpState.Failed),
    Case("Statement locked", WorkflowStage.OpeningStatements, "A statement needs its password", "One statement PDF is locked. Enter its password to read it.", "Enter statement password", OpState.Failed),
)

private const val STAGE_MS = 3600L
private val lastStage = WorkflowStage.entries.lastIndex
/** Invented figures for the preview's run: twelve new emails, three statements. */
private const val EMAILS = 12
private const val STATEMENTS = 3

/** Who may see the preview. Plain Kotlin, so the rule is one line that a test reads. */
internal object WorkflowPreview {
    fun allowed(appFlags: Int): Boolean = appFlags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
}

/**
 * Every stage of a sync with made-up figures, a stage picker, a play timer and the off-path cases. A developer's page.
 * Everything simulated lives here: the timer, the invented bank and the made-up progress never reach a real run.
 */
@Composable
fun WorkflowPreviewScreen(onBack: () -> Unit) {
    // Not for a release build. Settings lists the row only in a debuggable build, but the launch extra that opens this page is read in
    // every build, so the page itself refuses: it draws nothing and goes back.
    val allowed = WorkflowPreview.allowed(androidx.compose.ui.platform.LocalContext.current.applicationInfo.flags)
    if (!allowed) { LaunchedEffect(Unit) { onBack() }; return }
    val c = LocalPb.current
    var index by rememberSaveable { mutableIntStateOf(0) }
    var playing by rememberSaveable { mutableStateOf(false) }
    var caseName by rememberSaveable { mutableStateOf<String?>(null) }
    val case = cases.firstOrNull { it.name == caseName }
    val stage = WorkflowStage.entries[index.coerceIn(0, lastStage)]

    // The preview's clock: one stage every 3.6 seconds, stopping on the last.
    LaunchedEffect(playing) {
        while (playing) {
            delay(STAGE_MS)
            if (index < lastStage) index++
            if (index == lastStage) playing = false
        }
    }
    // Made-up fetch progress, so the determinate bar can be seen moving.
    var sim by rememberSaveable { mutableFloatStateOf(0f) }
    LaunchedEffect(index, caseName) {
        sim = 0f
        if (stage == WorkflowStage.FetchingMail && case == null) while (sim < 1f) { delay(120); sim = (sim + 0.035f).coerceAtMost(1f) }
    }

    val status = if (case != null) WorkflowStatus(case.stage, case.state, headline = case.headline, detail = case.detail, progressLabel = if (case.state == OpState.Running) "Still fetching" else null)
    else when (stage) {
        WorkflowStage.FetchingMail -> WorkflowStatus(stage, progress = sim, progressLabel = "Fetched ${(sim * EMAILS).toInt()} of $EMAILS new emails")
        WorkflowStage.ReadingEmails -> WorkflowStatus(stage, progress = 8f / EMAILS, detail = "Reading message 8 of $EMAILS.", progressLabel = "With the exact rules")
        WorkflowStage.FindingStatements -> WorkflowStatus(stage, progress = 1f / STATEMENTS, progressLabel = "Downloaded 1 of $STATEMENTS statements")
        WorkflowStage.OpeningStatements -> WorkflowStatus(stage, progress = 2f / STATEMENTS, progressLabel = "Opened 2 of $STATEMENTS statements")
        WorkflowStage.ReadingStatements -> WorkflowStatus(stage, progress = 0.6f, detail = "Reading the rows of Kaveri Bank, November and checking them against its text.", progressLabel = "Reading statements")
        WorkflowStage.UpdatingLedger -> WorkflowStatus(stage, progressLabel = "Updating the ledger")
        WorkflowStage.Complete -> WorkflowStatus(stage, OpState.Done, detail = "$EMAILS new emails and $STATEMENTS statements were read.",
            totals = listOf("New emails" to "$EMAILS", "Statements" to "$STATEMENTS of $STATEMENTS", "Transactions" to "41"))
        else -> WorkflowStatus(stage, if (stage.connected) OpState.Done else OpState.Running)
    }

    Screen(c.toneNeutral, "Sync stages", root = false, onBack = onBack) {
        item(key = "note") { T("A developer's preview with made-up figures. Nothing here reads your mail or changes anything.", PbType.caption, c.inkMuted) }
        item(key = "hero") {
            Card {
                WorkflowStatusCard(status, action = if (case != null) ({ PrimaryButton(case.action, { caseName = null; if (case.state == OpState.Empty) { index = 0 } }) }) else null)
                Gap(PbSpace.s4)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                    PrimaryButton(if (playing) "Pause" else if (index == lastStage) "Replay" else "Play", {
                        if (playing) playing = false else { if (index == lastStage || case != null) index = 0; caseName = null; playing = true }
                    }, Modifier.weight(1f))
                    FilledTonalIconButton(onClick = { playing = false; caseName = null; index = (index - 1).coerceAtLeast(0) }, enabled = index > 0, modifier = Modifier.semantics { contentDescription = "Previous stage" }) {
                        LineIcon(Glyph.Back, if (index > 0) c.ink else c.inkFaint, 20.dp)
                    }
                    FilledTonalIconButton(onClick = { playing = false; caseName = null; index = (index + 1).coerceAtMost(lastStage) }, enabled = index < lastStage, modifier = Modifier.semantics { contentDescription = "Next stage" }) {
                        LineIcon(Glyph.Chevron, if (index < lastStage) c.ink else c.inkFaint, 20.dp)
                    }
                }
                Gap(PbSpace.s4)
                Progress((index + 1) / (lastStage + 1f), label = "Stage ${index + 1} of ${lastStage + 1}")
            }
        }
        section("Stages of a sync")
        item(key = "cases") {
            LazyRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                item { ChoiceChip("A normal sync", case == null, { caseName = null }) }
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
