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

    @Test fun payingAndBeingPaidByTheSameNameAreSeparate() {
        val g = Payees.groups(listOf(row("Corner Depot", -100), row("Corner Depot", 100)))
        assertEquals(2, g.size)
    }

    @Test fun aPayeeNeedsSortingWhenItHasNoCategoryOrOnlyThePersonOne() {
        assertTrue(Payees.groups(listOf(row("Vikram Nair", -900, Seed.PEOPLE))).single().toSort)
        assertTrue(Payees.groups(listOf(row("Corner Depot", -100))).single().toSort)
        assertFalse(Payees.groups(listOf(row("Vikram Nair", -900, Seed.PEOPLE, source = "you"))).single().toSort)
        assertFalse(Payees.groups(listOf(row("Corner Depot", -100, 2))).single().toSort)
    }

    @Test fun oneDecisionRowPerSpelling() {
        val g = Payees.groups(listOf(row("Corner Depot", -100), row("Corner Depot", -50), row("Corner Depot", -50, raw = "CORNER DEPOT PVT LTD"))).single()
        assertEquals(2, Payees.representatives(g).size)
    }
}
