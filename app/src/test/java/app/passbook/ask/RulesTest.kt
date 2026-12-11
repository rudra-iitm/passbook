package app.passbook.ask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

/** The rules parser, phrase by phrase: what it must understand, what it must refuse, advice, and follow-ups. Today is Friday 20 November 2026. */
class RulesTest {
    private val today = LocalDate.of(2026, 11, 20)
    private val known = Rules.Known(accountWords = setOf("teal", "orbit", "heron"), tags = listOf("Hill trip"), payeeWords = setOf("swiggy", "tamarind", "lotus", "venkat"))

    private val S = Measure.Spending
    private val TM = Period.Named(NamedPeriod.ThisMonth)
    private val LM = Period.Named(NamedPeriod.LastMonth)
    private fun n(p: NamedPeriod) = Period.Named(p)
    private fun month(y: Int, m: Int) = Period.Month(YearMonth.of(y, m))
    private fun total(p: Period? = TM, m: Measure? = S, f: Filters = Filters()) = AskQuery(Intent.Total, m, p, filters = f)
    private fun cat(vararg c: String) = Filters(categories = c.toList())
    private fun payee(vararg p: String) = Filters(payees = p.toList())
    private fun w(a: String, b: String) = TimeWindow(LocalTime.parse(a), LocalTime.parse(b))

    private val understood: List<Pair<String, AskQuery>> = listOf(
        "How much did I spend this month?" to total(),
        "how much did i spend last month" to total(LM),
        "Total spending in Nov" to total(month(2026, 11)),
        "how much did I spend in October 2025" to total(month(2025, 10)),
        "How much on Swiggy?" to total(null, f = payee("swiggy")),
        "how much did I spend on food this month" to total(f = cat("Eating out")),
        "spent on groceries last week" to total(n(NamedPeriod.LastWeek), f = cat("Groceries")),
        "how much did I spend on transport yesterday" to total(n(NamedPeriod.Yesterday), f = cat("Transport")),
        "What did I spend today" to total(n(NamedPeriod.Today)),
        "how much did I pay Lotus Pharmacy" to total(null, f = payee("lotus pharmacy")),
        "how much did I spend at Tamarind Kitchen in the last 30 days" to total(Period.LastDays(30), f = payee("tamarind kitchen")),
        "₹ spent on rent this year" to total(n(NamedPeriod.ThisYear), f = cat("Rent")),
        "how much did I earn this month" to total(m = Measure.Income),
        "how much salary did I get last month" to total(LM, Measure.Income, cat("Salary")),
        "How much did I invest this year?" to total(n(NamedPeriod.ThisYear), Measure.Invested),
        "how much did I get in refunds this month" to total(m = Measure.Refunds),
        "How much did I save last month" to total(LM, Measure.Net),
        "net cash flow this month" to total(m = Measure.Net),
        // "Money out" is Home's own label, for cash flow's figure: asked for by that name, it is that figure and not spending.
        "money out this month" to total(m = Measure.MoneyOut),
        "how much money went out last month" to total(LM, Measure.MoneyOut),
        "total outflow in Nov" to total(month(2026, 11), Measure.MoneyOut),
        "how much money is going out this year" to total(n(NamedPeriod.ThisYear), Measure.MoneyOut),
        "biggest outflow last month" to AskQuery(Intent.Largest, Measure.MoneyOut, LM),
        // A word for spending beside it keeps the question about spending.
        "how much did I spend as money out this month" to total(),
        "kitna kharch kiya is mahine" to total(),
        "pichle mahine swiggy pe kitna kharcha hua" to total(LM, f = payee("swiggy")),
        "how much spent more than 500 this month" to total(f = Filters(minMinor = 500_00)),
        "show payments over ₹2,000 last month" to AskQuery(Intent.List, S, LM, filters = Filters(minMinor = 2_000_00)),
        "show transactions under 100 rupees this week" to AskQuery(Intent.List, null, n(NamedPeriod.ThisWeek), filters = Filters(maxMinor = 100_00)),
        "payments above 1.5 lakh this year" to total(n(NamedPeriod.ThisYear), f = Filters(minMinor = 1_50_000_00)),
        "spent more than 2k on shopping in Oct" to total(month(2026, 10), f = Filters(categories = listOf("Shopping"), minMinor = 2_000_00)),
        "how many payments to Swift Cabs" to AskQuery(Intent.Count, S, null, filters = payee("swift cabs")),
        "how many times did I pay Venkat this month" to AskQuery(Intent.Count, S, TM, filters = payee("venkat")),
        "number of transactions last month" to AskQuery(Intent.Count, null, LM),
        "top 5 payees this month" to AskQuery(Intent.Top, S, TM, by = GroupBy.Payee, rank = Rank.Total, n = 5),
        "top categories last month" to AskQuery(Intent.Top, S, LM, by = GroupBy.Category, rank = Rank.Total),
        "where do I spend the most" to AskQuery(Intent.Top, S, null, by = GroupBy.Category, rank = Rank.Total),
        "who did I pay most often this year" to AskQuery(Intent.Top, S, n(NamedPeriod.ThisYear), by = GroupBy.Payee, rank = Rank.Count),
        "biggest payment last month" to AskQuery(Intent.Largest, S, LM),
        "largest expense this year" to AskQuery(Intent.Largest, S, n(NamedPeriod.ThisYear)),
        "smallest payment this month" to AskQuery(Intent.Smallest, S, TM),
        "5 biggest payments in Nov" to AskQuery(Intent.Largest, S, month(2026, 11), n = 5),
        "biggest transaction ever" to AskQuery(Intent.Largest, null, n(NamedPeriod.All)),
        "compare this month with last month" to AskQuery(Intent.Compare, S, TM, LM),
        "compare eating out this month vs last month" to AskQuery(Intent.Compare, S, TM, LM, cat("Eating out")),
        "Oct vs Nov spending" to AskQuery(Intent.Compare, S, month(2026, 10), month(2026, 11)),
        "compare groceries this year" to AskQuery(Intent.Compare, S, n(NamedPeriod.ThisYear), n(NamedPeriod.LastYear), cat("Groceries")),
        "average daily spend this month" to AskQuery(Intent.Average, S, TM, per = Per.Day),
        "average spending per week last month" to AskQuery(Intent.Average, S, LM, per = Per.Week),
        "how much do I spend per month on groceries" to AskQuery(Intent.Average, S, null, filters = cat("Groceries"), per = Per.Month),
        "spending by month" to AskQuery(Intent.Trend, S),
        "monthly spending on transport this year" to AskQuery(Intent.Trend, S, n(NamedPeriod.ThisYear), filters = cat("Transport")),
        "what's my net worth" to AskQuery(Intent.Balance, balance = BalanceOf.NetWorth),
        "what is my balance" to AskQuery(Intent.Balance, balance = BalanceOf.All),
        "balance in teal" to AskQuery(Intent.Balance, balance = BalanceOf.Account, filters = Filters(account = "teal")),
        "balance of card ending 2718" to AskQuery(Intent.Balance, balance = BalanceOf.Account, filters = Filters(account = "2718")),
        "how much do I owe on my cards" to AskQuery(Intent.Balance, balance = BalanceOf.CardOwed),
        "what do I owe on my cards" to AskQuery(Intent.Balance, balance = BalanceOf.CardOwed),
        "What do I owe on my credit cards?" to AskQuery(Intent.Balance, balance = BalanceOf.CardOwed),
        "how much do I owe on my card ending 8043" to AskQuery(Intent.Balance, balance = BalanceOf.CardOwed, filters = Filters(account = "8043")),
        "what do I owe on the card ending in 8043" to AskQuery(Intent.Balance, balance = BalanceOf.CardOwed, filters = Filters(account = "8043")),
        "how much do I owe on my orbit card" to AskQuery(Intent.Balance, balance = BalanceOf.CardOwed, filters = Filters(account = "orbit")),
        // Read as a question about that account; whether it is a card is the ledger's to say (it answers that 5512 is not one).
        "how much do I owe on 5512" to AskQuery(Intent.Balance, balance = BalanceOf.CardOwed, filters = Filters(account = "5512")),
        "what's due" to AskQuery(Intent.Bills, bills = BillsShow.Next),
        "which bills are overdue" to AskQuery(Intent.Bills, bills = BillsShow.Overdue),
        "bills paid this cycle" to AskQuery(Intent.Bills, bills = BillsShow.Paid),
        "When is Lotus Pharmacy due?" to AskQuery(Intent.Bills, bills = BillsShow.Next, filters = payee("lotus pharmacy")),
        "what are my investments worth" to AskQuery(Intent.Holdings, holdings = HoldingsShow.Value),
        "portfolio value" to AskQuery(Intent.Holdings, holdings = HoldingsShow.Value),
        "returns on my investments" to AskQuery(Intent.Holdings, holdings = HoldingsShow.Gain),
        "how many transactions need a category" to AskQuery(Intent.Review),
        "which statements are missing" to AskQuery(Intent.Coverage),
        "do my statements add up" to AskQuery(Intent.Coverage),
        "what are my recurring payments" to AskQuery(Intent.Recurring, flow = Flow.Out),
        "regular income" to AskQuery(Intent.Recurring, flow = Flow.In),
        "when did I last pay Lotus Pharmacy" to AskQuery(Intent.When, S, filters = payee("lotus pharmacy"), which = Which.Last),
        "first payment to Tamarind Kitchen" to AskQuery(Intent.When, S, filters = payee("tamarind kitchen"), which = Which.First),
        "how much did I spend on office travel this month" to total(f = payee("office travel")),
        "how much did I spend between 10:30 and 11:30 this month" to total(f = Filters(times = listOf(w("10:30", "11:30")))),
        "spending around 11 am and 7:30 pm this month between 100 and 150" to total(f = Filters(minMinor = 100_00, maxMinor = 150_00, times = listOf(w("10:30", "11:30"), w("19:00", "20:00")))),
        "spent after 10 pm last week" to total(n(NamedPeriod.LastWeek), f = Filters(times = listOf(w("22:00", "23:59")))),
        "how much did I spend on weekends last month" to total(LM, f = Filters(weekdays = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY))),
        "spending on Mondays this month" to total(f = Filters(weekdays = setOf(DayOfWeek.MONDAY))),
        "spending by upi this month" to total(f = Filters(modes = listOf("UPI"))),
        "how much did I spend on my card this month" to total(f = Filters(account = "card")),
        "spent on cards last month" to total(LM, f = Filters(account = "card")),
        "spending from teal account in FY 2025-26" to total(Period.FinancialYear(2025), f = Filters(account = "teal")),
        "how much did I spend in the last financial year" to total(n(NamedPeriod.LastFy)),
        "spending not in statements this month" to total(f = Filters(inStatement = false)),
        "spending on 5 Nov" to total(Period.Range(LocalDate.of(2026, 11, 5), LocalDate.of(2026, 11, 5))),
        "how much did I spend from 1 Nov to 15 Nov" to total(Period.Range(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 15))),
        "how much did I spend in Dec" to total(month(2025, 12)),   // the most recent December
        "spending on hill trip" to total(null, f = Filters(tags = listOf("Hill trip"), tagExact = true)),
        "show my last 10 payments" to AskQuery(Intent.List, S, null, sort = Sort.Newest, limit = 10),
        "show payments to Venkat in the morning" to AskQuery(Intent.List, S, null, filters = Filters(payees = listOf("venkat"), times = listOf(w("05:00", "11:59")))),
        "spent on food and transport in the last 3 months" to total(Period.LastMonths(3), f = cat("Eating out", "Transport")),
    )

    private val refused = listOf(
        "what is the weather today", "how much will I spend next month", "spend more on Swiggy than Zomato", "write me a poem", "delete all my transactions",
        "send ₹500 to Venkat", "why did I spend so much", "how much did I spend on Swiggy compared to Zomato", "what is 2 + 2", "how much did I spend in Narnia",
        "convert 100 dollars to rupees", "how much is bitcoin worth", "remind me to pay rent", "how much did I spend last month and this month", "hello", "",
        "what is my credit score", "spending next month",
        // Money owed to a person or for a thing is not in the ledger: never answered with what the cards owe.
        "how much do I owe Asha", "what do I owe Asha", "how much do I owe Venkat", "what do I owe on rent", "how much do I owe for rent this month",
    )

    @Test fun commonPhrasingsAreUnderstoodExactly() {
        assertTrue(understood.size >= 60)
        val wrong = understood.mapNotNull { (text, want) ->
            val got = Rules.parse(text, today, known)
            if (got == Rules.Understood(want)) null else "\"$text\"\n   want $want\n   got  $got"
        }
        assertTrue(wrong.size.toString() + " wrong:\n" + wrong.joinToString("\n"), wrong.isEmpty())
    }

    @Test fun anythingElseIsRefusedNotGuessed() {
        assertTrue(refused.size >= 15)
        val wrong = refused.filter { Rules.parse(it, today, known) != Rules.NotUnderstood }.map { "\"$it\" -> ${Rules.parse(it, today, known)}" }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    @Test fun adviceIsRecognisedAndNeverAnswered() {
        assertEquals(Rules.Advice(Rules.AdviceTopic.Investing), Rules.parse("Should I buy more Nifty funds?", today))
        assertEquals(Rules.Advice(Rules.AdviceTopic.Investing), Rules.parse("which mutual fund is best", today))
        assertEquals(Rules.Advice(Rules.AdviceTopic.Investing), Rules.parse("will the market go up next year", today))
        assertEquals(Rules.Advice(Rules.AdviceTopic.Investing), Rules.parse("is it a good time to invest in gold", today))
        assertEquals(Rules.Advice(Rules.AdviceTopic.Tax), Rules.parse("how can I save tax", today))
        assertEquals(Rules.Advice(Rules.AdviceTopic.Tax), Rules.parse("old or new regime?", today))
        assertEquals(Rules.Advice(Rules.AdviceTopic.Other), Rules.parse("predict my spending next month", today))
        // A question about what happened is not advice.
        assertTrue(Rules.parse("how much did I invest this year", today) is Rules.Understood)
    }

    @Test fun everySuggestionAndStarterIsUnderstoodWithNoModel() {
        val l = AskFixture.ledger()
        val all = Suggest.general + Suggest.starters(l) + Intent.entries.flatMap { Suggest.near(AskQuery(it)) } + Suggest.near(total(f = cat("Groceries")))
        val wrong = all.distinct().filter { Rules.parse(it, today, known) !is Rules.Understood }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    private val prev = total(f = cat("Transport"))

    @Test fun followUpsAmendThePreviousQuestion() {
        assertEquals(total(LM, f = cat("Transport")), Rules.followUp("and last month?", prev, today, known))
        assertEquals(total(f = Filters(categories = listOf("Transport"), account = "card")), Rules.followUp("only on cards", prev, today, known))
        assertEquals(AskQuery(Intent.List, S, TM, filters = cat("Transport")), Rules.followUp("show them", prev, today, known))
        assertEquals(AskQuery(Intent.Count, S, TM, filters = cat("Transport")), Rules.followUp("how many", prev, today, known))
        assertEquals(total(f = payee("swiggy")), Rules.followUp("what about Swiggy?", prev, today, known))
        assertEquals(total(f = payee("zephyr")), Rules.followUp("and Zephyr?", prev, today, known))   // an unknown name is matched later, on the phone
        assertEquals(total(f = cat("Eating out")), Rules.followUp("and in eating out?", prev, today, known))
        assertEquals(total(f = Filters(categories = listOf("Transport"), weekdays = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY))), Rules.followUp("and on weekends", prev, today, known))
        assertEquals(total(f = Filters(categories = listOf("Transport"), modes = listOf("UPI"))), Rules.followUp("only by upi", prev, today, known))
        assertEquals(total(month(2026, 10), f = cat("Transport")), Rules.followUp("what about in October?", prev, today, known))
        val cmp = AskQuery(Intent.Compare, S, TM, LM)
        assertEquals(AskQuery(Intent.Compare, S, TM, LM, cat("Groceries")), Rules.followUp("and for groceries", cmp, today, known))
        val bal = AskQuery(Intent.Balance, balance = BalanceOf.All)
        assertEquals(AskQuery(Intent.Balance, balance = BalanceOf.Account, filters = Filters(account = "teal")), Rules.followUp("and in teal?", bal, today, known))
    }

    @Test fun aNewQuestionIsNotTakenForAFollowUp() {
        assertNull(Rules.followUp("what's my net worth", prev, today, known))
        assertNull(Rules.followUp("how much did I spend on rent last month", prev, today, known))
        assertNull(Rules.followUp("tell me a joke", prev, today, known))
        assertNull(Rules.followUp("should I sell my funds", prev, today, known))
        assertNull(Rules.followUp("show them", AskQuery(Intent.Holdings, holdings = HoldingsShow.Value), today, known))
    }
}
