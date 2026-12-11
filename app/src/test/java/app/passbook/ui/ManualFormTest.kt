package app.passbook.ui

import app.passbook.bills.Bill
import app.passbook.bills.Cadence
import app.passbook.data.Manual
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class ManualFormTest {
    private val ist = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 11, 14)
    private val now = today.atTime(18, 30).atZone(ist).toInstant()

    @Test fun `typed amounts become paise, and anything else is refused`() {
        assertEquals(48000L, Money.parse("480"))
        assertEquals(125050L, Money.parse("1,250.50"))
        assertEquals(48050L, Money.parse(" ₹480.5 "))
        assertEquals(9999L, Money.parse("99.99"))
        assertEquals(48000L, Money.parse("480."))
        for (bad in listOf("", "0", "0.00", "-5", "4.999", "abc", "1e5", "12 34", ".5", "1234567890")) assertNull(bad, Money.parse(bad))
    }

    @Test fun `the form says what is missing, one thing at a time`() {
        assertEquals("Enter the amount.", ManualForm.problem("", "Tea stall", today, today))
        assertNotNull(ManualForm.problem("zero", "Tea stall", today, today))
        assertEquals("Say who it was paid to or received from.", ManualForm.problem("40", "  ", today, today))
        assertEquals("The date is in the future.", ManualForm.problem("40", "Tea stall", today.plusDays(1), today))
        assertNull(ManualForm.problem("40", "Tea stall", today.minusDays(3), today))
    }

    @Test fun `an entry is signed by direction, stamped now for today and at noon for earlier days`() {
        val out = ManualForm.transaction(0, "1,250.50", true, "  Tea stall ", today, ManualForm.Where.Cash, 3, " ", now, ist)
        assertEquals(-125050L, out.amountMinor); assertEquals("Tea stall", out.payee); assertNull(out.note)
        assertEquals(now.toEpochMilli(), out.postedAt)
        assertEquals(Manual.CASH, out.accountName); assertEquals(Manual.KIND_CASH, out.accountKind); assertEquals("", out.masked)

        val earlier = ManualForm.transaction(0, "500", false, "Asha", today.minusDays(2), ManualForm.Where("Kaveri Bank", "bank", "4821"), null, "Rent share", now, ist)
        assertEquals(50000L, earlier.amountMinor); assertEquals("Rent share", earlier.note)
        assertEquals(today.minusDays(2).atTime(12, 0).atZone(ist).toInstant().toEpochMilli(), earlier.postedAt)
    }

    @Test fun `editing keeps the time unless the day is changed`() {
        val first = today.minusDays(2).atTime(9, 15).atZone(ist).toInstant().toEpochMilli()
        assertEquals(first, ManualForm.transaction(7, "40", true, "Tea", today.minusDays(2), ManualForm.Where.Cash, null, "", now, ist, keepTime = first).postedAt)
        assertEquals(today.minusDays(1).atTime(12, 0).atZone(ist).toInstant().toEpochMilli(),
            ManualForm.transaction(7, "40", true, "Tea", today.minusDays(1), ManualForm.Where.Cash, null, "", now, ist, keepTime = first).postedAt)
    }

    @Test fun `a typed-in entry keeps its ledger id and its month is the Indian month`() {
        // 1 Dec 2026, 00:30 in India is still 30 Nov in UTC.
        val at = Instant.parse("2026-11-30T19:00:00Z").toEpochMilli()
        val entry = ManualForm.transaction(12, "40", true, "Tea stall", today, ManualForm.Where.Cash, 3, "", now, ist).copy(postedAt = at)
        val row = Manual.toTxn(entry, Manual.CASH_ID)
        assertEquals(Manual.BASE + 12, row.id); assertEquals(12L, Manual.manualId(row.id)); assertEquals(true, Manual.isManual(row.id))
        assertEquals("2026-12", row.cashflowMonth)
        assertEquals("you", row.categorySource); assertNull("a category chosen in the form is not overridden by a payee rule", row.payeeRaw)
        val undecided = Manual.toTxn(entry.copy(categoryId = null), Manual.CASH_ID)
        assertNull(undecided.categorySource); assertEquals("Tea stall", undecided.payeeRaw)
    }

    @Test fun `a bill set up by hand is matched to payments by its name`() {
        assertEquals("Give the bill a name.", ManualForm.billProblem(" ", "999"))
        assertNotNull(ManualForm.billProblem("FibreNet", "free"))
        val b = ManualForm.bill("  FibreNet   Broadband ", "999", Cadence.Monthly, LocalDate.of(2026, 12, 12), 1L)
        assertEquals("FibreNet   Broadband", b.name); assertEquals("fibrenet broadband", b.payeeKey)
        assertEquals(99900L, b.expectedAmountMinor); assertEquals("monthly", b.cadence)
        assertEquals(LocalDate.of(2026, 12, 12).toEpochDay(), b.anchorEpochDay)
        assertEquals(Bill.ACTIVE, b.status); assertEquals(Bill.MANUAL, b.createdFrom)
    }

    private val empty = ManualForm.Draft(day = today.toEpochDay())

    @Test fun `leaving a new entry asks only when something was typed or a category picked`() {
        assertEquals(false, ManualForm.unsaved(empty, empty))
        assertEquals("spaces are not something typed", false, ManualForm.unsaved(empty, empty.copy(payee = "  ", note = " ")))
        // One tap each to choose again, so they alone are not work to lose.
        assertEquals(false, ManualForm.unsaved(empty, empty.copy(outgoing = false, day = today.minusDays(3).toEpochDay(), where = "Kaveri Bank ··4821")))
        assertEquals(true, ManualForm.unsaved(empty, empty.copy(amount = "480")))
        assertEquals(true, ManualForm.unsaved(empty, empty.copy(payee = "Tea stall")))
        assertEquals(true, ManualForm.unsaved(empty, empty.copy(note = "for the picnic")))
        assertEquals(true, ManualForm.unsaved(empty, empty.copy(categoryId = 3)))
    }

    @Test fun `leaving an edit asks when anything differs from the saved entry`() {
        val saved = ManualForm.draft(ManualForm.transaction(7, "480", true, "Tea stall", today, ManualForm.Where("Kaveri Bank", "bank", "XX4821"), 3, "picnic", now, ist), ist)
        assertEquals(ManualForm.Draft(true, "480", "Tea stall", today.toEpochDay(), "Kaveri Bank ··4821", 3, "picnic"), saved)
        assertEquals("opened and left alone", false, ManualForm.unsaved(saved, saved))
        assertEquals(false, ManualForm.unsaved(saved, saved.copy(payee = "Tea stall ")))
        assertEquals(true, ManualForm.unsaved(saved, saved.copy(amount = "500")))
        assertEquals("on a saved entry the day and the direction are changes too", true, ManualForm.unsaved(saved, saved.copy(day = saved.day - 1)))
        assertEquals(true, ManualForm.unsaved(saved, saved.copy(outgoing = false)))
        assertEquals(true, ManualForm.unsaved(saved, saved.copy(categoryId = null)))
        assertEquals("the saved entry has not been read yet: nothing to compare with, nothing typed", false, ManualForm.unsaved(null, saved))
    }

    @Test fun `an account is named on the form as it is everywhere else`() {
        val account = app.passbook.data.Account(4, "Malabar Card", "card", "XX9012", null, null, null, null)
        assertEquals(app.passbook.ask.Resolver.label(account), ManualForm.Where(account.name, account.kind, account.masked).label)
        assertEquals("Malabar Card ··9012", ManualForm.Where(account.name, account.kind, account.masked).label)
        assertEquals("Cash", ManualForm.Where.Cash.label)
    }
}
