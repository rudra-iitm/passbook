package app.passbook.ask

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The stages a question goes through, as the page shows them; the only pause the page adds; Search's offer to ask; the opening cards. */
class StepsTest {
    private val f = AskFixture
    private val l = f.ledger()

    private fun stages(events: List<AskEvent>) = events.filterIsInstance<AskEvent.Stage>().map { it.step }

    @Test fun aQuestionTheRulesReadGoesStraightThrough() = runBlocking {
        val e = AskPipeline.run("how much did I spend this month", null, f.today, l, Interpreter(emptyList())).toList()
        val s = stages(e)
        assertEquals(listOf(StepKind.Read, StepKind.Read, StepKind.Run, StepKind.Run, StepKind.Check), s.map { it.kind })
        assertEquals("On this phone", s[1].detail); assertFalse(s[1].live)
        assertTrue("no names, no matching", s.none { it.kind == StepKind.Match })
        assertEquals(AskPipeline.runTitle(l.rows.size), s.last { it.kind == StepKind.Run }.title)
        val done = e.last() as AskEvent.Finished
        assertEquals(Source.Rules, done.source)
        assertTrue(done.blocks.first() is Block.Headline)
    }

    @Test fun namesMatchedOnThePhoneAreShown() = runBlocking {
        val s = stages(AskPipeline.run("how much did I spend at lotus this year", null, f.today, l, Interpreter(emptyList())).toList())
        val m = s.single { it.kind == StepKind.Match }
        assertEquals("lotus → Lotus Pharmacy", m.detail)
        assertEquals(listOf(StepKind.Read, StepKind.Read, StepKind.Match, StepKind.Run, StepKind.Run, StepKind.Check), s.map { it.kind })
    }

    @Test fun aTagNamedExactlyIsSaidOnce() = runBlocking {
        val s = stages(AskPipeline.run("how much on hill trip this year", null, f.today, l, Interpreter(emptyList())).toList())
        assertEquals("tag Hill trip", s.single { it.kind == StepKind.Match }.detail)
    }

    @Test fun aTitleMatchedIsShownWithHowManyPaymentsCarryIt() = runBlocking {
        val titled = Ledger(f.rows, f.accounts, f.today, f.zone, f.tags, titles = mapOf(f.lunch.id to "Hair oil", f.novPharma.id to "Hair oil"))
        val s = stages(AskPipeline.run("how much on hair oil this year", null, f.today, titled, Interpreter(emptyList())).toList())
        assertEquals("title Hair oil → 2 payments", s.single { it.kind == StepKind.Match }.detail)
        val none = stages(AskPipeline.run("how much did I spend this month", null, f.today, titled, Interpreter(emptyList())).toList())
        assertTrue("nothing named, nothing matched", none.none { it.kind == StepKind.Match })
    }

    @Test fun aModelReadingTheQuestionIsShownLiveAndAdviceSkipsTheRun() = runBlocking {
        val nano = FakeModel(Source.Nano, mutableListOf("""{"v":1,"intent":"total","measure":"spending","period":{"named":"this_month"}}"""))
        val s = stages(AskPipeline.run("zzq qqz kharchi tally", null, f.today, l, Interpreter(listOf(nano))).toList())
        assertEquals(listOf("On this phone", "On-device model", "On-device model"), s.filter { it.kind == StepKind.Read }.map { it.detail })
        assertEquals(listOf(true, true, false), s.filter { it.kind == StepKind.Read }.map { it.live })
        val advice = stages(AskPipeline.run("should I sell my index fund", null, f.today, l, Interpreter(emptyList())).toList())
        assertTrue(advice.none { it.kind == StepKind.Run })
    }

    @Test fun cancellingStopsAtTheModelAndNothingFinishes() = runBlocking {
        val never = CompletableDeferred<String>()
        val nano = FakeModel(Source.Nano, mutableListOf(never))
        val seen = mutableListOf<AskEvent>()
        val job = launch { AskPipeline.run("zzq qqz kharchi tally", null, f.today, l, Interpreter(listOf(nano))).collect { seen += it } }
        withTimeout(2_000) { while (stages(seen).none { it.detail == "On-device model" }) kotlinx.coroutines.yield() }
        job.cancel(); job.join()
        assertTrue(seen.none { it is AskEvent.Finished })
        assertEquals(StepKind.Read, stages(seen).last().kind)
    }

    @Test fun thePageAddsOnlyAShortCappedPause() {
        val p = Pace(reduced = false)
        // Stages arriving together are shown one gap apart; the collector waits, so each next one arrives when the last was shown.
        assertEquals(0L, p.wait(0)); assertEquals(70L, p.wait(0)); assertEquals(60L, p.wait(80))
        assertEquals("a stage that took its own time is not held", 0L, Pace(false).also { it.wait(0) }.wait(500))
        val q = Pace(false); var t = 0L; repeat(20) { t += q.wait(t) }
        assertEquals("never more than the cap over a whole question", Pace.CAP_MS, t)
        assertEquals(0L, Pace(reduced = true).let { r -> (0 until 5).sumOf { r.wait(it.toLong()) } })
    }

    @Test fun searchOffersToAskFromTwoWordsOrAQuestionWord() {
        listOf("lotus pharmacy", "kitna", "how", "rent last month", "what's due").forEach { assertTrue(it, AskEntry.offerAsk(it)) }
        listOf("", "  ", "swiggy", "4821", "rent").forEach { assertFalse(it, AskEntry.offerAsk(it)) }
    }

    @Test fun theOpeningCardsComeFromTheLedgerAndAreAllRead() {
        val ledger = Ledger(f.rows, f.accounts, f.today, f.zone, f.tags, routines = mapOf("Office rides" to setOf(f.ride1.id, f.ride2.id)))
        val known = Rules.Known.of(ledger)
        val cards = Suggest.cards(ledger)
        assertTrue(cards.size in 4..6)
        assertEquals(Suggest.Kind.Category, cards.first().kind)
        assertTrue(cards.any { it.kind == Suggest.Kind.Routine && "Office rides" in it.question })
        // The tag used most gets a card of its own.
        assertTrue(cards.toString(), cards.any { it.kind == Suggest.Kind.Tag && "Hill trip" in it.question })
        cards.forEach { assertTrue(it.question, Rules.parse(it.question, f.today, known) is Rules.Understood) }
    }

    @Test fun thePrivacyLineFollowsTheSwitches() {
        assertTrue(AskPrivacy.line(cloudOn = false, onDevice = false).endsWith("Nothing leaves it."))
        assertTrue(AskPrivacy.line(cloudOn = true, onDevice = true).contains("words only"))
    }
}
