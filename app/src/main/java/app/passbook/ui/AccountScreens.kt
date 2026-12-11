package app.passbook.ui

import app.passbook.data.MoneyTime
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.passbook.data.Account
import app.passbook.data.PassbookDao
import app.passbook.data.TxnRow
import kotlin.math.abs

private val kindWords = setOf("card", "savings", "current", "salary", "account")
internal fun bankOf(a: Account): String = Brands.bank(a.name)?.name ?: a.name.trim().split(" ").dropLastWhile { it.lowercase() in kindWords }.joinToString(" ").ifEmpty { a.name }
internal fun accountLine(a: Account): String = (if (a.kind == "card") "Card" else "Account") + if (a.masked.isNotEmpty()) " " + Masked.digits(a.masked) else ""

/**
 * Every bank account, opened from Profile's "Accounts": each with its balance and whether its statements add up, each opening its
 * own page. Cards have a page of their own.
 */
@Composable
fun AccountsScreen(dao: PassbookDao, onBack: () -> Unit, openAccount: (Long) -> Unit) {
    val c = LocalPb.current
    val loaded by remember(dao) { dao.accounts() }.collectAsStateWithLifecycle<List<Account>?>(null)
    val host = androidx.compose.ui.platform.LocalContext.current.applicationContext as app.passbook.PassbookApp
    val docs by remember(host) { host.statements.dao().docs() }.collectAsStateWithLifecycle(emptyList())
    Screen(c.toneHome, "Accounts", root = false, onBack = onBack) {
        val banks = loaded?.filter { it.kind == "bank" } ?: run { pageSkeleton(); return@Screen }
        if (banks.isEmpty()) { item(key = "none") { EmptyState(Glyph.Bank, "No accounts yet", "A bank account appears here once one of its alerts or statements has been read.", c.gain) }; return@Screen }
        // The total, as Home's accounts card gives it: only when every balance is known, so it is never a part passed off as the whole.
        banks.mapNotNull { it.balanceMinor }.takeIf { it.size == banks.size && it.size > 1 }?.let { all ->
            item(key = "total") { Amount(Rounded.total(all), PbType.bodyStrong, showPaise = false, tint = c.inkMuted, suffix = " in all", modifier = Modifier.padding(horizontal = PbSpace.s1)) }
        }
        item(key = "list") {
            Card(padded = false) {
                banks.forEachIndexed { i, a ->
                    if (i > 0) Rule(Modifier.padding(start = 68.dp))
                    val mine = Proof.docsFor(a, docs); val to = Proof.addsUpTo(a, docs)
                    ValueRow(bankOf(a), accountLine(a) + " · " + when {
                        mine.any { it.balanced == false } -> "a statement does not add up"
                        to != null -> "adds up to ${to.short()}"
                        else -> "no statement yet"
                    }, onClick = { openAccount(a.id) }, leading = { Logo(Brands.bank(a.name), a.name) }, trailing = {
                        if (a.balanceMinor != null) Amount(a.balanceMinor, PbType.rowAmount, showPaise = false) else T("Not known", PbType.caption, c.inkMuted)
                        LineIcon(Glyph.Chevron, c.inkFaint, 20.dp)
                    })
                }
            }
        }
    }
}

/** How far back the balance line reaches. */
private enum class Reach(val label: String, val days: Long?, /** The label as it is spoken: "3M" alone says nothing aloud. */ val says: String) {
    Month("M", 30, "One month"), Quarter("3M", 90, "Three months"), All("All time", null, "All time")
}

private fun since(points: List<TrendPoint>, days: Long?): List<TrendPoint> {
    if (days == null || points.isEmpty()) return points
    val from = points.last().at - days * 86_400_000L
    return points.filter { it.at >= from }.ifEmpty { points.takeLast(1) }
}

/** Where an account's figure comes from, in one line. */
private fun provenance(a: Account): String = when {
    a.balanceMinor == null -> "No balance yet: this bank's alerts do not state one, and no statement has been read."
    a.reconciledTo != null -> "From ${a.balanceSource ?: "a statement"}. Statements confirm it to ${Dates.dayMonth(a.reconciledTo)}."
    else -> "From ${a.balanceSource ?: "an alert email"}. No statement has confirmed it yet."
}

/**
 * The time the account page's figure is for: the point held on the chart, else for a card the day its own page dates the figure to
 * ([cardsAsOf]), else the balance's own time, else the last point of the series.
 */
internal fun accountFigureAt(heldAt: Long?, cardAsOf: Long?, balanceAsOf: Long?, lastPointAt: Long?): Long? = heldAt ?: cardAsOf ?: balanceAsOf ?: lastPointAt

/**
 * One account in full: what it holds now and how that moved, this month's money in and out, where the figure
 * comes from, and its transactions. Touch the chart to read the balance on any day.
 */
@Composable
fun AccountScreen(dao: PassbookDao, id: Long, onBack: () -> Unit, openTxn: (Long) -> Unit, openProof: (Long) -> Unit = {}) {
    val c = LocalPb.current
    val account by remember(id) { dao.account(id) }.collectAsStateWithLifecycle(null)
    val loadedRows by remember(id) { dao.accountTxns(id) }.collectAsStateWithLifecycle<List<TxnRow>?>(null)
    val rows = loadedRows.orEmpty()
    var reach by rememberSaveable { mutableStateOf(Reach.Quarter) }
    var held by remember { mutableStateOf<TrendPoint?>(null) }
    val a = account
    val card = a?.kind == "card"
    // The statements read for this account, matched as Ledger health and the proof page match them.
    val host = androidx.compose.ui.platform.LocalContext.current.applicationContext as app.passbook.PassbookApp
    val docs by remember(host) { host.statements.dao().docs() }.collectAsStateWithLifecycle(emptyList())
    val mineDocs = remember(a, docs) { if (a == null) emptyList() else Proof.docsFor(a, docs) }
    val provedTo = remember(a, docs) { a?.let { Proof.addsUpTo(it, docs) } }
    // How far its statements that add up reach and the gaps before, from the coverage the Sources page draws for it.
    val everyAccount by remember(dao) { dao.accounts() }.collectAsStateWithLifecycle<List<app.passbook.data.Account>?>(null)
    val everyRow by remember(dao) { dao.allTxns() }.collectAsStateWithLifecycle<List<TxnRow>?>(null)
    // A card's figure is dated as its own page dates it ([cardsAsOf]): to the newest payment it counts, a bill paid from a bank account included.
    val paid by remember(dao) { dao.paidInto() }.collectAsStateWithLifecycle(emptyList())
    val cardAsOf = remember(a, everyRow, paid) { if (a != null && a.kind == "card") cardsAsOf(listOf(a), everyRow.orEmpty(), paid)[a.id] else null }
    val confirmed = remember(a, everyAccount, everyRow, docs) { a?.let { acc -> Coverage.perAccount(everyAccount, everyRow, docs)?.entries?.firstOrNull { it.key.id == acc.id }?.value?.let(Coverage::reach) } }

    val missing = rememberMissing(a != null)
    var correcting by remember { mutableStateOf(BalanceAsk.take(id)) }
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    if (correcting && a != null) {
        var draft by remember { mutableStateOf("") }
        val key = "${a.name}|${a.masked}"
        val has = remember(correcting) { app.passbook.sync.StatedBalances.all(appContext).containsKey(key) }
        @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
        androidx.compose.material3.ModalBottomSheet(onDismissRequest = { correcting = false }, containerColor = c.surface, contentColor = c.ink) {
            SheetForm(actions = {
                PrimaryButton("Save", {
                    Money.parse(draft)?.let { app.passbook.sync.StatedBalances.set(appContext, key, it); app.passbook.sync.SyncWork.now(appContext, fetch = false) }
                    correcting = false
                }, enabled = Money.parse(draft) != null)
                if (has) QuietButton("Go back to Passbook's own figure", { app.passbook.sync.StatedBalances.set(appContext, key, null); app.passbook.sync.SyncWork.now(appContext, fetch = false); correcting = false }, danger = true)
            }) {
                Heading(if (card) "What is owed now" else "Balance now")
                T("Type the figure your bank's own app shows right now. Passbook starts from it and adds what it reads afterwards. The difference from its own figure is kept under Ledger health, and a later statement takes over again.", PbType.caption, c.inkMuted)
                EntryField(draft, { draft = it.filter { ch -> ch.isDigit() || ch == '.' }.take(14) }, "Rupees", number = true)
            }
        }
    }
    Screen(if (card) c.toneInvest else c.toneHome, a?.let(::bankOf) ?: if (missing) "Account" else " ", root = false, onBack = onBack) {
        if (a == null || loadedRows == null) { if (a == null && missing) item(key = "gone") { GoneCard("account") } else pageSkeleton(); return@Screen }
        val series = balanceSeries(a, rows)
        val shown = since(series, reach.days)
        val month = Dates.monthKey(Dates.currentMonth())
        val thisMonth = rows.filter { it.cashflowMonth == month }
        // The figure first, centred, with the day it is for; then the range; then the chart with its scale on the right.
        item(key = "hero") {
            // "Balance on 4 Dec, 1,24,000 rupees", in one stop. The logo is the bank the page's title already names.
            Column(Modifier.fillMaxWidth().readAsOne(), horizontalAlignment = Alignment.CenterHorizontally) {
                Logo(Brands.bank(a.name), a.name, size = 44.dp, modifier = Modifier.unspoken())
                Gap(PbSpace.s3)
                T((if (card && held == null && (a.balanceMinor ?: 0L) > 0) "Held for you on " else if (card) "Owed on " else if (a.balanceMinor == null) "Net change to " else "Balance on ") + accountFigureAt(held?.at, cardAsOf, a.balanceAsOf, series.lastOrNull()?.at)?.let { Dates.longDate(it).substringAfter(", ") }.orEmpty(), PbType.caption, c.inkMuted, maxLines = 1)
                val figure = held?.value ?: a.balanceMinor?.let { if (card) abs(it) else it } ?: series.lastOrNull()?.value
                if (figure != null) Amount(figure, PbType.amountDisplay, Modifier.padding(top = PbSpace.s1, start = PbSpace.s2, end = PbSpace.s2), showSign = a.balanceMinor == null, showPaise = false)
                else T("—", PbType.amountDisplay, c.inkFaint)
            }
        }
        item(key = "range") {
            Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2, Alignment.CenterHorizontally)) {
                Reach.entries.forEach { r -> ChoiceChip(r.label, r == reach, { reach = r; held = null }, says = r.says) }
            }
        }
        item(key = "chart") {
            // One point per day, the closing figure: money passing through within a day is not a change in the balance.
            val daily = remember(shown) { dailyClose(shown) }
            // Said in one sentence from the same points: where the line starts and ends, and its lowest and highest between.
            val said = remember(daily, card, a.balanceMinor == null) { Spoken.trend(if (card) "Amount owed" else if (a.balanceMinor == null) "Net change" else "Balance", daily) }
            // In steps: a balance stays where it was until the next payment and then jumps. A straight line between two known days
            // would draw a balance on the days between that the account never had.
            Card { TrendChart(daily, said, height = 220.dp, color = if (card) c.accent else c.gain, solid = true, axis = true, onSelect = { held = it }, steps = true) }
        }
        item(key = "details") {
            Card {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label("Account details", Modifier.weight(1f))
                    InfoButton(if (card) "Amount owed" else "Balance", listOf(provenance(a), "The line is worked back from the current figure by undoing each transaction in turn, so it only reaches as far as the transactions that have been read."))
                }
                // [copy] is what goes to the clipboard: the digits themselves, not the dots drawn in front of them.
                @Composable fun line(label: String, value: String, copy: String? = null) = DetailLine(label, value, copy)
                // The label says "ending", so the digits are said alone.
                DetailLine(if (card) "Card ending" else "Account ending", Masked.digits(a.masked), copy = a.masked.takeIf { it.any(Char::isDigit) }, says = Masked.spoken(a.masked).removePrefix("ending ").ifEmpty { "Not known" })
                line("Bank", bankOf(a), copy = bankOf(a))
                line("Type", if (card) "Credit card" else "Bank account")
                line(if (card) "Owed from" else "Balance from", (a.balanceSource ?: "not known yet").replaceFirstChar { it.uppercase() })
                line("Statements", Proof.confirmed(confirmed) ?: if (provedTo != null) "Confirmed to ${provedTo.short()}" else "None that add up")
                // When the figure here and the bank's own app disagree, the owner can say what the bank shows.
                QuietButton(if (card) "Correct what is owed" else "Correct this balance", { correcting = true }, Modifier.offset(x = (-12).dp))
            }
        }
        item(key = "month") {
            Card {
                Label("This month")
                Gap(PbSpace.s2)
                Row(horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
                    val inSum = thisMonth.filter { it.amountMinor > 0 }.sumOf { it.amountMinor }
                    val outSum = thisMonth.filter { it.amountMinor < 0 }.sumOf { -it.amountMinor }
                    Column(Modifier.weight(1f).readAsOne()) { T(if (card) "Paid back" else "In", PbType.caption, c.inkMuted); Amount(inSum, PbType.section, showPaise = false, tint = if (inSum > 0) c.gain else null) }
                    Column(Modifier.weight(1f).readAsOne()) { T(if (card) "Spent" else "Out", PbType.caption, c.inkMuted); Amount(outSum, PbType.section, showPaise = false) }
                    Column(Modifier.weight(1f).readAsOne()) { T("Transactions", PbType.caption, c.inkMuted); T(thisMonth.size.toString(), PbType.section) }
                }
            }
        }
        item(key = "record") {
            Card(padded = false) {
                val inStatement = rows.count { it.inStatement }
                ValueRow("Statements", when {
                    mineDocs.isEmpty() -> "None read for this account yet"
                    mineDocs.any { it.balanced == false } -> "${mineDocs.size} read · ${mineDocs.count { it.balanced == false }} not adding up"
                    provedTo != null -> "${mineDocs.size} read · " + (Proof.confirmed(confirmed) ?: "Confirmed to ${provedTo.short()}").replaceFirstChar { it.lowercase() }
                    else -> "${mineDocs.size} read · no totals to check"
                }, subtitleColor = if (mineDocs.any { it.balanced == false }) c.stale else null, onClick = { openProof(a.id) },
                    leading = { ProofMark(when { mineDocs.any { it.balanced == false } -> ProofTone.Off; provedTo != null -> ProofTone.Ok; else -> ProofTone.Unknown }) },
                    // Said as a sentence on a line of its own ("76 of 88 transactions are in a statement"); "76 of 88 rows" at the
                    // row's end said neither what was counted nor what it was counted against.
                    below = { ProofWords.inStatements(inStatement, rows.size)?.let { T(it, PbType.caption, c.inkMuted) } },
                    trailing = { LineIcon(Glyph.Chevron, c.inkFaint, 20.dp) })
            }
        }
        if (rows.isNotEmpty()) {
            section("Transactions")
            val zone = MoneyTime.zone
            rows.take(60).groupBy { java.time.Instant.ofEpochMilli(it.postedAt).atZone(zone).toLocalDate() }.forEach { (day, list) ->
                item(key = "d-$day") { T(Dates.longDate(list.first().postedAt).substringBeforeLast(" "), PbType.caption, c.inkMuted, Modifier.padding(start = PbSpace.s1)) }
                item(key = "dc-$day") { Card(padded = false) { list.forEachIndexed { i, r -> if (i > 0) Rule(); TxnRowItem(r, onClick = { openTxn(r.id) }) } } }
            }
            if (rows.size > 60) item(key = "more") { T("Showing the latest 60 of ${rows.size}. Search in Transactions for older ones.", PbType.caption, c.inkMuted) }
        }
    }
}

/** Home's "Balance not known yet" opens an account with its balance sheet already up: the account to ask for, taken once by that page. */
internal object BalanceAsk {
    @Volatile private var pending: Long? = null
    fun ask(id: Long) { pending = id }
    fun take(id: Long): Boolean = (pending == id).also { if (it) pending = null }
}
