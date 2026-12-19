package app.passbook.ui

import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.draw.rotate
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.passbook.data.PassbookDao
import app.passbook.data.Seed
import app.passbook.data.TxnRow

// ---- Transaction detail ----

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TransactionScreen(dao: PassbookDao, id: Long, onBack: () -> Unit, onPickCategory: (TxnRow, Long) -> Unit, onEdit: (Long) -> Unit = {}, open: (String) -> Unit = {}) {
    val c = LocalPb.current
    val row: TxnRow? by androidx.compose.runtime.remember(dao, id) { dao.txn(id) }.collectAsStateWithLifecycle(TxnPeek.row?.takeIf { it.id == id })
    val records by androidx.compose.runtime.remember(dao, id) { dao.records(id) }.collectAsStateWithLifecycle(emptyList())
    val read = remember(records) { TxnRecords.read(records) }
    // The entry form lands here after Save and says so through ManualSaved; the word is dropped when this page is left.
    val savedId by ManualSaved.id.collectAsStateWithLifecycle()
    androidx.compose.runtime.DisposableEffect(id) { onDispose { ManualSaved.clear(id) } }
    // Tags already in use anywhere, offered on this transaction so a group is one tap to add to.
    val everyRow by androidx.compose.runtime.remember(dao) { dao.allTxns() }.collectAsStateWithLifecycle(emptyList())
    val everyExtra by TxnExtras.all.collectAsStateWithLifecycle()
    val tagNames = remember(everyRow, everyExtra) { Tags.suggestions(everyRow, everyExtra) }
    val note by androidx.compose.runtime.remember(dao, id) { dao.txnNote(id) }.collectAsStateWithLifecycle(null)
    val all by androidx.compose.runtime.remember(dao) { dao.allTxns() }.collectAsStateWithLifecycle(emptyList())
    val t = row
    val transfer = t?.isOwnTransfer == true
    val other = remember(all, id, transfer) { if (transfer) Transfers.counterparts(all)[id] else null }
    // What this payment's records prove and why ([Evidence]): from the records listed below and the statement's own check, read off
    // the main thread. Until it is read the page says nothing about confirmation rather than something it may have to take back.
    val statementDao = (androidx.compose.ui.platform.LocalContext.current.applicationContext as? app.passbook.PassbookApp)?.statements?.dao()
    val finding by androidx.compose.runtime.produceState<Evidence.Finding?>(null, t, records) {
        val tt = t ?: return@produceState
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { evidenceFor(tt, records, statementDao) }
    }

    // The chip you tap is marked at once; the saved value takes over when the database answers.
    var picked by remember(t?.categoryId) { mutableStateOf(t?.categoryId) }
    var choosing by remember { mutableStateOf(false) }
    // What the category was before the last change, so one tap puts it back. Offered for a few seconds, then forgotten.
    // The change is saved on a scope that outlives the page; Undo waits for it and puts back the categories, who chose them and the
    // rules exactly as they were, so an automatic category comes back as automatic, not as "Chosen by you".
    val db = (androidx.compose.ui.platform.LocalContext.current.applicationContext as app.passbook.PassbookApp).db
    var undo by remember { mutableStateOf<Changed?>(null) }
    if (undo != null) androidx.compose.runtime.LaunchedEffect(undo) { kotlinx.coroutines.delay(8_000); undo = null }
    // Every payment to this payee, or this one alone: asked each time. A payee that names no one ("Bank Account", a bare UPI
    // address, an account number) starts on this one alone, so a one-off never quietly becomes a rule for unrelated payments.
    var forAll by remember(t?.id, t?.payeeRaw) { mutableStateOf(t != null && TxnScope.defaultAll(t.payeeRaw)) }
    if (choosing && t != null) CategorySheet(t, picked, forAll, onForAll = { forAll = it }, onPick = {
        val chosen = it; val all = forAll && t.payeeRaw != null
        val change = app.passbook.data.Decisions.scope.async { app.passbook.data.Decisions.change(db, t, chosen, applyToSimilar = all) }
        // The same category again is confirmed as the owner's choice, with nothing to undo.
        if (it != t.categoryId) undo = Changed(change, t.categoryId, TxnScope.changedText(all, t.payee ?: t.payeeRaw, t.amountMinor < 0))
        picked = it; choosing = false
    }, onDismiss = { choosing = false })

    val missing = rememberMissing(t != null)
    Screen(c.toneTxn, "Transaction", root = false, onBack = onBack) {
        if (t == null) {
            item(key = "facts") { if (missing) GoneCard("transaction") else FactsSkeleton() }
            return@Screen
        }
        val out = t.amountMinor < 0
        if (savedId == t.id) item(key = "saved") { Banner("Saved.", "It is in Transactions with your other payments.", PillTone.Ok) }
        item(key = "facts") {
            Column {
            // Who and how much, centred on the page; the card beneath carries the particulars.
            // Read in one stop, as one sentence: "Paid to, Corner Depot, minus 1,240 rupees, Spent, 4 Dec". The logo is a picture of the name.
            Column(Modifier.fillMaxWidth().readAsOne().padding(top = PbSpace.s2, bottom = PbSpace.s5), horizontalAlignment = Alignment.CenterHorizontally) {
                if (transfer) TransferTile(64.dp) else MarkLogo(t, rowMark(t, null), 64.dp, Modifier.shared("txn-logo-${t.id}").unspoken())
                Gap(PbSpace.s3)
                T(when { transfer -> "Between your accounts"; t.isRefund -> "Refund from"; out -> "Paid to"; else -> "Received from" }, PbType.caption, c.inkMuted)
                val centred = androidx.compose.ui.text.style.TextAlign.Center
                when {
                    transfer -> T("Own transfer", PbType.section, maxLines = 2)
                    t.payee != null -> {
                        val alias = brandAlias(t.payee)
                        androidx.compose.foundation.text.BasicText(alias ?: t.payee, Modifier.padding(horizontal = PbSpace.s4), PbType.section.copy(color = c.ink, textAlign = centred), maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        if (alias != null) androidx.compose.foundation.text.BasicText("Written by the bank as ${t.payee}", Modifier.padding(horizontal = PbSpace.s4), PbType.caption.copy(color = c.inkMuted, textAlign = centred), maxLines = 2)
                    }
                    else -> T(if (out) "Paid to?" else "Received from?", PbType.section.copy(fontWeight = PbType.body.fontWeight), c.inkFaint)
                }
                Amount(t.amountMinor, PbType.amountDisplay, Modifier.padding(top = PbSpace.s3, start = PbSpace.s2, end = PbSpace.s2), showSign = true, showPaise = t.amountMinor % 100 != 0L,
                    tint = if (t.excluded) c.inkFaint else if (!out && !transfer) c.gain else null)
                // What happened and when, as a plain line: a pill here looked like a button.
                T(TxnHeadline.word(t) + " · " + Dates.shortDateTime(t.postedAt),
                    PbType.caption, c.inkMuted, Modifier.padding(top = PbSpace.s2), maxLines = 1)
                // An alert the bank's statements prove never moved money is in no total; the owner can count it all the same, and undo that.
                if (t.excluded || t.countedByYou) {
                    T(if (t.excluded) "Not counted: not in your bank's statement" else "Counted by you: not in your bank's statement", PbType.caption,
                        if (t.excluded) c.stale else c.inkMuted, Modifier.padding(top = PbSpace.s1, start = PbSpace.s4, end = PbSpace.s4), maxLines = 2)
                    val counting = !t.excluded
                    QuietButton(if (counting) "Don't count" else "Count it anyway", { app.passbook.data.Decisions.scope.launch { app.passbook.data.Decisions.count(db, t.id, !counting) } })
                }
            }
            Card(padded = false) {
                // Which account, and for a transfer, both ends
                if (transfer) {
                    val from = if (out) t else other
                    val to = if (out) other else t
                    AccountLine("From", from, if (out) "" else "The sending account was not seen")
                    Rule()
                    AccountLine("To", to, if (out) "The receiving account was not seen" else "")
                } else {
                    AccountLine(if (out) "From" else "To", t, "")
                }
                if (t.categorySource != "transfer") {
                    Rule()
                    // The category is one row. Changing it opens a sheet, so fifteen choices are not always on screen.
                    ValueRow("Category", when (t.categorySource) { "cloud", "ai", "device" -> "Chosen by Gemini"; "you" -> "Chosen by you"; "match" -> if (t.categoryName == "Card payment") "Matched to a card statement's total" else "Matched to a fund purchase"; "rule" -> if (t.categoryName == "Cash withdrawal") "Cash taken from a machine" else "Recognised as an investment payment"; "merchant" -> "Known merchant"; "payee" -> "Same as your other payments here"; "learned" -> "Like other payees you filed"; "name" -> "From the payee's name"; "judge" -> "Chosen by Gemini on this phone"; "refund" -> "Matched to the payment it refunds"; "check" -> "Kept as read; please check it"; "routine" -> routineSource(t.id); else -> null }, onClick = { choosing = true },
                        trailing = { if (t.categoryName != null) Chip(app.passbook.data.Categories.current.label(t.categoryId) ?: t.categoryName, Modifier.widthIn(max = 220.dp)) else PromptChip("Category"); LineIcon(Glyph.Chevron, c.inkFaint, 20.dp) })
                    // A payment to a person the app knows nothing about: one tap says which kind of person it was.
                    if (t.categoryName == "People" && t.categorySource != "you" && t.amountMinor < 0) {
                        Row(Modifier.fillMaxWidth().padding(start = PbSpace.s4, end = PbSpace.s4, bottom = PbSpace.s3), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                            ChoiceChip("Family or friend", selected = false, onClick = { picked = 16L; onPickCategory(t, 16L) })
                            ChoiceChip("A shop or service", selected = false, onClick = { choosing = true })
                        }
                    }
                }
                RoutineFromPayment(dao, t)
                // Where the row stands is said once: in the Record list below when there are sources to list, here otherwise.
                if (app.passbook.data.Manual.isManual(t.id)) {
                    Rule()
                    ValueRow("Record", TxnRecords.typedIn(records.firstOrNull { it.kind == "manual" }?.let { Dates.longDate(it.receivedAt) }),
                        onClick = { onEdit(app.passbook.data.Manual.manualId(t.id)) }, trailing = { T("Edit", PbType.control, c.accent); LineIcon(Glyph.Chevron, c.inkFaint, 20.dp) })
                } else if (read.isEmpty()) {
                    Rule()
                    // "Confirmed" only when the statement adds up (decision F5); a row in one that does not is in it, no more.
                    ValueRow("Record", finding?.headline ?: if (t.inStatement) "In the ${Dates.monthName(t.cashflowMonth)} statement" else "From an alert email; no statement yet",
                        trailing = { if (finding?.assurance == app.passbook.ui.motion.Assurance.Confirmed) Pill("Confirmed", PillTone.Ok) })
                }
            }
            }
        }
        section("Attachments")
        item(key = "attachments") { TxnAttachments(app.passbook.data.RuleKeys.txn(t.accountName, t.masked, t.postedAt, t.amountMinor)) }
        // Where this came from, as one short list: a line per source. An alert email opens in Gmail; the exact text that was read
        // from every source is kept behind one line at the foot, for checking.
        // The same kind of heading as Attachments, with the same space above it, so the two read as sibling sections.
        if (undo != null) item(key = "undo") {
            UndoLine(undo?.text.orEmpty()) { undo?.let { u -> picked = u.before; app.passbook.data.Decisions.scope.launch { app.passbook.data.Decisions.undo(db, u.change) } }; undo = null }
        }
        item(key = "yours") { TxnNotes(t, tagNames, dao, open, everyRow) }
        // Only what was read is listed. A typed-in entry was read from nowhere: its one Record line is on the card above.
        if (read.isNotEmpty()) section("Record")
        if (read.isNotEmpty()) item(key = "sources") {
            val context = androidx.compose.ui.platform.LocalContext.current
            var showText by remember(t.id) { mutableStateOf(false) }
            Column {
                Card(padded = false) {
                    // The standing first, then each source it was read from.
                    if (!app.passbook.data.Manual.isManual(t.id)) {
                        val f = finding
                        val state = f?.assurance ?: if (t.inStatement) app.passbook.ui.motion.Assurance.Partial else app.passbook.ui.motion.Assurance.Unchecked
                        var why by remember(t.id) { mutableStateOf(false) }
                        Column(Modifier.fillMaxWidth().animateContentSizeSpring()) {
                            Row(Modifier.fillMaxWidth().then(if (f?.signals.isNullOrEmpty()) Modifier.readAsOne() else Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button,
                                onClickLabel = if (why) "Hide why" else "Show why") { why = !why })
                                .padding(start = PbSpace.s4, end = PbSpace.s4).heightIn(min = 54.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
                                app.passbook.ui.motion.AssuranceGlyph(state, size = 22.dp, spoken = false)   // the headline beside it says the same
                                Column(Modifier.weight(1f)) {
                                    T(f?.headline ?: if (t.inStatement) "In the ${Dates.monthName(t.cashflowMonth)} statement" else "From an alert email; no statement yet",
                                        PbType.bodyStrong, if (state == app.passbook.ui.motion.Assurance.Confirmed) c.ink else c.inkMuted, maxLines = 2)
                                    // "· Why" is for the eye; a screen reader already hears "Show why" as the row's action.
                                    f?.grade?.let { g -> T(g.words + if (why) "" else " · Why", PbType.caption, c.inkMuted, Modifier.clearAndSetSemantics { contentDescription = g.words }) }
                                }
                                if (!f?.signals.isNullOrEmpty()) LineIcon(Glyph.Chevron, c.inkFaint, 18.dp, Modifier.rotate(if (why) 90f else 0f))
                            }
                            // Why the alert and the statement row were taken to be one payment: each fact, held or not, then how.
                            if (why && f != null) Column(Modifier.padding(start = PbSpace.s4 + 22.dp + PbSpace.s3, end = PbSpace.s4, bottom = PbSpace.s3), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                f.signals.forEach { s ->
                                    Row(Modifier.readAsOne(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                                        T(if (s.holds) "✓" else "·", PbType.caption, if (s.holds) c.gain else c.inkFaint, Modifier.unspoken())
                                        T(s.words, PbType.caption, if (s.holds) c.ink else c.inkMuted)
                                    }
                                }
                                f.how?.let { T(it, PbType.caption, c.inkFaint, Modifier.padding(top = PbSpace.s1)) }
                            }
                        }
                        Rule(Modifier.padding(start = PbSpace.s4))
                    }
                    read.forEach { r ->
                        val emailId by androidx.compose.runtime.produceState<String?>(null, r.id) { value = if (r.kind == "email") dao.emailIdFor(r.origin, r.receivedAt) else null }
                        val id = emailId
                        Row(
                            Modifier.fillMaxWidth().then(if (id != null) Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "Open in Gmail") {
                                runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(gmailLink(id))).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                            } else Modifier.readAsOne()).padding(start = PbSpace.s4, end = PbSpace.s3).heightIn(min = 54.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (r.kind == "email") Logo(Brands.gmail, "Gmail", size = 24.dp, modifier = Modifier.unspoken()) else LineIcon(if (r.kind == "manual") Glyph.Person else Glyph.Doc, c.ink, 22.dp, Modifier.padding(horizontal = 1.dp))
                            T(when (r.kind) { "email" -> "Alert email"; "manual" -> "Typed in by you"; else -> "Statement" }, PbType.body, modifier = Modifier.padding(start = 14.dp, end = PbSpace.s2), maxLines = 1)
                            T(r.locator ?: Dates.shortDateTime(r.receivedAt), PbType.caption, c.inkMuted, Modifier.weight(1f), maxLines = 1)
                            if (id != null) { T("Open", PbType.control, c.accent, maxLines = 1); LineIcon(Glyph.Chevron, c.inkFaint, 18.dp, Modifier.padding(start = PbSpace.s1)) }
                        }
                        if (showText) Column(Modifier.padding(start = PbSpace.s4, end = PbSpace.s4, bottom = PbSpace.s3)) { SourceBlock(r.origin, r.rawText) }
                        Rule(Modifier.padding(start = PbSpace.s4))
                    }
                    // An action, so it is drawn as one: accent text and a chevron that turns as the text opens and closes.
                    Row(Modifier.fillMaxWidth().clickable(role = androidx.compose.ui.semantics.Role.Button) { showText = !showText }.padding(start = PbSpace.s4, end = PbSpace.s3).heightIn(min = PbSpace.s8),
                        verticalAlignment = Alignment.CenterVertically) {
                        T(if (showText) "Hide the text that was read" else "Show the text that was read", PbType.control, c.accent, Modifier.weight(1f))
                        val turn by androidx.compose.animation.core.animateFloatAsState(if (showText) -90f else 90f, PbMotion.spatial(), label = "reveal")
                        LineIcon(Glyph.Chevron, c.accent, 20.dp, Modifier.rotate(turn))
                    }
                }
            }
        }
        // The Record row above already says where the transaction stands; only a warning is repeated here.
        // A warning is amber; a plain fact about what the money paid for is not.
        val shownNote = TxnNote.shown(note, t.categorySource)
        if (shownNote != null) item(key = "match") { T(shownNote, PbType.caption, if (shownNote.startsWith("No matching") || shownNote.contains(app.passbook.data.NotCounted.MARK)) c.stale else c.inkMuted) }
    }
}

/** The address that opens one message in Gmail, by the id Gmail gave it. */
internal fun gmailLink(messageId: String): String = "https://mail.google.com/mail/u/0/#all/" + android.net.Uri.encode(messageId)

/** One account with its bank's logo. [missing] is said in its place when that end was never seen. */
@Composable
private fun AccountLine(label: String, row: TxnRow?, missing: String) {
    val c = LocalPb.current
    // "From, Kaveri Bank ending 4821", in one stop; the bank's logo is not said beside its name.
    Row(Modifier.fillMaxWidth().readAsOne().padding(PbSpace.s4), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
        Logo(row?.let { Brands.bank(it.accountName) }, fallback = row?.accountName ?: "?", size = 32.dp, modifier = Modifier.unspoken())
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(PbSpace.s1)) {
            Label(label)
            if (row != null) T(row.accountLabel, PbType.bodyStrong, maxLines = 1) else T(missing, PbType.body, c.inkFaint, maxLines = 1)
        }
    }
}

/** The shape of the facts card while the transaction loads. */
@Composable
private fun FactsSkeleton() {
    Card(Modifier.clearAndSetSemantics { }, padded = false) {
        Row(Modifier.fillMaxWidth().padding(PbSpace.s4), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            Bone(48.dp, 48.dp)
            Column(verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) { Bone(72.dp, 10.dp); Bone(160.dp, 16.dp) }
        }
        Rule()
        Column(Modifier.padding(PbSpace.s4)) {
            Bone(56.dp, 10.dp)
            Box(Modifier.padding(vertical = PbSpace.s2).height(48.dp), contentAlignment = Alignment.CenterStart) { Bone(200.dp, 36.dp) }
            Bone(96.dp, 36.dp)
        }
        Rule()
        Row(Modifier.fillMaxWidth().padding(PbSpace.s4), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            Bone(32.dp, 32.dp)
            Column(verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) { Bone(40.dp, 10.dp); Bone(144.dp, 14.dp) }
        }
        Rule()
        Column(Modifier.padding(PbSpace.s4), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) { Bone(24.dp, 10.dp); Bone(120.dp, 14.dp) }
    }
}


/**
 * The note the ledger build writes on a transaction (never the owner's own note, which is kept apart in [TxnExtras]), as the
 * page shows it. The reader's doubt about whether a payment was an investment or a card payment asks the owner to confirm it;
 * once the owner has chosen the category, that doubt is settled and is no longer shown. Pure.
 */
internal object TxnNote {
    private val doubt = Regex("\\s*The reader thought this was (an investment|a card payment)\\. Confirm it in Review\\.")
    fun shown(note: String?, categorySource: String?): String? =
        if (categorySource != "you") note else note?.replace(doubt, "")?.trim()?.takeIf { it.isNotEmpty() }
}

/**
 * The word under a transaction's amount for what happened to the money. It follows the row's kind, by the rule the Transactions
 * list counts a day by ([DayHeader.net]): only a row that is not a transfer was spent or received. A payment into an investing
 * app, filed as Investment and so counted as moved, was headed "Spent". Pure.
 */
internal object TxnHeadline {
    fun word(t: TxnRow): String {
        val out = t.amountMinor < 0
        return when {
            t.isOwnTransfer -> if (out) "Moved out" else "Moved in"
            t.isRefund -> "Refunded"
            // Money that changed its place, not its owner. The built-in kinds have a word of their own; any other is "moved".
            t.categoryKind == "transfer" -> when (t.categoryName) {
                "Investment" -> if (out) "Invested" else "Taken out of investments"
                "Card payment" -> "Card bill paid"
                "Cash withdrawal" -> if (out) "Taken out as cash" else "Moved in"
                else -> if (out) "Moved out" else "Moved in"
            }
            out -> "Spent"
            else -> "Received"
        }
    }
}

/**
 * [value] once it has stopped changing for [pauseMs]. For a line that is read aloud when it changes and follows a figure being
 * typed: shown as typed it was announced at every digit, so "1250" was heard as four amounts. The first value is shown at once.
 */
@Composable
internal fun <T> afterPause(value: T, pauseMs: Long = 800): T {
    var shown by remember { mutableStateOf(value) }
    // Each change starts the wait again; a figure typed and taken back within it changes nothing.
    androidx.compose.runtime.LaunchedEffect(value) { if (shown != value) { kotlinx.coroutines.delay(pauseMs); shown = value } }
    return shown
}

/** What was just changed, with the one tap that puts it back. The words are announced as they appear; the transaction page and Review both use it. */
@Composable
internal fun UndoLine(text: String, onUndo: () -> Unit) {
    val c = LocalPb.current
    Row(Modifier.fillMaxWidth().background(c.surfaceRaised, androidx.compose.foundation.shape.RoundedCornerShape(PbRadius.md)).padding(start = PbSpace.s4, end = PbSpace.s2), verticalAlignment = Alignment.CenterVertically) {
        T(text, PbType.body, modifier = Modifier.weight(1f).padding(vertical = PbSpace.s3).announced())
        QuietButton("Undo", onUndo)
    }
}

/**
 * The entry form's word to the page it gives way to: the payment with this id was saved a moment ago. Save used to drop the owner
 * on Home with nothing said. Held in memory only; the payment's page shows it and clears it on the way out.
 */
internal object ManualSaved {
    val id = kotlinx.coroutines.flow.MutableStateFlow<Long?>(null)
    fun mark(txnId: Long) { id.value = txnId }
    fun clear(txnId: Long) { id.compareAndSet(txnId, null) }
}

/** What a transaction's page lists as its record. Pure. */
internal object TxnRecords {
    /**
     * The sources that were read to make the row: alert emails and statement lines. A typed-in entry has a record too, kept so the
     * ledger can be rebuilt, but nothing was read to make it. Listed as a source it repeated the Record line on the card above,
     * and "Show the text that was read" opened on nothing but the words "Entered by you".
     */
    fun read(records: List<app.passbook.data.RawRecord>): List<app.passbook.data.RawRecord> = records.filter { it.kind != "manual" }

    /** The one line a typed-in entry gets, with the day it was typed when that is known. */
    fun typedIn(day: String?): String = "Typed in by you" + (if (day == null) "" else " on $day") + "; not in any email or statement"
}

/** Someone else's share of a payment, as typed in whole rupees. Pure. */
internal object OwedShare {
    class Read(val minor: Long, val note: String?)

    /**
     * A share cannot be more than the payment, so a larger figure counts as the whole payment. [Read.note] then says so: the
     * field kept showing what was typed while "still owed" beneath it gave a smaller figure, with nothing to connect the two.
     */
    fun read(typed: String, paymentMinor: Long): Read {
        val asked = (typed.toLongOrNull() ?: 0) * 100
        val most = kotlin.math.abs(paymentMinor)
        return if (asked > most) Read(most, "That is more than the payment: counted as ${Money.plain(most, paise = most % 100 != 0L)}.") else Read(asked, null)
    }
}

/** A category change made on this page: what undoes it, the category before it, and what the line offering Undo says. */
private data class Changed(val change: kotlinx.coroutines.Deferred<app.passbook.data.DecisionUndo>, val before: Long?, val text: String)

/** Whether a category change on a transaction's page is for every payment to its payee or for this one only, and how that is said. Pure. */
internal object TxnScope {
    /** Every payment for a named merchant or person; this one only when the bank gave no name, or one that names no one. */
    fun defaultAll(payeeRaw: String?): Boolean = payeeRaw != null && !app.passbook.data.PayeeNames.isGeneric(payeeRaw)
    /** The payee's name in a label, cut short so a long one does not push the choice off the sheet. */
    fun short(name: String): String = if (name.length <= 28) name else name.take(27).trimEnd() + "…"
    fun allLabel(name: String?, outgoing: Boolean): String = "All payments ${if (outgoing) "to" else "from"} ${short(name ?: "this payee")}"
    fun changedText(all: Boolean, name: String?, outgoing: Boolean): String =
        if (all) "Category changed for every payment ${if (outgoing) "to" else "from"} ${short(name ?: "this payee")}." else "Category changed for this payment."
}

/**
 * The category choices in a Material bottom sheet. Above them, every time, whether the choice is for every payment to the payee
 * or for this one only. One tap on a category picks and closes.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun CategorySheet(t: app.passbook.data.TxnRow, picked: Long?, forAll: Boolean, onForAll: (Boolean) -> Unit, onPick: (Long) -> Unit, onDismiss: () -> Unit) {
    val c = LocalPb.current
    val out = t.amountMinor < 0
    PbSheet(onDismissRequest = onDismiss, containerColor = c.surface, contentColor = c.ink) {
        Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(start = PbSpace.s5, end = PbSpace.s5, bottom = PbSpace.s6)) {
            Heading("Category")
            Gap(PbSpace.s1)
            if (t.payeeRaw == null) T("No payee is named, so your choice is kept for this payment only.", PbType.caption, c.inkMuted)
            else {
                T("Apply to", PbType.control, c.inkMuted)
                Gap(PbSpace.s2)
                FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(ChipRowGap)) {
                    ChoiceChip(TxnScope.allLabel(t.payee ?: t.payeeRaw, out), selected = forAll, onClick = { onForAll(true) })
                    ChoiceChip("Only this payment", selected = !forAll, onClick = { onForAll(false) })
                }
                Gap(PbSpace.s2)
                T(if (forAll) "Past and future payments ${if (out) "to" else "from"} this payee follow your choice." else "Other payments ${if (out) "to" else "from"} this payee keep their category.", PbType.caption, c.inkMuted)
                Gap(PbSpace.s2); Rule()
            }
            Gap(PbSpace.s4)
            CategoryPicker(picked, onPick, allow = { if (out) it.kind != "income" else it.kind != "expense" })
        }
    }
}

/** What the owner adds to a transaction: a note, tags to find it by, and a share someone else owes. Saved as it is typed. */
@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun TxnNotes(t: app.passbook.data.TxnRow, suggestions: List<String>, dao: PassbookDao? = null, openPage: (String) -> Unit = {}, every: List<TxnRow> = emptyList()) {
    val c = LocalPb.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val extras by TxnExtras.all.collectAsStateWithLifecycle()
    val x = extras[t.id] ?: TxnExtras.Extra()
    var note by remember(t.id) { mutableStateOf(x.note) }
    var who by remember(t.id) { mutableStateOf(x.owedBy) }
    var share by remember(t.id) { mutableStateOf(if (x.owedMinor > 0) (x.owedMinor / 100).toString() else "") }
    var open by remember(t.id) { mutableStateOf(x.note.isNotEmpty() || x.owedMinor > 0) }
    fun save() = TxnExtras.set(context, t.id, x.copy(note = note.trim(), owedBy = who.trim(), owedMinor = OwedShare.read(share, t.amountMinor).minor))
    Card {
        // Tags are always in reach; the note and a share someone owes open on request.
        Column(verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            TitleField(t, x, every, last = !open)
            if (!open) { TagChips(t, suggestions, dao, openPage)
                // A text button keeps room around its words for touch; pulled back by that much, the words line up with "Tags" above.
                QuietButton("Add a note or someone's share", { open = true }, Modifier.offset(x = (-12).dp)); return@Card }
            StepField(note, { note = it.take(200); save() }, "Note", last = t.amountMinor >= 0)
            TagChips(t, suggestions, dao, openPage)
            if (t.amountMinor < 0) {
                // One rule, between the tags and the share. Two were drawn here, a hair apart, and one more closed a card with nothing after it.
                Rule()
                T("If part of this was for someone else, say who and how much. It is listed under Owed to you until they pay it back.", PbType.caption, c.inkMuted)
                StepField(who, { who = it.take(30); save() }, "Who owes you")
                // The share is the last thing on the page, so the keyboard used to cover it and what is said about it. The field,
                // the note on the figure and the line on what is owed are brought above the keyboard together.
                Column(Modifier.keepInViewWhileTyping(), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                    StepField(share, { share = it.filter(Char::isDigit).take(9); save() }, "Their share in rupees", number = true, last = true)
                    // Both lines are read aloud when they change, and the share is saved at every digit. They follow the figure
                    // once typing has paused, so a screen reader says one amount, not one for each digit. "Paid back" is said at once.
                    val owed = afterPause(x.owedMinor)
                    afterPause(OwedShare.read(share, t.amountMinor).note)?.let { T(it, PbType.caption, c.stale, Modifier.announced()) }
                    if (owed > 0) Row(verticalAlignment = Alignment.CenterVertically) {
                        T(if (x.settled) "Marked as paid back." else "${Money.plain(owed)} still owed.", PbType.caption, if (x.settled) c.gain else c.inkMuted, Modifier.weight(1f).announced())
                        QuietButton(if (x.settled) "Not paid back yet" else "Paid back", { TxnExtras.set(context, t.id, x.copy(settled = !x.settled)) })
                    }
                }
            }
        }
    }
}

/**
 * What the payment was for, in the owner's words: one field, saved as it is typed, with titles used before offered as chips (this payee's
 * own first, then the most used). Shown as the row's name when Transactions is by purpose.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TitleField(t: TxnRow, x: TxnExtras.Extra, every: List<TxnRow>, last: Boolean = true) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val extras by TxnExtras.all.collectAsStateWithLifecycle()
    var draft by remember(t.id) { mutableStateOf(x.title) }
    val payees = remember(every) { every.associate { it.id to it.payee } }
    val offered = remember(extras, draft, t.id) { TxnExtras.titleSuggestions(extras - t.id, t.payee, payees::get, draft).take(6) }
    StepField(draft, { draft = it.take(32); TxnExtras.setTitle(context, listOf(t.id), draft) }, "What it was for, such as Cab", last = last)
    if (offered.isNotEmpty()) androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(ChipRowGap)) {
        offered.forEach { s -> Chip(s, onClick = { draft = s; TxnExtras.setTitle(context, listOf(t.id), s) }) }
    }
}

/**
 * [EntryField] with the keyboard's action key put to use: Next moves to the field below, and Done on the [last] one puts the
 * keyboard away. The key used to do nothing here, so the only way on from a field was to reach past the keyboard for the next.
 */
@Composable
private fun StepField(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, number: Boolean = false, last: Boolean = false) {
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    androidx.compose.material3.TextField(
        value = value, onValueChange = onChange, singleLine = true, modifier = modifier.fillMaxWidth().keepInViewWhileTyping(),
        label = { androidx.compose.material3.Text(label) }, textStyle = PbType.body, shape = androidx.compose.foundation.shape.RoundedCornerShape(PbRadius.md), colors = pbFieldColors(),
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.None, autoCorrectEnabled = false,
            keyboardType = if (number) androidx.compose.ui.text.input.KeyboardType.Number else androidx.compose.ui.text.input.KeyboardType.Text,
            imeAction = if (last) androidx.compose.ui.text.input.ImeAction.Done else androidx.compose.ui.text.input.ImeAction.Next),
        keyboardActions = androidx.compose.foundation.text.KeyboardActions(
            // Nothing below to move to (the share is not offered on money received): the keyboard goes away, as Done would have it.
            onNext = { if (!focus.moveFocus(androidx.compose.ui.focus.FocusDirection.Next)) focus.clearFocus() },
            onDone = { focus.clearFocus() }),
    )
}

/**
 * [Evidence] for a payment from its stored records: the alert email's text if an alert announced it, and its statement record's
 * statement and row, found by the record's arrival time and file name. Reads only; a statement that is no longer stored leaves
 * the finding with what the records alone say.
 */
internal suspend fun evidenceFor(t: TxnRow, records: List<app.passbook.data.RawRecord>, statements: app.passbook.statements.StatementDao?): Evidence.Finding {
    val alert = records.firstOrNull { it.kind == "email" }
    val rec = records.firstOrNull { it.kind == "statement" }
    val facts = rec?.let { r ->
        val doc = runCatching { statements?.docsAt(r.receivedAt).orEmpty() }.getOrDefault(emptyList()).firstOrNull { d -> d.filename.ifEmpty { d.subject } == r.origin }
        val row = Evidence.rowOf(r.locator)?.let { n -> doc?.let { d -> runCatching { statements?.row(d.id, n - 1) }.getOrNull() } }
        Evidence.StatementFacts(
            label = Evidence.labelOf(r.locator) ?: "statement", balanced = doc?.balanced, last4 = doc?.last4,
            rowDay = row?.day?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }, rowAmountMinor = row?.amountMinor, rowReference = row?.reference,
        )
    }
    val day = java.time.Instant.ofEpochMilli(t.postedAt).atZone(app.passbook.data.MoneyTime.zone).toLocalDate()
    return Evidence.of(t.inStatement, t.excluded, t.amountMinor, day, t.masked, alert?.rawText, facts)
}
