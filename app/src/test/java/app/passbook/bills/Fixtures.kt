package app.passbook.bills

import app.passbook.ai.Spend
import app.passbook.data.TxnRow
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** Made-up payments for the bills tests. */
object Fixtures {
    val zone: ZoneId = ZoneId.of("Asia/Kolkata")
    private var nextId = 1L

    fun day(text: String): LocalDate = LocalDate.parse(text)

    /** An outgoing payment of [rupees] to [payee] at noon on [date]. */
    fun pay(payee: String?, date: String, rupees: Long, category: String? = "Subscriptions", source: String? = "cloud", account: String = "Sample Bank"): BillTxn =
        BillTxn(
            id = nextId++, postedAt = day(date).atTime(12, 0).atZone(zone).toInstant().toEpochMilli(), amountMinor = -rupees * 100,
            payee = payee, payeeRaw = payee, categoryName = category, categoryKind = if (category == "Own transfer") "transfer" else "expense",
            categorySource = source, mode = "UPI", accountName = account, masked = "0000",
        )

    fun bill(payee: String, rupees: Long, anchor: String, cadence: Cadence = Cadence.Monthly, status: String = Bill.ACTIVE, id: Long = 1): Bill =
        Bill(id = id, name = payee, payeeKey = BillTxn.keyOf(payee)!!, expectedAmountMinor = rupees * 100, cadence = cadence.key,
            anchorEpochDay = day(anchor).toEpochDay(), status = status, createdFrom = Bill.SUGGESTED, createdAt = 0)

    /** The same payment as the ledger's row, which is what rhythms are found from. */
    fun row(t: BillTxn): TxnRow = TxnRow(t.id, t.postedAt, t.amountMinor, t.payee, null, t.categoryName, t.categoryKind, t.accountName, t.masked, true, "", t.payeeRaw, t.categorySource, t.mode)

    /** The same payment as a month's spending holds it: positive paise, under its category. */
    fun spend(t: BillTxn): Spend = Spend(t.postedAt, t.paidMinor, t.payee, t.categoryName, YearMonth.from(Detector.day(t.postedAt, zone)).toString())

    /** One payment to [payee] on [dayOfMonth] of each of [months] of 2026. */
    fun monthly(payee: String, months: IntRange, dayOfMonth: Int, rupees: Long, category: String): List<BillTxn> = months.map { pay(payee, "2026-%02d-%02d".format(it, dayOfMonth), rupees, category) }
}
