package app.passbook.ask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A question can name what payments were for, in the owner's own titles; the words are matched on the phone. Invented names only. */
class TitleAskTest {
    private val f = AskFixture
    private val titles = mapOf(f.lunch.id to "Hair oil", f.novPharma.id to "Hair oil", f.ride1.id to "Cab")
    private val ledger = Ledger(f.rows, f.accounts, f.today, f.zone, f.tags, titles = titles)

    @Test fun aTitleInTheQuestionNarrowsToThePaymentsTitledSo() {
        val q = (Rules.parse("how much on hair oil this month", f.today, Rules.Known.of(ledger)) as Rules.Understood).query
        assertEquals("Hair oil", q.filters.text)
        val a = (Executor.run(q, ledger) as Outcome.Answered).answer
        assertEquals(150_00L + 999_00L, (a.figure as Figure.Money).minor)
        assertEquals(setOf(f.lunch.id, f.novPharma.id), a.rows.map { it.id }.toSet())
    }

    @Test fun aModelsTitlePlaceholderComesBackAsSearchWords() = kotlinx.coroutines.test.runTest {
        val cloud = FakeModel(Source.Cloud, mutableListOf("""{"v":1,"intent":"total","measure":"spending","period":{"named":"all"},"filters":{"payee":"TITLE_1"}}"""))
        val r = Interpreter(listOf(cloud)).interpret("did the cab cost me a lot, honestly", null, f.today, Rules.Known.of(ledger))
        val q = (r as Interpreter.Read).query
        assertEquals("Cab", q.filters.text); assertTrue(q.filters.payees.isEmpty())
        cloud.prompts.forEach { assertTrue(it, !it.contains("cab", ignoreCase = true) || it.contains("Swift Cabs").not()) }
        assertTrue(cloud.prompts.first().contains("TITLE_1"))
    }
}
