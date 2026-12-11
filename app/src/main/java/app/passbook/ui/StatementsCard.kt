package app.passbook.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.passbook.PassbookApp
import app.passbook.ai.GeminiConsent
import app.passbook.ai.Secrets
import app.passbook.gmail.Institutions
import app.passbook.statements.LayoutExport
import app.passbook.statements.StatementDoc
import app.passbook.statements.Statements
import app.passbook.sync.SyncWork
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val dayMonthYear = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
private val dayMonth = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

private fun period(d: StatementDoc): String? {
    val from = d.periodFrom?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    val to = d.periodTo?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null
    return if (from == null) "to ${to.format(dayMonthYear)}" else "${from.format(if (from.year == to.year) dayMonth else dayMonthYear)} – ${to.format(dayMonthYear)}"
}

private fun title(d: StatementDoc): String {
    if (d.accountKind == Statements.HOLDINGS) return Statements.holdingsFrom(d).let { if (app.passbook.statements.Cas.isCas(it)) it else "$it holdings" }
    if (d.accountKind == Statements.EPF) return "EPF passbook"
    val bank = d.institution ?: Institutions.of(d.sender) ?: d.sender.substringAfter("@")
    val card = d.accountKind == "card" || (d.accountKind == null && d.subject.contains("card", ignoreCase = true))
    return bank + (if (card) " card" else " account") + (d.last4?.let { " " + Masked.digits(it) } ?: "")
}

/**
 * What the statements card needs that takes reading each statement's whole text to know. Made once per change to the list, off the
 * main thread ([of]); the card only looks things up in it while it draws.
 */
internal class StatementFacts(
    /** For each waiting statement these facts were made from, by id: whether the phone reads it by its own rules, with no Gemini ([Statements.readsOnPhone]). */
    private val readOnPhone: Map<String, Boolean>,
    /** The statements that carry the offer to share their layout ([LayoutExport.offered]), by id. None while sample data is open. */
    val layoutWanted: Set<String>,
) {
    /**
     * Whether the phone reads the waiting statement [id] itself. Null for one these facts were not made from: it arrived after
     * they were worked out, and the answer for it is on its way.
     */
    fun onPhone(id: String): Boolean? = readOnPhone[id]

    companion object {
        fun of(docs: List<StatementDoc>, demo: Boolean): StatementFacts = StatementFacts(
            docs.filter { it.status == StatementDoc.TEXT }.associate { it.id to Statements.readsOnPhone(it) },
            if (demo) emptySet() else LayoutExport.offered(docs))

        /**
         * The line under a statement that has been opened and is waiting to be read. [heldBack] is why Gemini is not reading
         * statements, or null when it is. [onPhone] is whether the phone reads this one itself, and null until that is known: then
         * the line says only what is certain, and never for a moment that a statement the phone can read is not being read.
         */
        fun waitingLine(pages: Int, heldBack: String?, onPhone: Boolean?, syncBusy: Boolean): String = "Opened · " + (if (pages == 1) "1 page" else "$pages pages") + when {
            heldBack != null && onPhone == null -> ""
            heldBack != null && onPhone == false -> " · $heldBack"
            else -> " · waiting to be read" + if (syncBusy) "" else " at the next sync"
        }
    }
}

/** Statements that arrived by email: which are read, which add up, and which still need a password from the owner. */
@Composable
fun StatementsCard(syncBusy: Boolean, full: Boolean = false, openProof: (() -> Unit)? = null) {
    val c = LocalPb.current
    val app = LocalContext.current.applicationContext as PassbookApp
    val dao = remember(app) { app.statements.dao() }
    val docs by androidx.compose.runtime.remember(dao) { dao.docs() }.collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    var showAll by remember { mutableStateOf(full) }
    // Opened statements are read by Gemini cloud, except Canara pass sheets, which the phone reads itself. When Gemini cannot read one,
    // it says why instead of "waiting".
    val sendOn by GeminiConsent.statements.collectAsStateWithLifecycle()
    val heldBack = remember(sendOn) { Statements.notReadWhy(Secrets(app).geminiKey != null, sendOn) }
    val real = docs.filter { it.filename.isNotEmpty() }
    // What takes reading a whole statement to know: whether the phone reads a waiting one itself, and which carry the offer to share
    // their layout. Worked out once each time the list changes, away from the main thread, and kept. It used to be asked while each
    // row was drawn, so every redraw of the card (a sync tick, a keystroke in the password box) parsed every waiting statement again.
    val facts by androidx.compose.runtime.produceState<StatementFacts?>(null, docs, app.demo) {
        // Read here, on the main thread; only the plain list and flag cross to the worker.
        val list = docs; val demo = app.demo
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { StatementFacts.of(list, demo) }
    }
    // A statement this build cannot check on the phone carries one more row: a way to send the developer its layout and nothing else.
    // Not while sample data is open: its statements are invented, and would show a layout no bank prints.
    val layoutWanted = facts?.layoutWanted.orEmpty()
    var layoutOf by remember { mutableStateOf<StatementDoc?>(null) }
    layoutOf?.let { StatementLayoutSheet(it, onDismiss = { layoutOf = null }) }
    // The Statements page with nothing found yet says so as a page, not as a nearly empty card.
    if (full && real.isEmpty()) { EmptyState(Glyph.Doc, "No statements yet", "Statement emails with a PDF attached are picked up at the next sync, opened on this phone and checked against their own totals.", PbData.hues(c)[1]); return }

    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Heading("Statements", PbType.heading)
                val readCount = real.count { it.status == StatementDoc.READ }
                T(when {
                    real.isEmpty() -> "None yet"
                    else -> "$readCount of ${real.size} read · ${real.count { it.balanced == true }} add up"
                }, PbType.caption, c.inkMuted, maxLines = 1)
            }
            if (real.any { it.status == StatementDoc.LOCKED || it.status == StatementDoc.WRONG }) Pill("Needs password", PillTone.Stale)
            InfoButton("Statements", listOf(
                "PDFs your banks and Groww email you are opened on this phone, read by Gemini and checked against their own text. Canara Bank pass sheets are read on this phone by Passbook's own rules, with no Gemini.",
                "“Adds up” means the opening balance plus every row equals the closing balance printed on the statement.",
                "A PDF and its password never leave the phone. The statement's text goes to Gemini cloud only while \"Send statements to Gemini cloud\" is on in the email reader's settings.",
            ))
        }
        if (real.isEmpty()) {
            Gap(PbSpace.s3)
            T("Statement emails with a PDF attached are picked up at the next sync.", PbType.caption, c.inkMuted)
            return@Card
        }

        // One password per sender: banks use the same one for every statement they send.
        val shutBySender = real.filter { it.status == StatementDoc.LOCKED || it.status == StatementDoc.WRONG }.groupBy { it.sender }
        for ((sender, list) in shutBySender) {
            Gap(PbSpace.s4); Rule(); Gap(PbSpace.s4)
            var draft by remember(sender) { mutableStateOf("") }
            val wrong = list.any { it.status == StatementDoc.WRONG }
            T(title(list.first()).substringBefore(" ··") + " · " + (if (list.size == 1) "1 statement is locked" else "${list.size} statements are locked"), PbType.bodyStrong)
            T(sender, PbType.caption, c.inkMuted, maxLines = 1)
            list.firstNotNullOfOrNull { it.passwordHint }?.let { Gap(PbSpace.s2); T("The email says: “$it”", PbType.caption, c.inkMuted, maxLines = 8) }
            if (wrong) { Gap(PbSpace.s2); T("The password saved earlier did not open ${if (list.size == 1) "this file" else "these files"}. It may use a different one; add it here and both are kept.", PbType.caption, c.loss) }
            Gap(PbSpace.s3)
            EntryField(draft, { draft = it }, "PDF password", secret = true)
            Gap(PbSpace.s3)
            // Opening happens in a background run. The button says so until the file opens (this block then goes away) or
            // the run has had long enough, after which the card's own wording says what happened.
            var opening by remember(sender) { mutableStateOf(false) }
            if (opening) androidx.compose.runtime.LaunchedEffect(sender) { kotlinx.coroutines.delay(25_000); opening = false }
            PrimaryButton(if (opening) "Opening" else "Save password and open", {
                Secrets(app).addStatementPassword(sender, draft); draft = ""; opening = true
                scope.launch { Statements.passwordSaved(dao, sender); SyncWork.now(app, fetch = false) }
            }, enabled = !opening && draft.isNotBlank(), loading = opening)
        }

        Gap(PbSpace.s4); Rule()
        Column(Modifier.fillMaxWidth().animateContentSize()) {
            for (d in if (showAll) real else real.take(3)) {
                // A statement that was read opens the proof page, where it is set out as a sum.
                val opens = openProof != null && d.status == StatementDoc.READ && d.accountKind != Statements.HOLDINGS
                Row(Modifier.fillMaxWidth().heightIn(min = PbSpace.s8)
                    .then(if (opens) Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "See how it adds up") { openProof!!() } else Modifier)
                    .padding(vertical = PbSpace.s3), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
                    Column(Modifier.weight(1f)) {
                        T(title(d), PbType.bodyStrong, maxLines = 1)
                        val line = when (d.status) {
                            StatementDoc.READ -> if (d.accountKind == Statements.HOLDINGS) listOfNotNull(d.periodTo?.let { "As on " + LocalDate.parse(it).format(dayMonthYear) }, "${d.rows} holdings").joinToString(" · ")
                                else listOfNotNull(period(d), if (d.rows == 1) "1 transaction" else "${d.rows} transactions").joinToString(" · ")
                            StatementDoc.TEXT -> StatementFacts.waitingLine(d.pages, heldBack, facts?.onPhone(d.id), syncBusy)
                            StatementDoc.LOCKED -> "Received ${Dates.shortDateTime(d.receivedAt)} · locked"
                            StatementDoc.WRONG -> "Received ${Dates.shortDateTime(d.receivedAt)} · password did not work"
                            else -> "Received ${Dates.shortDateTime(d.receivedAt)}"
                        }
                        T(line, PbType.caption, c.inkMuted, maxLines = 2)
                        if (d.note != null && d.status != StatementDoc.WRONG) T(d.note, PbType.caption, if (d.balanced == false || d.status == StatementDoc.FAILED) c.stale else c.inkMuted, maxLines = 4)
                    }
                    // The usual outcome needs no badge; only the ones that want a look get one.
                    when {
                        d.status == StatementDoc.READ && d.balanced == false -> Pill("Check", PillTone.Stale)
                        d.status == StatementDoc.FAILED -> Pill("Failed", PillTone.Error)
                        d.status == StatementDoc.LOCKED || d.status == StatementDoc.WRONG -> Pill("Locked", PillTone.Stale)
                        d.status == StatementDoc.READ && d.balanced == true && d.accountKind != Statements.HOLDINGS -> ProofMark(ProofTone.Ok, 18.dp)
                        else -> {}
                    }
                    if (opens) LineIcon(Glyph.Chevron, c.inkFaint, 18.dp)
                }
                if (d.id in layoutWanted) ShareLayoutRow { layoutOf = d }
                Rule()
            }
        }
        if (openProof != null && real.any { it.status == StatementDoc.READ && it.accountKind != Statements.HOLDINGS }) {
            Gap(PbSpace.s2)
            QuietButton("See how each one adds up", openProof)
        }
        if (real.size > 3 && !full) {
            Gap(PbSpace.s2)
            QuietButton(if (showAll) "Show fewer" else "Show all ${real.size}", { showAll = !showAll })
        }
    }
}

/** Under a statement this build cannot check on the phone: opens what would be shared of it, where the owner reads it before sending. */
@Composable
private fun ShareLayoutRow(onClick: () -> Unit) {
    val c = LocalPb.current
    Row(Modifier.fillMaxWidth().heightIn(min = PbSpace.s8).clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "See what would be shared", onClick = onClick).padding(bottom = PbSpace.s3),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
        Column(Modifier.weight(1f)) {
            T("Share this statement's layout", PbType.bodyStrong)
            T("So a reader for your bank can be written. Your figures and names are not in it.", PbType.caption, c.inkMuted)
        }
        LineIcon(Glyph.Chevron, c.inkFaint, 18.dp)
    }
}

/**
 * What would be shared of [doc], shown in full before anything can be: how the statement is set out, with every figure and name taken
 * out ([LayoutExport]). It is made from the text already kept on this phone, so the PDF is not opened again and no password is asked
 * for. Nothing leaves the phone until the owner taps the button, and then through the app they pick.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun StatementLayoutSheet(doc: StatementDoc, onDismiss: () -> Unit) {
    val c = LocalPb.current
    val context = LocalContext.current
    val version = remember {
        runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            "${info.versionName.orEmpty()} (${androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(info)})"
        }.getOrDefault("")
    }
    // Worked out once when the sheet opens, off the main thread.
    val layout by androidx.compose.runtime.produceState<String?>(null, doc.id) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { LayoutExport.text(doc.text.orEmpty(), version, LayoutExport.bankOf(doc)) }
    }
    // Opens at full height: there is a page of text to read before the button.
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onDismiss, containerColor = c.surface, contentColor = c.ink,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = PbSpace.s5).padding(bottom = PbSpace.s6), verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            Heading("Statement layout")
            T("How this statement is set out, and nothing it says: every digit is shown as 0 and every word is masked, except column headings and bank words. It lets the developer write a reader for your bank without seeing your money. Below is all of it; nothing is added when you share it.", PbType.body, c.inkMuted)
            val text = layout
            var unopened by remember { mutableStateOf(false) }
            if (text == null) T("Preparing…", PbType.body, c.inkMuted)
            else {
                SourceBlock("What is shared", text)
                PrimaryButton("Share layout", {
                    val subject = "Passbook statement layout ($version)"
                    unopened = !Feedback.open(context, Feedback.intent(Support.EMAIL, subject, text), subject, text)
                })
                if (unopened) T("No app on this phone could open the layout. Nothing was sent.", PbType.body, c.stale, Modifier.announced())
            }
        }
    }
}
