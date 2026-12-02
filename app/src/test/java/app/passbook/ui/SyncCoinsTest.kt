package app.passbook.ui

import app.passbook.ui.SyncCoins.Coins
import app.passbook.ui.SyncCoins.Mode
import app.passbook.ui.workflow.Mark
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncCoinsTest {
    // ---- 1. Truthful progress ----

    @Test fun theLitCoinsFollowTheWorkDoneAcrossAllFourParts() {
        assertEquals(12, SyncCoins.COINS); assertEquals(3, SyncCoins.PER_STAGE)
        assertEquals(0, SyncCoins.running(0, 0f).lit)
        assertEquals(1, SyncCoins.running(0, 7f / 12).lit)          // fetched 7 of 12: a quarter of the run is fetching, 1.75 coins
        assertEquals(3, SyncCoins.running(0, 1f).lit)               // fetching done
        assertEquals(4, SyncCoins.running(1, 6f / 12).lit)          // read 6 of 12: 3 + 1.5
        assertEquals(6, SyncCoins.running(2, 0f).lit)
        assertEquals(8, SyncCoins.running(2, 2f / 3).lit)           // statement parts: 2 of 3, exactly 8 even with float error
        assertEquals(12, SyncCoins.running(3, 1f).lit)
    }

    @Test fun aCountedPartShowsHowFarTheNextCoinHasGotAndNeverPulses() {
        val c = SyncCoins.running(1, 0.5f)
        assertNull(c.pulse); assertNull(c.failed)
        assertEquals(0.5f, c.partial, 1e-4f)
        assertEquals(0f, SyncCoins.running(0, 1f / 3).partial, 1e-3f)   // exactly one coin: nothing toward the next
    }

    @Test fun aPartWithNoKnownAmountLightsNothingNewAndPulsesTheNextCoinOnly() {
        assertEquals(Coins(lit = 3, pulse = 3), SyncCoins.running(1, null))
        assertEquals(Coins(lit = 9, pulse = 9), SyncCoins.running(3, null))
        // Distinguishable from a counted part at the same place.
        assertNull(SyncCoins.running(1, 0f).pulse)
    }

    @Test fun progressNeverMovesBackwardsWithinARun() {
        // Statements reached 7 coins, then the run went back to reading emails with nothing counted yet.
        val before = SyncCoins.running(2, 0.4f)
        assertEquals(7, before.lit)
        val after = SyncCoins.running(1, null, floor = before.lit)
        assertEquals(7, after.lit); assertEquals(7, after.pulse)
        assertEquals(7, SyncCoins.running(0, 0.1f, floor = 7).lit)
        assertEquals(12, SyncCoins.running(3, null, floor = 12).lit)
        assertNull(SyncCoins.running(3, null, floor = 12).pulse)    // nothing left to pulse
        // A floor beyond what is earned moves partial off: it describes a coin that is already lit.
        assertEquals(0f, SyncCoins.running(1, 0.5f, floor = 7).partial, 0f)
    }

    @Test fun outOfRangeInputsAreClamped() {
        assertEquals(12, SyncCoins.running(9, 3f).lit)
        assertEquals(0, SyncCoins.running(-2, -1f).lit)
    }

    // ---- 6. Failure ----

    @Test fun aStoppedRunKeepsWhatItLitAndMarksTheCoinItWasOn() {
        val c = SyncCoins.stopped(stage = 1, litSoFar = 4)
        assertEquals(4, c.lit); assertEquals(4, c.failed); assertNull(c.pulse)
    }

    @Test fun theFailedCoinAlwaysLiesInsideTheStoppedPart() {
        assertEquals(Coins(lit = 0, failed = 0), SyncCoins.stopped(0, 0))
        assertEquals(Coins(lit = 2, failed = 2), SyncCoins.stopped(0, 3))      // fetching finished its coins but failed: its last coin
        assertEquals(Coins(lit = 3, failed = 3), SyncCoins.stopped(1, 3))
        assertEquals(Coins(lit = 3, failed = 6), SyncCoins.stopped(2, 3))      // seen at statements with fewer lit: earlier coins stay, the gap stays dark
        assertEquals(Coins(lit = 11, failed = 11), SyncCoins.stopped(3, 12))
    }

    @Test fun theReasonFollowsTheHerosOrder() {
        assertEquals("Google asks you to approve access again", SyncCoins.stopReason(true, "No internet connection.", "x"))
        assertEquals("No internet connection", SyncCoins.stopReason(false, "No internet connection.", "x"))
        assertEquals("The sync stopped unexpectedly", SyncCoins.stopReason(false, null, "The sync stopped unexpectedly."))
        assertEquals("The last sync failed", SyncCoins.stopReason(false, null, ""))
        assertNull(SyncCoins.stopReason(false, null, null))
    }

    @Test fun theCaptionNamesThePartWhereItStopped() {
        assertEquals("Stopped while reading emails · The sync stopped unexpectedly", SyncCoins.stoppedCaption(1, "The sync stopped unexpectedly"))
        assertEquals("Stopped while fetching emails", SyncCoins.stoppedCaption(0, null))
        assertEquals("Stopped while reading statements", SyncCoins.stoppedCaption(2, " "))
        assertEquals("Stopped while updating the ledger", SyncCoins.stoppedCaption(3, null))
        // A run the page did not watch stopped where Google is talked to.
        assertEquals(0, SyncCoins.stopStage(null)); assertEquals(2, SyncCoins.stopStage(2)); assertEquals(3, SyncCoins.stopStage(8))
    }

    // ---- 2. Banks on the coins ----

    @Test fun banksLandInTheOrderFoundLargestSendersFirst() {
        val first = SyncCoins.banks(emptyList(), listOf("Sahyadri Bank" to 40, "Kaveri Bank" to 90, "Groww" to 12))
        assertEquals(listOf("Kaveri Bank", "Sahyadri Bank", "Groww"), first)
        // A bank found later goes after the ones already on the row, even when it is larger.
        val later = SyncCoins.banks(first, listOf("Kaveri Bank" to 95, "HDFC Bank" to 500, "Sahyadri Bank" to 41, "Groww" to 12, "Axis Bank" to 3))
        assertEquals(listOf("Kaveri Bank", "Sahyadri Bank", "Groww", "HDFC Bank", "Axis Bank"), later)
    }

    @Test fun noMoreBanksThanCoinsAndNoBlanksOrRepeats() {
        val many = (1..20).map { "Bank $it" to it }
        val row = SyncCoins.banks(emptyList(), many + ("" to 99) + ("Bank 20" to 1))
        assertEquals(12, row.size); assertEquals("Bank 20", row.first()); assertEquals(row.distinct(), row)
        assertTrue("" !in row)
    }

    @Test fun sampleAccountsNameTheirBank() {
        assertEquals("Kaveri Bank", SyncCoins.bankOfAccount("Kaveri Bank Savings"))
        assertEquals("Sahyadri Bank", SyncCoins.bankOfAccount("Sahyadri Bank Salary"))
        assertEquals("Malabar", SyncCoins.bankOfAccount("Malabar Card"))
        assertEquals("Groww", SyncCoins.bankOfAccount("Groww"))
    }

    @Test fun theRowIsSpokenAsOneSentenceOrTwo() {
        val banks = listOf("Kaveri Bank", "Sahyadri Bank", "Malabar")
        assertEquals("Reading mail from Kaveri Bank, Sahyadri Bank and 1 more. 6 of 12 emails read.", SyncCoins.spoken(Mode.Running, 1, banks, 6, 12))
        assertEquals("Fetching mail from Kaveri Bank and Sahyadri Bank. 7 of 12 new emails fetched.", SyncCoins.spoken(Mode.Running, 0, banks.take(2), 7, 12))
        assertEquals("Fetching mail.", SyncCoins.spoken(Mode.Running, 0, emptyList(), null, null))
        assertEquals("Reading statements from Kaveri Bank. 2 of 3 statements done.", SyncCoins.spoken(Mode.Running, 2, banks.take(1), 2, 3))
        assertEquals("Updating the ledger.", SyncCoins.spoken(Mode.Running, 3, banks, null, null))
        assertEquals("Up to date. Mail from Kaveri Bank, Sahyadri Bank and 1 more.", SyncCoins.spoken(Mode.Idle, null, banks, null, null, upToDate = true))
        assertEquals("Not syncing.", SyncCoins.spoken(Mode.Idle, null, emptyList(), null, null))
        assertEquals("Gmail is not connected.", SyncCoins.spoken(Mode.Off, null, banks, null, null))
        assertEquals("Stopped while reading emails.", SyncCoins.spoken(Mode.Stopped, 1, banks, 4, 12))
    }

    // ---- 3. The count when a run finishes ----

    @Test fun theCountStartsFromWhatWasShownWhileTheRunWent() {
        assertEquals(120, SyncCoins.countFrom(shownBefore = 120, now = 125, addedByRun = 5))
        assertEquals(130, SyncCoins.countFrom(shownBefore = 130, now = 125, addedByRun = 0))   // fewer after a rebuild: counts down
        // The page already showed the new figure (opened mid-run): no count, rather than a jump back and a climb.
        assertEquals(125, SyncCoins.countFrom(shownBefore = 125, now = 125, addedByRun = 5))
        // Nothing was shown (a dash): count over what the run says it added.
        assertEquals(120, SyncCoins.countFrom(shownBefore = null, now = 125, addedByRun = 5))
        assertEquals(125, SyncCoins.countFrom(shownBefore = null, now = 125, addedByRun = 0))
        assertEquals(0, SyncCoins.countFrom(shownBefore = null, now = 3, addedByRun = 9))
    }

    @Test fun theCountUpIsEasedAndEndsExactly() {
        assertEquals(120, SyncCoins.countAt(120, 220, 0f, still = false))
        assertEquals(220, SyncCoins.countAt(120, 220, 1f, still = false))
        assertEquals(0.875f, SyncCoins.ease(0.5f), 1e-6f)
        assertEquals(208, SyncCoins.countAt(120, 220, 0.5f, still = false))     // eased: well past halfway at half time
        assertTrue(SyncCoins.countAt(120, 220, 0.25f, still = false) in 121..219)
        assertEquals(131, SyncCoins.countAt(140, 130, 0.5f, still = false))     // counting down eases the same way
        assertEquals(130, SyncCoins.countAt(140, 130, 1f, still = false))
    }

    @Test fun withAnimationsOffTheCountJumpsToTheNewFigure() {
        assertEquals(220, SyncCoins.countAt(120, 220, 0f, still = true))
        assertEquals(220, SyncCoins.countAt(120, 220, 0.3f, still = true))
    }

    // ---- One piece of work that is not a sync (a download, a backup) ----

    @Test fun aCountedPieceOfWorkLightsTheRowAsItIsDone() {
        assertEquals(Coins(0), SyncCoins.ofFraction(0f))
        assertEquals(6, SyncCoins.ofFraction(0.5f).lit)
        assertEquals(8, SyncCoins.ofFraction(2f / 3).lit)                // exactly 8 even with float error
        assertEquals(0.5f, SyncCoins.ofFraction(0.125f).partial, 1e-3f)  // 1.5 coins: one lit, the next half way
        assertNull(SyncCoins.ofFraction(0.4f).pulse)
        assertEquals(SyncCoins.full, SyncCoins.ofFraction(1f))
        assertEquals(12, SyncCoins.ofFraction(3f).lit); assertEquals(0, SyncCoins.ofFraction(-1f).lit)
    }

    @Test fun anUncountedPieceOfWorkPulsesTheNextCoinAndNeverGoesBack() {
        assertEquals(Coins(0, pulse = 0), SyncCoins.ofFraction(null))
        assertEquals(Coins(5, pulse = 5), SyncCoins.ofFraction(null, floor = 5))
        assertEquals(5, SyncCoins.ofFraction(0.1f, floor = 5).lit)
        assertEquals(0f, SyncCoins.ofFraction(0.1f, floor = 5).partial, 0f)
        assertEquals(Coins(12), SyncCoins.ofFraction(null, floor = 12))
    }

    @Test fun workThatFailedKeepsWhatItLitAndMarksTheNextCoin() {
        assertEquals(Coins(4, failed = 4), SyncCoins.failedAt(4))
        assertEquals(Coins(11, failed = 11), SyncCoins.failedAt(12))
        assertEquals(Coins(0, failed = 0), SyncCoins.failedAt(-3))
    }

    // ---- The same sync state for Sources and the sync sheet ----

    @Test fun aSyncIsGoingFromTheMomentItIsAskedFor() {
        val idle = app.passbook.sync.SyncStep.Idle
        assertTrue(!SyncCoins.engaged(idle, GmailStatus.Idle, 0, null))
        assertTrue(SyncCoins.engaged(app.passbook.sync.SyncStep.Reading, GmailStatus.Idle, 0, null))
        assertTrue(SyncCoins.engaged(idle, GmailStatus.Connecting, 0, null))
        assertTrue(SyncCoins.engaged(idle, GmailStatus.Idle, 1, null))
        assertTrue(SyncCoins.engaged(idle, GmailStatus.Idle, 0, app.passbook.sync.ActiveSync(fetch = true, again = false)))
        assertTrue(SyncCoins.engaged(idle, GmailStatus.Idle, 0, app.passbook.sync.ActiveSync(fetch = false, again = true, running = true)))
        assertTrue(!SyncCoins.engaged(idle, GmailStatus.Idle, 0, app.passbook.sync.ActiveSync(fetch = false, again = true)))
    }

    @Test fun theModeWeighsGoingThenStoppedThenNotConnected() {
        assertEquals(Mode.Running, SyncCoins.mode(busy = true, stopped = true, connected = false))
        assertEquals(Mode.Stopped, SyncCoins.mode(busy = false, stopped = true, connected = false))
        assertEquals(Mode.Off, SyncCoins.mode(busy = false, stopped = false, connected = false))
        assertEquals(Mode.Idle, SyncCoins.mode(busy = false, stopped = false, connected = true))
    }

    @Test fun theRowForEachMode() {
        assertEquals(SyncCoins.running(1, 0.5f, 2), SyncCoins.of(Mode.Running, 1, 0.5f, 2, 0, 0, false))
        assertEquals(SyncCoins.stopped(1, 4), SyncCoins.of(Mode.Stopped, null, null, 0, 1, 4, false))
        assertEquals(Coins(0), SyncCoins.of(Mode.Off, null, null, 0, 0, 0, true))
        assertEquals(Coins(0), SyncCoins.of(Mode.Idle, null, null, 0, 0, 0, false))
        assertEquals(SyncCoins.full, SyncCoins.of(Mode.Idle, null, null, 0, 0, 0, true))
    }

    @Test fun theMiddleCoinCarriesTheMarkOfThePartGoing() {
        assertEquals(Mark.Gmail, SyncCoins.mark(null, false)); assertEquals(Mark.Gmail, SyncCoins.mark(0, false)); assertEquals(Mark.Gmail, SyncCoins.mark(1, false))
        assertEquals(Mark.Files, SyncCoins.mark(2, false)); assertEquals(Mark.Gemini, SyncCoins.mark(2, true)); assertEquals(Mark.Book, SyncCoins.mark(3, false))
    }

    @Test fun theBadgeIsATickOnlyWhenIdleAndUpToDate() {
        val up = SourcesHero.State(SourcesHero.UP_TO_DATE, "", null, SourcesHero.Tone.Calm)
        val needs = SourcesHero.State(SourcesHero.NEEDS_YOU, "", null, SourcesHero.Tone.Attention)
        val stale = SourcesHero.State(SourcesHero.NOT_CURRENT, "", null, SourcesHero.Tone.Calm)
        assertEquals(ArcBadge.Tick, SyncCoins.badge(Mode.Idle, up))
        assertEquals(ArcBadge.Attention, SyncCoins.badge(Mode.Idle, needs))
        assertEquals(ArcBadge.None, SyncCoins.badge(Mode.Idle, stale))
        assertEquals(ArcBadge.None, SyncCoins.badge(Mode.Running, up))
        assertEquals(ArcBadge.None, SyncCoins.badge(Mode.Stopped, needs))
    }

    @Test fun theStageLineNamesThePartAndWhereItSits() {
        assertEquals("1 of 4 · Fetching", SyncCoins.stageLine(0))
        assertEquals("2 of 4 · Reading", SyncCoins.stageLine(1))
        assertEquals("4 of 4 · Updating the ledger", SyncCoins.stageLine(3))
        assertEquals("4 of 4 · Updating the ledger", SyncCoins.stageLine(9))
        assertEquals("1 of 4 · Fetching", SyncCoins.stageLine(-1))
    }

    // ---- The row catching up with the truth ----

    @Test fun theShownRowFillsTowardTheRealStateInAboutHalfASecondNeverJumping() {
        var shown = 0f; var ms = 0f; var firstCoinAt = -1f; var lastLit = 0
        while (shown < 1f && ms < 5_000f) {
            shown = SyncCoins.shownStep(shown, 1f, 16f); ms += 16f
            val lit = SyncCoins.litAt(shown)
            assertTrue("one coin at a time", lit - lastLit <= 1); lastLit = lit
            if (firstCoinAt < 0 && lit >= 1) firstCoinAt = ms
        }
        assertEquals(1f, shown, 0f)
        assertTrue("caught up in $ms ms", ms in 400f..800f)
        assertTrue(firstCoinAt in 0f..100f)
    }

    @Test fun theShownRowNeverGoesBackInARunButANewRunStartsFromNothing() {
        // A smaller share of the same coin (the next part re-estimated) holds; fewer whole coins is a new run.
        assertEquals(0.53f, SyncCoins.shownStep(0.53f, 0.51f, 16f), 0f)
        assertEquals(0f, SyncCoins.shownStep(1f, 0f, 16f), 0f)
        // Animations off: the truth at once.
        assertEquals(0.75f, SyncCoins.shownStep(0.1f, 0.75f, 16f, still = true), 0f)
    }

    @Test fun theFractionShownIsTheLitCoinsAndTheNextsShareAndAStopCountsOnlyWhatWasLit() {
        assertEquals(4.5f / 12, SyncCoins.fractionOf(Coins(4, partial = 0.5f)), 1e-6f)
        assertEquals(1f, SyncCoins.fractionOf(SyncCoins.full), 0f)
        assertEquals(4f / 12, SyncCoins.fractionOf(SyncCoins.failedAt(4)), 1e-6f)
        assertEquals(3, SyncCoins.litAt(3f / 12))
    }
}
