package app.passbook.gmail

import app.passbook.ai.Extracted
import app.passbook.ai.Verify
import app.passbook.data.Email
import org.junit.Assert.assertEquals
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
}
