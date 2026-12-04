package app.passbook.ask

import app.passbook.data.Account
import app.passbook.data.CategoryBook
import app.passbook.data.OwnCategory
import app.passbook.data.Seed
import app.passbook.data.TxnRow
import app.passbook.gmail.PayeeKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Leaving things out of a question ([Exclude]), run by the executor: every intent, one person's aliases, an amount narrowing a payee, a
 * category with its subcategory, a tag and a title, refunds still netted, "Not counted" still out, and what the answer says. Invented
 * names and amounts only; today is Friday 4 December 2026.
 */
class ExcludeAskTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 12, 4)
    private val teal = Account(1, "Teal Bank Savings", "bank", "3141", 1_00_000_00, 0, "statement", null)
    private val cats = Seed.categories.associateBy { it.name }
    private val officeTravel = OwnCategory(10_001, "Office travel", "expense", parentId = cats.getValue("Transport").id)
    private val book = CategoryBook(own = listOf(officeTravel))
    private var next = 1L

    private fun row(day: String, rupees: Double, payee: String, category: String?, source: String = "cloud", excluded: Boolean = false, month: String = day.take(7)): TxnRow {
        val c = category?.let { cats[it] }
        val (id, name, kind) = if (category == officeTravel.name) Triple(officeTravel.id, officeTravel.name, "expense") else Triple(c?.id, c?.name, c?.kind)
        val at = LocalDateTime.parse("${day}T12:00").atZone(zone).toInstant().toEpochMilli()
        return TxnRow(next++, at, Math.round(rupees * 100), payee, id, name, kind, teal.name, teal.masked, true, month, payee, source, "UPI", excluded)
    }

    private val mammy = row("2026-12-01", -30_000.0, "Mammy", "Family and friends")
    private val mammySmall = row("2026-12-02", -2_000.0, "Mammy", "Family and friends")
    private val mom = row("2026-12-03", -30_000.0, "Mom", "Family and friends")          // the same person, said so by the owner
    private val rent = row("2026-12-02", -25_000.0, "Lakeview Homes", "Rent")
    private val swiggy = row("2026-12-02", -450.0, "Swiggy", "Eating out")
    private val zomato = row("2026-12-03", -380.0, "Zomato", "Eating out")
    private val swiggyBack = row("2026-12-03", 100.0, "Swiggy", "Eating out", source = "refund")
    private val groceries = row("2026-12-03", -1_200.0, "Fresh Basket", "Groceries")
    private val cab = row("2026-12-01", -300.0, "Swift Cabs", "Transport")
    private val office = row("2026-12-02", -220.0, "Metro Line", "Office travel")
    private val ghost = row("2026-12-02", -9_999.0, "Mammy", "Family and friends", excluded = true)   // Not counted
    private val salary = row("2026-12-01", 80_000.0, "Northwind Labs", "Salary")
    private val novMammy = row("2026-11-05", -30_000.0, "Mammy", "Family and friends")
    private val novRent = row("2026-11-02", -25_000.0, "Lakeview Homes", "Rent")
    private val novSwiggy = row("2026-11-10", -600.0, "Swiggy", "Eating out")
    private val all = listOf(mammy, mammySmall, mom, rent, swiggy, zomato, swiggyBack, groceries, cab, office, ghost, salary, novMammy, novRent, novSwiggy)

    private val aliases = listOf(setOf(PayeeKey.of("Mammy")!!, PayeeKey.of("Mom")!!))
    private fun ledger(aliases: List<Set<String>> = emptyList()) = Ledger(all, listOf(teal), today, zone, tags = mapOf(groceries.id to listOf("Weekly shop")),
        aliases = { aliases }, apart = { emptyList() }, titles = mapOf(swiggy.id to "Team lunch"), categories = book)

    private val TM = Period.Named(NamedPeriod.ThisMonth)
    private val S = Measure.Spending
    private fun answer(q: AskQuery, l: Ledger = ledger()): Answer = (Executor.ask(q, l) as? Outcome.Answered)?.answer ?: error("not answered: ${Executor.ask(q, l)}")
    private fun money(q: AskQuery, l: Ledger = ledger()) = (answer(q, l).figure as Figure.Money).minor
    private fun total(x: Exclude = Exclude(), f: Filters = Filters(), p: Period = TM) = AskQuery(Intent.Total, S, p, filters = f, exclude = x)
    private val thirtyToMammy = Exclude(payees = listOf("mammy"), minMinor = 30_000_00, maxMinor = 30_000_00)

    @Test fun theOwnersQuestionLeavesOutTheOnePaymentAndSaysSo() {
        val all = money(total())
        val a = answer(total(thirtyToMammy))
        assertEquals(all - 30_000_00, (a.figure as Figure.Money).minor)
        assertEquals("You spent ${Executor.rs(all - 30_000_00)} across all payees, 1–4 Dec 2026, excluding ₹30,000 to Mammy on 1 Dec (1 payment).", a.sentence)
        assertTrue(a.restatement, a.restatement.endsWith("excluding ₹30,000 to Mammy on 1 Dec (1 payment)"))
        // The ₹2,000 to her stays: the amount narrows the payee.
        assertTrue(mammySmall in a.rows); assertFalse(mammy in a.rows)
    }

    @Test fun anAliasOfThePersonIsLeftOutTooAndBothPaymentsAreCounted() {
        val l = ledger(aliases)
        val a = answer(total(thirtyToMammy), l)
        assertEquals(money(total(), l) - 60_000_00, (a.figure as Figure.Money).minor)
        assertTrue(a.sentence, a.sentence.endsWith("excluding ₹60,000 to Mammy, ₹30,000 each (2 payments)."))
    }

    @Test fun totalExcludingAPayeeIsTotalLessThatPayeeWorkedOutApart() {
        for (who in listOf("mammy", "lakeview", "swift cabs")) {
            val without = money(total(Exclude(payees = listOf(who))))
            val theirs = money(total(f = Filters(payees = listOf(who))))
            assertEquals(who, money(total()) - theirs, without)
        }
        // And across months: last month too.
        val lm = Period.Named(NamedPeriod.LastMonth)
        assertEquals(money(total(p = lm)) - money(total(f = Filters(payees = listOf("mammy")), p = lm)), money(total(Exclude(payees = listOf("mammy")), p = lm)))
    }

    @Test fun aCategoryLeavesOutItsSubcategoriesAndASubcategoryOnlyItself() {
        assertEquals(money(total()) - 520_00, money(total(Exclude(categories = listOf("Transport")))))
        assertEquals(money(total()) - 220_00, money(total(Exclude(categories = listOf("Office travel")))))
        assertEquals(money(total()) - 25_000_00, money(total(Exclude(categories = listOf("Rent")))))
    }

    @Test fun aTagATitleAndIdsAreLeftOut() {
        assertEquals(money(total()) - 1_200_00, money(total(Exclude(tags = listOf("weekly shop")))))
        // The Swiggy lunch was ₹450, ₹100 of it refunded: leaving it out takes away the ₹350 it cost, its refund with it.
        assertEquals(money(total()) - 350_00, money(total(Exclude(titles = listOf("team lunch")))))
        assertEquals(money(total()) - 25_300_00, money(total(Exclude(ids = listOf(rent.id, cab.id)))))
        assertTrue(answer(total(Exclude(tags = listOf("weekly shop")))).sentence.endsWith("excluding ₹1,200 tagged Weekly shop on 3 Dec (1 payment)."))
    }

    @Test fun refundsAreStillNettedAndNotCountedRowsStillOut() {
        // Leaving out Zomato keeps Swiggy's refund netted against Swiggy: 450 − 100.
        assertEquals(350_00L, money(total(Exclude(payees = listOf("zomato")), f = Filters(categories = listOf("Eating out")))))
        // The Not counted row is never added, and the callout still says it was left out of a question about Mammy.
        val q = AskQuery(Intent.Total, S, TM, filters = Filters(payees = listOf("mammy")), exclude = Exclude(ids = listOf(mammy.id)))
        assertEquals(2_000_00L, money(q))
        assertEquals(1, Executor.matching(q, ledger(), ledger().notCounted).size)
    }

    @Test fun aPaymentLeftOutTakesItsRefundWithIt() {
        // Eating out is Swiggy ₹450 less its ₹100 refund, and Zomato ₹380. Leaving out the Swiggy order leaves only Zomato's ₹380: the
        // refund of a payment no longer counted must not be taken off what is left.
        val eating = Filters(categories = listOf("Eating out"))
        assertEquals(380_00L, money(total(Exclude(titles = listOf("team lunch")), f = eating)))
        assertEquals(380_00L, money(total(Exclude(ids = listOf(swiggy.id)), f = eating)))
        assertEquals(380_00L, money(total(Exclude(payees = listOf("swiggy"), minMinor = 450_00, maxMinor = 450_00), f = eating)))
        // What was left out is the order less what came back, said as one payment.
        assertTrue(answer(total(Exclude(ids = listOf(swiggy.id)), f = eating)).sentence.endsWith("excluding ₹350 to Swiggy on 2 Dec (1 payment)."))
        // Across everything, leaving out the order takes away what it cost net of its refund.
        assertEquals(money(total()) - 350_00, money(total(Exclude(ids = listOf(swiggy.id)))))
    }

    @Test fun everyIntentLeavesItOut() {
        val l = ledger()
        val list = answer(AskQuery(Intent.List, S, TM, exclude = thirtyToMammy))
        assertFalse(mammy in list.rows); assertTrue(list.sentence.contains("excluding ₹30,000 to Mammy on 1 Dec (1 payment)"))
        assertEquals((answer(AskQuery(Intent.Count, S, TM)).figure as Figure.Count).n - 1, (answer(AskQuery(Intent.Count, S, TM, exclude = thirtyToMammy)).figure as Figure.Count).n)
        val top = answer(AskQuery(Intent.Top, S, TM, by = GroupBy.Payee, n = 10, exclude = Exclude(payees = listOf("mammy"))))
        assertTrue(top.items.none { it.label == "Mammy" })
        val cat = answer(AskQuery(Intent.Top, S, TM, by = GroupBy.Category, n = 10, exclude = thirtyToMammy))
        assertEquals(2_000_00L + 30_000_00L, cat.items.first { it.label == "Family and friends" }.minor)
        val trend = answer(AskQuery(Intent.Trend, S, Period.LastMonths(2), exclude = Exclude(payees = listOf("mammy"))))
        assertEquals(listOf(money(total(p = Period.Named(NamedPeriod.LastMonth))) - 30_000_00, money(total()) - 32_000_00), trend.bars.map { it.minor })
        val cmp = answer(AskQuery(Intent.Compare, S, TM, Period.Named(NamedPeriod.LastMonth), exclude = Exclude(categories = listOf("Rent"))))
        assertEquals(listOf(money(total()) - 25_000_00, money(total(p = Period.Named(NamedPeriod.LastMonth))) - 25_000_00), cmp.items.map { it.minor })
        assertTrue(cmp.restatement.contains("excluding ₹50,000 in Rent (2 payments)"))
        val avg = answer(AskQuery(Intent.Average, S, TM, per = Per.Day, exclude = thirtyToMammy))
        assertEquals(Math.round((money(total()) - 30_000_00) / 4.0), (avg.figure as Figure.Money).minor)
        val big = answer(AskQuery(Intent.Largest, S, TM, exclude = Exclude(payees = listOf("mammy", "mom"))))
        assertEquals(25_000_00L, (big.figure as Figure.Money).minor)
        val both = answer(AskQuery(Intent.Total, Measure.Exchange, Period.Named(NamedPeriod.All), filters = Filters(payees = listOf("mammy")), exclude = Exclude(ids = listOf(novMammy.id))), l)
        assertEquals(-32_000_00L, (both.figure as Figure.Money).minor)
    }

    @Test fun aPayeeThatFitsNothingIsAskedBackWithAWayToLeaveNothingOut() {
        val o = Executor.ask(total(Exclude(payees = listOf("papa"), minMinor = 30_000_00, maxMinor = 30_000_00)), ledger()) as Outcome.Clarify
        assertTrue(o.question, o.question.contains("“papa”"))
        // The two ₹30,000 payments this month are offered, each by itself; then leaving nothing out.
        assertEquals(listOf("Leave out ₹30,000 to Mom on 3 Dec", "Leave out ₹30,000 to Mammy on 1 Dec", "Leave nothing out"), o.choices.map { it.label })
        assertEquals(money(total()) - 30_000_00, money(o.choices[1].query))
        assertTrue(o.choices.last().query.exclude.empty)
        // A category's or a tag's name put where a payee goes is still read as what it is.
        assertEquals(money(total()) - 25_000_00, money(total(Exclude(payees = listOf("rent")))))
        assertEquals(money(total()) - 1_200_00, money(total(Exclude(payees = listOf("weekly shop")))))
    }

    @Test fun anAmountThatMatchesNothingThisPeriodIsAskedBack() {
        val o = Executor.ask(total(Exclude(payees = listOf("mammy"), minMinor = 18_000_00, maxMinor = 18_000_00)), ledger()) as Outcome.Clarify
        assertEquals("No ₹18,000 payment to Mammy in 1–4 Dec 2026 to leave out. Did you mean one of these?", o.question)
        assertEquals(listOf("Leave out ₹30,000 on 1 Dec", "Leave out ₹2,000 on 2 Dec", "Leave out all 2 to Mammy", "Leave nothing out"), o.choices.map { it.label })
        // Run by a chart or a callout for another month, it is not asked back: it just leaves nothing out there.
        assertTrue(Executor.run(total(thirtyToMammy, p = Period.Named(NamedPeriod.LastWeek)), ledger()) is Outcome.Answered)
    }

    @Test fun includeItIsOfferedAndRunsWithoutTheExclusion() {
        val a = answer(total(thirtyToMammy))
        val chips = FollowUps.of(a.query, today, Rules.Known.of(ledger()), a.rows.size)
        assertEquals("Include it", chips.first().label)
        assertTrue(chips.first().query.exclude.empty)
        assertEquals(money(total()), money(chips.first().query))
        // "How I got this" says what was left out, and Copy carries the sentence that says it.
        assertTrue(QueryWords.lines(a.query, today).any { it.first == "Leaving out" && it.second == "payments to mammy of ₹30,000" })
        assertTrue(AnswerText.of("q", Outcome.Answered(a), Source.Rules).contains("excluding ₹30,000 to Mammy on 1 Dec (1 payment)"))
        assertTrue(SaveAsRoutine.from(a.query) == null)
    }
}
