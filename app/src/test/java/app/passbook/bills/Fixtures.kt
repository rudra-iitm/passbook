package app.passbook.bills

import java.time.LocalDate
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
}
