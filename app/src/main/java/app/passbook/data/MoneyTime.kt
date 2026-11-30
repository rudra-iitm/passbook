package app.passbook.data

import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/**
 * The calendar money is counted in. Months, budgets and tax years are Indian, as the banks' own statements are, so a payment at
 * 00:30 on 1 November in India is November's even on a phone set to another time zone. The ledger's months use it too.
 */
object MoneyTime {
    val zone: ZoneId = ZoneId.of("Asia/Kolkata")
    fun today(): LocalDate = LocalDate.now(zone)
    fun thisMonth(): YearMonth = YearMonth.now(zone)
}
