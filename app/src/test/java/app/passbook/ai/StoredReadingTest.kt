package app.passbook.ai

import app.passbook.data.Email
import app.passbook.data.EmailReading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** A stored reading is source data: it is kept exactly as its reader gave it, whatever the exact rules made of the same email. */
class StoredReadingTest {
    private val upi = Email("m2", "alerts@hdfcbank.bank.in", "HDFC Bank", "Alert", 1_794_000_000_000L,
        "Rs.2500.00 is debited from your account ending 4321 towards VPA ******9@okbank (MEERA K) on 10-11-26. UPI transaction reference no.: 630177419824.", false, "candidate", null, null)

    @Test fun `a cloud reading the rules disagree with is stored as the cloud gave it`() {
        // The cloud read the debit as money in, with a time of its own. Only the mark that it disagreed is added.
        val said = Extracted("transaction", direction = "in", amount = "2500.00", last4 = "4321", institution = "HDFC Bank", date = "2026-11-10", time = "14:05", payee = "Meera K", payeeRaw = "MEERA K", category = "Other income")
        val cloud = Verify.toReading(said, upi, "cloud")!!
        val kept = Pipeline.stored(cloud, Verify.fromRules(upi), cloudUnusable = false)
        assertEquals(cloud.copy(agreesWithRules = false), kept)
        assertEquals(250_000L, kept.amountMinor); assertEquals("Other income", kept.category); assertEquals(cloud.atMs, kept.atMs)
    }

    @Test fun `a rules reading is stored untouched, marked only when the cloud was asked and gave nothing usable`() {
        val rules = Verify.fromRules(upi)!!
        assertEquals(rules, Pipeline.stored(rules, rules, cloudUnusable = false))
        assertFalse(Pipeline.stored(rules, rules, cloudUnusable = true).agreesWithRules!!)
        assertEquals(rules.copy(agreesWithRules = false), Pipeline.stored(rules, rules, cloudUnusable = true))
    }

    @Test fun `an earlier mark of agreement is not recomputed`() {
        val device = EmailReading("m2", "device", "txn", "HDFC Bank", "bank", "4321", -250_000L, "2026-11-10", agreesWithRules = true)
        assertEquals(device, Pipeline.stored(device, null, cloudUnusable = false))
    }
}
