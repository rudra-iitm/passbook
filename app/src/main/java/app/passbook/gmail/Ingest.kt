package app.passbook.gmail

import app.passbook.data.Account
import app.passbook.data.FundBuy
import app.passbook.data.PassbookDao
import app.passbook.data.RawRecord
import app.passbook.data.Seed
import app.passbook.data.Txn
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

/**
 * Rebuilds the ledger from the stored emails. The emails are the record; the ledger is derived,
 * so it can be thrown away and rebuilt whenever a reader improves.
 */
object Ingest {
    private val IST: ZoneId = ZoneId.of("Asia/Kolkata")
    private val monthKey = DateTimeFormatter.ofPattern("yyyy-MM")
    private const val CARD_PAYMENT = 10L   // Seed category "Card payment"
    private const val INVESTMENT = 15L     // Seed category "Investment"
    private val dayMonth = DateTimeFormatter.ofPattern("d MMM", java.util.Locale.ENGLISH)
    private val debitCard = Regex("debit\\s+card", RegexOption.IGNORE_CASE)

    /** [matched]: statement rows that confirmed an alert, per statement. [added]: rows no alert had announced. */
    data class Result(val emails: Int, val transactions: Int, val accounts: Int, val fundBuys: Int, val matched: Map<String, Int> = emptyMap(), val added: Map<String, Int> = emptyMap())

    /** One line of a read statement. [amountMinor] is signed like the ledger. */
    class StatementLine(val day: LocalDate, val amountMinor: Long, val description: String, val payee: String?, val category: String?, val mode: String?, val reference: String?, val balanceMinor: Long?, val number: Int)

    /** A statement that has been read and checked. [closingMinor] is signed like the ledger: what is owed on a card is negative. */
    class Statement(
        val docId: String, val institution: String, val kind: String, val last4: String, val from: LocalDate?, val to: LocalDate?, val closingMinor: Long?, val balanced: Boolean?,
        val origin: String, val receivedAt: Long, val label: String, val rows: List<StatementLine>,
    )

    private class Pending(
        val accountId: Long, val reading: Readers.BankTxn, val postedAt: Long, val sender: String, val receivedAt: Long, var categoryId: Long? = null, var source: String = "rules",
        var statement: Statement? = null, var line: StatementLine? = null, val fromStatement: Boolean = false, var note: String? = null,
    )

    private fun bank(sender: String, said: String?, kind: String?): String? =
        // Only the sender's address names the institution. A reader's own idea of the bank ([said]) is not used: it comes from the
        // email's text, which anyone can write, and an unknown sender must never be able to open an account in the ledger.
        Institutions.of(sender)?.let { if (kind == "card" && !it.endsWith("Card")) "$it Card" else it }

    suspend fun rebuild(dao: PassbookDao, statements: List<Statement> = emptyList(), manual: app.passbook.data.ManualDao? = null): Result? {
        val emails = dao.allEmails()
        val byId = emails.associateBy { it.id }
        val labels = HashMap<Readers.BankTxn, Pair<String?, String>>()   // category name and which reader, per transaction
        val read = dao.allReadings().mapNotNull { x ->
            val e = byId[x.emailId] ?: return@mapNotNull null
            val reading: Readers.Reading? = when (x.kind) {
                "txn" -> Readers.BankTxn(bank(e.sender, x.institution, x.accountKind) ?: return@mapNotNull null, x.accountKind ?: "bank", x.last4.orEmpty(), x.amountMinor ?: return@mapNotNull null,
                    x.atMs, java.time.LocalDate.parse(x.day ?: return@mapNotNull null), x.payee, null, x.mode ?: "OTHER", x.reference, x.source.orEmpty()).also { labels[it] = x.category to x.readBy }
                "balance" -> Readers.Balance(bank(e.sender, x.institution, "bank") ?: return@mapNotNull null, x.last4.orEmpty(), x.amountMinor ?: return@mapNotNull null, java.time.LocalDate.parse(x.day ?: return@mapNotNull null), x.source.orEmpty())
                "fund" -> Readers.FundBuy(x.scheme ?: return@mapNotNull null, x.amountMinor ?: return@mapNotNull null, (x.units ?: "0").toBigDecimal(), (x.nav ?: "0").toBigDecimal(), x.orderId ?: x.emailId, x.source.orEmpty())
                else -> null
            }
            reading?.let { e to it }
        }.sortedBy { it.first.receivedAt }
        if (read.isEmpty()) return null

        // Accounts are discovered from the emails that name them.
        val accountIds = LinkedHashMap<String, Long>()
        val accounts = LinkedHashMap<Long, Account>()
        fun accountFor(institution: String, kind: String, last4: String): Long =
            accountIds.getOrPut("$institution|$last4") {
                val id = accountIds.size + 1L
                accounts[id] = Account(id, institution, kind, last4, null, null, null, null)
                id
            }
        // A debit card spends from its bank account; it is not an account of its own.
        fun viaDebitCard(r: Readers.BankTxn) = r.accountKind == "card" && debitCard.containsMatchIn(r.source)
        fun homeAccount(r: Readers.BankTxn): Long? =
            if (viaDebitCard(r)) accounts.values.singleOrNull { it.kind == "bank" && it.name == r.institution.removeSuffix(" Card") }?.id else null
        read.forEach { (_, r) -> if (r is Readers.BankTxn && r.last4.isNotEmpty() && !viaDebitCard(r)) accountFor(r.institution, r.accountKind, r.last4) }
        read.forEach { (_, r) -> if (r is Readers.BankTxn && r.last4.isNotEmpty() && viaDebitCard(r) && homeAccount(r) == null) accountFor(r.institution, r.accountKind, r.last4) }

        val pending = mutableListOf<Pending>()
        val seen = HashSet<String>()
        for ((e, r) in read) {
            if (r !is Readers.BankTxn) continue
            val accountId = homeAccount(r) ?: if (r.last4.isNotEmpty()) accountFor(r.institution, r.accountKind, r.last4)
            else accounts.values.singleOrNull { it.name == r.institution }?.id ?: continue   // account not named and not unique: leave unread
            // The same event can be announced by two emails; the reference tells them apart.
            if (r.reference != null && !seen.add("$accountId|${r.amountMinor}|${r.reference}")) continue
            val received = Instant.ofEpochMilli(e.receivedAt).atZone(IST)
            val postedAt = r.at ?: if (received.toLocalDate() == r.day) e.receivedAt else r.day.atTime(12, 0).atZone(IST).toInstant().toEpochMilli()
            val (categoryName, readBy) = labels[r] ?: (null to "rules")
            pending += Pending(accountId, r, postedAt, e.sender, e.receivedAt, Seed.categories.firstOrNull { it.name == categoryName }?.id, readBy)
        }

        // Statements. A row that matches an alert confirms it; a row no alert announced becomes a transaction of its own.
        val matched = HashMap<String, Int>(); val added = HashMap<String, Int>()
        val statementAccount = HashMap<String, Long>()
        val counted = HashMap<String, Int>()   // rows already taken from an earlier statement of the same account (periods can overlap)
        for (s in statements.sortedWith(compareBy<Statement> { it.balanced != true }.thenBy { it.to ?: LocalDate.MAX })) {
            val name = if (s.kind == "card" && !s.institution.endsWith("Card")) "${s.institution} Card" else s.institution
            val sameBank = accounts.values.filter { it.name == name }
            val accountId = sameBank.firstOrNull { s.last4.isNotEmpty() && (it.masked.endsWith(s.last4) || s.last4.endsWith(it.masked)) }?.id
                ?: sameBank.singleOrNull()?.id
                ?: accountFor(name, s.kind, s.last4.ifEmpty { "····" })
            statementAccount[s.docId] = accountId
            val open = pending.filter { it.accountId == accountId && it.line == null && !it.fromStatement }.toMutableList()
            val local = HashMap<String, Int>()
            for (row in s.rows) {
                // Two statements of one account word the same row differently, so a row is known by its day and amount alone;
                // the count per statement keeps genuine repeats (two ₹40 payments on one day).
                val k = "$accountId|${row.day}|${row.amountMinor}"
                val n = local.merge(k, 1, Int::plus)!!
                if (n <= (counted[k] ?: 0)) continue
                val near = open.filter { it.reading.amountMinor == row.amountMinor && abs(ChronoUnit.DAYS.between(it.reading.day, row.day)) <= 3 }
                val hit = near.firstOrNull { p -> p.reading.reference?.let { it.length >= 6 && row.description.contains(it) } == true }
                    ?: near.minByOrNull { abs(ChronoUnit.DAYS.between(it.reading.day, row.day)) }
                if (hit != null) {
                    hit.statement = s; hit.line = row; hit.note = null; open.remove(hit); matched.merge(s.docId, 1, Int::plus)
                } else {
                    val a = accounts.getValue(accountId)
                    val r = Readers.BankTxn(a.name, a.kind, a.masked, row.amountMinor, null, row.day, row.payee, null, row.mode ?: "OTHER", row.reference, row.description)
                    pending += Pending(accountId, r, row.day.atTime(12, 0).atZone(IST).toInstant().toEpochMilli(), s.origin, s.receivedAt,
                        Seed.categories.firstOrNull { it.name == row.category }?.id, "cloud", s, row, fromStatement = true)
                    added.merge(s.docId, 1, Int::plus)
                }
            }
            local.forEach { (k, n) -> counted[k] = maxOf(counted[k] ?: 0, n) }
            // An alert inside a statement that adds up, with no row to match: the money may not have moved after all.
            if (s.balanced == true && s.from != null && s.to != null) open.forEach { p ->
                if (p.reading.day >= s.from && p.reading.day <= s.to.minusDays(3)) p.note = "No matching row in the ${s.label}. The payment may have failed or been reversed."
            }
        }

        // Money leaving one of your accounts and arriving in another within a day and a half is your own transfer.
        val incoming = pending.filter { it.reading.amountMinor > 0 }.toMutableList()
        for (out in pending.filter { it.reading.amountMinor < 0 }) {
            val match = incoming.firstOrNull { it.accountId != out.accountId && it.reading.amountMinor == -out.reading.amountMinor && abs(it.postedAt - out.postedAt) <= 36 * 3600_000L } ?: continue
            out.categoryId = Seed.OWN_TRANSFER; match.categoryId = Seed.OWN_TRANSFER; out.source = "transfer"; match.source = "transfer"; incoming.remove(match)
        }

        // Money to or from the owner's own name is theirs even when only one side of it was seen.
        val owners = Reconcile.ownerNames(emails.asSequence().map { it.body })
        for (p in pending) if (p.source != "transfer" && Reconcile.isOwner(p.reading.payee, owners)) { p.categoryId = Seed.OWN_TRANSFER; p.source = "transfer" }

        // A bank debit that paid for a fund purchase is an investment, and says which fund. One debit can cover several purchases.
        val buysRead = read.mapNotNull { (e, r) -> (r as? Readers.FundBuy)?.let { Reconcile.Buy(it.orderId, it.scheme, it.amountMinor, Instant.ofEpochMilli(e.receivedAt).atZone(IST).toLocalDate()) } }
        val outgoing = pending.withIndex().filter { (_, p) -> p.reading.amountMinor < 0 && p.source != "transfer" }
        val paidFor = Reconcile.matchBuys(outgoing.map { (i, p) -> Reconcile.Debit(i, -p.reading.amountMinor, p.reading.day) }, buysRead)
        for ((i, p) in outgoing) {
            val bought = paidFor[i]
            if (bought != null) {
                p.categoryId = INVESTMENT; p.source = "match"
                p.note = "Paid for " + bought.joinToString(" and ") { it.scheme } + " (units allotted ${bought.first().day.format(dayMonth)})."
            } else if (p.categoryId == null && Reconcile.isInvestmentRail(p.reading.payee)) { p.categoryId = INVESTMENT; p.source = "rule" }
        }

        for ((e, r) in read) {
            if (r !is Readers.Balance) continue
            val id = accountIds["${r.institution}|${r.last4}"] ?: accountFor(r.institution, "bank", r.last4)
            val a = accounts.getValue(id)
            if (a.balanceAsOf == null || e.receivedAt > a.balanceAsOf) accounts[id] = a.copy(balanceMinor = r.balanceMinor, balanceAsOf = e.receivedAt, balanceSource = "alert email")
        }

        // The newest statement gives each account a checked balance; alerts since then are added on top.
        for ((accountId, list) in statements.filter { it.closingMinor != null && it.to != null && statementAccount[it.docId] != null }.groupBy { statementAccount.getValue(it.docId) }) {
            val s = list.maxBy { it.to!! }
            val a = accounts.getValue(accountId)
            val end = s.to!!.plusDays(1).atStartOfDay(IST).toInstant().toEpochMilli() - 1
            val since = pending.filter { it.accountId == accountId && it.reading.day > s.to }
            // A card bill paid from a bank account is often announced only by the bank. Such a payment, made after the statement
            // closed and not already paired with a credit on the card, still reduces what the card is owed.
            val paid = if (a.kind != "card") 0L else {
                val cardsOfBank = accounts.values.count { it.kind == "card" && it.name == a.name }
                pending.filter { p ->
                    val from = accounts.getValue(p.accountId)
                    from.kind == "bank" && p.categoryId == CARD_PAYMENT && p.source != "transfer" && p.reading.amountMinor < 0 && p.reading.day > s.to &&
                        (from.name == a.name.removeSuffix(" Card") && cardsOfBank == 1 || accounts.values.count { it.kind == "card" } == 1)
                }.sumOf { -it.reading.amountMinor }
            }
            accounts[accountId] = if (a.balanceAsOf != null && a.balanceAsOf > end) a.copy(reconciledTo = end.takeIf { s.balanced != false })
            else a.copy(balanceMinor = s.closingMinor!! + since.sumOf { it.reading.amountMinor } + paid, balanceAsOf = since.maxOfOrNull { it.postedAt } ?: end,
                balanceSource = (if (since.isEmpty()) "statement" else "statement plus ${since.size} alerts since") + (if (paid > 0) ", less payments from your bank" else ""), reconciledTo = end.takeIf { s.balanced != false })
        }

        dao.clearRecords(); dao.clearTxns(); dao.clearAccounts(); dao.clearCategories(); dao.clearFundBuys()
        dao.insertCategories(Seed.categories)
        dao.insertAccounts(accounts.values.toList())
        // Ids are given in date order, so a transaction keeps its id across rebuilds and an open screen stays on it.
        for ((i, p) in pending.sortedBy { it.postedAt }.withIndex()) {
            val r = p.reading
            val id = dao.insertTxn(
                Txn(id = i + 1L, accountId = p.accountId, postedAt = p.postedAt, amountMinor = r.amountMinor, payee = r.payee ?: "Cash withdrawal".takeIf { r.mode == "ATM" }, payeeRaw = r.payee, categoryId = p.categoryId, categorySource = if (p.categoryId != null) p.source else null,
                    mode = r.mode, reference = r.reference, inStatement = p.line != null, cashflowMonth = r.day.format(monthKey), note = p.note)
            )
            val records = ArrayList<RawRecord>(2)
            if (!p.fromStatement) records += RawRecord(txnId = id, kind = "email", origin = p.sender, receivedAt = p.receivedAt, locator = null, rawText = r.source)
            val s = p.statement; val line = p.line
            if (s != null && line != null) records += RawRecord(txnId = id, kind = "statement", origin = s.origin, receivedAt = s.receivedAt, locator = "${s.label} · row ${line.number}",
                rawText = line.description + " · " + app.passbook.ui.Money.plain(line.amountMinor, true) + (line.balanceMinor?.let { " · balance " + app.passbook.ui.Money.plain(it, true) } ?: ""))
            dao.insertRecords(records)
        }
        val buys = read.mapNotNull { (e, r) -> (r as? Readers.FundBuy)?.let { FundBuy(it.orderId, it.scheme, it.amountMinor, it.units.toPlainString(), it.nav.toPlainString(), e.receivedAt, it.source) } }
        dao.insertFundBuys(buys)
        dao.applyRules()   // decisions already made about payees survive a rebuild
        dao.applyTxnChoices()   // and so do categories chosen for single transactions that name no payee
        if (manual != null) app.passbook.data.Manual.apply(dao, manual)   // what the owner typed in is laid back over the rebuilt ledger
        return Result(emails.size, pending.size, accounts.size, buys.size, matched, added)
    }
}
