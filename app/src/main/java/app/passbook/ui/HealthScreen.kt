package app.passbook.ui

import app.passbook.data.MoneyTime
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.passbook.PassbookApp
import app.passbook.data.Account
import app.passbook.data.PassbookDao
import app.passbook.data.TxnRow
import app.passbook.gmail.Reconcile
import app.passbook.statements.StatementDoc
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/**
 * What the last ledger build found wrong between the banks' stated balances and the payments read. Kept between runs of the app,
 * with the data it was found in ([app.passbook.data.OwnerPrefs]): an entry names a bank, an account's last digits and amounts, so
 * the owner's are not listed while sample data is open, and what a build of the sample finds is not left for the owner's ledger.
 */
object DriftStore {
    private const val PREFS = "passbook-health"
    class Entry(val account: String, val drift: Reconcile.Drift)
    val found = MutableStateFlow<List<Entry>>(emptyList())

    fun save(context: Context, drifts: Map<String, List<Reconcile.Drift>>) {
        val text = drifts.flatMap { (account, list) -> list.map { listOf(account.replace("\n", " "), it.fromAt, it.toAt, it.seenMinor, it.changedMinor).joinToString("\t") } }.joinToString("\n")
        app.passbook.data.OwnerPrefs.of(context, PREFS).edit().putString("drift", text).apply(); load(context)
    }
    fun load(context: Context) {
        found.value = app.passbook.data.OwnerPrefs.of(context, PREFS).getString("drift", "").orEmpty().lines().mapNotNull { line ->
            val p = line.split("\t"); if (p.size != 5) return@mapNotNull null
            runCatching { Entry(p[0], Reconcile.Drift(p[1].toLong(), p[2].toLong(), p[3].toLong(), p[4].toLong())) }.getOrNull()
        }
    }
}

/** Checks of the ledger against itself, apart from the screen so each is tested. None of them changes anything. */
object LedgerHealth {
    /** Payments that look the same and that no statement has confirmed: the same account, day and amount, two or more times. */
    fun possibleDuplicates(rows: List<TxnRow>, zone: ZoneId = MoneyTime.zone): List<List<TxnRow>> =
        rows.filter { !it.inStatement }.groupBy { Triple(it.accountLabel, Instant.ofEpochMilli(it.postedAt).atZone(zone).toLocalDate(), it.amountMinor) }
            .values.filter { it.size >= 2 }.sortedByDescending { it.first().postedAt }

    /**
     * For each account, the whole months between its first payment and last month that no read statement covers. In those months
     * the ledger rests on alert emails alone. A statement covers a month when its period overlaps any day of it.
     */
    fun statementGaps(accounts: List<Account>, rows: List<TxnRow>, docs: List<StatementDoc>, today: LocalDate, zone: ZoneId = MoneyTime.zone): Map<Account, List<YearMonth>> =
        accounts.filter { it.kind == "bank" || it.kind == "card" }.mapNotNull { a ->
            val mine = rows.filter { it.accountName == a.name && it.masked == a.masked }
            val first = mine.minOfOrNull { it.postedAt }?.let { YearMonth.from(Instant.ofEpochMilli(it).atZone(zone)) } ?: return@mapNotNull null
            val last = YearMonth.from(today).minusMonths(1)
            // The same statements the account's own page and the proof page count as this account's.
            val periods = Proof.docsFor(a, docs)
                .mapNotNull { d -> val f = d.periodFrom?.let(LocalDate::parse); val t = d.periodTo?.let(LocalDate::parse); if (f != null && t != null) f to t else null }
            val missing = generateSequence(first) { it.plusMonths(1) }.takeWhile { !it.isAfter(last) }.filter { m -> periods.none { (f, t) -> !f.isAfter(m.atEndOfMonth()) && !t.isBefore(m.atDay(1)) } }.toList()
            if (missing.isEmpty()) null else a to missing
        }.toMap()
}

/**
 * How far the ledger can be trusted, in one place: where a bank's balances and the payments read disagree, payments that may
 * have been counted twice, months no statement confirms, and how each headline figure is put together.
 */
@Composable
fun HealthScreen(dao: PassbookDao, onBack: () -> Unit, openTxn: (Long) -> Unit, openAccount: (Long) -> Unit, openNotCounted: () -> Unit = {}) {
    val c = LocalPb.current
    val host = LocalContext.current.applicationContext as PassbookApp
    val rows by remember(dao) { dao.allTxns() }.collectAsStateWithLifecycle(null as List<TxnRow>?)
    val accounts by remember(dao) { dao.accounts() }.collectAsStateWithLifecycle(emptyList())
    val docs by remember(host) { host.statements.dao().docs() }.collectAsStateWithLifecycle(emptyList())
    val drifts by DriftStore.found.collectAsStateWithLifecycle()
    val notCounted by remember(dao) { dao.notCounted() }.collectAsStateWithLifecycle(emptyList())
    val today = remember { MoneyTime.today() }
    val months = remember { java.time.format.DateTimeFormatter.ofPattern("MMM yyyy", java.util.Locale.ENGLISH) }

    Screen(c.toneNeutral, "Ledger health", root = false, onBack = onBack) {
        val all = rows
        if (all == null) { pageSkeleton(); return@Screen }
        val dupes = LedgerHealth.possibleDuplicates(all)
        val gaps = LedgerHealth.statementGaps(accounts, all, docs, today)
        if (drifts.isEmpty() && dupes.isEmpty() && gaps.isEmpty() && notCounted.isEmpty()) item(key = "fine") { Banner("Nothing to check.", "The banks' balances agree with the payments read, nothing looks counted twice, and every month has a statement.", PillTone.Ok) }

        if (drifts.isNotEmpty()) {
            section("Balances that do not add up")
            item(key = "drift") {
                Card(padded = false) {
                    drifts.forEachIndexed { i, e ->
                        if (i > 0) Rule()
                        val d = e.drift
                        ValueRow(Masked.named(e.account.substringBefore('|'), e.account.substringAfter('|', "")), "Between ${Dates.shortDateTime(d.fromAt)} and ${Dates.shortDateTime(d.toAt)} the bank's balance changed by ${Money.plain(d.changedMinor)}; the payments read in that time come to ${Money.plain(d.seenMinor)}.",
                            trailing = { Pill(Money.plain(kotlin.math.abs(d.gapMinor)) + if (d.gapMinor < 0) " more went out" else " more came in", PillTone.Stale) })
                    }
                }
            }
            item(key = "drift-note") { T("A difference means money moved without an alert being read, or an alert was read twice. A statement for that period settles it.", PbType.caption, c.inkMuted) }
        }
        if (notCounted.isNotEmpty()) {
            section("Not counted")
            item(key = "not-counted") {
                Card(padded = false) {
                    val n = notCounted.size
                    ValueRow("$n alert${if (n == 1) " is" else "s are"} not in your bank's statements and ${if (n == 1) "is" else "are"} not counted",
                        "Statements that add up cover ${if (n == 1) "its days" else "their days"} without ${if (n == 1) "it" else "them"}. Open one to count it anyway.",
                        onClick = openNotCounted, trailing = { LineIcon(Glyph.Chevron, c.inkFaint) })
                }
            }
        }
        if (dupes.isNotEmpty()) {
            section("Possibly counted twice")
            item(key = "dupes-note") { T("The same account, day and amount, and no statement has confirmed them. Two real payments can look like this; open one to check.", PbType.caption, c.inkMuted) }
            dupes.take(20).forEachIndexed { i, group -> item(key = "dupe-$i") { Card(padded = false) { group.forEachIndexed { j, t -> if (j > 0) Rule(); TxnLine(t) { openTxn(t.id) } } } } }
        }
        if (gaps.isNotEmpty()) {
            section("Months with no statement")
            item(key = "gaps") {
                Card(padded = false) {
                    gaps.entries.forEachIndexed { i, (a, list) ->
                        if (i > 0) Rule()
                        ValueRow(Masked.named(bankOf(a), a.masked), list.joinToString(", ") { it.format(months) }, onClick = { openAccount(a.id) }, leading = { Logo(Brands.bank(a.name), a.name) }, trailing = { LineIcon(Glyph.Chevron, c.inkFaint) })
                    }
                }
            }
            item(key = "gaps-note") { T("In these months the ledger rests on alert emails alone. A payment the bank sent no alert for would be missing.", PbType.caption, c.inkMuted) }
        }
        section("How the figures are made")
        item(key = "how") {
            val banks = accounts.filter { it.kind == "bank" }; val cards = accounts.filter { it.kind == "card" }
            val month = Dates.monthKey(Dates.currentMonth())
            val spend = all.filter { it.cashflowMonth == month && it.amountMinor < 0 && !it.isOwnTransfer && it.categoryKind != "transfer" && it.categoryKind != "income" }
            Card {
                Column(Modifier.fillMaxWidth()) {
                    T("Net worth", PbType.bodyStrong)
                    T("The latest balance known for each of ${banks.size} bank account${if (banks.size == 1) "" else "s"}" + (if (banks.any { it.balanceMinor == null }) " (${banks.count { it.balanceMinor == null }} with no balance yet)" else "") +
                        ", plus the value of your investments, less what is owed on ${cards.size} card${if (cards.size == 1) "" else "s"}. Each balance says on the account's page where it came from and when.", PbType.caption, c.inkMuted)
                    Gap(PbSpace.s3)
                    T("Spent this month", PbType.bodyStrong)
                    T("The sum of ${spend.size} payment${if (spend.size == 1) "" else "s"} out this month, less refunds of them: ${Money.plain(app.passbook.data.Spending.ofRows(all.filter { it.cashflowMonth == month }))}. Transfers between your own accounts, card bill payments, investments and cash withdrawals are not spending and are left out.", PbType.caption, c.inkMuted)
                    Gap(PbSpace.s3)
                    T("Confirmed by a statement", PbType.bodyStrong)
                    val read = docs.count { it.status == StatementDoc.READ && it.filename.isNotEmpty() && it.accountKind != app.passbook.statements.Statements.HOLDINGS }
                    T(if (read == 0) "No statement has been read yet, so every transaction comes from an alert email alone."
                        else "${all.count { it.inStatement }} of ${all.size} transactions also appear in one of the $read statements read. The rest come from an alert email only.", PbType.caption, c.inkMuted)
                }
            }
        }
    }
}

/** One transaction as a plain row, for lists outside the Transactions page. */
@Composable
internal fun TxnLine(t: TxnRow, leading: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    val c = LocalPb.current
    ValueRow(t.payee?.let { brandAlias(it) ?: it } ?: if (t.amountMinor < 0) "Unknown payee" else "Unknown sender", listOfNotNull(t.countLabel, t.accountShort, Dates.shortDateTime(t.postedAt)).joinToString(" · "), onClick = onClick,
        subtitleColor = if (t.excluded) c.stale else null,
        leading = leading ?: { MarkLogo(t, rowMark(t, null), androidx.compose.ui.unit.Dp(40f)) },
        trailing = { Amount(t.amountMinor, PbType.rowAmount, showSign = true, showPaise = t.amountMinor % 100 != 0L, tint = if (t.excluded) c.inkFaint else if (t.amountMinor > 0) c.gain else null) })
}
