package app.passbook.gmail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

/** Wording is real; names, numbers and amounts are made up. */
class ReadersTest {
    @Test fun axisDebit() {
        val r = Readers.read("alerts@axis.bank.in", "INR 120.00 was debited from your A/c no. XX1234.",
            "13-11-2026\nDear Asha Rao,\nHere's the summary of your transaction:\nAmount Debited: INR 120.00\nAccount Number: XX1234\nDate & Time: 13-11-26, 20:48:05 IST\nTransaction Info: UPI/P2M/630177419822/CAFE AROMA\nIf this transaction was not initiated by you: To block UPI") as Readers.BankTxn
        assertEquals(-12000L, r.amountMinor); assertEquals("1234", r.last4); assertEquals("Cafe Aroma", r.payee)
        assertEquals("630177419822", r.reference); assertEquals("UPI", r.mode); assertEquals(LocalDate.of(2026, 11, 13), r.day)
        assertTrue(r.source.startsWith("Amount Debited")); assertTrue(r.source.endsWith("CAFE AROMA"))
    }

    @Test fun axisCredit() {
        val r = Readers.read("alerts@axis.bank.in", "", "Amount Credited: INR 1,500.50 Account Number: XX1234 Date & Time: 02-11-26, 09:01:00 IST Transaction Info: UPI/P2A/630177419823/MEERA K/SBIN/UPI Feel free to connect") as Readers.BankTxn
        assertEquals(150050L, r.amountMinor); assertEquals("Meera K", r.payee)
    }

    @Test fun axisCard() {
        val r = Readers.read("alerts@axis.bank.in", "", "Transaction Amount: INR 4200 Merchant Name: TRAVELCO Axis Bank Credit Card No. XX9876 Date & Time: 05-11-2026, 10:00:00 IST Available Limit*: INR 50000") as Readers.BankTxn
        assertEquals(-420000L, r.amountMinor); assertEquals("card", r.accountKind); assertEquals("Travelco", r.payee); assertEquals("9876", r.last4)
    }

    @Test fun axisNeftNotice() {
        val r = Readers.read("alerts@axis.bank.in", "", "We wish to inform you that your A/c no. XX1234 has been credited with INR 85000.00 on 01-11-2026 at 10:30:00 IST by NEFT/HDFCH26305123456/ACME. To check your available balance") as Readers.BankTxn
        assertEquals(8500000L, r.amountMinor); assertEquals("NEFT", r.mode); assertEquals("Acme", r.payee)
    }

    @Test fun hdfcUpiOutAndIn() {
        val out = Readers.read("alerts@hdfcbank.bank.in", "", "Rs.2500.00 is debited from your account ending 4321 towards VPA ******9@okbank (MEERA K) on 10-11-26. UPI transaction reference no.: 630177419824. If you did not") as Readers.BankTxn
        assertEquals(-250000L, out.amountMinor); assertEquals("Meera K", out.payee); assertNull(out.at)
        val inn = Readers.read("alerts@hdfcbank.bank.in", "", "Rs.900.00 has been successfully credited to your HDFC Bank account ending in 4321. Transaction Details: a. Date: 11-11-26 b. Sender: ASHA RAO (VPA: ***a@okbank) c. UPI Reference No.: 630177419825 Need Help?") as Readers.BankTxn
        assertEquals(90000L, inn.amountMinor); assertEquals("630177419825", inn.reference)
    }

    @Test fun hdfcMandateAndBalance() {
        val m = Readers.read("alerts@hdfcbank.bank.in", "", "Rs.10000.00 has been debited from HDFC Bank Account Number XXXXXXXXXX4321 towards Clearing Corp Ltd/1234567890 with UMRN HDFC0000000012345678 on 05-Nov-2026. Assuring") as Readers.BankTxn
        assertEquals(-1000000L, m.amountMinor); assertEquals("Clearing Corp Ltd", m.payee); assertEquals("MANDATE", m.mode)
        val b = Readers.read("alerts@hdfcbank.bank.in", "", "The available balance in your account ending XX4321 is Rs. INR 1,23,456.78 as of 12-NOV-26. The balance") as Readers.Balance
        assertEquals(12345678L, b.balanceMinor); assertEquals(LocalDate.of(2026, 11, 12), b.day)
    }

    @Test fun growwSip() {
        val f = Readers.read("noreply@groww.in", "SIP: Units allocated", "SCHEME NAME Index Fund B Direct Growth SIP AMOUNT ₹5,000.00 UNITS ALLOCATED 39.984 NAV 125.0500 ORDER ID GME123ABC VIEW ORDER") as Readers.FundBuy
        assertEquals(500000L, f.amountMinor); assertEquals("Index Fund B Direct Growth", f.scheme); assertEquals("39.984", f.units.toPlainString())
    }

    @Test fun promotionsAreNotRead() {
        assertNull(Readers.read("alerts@axis.bank.in", "AutoPay: ACTIVATED", "Your AutoPay of INR 1,999 has been activated."))
    }

    /**
     * Coverage against the real mailbox, when a private export is present (never committed).
     * Prints counts only. Format: records separated by \u001e, fields by \u001f (sender, subject, kind, body).
     */
    @Test fun coverageOnPrivateExport() {
        val f = File("../build/private/emails.export"); if (!f.exists()) return
        val rows = f.readText().split('\u001e').filter { it.isNotBlank() }.map { it.split('\u001f') }
        val bySender = rows.groupBy { it[0] }
        for ((sender, list) in bySender) {
            val read = list.count { Readers.read(it[0], it[1], it[3]) != null }
            val missedCandidates = list.filter { it[2] == "candidate" && Readers.read(it[0], it[1], it[3]) == null }
            println("COVERAGE $sender: ${list.size} emails, $read read, ${missedCandidates.size} flagged-but-unread")
            missedCandidates.map { it[1].replace(Regex("\\d"), "9") }.distinct().forEach { println("  UNREAD SUBJECT: $it") }
        }
    }
}

class SenderTrustTest {
    @org.junit.Test fun `only an institution's own domains count as that institution`() {
        org.junit.Assert.assertEquals("Axis Bank", Institutions.of("alerts@axis.bank.in"))
        org.junit.Assert.assertEquals("Axis Bank", Institutions.of("alerts@alerts.axisbankmail.bank.in"))
        org.junit.Assert.assertEquals("HDFC Bank", Institutions.of("alerts@hdfcbank.bank.in"))
        org.junit.Assert.assertEquals("HDFC Bank", Institutions.of("info@mailers.hdfcbank.net"))
        org.junit.Assert.assertEquals("ICICI Bank", Institutions.of("credit_cards@icici.bank.in"))
        org.junit.Assert.assertEquals("Bank of Baroda", Institutions.of("noreply@bankofbaroda.bank.in"))
        org.junit.Assert.assertEquals("Groww", Institutions.of("noreply@groww.in"))
        org.junit.Assert.assertEquals("Groww", Institutions.of("NoReply@Digest.Groww.in"))
    }

    @org.junit.Test fun `an address that only mentions a bank is nobody`() {
        for (spoof in listOf("hdfcbank@evil.example", "alerts@hdfcbank.evil.example", "alerts@hdfcbank.com.evil.example", "alerts@nothdfcbank.com", "alerts@axisbank.co",
            "x@groww.in.evil.example", "alerts@groww.bank.in", "a@b@axis.bank.in", "axis.bank.in", "")) {
            org.junit.Assert.assertNull(spoof, Institutions.of(spoof))
        }
    }

    @org.junit.Test fun `mail from an unknown sender is never read as a transaction`() {
        val body = "Amount Debited: INR 500.00 Account Number: XX1234 Date & Time: 12-11-26, 10:00:00 IST Transaction Info: UPI/P2A/123456789012/SHOP If this transaction was not done by you"
        org.junit.Assert.assertNotNull(Readers.read("alerts@axis.bank.in", "Debit", body))
        org.junit.Assert.assertNull(Readers.read("axisbank@evil.example", "Debit", body))
    }
}
