package app.passbook.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class BriefTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private fun at(day: String, hour: Int = 12) = LocalDate.parse(day).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
    private fun pay(day: String, rupees: Long, payee: String? = "Shop", category: String? = "Groceries") = Spend(at(day), rupees * 100, payee, category)

    private val rows = listOf(
        pay("2026-10-03", 9000, "Landlord", "Rent"), pay("2026-10-10", 2500), pay("2026-10-28", 4000),   // the 28th is past the cutoff below
        pay("2026-11-02", 9000, "Landlord", "Rent"), pay("2026-11-05", 1200), pay("2026-11-09", 800, null, null), pay("2026-11-12", 3450, "Greenbasket"),
    )
    private val today = LocalDate.parse("2026-11-14")
    private val facts = BriefFacts.of(rows, today, zone, LocalDate.parse("2026-07-01"))

    @Test fun `facts compare the open month with the same days of the month before`() {
        assertEquals(1445000L, facts.spentMinor)
        assertEquals(4, facts.count)
        assertEquals(1150000L, facts.beforeMinor)           // 9,000 + 2,500; the payment on the 28th is after day 14
        assertEquals(BriefFacts.Trend.More, facts.trend)
        assertEquals("Rent", facts.topCategory)
        assertEquals(900000L, facts.biggestMinor)
        assertEquals("Landlord", facts.biggestPayee)
    }

    @Test fun `no comparison when the ledger starts part way through last month`() {
        val f = BriefFacts.of(rows, today, zone, LocalDate.parse("2026-10-09"))
        assertNull(f.beforeMinor); assertNull(f.trend)
        assertFalse(Brief.plain(f).contains("October"))
        assertNull(BriefFacts.of(rows, today, zone, null).beforeMinor)
    }

    @Test fun `a small gap is about the same`() {
        val f = facts.copy(spentMinor = 1000000, beforeMinor = 1015000)
        assertEquals(BriefFacts.Trend.Same, f.trend)
        assertTrue(Brief.plain(f).contains("about the same"))
    }

    @Test fun `plain wording states the figures in Indian grouping`() {
        assertEquals("₹14,450 spent in November so far, ₹2,950 more than by this day in October. Rent is the largest category at ₹9,000; the biggest single payment was ₹9,000 to Landlord.", Brief.plain(facts))
        assertEquals("Nothing spent in November yet.", Brief.plain(BriefFacts.of(emptyList(), today, zone, null)))
        val lakh = facts.copy(spentMinor = 12345600, beforeMinor = null)
        assertTrue(Brief.plain(lakh).startsWith("₹1,23,456 spent"))
    }

    @Test fun `the plain wording passes its own check`() { assertNotNull(Brief.accept(Brief.plain(facts), facts)) }

    @Test fun `a faithful rewording is accepted and tidied`() {
        val said = "  **You've spent ₹14,450 in November so far, ₹2,950 more than by this day in October. Rent leads at ₹9,000**  "
        assertEquals("You've spent ₹14,450 in November so far, ₹2,950 more than by this day in October. Rent leads at ₹9,000.", Brief.accept(said, facts))
    }

    @Test fun `an answer with a number the ledger does not hold is refused`() {
        assertNull(Brief.accept("You've spent ₹14,450 in November so far, and ₹3,000 of that went on groceries this week.", facts))
        assertNull(Brief.accept("You've spent ₹14,540 in November so far, with Rent the largest at ₹9,000.", facts))   // digits swapped
        assertNull(Brief.accept("You've spent ₹14,450.75 in November so far, with Rent the largest at ₹9,000.", facts))
    }

    @Test fun `percentages, advice and a reversed comparison are refused`() {
        assertNull(Brief.accept("You've spent ₹14,450 in November so far, 25% above October. Rent is largest at ₹9,000.", facts))
        assertNull(Brief.accept("You've spent ₹14,450 in November so far. You should cut back on Rent, which is ₹9,000.", facts))
        assertNull(Brief.accept("You've spent ₹14,450 in November so far, ₹2,950 less than by this day in October.", facts))
        assertNull(Brief.accept("Rent is your largest category at ₹9,000 this month, paid to Landlord.", facts))   // leaves out the total
    }

    @Test fun `a count cannot pose as an amount, nor a month or percentage be invented`() {
        assertNull(Brief.accept("You've spent ₹14,450 in November so far, ₹4 more than October. Rent is largest at ₹9,000.", facts))      // 4 is the payment count
        assertNull(Brief.accept("You've spent ₹14,450 in November so far, ₹14 to Landlord. Rent is largest at ₹9,000.", facts))           // 14 is the day
        assertNull(Brief.accept("You've spent ₹14,450 in November so far, 20 percent up. Rent is largest at ₹9,000.", facts))
        assertNull(Brief.accept("You've spent ₹14,450 in November so far, ₹2,950 more than by this day in September.", facts))
        assertNotNull(Brief.accept("You've made 4 payments by day 14 of November, ₹14,450 in all, ₹2,950 more than October.", facts))
    }

    @Test fun `answers of the wrong size are refused`() {
        assertNull(Brief.accept("₹14,450.", facts))
        assertNull(Brief.accept("You've spent ₹14,450 in November so far. " + "It was a month. ".repeat(30), facts))
    }

    @Test fun `the prompt carries only the facts`() {
        val p = Brief.prompt(facts)
        assertTrue(p.contains("₹14,450 in 4 payments")); assertTrue(p.contains("₹2,950 more than")); assertTrue(p.contains("Rent, ₹9,000"))
        assertFalse(Brief.worthAsking(facts.copy(count = 2)))
    }

    @Test fun `error codes map to what the caller should do`() {
        assertEquals(OnDevice.Why.Background, OnDevice.why(30)); assertEquals(OnDevice.Why.Quota, OnDevice.why(27)); assertEquals(OnDevice.Why.Busy, OnDevice.why(9))
        assertEquals(OnDevice.Why.Unavailable, OnDevice.why(8)); assertEquals(OnDevice.Why.Failed, OnDevice.why(0))
        assertTrue(OnDevice.worthRetrying(OnDevice.Why.Busy)); assertFalse(OnDevice.worthRetrying(OnDevice.Why.Quota)); assertFalse(OnDevice.worthRetrying(OnDevice.Why.Background))
    }

    @Test fun `a comparison with anything but the month before is refused, however right its numbers`() {
        // What a phone's model actually wrote in the first real run, with these facts' figures put in.
        assertNull(Brief.accept("You've spent ₹14,450 in 4 payments so far this November. This is ₹2,950 more than you spent on November 14th last year.", facts))
        assertNull(Brief.accept("You've spent ₹14,450 so far this November, ₹2,950 more than last week.", facts))
        assertNull(Brief.accept("You've spent ₹14,450 so far this November, which is ₹2,950 more than usual for you.", facts))   // compares, with nothing named
        assertNotNull(Brief.accept("You've spent ₹14,450 so far this November, ₹2,950 more than by the same day last month.", facts))
        // Also from the real run: "on this day" turns a running total into one day's spending.
        assertNull(Brief.accept("You've spent ₹14,450 so far in November, across 4 payments. This is ₹2,950 more than you spent on this day in October.", facts))
    }
}
