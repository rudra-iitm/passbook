package app.passbook.ai

import app.passbook.data.Email
import app.passbook.data.EmailReading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class ReadingRulesTest {
    private fun email(body: String) = Email("m1", "alerts@kaveribank.example", "Kaveri Bank", "Transaction alert", 1_794_000_000_000L, body, false, "candidate", null, null)
    private fun said(amount: String) = Extracted(type = "transaction", direction = "out", amount = amount, last4 = "4821", institution = "Kaveri Bank")

    @Test fun `an amount must be printed whole, not as the front of a longer number`() {
        assertTrue(Verify.amountInText(BigDecimal("100.75"), "Rs.100.75 debited"))
        assertTrue(Verify.amountInText(BigDecimal("100"), "Rs.100.00 debited"))
        assertTrue(Verify.amountInText(BigDecimal("100"), "Rs 100. Thank you"))
        assertTrue(Verify.amountInText(BigDecimal("1100"), "INR 1,100 spent"))
        assertFalse(Verify.amountInText(BigDecimal("100"), "Rs.100.75 debited"))
        assertFalse(Verify.amountInText(BigDecimal("100"), "Rs.1100 debited"))
        assertFalse(Verify.amountInText(BigDecimal("100"), "Rs.1000 debited"))
        assertFalse(Verify.amountInText(BigDecimal("100.75"), "Rs.2.100.75 debited"))
    }

    @Test fun `a model answer that drops the paise is not taken as the amount`() {
        val e = email("Rs.100.75 debited from A/c XX4821 on 14-11-26")
        assertNull(Verify.toReading(said("100"), e, "cloud"))
        assertEquals(-10075L, Verify.toReading(said("100.75"), e, "cloud")?.amountMinor)
    }

    @Test fun `an email the cloud could not read is not sent to it on every sync`() {
        val byRules = EmailReading("m1", "rules", "txn")
        assertTrue(Pipeline.cloudDue(byRules))                                  // never tried by the cloud
        assertFalse(Pipeline.cloudDue(byRules.copy(agreesWithRules = false)))  // tried; its answer was unusable
        assertTrue(Pipeline.cloudDue(EmailReading("m1", "device", "txn", agreesWithRules = false)))
        assertFalse(Pipeline.cloudDue(EmailReading("m1", "cloud", "none")))
    }

    @Test fun `the received time is given to the model in Indian time`() {
        // 2026-11-13 20:00 UTC is 01:30 on the 14th in India.
        val ms = java.time.Instant.parse("2026-11-13T20:00:00Z").toEpochMilli()
        assertEquals("2026-11-14T01:30 IST", receivedText(ms))
        assertNotNull(receivedText(0))
    }

    @Test fun `settling never moves a model's time, which the transaction's id is made from`() {
        val upi = Email("m2", "alerts@hdfcbank.bank.in", "HDFC Bank", "Alert", 1_794_000_000_000L, "Rs.2500.00 is debited from your account ending 4321 towards VPA ******9@okbank (MEERA K) on 10-11-26. UPI transaction reference no.: 630177419824.", false, "candidate", null, null)
        val said = Extracted("transaction", direction = "in", amount = "2500.00", last4 = "4321", institution = "HDFC Bank", date = "2026-11-10", time = "14:05", payee = "Meera K", payeeRaw = "MEERA K", category = "Other income")
        val cloud = Verify.toReading(said, upi, "cloud")!!
        val settled = Verify.settle(cloud, Verify.fromRules(upi), upi)
        assertEquals(cloud.atMs, settled.atMs)
        assertEquals("2026-11-10", settled.day); assertEquals(-250_000L, settled.amountMinor); assertEquals("Meera K", settled.payee)
        assertNull(settled.category)                              // "Other income" does not fit money going out
    }

    @Test fun `the general reader settles which way and how much, never the account`() {
        // SBI's wording is known only to the cautious general reader, whose account pattern reads "Debit Card ending 4821" as an account.
        val sbi = Email("m3", "alerts@sbi.co.in", "SBI", "Alert", 1_794_000_000_000L, "Dear Customer, Rs.1,250.00 spent on your SBI Debit Card ending 4821 at AMAZON on 14/11/26. Not you? Call 1800 1234", false, "candidate", null, null)
        val rules = Verify.fromRules(sbi)!!
        assertEquals("bank", rules.accountKind)
        val said = Extracted("transaction", direction = "in", amount = "1250.00", last4 = "4821", accountKind = "card", institution = "State Bank of India", date = "2026-11-14", payee = "Amazon", payeeRaw = "AMAZON", category = "Shopping")
        val cloud = Verify.toReading(said, sbi, "cloud")!!
        val settled = Verify.settle(cloud, rules, sbi)
        assertEquals(-125_000L, settled.amountMinor)              // "spent": money out, whatever the model said
        assertEquals("card", settled.accountKind); assertEquals("4821", settled.last4); assertEquals(cloud.day, settled.day); assertEquals(cloud.atMs, settled.atMs)
    }
}
