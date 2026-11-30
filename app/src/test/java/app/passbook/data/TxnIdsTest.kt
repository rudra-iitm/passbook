package app.passbook.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TxnIdsTest {
    @Test fun theSameTransactionAlwaysGetsTheSameId() {
        assertEquals(TxnIds.of("Kaveri Bank", "4821", 1_770_000_000_000, -12_500, 1), TxnIds.of("Kaveri Bank", "4821", 1_770_000_000_000, -12_500, 1))
    }

    @Test fun anythingThatDiffersGivesAnotherId() {
        val base = TxnIds.of("Kaveri Bank", "4821", 1_770_000_000_000, -12_500, 1)
        assertNotEquals(base, TxnIds.of("Kaveri Bank", "4821", 1_770_000_000_000, -12_500, 2))   // its same-moment twin
        assertNotEquals(base, TxnIds.of("Kaveri Bank", "4821", 1_770_000_000_001, -12_500, 1))
        assertNotEquals(base, TxnIds.of("Kaveri Bank", "4821", 1_770_000_000_000, 12_500, 1))
        assertNotEquals(base, TxnIds.of("Kaveri Bank", "0937", 1_770_000_000_000, -12_500, 1))
    }

    @Test fun idsAreNegativeSoTheyNeverMeetTypedInTransactions() {
        val ids = (1..2000).map { TxnIds.of("Kaveri Bank", "4821", 1_770_000_000_000 + it, -100L * it, 1) }
        assertTrue(ids.all { it < 0 && !Manual.isManual(it) })
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test fun aDecisionAboutOneTransactionIsKeyedByItsId() {
        assertEquals("txnid|-42", RuleKeys.txnId(-42))
    }
}
