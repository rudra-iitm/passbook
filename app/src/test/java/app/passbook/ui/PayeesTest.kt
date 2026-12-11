package app.passbook.ui

import app.passbook.data.Seed
import app.passbook.data.TxnRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PayeesTest {
    private var next = 0L
    private fun row(payee: String?, rupees: Long, categoryId: Long? = null, source: String? = "cloud", raw: String? = payee) =
        TxnRow(++next, 1_770_000_000_000 + next, rupees * 100, payee, categoryId, Seed.categories.firstOrNull { it.id == categoryId }?.name, null, "Kaveri Bank", "4821", false, "2026-03", raw, source)

    @Test fun spellingsOfOnePayeeAreOneGroupMostPaidFirst() {
        val g = Payees.groups(listOf(row("Corner Depot", -100), row("Corner Depot", -50, raw = "CORNER DEPOT PVT LTD"), row("Vikram Nair", -900), row(null, -20)))
        assertEquals(listOf("corner depot", "vikram nair"), g.map { it.key })
        assertEquals(2, g[0].rows.size); assertEquals(15_000L, g[0].totalMinor)
    }

    // A shop paid five times that sent one refund was listed twice, so "All · 16" stood over fifteen names.
    @Test fun aPayeePaidAndPaidByIsOneRowWithBothFigures() {
        val rows = (1..5).map { row("Mega Mart", -2_427L) } + row("Mega Mart", 1_150) + row("Cafe Aroma", -300)
        val g = Payees.groups(rows)
        assertEquals("the count on the chip is the number of names listed", listOf("Mega Mart", "Cafe Aroma"), g.map { it.name })
        val mega = g[0]
        assertEquals(6, mega.rows.size)
        assertEquals(5, mega.paid!!.rows.size); assertEquals(12_135_00L, mega.paid!!.totalMinor)
        assertEquals(1, mega.received!!.rows.size); assertEquals(1_150_00L, mega.received!!.totalMinor)
        assertEquals("5 paid · ₹12,135, 1 received · ₹1,150", Payees.caption(mega))
    }

    @Test fun aRowSaysWhichWayItsMoneyWent() {
        assertEquals("1 payment · ₹300", Payees.caption(Payees.groups(listOf(row("Cafe Aroma", -300))).single()))
        assertEquals("2 payments · ₹800", Payees.caption(Payees.groups(listOf(row("Cafe Aroma", -300), row("Cafe Aroma", -500))).single()))
        assertEquals("1 payment · ₹45,000 received", Payees.caption(Payees.groups(listOf(row("Asha Verma", 45_000))).single()))
    }

    // The category is chosen for one direction at a time: the stored rule is for that direction, and a refund is not spending.
    @Test fun eachDirectionKeepsItsOwnCategoryAndTheOneToSortComesFirst() {
        val g = Payees.groups(listOf(row("Mega Mart", -100, 2), row("Mega Mart", -200, 2), row("Mega Mart", 150))).single()
        assertEquals(2L, g.paid!!.categoryId); assertFalse(g.paid!!.toSort)
        assertTrue(g.received!!.toSort); assertTrue("a payee with either side unsorted is still to sort", g.toSort)
        assertFalse("the sheet opens on the side that needs a category", g.main.outgoing)
        assertEquals(listOf(true), Payees.representatives(g.paid!!).map { it.amountMinor < 0 }.distinct())
        val sorted = Payees.groups(listOf(row("Mega Mart", -100, 2), row("Mega Mart", 150, 11))).single()
        assertFalse(sorted.toSort); assertTrue("with nothing to sort, what was paid comes first", sorted.main.outgoing)
    }

    @Test fun aPayeeNeedsSortingWhenItHasNoCategoryOrOnlyThePersonOne() {
        assertTrue(Payees.groups(listOf(row("Vikram Nair", -900, Seed.PEOPLE))).single().toSort)
        assertTrue(Payees.groups(listOf(row("Corner Depot", -100))).single().toSort)
        assertFalse(Payees.groups(listOf(row("Vikram Nair", -900, Seed.PEOPLE, source = "you"))).single().toSort)
        assertFalse(Payees.groups(listOf(row("Corner Depot", -100, 2))).single().toSort)
    }

    @Test fun oneDecisionRowPerSpelling() {
        val g = Payees.groups(listOf(row("Corner Depot", -100), row("Corner Depot", -50), row("Corner Depot", -50, raw = "CORNER DEPOT PVT LTD"))).single()
        assertEquals(2, Payees.representatives(g.paid!!).size)
    }
}
