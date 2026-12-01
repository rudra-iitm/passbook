package app.passbook.ui

import app.passbook.data.TxnRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LedgerQueryTest {
    private fun row(payee: String?, amount: Long, category: String? = null, kind: String? = "expense", account: String = "Axis Bank", masked: String = "8531", month: String = "2026-11", source: String? = null) =
        TxnRow(1, 0L, amount, payee, if (category == null) null else 1, category, if (category == null) null else kind, account, masked, false, month, payee, source)

    private val coffee = row("Cafe Aroma", -25000, "Eating out")
    private val salary = row("Lakeshore Software", 10500000, "Salary", "income", "HDFC Bank", "4111")
    private val unknown = row("q48213907@ybl", -150000, null)
    private val moved = row("To HDFC", -4000000, "Own transfer", "transfer", source = "transfer")

    @Test fun aRowThatIsNotCountedIsListedInPlaceAndOnItsOwnButNeverWaitsToBeFiled() {
        val phantom = unknown.copy(id = 2, excluded = true)
        assertTrue(LedgerQuery().matches(phantom))                                   // in the list, where it falls
        assertTrue(LedgerQuery("q48213907").matches(phantom))                        // and found by search
        assertTrue(LedgerQuery(show = LedgerFilter.NotCounted).matches(phantom)); assertFalse(LedgerQuery(show = LedgerFilter.NotCounted).matches(unknown))
        assertFalse(LedgerQuery(show = LedgerFilter.Attention).matches(phantom)); assertTrue(LedgerQuery(show = LedgerFilter.Attention).matches(unknown))
        assertEquals("Not counted", phantom.countLabel)
        assertEquals("Counted by you", unknown.copy(countedByYou = true).countLabel)
        assertEquals(null, unknown.countLabel)
    }

    @Test fun searchFindsPayeeCategoryAccountAndAmount() {
        assertTrue(LedgerQuery("aroma").matches(coffee))
        assertTrue(LedgerQuery("eating").matches(coffee))
        assertTrue(LedgerQuery("8531").matches(coffee))
        assertTrue(LedgerQuery("₹1,05,000").matches(salary))
        assertTrue(LedgerQuery("hdfc lakeshore").matches(salary))
        assertFalse(LedgerQuery("aroma hdfc").matches(coffee))
    }

    @Test fun directionAccountCategoryAndMonthNarrow() {
        assertTrue(LedgerQuery(direction = Direction.In).matches(salary)); assertFalse(LedgerQuery(direction = Direction.In).matches(coffee))
        assertTrue(LedgerQuery(accounts = setOf("HDFC Bank ··4111")).matches(salary)); assertFalse(LedgerQuery(accounts = setOf("HDFC Bank ··4111")).matches(coffee))
        assertTrue(LedgerQuery(categories = setOf(UNCATEGORISED)).matches(unknown)); assertFalse(LedgerQuery(categories = setOf(UNCATEGORISED)).matches(coffee))
        assertFalse(LedgerQuery(months = setOf("2026-10")).matches(coffee))
    }

    @Test fun quickViewsAndCounts() {
        assertTrue(LedgerQuery(show = LedgerFilter.Attention).matches(unknown)); assertFalse(LedgerQuery(show = LedgerFilter.Attention).matches(coffee))
        assertTrue(LedgerQuery(show = LedgerFilter.Transfers).matches(moved)); assertFalse(LedgerQuery(show = LedgerFilter.Transfers).matches(coffee))
        assertEquals(0, LedgerQuery("x").active); assertTrue(LedgerQuery("x").narrowed)
        assertEquals(2, LedgerQuery(direction = Direction.Out, months = setOf("2026-11")).active)
    }
}
