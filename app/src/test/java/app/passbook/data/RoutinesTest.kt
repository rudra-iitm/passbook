package app.passbook.data

import app.passbook.data.Routines.Facts
import app.passbook.data.Routines.Miss
import app.passbook.data.Routines.Routine
import app.passbook.data.Routines.Window
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

/** The routine matcher and the rules around it. Every name and amount is invented. */
class RoutinesTest {
    private val zone = MoneyTime.zone
    private val wed = LocalDate.of(2026, 11, 11)   // a Wednesday
    private fun at(d: LocalDate, h: Int, m: Int = 0, s: Int = 0) = d.atTime(h, m, s).atZone(zone).toInstant().toEpochMilli()
    private val TRAVEL = 13L

    private val rides = Routine(1, "Office travel", TRAVEL, 10_000, 15_000, listOf(Window.of(10, 30, 11, 30), Window.of(19, 0, 20, 0)), createdAt = 100)

    private fun facts(amount: Long = -12_500, postedAt: Long = at(wed, 11, 0), timeKnown: Boolean = true, mode: String = "UPI", account: String = "Kaveri Bank|4821",
                      payee: String? = "Ramu Driver", shop: Boolean = false, ownerRule: Boolean = false, categoryId: Long? = Seed.PEOPLE, source: String? = "name",
                      kind: String? = "expense", excluded: Boolean = false, id: Long = -1) =
        Facts(id, amount, postedAt, timeKnown, mode, account, payee, shop, ownerRule, categoryId, source, kind, excluded)

    // ---- the matcher ----

    @Test fun `a ride in the morning window on a weekday matches`() = assertTrue(Routines.matches(rides, facts()))

    @Test fun `amount boundaries are inclusive at both ends, to the paisa`() {
        assertTrue(Routines.matches(rides, facts(amount = -10_000)))
        assertTrue(Routines.matches(rides, facts(amount = -15_000)))
        assertFalse(Routines.matches(rides, facts(amount = -9_999)))
        assertFalse(Routines.matches(rides, facts(amount = -15_001)))
    }

    @Test fun `time boundaries are inclusive at both ends, the whole last minute counting`() {
        assertTrue(Routines.matches(rides, facts(postedAt = at(wed, 10, 30))))
        assertTrue(Routines.matches(rides, facts(postedAt = at(wed, 11, 30, 59))))
        assertFalse(Routines.matches(rides, facts(postedAt = at(wed, 10, 29, 59))))
        assertFalse(Routines.matches(rides, facts(postedAt = at(wed, 11, 31))))
        assertTrue("the second window", Routines.matches(rides, facts(postedAt = at(wed, 19, 45))))
        assertFalse("between the windows", Routines.matches(rides, facts(postedAt = at(wed, 15, 0))))
    }

    @Test fun `a window can cross midnight`() {
        val late = rides.copy(windows = listOf(Window.of(23, 0, 0, 30)), days = DayOfWeek.entries.toSet())
        assertTrue(Routines.matches(late, facts(postedAt = at(wed, 23, 0))))
        assertTrue(Routines.matches(late, facts(postedAt = at(wed, 23, 59))))
        assertTrue(Routines.matches(late, facts(postedAt = at(wed.plusDays(1), 0, 0))))
        assertTrue(Routines.matches(late, facts(postedAt = at(wed.plusDays(1), 0, 30))))
        assertFalse(Routines.matches(late, facts(postedAt = at(wed.plusDays(1), 0, 31))))
        assertFalse(Routines.matches(late, facts(postedAt = at(wed, 22, 59))))
        assertEquals(91, Window.of(23, 0, 0, 30).minutes)
    }

    @Test fun `weekdays are counted in Indian time, whatever the phone's zone`() {
        // 00:15 on Saturday in India is still Friday in London and New York; the routine runs Mon-Fri, so it must not match.
        val sat = LocalDate.of(2026, 11, 14)
        val night = rides.copy(windows = listOf(Window.of(0, 0, 0, 30)))
        assertFalse(Routines.matches(night, facts(postedAt = at(sat, 0, 15))))
        assertTrue(Routines.matches(night, facts(postedAt = at(sat.minusDays(1), 0, 15))))
        assertFalse("Sunday", Routines.matches(rides, facts(postedAt = at(wed.plusDays(4), 11, 0))))
        assertTrue("any set of days", Routines.matches(rides.copy(days = setOf(DayOfWeek.SUNDAY)), facts(postedAt = at(wed.plusDays(4), 11, 0))))
    }

    @Test fun `direction, mode and account`() {
        assertFalse("money in", Routines.matches(rides, facts(amount = 12_500)))
        assertTrue("a routine for money in", Routines.matches(rides.copy(outgoing = false), facts(amount = 12_500)))
        assertFalse("not UPI", Routines.matches(rides, facts(mode = "CARD")))
        assertTrue("any mode", Routines.matches(rides.copy(mode = null), facts(mode = "CARD")))
        assertTrue("its account", Routines.matches(rides.copy(account = "Kaveri Bank|4821"), facts()))
        assertFalse("another account", Routines.matches(rides.copy(account = "Sahyadri Bank|0937"), facts()))
    }

    @Test fun `only payments to people, never a known shop and never a payee the owner has a rule for`() {
        assertEquals(Miss.Shop, Routines.check(rides, facts(shop = true)).single())
        assertEquals(Miss.Shop, Routines.check(rides, facts(ownerRule = true)).single())
        assertTrue("switched off, a shop can match", Routines.matches(rides.copy(peopleOnly = false), facts(shop = true)))
        assertTrue("a payment that names nobody is not a known shop", Routines.matches(rides, facts(payee = null)))
    }

    @Test fun `a time that is not known never matches a routine with a time window`() {
        assertEquals(listOf(Miss.TimeUnknown), Routines.check(rides, facts(timeKnown = false, postedAt = at(wed, 12, 0))))
        assertTrue("a routine with no windows does not need the time", Routines.matches(rides.copy(windows = emptyList()), facts(timeKnown = false, postedAt = at(wed, 12, 0))))
    }

    @Test fun `how far outside the window a payment fell, across midnight too`() {
        assertEquals(10, Routines.minutesOutside(rides.windows, 10 * 60 + 20))
        assertEquals(15, Routines.minutesOutside(rides.windows, 11 * 60 + 45))
        assertEquals(0, Routines.minutesOutside(rides.windows, 11 * 60))
        assertEquals(5, Routines.minutesOutside(listOf(Window.of(23, 0, 0, 30)), 35))
        assertEquals(10, Routines.minutesOutside(listOf(Window.of(0, 10, 1, 0)), 0))   // 00:00 is ten minutes before 00:10
    }

    // ---- what a routine may never touch: precedence ----

    @Test fun `the owner's own choice, money-matched rows and rows not counted are never touched`() {
        for (s in listOf("you", "transfer", "match", "rule", "refund", "check"))
            assertEquals(s, listOf(Miss.Untouchable), Routines.check(rides, facts(source = s)))
        assertEquals("own transfer", listOf(Miss.Untouchable), Routines.check(rides, facts(categoryId = Seed.OWN_TRANSFER, kind = "transfer", source = "rules")))
        assertEquals("card payment voted by a reader", listOf(Miss.Untouchable), Routines.check(rides, facts(categoryId = 10, kind = "transfer", source = "cloud")))
        assertEquals("cash from a machine", listOf(Miss.Untouchable), Routines.check(rides, facts(mode = "ATM")))
        assertEquals("not counted", listOf(Miss.Untouchable), Routines.check(rides, facts(excluded = true)))
        assertEquals("typed in by hand", listOf(Miss.Untouchable), Routines.check(rides, facts(id = Manual.BASE + 3)))
    }

    @Test fun `everything automatic gives way to a routine`() {
        for (s in listOf(null, "merchant", "payee", "name", "judge", "cloud", "ai", "device", "rules"))
            assertTrue("$s", Routines.matches(rides, facts(source = s, categoryId = if (s == null) null else 3L)))
    }

    // ---- two routines on one payment ----

    @Test fun `the more specific routine wins, then the older`() {
        val broad = rides.copy(id = 2, name = "Broad", minMinor = 5_000, maxMinor = 50_000, createdAt = 50)
        val narrowTime = rides.copy(id = 3, name = "Narrow time", windows = listOf(Window.of(10, 45, 11, 15)), createdAt = 300)
        val twin = rides.copy(id = 4, name = "Twin", createdAt = 200)
        val f = facts()
        assertEquals(1L, Routines.winner(listOf(broad, rides), f)?.id)       // narrower amount range
        assertEquals(3L, Routines.winner(listOf(rides, narrowTime), f)?.id)  // same range, narrower total time
        assertEquals(1L, Routines.winner(listOf(twin, rides), f)?.id)        // the same in all, the older one
        assertNull(Routines.winner(listOf(rides), facts(amount = -99_000)))
    }

    // ---- is the time known? ----

    @Test fun `time is known from an alert's printed time or its arrival, never from the noon placeholder`() {
        val noon = at(wed, 12, 0)
        assertTrue("printed time", Routines.timeKnown(at(wed, 11, 4), listOf(at(wed, 11, 6))))
        assertTrue("filed at arrival, same day", Routines.timeKnown(at(wed, 11, 6), listOf(at(wed, 11, 6))))
        assertTrue("an alert that really arrived at noon", Routines.timeKnown(noon, listOf(noon)))
        assertFalse("a date and no time, arriving another day: filed at noon", Routines.timeKnown(noon, listOf(at(wed.plusDays(1), 0, 20))))
        assertFalse("a statement row alone, filed at noon", Routines.timeKnown(noon, emptyList()))
        assertFalse("a statement row alone, whatever its moment", Routines.timeKnown(at(wed, 9, 0), emptyList()))
    }

    // ---- preview ----

    @Test fun `the preview counts what will be filed and the near misses and why`() {
        val rows = listOf(
            facts(id = -1, postedAt = at(wed, 11, 0), amount = -12_000, categoryId = Seed.PEOPLE),
            facts(id = -2, postedAt = at(wed, 19, 30), amount = -13_000, categoryId = null, source = null),
            facts(id = -3, postedAt = at(wed.minusDays(1), 10, 40), amount = -11_000),
            facts(id = -4, postedAt = at(wed, 11, 40), amount = -12_000),                    // ten minutes late
            facts(id = -5, postedAt = at(wed, 12, 30), amount = -12_000),                    // an hour late: no near miss
            facts(id = -6, postedAt = at(wed, 11, 0), amount = -12_000, shop = true),         // a known shop
            facts(id = -7, postedAt = at(wed, 12, 0), amount = -12_000, timeKnown = false),   // no time
            facts(id = -8, postedAt = at(wed, 11, 0), amount = -12_000, source = "you"),      // the owner's: not even a near miss
            facts(id = -9, postedAt = at(wed, 11, 0), amount = -60_000),                     // not the amount
        )
        val p = Routines.preview(rides, rows, others = emptyList())
        assertEquals(listOf(-1L, -2L, -3L).sorted(), p.rows.map { it.id }.sorted())
        assertEquals(36_000, p.totalMinor)
        assertEquals(at(wed.minusDays(1), 10, 40), p.first)
        assertEquals(at(wed, 19, 30), p.last)
        assertEquals(1, p.nearShop); assertEquals(1, p.nearTime); assertEquals(1, p.timeUnknown)
        assertEquals(0, p.takenByOther)
    }

    @Test fun `a payment a more specific routine already files is not in another's preview`() {
        val narrow = rides.copy(id = 9, name = "Narrow", minMinor = 11_500, maxMinor = 12_500, createdAt = 900)
        val p = Routines.preview(rides, listOf(facts(id = -1, amount = -12_000), facts(id = -2, amount = -14_000)), others = listOf(narrow))
        assertEquals(listOf(-2L), p.rows.map { it.id })
        assertEquals(1, p.takenByOther)
    }

    @Test fun `the plan files each payment by the routine that wins it`() {
        val evening = rides.copy(id = 2, name = "Evening", categoryId = 4, windows = listOf(Window.of(19, 0, 20, 0)), createdAt = 200)
        val plan = Routines.plan(listOf(rides, evening), listOf(facts(id = -1), facts(id = -2, postedAt = at(wed, 19, 30)), facts(id = -3, amount = -99_000)))
        assertEquals(mapOf(-1L to 1L, -2L to 2L), plan)
    }

    // ---- totals, for the list and the chatbot ----

    @Test fun `a routine's total for a month counts only what it filed and still holds`() {
        fun row(id: Long, minor: Long, month: String, source: String? = "routine", excluded: Boolean = false) =
            TxnRow(id, at(wed, 11), minor, "Ramu", TRAVEL, "Travel", "expense", "Kaveri Bank", "4821", false, month, "Ramu", source, "UPI", excluded)
        val filed = mapOf(-1L to Routines.Prior(1, null, null), -2L to Routines.Prior(1, null, null), -3L to Routines.Prior(1, null, null), -4L to Routines.Prior(2, null, null), -5L to Routines.Prior(1, null, null))
        val rows = listOf(row(-1, -12_000, "2026-11"), row(-2, -13_000, "2026-11"), row(-3, -11_000, "2026-10"), row(-4, -50_000, "2026-11"), row(-5, -9_000, "2026-11", source = "you"))
        val all = listOf(rides, rides.copy(id = 2, name = "Gym"))
        assertEquals(Routines.Total(25_000, 2), Routines.totalFor("office travel", all, filed, rows, YearMonth.of(2026, 11)))
        assertEquals(Routines.Total(11_000, 1), Routines.totalFor("Office travel", all, filed, rows, YearMonth.of(2026, 10)))
        assertEquals(Routines.Total(0, 0), Routines.totalFor("Nobody", all, filed, rows, YearMonth.of(2026, 11)))
    }

    // ---- making a routine from a payment ----

    @Test fun `a routine made from a payment takes its amount, its hour, weekdays and its mode`() {
        val r = Routines.fromPayment(-12_500, at(wed, 11, 4), "UPI", TRAVEL, now = 5)
        assertEquals(10_000L, r.minMinor); assertEquals(15_000L, r.maxMinor)
        assertEquals(listOf(Window.of(10, 35, 11, 35)), r.windows)
        assertEquals(Routines.WEEKDAYS, r.days)
        assertEquals("UPI", r.mode); assertTrue(r.outgoing); assertNull(r.account); assertTrue(r.peopleOnly)
        val odd = Routines.fromPayment(-13_300, at(wed, 0, 10), "IMPS", TRAVEL, now = 5)
        assertEquals(10_640L / 1000 * 1000, odd.minMinor)   // ₹106.40 down to ₹100
        assertEquals(16_000L, odd.maxMinor)                 // ₹159.60 up to ₹160
        assertEquals(listOf(Window.of(23, 40, 0, 40)), odd.windows)
    }

    @Test fun `times typed in many ways`() {
        assertEquals(630, Routines.parseTime("10:30"))
        assertEquals(1170, Routines.parseTime("7:30 pm"))
        assertEquals(1140, Routines.parseTime("7pm"))
        assertEquals(0, Routines.parseTime("12 am"))
        assertEquals(720, Routines.parseTime("12:00 PM"))
        assertEquals(1170, Routines.parseTime("1930"))
        assertNull(Routines.parseTime("25:00")); assertNull(Routines.parseTime("7:61")); assertNull(Routines.parseTime("soon"))
        assertEquals("Morning 10:30–11:30", Window.of(10, 30, 11, 30).label)
        assertEquals("Evening 19:00–20:00", Window.of(19, 0, 20, 0).label)
        assertEquals("Night 23:00–00:30", Window.of(23, 0, 0, 30).label)
    }

    @Test fun `a routine in words`() {
        assertEquals("₹100–₹150 · 10:30–11:30, 19:00–20:00 · Mon–Fri · UPI · people only", Routines.describe(rides))
        assertEquals("₹99.50–₹150 · any time · Weekends · any way · Kaveri Bank ··4821 · money in",
            Routines.describe(rides.copy(minMinor = 9_950, windows = emptyList(), days = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY), mode = null, account = "Kaveri Bank|4821", peopleOnly = false, outgoing = false)))
        assertEquals("Mon, Wed", Routines.daysText(setOf(DayOfWeek.WEDNESDAY, DayOfWeek.MONDAY)))
        assertEquals("None yet", Routines.summary(0, 0))
        assertEquals("1 routine", Routines.summary(1, 0))
        assertEquals("2 routines · ₹4,950 this month", Routines.summary(2, 495_000))
    }

    @Test fun `a routine is kept as text and read back the same`() {
        val r = rides.copy(name = "Office \"travel\"\t|", account = "Kaveri Bank|4821", mode = null, days = setOf(DayOfWeek.MONDAY, DayOfWeek.SATURDAY), peopleOnly = false, outgoing = false)
        assertEquals(r, Routines.decode(Routines.encode(r)))
        assertNull(Routines.decode("not a routine"))
        val filed = mapOf(-11L to Routines.Prior(1, 19, "name"), -12L to Routines.Prior(2, null, null))
        assertEquals(filed, Routines.decodeFiled(Routines.encodeFiled(filed)))
    }
}
