package app.passbook.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.passbook.data.Category
import app.passbook.data.PassbookDao
import app.passbook.data.RuleKeys
import app.passbook.data.Seed
import app.passbook.data.TxnRow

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
}

private fun plural(n: Int, one: String, many: String = one + "s") = "$n ${if (n == 1) one else many}"

/**
 * One transaction at a time: what the bank said, then one tap on a category files it and brings up the next.
 * A payee the bank named can carry the choice to every other payment to it; a payment with nobody named can be given a name.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReviewScreen(dao: PassbookDao, onBack: () -> Unit, onDecide: (TxnRow, Long, Boolean, String?) -> Unit, openTxn: (Long) -> Unit, openList: () -> Unit, openPayees: () -> Unit = {}) {
    val c = LocalPb.current
    val loaded by remember(dao) { dao.allTxns() }.collectAsStateWithLifecycle(null as List<TxnRow>?)
    val rows = loaded
    var skippedIds by rememberSaveable { mutableStateOf(listOf<Long>()) }
    var filed by rememberSaveable { mutableIntStateOf(0) }
    var lastFiled by rememberSaveable { mutableStateOf<String?>(null) }

    val waiting = remember(rows, skippedIds) { ReviewQueue.waiting(rows.orEmpty(), skippedIds.toSet()) }
    val t = waiting.firstOrNull()

    Screen(c.toneTxn, "Review", root = false, onBack = onBack) {
        if (rows == null) { item(key = "loading") { TxnCardSkeleton() }; return@Screen }
        item(key = "progress") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                T(if (waiting.isEmpty()) "Nothing left to review" else "${waiting.size} left", PbType.bodyStrong, modifier = Modifier.weight(1f))
                if (filed > 0) T("${plural(filed, "transaction")} filed", PbType.caption, c.inkMuted)
            }
        }
        lastFiled?.let { said -> item(key = "last") { Banner("Filed.", said, PillTone.Ok) } }
        if (t == null) {
            item(key = "done") {
                Card {
                    T("All caught up", PbType.heading)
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
                    // The bank's first word and the last digits, as on the Transactions list, so the date is never pushed off the line.
                    t.accountShort + " · " + Dates.shortDateTime(t.postedAt),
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
                T(if (t.categoryId == null) "What was this for?" else "Who was this?", PbType.heading)
                Gap(PbSpace.s1)
                T("Tap a category to file it and move to the next one.", PbType.caption, c.inkMuted)
                if (t.payee == null) {
                    Gap(PbSpace.s3)
                    EntryField(name, { name = it.take(40) }, "Name for this payee (optional)")
                }
                Gap(PbSpace.s3)
                CategoryPicker(t.categoryId, { id ->
                    val all = t.payeeRaw != null && toSimilar
                    val who = t.payee ?: name.trim().ifEmpty { if (t.amountMinor < 0) "Unknown payee" else "Unknown sender" }
                    lastFiled = "$who under ${app.passbook.data.Categories.current.label(id) ?: "it"}" + if (all && similar.isNotEmpty()) ", with ${plural(similar.size, "other payment")} to the same payee that ${if (similar.size == 1) "was" else "were"} waiting" else ""
                    filed += 1 + if (all) similar.size else 0
                    onDecide(t, id, all, name)
                }, allow = { cat -> choices.any { it.id == cat.id } }, usage = remember(rows, t.id) { ReviewQueue.usage(rows, t) })
                if (t.payeeRaw != null) {
                    Gap(PbSpace.s3); Rule(); Gap(PbSpace.s1)
                    Row(Modifier.fillMaxWidth().heightIn(min = PbSpace.s8).toggleable(toSimilar, role = Role.Switch, onValueChange = { toSimilar = it }), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(end = PbSpace.s3)) {
                            T("Use for every payment ${if (t.amountMinor < 0) "to" else "from"} ${t.payee ?: "this payee"}", PbType.body)
                            T(if (similar.isEmpty()) "No others are waiting; later ones will follow." else "${plural(similar.size, "other")} waiting now; later ones will follow.", PbType.caption, c.inkMuted)
                        }
                        androidx.compose.material3.Switch(checked = toSimilar, onCheckedChange = null,
                            colors = androidx.compose.material3.SwitchDefaults.colors(checkedTrackColor = c.accent, checkedThumbColor = c.onAccent))
                    }
                }
            }
        }
        item(key = "skip") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                QuietButton("Show all as a list", openList)
                QuietButton("Sort by payee", openPayees)
                if (waiting.size > 1) QuietButton("Skip for now", { skippedIds = skippedIds - t.id + t.id; lastFiled = null })
            }
        }
    }
}
