package app.passbook.ask

import app.passbook.data.Account
import app.passbook.data.Seed
import app.passbook.data.TxnRow
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * A small ledger with every kind of row an answer must treat right: refunds matched and not, a row the ledger does not count, an
 * account left out of spending, own transfers, a card bill, an investment, salary, and ride payments at office hours. Invented
 * names and amounts only. Today is Friday 20 November 2026, in Indian time.
 */
object AskFixture {
    val zone: ZoneId = ZoneId.of("Asia/Kolkata")
    val today: LocalDate = LocalDate.of(2026, 11, 20)

    val teal = Account(1, "Teal Bank Savings", "bank", "3141", 1_23_456_78, 0, "statement", null)
    val orbit = Account(2, "Orbit Card", "card", "2718", -12_345_00, 0, "statement", null)
    val heron = Account(3, "Heron Bank Salary", "bank", "1618", null, null, null, null)
    val side = Account(4, "Side Wallet", "bank", "9999", 5_000_00, 0, "you", null, countInSpend = false)
    val accounts = listOf(teal, orbit, heron, side)

    private val cats = Seed.categories.associateBy { it.name }
    private var next = 100L
    val rows = mutableListOf<TxnRow>()

    fun at(day: String, time: String = "12:00"): Long = LocalDateTime.parse("${day}T$time").atZone(zone).toInstant().toEpochMilli()

    fun add(day: String, time: String, rupees: Double, payee: String?, category: String?, account: Account = teal, mode: String = "UPI", source: String? = "cloud",
        month: String = day.take(7), excluded: Boolean = false, inStatement: Boolean = true): TxnRow {
        val c = category?.let { cats.getValue(it) }
        val r = TxnRow(++next, at(day, time), Math.round(rupees * 100), payee, c?.id, c?.name, c?.kind, account.name, account.masked, inStatement, month, payee, source, mode, excluded)
        rows += r
        return r
    }

    // October 2026
    val octSalary = add("2026-10-01", "10:30", 90_000.0, "Northwind Labs", "Salary", heron, "NEFT")
    val octFood = add("2026-10-03", "20:15", -640.0, "Tamarind Kitchen", "Eating out")
    val octFood2 = add("2026-10-17", "13:05", -410.5, "Tamarind Kitchen Express", "Eating out", orbit, "CARD")
    val octShoes = add("2026-10-21", "16:00", -2_400.0, "Brightloom", "Shopping", orbit, "CARD")
    val octFund = add("2026-10-07", "10:55", -5_000.0, "Fundbox", "Investment", teal, "MANDATE")
    // A refund of October's shoes that came on 3 November: filed in October, under Shopping, as the ledger files a matched refund.
    val octRefund = add("2026-11-03", "09:00", 2_400.0, "Brightloom", "Shopping", orbit, "CARD", source = "refund", month = "2026-10")

    // November 2026
    val novSalary = add("2026-11-01", "00:30", 90_000.0, "Northwind Labs", "Salary", heron, "NEFT")   // just after midnight in India
    val novRent = add("2026-11-02", "09:00", -25_000.0, "Lakeview Homes", "Rent")
    val ride1 = add("2026-11-02", "11:05", -120.0, "R. Venkat", "People")      // Monday, morning ride
    val ride2 = add("2026-11-02", "19:40", -140.0, "S. Iyer", "People")        // Monday, evening ride
    val ride3 = add("2026-11-03", "10:50", -110.0, "R. Venkat", "People")      // Tuesday morning
    val ride4 = add("2026-11-07", "11:10", -130.0, "R. Venkat", "People")      // Saturday
    val lunch = add("2026-11-03", "13:00", -150.0, "M. Das", "People")         // a person at lunch, not a ride
    val cab = add("2026-11-05", "08:40", -320.0, "Swift Cabs", "Transport", orbit, "CARD")
    val metro = add("2026-11-16", "18:00", -60.0, "Metro Line", "Transport")
    val novFood = add("2026-11-08", "21:00", -820.25, "Tamarind Kitchen", "Eating out", orbit, "CARD", inStatement = false)
    val novPharma = add("2026-11-12", "17:30", -999.0, "Lotus Pharmacy", "Health")
    val novFund = add("2026-11-07", "10:55", -5_000.0, "Fundbox", "Investment", teal, "MANDATE")
    val ownOut = add("2026-11-04", "11:00", -10_000.0, "To Heron Bank", "Own transfer", teal, "IMPS", source = "transfer")
    val ownIn = add("2026-11-04", "11:01", 10_000.0, "From Teal Bank", "Own transfer", heron, "IMPS", source = "transfer")
    val cardBill = add("2026-11-10", "08:00", -12_000.0, "Orbit Card", "Card payment", teal, "NEFT", source = "transfer")
    val unmatchedBack = add("2026-11-14", "15:00", 75.0, "Quickmart", "Refund", orbit, "CARD")
    val matchedBack = add("2026-11-18", "12:00", 200.0, "Tamarind Kitchen", "Eating out", orbit, "CARD", source = "refund")
    val unknown = add("2026-11-19", "22:10", -450.0, null, null)
    val sideSpend = add("2026-11-11", "12:00", -7_777.0, "Kiosk", "Shopping", side, "CASH")              // an account kept out of spending
    val notCounted = add("2026-11-09", "12:00", -55_555.0, "Ghost Alert", "Shopping", excluded = true)   // proven never to have moved money
    val oldMarch = add("2026-03-28", "12:00", -3_000.0, "Lotus Pharmacy", "Health")                     // FY 2025-26
    val oldApril = add("2026-04-02", "12:00", -4_000.0, "Lotus Pharmacy", "Health")                     // FY 2026-27

    val tags = mapOf(octShoes.id to listOf("Hill trip"), cab.id to listOf("Hill trip", "Work"), novFood.id to listOf("Hilltop dinner"))

    fun ledger(rows: List<TxnRow> = this.rows, tags: Map<Long, List<String>> = this.tags) = Ledger(rows, accounts, today, zone, tags)

    fun answer(q: AskQuery, l: Ledger = ledger()): Answer = (Executor.run(q, l) as? Outcome.Answered)?.answer ?: error("not answered: ${Executor.run(q, l)}")
}
