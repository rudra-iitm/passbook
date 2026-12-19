package app.passbook.ui

import app.passbook.bills.RegularPayments
import app.passbook.data.FundBuy
import app.passbook.data.TxnRow
import app.passbook.gmail.Categoriser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/**
 * The features rebuilt from the owner's phone build (Bills tab, safe to spend, goals paid for by funds and SIPs, payees learned
 * from the owner's own filing, pages found by search). Each is pure arithmetic or wording, tested here without a screen.
 */
class PhoneBuildFeaturesTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 12, 18)
    private fun at(d: LocalDate) = d.atStartOfDay(zone).toInstant().toEpochMilli() + 12 * 3_600_000L

    private fun goal(id: Long, target: Long, by: LocalDate, account: Long = GoalStore.NO_BANK, saved: Long? = null, holdings: Set<String> = emptySet(), sips: Set<String> = emptySet()) =
        GoalStore.Goal(id, "Goal $id", target, by, account, saved, holdings, sips)

    // --- Goals ---

    @Test fun `a goal keeps the phone build's form, and one with no funds reads as before`() {
        val plain = goal(1, 100_000, today.plusMonths(6), account = 0, saved = 5_000)
        assertEquals(4, GoalStore.encode(plain).count { it == '\t' })
        val full = plain.copy(holdings = setOf("isin:INF1", "fund:Axis, Bluechip"), sips = setOf("Parag Parikh Flexi Cap"))
        val text = GoalStore.encode(full)
        assertEquals(6, text.count { it == '\t' })
        assertTrue("a comma inside a name is encoded, so the list still splits", "Axis%2C+Bluechip" in text)
    }

    @Test fun `a fund named by two goals counts for the one due first, and the bank fills only what is left`() {
        val held = listOf(GoalMoney.Fundable("isin:A", "Fund A", 60_000), GoalMoney.Fundable("isin:B", "Fund B", 10_000))
        val early = goal(1, 100_000, today.plusMonths(3), account = 0, holdings = setOf("isin:A"))
        val late = goal(2, 50_000, today.plusMonths(9), account = 0, holdings = setOf("isin:A", "isin:B", "isin:gone"))
        val f = GoalMoney.funding(listOf(late, early), held) { 70_000 }
        assertEquals(60_000, f.getValue(1).fromHoldingsMinor)
        assertEquals("the bank tops up only what the fund leaves", 40_000, f.getValue(1).fromBankMinor)
        assertEquals("Fund A went to the earlier goal", 10_000, f.getValue(2).fromHoldingsMinor)
        assertEquals("what the earlier goal took is not counted again", 30_000, f.getValue(2).fromBankMinor)
        assertEquals(1, f.getValue(2).missing)
    }

    @Test fun `money kept elsewhere is added to the rest, and a goal off the bank takes none of it`() {
        val g = goal(1, 100_000, today.plusMonths(6), saved = 20_000)
        val f = GoalMoney.funding(listOf(g), emptyList()) { 1_000_000 }.getValue(1)
        assertEquals(20_000, f.totalMinor); assertEquals(0, f.fromBankMinor)
    }

    @Test fun `the course says on course, behind, no plan, look and reached as the phone build did`() {
        val by = today.plusMonths(9)   // 10 months, this one included
        val g = goal(1, 100_000, by, sips = setOf("S"))
        val none = GoalMoney.Funding(0, 0, 0, 0)
        assertEquals(GoalMoney.State.OnCourse, GoalMoney.course(g, none, 10_000, 0, today).state)
        val behind = GoalMoney.course(g, none, 5_000, 0, today)
        assertEquals(GoalMoney.State.Behind, behind.state)
        assertEquals("half the target short over 10 months is a twentieth of it more each month", 5_000, behind.gapMinor)
        assertEquals(GoalMoney.State.NoPlan, GoalMoney.course(g, none, 0, 0, today).state)
        assertEquals(GoalMoney.State.Look, GoalMoney.course(g, none, 10_000, 1, today).state)
        assertEquals(GoalMoney.State.Reached, GoalMoney.course(g, GoalMoney.Funding(100_000, 0, 0, 0), 0, 0, today).state)
        assertEquals(GoalMoney.State.Late, GoalMoney.course(goal(2, 100_000, today.minusDays(1)), none, 0, 0, today).state)
    }

    @Test fun `a goal covered partly by a bank balance says so, and is not called done`() {
        val g = goal(1, 100_000, today.plusMonths(3), account = 0)
        val f = GoalMoney.Funding(0, 0, 100_000, 0)
        val c = GoalMoney.course(g, f, 0, 0, today)
        assertEquals("Covered", GoalMoney.figure(g, f, c))
        assertTrue(GoalMoney.line(g, f, c, today).startsWith("Covered today, partly by a bank balance"))
    }

    @Test fun `a goal with nothing set aside asks for funds, SIPs or an account`() {
        val g = goal(1, 100_000, today.plusMonths(3))
        val c = GoalMoney.course(g, GoalMoney.Funding(0, 0, 0, 0), 0, 0, today)
        assertEquals("Nothing is set aside for it yet. Open it to choose funds, SIPs or an account.", GoalMoney.line(g, GoalMoney.Funding(0, 0, 0, 0), c, today))
    }

    @Test fun `a SIP is found from monthly purchases and called stopped after 40 days without one`() {
        fun buy(d: LocalDate, scheme: String) = FundBuy(orderId = "o$d$scheme", scheme = scheme, amountMinor = 500_000, units = "10", nav = "500", at = at(d), rawText = "")
        val going = (0..3).map { buy(today.minusMonths(it.toLong()).withDayOfMonth(5), "Going") }
        val stopped = (3..6).map { buy(today.minusMonths(it.toLong()).withDayOfMonth(5), "Stopped") }
        val sips = GoalMoney.sips(going + stopped, today, zone).associateBy { it.scheme }
        assertFalse(sips.getValue("Going").stopped)
        assertTrue(sips.getValue("Stopped").stopped)
    }

    // --- Safe to spend ---

    private fun row(amount: Long, day: LocalDate, category: String?) = TxnRow(
        id = day.toEpochDay() * 10 + (amount % 7), postedAt = at(day), amountMinor = amount, payee = "X", categoryId = null, categoryName = category,
        categoryKind = null, accountName = "Bank", masked = "1234", inStatement = true, cashflowMonth = java.time.YearMonth.from(day).toString(),
        payeeRaw = "X", categorySource = null)

    @Test fun `salary is found in this month, or the month before when this one has none yet`() {
        val last = listOf(row(9_000_000, today.minusMonths(1).withDayOfMonth(30), "Salary"), row(-50_000, today.withDayOfMonth(2), "Groceries"))
        assertEquals(9_000_000, SafeToSpend.salaryFound(last, today, zone))
        val now = last + row(9_500_000, today.withDayOfMonth(1), "Salary")
        assertEquals(9_500_000, SafeToSpend.salaryFound(now, today, zone))
    }

    @Test fun `safe to spend takes regular payments, SIPs, goals and day-to-day spending from the pay`() {
        val m = SafeToSpend.month(storedMinor = null, foundMinor = 10_000_000, regular = RegularPayments.Month(2_000_000, emptyList()),
            spentMinor = 3_000_000, sipMinor = 1_000_000, goalsMinor = 500_000, today = today)!!
        assertTrue(m.incomeFound)
        assertEquals("regular payments already made are not counted twice", 1_000_000, m.dayToDayMinor)
        assertEquals(10_000_000 - 2_000_000 - 1_000_000 - 500_000 - 1_000_000, m.safeMinor)
        assertEquals(14, m.daysLeft)
        assertEquals("${Money.plain(m.safeMinor / 14)} a day, about ${Money.plain(m.safeMinor / 14 * 7)} a week, for 14 days", SafeToSpend.pace(m))
        assertEquals(5, SafeToSpend.how(m).size)
    }

    @Test fun `the pay typed in wins over the salary found, and with neither there is no figure`() {
        val r = RegularPayments.Month(0, emptyList())
        assertFalse(SafeToSpend.month(5_000_000, 9_000_000, r, 0, 0, 0, today)!!.incomeFound)
        assertEquals(5_000_000, SafeToSpend.month(5_000_000, 9_000_000, r, 0, 0, 0, today)!!.incomeMinor)
        assertNull(SafeToSpend.month(null, 0, r, 0, 0, 0, today))
    }

    @Test fun `past the month's pay it says by how much`() {
        val m = SafeToSpend.month(1_000_000, 0, RegularPayments.Month(0, emptyList()), 1_500_000, 0, 0, today)!!
        assertEquals("Passed by ${Money.plain(500_000)} this month", SafeToSpend.pace(m))
    }

    // --- Payees learned from the owner's filing ---

    @Test fun `two payees filed alike under one first word file a third`() {
        val owner = mapOf("out|sharma dairy" to "Groceries", "out|sharma sweets" to "Groceries")
        assertEquals("Groceries", Categoriser.learned("sharma stores", true, owner))
        assertNull("one filed payee is not enough", Categoriser.learned("sharma stores", true, mapOf("out|sharma dairy" to "Groceries")))
        assertNull("they disagree", Categoriser.learned("sharma stores", true, owner + ("out|sharma travels" to "Travel")))
        assertNull("money in is learned only from money in", Categoriser.learned("sharma stores", false, owner))
        assertNull("a common first word says nothing", Categoriser.learned("shree stores", true, mapOf("out|shree dairy" to "Groceries", "out|shree sweets" to "Groceries")))
    }

    @Test fun `a payee written two ways counts once`() {
        assertTrue(Categoriser.samePayee("swiggy", "swiggyinstamart"))
        assertFalse(Categoriser.samePayee("sharma", "sharma dairy"))
        assertNull(Categoriser.learned("sharma stores", true, mapOf("out|sharmadairy" to "Groceries", "out|sharma" to "Groceries")))
    }

    @Test fun `a learned category is what the decision says and where it came from`() {
        val items = listOf(Categoriser.Item("SHARMA STORES", "Sharma Stores", true, null, "rules"))
        val d = Categoriser.decide(items, emptyMap(), listOf("Groceries", "Shopping"), emptyList(), mapOf("out|sharma dairy" to "Groceries", "out|sharma sweets" to "Groceries")).single()
        assertEquals("Groceries", d.category); assertEquals("learned", d.source)
    }

    // --- Places ---

    @Test fun `search finds pages by the start of a word, and never the developer's preview`() {
        assertEquals(Place.Backup to "backup", Places.search("backup").single())
        assertTrue(Places.search("tax").any { it.first == Place.Tax && it.second == "tax" })
        assertEquals(SourcesRoute.ROUTE, Places.search("gmail").single().second)
        assertTrue(Places.search("sync stages").isEmpty())
        assertTrue("too short to mean a page", Places.search("ta").isEmpty())
    }

    @Test fun `Profile is short, and More holds the rest`() {
        assertEquals(listOf(Place.Accounts, Place.Cards, Place.Budget, Place.Goals, Place.More, Place.Settings), Places.profile().flatMap { it.places })
        assertEquals(listOf("Plan ahead", "Sort it", "Check it"), Places.more().map { it.title })
        assertEquals("Connected accounts", Places.settings(debuggable = false, demo = false).first { Place.Gmail in it.places }.title)
    }

    @Test fun `the bar reads Home, Transactions, Investments, Bills`() {
        assertEquals(listOf("Home", "Transactions", "Investments", "Bills"), Tab.entries.map { it.label })
    }
}
