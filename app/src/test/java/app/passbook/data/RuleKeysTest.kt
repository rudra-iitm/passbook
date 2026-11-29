package app.passbook.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class RuleKeysTest {
    @Test fun `payee keys fold ASCII capitals only, as SQLite lower() does`() {
        assertEquals("out|cafe aroma", RuleKeys.payee(true, "Cafe AROMA"))
        assertEquals("in|lakeshore software pvt ltd", RuleKeys.payee(false, "Lakeshore Software Pvt Ltd"))
        // SQLite leaves É as it is; a key folded with Kotlin's lowercase() would never match the row.
        assertEquals("out|cafÉ aroma", RuleKeys.payee(true, "CafÉ Aroma"))
    }

    @Test fun `a choice for one transaction is keyed by account, moment and amount`() {
        val a = RuleKeys.txn("Kaveri Bank", "4821", 1_794_000_000_000L, -250000)
        assertEquals("txn|Kaveri Bank|4821|1794000000000|-250000", a)
        assertNotEquals(a, RuleKeys.txn("Kaveri Bank", "4821", 1_794_000_000_000L, 250000))
        assertNotEquals(a, RuleKeys.txn("Kaveri Bank", "0937", 1_794_000_000_000L, -250000))
    }
}
