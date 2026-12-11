package app.passbook.bills

import app.passbook.bills.Fixtures.bill
import app.passbook.bills.Fixtures.day
import app.passbook.bills.Fixtures.pay
import app.passbook.bills.Fixtures.zone
import app.passbook.sync.Notices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.YearMonth

/** A month of bills laid on a calendar, and the reminders that go with it. Payees and amounts are made up. */
class DueCalendarTest {
    private val today = day("2026-12-11")
    private val dec = YearMonth.of(2026, 12)
    private fun state(b: Bill, vararg paid: BillTxn) = BillStates.compute(b, paid.toList(), today, zone)

    @Test fun aBillStillToPayIsOnItsDueDayThisMonthAndTheNext() {
        val s = state(bill("Lakeside Fibre", 799, "2026-11-15"), pay("Lakeside Fibre", "2026-11-15", 799))
        assertEquals(listOf(DueCalendar.Entry(day("2026-12-15"), "Lakeside Fibre", 799_00, DueCalendar.Kind.Bill, billId = 1)), DueCalendar.of(s, dec, zone))
        assertEquals(listOf(day("2027-01-15")), DueCalendar.of(s, YearMonth.of(2027, 1), zone).map { it.day })
    }

    @Test fun aBillPaidForThisCycleIsOnTheDayItWasPaidAtWhatWasPaid() {
        val s = state(bill("Lakeside Fibre", 799, "2026-11-15"), pay("Lakeside Fibre", "2026-12-09", 812))
        assertEquals(listOf(DueCalendar.Entry(day("2026-12-09"), "Lakeside Fibre", 812_00, DueCalendar.Kind.Bill, paid = true, billId = 1)), DueCalendar.of(s, dec, zone))
    }

    @Test fun aBillPastItsDayAndNotPaidIsLate() {
        val s = state(bill("Corner Gym", 1_500, "2026-11-05"), pay("Corner Gym", "2026-11-05", 1_500))
        val e = DueCalendar.of(s, dec, zone).single()
        assertEquals(day("2026-12-05"), e.day); assertTrue(e.late)
    }

    /** A month gone by shows what was read as paid in it, on the days it was paid. A cycle with no payment read is not drawn as missed. */
    @Test fun anEarlierMonthShowsOnlyThePaymentsThatWereRead() {
        val s = state(bill("Lakeside Fibre", 799, "2026-09-15"), pay("Lakeside Fibre", "2026-09-16", 799), pay("Lakeside Fibre", "2026-11-14", 799))
        assertEquals(listOf(day("2026-09-16") to true), DueCalendar.of(s, YearMonth.of(2026, 9), zone).map { it.day to it.paid })
        assertEquals("October's payment was never read", emptyList<DueCalendar.Entry>(), DueCalendar.of(s, YearMonth.of(2026, 10), zone))
    }

    @Test fun aWeeklyBillIsOnEveryOneOfItsDaysToCome() {
        val s = state(bill("Milk Round", 350, "2026-12-07", Cadence.Weekly), pay("Milk Round", "2026-12-07", 350))
        assertEquals(listOf("2026-12-07" to true, "2026-12-14" to false, "2026-12-21" to false, "2026-12-28" to false), DueCalendar.of(s, dec, zone).map { it.day.toString() to it.paid })
    }

    @Test fun theMonthAddsUpWhatIsStillToGoOutAndWhatWasPaidAndPlacesCardBillsAndInstalments() {
        val fibre = state(bill("Lakeside Fibre", 799, "2026-11-15"), pay("Lakeside Fibre", "2026-11-15", 799))
        val gym = state(bill("Corner Gym", 1_500, "2026-11-05", id = 2), pay("Corner Gym", "2026-12-04", 1_500))
        val others = listOf(DueCalendar.Other("Malabar card", 11_563_00, day("2026-12-20"), DueCalendar.Kind.Card), DueCalendar.Other("Zenith Flexi Cap", 5_000_00, day("2026-12-15"), DueCalendar.Kind.Sip),
            DueCalendar.Other("Malabar card", 9_000_00, day("2027-01-20"), DueCalendar.Kind.Card))
        val m = DueCalendar.month(dec, listOf(fibre, gym), others, zone)
        assertEquals(listOf(4, 15, 20), m.days)
        assertEquals("the larger of two on one day comes first", listOf("Zenith Flexi Cap", "Lakeside Fibre"), m.on(15).map { it.name })
        assertEquals(799_00L + 5_000_00 + 11_563_00, m.dueMinor); assertEquals(1_500_00L, m.paidMinor)
        assertEquals("₹17,362 still to go out · ₹1,500 already paid", DueCalendar.words(m, Detector::rupees))
        assertEquals("December 2026 begins on a Tuesday", 1, m.leading); assertEquals(31, m.length)
    }

    @Test fun anEmptyMonthSaysSo() { assertEquals("Nothing falls due in this month.", DueCalendar.words(DueCalendar.month(dec, emptyList(), emptyList(), zone), Detector::rupees)) }

    // ---- reminders

    private fun notices(vararg due: DueCalendar.Entry) = Notices.decide(emptyList(), 0, 0, null, "2026-12", null, false, 0, today, zone, due = due.toList())

    @Test fun aBillIsAnnouncedThreeDaysBeforeAndOnItsDay() {
        val soon = DueCalendar.Entry(today.plusDays(3), "Lakeside Fibre", 799_00, DueCalendar.Kind.Bill, billId = 1)
        assertEquals(listOf(Notices.Notice("bill|Lakeside Fibre|2026-12-14|soon", "Lakeside Fibre is due in 3 days", "₹799 on 14 Dec.")), notices(soon))
        assertEquals(listOf("Lakeside Fibre is due today"), notices(soon.copy(day = today)).map { it.title })
        assertEquals("not on the days between", emptyList<Notices.Notice>(), notices(soon.copy(day = today.plusDays(2))))
    }

    @Test fun aBillThatWentUnpaidIsSaidOnceTheDayAfter() {
        val late = DueCalendar.Entry(today.minusDays(1), "Corner Gym", 1_500_00, DueCalendar.Kind.Bill, late = true, billId = 2)
        assertEquals(listOf(Notices.Notice("bill|Corner Gym|2026-12-10|late", "Corner Gym was due yesterday", "No payment of about ₹1,500 has been read yet.")), notices(late))
        assertEquals(emptyList<Notices.Notice>(), notices(late.copy(day = today.minusDays(4))))
    }

    @Test fun aBillAlreadyPaidIsNotAnnounced() {
        assertEquals(emptyList<Notices.Notice>(), notices(DueCalendar.Entry(today, "Lakeside Fibre", 799_00, DueCalendar.Kind.Bill, paid = true)))
    }

    @Test fun onTheLockScreenABillReminderNamesNothing() {
        val n = notices(DueCalendar.Entry(today, "Lakeside Fibre", 799_00, DueCalendar.Kind.Bill)).single()
        assertEquals(Notices.Notice(n.key, "A payment is due", "Open Passbook to see it."), Notices.publicVersion(n))
    }

    /** A card's bill is on the calendar on its due date and is reminded of like any other bill. One with no due date printed has no day to be on. */
    @Test fun aCardBillSitsOnItsDueDateAndIsRemindedOf() {
        val cards = listOf(app.passbook.ui.CardBill("Malabar Rewards", "Malabar", "9876", 11_563_00, today.plusDays(3), BillStatus.Upcoming),
            app.passbook.ui.CardBill("Nilgiri Card", "Nilgiri", "1234", 2_000_00, null, BillStatus.Upcoming),
            app.passbook.ui.CardBill("Kaveri Card", "Kaveri", "5555", 900_00, today.minusDays(1), BillStatus.Overdue))
        val on = app.passbook.ui.CardBills.onCalendar(cards)
        assertEquals(listOf("Malabar card", "Kaveri card"), on.map { it.name })
        val due = DueCalendar.ahead(emptyList(), on, today, zone)
        assertEquals(listOf("Kaveri card was due yesterday", "Malabar card is due in 3 days"), notices(*due.toTypedArray()).map { it.title })
    }

    @Test fun whatIsComingUpIsTheUnpaidEntriesFromYesterdayToThreeDaysAhead() {
        val fibre = state(bill("Lakeside Fibre", 799, "2026-11-14"), pay("Lakeside Fibre", "2026-11-14", 799))
        val others = listOf(DueCalendar.Other("Malabar card", 11_563_00, today.plusDays(10), DueCalendar.Kind.Card))
        assertEquals(listOf("Lakeside Fibre"), DueCalendar.ahead(listOf(fibre), others, today, zone).map { it.name })
    }
}
