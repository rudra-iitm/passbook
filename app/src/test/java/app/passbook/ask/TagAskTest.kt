package app.passbook.ask

import app.passbook.data.TagAnalysis
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Questions about one tag get the figures the tag's page shows: this month, by month, its payees, a month on average, how many, and
 * money received. The tag's name is the owner's own and never reaches a model's prompt. Invented names and amounts only.
 */
class TagAskTest {
    private val f = AskFixture
    private val tag = "Office travel"
    // The four rides, a cab and the reimbursement for them carry the tag; so does a payment on the account kept out of spending, and one
    // the ledger does not count: neither may be added up by either.
    private val reimbursed = f.rows.first { it.id == f.novSalary.id }.copy(id = 9_001, amountMinor = 1_200_00, payee = "Northwind Labs", payeeRaw = "Northwind Labs", categoryId = 17, categoryName = "Other income", categoryKind = "income", mode = "NEFT")
    private val rows = f.rows + reimbursed
    private val tags = f.tags + listOf(f.octFood, f.ride1, f.ride2, f.ride3, f.ride4, f.cab, f.sideSpend, f.notCounted, reimbursed).associate { it.id to listOf(tag) }
    private val ledger = Ledger(rows, f.accounts, f.today, f.zone, tags)
    private val page = TagAnalysis.input(rows, tags, tag, f.accounts.filter { !it.countInSpend }.map { it.name to it.masked }.toSet()).rows

    private fun read(q: String) = (Rules.parse(q, f.today, Rules.Known.of(ledger)) as Rules.Understood).query
    private fun ask(q: String) = (Executor.run(read(q), ledger) as Outcome.Answered).answer
    private fun money(a: Answer) = (a.figure as Figure.Money).minor

    @Test fun thisMonthEqualsTheTagPage() {
        val a = ask("how much on office travel this month")
        val p = TagAnalysis.figures(page, TagAnalysis.range(TagAnalysis.Period.ThisMonth, f.today))
        assertEquals(p.spentMinor, money(a)); assertEquals(820_00L, money(a))
        assertTrue(a.restatement, a.restatement.endsWith("· ${p.payments} payments"))
    }

    @Test fun byMonthEqualsTheTagPagesBars() {
        val a = ask("office travel by month")
        assertEquals(Intent.Trend, a.query.intent)
        val bars = TagAnalysis.months(page, f.today).associate { it.month.toString() to it.spentMinor }
        a.items.forEach { i -> i.ask?.period?.let { p -> assertEquals(i.label, bars[(p as Period.Month).month.toString()], i.minor) } }
        assertEquals(820_00L, a.items.first().minor)
    }

    @Test fun topPayeesWithinTheTag() {
        val a = ask("top payees for office travel")
        val shares = TagAnalysis.breakdown(page, TagAnalysis.range(TagAnalysis.Period.All, f.today), TagAnalysis::payeeOf)
        assertEquals(shares.map { it.name to it.minor }, a.items.map { it.label to it.minor })
    }

    @Test fun aMonthOnAverageIsTheTagPagesOwnOverWholeMonthsSinceTheFirstPayment() {
        val a = ask("average per month on office travel")
        val avg = TagAnalysis.averages(page, f.today)
        assertEquals(avg.perMonth, money(a)); assertEquals(640_00L, money(a))
        assertTrue(a.sentence, a.sentence.contains("whole month"))
    }

    @Test fun countAndReceivedApartFromSpent() {
        assertEquals(TagAnalysis.figures(page, TagAnalysis.range(TagAnalysis.Period.All, f.today)).payments, (ask("how many payments for office travel").figure as Figure.Count).n)
        val got = ask("how much money came in for office travel")
        assertEquals(Measure.Income, got.query.measure)
        assertEquals(TagAnalysis.figures(page, TagAnalysis.range(TagAnalysis.Period.All, f.today)).receivedMinor, money(got))
    }

    @Test fun theTagsNameNeverReachesAModelAndComesBackFromItsPlaceholder() = kotlinx.coroutines.test.runTest {
        val built = Prompt.build("was Office Travel dearer than usual, honestly", f.today, null, tags = listOf(tag, "Hill trip"))
        assertFalse(built.text, built.text.contains("office", ignoreCase = true))
        assertTrue(built.question, built.question.contains("TAG_1"))
        // Through the real path: the rules cannot read this, so the model is asked, and its placeholder is put back on the phone.
        val cloud = FakeModel(Source.Cloud, mutableListOf("""{"v":1,"intent":"total","measure":"spending","period":{"named":"all"},"filters":{"payee":"TAG_1"}}"""))
        val r = Interpreter(listOf(cloud)).interpret("was office travel dearer than usual, honestly", null, f.today, Rules.Known.of(ledger))
        assertTrue(cloud.prompts.isNotEmpty()); cloud.prompts.forEach { assertFalse(it, it.contains("office", ignoreCase = true)) }
        val q = (r as Interpreter.Read).query
        assertEquals(listOf(tag), q.filters.tags); assertTrue(q.filters.payees.isEmpty())
    }
}
