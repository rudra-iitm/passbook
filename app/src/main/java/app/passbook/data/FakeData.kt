package app.passbook.data

import app.passbook.statements.StatementDoc
import app.passbook.statements.StatementRow
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.random.Random

/**
 * Fills an empty database with fictional data so every screen can be built and checked
 * before any real source is connected. Deterministic: the same seed gives the same ledger.
 */
object FakeData {
    private val zone: ZoneId = ZoneId.systemDefault()
    private fun LocalDateTime.ms() = atZone(zone).toInstant().toEpochMilli()
    private val monthKey = DateTimeFormatter.ofPattern("yyyy-MM")
    private val shortDate = DateTimeFormatter.ofPattern("dd-MM-yy")
    private val slashDate = DateTimeFormatter.ofPattern("dd/MM/yy")
    private val dayMonth = DateTimeFormatter.ofPattern("d MMM", java.util.Locale.ENGLISH)
    private const val REFUND = 11L   // Seed category "Refund", where Ingest first files a matched refund

    private data class Spot(val payee: String?, val handle: String, val categoryId: Long?, val min: Int, val max: Int, val weight: Int)

    private val spots = listOf(
        Spot("Cafe Aroma", "cafearoma@kvb", 3, 180, 650, 9),
        Spot("Greenbasket", "greenbasket@kvb", 2, 400, 2200, 8),
        Spot("Metro Card", "metrocard@syb", 4, 200, 500, 5),
        Spot("Auto ride", "ride.pay@kvb", 4, 60, 320, 7),
        Spot("Dosa Corner", "dosacorner@syb", 3, 120, 420, 6),
        Spot("Pharma Plus", "pharmaplus@kvb", 6, 150, 1400, 2),
        // A subscription is paid once a month (below), never drawn at random here: extra random ₹199 Streamly rows made its median
        // gap 9 days. This fixed-price spot takes its place so the random draws for every other row stay as they were.
        Spot("City Parking", "cityparking@kvb", 4, 40, 40, 1),
        Spot("Brightwear", "brightwear@syb", 5, 900, 3800, 2),
        Spot(null, "q48213907@ybl", null, 80, 1500, 3),           // unknown payee: stays a prompt
        Spot("Mega Mart", "megamart@kvb", null, 600, 3400, 2),     // known payee, no category yet
    )

    /** One generated transaction that a statement covers, kept so the statements are written from exactly the rows the ledger holds. */
    private class Made(val id: Long, val accountId: Long, val at: LocalDateTime, val amountMinor: Long, val payee: String?, val mode: String, val reference: String, val detail: String)
    private val made = mutableListOf<Made>()
    private var until: LocalDateTime = LocalDateTime.MAX

    private class Demo(val id: Long, val bank: String, val institution: String, val kind: String, val masked: String, val balanceMinor: Long)
    private val demoAccounts = listOf(
        Demo(1, "kaveribank", "Kaveri Bank", "bank", "4821", 14231840),
        // High enough that, worked back through three months of salary in and transfers out, it never reads as overdrawn.
        Demo(2, "sahyadribank", "Sahyadri Bank", "bank", "0937", 28490500),
        Demo(3, "malabarcard", "Malabar", "card", "7716", -2364075),
    )

    /**
     * Seeds the sample ledger and returns the sample statements that go with it, for the statements database (a separate file, so
     * the caller writes them after this transaction). Every closed month of every account gets one statement, worked back from the
     * account's balance today: its opening balance plus its rows is its closing balance, and its rows are exactly the ledger's rows
     * marked as in a statement. Returns nothing when the ledger was already there.
     */
    suspend fun seedIfEmpty(dao: PassbookDao, today: LocalDate = LocalDate.now()): List<Pair<StatementDoc, List<StatementRow>>> {
        if (dao.txnCount() > 0 || dao.emailCountNow() > 0) return emptyList()
        made.clear(); openRows.clear()
        val rnd = Random(20261113)
        val thisMonth = YearMonth.from(today)
        val lastStatementEnd = thisMonth.minusMonths(1).atEndOfMonth()
        // Nothing is dated after this moment: opened early on the 1st, the sample's new month is still empty, as a real one would be.
        until = if (today == LocalDate.now()) LocalDateTime.now() else LocalDateTime.of(today, java.time.LocalTime.MAX)
        val now = minOf(LocalDateTime.of(today, java.time.LocalTime.of(20, 2)), until)

        dao.insertCategories(Seed.categories)
        dao.insertAccounts(
            listOf(
                Account(1, "Kaveri Bank Savings", "bank", "4821", 14231840, now.ms(), "statement plus alerts since", lastStatementEnd.atTime(23, 59).ms()),
                Account(2, "Sahyadri Bank Salary", "bank", "0937", 28490500, now.ms(), "statement plus alerts since", lastStatementEnd.atTime(23, 59).ms()),
                Account(3, "Malabar Card", "card", "7716", -2364075, now.minusDays(1).withHour(21).withMinute(31).ms(), "statement plus alerts since", lastStatementEnd.atTime(23, 59).ms()),
            )
        )

        val bag = spots.flatMap { s -> List(s.weight) { s } }
        for (back in 2 downTo 0) {
            val ym = thisMonth.minusMonths(back.toLong())
            val lastDay = if (back == 0) today.dayOfMonth else ym.lengthOfMonth()
            val inStatement = back != 0

            add(dao, 2, ym.atDay(1).atTime(10, 30), 10500000, "Lakeshore Software Pvt Ltd", 8, "NEFT", "SAL${ym.monthValue}0937", inStatement, "NEFT CR LAKESHORE SOFTWARE PVT LTD SALARY")
            add(dao, 1, ym.atDay(1).atTime(9, 5), -1800000, "R. Krishnan", 1, "UPI", ref(rnd), inStatement, "VPA rkrishnan@syb")
            // Not on the 1st of a month: the sample ledger holds nothing dated after today.
            if (lastDay >= 2) {
                add(dao, 2, ym.atDay(2).atTime(11, 0), -4000000, "To Kaveri Bank ··4821", 9, "IMPS", ref(rnd), inStatement, "IMPS TO KAVERI BANK 4821 SELF")
                add(dao, 1, ym.atDay(2).atTime(11, 1), 4000000, "From Sahyadri Bank ··0937", 9, "IMPS", ref(rnd), inStatement, "IMPS FROM SAHYADRI BANK 0937 SELF")
            }
            if (lastDay >= 5) {
                // The card bill, seen from both sides as both statements print it: leaving the bank, and arriving on the card.
                val r = ref(rnd)
                add(dao, 1, ym.atDay(5).atTime(8, 40), -1500000, "Malabar Card ··7716", 10, "NEFT", r, inStatement, "CARD PAYMENT MALABAR 7716", transfer = true)
                add(dao, 3, ym.atDay(5).atTime(8, 41), 1500000, "From Kaveri Bank ··4821", 10, "NEFT", r, inStatement, "PAYMENT RECEIVED THANK YOU", transfer = true)
            }

            // Regular bills, so recurring payments can be recognised.
            if (lastDay >= 5) add(dao, 3, ym.atDay(5).atTime(7, 30), -19900, "Streamly", 7, "CARD", ref(rnd), inStatement, "STREAMLY SUBSCRIPTION")
            if (lastDay >= 12) add(dao, 1, ym.atDay(12).atTime(9, 15), -99900, "FibreNet Broadband", 12, "UPI", ref(rnd), inStatement, "VPA fibrenet.bills@kvb")
            if (lastDay >= 18) add(dao, 1, ym.atDay(18).atTime(18, 40), -(64000L + back * 2300), "City Power Supply", 12, "UPI", ref(rnd), inStatement, "VPA citypower@syb")
            // The two fund purchases below leave the bank the same morning, so "Invested" on Home matches what Investments holds.
            val fundPayment = add(dao, 1, ym.atDay(minOf(7, lastDay)).atTime(10, 55), -800000, "Groww", 15, "MANDATE", ref(rnd), inStatement, "ACH D- GROWW INVEST TECH")
            if (!ym.atDay(minOf(7, lastDay)).atTime(11, 5).isAfter(until)) listOf(
                FundBuy("DEMO-${ym}-1", "Parag Parikh Flexi Cap Fund Direct Growth", 500000, "58.214", "85.8900", ym.atDay(minOf(7, lastDay)).atTime(11, 0).ms(), "SCHEME NAME Parag Parikh Flexi Cap Fund Direct Growth SIP AMOUNT ₹5,000.00 UNITS ALLOCATED 58.214 NAV 85.8900"),
                FundBuy("DEMO-${ym}-2", "UTI Nifty 50 Index Fund Direct Growth", 300000, "17.305", "173.3600", ym.atDay(minOf(7, lastDay)).atTime(11, 5).ms(), "SCHEME NAME UTI Nifty 50 Index Fund Direct Growth SIP AMOUNT ₹3,000.00 UNITS ALLOCATED 17.305 NAV 173.3600"),
            ).let { bought ->
                dao.insertFundBuys(bought)
                // Which payment paid for which purchase is written down as the ledger build writes it, so each fund's page opens this payment.
                if (fundPayment != null) dao.insertRecords(bought.map { RawRecord(txnId = fundPayment, kind = app.passbook.gmail.Ingest.PAID_FOR, origin = it.orderId,
                    receivedAt = ym.atDay(minOf(7, lastDay)).atTime(10, 55).ms(), locator = null, rawText = "Paid for ${it.scheme}") })
            }
            val count = if (back == 0) 26 else 44
            repeat(count) {
                val s = bag[rnd.nextInt(bag.size)]
                val day = 1 + rnd.nextInt(lastDay)
                val at = ym.atDay(day).atTime(8 + rnd.nextInt(14), rnd.nextInt(60))
                val rupees = if (s.min == s.max) s.min else s.min + rnd.nextInt(s.max - s.min)
                val paise = if (rnd.nextInt(4) == 0) rnd.nextInt(100) else 0
                val onCard = rnd.nextInt(3) == 0
                // In the open month, the newest few alerts have no statement row yet.
                add(dao, if (onCard) 3 else 1, at, -(rupees * 100L + paise), s.payee, s.categoryId, if (onCard) "CARD" else "UPI", ref(rnd), inStatement, if (onCard) (s.payee ?: "POS ${s.handle}").uppercase() else "VPA ${s.handle}")
            }
            if (back == 1) {
                // A return, filed as a rebuild files a matched refund (Ingest, then PassbookDao.settleRefund): marked "refund", with the
                // notes the ledger builder writes, then moved to its payment's category and cash-flow month, so it nets off Shopping
                // there and is never counted as money in. The payment's reference is fixed so the random draws after it stay as they were.
                val paidAt = ym.atDay(9).atTime(13, 10); val backAt = ym.atDay(18).atTime(15, 20)
                val paid = add(dao, 3, paidAt, -115000, "Brightwear", 5, "CARD", "6${ym.year}${ym.monthValue}0091150", true, "BRIGHTWEAR",
                    note = "Refunded in full on ${backAt.format(dayMonth)}.")
                val returned = add(dao, 3, backAt, 115000, "Brightwear", REFUND, "CARD", ref(rnd), true, "REFUND BRIGHTWEAR",
                    source = Spending.REFUND_SOURCE, note = "Refund of the payment on ${paidAt.format(dayMonth)}.")
                if (paid != null && returned != null) dao.settleRefund(returned, paid, REFUND)
            }
        }
        return statements(dao, thisMonth)
    }

    /** The two closed months' statements for each account, and each row's place in its statement on the transaction's own record. */
    private suspend fun statements(dao: PassbookDao, thisMonth: YearMonth): List<Pair<StatementDoc, List<StatementRow>>> {
        val out = mutableListOf<Pair<StatementDoc, List<StatementRow>>>()
        for (a in demoAccounts) {
            val mine = made.filter { it.accountId == a.id }
            // Rows of the open month are alerts only; the balance today less those is where the last statement closed.
            var closing = a.balanceMinor - openMonthTotal(a.id, thisMonth)
            for (back in 1..2) {
                val ym = thisMonth.minusMonths(back.toLong())
                val lines = mine.filter { YearMonth.from(it.at) == ym }.sortedWith(compareBy({ it.at }, { it.id }))
                val opening = closing - lines.sumOf { it.amountMinor }
                val docId = "demo-${a.bank}-$ym"
                val filename = "${a.bank}_stmt_${ym.format(monthKey)}.pdf"
                val received = ym.plusMonths(1).atDay(2).atTime(6, 0).ms()
                val label = "${ym.month.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.ENGLISH)} ${ym.year} statement"
                var running = opening
                val rows = lines.mapIndexed { i, m ->
                    running += m.amountMinor
                    StatementRow(docId = docId, idx = i, day = m.at.toLocalDate().toString(), amountMinor = m.amountMinor, description = "${m.mode}/${m.reference}/${m.detail}",
                        payee = m.payee, category = null, mode = m.mode, reference = m.reference, balanceMinor = if (a.kind == "bank") running else null, chained = a.kind == "bank")
                }
                // Where each row sits in its statement, recorded on the transaction as the ledger builder records it.
                dao.insertRecords(lines.mapIndexed { i, m ->
                    RawRecord(txnId = m.id, kind = "statement", origin = filename, receivedAt = received, locator = "$label · row ${i + 1}",
                        rawText = "${m.at.format(slashDate)} ${m.mode}/${m.reference}/${m.detail} ${rupees(kotlin.math.abs(m.amountMinor))} ${if (m.amountMinor < 0) "Dr" else "Cr"}")
                })
                val period = "${ym.atDay(1).format(dmy)} - ${ym.atEndOfMonth().format(dmy)}"
                val text = if (a.kind == "card") {
                    // The summary and limits lines, laid out as the card statement reader expects them.
                    val due = maxOf(0L, -closing)
                    "Total Dues Minimum Due Statement Period Payment Due Date Statement Date\n" +
                        "${rupees(due)} Dr ${rupees(due / 20)} Dr $period ${ym.plusMonths(1).atDay(20).format(dmy)} ${ym.plusMonths(1).atDay(1).format(dmy)}\n" +
                        "Card Number Credit Limit Available Credit Limit Cash Limit\n533467******${a.masked} ${rupees(15000000)} ${rupees(15000000 - due)} ${rupees(3000000)}"
                } else "Statement of account XXXXXXXX${a.masked}\nPeriod $period\nOpening balance ${rupees(opening)} Closing balance ${rupees(closing)}"
                out += StatementDoc(
                    id = docId, emailId = docId, sender = "statements@${a.bank}.example",
                    subject = "Your ${a.institution}${if (a.kind == "card") " Card" else ""} statement for ${ym.month.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH)} ${ym.year}",
                    filename = filename, receivedAt = received, passwordHint = null, status = StatementDoc.READ, pages = 2, text = text,
                    institution = a.institution, accountKind = a.kind, last4 = a.masked, periodFrom = ym.atDay(1).toString(), periodTo = ym.atEndOfMonth().toString(),
                    openingMinor = opening, closingMinor = closing, rows = rows.size, balanced = true, matched = rows.size, added = 0,
                ) to rows
                closing = opening
            }
        }
        return out
    }

    /** Every generated row of the open month on [accountId], statement or not. */
    private val openRows = mutableListOf<Pair<Long, Pair<LocalDateTime, Long>>>()
    private fun openMonthTotal(accountId: Long, thisMonth: YearMonth): Long =
        openRows.filter { it.first == accountId && YearMonth.from(it.second.first) >= thisMonth }.sumOf { it.second.second }

    private val dmy = DateTimeFormatter.ofPattern("dd/MM/yyyy")
    private fun rupees(minor: Long) = "%.2f".format(minor / 100.0)

    private fun ref(rnd: Random) = (600000000000L + rnd.nextLong(99999999999L)).toString()

    private suspend fun add(
        dao: PassbookDao, accountId: Long, at: LocalDateTime, amountMinor: Long, payee: String?, categoryId: Long?,
        mode: String, reference: String, inStatement: Boolean, detail: String, transfer: Boolean = false, source: String? = null, note: String? = null,
    ): Long? {
        val masked = when (accountId) { 1L -> "4821"; 2L -> "0937"; else -> "7716" }
        val bank = when (accountId) { 1L -> "kaveribank"; 2L -> "sahyadribank"; else -> "malabarcard" }
        val rupees = "%.2f".format(kotlin.math.abs(amountMinor) / 100.0)
        val verb = if (amountMinor < 0) "debited from" else "credited to"
        if (at.isAfter(until)) return null
        val id = dao.insertTxn(
            Txn(accountId = accountId, postedAt = at.ms(), amountMinor = amountMinor, payee = payee, payeeRaw = payee, categoryId = categoryId,
                mode = mode, reference = reference, inStatement = inStatement, cashflowMonth = at.format(monthKey), categorySource = if (transfer) "transfer" else source, note = note)
        )
        openRows += accountId to (at to amountMinor)
        if (inStatement) made += Made(id, accountId, at, amountMinor, payee, mode, reference, detail)
        dao.insertRecords(listOf(
            RawRecord(txnId = id, kind = "email", origin = "alerts@$bank.example", receivedAt = at.ms(), locator = null,
                rawText = if (accountId == 3L) (if (amountMinor < 0) "INR $rupees spent on card XX$masked at $detail on ${at.format(shortDate)}. Ref $reference"
                    else "INR $rupees credited to card XX$masked on ${at.format(shortDate)}. $detail. Ref $reference")
                else "Rs.$rupees $verb A/c XX$masked on ${at.format(shortDate)} $detail $mode Ref $reference")
        ))
        return id
    }
}
