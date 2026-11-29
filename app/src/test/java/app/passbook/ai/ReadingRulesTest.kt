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
}
