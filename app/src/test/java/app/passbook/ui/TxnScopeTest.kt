package app.passbook.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A category change on a transaction's page: for every payment to a named payee by default, for this one only otherwise. Names invented. */
class TxnScopeTest {
    @Test fun aNamedMerchantDefaultsToEveryPayment() = assertTrue(TxnScope.defaultAll("Corner Depot"))

    @Test fun aPayeeThatNamesNoOneDefaultsToThisPaymentOnly() {
        assertFalse(TxnScope.defaultAll(null))
        assertFalse(TxnScope.defaultAll("Bank Account"))
        assertFalse(TxnScope.defaultAll("9876543210@ybl"))
    }

    @Test fun theLineAfterAChangeSaysWhichWasDone() {
        assertEquals("Category changed for this payment.", TxnScope.changedText(false, "Corner Depot", true))
        assertEquals("Category changed for every payment to Corner Depot.", TxnScope.changedText(true, "Corner Depot", true))
        assertEquals("Category changed for every payment from Corner Depot.", TxnScope.changedText(true, "Corner Depot", false))
    }
}
