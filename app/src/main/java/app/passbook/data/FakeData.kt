package app.passbook.data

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

    private data class Spot(val payee: String?, val handle: String, val categoryId: Long?, val min: Int, val max: Int, val weight: Int)

    private val spots = listOf(
        Spot("Cafe Aroma", "cafearoma@kvb", 3, 180, 650, 9),
        Spot("Greenbasket", "greenbasket@kvb", 2, 400, 2200, 8),
        Spot("Metro Card", "metrocard@syb", 4, 200, 500, 5),
        Spot("Auto ride", "ride.pay@kvb", 4, 60, 320, 7),
        Spot("Dosa Corner", "dosacorner@syb", 3, 120, 420, 6),
        Spot("Pharma Plus", "pharmaplus@kvb", 6, 150, 1400, 2),
        Spot("Streamly", "streamly.subs@kvb", 7, 199, 199, 1),
        Spot("Brightwear", "brightwear@syb", 5, 900, 3800, 2),
        Spot(null, "q48213907@ybl", null, 80, 1500, 3),           // unknown payee: stays a prompt
        Spot("Mega Mart", "megamart@kvb", null, 600, 3400, 2),     // known payee, no category yet
    )

    suspend fun seedIfEmpty(dao: PassbookDao, today: LocalDate = LocalDate.now()) {
        if (dao.txnCount() > 0 || dao.emailCountNow() > 0) return
        val rnd = Random(20261113)
        val thisMonth = YearMonth.from(today)
        val lastStatementEnd = thisMonth.minusMonths(1).atEndOfMonth()
        val now = LocalDateTime.of(today, java.time.LocalTime.of(20, 2))

        dao.insertCategories(Seed.categories)
        dao.insertAccounts(
            listOf(
                Account(1, "Kaveri Bank Savings", "bank", "4821", 14231840, now.ms(), "alert email", lastStatementEnd.atTime(23, 59).ms()),
                Account(2, "Sahyadri Bank Salary", "bank", "0937", 6490500, now.minusDays(9).withHour(10).withMinute(14).ms(), "alert email", lastStatementEnd.atTime(23, 59).ms()),
                Account(3, "Malabar Card", "card", "7716", -2364075, now.minusDays(1).withHour(21).withMinute(31).ms(), "alert email", lastStatementEnd.atTime(23, 59).ms()),
            )
        )

        val bag = spots.flatMap { s -> List(s.weight) { s } }
        for (back in 2 downTo 0) {
            val ym = thisMonth.minusMonths(back.toLong())
            val lastDay = if (back == 0) today.dayOfMonth else ym.lengthOfMonth()
            val inStatement = back != 0

            add(dao, 2, ym.atDay(1).atTime(10, 30), 10500000, "Lakeshore Software Pvt Ltd", 8, "NEFT", "SAL${ym.monthValue}0937", inStatement, "NEFT CR LAKESHORE SOFTWARE PVT LTD SALARY")
            add(dao, 1, ym.atDay(1).atTime(9, 5), -1800000, "R. Krishnan", 1, "UPI", ref(rnd), inStatement, "VPA rkrishnan@syb")
            add(dao, 2, ym.atDay(2).atTime(11, 0), -4000000, "To Kaveri Bank ··4821", 9, "IMPS", ref(rnd), inStatement, "IMPS TO KAVERI BANK 4821 SELF")
            add(dao, 1, ym.atDay(2).atTime(11, 1), 4000000, "From Sahyadri Bank ··0937", 9, "IMPS", ref(rnd), inStatement, "IMPS FROM SAHYADRI BANK 0937 SELF")
            if (lastDay >= 5) add(dao, 1, ym.atDay(5).atTime(8, 40), -1500000, "Malabar Card ··7716", 10, "NEFT", ref(rnd), inStatement, "CARD PAYMENT MALABAR 7716")

            // Regular bills, so recurring payments can be recognised.
            if (lastDay >= 5) add(dao, 3, ym.atDay(5).atTime(7, 30), -19900, "Streamly", 7, "CARD", ref(rnd), inStatement, "STREAMLY SUBSCRIPTION")
            if (lastDay >= 12) add(dao, 1, ym.atDay(12).atTime(9, 15), -99900, "FibreNet Broadband", 12, "UPI", ref(rnd), inStatement, "VPA fibrenet.bills@kvb")
            if (lastDay >= 18) add(dao, 1, ym.atDay(18).atTime(18, 40), -(64000L + back * 2300), "City Power Supply", 12, "UPI", ref(rnd), inStatement, "VPA citypower@syb")
            // The two fund purchases below leave the bank the same morning, so "Invested" on Home matches what Investments holds.
            add(dao, 1, ym.atDay(minOf(7, lastDay)).atTime(10, 55), -800000, "Groww", 15, "MANDATE", ref(rnd), inStatement, "ACH D- GROWW INVEST TECH")
            dao.insertFundBuys(listOf(
                FundBuy("DEMO-${ym}-1", "Parag Parikh Flexi Cap Fund Direct Growth", 500000, "58.214", "85.8900", ym.atDay(minOf(7, lastDay)).atTime(11, 0).ms(), "SCHEME NAME Parag Parikh Flexi Cap Fund Direct Growth SIP AMOUNT ₹5,000.00 UNITS ALLOCATED 58.214 NAV 85.8900"),
                FundBuy("DEMO-${ym}-2", "UTI Nifty 50 Index Fund Direct Growth", 300000, "17.305", "173.3600", ym.atDay(minOf(7, lastDay)).atTime(11, 5).ms(), "SCHEME NAME UTI Nifty 50 Index Fund Direct Growth SIP AMOUNT ₹3,000.00 UNITS ALLOCATED 17.305 NAV 173.3600"),
            ))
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
            if (back == 1) add(dao, 3, ym.atDay(18).atTime(15, 20), 115000, "Brightwear", 11, "CARD", ref(rnd), true, "REFUND BRIGHTWEAR")
        }
    }

    private fun ref(rnd: Random) = (600000000000L + rnd.nextLong(99999999999L)).toString()

    private suspend fun add(
        dao: PassbookDao, accountId: Long, at: LocalDateTime, amountMinor: Long, payee: String?, categoryId: Long?,
        mode: String, reference: String, inStatement: Boolean, detail: String,
    ) {
        val masked = when (accountId) { 1L -> "4821"; 2L -> "0937"; else -> "7716" }
        val bank = when (accountId) { 1L -> "kaveribank"; 2L -> "sahyadribank"; else -> "malabarcard" }
        val rupees = "%.2f".format(kotlin.math.abs(amountMinor) / 100.0)
        val verb = if (amountMinor < 0) "debited from" else "credited to"
        val id = dao.insertTxn(
            Txn(accountId = accountId, postedAt = at.ms(), amountMinor = amountMinor, payee = payee, payeeRaw = payee, categoryId = categoryId,
                mode = mode, reference = reference, inStatement = inStatement, cashflowMonth = at.format(monthKey))
        )
        val records = mutableListOf(
            RawRecord(txnId = id, kind = "email", origin = "alerts@$bank.example", receivedAt = at.ms(), locator = null,
                rawText = if (accountId == 3L) "INR $rupees spent on card XX$masked at $detail on ${at.format(shortDate)}. Ref $reference"
                else "Rs.$rupees $verb A/c XX$masked on ${at.format(shortDate)} $detail $mode Ref $reference")
        )
        if (inStatement) {
            records += RawRecord(txnId = id, kind = "statement", origin = "${bank}_stmt_${at.format(monthKey)}.pdf",
                receivedAt = YearMonth.from(at).plusMonths(1).atDay(2).atTime(6, 0).ms(),
                locator = "${at.month.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH)} ${at.year} statement",
                rawText = "${at.format(slashDate)} $mode/$reference/$detail $rupees ${if (amountMinor < 0) "Dr" else "Cr"}")
        }
        dao.insertRecords(records)
    }
}
