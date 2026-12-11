package app.passbook.ui

import app.passbook.ai.Pipeline
import app.passbook.sync.SyncOutcome
import app.passbook.sync.SyncPhase
import app.passbook.sync.SyncStep
import app.passbook.ui.SourcesHero.Action
import app.passbook.ui.SourcesHero.Tone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class SourcesHeroTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val now = ZonedDateTime.of(2026, 12, 2, 22, 52, 0, 0, zone).toInstant().toEpochMilli()
    private val min = 60_000L

    private fun hero(
        connected: Boolean = true, busy: Boolean = false, step: SyncStep = SyncStep.Idle, gmail: GmailStatus = GmailStatus.Idle,
        reader: Pipeline.Status = Pipeline.Status.Idle, phase: SyncPhase? = null, approval: Boolean = false, outcome: SyncOutcome? = null,
        locked: Int = 0, lastSync: Long? = now - 2 * min, sample: Boolean = false,
    ) = SourcesHero.of(connected, busy, step, gmail, reader, phase, approval, outcome, locked, lastSync, now, zone, sample)

    /**
     * Sample data has no mail behind it. Regression: beside 125 sample payments the page said "Not connected" and offered "Connect
     * Gmail", a button that in fact leaves sample data; and Settings showed the real ledger's last backup as if it were the sample's.
     */
    @Test fun onSampleDataThePageSaysSoAndOffersToLeaveItNotToConnect() {
        val h = hero(connected = false, lastSync = null, sample = true)
        assertEquals("Sample data", h.title); assertEquals(Action.Leave, h.action); assertEquals(Tone.Calm, h.tone)
        assertEquals("Leave sample data", h.action!!.label)
        assertTrue(h.caption.contains("made up")); assertTrue(h.caption.contains("leave sample data", ignoreCase = true))
        // Off sample data nothing changes.
        assertEquals(Action.Connect, hero(connected = false, lastSync = null).action)
    }

    /** A debug build's pretend run on sample data still shows each of its states (see PretendSources). */
    @Test fun aPretendRunOnSampleDataKeepsItsOwnStates() {
        assertEquals("Up to date", hero(sample = true).title)
        assertEquals("Syncing", hero(connected = false, busy = true, lastSync = null, sample = true).title)
        assertEquals(Action.Approve, hero(approval = true, sample = true).action)
    }

    /** What the owner's own Gmail last reported is not sample data's to show: approval wanted or a failed sync stays off the sample's page. */
    @Test fun theRealLedgersTroublesAreNotShownOverSampleData() {
        assertEquals("Sample data", hero(connected = false, approval = true, lastSync = null, sample = true).title)
        assertEquals("Sample data", hero(connected = false, outcome = SyncOutcome(now - min, true, failure = "No internet connection."), lastSync = null, sample = true).title)
        assertEquals("Sample data", hero(connected = false, gmail = GmailStatus.Failed("Google sign-in could not be reached.", ""), lastSync = null, sample = true).title)
    }

    @Test fun settingsRowsDoNotPassTheRealLedgersStateOffAsTheSamples() {
        assertEquals("Sample data", SampleWords.gmail(connected = false, sample = true))
        assertEquals("Not connected", SampleWords.gmail(connected = false, sample = false)); assertEquals("Connected", SampleWords.gmail(connected = true, sample = false))
        assertEquals("Not for sample data", SampleWords.backup("5 Dec", sample = true))
        assertEquals("5 Dec", SampleWords.backup("5 Dec", sample = false)); assertEquals("Never", SampleWords.backup(null, sample = false))
    }

    @Test fun checkedLatelyIsUpToDateWithWhenItWasAndWhenItIsNext() {
        val h = hero()
        assertEquals("Up to date", h.title)
        assertEquals("Checked 10:50 pm · next in 28 min", h.caption)
        assertEquals(Action.SyncNow, h.action); assertEquals(Tone.Calm, h.tone); assertNull(h.stage)
    }

    @Test fun notConnectedOffersToConnect() {
        val h = hero(connected = false, lastSync = null)
        assertEquals("Not connected", h.title); assertEquals(Action.Connect, h.action)
    }

    @Test fun eachStageOfARunIsNamedWithItsRealProgress() {
        hero(step = SyncStep.Fetching, gmail = GmailStatus.Connecting).let { assertEquals("Syncing", it.title); assertEquals(0, it.stage); assertEquals("Asking Google for read-only access", it.caption); assertNull(it.action) }
        hero(step = SyncStep.Fetching, gmail = GmailStatus.Syncing(7, 12)).let { assertEquals(0, it.stage); assertEquals("Fetched 7 of 12 new emails", it.caption); assertEquals(7f / 12, it.fraction!!, 1e-6f) }
        hero(step = SyncStep.Reading, reader = Pipeline.Status.Working(6, 12, "rules")).let { assertEquals(1, it.stage); assertEquals("Reading 7 of 12 emails", it.caption); assertEquals(0.5f, it.fraction!!, 1e-6f) }
        hero(step = SyncStep.Reading, phase = SyncPhase(SyncPhase.Kind.Parsing, fraction = 0.6f, name = "Sample statement")).let { assertEquals(2, it.stage); assertEquals("Reading Sample statement", it.caption); assertEquals(0.6f, it.fraction!!, 1e-6f) }
        hero(step = SyncStep.Reading, phase = SyncPhase(SyncPhase.Kind.Finding, done = 1, total = 3)).let { assertEquals(2, it.stage); assertEquals("Downloaded 1 of 3 statements", it.caption) }
        hero(step = SyncStep.Updating).let { assertEquals(3, it.stage); assertNull(it.fraction); assertEquals(Tone.Busy, it.tone) }
    }

    @Test fun aPauseInTheCloudReaderIsSaidAfterTheCount() {
        assertEquals("Reading 3 of 9 emails · Waiting for Gemini", hero(step = SyncStep.Reading, reader = Pipeline.Status.Working(2, 9, "Waiting for Gemini")).caption)
    }

    @Test fun aTapNotYetPickedUpIsAlreadySyncing() {
        val h = hero(busy = true)
        assertEquals("Syncing", h.title); assertEquals("Starting", h.caption); assertEquals(0, h.stage)
    }

    @Test fun approvalNeededAsksForIt() {
        val h = hero(approval = true)
        assertEquals("Needs you", h.title); assertEquals(Action.Approve, h.action); assertEquals(Tone.Attention, h.tone)
    }

    @Test fun aFailedSyncSaysWhyAndOffersToTryAgain() {
        val h = hero(outcome = SyncOutcome(now - 5 * min, fetched = true, failure = "No network.", failureDetail = "The phone is offline."))
        assertEquals("Needs you", h.title); assertEquals("The last sync failed: No network", h.caption); assertEquals(Action.Retry, h.action)
    }

    @Test fun aRefusedConnectionOffersToConnectAgain() {
        val h = hero(connected = false, gmail = GmailStatus.Failed("Access was not granted.", "Gmail stays unread until you allow it."), lastSync = null)
        assertEquals("Needs you", h.title); assertEquals("Access was not granted", h.caption); assertEquals(Action.Connect, h.action)
    }

    @Test fun aLockedStatementAsksForItsPassword() {
        assertEquals(Action.Password, hero(locked = 1).action)
        assertEquals("2 statements need their password", hero(locked = 2).caption)
    }

    @Test fun somethingGoingOnWinsOverWhatNeedsYou() {
        assertEquals("Syncing", hero(step = SyncStep.Reading, approval = true, locked = 3).title)
        assertEquals(Action.Approve, hero(approval = true, locked = 3).action)
    }

    @Test fun howLongAgoDecidesBetweenUpToDateNotCurrentAndNeedsYou() {
        assertEquals("Connected", hero(lastSync = null).title)
        hero(lastSync = now - 3 * 60 * min).let { assertEquals("Not current", it.title); assertEquals("Checked 7:52 pm · next due now", it.caption) }
        hero(lastSync = now - 26 * 60 * min).let { assertEquals("Needs you", it.title); assertEquals("Not checked since yesterday, 8:52 pm", it.caption); assertEquals(Action.SyncNow, it.action) }
        assertEquals("Not checked since 29 Nov, 10:52 pm", hero(lastSync = now - 3 * 24 * 60 * min).caption)
    }

    @Test fun theNextCheckIsRoundedUpAndNeverNegative() {
        assertEquals("next in 1 min", SourcesHero.next(now - 29 * min - 30_000, now))
        assertEquals("next due now", SourcesHero.next(now - 31 * min, now))
    }

    @Test fun thePrivacyLineSaysWhatLeavesOnlyWhenSomethingDoes() {
        val none = SourcesHero.privacy(hasKey = false, sendStatements = true)
        assertTrue(none.contains("nothing is sent")); assertFalse(none.contains("Gemini"))
        val alerts = SourcesHero.privacy(hasKey = true, sendStatements = false)
        assertTrue(alerts.contains("Gemini")); assertFalse(alerts.contains("nothing is sent")); assertFalse(alerts.contains("statement"))
        assertTrue(SourcesHero.privacy(hasKey = true, sendStatements = true).contains("whole text of each statement"))
    }

    @Test fun aShortRunsEndFlipsTheStateAtOnceWhileOnlyTheRowsPictureCatchesUp() {
        // Reading 1 of 12 emails: the row is barely started when the run ends.
        val going = hero(busy = true, step = SyncStep.Reading, reader = Pipeline.Status.Working(1, 12, "rules"))
        assertEquals(SourcesHero.SYNCING, going.title); assertNull(going.action)
        val shownWhenItEnded = SyncCoins.fractionOf(SyncCoins.running(going.stage!!, going.fraction))
        // The very next frame after it ends: the words and the button already say it is over...
        val done = hero(busy = false, lastSync = now)
        assertEquals("Up to date", done.title); assertEquals(Action.SyncNow, done.action)
        // ...while the row's full is still being filled in, a frame at a time.
        val next = SyncCoins.shownStep(shownWhenItEnded, SyncCoins.fractionOf(SyncCoins.full), 16f)
        assertTrue(next > shownWhenItEnded && next < 1f)
    }
}
