package app.passbook.gmail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Canara Bank's own wordings. Every name, number and amount here is invented; only the shape of the sentences is the bank's. */
class CanaraReaderTest {
    private val sender = "canarabank@canarabank.com"
    private val hello = "Dear Customer, Thanking you for banking with Canara Bank. "
    private fun read(subject: String, body: String) = Readers.read(sender, subject, body)

    @Test fun aDebitAlertWithNoPayeeIsADebitWithItsBalance() {
        val r = read("ATM/IMPS/UPI Transaction Alert", hello + "An amount of INR 500.00 has been DEBITED to your account XXX372 on 05/11/2026. Total Avail.bal INR 12,345.67.To report fraud & stop further debit SMS SUSPECT to 9999999999. If not done by you, send an email from your registered e-mail id with the subject line as per ...") as Readers.BankTxn
        assertEquals("Canara Bank", r.institution); assertEquals("bank", r.accountKind); assertEquals("372", r.last4)
        assertEquals(-50_000L, r.amountMinor); assertEquals(LocalDate.of(2026, 11, 5), r.day)
        assertNull(r.payee); assertNull(r.reference); assertEquals("OTHER", r.mode)
        assertEquals(1_234_567L, r.balanceMinor)
    }

    @Test fun theSameShapeCreditedIsACredit() {
        val r = read("ATM/IMPS/UPI Transaction Alert", hello + "An amount of INR 2,000 has been CREDITED to your account XXX372 on 06/11/26. Total Avail.bal INR 14345.67.To report fraud") as Readers.BankTxn
        assertEquals(200_000L, r.amountMinor); assertEquals(LocalDate.of(2026, 11, 6), r.day); assertEquals(1_434_567L, r.balanceMinor); assertEquals("OTHER", r.mode)
    }

    @Test fun aUpiDebitNamesThePayeeAndTheReference() {
        val r = read("UPI Transaction Alert", hello + "An amount of INR 1,000.00 has been DEBITED on 01/12/26 from your account XXX372 to RAVI SO KU with UPI Ref No.:615203948172. Total Available Balance INR 61,327.40.To report fraud & stop further debit transaction, Call : 18001030. If the transaction was not initiated by you, ...") as Readers.BankTxn
        assertEquals(-100_000L, r.amountMinor); assertEquals("372", r.last4); assertEquals(LocalDate.of(2026, 12, 1), r.day)
        assertEquals("Ravi So Ku", r.payee); assertEquals("615203948172", r.reference); assertEquals("UPI", r.mode); assertEquals(6_132_740L, r.balanceMinor)
    }

    @Test fun aUpiCreditNamesWhoSentIt() {
        val r = read("UPI/IMPS/MB Transaction Alert", hello + "An amount of INR 250.00 has been CREDITED on 03/12/26 to your account XXX372 from MEERA K with UPI Ref No.:320434920001. Total Available Balance INR 55,208.25.If you are not expecting this credit or suspect any fraudulent activity, please contact: 18001030 ...") as Readers.BankTxn
        assertEquals(25_000L, r.amountMinor); assertEquals("Meera K", r.payee); assertEquals("320434920001", r.reference); assertEquals("UPI", r.mode); assertEquals(5_520_825L, r.balanceMinor)
    }

    @Test fun anIncomingNeftIsToTheOwnersAccountNotTheSenders() {
        val r = read("Incoming NEFT/RTGS Transaction", "An amount of INR 14,000.00 has been credited to XXX372 on 01/12/2026 towards NEFT by Sender ACME SYSTEMS PVT LTD, IFSC HDFC0004417, Sender A/c XXXX2690, HDFC BANK, MUMBAI SOME HOUSE, UTR HDFCH07720915364, Total Avail. Bal INR 63327.40- Canara Bank") as Readers.BankTxn
        assertEquals("372", r.last4); assertEquals(1_400_000L, r.amountMinor); assertEquals(LocalDate.of(2026, 12, 1), r.day)
        assertEquals("Acme Systems Pvt Ltd", r.payee); assertEquals("HDFCH07720915364", r.reference); assertEquals("NEFT", r.mode); assertEquals(6_332_740L, r.balanceMinor)
    }

    @Test fun anRtgsCreditIsAnRtgs() {
        val r = read("Incoming NEFT/RTGS Transaction", "An amount of INR 2,50,000.00 has been credited to XXX372 on 02/12/2026 towards RTGS by Sender ACME SYSTEMS PVT LTD, IFSC HDFC0004417, Sender A/c XXXX2690, HDFC BANK, MUMBAI, UTR HDFCR52026120200001, Total Avail. Bal INR 3,13,327.40- Canara Bank") as Readers.BankTxn
        assertEquals("RTGS", r.mode); assertEquals(25_000_000L, r.amountMinor); assertEquals(31_332_740L, r.balanceMinor)
    }

    @Test fun theWordAtmDecidesOnlyWhenTheSentenceSaysIt() {
        val r = read("ATM/IMPS/UPI Transaction Alert", hello + "An amount of INR 2,000.00 has been DEBITED to your account XXX372 on 05/11/2026 at ATM. Total Avail.bal INR 10,345.67. Never share your ATM PIN.") as Readers.BankTxn
        assertEquals("ATM", r.mode)
        val plain = read("ATM/IMPS/UPI Transaction Alert", hello + "An amount of INR 500.00 has been DEBITED to your account XXX372 on 05/11/2026. Total Avail.bal INR 12,345.67. Never share your ATM PIN with anyone.") as Readers.BankTxn
        assertEquals("OTHER", plain.mode)
    }

    @Test fun nothingElseFromCanaraIsATransaction() {
        assertNull(read("Loan Disbursement Alert-1", "Dear Customer, Rs. INR 1,09,000.00 has been disbursed in Loan Account No. ending with XXX960 borrowed by you, on 17-JUL-26."))
        assertNull(read("Customer Advisory", "Dear Customer, never share your OTP. An amount debited from your account will never be refunded if you share it."))
        assertNull(read("Customer Satisfaction Survey", "Dear Customer, please rate your experience. INR 100 will not be credited for this survey."))
        assertNull(Readers.read("epassbook@canarabank.com", "Canara e-Passbook eMail OTP", "Your OTP for e-Passbook is 123456. Do not share it."))
        assertNull(read("E- Pass Sheet For Your Account Number: XXXXXXXX9372", "Dear Customer, Thank you for banking with us. Your account Pass sheet is now available through E Mail in password protected PDF format. The password for opening the PDF is your Customer ID . Your ..."))
    }

    @Test fun canarasOwnReaderIsExact() {
        assertTrue(Readers.exact(sender))
    }

    @Test fun theBalanceAnAlertStatesComesWithIt() {
        val b = Readers.alertBalance(sender, "UPI Transaction Alert", hello + "An amount of INR 1,000.00 has been DEBITED on 01/12/26 from your account XXX372 to RAVI SO KU with UPI Ref No.:615203948172. Total Available Balance INR 61,327.40.To report fraud")!!
        assertEquals("Canara Bank", b.institution); assertEquals("372", b.last4); assertEquals(6_132_740L, b.balanceMinor); assertEquals(LocalDate.of(2026, 12, 1), b.day)
        // A bank whose alerts state no balance gives none.
        assertNull(Readers.alertBalance("alerts@hdfcbank.bank.in", "", "Rs.2500.00 is debited from your account ending 4321 towards VPA ******9@okbank (MEERA K) on 10-11-26. UPI transaction reference no.: 630177419824. If you did not"))
    }
}
