package app.passbook.gmail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class GeneralReaderTest {
    private fun read(sender: String, body: String) = Readers.read(sender, "Alert", body) as? Readers.BankTxn

    @Test fun readsAnAmountThenTheAccount() {
        val r = read("alerts@kotak.com", "Dear Customer, INR 1,450.50 debited from your A/c XX4821 on 14-03-2026 via UPI. UPI Ref No 607312345678. Not you? Call us.")!!
        assertEquals("Kotak Mahindra Bank", r.institution); assertEquals("bank", r.accountKind); assertEquals("4821", r.last4)
        assertEquals(-145_050L, r.amountMinor); assertEquals(LocalDate.of(2026, 3, 14), r.day); assertEquals("UPI", r.mode); assertEquals("607312345678", r.reference)
        assertNull(r.payee)
    }

    @Test fun readsTheAccountThenTheAmount() {
        val r = read("donotreply@sbi.co.in", "Your A/c no. XXXXXX0937 is credited by Rs.25,000 on 02/03/26 by transfer. Ref No 512345678901.")!!
        assertEquals("State Bank of India", r.institution); assertEquals("0937", r.last4); assertEquals(2_500_000L, r.amountMinor); assertEquals(LocalDate.of(2026, 3, 2), r.day)
    }

    @Test fun aCreditCardSpendIsACardAccount() {
        val r = read("alerts@hsbc.co.in", "Rs 899.00 spent on your HSBC Credit Card ending 7716 on 05-Mar-2026 at a merchant.")!!
        assertEquals("HSBC Card", r.institution); assertEquals("card", r.accountKind); assertEquals("7716", r.last4); assertEquals(-89_900L, r.amountMinor); assertEquals("CARD", r.mode)
    }

    @Test fun leavesAloneAnythingThatDoesNotStateEverything() {
        assertNull(read("alerts@kotak.com", "INR 1,450.50 debited from your A/c XX4821 via UPI."))                       // no date
        assertNull(read("alerts@kotak.com", "A payment of INR 1,450.50 is due on 14-03-2026 for A/c XX4821."))            // nothing moved
        assertNull(read("alerts@kotak.com", "INR 1,450.50 was debited on 14-03-2026. Thank you for banking with us."))    // no account
        assertNull(read("alerts@kotak.com", "Get up to Rs 500 cashback credited when you spend with your card by 31-03-2026."))
    }

    @Test fun onlyTheBanksOwnDomainsCount() {
        assertEquals("Yes Bank", Institutions.of("alerts@yesbank.in"))
        assertEquals("Yes Bank", Institutions.of("alerts@mail.yesbank.in"))
        assertEquals("State Bank of India", Institutions.of("alerts@sbi.bank.in"))
        assertEquals("Union Bank of India", Institutions.of("alerts@unionbankofindia.bank.in"))
        assertEquals("Bank of India", Institutions.of("alerts@bankofindia.bank.in"))
        assertNull(Institutions.of("alerts@centralbankofindia.bank.in"))      // another bank whose name merely contains one
        assertNull(Institutions.of("alerts@yesbank.in.example.com"))
        assertNull(Institutions.of("yesbank@example.com"))
        assertNull(read("yesbank@example.com", "INR 1,450.50 debited from your A/c XX4821 on 14-03-2026."))
    }

    @Test fun theBanksWithCheckedWordingsStillUseTheirOwnReaders() {
        assertEquals("Axis Bank", Institutions.of("alerts@axisbank.com"))
        assertNull(read("alerts@axisbank.com", "INR 1,450.50 debited from your A/c XX4821 on 14-03-2026."))   // not Axis's wording, and the general reader is not used for Axis
        assertTrue(Institutions.hints.isNotEmpty())
    }
}

class GeneralReaderOtherPartyTest {
    @Test fun theSendersOrBeneficiarysAccountIsNeverTheAccount() {
        val r = Readers.read("alerts@kotak.com", "Alert", "INR 14,000.00 credited by NEFT from Sender A/c XXXX2690 to your A/c XX4821 on 01/12/2026. UTR HDFCH07720915364.") as Readers.BankTxn
        assertEquals("4821", r.last4)
        assertNull(Readers.read("alerts@kotak.com", "Alert", "INR 14,000.00 credited on 01/12/2026 towards NEFT by ACME, Sender A/c XXXX2690, HDFC BANK."))
        assertNull(Readers.read("alerts@kotak.com", "Alert", "INR 2,000.00 debited on 01/12/2026 to Beneficiary Account XXXX2690 by IMPS."))
        assertNull(Readers.read("alerts@kotak.com", "Alert", "INR 2,000.00 credited on 01/12/2026 from Remitter A/c XXXX2690 by IMPS."))
    }
}

class AccountMasksTest {
    @Test fun aLongerMaskFromTheSameBankThatEndsWithAShorterOneIsTheSameAccount() {
        assertEquals("372", AccountMasks.onto(listOf("372"), "9372"))
        assertEquals("9372", AccountMasks.onto(listOf("9372"), "372"))
        assertNull(AccountMasks.onto(listOf("372"), "372"))                 // the same mask needs no merging
        assertNull(AccountMasks.onto(listOf("372", "2372"), "92372"))       // two candidates: nothing is merged
        assertNull(AccountMasks.onto(listOf("4821"), "4822"))
        assertNull(AccountMasks.onto(listOf("72"), "9372"))                 // two digits say too little
        assertNull(AccountMasks.onto(listOf("····"), "9372"))
    }
}
