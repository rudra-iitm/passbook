package app.passbook.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which payee names say who was paid, and which only say how. Every name here is invented. */
class PayeeNamesTest {
    @Test fun noNameIsGeneric() {
        assertTrue(PayeeNames.isGeneric(null))
        assertTrue(PayeeNames.isGeneric(""))
        assertTrue(PayeeNames.isGeneric("   "))
    }

    @Test fun wordsThatOnlySayHowTheMoneyMovedAreGeneric() {
        listOf("Bank Account", "bank account", "beneficiary's account", "Beneficiary Account", "UPI", "NEFT", "IMPS", "RTGS", "Transfer",
            "Fund Transfer", "NEFT transfer", "UPI payment", "Self", "To A/c", "A/C", "Payment").forEach { assertTrue(it, PayeeNames.isGeneric(it)) }
    }

    @Test fun anAccountNumberOrMaskIsGeneric() {
        listOf("XXXX1234", "xx4821", "A/c **1234", "50100123456789", "Account XX4821", "NEFT-XXXXXX9921", "****1234").forEach { assertTrue(it, PayeeNames.isGeneric(it)) }
    }

    @Test fun aBareVpaIsGeneric() {
        listOf("9876543210@ybl", "someone.k@okaxis", "q12345678@paytm").forEach { assertTrue(it, PayeeNames.isGeneric(it)) }
    }

    @Test fun aNamedMerchantOrPersonIsNot() {
        listOf("Corner Depot", "Cafe Aroma", "Kaveri Bank", "UPI-Corner Depot", "IMPS Ravi Kumar", "Bright Telecom", "Transfer to Asha Menon", "Zest Foods")
            .forEach { assertFalse(it, PayeeNames.isGeneric(it)) }
    }
}
