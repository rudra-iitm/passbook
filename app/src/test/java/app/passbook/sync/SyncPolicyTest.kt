package app.passbook.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SyncPolicyTest {
    private val fetchWaiting = ActiveSync(fetch = true, again = false)
    private val fetchRunning = ActiveSync(fetch = true, again = false, running = true)
    private val catchUp = ActiveSync(fetch = false, again = false, running = true)
    private val readAgainWaiting = ActiveSync(fetch = false, again = true)

    @Test fun `first sync is queued`() {
        assertEquals(EnqueuePlan(fetch = true, again = false), planEnqueue(fetch = true, again = false, active = emptyList()))
    }

    @Test fun `a second tap on Sync now starts nothing`() {
        assertNull(planEnqueue(fetch = true, again = false, active = listOf(fetchWaiting)))
        assertNull(planEnqueue(fetch = true, again = false, active = listOf(fetchRunning)))
    }

    @Test fun `Sync now takes over from a run that only reads stored emails`() {
        assertEquals(EnqueuePlan(fetch = true, again = false), planEnqueue(fetch = true, again = false, active = listOf(catchUp)))
    }

    @Test fun `Sync now keeps the intent of a read-again request it replaces`() {
        assertEquals(EnqueuePlan(fetch = true, again = true), planEnqueue(fetch = true, again = false, active = listOf(readAgainWaiting)))
    }

    @Test fun `read all again always replaces`() {
        for (active in listOf(emptyList(), listOf(fetchRunning), listOf(catchUp), listOf(readAgainWaiting)))
            assertEquals(EnqueuePlan(fetch = false, again = true), planEnqueue(fetch = false, again = true, active = active))
    }

    @Test fun `a catch-up never disturbs work already held`() {
        assertEquals(EnqueuePlan(fetch = false, again = false), planEnqueue(fetch = false, again = false, active = emptyList()))
        for (held in listOf(fetchWaiting, fetchRunning, catchUp, readAgainWaiting))
            assertNull(planEnqueue(fetch = false, again = false, active = listOf(held)))
    }

    @Test fun `headline names new emails and transactions added`() {
        assertEquals("Found 3 new emails · 2 transactions added", SyncOutcome(at = 1, fetched = true, emailsFound = 40, emailsNew = 3, emailsRead = 3, txnsAdded = 2, txnsTotal = 12).headline())
        assertEquals("Found 1 new email · 1 transaction added", SyncOutcome(at = 1, fetched = true, emailsNew = 1, txnsAdded = 1).headline())
        assertEquals("Found 2 new emails · no new transactions", SyncOutcome(at = 1, fetched = true, emailsNew = 2).headline())
        assertEquals("No new email", SyncOutcome(at = 1, fetched = true, emailsFound = 40).headline())
    }

    @Test fun `headline for a run that only read stored emails`() {
        assertEquals("Read 16 emails · 4 transactions added", SyncOutcome(at = 1, fetched = false, emailsRead = 16, txnsAdded = 4).headline())
        assertEquals("Read 16 emails · 1 transaction removed", SyncOutcome(at = 1, fetched = false, emailsRead = 16, txnsAdded = -1).headline())
        assertEquals("Nothing new to read", SyncOutcome(at = 1, fetched = false).headline())
    }

    @Test fun `a failure is the headline`() {
        val o = SyncOutcome(at = 1, fetched = true, failure = "No internet connection.", failureDetail = "Try again.")
        assertEquals("No internet connection.", o.headline())
        assertEquals(false, o.ok)
    }

    /**
     * Regression: a sync run while sample data was open wrote the readers' versions into the settings the owner's own ledger
     * shares, so their real mail and statements were never read again by an improved reader. Each such mark must sit behind the
     * sample check, as the ledger rules' mark already did.
     */
    @Test fun `a sync on sample data marks no reader as up to date`() {
        val lines = java.io.File("src/main/java/app/passbook/sync/Sync.kt").readLines()
        val marks = lines.filter { it.contains("putInt(\"emailReader\"") || it.contains("putInt(\"statementReader\"") }
        assertEquals(2, marks.size)
        marks.forEach { org.junit.Assert.assertTrue(it.trim(), it.contains("!sample")) }
        org.junit.Assert.assertTrue(lines.any { it.contains("host.demo || !app.passbook.gmail.LedgerRules.copyDue(stored)") })
    }
}
