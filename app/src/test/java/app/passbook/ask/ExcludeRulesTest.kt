package app.passbook.ask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.time.LocalDate

/**
 * The rules parser reading what a question leaves out: every phrasing, in any position, with Indian amounts; and the ones that must not
 * be read as leaving something out. Invented names only; today is Friday 4 December 2026.
 */
class ExcludeRulesTest {
    private val today = LocalDate.of(2026, 12, 4)
    private val known = Rules.Known(tags = listOf("Hill trip"), payeeWords = setOf("swiggy", "zomato", "mammy", "krishnan"), titles = listOf("Hair oil"), categories = listOf("Office travel"))

    private val S = Measure.Spending
    private val TM = Period.Named(NamedPeriod.ThisMonth)
    private val LM = Period.Named(NamedPeriod.LastMonth)
    private fun total(x: Exclude, p: Period? = TM, f: Filters = Filters()) = AskQuery(Intent.Total, S, p, filters = f, exclude = x)
    private fun pay(vararg p: String, rupees: Long? = null) = Exclude(payees = p.toList(), minMinor = rupees?.times(100), maxMinor = rupees?.times(100))
    private fun cat(vararg c: String) = Exclude(categories = c.toList())
    private val mammy30k = pay("mammy", rupees = 30_000)

    private val understood: List<Pair<String, AskQuery>> = listOf(
        "Except 30000 sent to mammy how much spent this month??" to total(mammy30k),
        "except 30000 sent to mammy how much spent this month" to total(mammy30k),
        "except 30,000 sent to Mammy, how much did I spend this month?" to total(mammy30k),
        "how much did I spend this month excluding rent" to total(cat("Rent")),
        "spending last month without Swiggy and Zomato" to total(pay("swiggy", "zomato"), LM),
        "this month's spend apart from the 30k to mammy" to total(mammy30k),
        "spending this month excluding ₹30K to Mammy" to total(mammy30k),
        "how much did I spend last month other than 0.3 lakh to mammy" to total(mammy30k, LM),
        "total spent this month minus rent" to total(cat("Rent")),
        "except for rent how much did I spend this month" to total(cat("Rent")),
        "leaving out Swiggy, how much did I spend on food this month" to total(pay("swiggy"), f = Filters(categories = listOf("Eating out"))),
        "not counting the hill trip, what did I spend this year" to total(Exclude(tags = listOf("Hill trip"), tagExact = true), Period.Named(NamedPeriod.ThisYear)),
        "how much did I spend this month except hair oil" to total(Exclude(titles = listOf("Hair oil"))),
        "how much did I spend this month excluding office travel" to total(cat("Office travel")),
        "how much did I spend this month without swiggy or zomato" to total(pay("swiggy", "zomato")),
        "how much did i spend this month leave out rent and groceries" to total(cat("Rent", "Groceries")),
        "₹30,000 to Mammy ko chhod ke kitna kharch hua is mahine" to total(mammy30k),
        "mammy ko 30k chhodkar is mahine kitna kharcha hua" to total(mammy30k),
        "is mahine ka kharcha rent ke alawa" to total(cat("Rent")),
        "except 18000 sent to r. krishnan how much spent last month??" to total(pay("r krishnan", rupees = 18_000), LM),
        "top payees this month except mammy" to AskQuery(Intent.Top, S, TM, by = GroupBy.Payee, rank = Rank.Total, exclude = pay("mammy")),
        "spending by month except rent" to AskQuery(Intent.Trend, S, null, exclude = cat("Rent")),
        "compare this month with last month without rent" to AskQuery(Intent.Compare, S, TM, LM, exclude = cat("Rent")),
        "show payments this month excluding swiggy" to AskQuery(Intent.List, S, TM, exclude = pay("swiggy")),
    )

    @Test fun everyPhrasingIsRead() {
        val wrong = understood.mapNotNull { (text, q) ->
            val got = (Rules.parse(text, today, known) as? Rules.Understood)?.query
            if (got == q) null else "\"$text\"\n   expected $q\n   got      ${got ?: Rules.parse(text, today, known)}"
        }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    @Test fun nothingNamedIsAskedBackNeverIgnored() {
        for ((text, main) in listOf(
            "except for that, how much did I spend this month" to total(Exclude()),
            "apart from that what did I spend last month" to total(Exclude(), LM),
            "how much did I spend this month excluding" to total(Exclude()),
        )) {
            val p = Rules.parse(text, today, known)
            assertTrue("$text → $p", p is Rules.AskBack)
            assertEquals(text, main.copy(exclude = Exclude()), (p as Rules.AskBack).without)
            assertTrue(p.message.startsWith("Leave out what?"))
        }
        // An amount alone names no payment: to whom?
        val p = Rules.parse("except 5000 how much did I spend this month", today, known) as Rules.AskBack
        assertTrue(p.message, p.message.startsWith("Leave out ₹5,000 paid to whom?"))
    }

    @Test fun wordsThatAreNotLeavingSomethingOutAreReadAsBefore() {
        val a = (Rules.parse("payments without a statement this month", today, known) as Rules.Understood).query
        assertTrue(a.exclude.empty); assertEquals(false, a.filters.inStatement)
        val b = (Rules.parse("transactions without a category", today, known) as Rules.Understood).query
        assertTrue(b.exclude.empty); assertEquals(Intent.Review, b.intent)
    }

    @Test fun aFollowUpLeavesOutOrIncludesAgain() {
        val prev = total(Exclude())
        assertEquals(total(cat("Rent")), Rules.followUp("and without rent?", prev, today, known))
        assertEquals(total(mammy30k), Rules.followUp("except the 30k to mammy", prev, today, known))
        assertEquals(total(pay("swiggy"), LM), Rules.followUp("last month excluding swiggy", prev, today, known))
        assertEquals(prev, Rules.followUp("include it", total(mammy30k), today, known))
        // A follow-up keeps what the question before left out.
        assertEquals(total(mammy30k, LM), Rules.followUp("and last month?", total(mammy30k), today, known))
    }

    @Test fun aModelReadingInPrivateModeMayLeaveOutButOnlyNamesFromTheQuestion() = runTest {
        // Words the rules do not read; a model reads them with the tag as a placeholder, and the app puts the name back.
        val odd = "what went on everything this month bar the hill trip stuff and the 2k mammy thing"
        val model = FakeModel(Source.Cloud, mutableListOf("""{"v":1,"intent":"total","measure":"spending","period":{"named":"this_month"},"exclude":{"tag":"TAG_1","payee":"mammy","amount":2000}}"""))
        val r = Interpreter(listOf(model)).interpret(odd, null, today, known) as Interpreter.Read
        assertEquals(Exclude(payees = listOf("mammy"), tags = listOf("Hill trip"), minMinor = 2_000_00, maxMinor = 2_000_00), r.query.exclude)
        assertTrue(model.prompts.single().contains("\"exclude\""))
        assertTrue(!model.prompts.single().contains("Hill trip"))
        // A name the question never said is refused, twice, and nothing is answered.
        val liar = FakeModel(Source.Cloud, MutableList(2) { """{"v":1,"intent":"total","exclude":{"payee":"Lakeview"}}""" })
        assertTrue(Interpreter(listOf(liar)).interpret(odd, null, today, known) is Interpreter.NotRead)
        // A follow-up a model reads keeps what the question before left out.
        val prev = total(mammy30k)
        assertEquals(prev.exclude, Guard.amend(prev, total(Exclude(), LM), "and last month", emptyList())!!.exclude)
        assertTrue(Guard.amend(prev, total(Exclude()), "include it", emptyList())!!.exclude.empty)
    }
}
