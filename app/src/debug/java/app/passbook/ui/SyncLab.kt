package app.passbook.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.passbook.ui.workflow.Mark

/**
 * Debug only: three ways of showing a Gmail sync in one card, played through the same pretend run (PretendSources' timing), with a
 * storyboard of fixed moments under the live one so they can be compared side by side. `--es open synclab --es concept B`.
 */
internal val syncLab: (@Composable (onBack: () -> Unit) -> Unit)? = { SyncLab() }

internal data class LabState(
    val stage: Int?, val connecting: Boolean = false, val done: Int? = null, val total: Int? = null, val fraction: Float? = null,
    val line: String = "", val finished: Boolean = false, val added: Int? = null, val emails: Int = 899, val txns: Int = 141,
    val adds: Int = 6, val docs: Int = 6, val failed: String? = null,
)

private val labBanks = listOf("Kaveri Bank", "Sahyadri Bank", "Malabar Bank")
private const val LOOP = 16_000L

internal fun labAt(t: Long): LabState = when {
    t < 900 -> LabState(0, connecting = true, line = "Asking Google for read-only access")
    t < 3370 -> { val i = ((t - 900) / 190).toInt().coerceAtMost(12); LabState(0, done = i, total = 12, fraction = i / 12f, line = "Fetched $i of 12 new emails") }
    t < 3970 -> LabState(1, line = "Looking for emails that still need reading")
    t < 6960 -> { val i = ((t - 3970) / 230).toInt().coerceAtMost(12); LabState(1, done = i, total = 12, fraction = i / 12f, emails = 899 + i, line = "Reading ${minOf(i + 1, 12)} of 12 emails") }
    t < 7760 -> LabState(2, emails = 911, line = "Looking for statement PDFs")
    t < 8960 -> { val i = ((t - 7760) / 300).toInt().coerceAtMost(3); LabState(2, done = i, total = 3, fraction = i / 3f, emails = 911, line = "Opened $i of 3 statements") }
    t < 10500 -> LabState(2, fraction = ((t - 8960) / 1540f).coerceIn(0f, 1f), emails = 911, line = "Reading Sample statement")
    t < 11800 -> LabState(3, emails = 911, line = "Matching statements to alerts")
    t < 13200 -> LabState(null, finished = true, added = 5, emails = 911, txns = 146)
    else -> LabState(null, emails = 911, txns = 146)
}

private val board = listOf(400L to "Connecting", 2300L to "Fetching 7 of 12", 5100L to "Reading 5 of 12", 8300L to "Opening statements",
    9800L to "Reading a statement", 11000L to "Updating the ledger", 12500L to "Finished", 14500L to "At rest")

@Composable
private fun SyncLab() {
    val c = LocalPb.current
    val asked = (LocalContext.current as? android.app.Activity)?.intent?.getStringExtra("concept") ?: "D"
    var concept by remember { mutableStateOf(asked) }
    var t by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) { val start = withFrameMillis { it }; while (true) withFrameMillis { t = (it - start) % LOOP } }
    Column(Modifier.fillMaxSize().backdrop(c).statusBarsPadding().verticalScroll(rememberScrollState()).padding(PbSpace.s4), verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
        Row(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
            listOf("A" to "Rail", "B" to "Pipe", "C" to "Figures", "D" to "Chosen").forEach { (k, n) -> ChoiceChip("$k · $n", concept == k, { concept = k }) }
        }
        T("Live", PbType.caption, c.inkMuted)
        Concept(concept, labAt(t), live = true)
        board.forEach { (at, name) -> T(name, PbType.caption, c.inkMuted); Concept(concept, labAt(at), live = false) }
        T("Stopped", PbType.caption, c.inkMuted)
        Concept(concept, LabState(null, emails = 904, failed = "Stopped while reading emails. Nothing was lost."), live = false)
    }
}

@Composable
private fun Concept(k: String, s: LabState, live: Boolean) = when (k) {
    "A" -> ConceptRail(s)
    "B" -> ConceptPipeline(s, live)
    "C" -> ConceptFigures(s)
    else -> ConceptChosen(s)
}

// ---- Shared atoms ----

private fun title(s: LabState) = when {
    s.failed != null -> "Sync stopped"
    s.finished -> if ((s.added ?: 0) > 0) "${s.added} new transactions" else "Nothing new"
    s.connecting -> "Connecting"
    s.stage != null -> SourcesHero.stages[s.stage]
    else -> "Up to date"
}
private fun caption(s: LabState) = when {
    s.failed != null -> s.failed
    s.finished -> "Synced just now"
    s.stage != null -> s.line
    else -> "Checked 3:41 am · next in 30 min"
}
private fun markOf(s: LabState) = when {
    s.finished || (s.stage == null && s.failed == null) -> Mark.Gmail
    s.stage == 1 -> Mark.Gemini
    s.stage == 2 -> Mark.Files
    s.stage == 3 -> Mark.Book
    else -> Mark.Gmail
}

@Composable
private fun TileWithBadge(s: LabState, size: androidx.compose.ui.unit.Dp) {
    val c = LocalPb.current
    Box {
        AnimatedContent(markOf(s), transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) }, label = "mark") { MarkTile(it, size) }
        val badge = when { s.failed != null -> 1; s.finished || s.stage == null -> 2; else -> 0 }
        if (badge != 0) Box(Modifier.align(Alignment.BottomEnd).padding(start = 0.dp).size(20.dp)) {
            if (badge == 1) ProofMark(ProofTone.Off, 20.dp) else SolidTick(c.gain, c.glass, 20.dp)
        }
    }
}

@Composable
private fun Header(s: LabState, trailing: @Composable () -> Unit = {}) {
    val c = LocalPb.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
        TileWithBadge(s, 44.dp)
        Column(Modifier.weight(1f)) {
            SlideText(title(s), PbType.heading.copy(fontWeight = FontWeight.SemiBold), c.ink)
            SlideText(caption(s), PbType.caption, if (s.failed != null) c.stale else c.inkMuted)
        }
        trailing()
    }
}

// ---- A: one card, a rail of the four parts ----

@Composable
private fun ConceptRail(s: LabState) {
    val c = LocalPb.current
    Card(Modifier.animateContentSize(spring(dampingRatio = 1f, stiffness = 380f))) {
        Header(s)
        if (s.stage != null || s.finished) {
            Box(Modifier.padding(top = PbSpace.s4)) { Rail(s) }
            if (s.done != null && s.total != null) Row(Modifier.padding(top = PbSpace.s3), verticalAlignment = Alignment.Bottom) {
                RollingText("${s.done}", PbType.amountLg, c.ink)
                T(" of ${s.total}", PbType.body, c.inkMuted, Modifier.padding(bottom = 5.dp))
            }
        } else {
            Box(Modifier.padding(top = PbSpace.s4)) { PrimaryButton(if (s.failed != null) "Try again" else "Sync now", {}, loading = false, second = true) }
        }
    }
}

@Composable
private fun Rail(s: LabState) {
    val c = LocalPb.current
    val parts = SourcesHero.stages.size
    val fills = (0 until parts).map { i ->
        val target = when { s.finished -> 1f; s.stage == null -> 0f; i < s.stage -> 1f; i == s.stage -> s.fraction ?: 0.12f; else -> 0f }
        animateFloatAsState(target, spring(dampingRatio = 1f, stiffness = 180f), label = "rail$i").value
    }
    val gap by animateFloatAsState(if (s.finished) 0f else 1f, tween(420), label = "gap")
    val tint by animateColorAsState(if (s.finished) c.gain else c.ink, tween(400), label = "tint")
    Column {
        Canvas(Modifier.fillMaxWidth().height(4.dp)) {
            val g = 4.dp.toPx() * gap
            val w = (size.width - g * (parts - 1)) / parts
            for (i in 0 until parts) {
                val x = i * (w + g)
                drawRoundRect(c.ink.copy(alpha = 0.1f), Offset(x, 0f), Size(w, size.height), CornerRadius(size.height / 2))
                if (fills[i] > 0f) drawRoundRect(tint, Offset(x, 0f), Size(w * fills[i], size.height), CornerRadius(size.height / 2))
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            listOf("Fetch", "Read", "Statements", "Ledger").forEachIndexed { i, n ->
                T(n, PbType.caption.copy(fontSize = 12.sp), if (s.stage == i) c.ink else c.inkFaint, Modifier.weight(1f), maxLines = 1)
            }
        }
    }
}

// ---- B: a pipeline, Gmail to the reader to the ledger, one packet per email counted ----

@Composable
private fun ConceptPipeline(s: LabState, live: Boolean) {
    val c = LocalPb.current
    val packets = remember { mutableStateListOf<Pair<Long, Int>>() }   // start time, which link
    var now by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) { while (true) withFrameMillis { now = it } }
    val link = when { s.stage == 0 && !s.connecting -> 0; s.stage == 1 -> 1; else -> -1 }
    LaunchedEffect(s.done, link) { if (live && link >= 0 && s.done != null && s.done > 0) packets += now to link }
    packets.removeAll { now - it.first > 700 }
    Card {
        Box(Modifier.fillMaxWidth().height(64.dp)) {
            Canvas(Modifier.matchParentSize()) {
                val y = size.height / 2; val xs = listOf(32.dp.toPx(), size.width / 2, size.width - 32.dp.toPx())
                for (l in 0..1) {
                    val on = link == l || (s.stage == 2 && l == 1) || s.stage == 3
                    drawLine(c.ink.copy(alpha = if (on) 0.35f else 0.1f), Offset(xs[l] + 30.dp.toPx(), y), Offset(xs[l + 1] - 30.dp.toPx(), y), 2.dp.toPx(), StrokeCap.Round)
                }
                fun packet(l: Int, f: Float) {
                    val a = xs[l] + 30.dp.toPx(); val b = xs[l + 1] - 30.dp.toPx(); val x = a + (b - a) * f
                    drawRoundRect(c.gain, Offset(x - 6.dp.toPx(), y - 4.dp.toPx()), Size(12.dp.toPx(), 8.dp.toPx()), CornerRadius(2.dp.toPx()))
                }
                if (live) packets.forEach { (at, l) -> packet(l, ((now - at) / 700f).coerceIn(0f, 1f)) }
                else if (link >= 0) { packet(link, 0.3f); packet(link, 0.75f) }
            }
            Row(Modifier.fillMaxWidth().align(Alignment.Center).padding(horizontal = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                MarkTile(Mark.Gmail, 44.dp)
                MarkTile(if (s.stage == 2) Mark.Files else Mark.Gemini, 44.dp)
                Box { MarkTile(Mark.Book, 44.dp); if (s.finished || (s.stage == null && s.failed == null)) Box(Modifier.align(Alignment.BottomEnd).size(18.dp)) { SolidTick(c.gain, c.glass, 18.dp) } }
            }
        }
        Column(Modifier.padding(top = PbSpace.s3)) {
            SlideText(title(s), PbType.heading.copy(fontWeight = FontWeight.SemiBold), c.ink)
            SlideText(caption(s), PbType.caption, if (s.failed != null) c.stale else c.inkMuted)
        }
    }
}

// ---- C: the figures are the progress ----

@Composable
private fun ConceptFigures(s: LabState) {
    val c = LocalPb.current
    Card(padded = false) {
        Box(Modifier.padding(PbSpace.s4)) {
            Header(s) {
                if (s.stage == null && !s.finished) androidx.compose.material3.FilledTonalButton(onClick = {}, colors = androidx.compose.material3.ButtonDefaults.filledTonalButtonColors(containerColor = c.surfaceRaised, contentColor = c.ink)) {
                    T(if (s.failed != null) "Try again" else "Sync", PbType.control, c.ink, maxLines = 1)
                }
            }
        }
        Rule()
        Row(Modifier.fillMaxWidth().padding(vertical = PbSpace.s1)) {
            // Emails: fetched then read. Statements: opened and read. Transactions: the ledger being rebuilt, then what it gained.
            val emailsBar = when { s.stage == 0 && !s.connecting -> (s.fraction ?: 0f) * 0.5f; s.stage == 1 -> 0.5f + (s.fraction ?: 0f) * 0.5f; s.stage != null && s.stage > 1 -> 1f; else -> null }
            val statementsBar = when { s.stage == 2 -> s.fraction ?: 0.1f; s.stage == 3 -> 1f; else -> null }
            val txnsBar = when { s.stage == 3 -> 0.6f; else -> null }
            Figure("Emails read", "${s.emails}", if (s.stage == 0 && s.done != null) "+${s.done} new" else "from 5 senders", emailsBar, s.stage == 0 || s.stage == 1, Modifier.weight(1f))
            Figure("Transactions", "${s.txns}", if (s.finished) "+${s.added} new" else "in the ledger", txnsBar, s.stage == 3 || s.finished, Modifier.weight(1f))
            Figure("Statements", "${s.adds} of ${s.docs}", if (s.stage == 2 && s.total != null) "${s.done} of ${s.total} opened" else "add up", statementsBar, s.stage == 2, Modifier.weight(1f))
        }
    }
}

@Composable
private fun Figure(label: String, value: String, sub: String, bar: Float?, active: Boolean, modifier: Modifier) {
    val c = LocalPb.current
    val shown by animateFloatAsState(bar ?: 0f, spring(dampingRatio = 1f, stiffness = 200f), label = "fig-bar")
    val barAlpha by animateFloatAsState(if (bar != null) 1f else 0f, tween(300), label = "fig-bar-a")
    val ink by animateColorAsState(if (active) c.ink else c.inkMuted, tween(300), label = "fig-ink")
    Column(modifier.padding(horizontal = PbSpace.s4, vertical = PbSpace.s3)) {
        T(label, PbType.caption, c.inkMuted, maxLines = 1)
        RollingText(value, PbType.amountLg.copy(fontSize = 22.sp, lineHeight = 28.sp), lerp(ink, c.ink, 0.5f))
        T(sub, PbType.caption, if (active) c.gain else c.inkFaint, maxLines = 1)
        Canvas(Modifier.padding(top = PbSpace.s2).fillMaxWidth().height(3.dp)) {
            if (barAlpha > 0f) {
                drawRoundRect(c.ink.copy(alpha = 0.1f * barAlpha), cornerRadius = CornerRadius(size.height / 2))
                drawRoundRect(c.gain.copy(alpha = barAlpha), size = Size(size.width * shown, size.height), cornerRadius = CornerRadius(size.height / 2))
            }
        }
    }
}

// ---- D: what the app uses (SyncCard), fed the same moments ----

@Composable
private fun ConceptChosen(s: LabState) {
    val hero = when {
        s.stage != null -> SourcesHero.State(SourcesHero.SYNCING, s.line, null, SourcesHero.Tone.Busy, s.stage, s.fraction)
        s.failed != null -> SourcesHero.State(SourcesHero.NEEDS_YOU, s.failed, SourcesHero.Action.Retry, SourcesHero.Tone.Attention)
        else -> SourcesHero.State(SourcesHero.UP_TO_DATE, "Checked 3:41 am · next in 30 min", SourcesHero.Action.SyncNow, SourcesHero.Tone.Calm)
    }
    val counted = if (s.done != null && s.total != null) s.done to s.total else null
    val card = syncCardOf(hero, hero.caption, s.failed != null, hero.action?.short, counted, s.finished, s.added, stoppedAt = if (s.failed != null) 1 else null,
        parsing = s.line.startsWith("Reading Sample"))
    SyncCardView(card, s.line, {}) {
        SyncFigure("Emails read", { "${s.emails}" }, when { s.stage == 0 && counted != null -> "+${counted.first} new"; s.stage == 1 && counted != null -> "+${counted.first} read"; else -> "from 5 senders" }, (s.stage == 0 && counted != null) || s.stage == 1, {})
        SyncFigure("Transactions", { "${s.txns}" }, when { s.finished -> "+${s.added} new"; s.stage == 3 -> "updating"; else -> "in the ledger" }, s.stage == 3 || s.finished, {})
        SyncFigure("Statements", { "${s.adds} of ${s.docs}" }, when { s.stage == 2 && counted != null -> "${counted.first} of ${counted.second} opened"; s.stage == 2 -> "reading"; else -> "add up" }, s.stage == 2, {})
    }
}
