package app.passbook.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.passbook.data.Category
import app.passbook.data.DecisionUndo
import app.passbook.data.PassbookDao
import app.passbook.data.PutBack
import app.passbook.data.RuleKeys
import app.passbook.data.Seed
import app.passbook.data.TxnRow
import kotlinx.coroutines.launch

/** The rules of the review queue, kept apart from the screen so they can be tested. */
object ReviewQueue {
    /** What is waiting, newest first, with anything skipped in this sitting moved to the back rather than hidden. */
    fun waiting(rows: List<TxnRow>, skipped: Set<Long>): List<TxnRow> {
        val due = rows.filter { it.needsAttention }.sortedByDescending { it.postedAt }
        return due.filter { it.id !in skipped } + due.filter { it.id in skipped }
    }

    /**
     * Other rows a rule for [t]'s payee would also change: the same payee as the bank wrote it, going the same way, not an own transfer.
     * Empty when the bank named no payee, because then there is nothing for a rule to follow.
     */
    fun similar(rows: List<TxnRow>, t: TxnRow): List<TxnRow> {
        val raw = t.payeeRaw ?: return emptyList()
        val key = RuleKeys.payee(t.amountMinor < 0, raw)
        return rows.filter { it.id != t.id && !it.isOwnTransfer && it.payeeRaw != null && RuleKeys.payee(it.amountMinor < 0, it.payeeRaw) == key }
    }

    /** How often each category is used for payments the way [t] went: the picker puts the most used first, so the likely answer is near the thumb. */
    fun usage(rows: List<TxnRow>, t: TxnRow): Map<Long, Int> = rows.filter { (it.amountMinor < 0) == (t.amountMinor < 0) && it.categoryId != null }.groupingBy { it.categoryId!! }.eachCount()

    /** The categories that fit the direction of [t], the ones used most in the ledger first, so the likely answer is near the thumb. */
    fun choices(rows: List<TxnRow>, t: TxnRow, all: List<Category> = Seed.categories): List<Category> {
        val out = t.amountMinor < 0
        val used = rows.filter { (it.amountMinor < 0) == out && it.categoryId != null }.groupingBy { it.categoryId!! }.eachCount()
        return all.filter { if (out) it.kind != "income" else it.kind != "expense" }.sortedByDescending { used[it.id] ?: 0 }   // a stable sort: unused ones keep their listed order
    }

    /** One filing as it is told and counted: [who] under [category], and how many [others] to the same payee left the queue with it. */
    data class Filed(val who: String, val category: String, val others: Int) {
        /** How many payments left the queue. */
        val count: Int get() = 1 + others
        val text: String get() = "$who under $category" +
            if (others == 0) "" else ", with ${plural(others, "other payment")} to the same payee that ${if (others == 1) "was" else "were"} waiting"
    }

    /**
     * What filing [t] under [category] is told as. [all]: the choice is for every payment to the payee, so the others still waiting
     * go with it. [name] is what the owner called a payee the bank did not name.
     */
    fun filing(rows: List<TxnRow>, t: TxnRow, category: String?, all: Boolean, name: String = ""): Filed {
        val who = t.payee ?: name.trim().ifEmpty { if (t.amountMinor < 0) "Unknown payee" else "Unknown sender" }
        return Filed(who, category ?: "it", if (all && t.payeeRaw != null) similar(rows, t).count { it.needsAttention } else 0)
    }

    /** What Undo did, as the page says it: the words in bold, the sentence after them, and the colour that goes with them. */
    data class Told(val title: String, val words: String, val tone: PillTone)

    /**
     * What Undo did, in words ([PutBack]). [PutBack.rows] is every payment that is back as it was: the ones that were waiting, and
     * any already filed that the payee's rule had moved with them. A payment or a rule changed after the filing (the payment filed
     * again on its own page, the payee's rule changed from Payees) is left as it is now, and that is said: "Put back." alone
     * would claim more than was done.
     */
    fun putBack(p: PutBack): Told {
        val back = when (p.rows) { 0 -> null; 1 -> "1 payment is as it was."; else -> "${p.rows} payments are as they were." }
        val left = when {
            p.rowsLeft > 0 && p.ruleLeft -> "${plural(p.rowsLeft, "payment")} and the rule this filing made were changed after it and are left as they are now."
            p.rowsLeft == 1 -> "1 payment was changed after this filing and is left as it is now."
            p.rowsLeft > 1 -> "${p.rowsLeft} payments were changed after this filing and are left as they are now."
            p.ruleLeft -> "The rule this filing made was changed after it and is left as it is now."
            else -> null
        }
        return when {
            left == null -> Told("Put back.", back ?: "Nothing had changed.", PillTone.Ok)
            back == null -> Told("Nothing put back.", left, PillTone.Stale)
            else -> Told("Put back.", "$back $left", PillTone.Stale)
        }
    }

    /** Said when the undo itself failed: the ledger may be either way, so the owner is sent to look. */
    val notPutBack = Told("Not put back.", "Something went wrong. Open the payment to check its category.", PillTone.Error)
}

/**
 * The last filing of a sitting and what puts it back. Kept with Review's place in the back stack, not in the page: it outlives a
 * change of theme and a look at the payment's own page, and goes when Review is left. It is not written to disk, so an app the
 * system closed comes back without the offer; nothing is lost but the Undo.
 *
 * It also waits for the filing and for its undo, on its own scope. The page's scope ends whenever the page is built again (a
 * change of theme or font size), and what Undo had done was then never said.
 */
internal class ReviewSitting : androidx.lifecycle.ViewModel() {
    class Last(val id: Long, val filed: ReviewQueue.Filed, val change: kotlinx.coroutines.Deferred<DecisionUndo>)
    var last by mutableStateOf<Last?>(null)
        private set
    /** What the last Undo did, said until the next filing. */
    var told by mutableStateOf<ReviewQueue.Told?>(null)

    /**
     * The payment a filing, or the undo of one, is still at work on. [read]: its category, who chose it and its payee as the page
     * showed them when it was tapped. [saved]: the filing is in the ledger. An undo is at work until it is cleared.
     */
    private class AtWork(val id: Long, val read: Triple<Long?, String?, String?>?, val saved: Boolean = false)
    private var atWork by mutableStateOf<AtWork?>(null)
    private fun read(t: TxnRow) = Triple(t.categoryId, t.categorySource, t.payee)

    /**
     * Whether [t], the payment on screen, must not be filed now: its filing has been asked for and is not saved yet, or it is saved
     * and the page still shows the payment as it read when it was tapped, or its undo is still running. A tap then would file the
     * same payment again, and that filing's undo would put back the first filing's result, not what was there before.
     *
     * This used to go by the list: the payment was held only while the page had the very list the tap was made on. Any other write
     * to the ledger (a sync adding a row) hands the page a new list, and it did so before the filing was saved.
     */
    fun busy(t: TxnRow): Boolean = atWork?.let { it.id == t.id && (!it.saved || it.read == read(t)) } == true

    /** [t] has been filed, as [filed] tells it; [change] is the filing on its way into the ledger. */
    fun filed(t: TxnRow, filed: ReviewQueue.Filed, change: kotlinx.coroutines.Deferred<DecisionUndo>) {
        told = null
        last = Last(t.id, filed, change)
        val mine = AtWork(t.id, read(t)); atWork = mine
        viewModelScope.launch {
            val saved = runCatching { change.await() }.getOrNull()
            // Let go at once when nothing was saved, or when the filing left this payment reading as it did: the page would never
            // show it differently, and it could not be filed again in this sitting.
            if (atWork === mine) atWork = if (saved != null && t.id in saved.left) AtWork(mine.id, mine.read, saved = true) else null
        }
    }

    /**
     * Takes the last filing back with [undo] and says what that did once it has ([told]). Returns the filing, for the page to take
     * off its count; null when there is none to take back.
     */
    fun takeBack(undo: (kotlinx.coroutines.Deferred<DecisionUndo>) -> kotlinx.coroutines.Deferred<PutBack>): Last? {
        val was = last ?: return null
        last = null
        val done = undo(was.change)
        val mine = AtWork(was.id, null); atWork = mine
        viewModelScope.launch {
            told = runCatching { ReviewQueue.putBack(done.await()) }.getOrElse { ReviewQueue.notPutBack }
            if (atWork === mine) atWork = null
        }
        return was
    }
}

private fun plural(n: Int, one: String, many: String = one + "s") = "$n ${if (n == 1) one else many}"

/**
 * One transaction at a time: what the bank said, then one tap on a category files it and brings up the next.
 * A payee the bank named can carry the choice to every other payment to it; a payment with nobody named can be given a name.
 *
 * One tap can file several payments and write a rule, so the last filing can be put back: [file] saves it and hands back what
 * undoes it, [undo] runs that and hands back what was put back and what a later choice kept as it is (see
 * [app.passbook.data.Decisions], which the transaction page uses too). The offer stays until the next filing or until Review is left.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReviewScreen(
    dao: PassbookDao, onBack: () -> Unit,
    file: (TxnRow, Long, Boolean, String?) -> kotlinx.coroutines.Deferred<DecisionUndo>,
    undo: (kotlinx.coroutines.Deferred<DecisionUndo>) -> kotlinx.coroutines.Deferred<PutBack>,
    openTxn: (Long) -> Unit, openList: () -> Unit, openPayees: () -> Unit = {},
) {
    val c = LocalPb.current
    val sitting: ReviewSitting = androidx.lifecycle.viewmodel.compose.viewModel()
    val loaded by remember(dao) { dao.allTxns() }.collectAsStateWithLifecycle(null as List<TxnRow>?)
    val rows = loaded
    var skippedIds by rememberSaveable { mutableStateOf(listOf<Long>()) }
    var filed by rememberSaveable { mutableIntStateOf(0) }

    val waiting = remember(rows, skippedIds) { ReviewQueue.waiting(rows.orEmpty(), skippedIds.toSet()) }
    val t = waiting.firstOrNull()

    // Named as Home names it ("13 payments to sort"), so the page opened is plainly the one asked for.
    Screen(c.toneTxn, "Sort payments", root = false, onBack = onBack) {
        if (rows == null) { item(key = "loading") { TxnCardSkeleton() }; return@Screen }
        item(key = "progress") {
            Row(Modifier.fillMaxWidth().readAsOne(), verticalAlignment = Alignment.CenterVertically) {
                T(if (waiting.isEmpty()) "Nothing left to review" else "${waiting.size} left", PbType.bodyStrong, modifier = Modifier.weight(1f))
                if (filed > 0) T("${plural(filed, "transaction")} filed", PbType.caption, c.inkMuted)
            }
        }
        sitting.last?.let { last ->
            item(key = "last") {
                UndoLine("Filed. " + last.filed.text + ".") {
                    // Put back by the same hand that filed it: the rule as it was, and each payment's category, who chose it and its
                    // payee, wherever nothing has changed them since.
                    sitting.takeBack(undo)?.let { filed = (filed - it.filed.count).coerceAtLeast(0) }
                }
            }
        }
        sitting.told?.let { said -> item(key = "back") { Banner(said.title, said.words, said.tone) } }
        if (t == null) {
            item(key = "done") {
                Card {
                    Heading("All caught up", PbType.heading)
                    Gap(PbSpace.s2)
                    T("Every transaction has a category and a payee. New ones that need a decision will appear here and on Home.", PbType.body, c.inkMuted)
                    Gap(PbSpace.s3)
                    QuietButton("Sort by payee", openPayees)
                }
            }
            return@Screen
        }
        item(key = "facts-${t.id}") {
            val out = t.amountMinor < 0
            val records by remember(dao, t.id) { dao.records(t.id) }.collectAsStateWithLifecycle(emptyList())
            Card(padded = false) {
                ValueRow(
                    t.payee?.let { brandAlias(it) ?: it } ?: if (out) "Unknown payee" else "Unknown sender",
                    // The account under the name every page gives it (the transaction's own page says the same); the line may wrap to a second.
                    t.accountLabel + " · " + Dates.shortDateTime(t.postedAt),
                    onClick = { openTxn(t.id) }, leading = { MerchantTile(t) },
                    trailing = { Amount(t.amountMinor, PbType.rowAmount, showSign = true, showPaise = t.amountMinor % 100 != 0L, tint = if (!out) c.gain else null) },
                )
                // What the bank actually sent: usually enough to recognise a payment the name does not explain.
                records.firstOrNull()?.let { r ->
                    SourceBlock(if (r.kind == "statement") "Statement" else "Alert email", r.rawText, Modifier.padding(start = PbSpace.s4, end = PbSpace.s4, bottom = PbSpace.s4))
                }
            }
        }
        item(key = "decide-${t.id}") {
            // Counted and reported: the others still waiting. (A rule also covers ones already filed, except those decided one at a time.)
            val similar = remember(rows, t.id) { ReviewQueue.similar(rows, t).filter { it.needsAttention } }
            val choices = remember(rows, t.id) { ReviewQueue.choices(rows, t) }
            var name by rememberSaveable(t.id) { mutableStateOf("") }
            // A payee that names no one ("Bank Account", a bare UPI address) starts on this payment only, as on the transaction page.
            var toSimilar by rememberSaveable(t.id) { mutableStateOf(TxnScope.defaultAll(t.payeeRaw)) }
            Card {
                Heading(if (t.categoryId == null) "What was this for?" else "Who was this?", PbType.heading)
                Gap(PbSpace.s1)
                T("Tap a category to file it and move to the next one.", PbType.caption, c.inkMuted)
                if (t.payee == null) {
                    Gap(PbSpace.s3)
                    EntryField(name, { name = it.take(40) }, "Name for this payee (optional)")
                }
                Gap(PbSpace.s3)
                CategoryPicker(t.categoryId, { id ->
                    // A second tap on a payment whose filing is still at work is dropped ([ReviewSitting.busy]).
                    if (sitting.busy(t)) return@CategoryPicker
                    val all = t.payeeRaw != null && toSimilar
                    val told = ReviewQueue.filing(rows, t, app.passbook.data.Categories.current.label(id), all, name)
                    filed += told.count
                    sitting.filed(t, told, file(t, id, all, name))
                }, allow = { cat -> choices.any { it.id == cat.id } }, usage = remember(rows, t.id) { ReviewQueue.usage(rows, t) })
                if (t.payeeRaw != null) {
                    Gap(PbSpace.s3); Rule(); Gap(PbSpace.s1)
                    ToggleRow("Use for every payment ${if (t.amountMinor < 0) "to" else "from"} ${t.payee ?: "this payee"}", toSimilar, { toSimilar = it },
                        caption = if (similar.isEmpty()) "No others are waiting; later ones will follow." else "${plural(similar.size, "other")} waiting now; later ones will follow.")
                }
            }
        }
        item(key = "skip") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                QuietButton("Show all as a list", openList)
                QuietButton("Sort by payee", openPayees)
                if (waiting.size > 1) QuietButton("Skip for now", { skippedIds = skippedIds - t.id + t.id; sitting.told = null })
            }
        }
    }
}
