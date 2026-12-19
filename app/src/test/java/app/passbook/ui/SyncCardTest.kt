package app.passbook.ui

import app.passbook.ui.workflow.Mark
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the sync card says and shows ([syncCardOf]): at rest, each part of a run, a finished run, and a stopped one. */
class SyncCardTest {
    private fun hero(stage: Int? = null, fraction: Float? = null, caption: String = "Checked 1:01 am", title: String = SourcesHero.UP_TO_DATE,
                     tone: SourcesHero.Tone = SourcesHero.Tone.Calm) = SourcesHero.State(title, caption, if (stage == null) SourcesHero.Action.SyncNow else null, tone, stage, fraction)
    private fun of(h: SourcesHero.State, counted: Pair<Int, Int>? = null, finished: Boolean = false, added: Int? = null, stoppedAt: Int? = null) =
        syncCardOf(h, h.caption, h.tone == SourcesHero.Tone.Attention, h.action?.label, counted, finished, added, stoppedAt)

    @Test fun atRestItSaysTheStateWithItsActionAndATickWhenUpToDate() {
        assertEquals(SyncCard(SourcesHero.UP_TO_DATE, "Checked 1:01 am", Mark.Gmail, SyncCard.Badge.Tick, "Sync now"), of(hero()))
        val needs = of(hero(title = SourcesHero.NEEDS_YOU, caption = "Google asks you to approve access again", tone = SourcesHero.Tone.Attention))
        assertEquals(SyncCard.Badge.Attention, needs.badge); assertTrue(needs.attention)
        assertEquals(SyncCard.Badge.None, of(hero(title = SourcesHero.NOT_CURRENT)).badge)
    }

    @Test fun askingGoogleIsConnectingAndItsPartIsNotCounted() {
        val s = of(hero(0, caption = "Asking Google for read-only access"))
        assertEquals("Connecting", s.title); assertEquals(0, s.stage); assertNull(s.fraction); assertNull(s.action)
    }

    @Test fun eachPartIsNamedAndFilledAsFarAsItIsCounted() {
        val f = of(hero(0, 7 / 12f, "Fetched 7 of 12 new emails"), counted = 7 to 12)
        assertEquals("Fetching", f.title); assertEquals(7 / 12f, f.fraction!!, 0f); assertEquals(Mark.Gmail, f.mark)
        // Counted but not given as a fraction: the count fills the part.
        assertEquals(0.5f, of(hero(1, caption = "Reading 7 of 12 emails"), counted = 6 to 12).fraction!!, 0f)
        val ledger = of(hero(3, caption = "Matching statements to alerts"))
        assertEquals("Updating the ledger", ledger.title); assertEquals(Mark.Book, ledger.mark); assertNull(ledger.fraction)
    }

    @Test fun aFinishedRunSaysWhatItAddedWithATick() {
        assertEquals("5 new transactions", of(hero(), finished = true, added = 5).title)
        assertEquals("1 new transaction", of(hero(), finished = true, added = 1).title)
        assertEquals("Nothing new", of(hero(), finished = true, added = 0).title)
        val done = of(hero(), finished = true, added = null)
        assertEquals("Nothing new", done.title); assertTrue(done.finished); assertEquals(SyncCard.Badge.Tick, done.badge); assertNull(done.action)
    }

    @Test fun aStoppedRunKeepsWhereItStopped() {
        val s = of(hero(title = SourcesHero.NEEDS_YOU, caption = "Stopped while reading emails", tone = SourcesHero.Tone.Attention), stoppedAt = 1)
        assertEquals(1, s.stoppedAt); assertNull(s.stage); assertEquals(SyncCard.Badge.Attention, s.badge)
    }

    @Test fun theBanksAreNamedShortly() {
        val banks = listOf("Kaveri Bank", "Sahyadri Bank")
        assertEquals("Kaveri, Sahyadri", bankLine(banks))
        assertEquals("Kaveri, Sahyadri +2", bankLine(banks + listOf("Narmada Bank", "Vaigai Bank")))
        assertEquals(null, bankLine(emptyList()))
    }
}
