package app.passbook.gmail

import app.passbook.ai.Extracted
import app.passbook.ai.Verify
import app.passbook.data.Email
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A payment the bank refused moved no money and must never become a transaction. Wording is modelled on real alerts; numbers are made up. */
class DeclinedTest {
    private val axisDeclined = "Dear Asha Rao, Your transaction on Axis Bank Credit Card has been declined. Transaction Amount: INR 4200 Merchant Name: TRAVELCO Axis Bank Credit Card No. XX9876 Date & Time: 05-11-2026, 10:00:00 IST Reason: Insufficient available limit."
    private val iciciDeclined = "Dear Customer, your transaction of INR 1,500.00 on ICICI Bank Credit Card XX4321 at AMAZON on 12-11-2026 has been declined due to incorrect PIN."
    private val kotakFailed = "Dear Customer, Rs.500.00 debited from A/c XX4821 on 12-11-26 towards UPI/ravi@okaxis could not be processed. Ref no 612345678901."
    private val hdfcUnsuccessful = "Dear Customer, Your UPI transaction of Rs.2500.00 from account ending 4321 to VPA meera@okbank on 10-11-26 was unsuccessful. UPI transaction reference no.: 630177419824."

    @Test fun theExactRulesDoNotReadARefusedPayment() {
        assertNull(Readers.read("alerts@axis.bank.in", "Transaction declined", axisDeclined))
        assertNull(Readers.read("credit_cards@icicibank.com", "Transaction declined", iciciDeclined))
        assertNull(Readers.read("alerts@kotak.com", "Transaction failed", kotakFailed))
        assertNull(Readers.read("alerts@hdfcbank.bank.in", "UPI transaction unsuccessful", hdfcUnsuccessful))
    }

    @Test fun aModelsReadingOfARefusedPaymentIsNoTransaction() {
        for ((sender, body) in listOf("alerts@axis.bank.in" to axisDeclined, "credit_cards@icicibank.com" to iciciDeclined, "alerts@kotak.com" to kotakFailed, "alerts@hdfcbank.bank.in" to hdfcUnsuccessful)) {
            val e = Email("m1", sender, "Bank", "Transaction alert", 1_794_000_000_000L, body, false, "candidate", null, null)
            val amount = Regex("""(?:INR|Rs\.)\s*([0-9,]+(?:\.[0-9]{2})?)""").find(body)!!.groupValues[1].replace(",", "")
            val said = Extracted("transaction", direction = "out", amount = amount, last4 = Regex("""X+(\d{4})|ending (\d{4})|XX(\d{4})""").find(body)!!.groupValues.drop(1).first { it.isNotEmpty() }, institution = "Bank")
            assertEquals(body, "none", Verify.toReading(said, e, "cloud")?.kind)
        }
    }

    @Test fun anAlertThatOnlyMentionsFailedPaymentsInItsSmallPrintIsStillRead() {
        val r = Readers.read("alerts@axis.bank.in", "", "Amount Debited: INR 120.00 Account Number: XX1234 Date & Time: 13-11-26, 20:48:05 IST Transaction Info: UPI/P2M/630177419822/CAFE AROMA If this transaction was not initiated by you, call us. In case of failed transactions, the amount is reversed within 5 working days.")
        assertTrue(r is Readers.BankTxn)
    }

    private val hdfcCardDeclined = "Dear Card Member, Your HDFC Bank Credit Card ending 4821 has been declined for a transaction of Rs.2,499.00 at AMAZON on 12-11-2026 due to insufficient credit limit."
    private val upiFailedNoReversal = "Dear Customer, Your UPI transaction of Rs.500.00 from A/c no. XX1234 to swiggy@icici has failed due to a technical error at the beneficiary bank. Ref no 631512345678."

    @Test fun aDeclinedOrFailedPaymentIsRefusedInEachBanksWording() {
        for (t in listOf(hdfcCardDeclined, upiFailedNoReversal, iciciDeclined, kotakFailed, hdfcUnsuccessful, "Transaction declined $axisDeclined"))
            assertTrue(t, Readers.refused(t))
    }

    /** A failed payment whose money the bank says it has put back: that credit is real money and must be read. */
    private val axisReversed = "Dear Customer, Your UPI transaction of INR 500.00 from A/c no. XX1234 to swiggy@icici has failed. INR 500.00 has been credited back to your A/c no. XX1234 on 12-11-26. UPI Ref 631512345678."
    private val sbiReversed = "Dear Customer, Your transaction of Rs.500.00 on 12/11/26 was unsuccessful. The amount of Rs.500.00 debited from your A/c XX1234 has been reversed. -SBI"
    private val iciciRefunded = "Dear Customer, your payment of INR 1,200.00 to IRCTC failed. INR 1,200.00 has been refunded to your ICICI Bank Account XX5678 on 12-Nov-26."

    @Test fun moneyCreditedBackAfterAFailureIsNeverRefused() {
        for (t in listOf(axisReversed, sbiReversed, iciciRefunded)) assertFalse(t, Readers.refused(t))
        // The general reader takes SBI's reversal for what it is: Rs.500 back into the account.
        val r = Readers.read("alerts@sbi.co.in", "Transaction reversed", "Dear Customer, Rs.500.00 has been credited to your A/c XX1234 on 12/11/26 as reversal of your failed UPI transaction. -SBI")
        assertEquals(50_000L, (r as Readers.BankTxn).amountMinor)
    }

    @Test fun aSuccessfulPaymentWhoseHelpTextMentionsFailureIsStillRead() {
        val hdfc = "Dear Customer, Rs.500.00 has been debited from account **1234 to VPA swiggy@icici SWIGGY on 12-11-26. Your UPI transaction reference number is 631512345678. If this transaction was unsuccessful, the amount will be reversed to your account within 2 working days."
        val sbi = "Dear Customer, Your A/c XX1234 is debited by Rs.750.00 on 12/11/26 for UPI to ravi@okaxis. Ref No 631512345678. Should your transaction be declined or failed, any amount debited is reversed in 3 days. -SBI"
        for (t in listOf(hdfc, sbi)) assertFalse(t, Readers.refused(t))
        assertEquals(-75_000L, (Readers.read("alerts@sbi.co.in", "Debit alert", sbi) as Readers.BankTxn).amountMinor)
        val e = Email("m9", "alerts@hdfcbank.bank.in", "HDFC Bank", "Alert", 1_794_000_000_000L, hdfc, false, "candidate", null, null)
        assertEquals("txn", Verify.toReading(Extracted("transaction", direction = "out", amount = "500.00", last4 = "1234", institution = "HDFC Bank"), e, "cloud")?.kind)
    }
}
