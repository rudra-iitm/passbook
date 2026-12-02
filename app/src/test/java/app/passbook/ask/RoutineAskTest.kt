package app.passbook.ask

import app.passbook.data.Routines
import app.passbook.data.Routines.Prior
import app.passbook.data.Routines.Routine
import app.passbook.data.Routines.Window
import app.passbook.data.Seed
import app.passbook.data.TxnRow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.YearMonth

/**
 * Questions that name one of the owner's routines: read on the phone, matched to the routine before payees and tags, its total equal
 * to the Routines page, a routine sharing its name with a payee or tag asked back, and its name never put in a model's prompt.
 * Every name and amount is invented.
 */
class RoutineAskTest {
    private val f = AskFixture
    private val TRAVEL = 13L
    private val office = Routine(1, "Office travel", TRAVEL, 100_00, 150_00, listOf(Window.of(10, 30, 11, 30), Window.of(19, 0, 20, 0)), days = DayOfWeek.entries.toSet())
    private val rides = listOf(f.ride1, f.ride2, f.ride3, f.ride4)

    /** The fixture as it is after the routine filed the four rides: Travel, by "routine", with what each had before kept. */
    private val filed: Map<Long, Prior> = rides.associate { it.id to Prior(office.id, it.categoryId, it.categorySource) }
    private val rows: List<TxnRow> = f.rows.map { r -> if (r.id in filed) r.copy(categoryId = TRAVEL, categoryName = "Travel", categoryKind = "expense", categorySource = Routines.SOURCE) else r }

    private fun ledger(routines: List<Routine> = listOf(office), rows: List<TxnRow> = this.rows, tags: Map<Long, List<String>> = f.tags) =
        Ledger(rows, f.accounts, f.today, f.zone, tags, routines = Routines.filedIds(routines, filed, rows))
    private fun known(l: Ledger = ledger()) = Rules.Known.of(l)
    private fun money(o: Outcome) = ((o as Outcome.Answered).answer.figure as Figure.Money).minor
    private fun read(q: String, l: Ledger = ledger()) = (Rules.parse(q, f.today, known(l)) as Rules.Understood).query

    @Test fun theRulesReadARoutineByItsName() {
        val r = Filters(routine = "Office travel")
        assertEquals(AskQuery(Intent.Total, Measure.Spending, Period.Named(NamedPeriod.ThisMonth), filters = r), read("how much on office travel this month"))
        assertEquals(AskQuery(Intent.Total, Measure.Spending, Period.Named(NamedPeriod.LastMonth), filters = r), read("office travel last month"))
        assertEquals(AskQuery(Intent.Total, Measure.Spending, Period.Named(NamedPeriod.ThisMonth), filters = r), read("How much did I spend on my Office Travel routine this month?"))
        val list = read("show office travel payments")
        assertEquals(Intent.List, list.intent); assertEquals(r, list.filters)
        // A word of the name alone is still the category it always was.
        assertEquals(Filters(categories = listOf("Travel")), read("how much did i spend on travel this month").filters)
        // With no routines kept, the same words are not a routine.
        assertNull((Rules.parse("office travel last month", f.today, Rules.Known()) as? Rules.Understood)?.query?.filters?.routine)
    }

    @Test fun aRoutinesTotalIsTheRoutinesPagesOwn() {
        val l = ledger()
        val ask = Executor.run(read("how much on office travel this month", l), l)
        val page = Routines.totalFor("Office travel", listOf(office), filed, rows, YearMonth.of(2026, 11))
        assertEquals(500_00L, page.minor)
        assertEquals(page.minor, money(ask))
        val a = (ask as Outcome.Answered).answer
        assertEquals(rides.map { it.id }.toSet(), a.rows.map { it.id }.toSet())
        assertTrue(a.restatement, a.restatement.contains("by your routine Office travel"))
        assertEquals(0L, money(Executor.run(read("office travel last month", l), l)))
        val shown = (Executor.run(read("show office travel payments", l), l) as Outcome.Answered).answer
        assertEquals(4, (shown.figure as Figure.Count).n)
    }

    @Test fun aRowTheOwnerRefiledIsNoLongerTheRoutines() {
        val mine = rows.map { if (it.id == f.ride4.id) it.copy(categorySource = "you") else it }
        val l = ledger(rows = mine)
        assertEquals(370_00L, money(Executor.run(read("how much on office travel this month", l), l)))
        assertEquals(Routines.totalFor("Office travel", listOf(office), filed, mine, YearMonth.of(2026, 11)).minor, 370_00L)
    }

    @Test fun aRoutineSharingAPayeesOrTagsNameIsAskedBack() {
        val lotus = office.copy(id = 2, name = "Lotus Pharmacy")
        val l = ledger(listOf(office, lotus))
        val o = Executor.run(read("how much on lotus pharmacy this month", l), l)
        o as Outcome.Clarify
        assertEquals(listOf("Your routine Lotus Pharmacy", "Payee Lotus Pharmacy"), o.choices.map { it.label })
        assertEquals(0L, money(Executor.run(o.choices[0].query, l)))            // the routine filed nothing
        assertEquals(999_00L, money(Executor.run(o.choices[1].query, l)))       // the pharmacy this month

        val hill = office.copy(id = 3, name = "Hill trip")
        val l2 = ledger(listOf(hill))
        val o2 = Executor.run(AskQuery(Intent.Total, Measure.Spending, Period.Named(NamedPeriod.All), filters = Filters(routine = "hill trip")), l2)
        o2 as Outcome.Clarify
        assertEquals(listOf("Your routine Hill trip", "Tag Hill trip"), o2.choices.map { it.label })
        assertEquals(2_720_00L, money(Executor.run(o2.choices[1].query, l2)))
    }

    @Test fun aRoutineNotKeptIsSaidNotGuessed() {
        val o = Executor.run(AskQuery(Intent.Total, Measure.Spending, filters = Filters(routine = "Night shift")), ledger())
        assertTrue(o is Outcome.CantAnswer)
        assertTrue((o as Outcome.CantAnswer).message.contains("routine"))
    }

    @Test fun aFollowUpKeepsTheRoutine() {
        val l = ledger()
        val first = read("how much on office travel this month", l)
        val next = Rules.followUp("and last month?", first, f.today, known(l))!!
        assertEquals(Period.Named(NamedPeriod.LastMonth), next.period)
        assertEquals("Office travel", next.filters.routine)
        // Naming a payee instead leaves the routine behind.
        assertNull(Rules.followUp("what about Lotus Pharmacy?", first, f.today, known(l))!!.filters.routine)
    }

    @Test fun theCodecKeepsARoutineAndRefusesAnythingElse() {
        val q = AskQuery(Intent.Total, Measure.Spending, Period.Named(NamedPeriod.ThisMonth), filters = Filters(routine = "Office travel", routineExact = true))
        assertEquals(QueryJson.Ok(q), QueryJson.decode(QueryJson.encode(q).toString()))
        assertTrue(QueryJson.decode("""{"v":1,"intent":"total","filters":{"routine":5}}""") is QueryJson.Invalid)
        assertTrue(QueryJson.decode("""{"v":1,"intent":"total","filters":{"routine":["a","b"]}}""") is QueryJson.Invalid)
        assertTrue(QueryJson.decode("""{"v":1,"intent":"total","filters":{"routine":"a","routine_exact":"yes"}}""") is QueryJson.Invalid)
        assertTrue(QueryJson.decode("""{"v":1,"intent":"total","filters":{"routine":"${"x".repeat(61)}"}}""") is QueryJson.Invalid)
        assertTrue(QueryJson.decode("""{"v":1,"intent":"holdings","holdings":"value","filters":{"routine":"a"}}""") is QueryJson.Invalid)
    }

    @Test fun aRoutinesNameNeverReachesAModel() = runTest {
        val k = known()
        val nano = FakeModel(Source.Nano, mutableListOf(ModelFailed("busy")))
        val cloud = FakeModel(Source.Cloud, mutableListOf("""{"v":1,"intent":"average","measure":"spending","per":"week","filters":{"routine":"ROUTINE_1"}}"""))
        val r = Interpreter(listOf(nano, cloud)).interpret("what did Office Travel cost me per week, lately", null, f.today, k)
        for (p in nano.prompts + cloud.prompts) {
            assertFalse(p, p.lowercase().contains("office travel"))
            assertTrue(p.contains("ROUTINE_1"))
        }
        r as Interpreter.Read
        assertEquals("Office travel", r.query.filters.routine)

        // A follow-up on a routine question: the earlier query's routine is a placeholder too.
        val again = FakeModel(Source.Cloud, mutableListOf("""{"v":1,"unsupported":"test"}"""))
        Interpreter(listOf(again)).interpret("split that differently somehow", AskQuery(Intent.Total, Measure.Spending, filters = Filters(routine = "Office travel")), f.today, k)
        assertFalse(again.prompts.single().lowercase().contains("office travel"))

        // A model that names a routine in words, not by its placeholder, is not believed.
        val b = Prompt.build("what did Office Travel cost me per week, lately", f.today, null, k.routines)
        assertTrue(Interpreter(emptyList()).check("""{"v":1,"intent":"total","filters":{"routine":"Office travel"}}""", b) is QueryJson.Invalid)
    }

    @Test fun anAnswerWithTimesAndAnAmountRangeCanBecomeARoutine() {
        val q = AskQuery(Intent.Total, Measure.Spending, Period.Named(NamedPeriod.ThisMonth), filters = Filters(minMinor = 100_00, maxMinor = 150_00,
            times = listOf(TimeWindow(LocalTime.of(10, 30), LocalTime.of(11, 30)), TimeWindow(LocalTime.of(19, 0), LocalTime.of(20, 0))), weekdays = DayOfWeek.entries.take(5).toSet(), modes = listOf("UPI")))
        val r = SaveAsRoutine.from(q)!!
        assertEquals(100_00L, r.minMinor); assertEquals(150_00L, r.maxMinor)
        assertEquals(listOf(Window(630, 690), Window(1140, 1200)), r.windows)
        assertEquals(Routines.WEEKDAYS, r.days)
        assertEquals("UPI", r.mode); assertTrue(r.outgoing); assertEquals(0L, r.id); assertEquals("", r.name)
        assertEquals(Seed.categories.first { it.name == "Transport" }.id, r.categoryId)
        // Every day and any way when the question did not say; its one category when it named one.
        val plain = SaveAsRoutine.from(q.copy(filters = q.filters.copy(weekdays = emptySet(), modes = emptyList(), categories = listOf("Eating out"))))!!
        assertEquals(DayOfWeek.entries.toSet(), plain.days); assertNull(plain.mode); assertEquals(3L, plain.categoryId)
        // Not offered without both a time of day and an amount range, nor for money in, a routine already, or a payee.
        assertNull(SaveAsRoutine.from(q.copy(filters = q.filters.copy(times = emptyList()))))
        assertNull(SaveAsRoutine.from(q.copy(filters = q.filters.copy(minMinor = null))))
        assertNull(SaveAsRoutine.from(q.copy(measure = Measure.Income)))
        assertNull(SaveAsRoutine.from(q.copy(filters = q.filters.copy(routine = "Office travel"))))
        assertNull(SaveAsRoutine.from(q.copy(filters = q.filters.copy(payees = listOf("Swift Cabs")))))
        assertNull(SaveAsRoutine.from(AskQuery(Intent.Balance, balance = BalanceOf.NetWorth)))
    }
}
