package app.passbook.ask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

/** The query schema's JSON: every field round-trips, and anything outside the schema is refused with a reason, never dropped. */
class QueryJsonTest {
    private fun ok(json: String): AskQuery = (QueryJson.decode(json) as? QueryJson.Ok)?.query ?: error("expected Ok for $json, got ${QueryJson.decode(json)}")
    private fun errors(json: String): List<String> = (QueryJson.decode(json) as? QueryJson.Invalid)?.errors ?: error("expected Invalid for $json, got ${QueryJson.decode(json)}")
    private fun roundTrip(q: AskQuery) = assertEquals(q, (QueryJson.decode(QueryJson.encode(q).toString()) as QueryJson.Ok).query)

    @Test fun everyFieldRoundTrips() {
        roundTrip(AskQuery(Intent.Total, Measure.Spending, Period.Named(NamedPeriod.ThisMonth), filters = Filters(categories = listOf("Transport"))))
        roundTrip(AskQuery(Intent.List, Measure.Income, Period.Range(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30)), sort = Sort.Largest, limit = 20,
            filters = Filters(payees = listOf("tamarind kitchen", "tamarind kitchen express"), payeeExact = true, tags = listOf("Hill trip"), tagExact = true, account = "card",
                modes = listOf("UPI", "CARD"), direction = Direction.Out, minMinor = 100_00, maxMinor = 150_50, text = "ride", inStatement = false,
                times = listOf(TimeWindow(LocalTime.of(10, 30), LocalTime.of(11, 30)), TimeWindow(LocalTime.of(19, 0), LocalTime.of(20, 0))),
                weekdays = setOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY))))
        roundTrip(AskQuery(Intent.Compare, Measure.Spending, Period.Month(YearMonth.of(2026, 11)), Period.Month(YearMonth.of(2026, 10))))
        roundTrip(AskQuery(Intent.Top, Measure.Spending, Period.LastMonths(3), by = GroupBy.Payee, rank = Rank.Count, n = 5))
        roundTrip(AskQuery(Intent.Average, Measure.Spending, Period.LastDays(30), per = Per.Week))
        roundTrip(AskQuery(Intent.Trend, Measure.Net, Period.FinancialYear(2025)))
        roundTrip(AskQuery(Intent.Total, Measure.MoneyOut, Period.Named(NamedPeriod.ThisMonth)))
        roundTrip(AskQuery(Intent.Largest, null, Period.Year(2026), n = 3))
        roundTrip(AskQuery(Intent.When, filters = Filters(payees = listOf("lotus pharmacy")), which = Which.First))
        roundTrip(AskQuery(Intent.Balance, balance = BalanceOf.Account, filters = Filters(account = "··1234")))
        roundTrip(AskQuery(Intent.Bills, bills = BillsShow.Overdue))
        roundTrip(AskQuery(Intent.Holdings, holdings = HoldingsShow.ByFund))
        roundTrip(AskQuery(Intent.Recurring, flow = Flow.In))
        roundTrip(AskQuery(Intent.Review))
        roundTrip(AskQuery(Intent.Coverage))
        for (n in NamedPeriod.entries) roundTrip(AskQuery(Intent.Count, period = Period.Named(n)))
    }

    @Test fun aSmallModelAnswerIsReadAsWritten() {
        val q = ok("""{"v":1,"intent":"total","measure":"spending","period":{"named":"last_month"},"filters":{"category":"transport","payee":"Metro","min":"1,000","max":2500.5,"weekdays":["weekend"]}}""")
        assertEquals(listOf("Transport"), q.filters.categories)   // a category is put in its own spelling
        assertEquals(listOf("Metro"), q.filters.payees)
        assertEquals(1000_00L, q.filters.minMinor); assertEquals(2500_50L, q.filters.maxMinor)
        assertEquals(setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY), q.filters.weekdays)
        assertEquals(Period.FinancialYear(2025), ok("""{"v":1,"intent":"total","period":{"fy":"2025-26"}}""").period)
        assertEquals(Period.FinancialYear(2025), ok("""{"v":"1","intent":"total","period":{"fy":"2025-2026"}}""").period)
        assertEquals(Period.FinancialYear(1999), ok("""{"v":1,"intent":"total","period":{"fy":"1999-00"}}""").period)
    }

    @Test fun anythingOutsideTheSchemaIsRefusedWithAReason() {
        assertTrue(errors("""{"intent":"total"}""").any { it.startsWith("v:") })
        assertTrue(errors("""{"v":2,"intent":"total"}""").any { it.startsWith("v:") })
        assertTrue(errors("""{"v":1,"intent":"predict"}""").single().contains("not one of"))
        assertTrue(errors("""{"v":1}""").single().contains("intent: missing"))
        assertTrue(errors("""{"v":1,"intent":"total","answer":4200}""").any { it.contains("unknown field \"answer\"") })
        assertTrue(errors("""{"v":1,"intent":"total","measure":"profit"}""").any { it.startsWith("measure:") })
        assertTrue(errors("""{"v":1,"intent":"total","filters":{"category":"Snacks"}}""").any { it.contains("Snacks") })
        assertTrue(errors("""{"v":1,"intent":"total","filters":{"mode":"BITCOIN"}}""").any { it.contains("BITCOIN") })
        assertTrue(errors("""{"v":1,"intent":"total","filters":{"payee_name":"x"}}""").any { it.contains("payee_name") })
        assertTrue(errors("""{"v":1,"intent":"total","filters":{"min":500,"max":100}}""").any { it.contains("max is below min") })
        assertTrue(errors("""{"v":1,"intent":"total","filters":{"min":-5}}""").any { it.startsWith("filters.min") })
        assertTrue(errors("""{"v":1,"intent":"total","filters":{"time":["11am"]}}""").any { it.startsWith("filters.time") })
        assertTrue(errors("""{"v":1,"intent":"total","filters":{"weekdays":["someday"]}}""").any { it.startsWith("filters.weekdays") })
        assertTrue(errors("""{"v":1,"intent":"total","filters":{"statement":"maybe"}}""").any { it.startsWith("filters.statement") })
        assertTrue(errors("""{"v":1,"intent":"total","period":{"named":"next_month"}}""").any { it.startsWith("period.named") })
        assertTrue(errors("""{"v":1,"intent":"total","period":{"named":"this_month","last_days":3}}""").any { it.contains("exactly one") })
        assertTrue(errors("""{"v":1,"intent":"total","period":{"from":"2026-11-30","to":"2026-11-01"}}""").any { it.contains("before") })
        assertTrue(errors("""{"v":1,"intent":"total","period":{"month":"November"}}""").any { it.startsWith("period.month") })
        assertTrue(errors("""{"v":1,"intent":"total","period":{"fy":"2025-27"}}""").any { it.startsWith("period.fy") })
        assertTrue(errors("""{"v":1,"intent":"total","period":{"last_days":0}}""").any { it.startsWith("period.last_days") })
        assertTrue(errors("""{"v":1,"intent":"compare","period":{"named":"this_month"}}""").any { it.startsWith("compare_to") })
        assertTrue(errors("""{"v":1,"intent":"total","compare_to":{"named":"last_month"}}""").any { it.startsWith("compare_to") })
        assertTrue(errors("""{"v":1,"intent":"top"}""").any { it.startsWith("by:") })
        assertTrue(errors("""{"v":1,"intent":"top","by":"payees","n":500}""").any { it.startsWith("n:") })
        assertTrue(errors("""{"v":1,"intent":"total","by":"payees"}""").any { it.contains("not used with intent total") })
        assertTrue(errors("""{"v":1,"intent":"balance","measure":"spending"}""").any { it.contains("not used with intent balance") })
        assertTrue(errors("""{"v":1,"intent":"balance","period":{"named":"this_month"}}""").any { it.startsWith("period:") })
        assertTrue(errors("""{"v":1,"intent":"holdings","filters":{"category":"Rent"}}""").any { it.startsWith("filters:") })
        assertTrue(errors("""{"v":1,"intent":"when"}""").any { it.contains("when needs") })
        assertTrue(errors("""{"v":1,"intent":"balance","balance":"account"}""").any { it.contains("filters.account") })
        assertTrue(errors("not json").single().contains("not a JSON object"))
    }

    @Test fun aBalanceMayNameAnAccountAndABillAPayeeButNothingElse() {
        assertEquals("card", ok("""{"v":1,"intent":"balance","balance":"account","filters":{"account":"card"}}""").filters.account)
        assertEquals(listOf("Lumen Power"), ok("""{"v":1,"intent":"bills","filters":{"payee":"Lumen Power"}}""").filters.payees)
    }

    @Test fun theModelMaySayTheSchemaCannotExpressIt() {
        assertEquals(QueryJson.Unsupported("needs prices of shares"), QueryJson.decode("""{"v":1,"unsupported":"needs prices of shares"}"""))
    }

    @Test fun timeWindowsMayRunOverMidnight() {
        val w = QueryJson.window("22:00-01:30")!!
        assertTrue(w.holds(LocalTime.of(23, 0))); assertTrue(w.holds(LocalTime.of(1, 0))); assertTrue(!w.holds(LocalTime.of(12, 0)))
        val day = QueryJson.window("10:30-11:30")!!
        assertTrue(day.holds(LocalTime.of(10, 30))); assertTrue(day.holds(LocalTime.of(11, 30))); assertTrue(!day.holds(LocalTime.of(11, 31)))
        assertEquals(null, QueryJson.window("10:30-10:30"))
        assertEquals(null, QueryJson.window("25:00-26:00"))
    }
}
