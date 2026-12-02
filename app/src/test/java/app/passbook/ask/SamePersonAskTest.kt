package app.passbook.ask

import app.passbook.data.Account
import app.passbook.data.Seed
import app.passbook.data.TxnRow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * One person under several spellings, money both ways with them, a clarifying question owning the next reply, and a model never
 * allowed to drop whom the owner asked about. Invented names and amounts only; today is 2 December 2026.
 */
class SamePersonAskTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 12, 2)
    private val teal = Account(1, "Teal Bank Savings", "bank", "3141", 1_00_000_00, 0, "statement", null)
    private val other = Account(2, "Kestrel Bank Savings", "bank", "2222", 50_000_00, 0, "statement", null)
    private val cats = Seed.categories.associateBy { it.name }
    private var next = 1L

    private fun row(day: String, rupees: Double, payee: String, category: String?, account: Account = teal, excluded: Boolean = false): TxnRow {
        val c = category?.let { cats.getValue(it) }
        val at = LocalDateTime.parse("${day}T12:00").atZone(zone).toInstant().toEpochMilli()
        return TxnRow(next++, at, Math.round(rupees * 100), payee, c?.id, c?.name, c?.kind, account.name, account.masked, true, day.take(7), payee, "cloud", "UPI", excluded)
    }

    /** Asha under four spellings, a shop, and a month of other spending that must never pass for her. */
    private fun rows(extraAsha: List<TxnRow> = emptyList()) = listOf(
        row("2026-11-03", -2_000.0, "Asha", "People"),
        row("2026-11-05", -1_500.0, "Asha V", "Family and friends"),
        row("2026-11-09", 3_000.0, "Asha Verma Ra", "People"),
        row("2026-11-20", -500.0, "Asha Verma Rao", "People"),
        // Her money moved between the owner's own accounts is not money with her; a "Not counted" row is never counted.
        row("2026-11-21", -7_000.0, "Asha Verma Rao", "Own transfer"),
        row("2026-11-22", -9_999.0, "Asha Verma Rao", "People", excluded = true),
        row("2026-11-10", -25_000.0, "Lakeview Homes", "Rent"),
        row("2026-11-11", -1_200.0, "Northstar Bakery", "Eating out"),
        row("2026-10-11", -800.0, "Asha Verma Rao", "People"),
    ) + extraAsha

    private fun ledger(r: List<TxnRow> = rows(), aliases: List<Set<String>> = emptyList(), apart: List<Set<String>> = emptyList()) =
        Ledger(r, listOf(teal, other), today, zone, aliases = { aliases }, apart = { apart }, titles = emptyMap(), categories = app.passbook.data.CategoryBook())

    private fun payee(name: String) = Resolver.Payee(app.passbook.gmail.PayeeKey.of(name)!!, name, 1)

    // ---- e. one person under several spellings ----

    @Test fun namesCutShortByTheBankAreOnePersonAndAnAmbiguousFirstNameIsAsked() {
        val asha = listOf("Asha", "Asha V", "Asha Verma Ra", "Asha Verma Rao").map(::payee)
        assertEquals(1, Spellings.group(asha).size)
        // A bare first name fitting two people stays apart; the two people stay two.
        val two = Spellings.group(asha + listOf(payee("Asha Rana Kulkarni"), payee("Asha Rana Kulka")))
        // "Asha" fits both people and is asked about; "Asha V" fits only Asha Verma.
        assertEquals(setOf(setOf("Asha"), setOf("Asha V", "Asha Verma Ra", "Asha Verma Rao"), setOf("Asha Rana Kulkarni", "Asha Rana Kulka")),
            two.map { g -> g.map { it.name }.toSet() }.toSet())
        // Case and punctuation do not matter.
        assertTrue(Spellings.truncates(Spellings.words("ASHA verma-Ra"), Spellings.words("Asha Verma Rao")))
        // A whole word more is as likely another shop: asked, not grouped.
        assertEquals(2, Spellings.group(listOf(payee("Tamarind Kitchen"), payee("Tamarind Kitchen Express"))).size)
        // What the owner said is one person is; what they split apart is never grouped by spelling again.
        val keys = asha.map { it.key }.toSet()
        assertEquals(1, Spellings.group(listOf(payee("Tamarind Kitchen"), payee("Tamarind Kitchen Express")), aliases = listOf(setOf("tamarind kitchen", "tamarind kitchen express"))).size)
        assertEquals(4, Spellings.group(asha, apart = listOf(keys)).size)
    }

    @Test fun aliasSetsFoldTogetherAndSplitApart() {
        val one = PayeeAliases.added(emptyList(), setOf("a", "b"))
        val two = PayeeAliases.added(one, setOf("b", "c"))
        assertEquals(listOf(setOf("a", "b", "c")), two)
        assertEquals(two, PayeeAliases.decode(PayeeAliases.encode(two)))
        assertEquals(emptyList<Set<String>>(), PayeeAliases.removed(two, setOf("c")))
    }

    // ---- d. money both ways ----

    @Test fun betweenMeAndSomeoneIsSentReceivedAndNetNeverOneUnlabelledTotal() {
        val q = (Rules.parse("How much exchange take place between me and asha last month??", today) as Rules.Understood).query
        assertEquals(Measure.Exchange, q.measure); assertEquals(listOf("asha"), q.filters.payees); assertEquals(Period.Named(NamedPeriod.LastMonth), q.period)
        for (t in listOf("money exchanged with asha last month", "transactions with asha last month", "asha ke saath kitna hua pichle mahine", "how much between me and asha in november"))
            assertEquals(t, Measure.Exchange, ((Rules.parse(t, today) as? Rules.Understood)?.query ?: error("not read: $t")).measure)
        val a = (Executor.run(q, ledger()) as Outcome.Answered).answer
        // Sent 2,000 + 1,500 + 500; received 3,000; the own transfer and the "Not counted" row are not money with her.
        assertEquals(Figure.Money(-1_000_00, signed = true), a.figure)
        assertEquals("With Asha Verma Rao (4 spellings), 1–30 Nov 2026: you sent ₹4,000 and received ₹3,000: net ₹1,000 sent.", a.sentence)
        assertEquals(listOf(-4_000_00L, 3_000_00L), a.items.map { it.minor })
        assertEquals(a.rows.sortedBy { it.postedAt }, a.rows)
        assertTrue(a.restatement, a.restatement.contains("to and from Asha Verma Rao (4 spellings)"))
        // The schema refuses money both ways with nobody named.
        assertTrue(QueryJson.decode("""{"v":1,"intent":"total","measure":"exchange","period":{"named":"last_month"}}""") is QueryJson.Invalid)
    }

    // ---- c. the answer says whose money it counted ----

    @Test fun everyAnswerNamesItsScopeIncludingAllPayees() {
        val all = (Executor.run(AskQuery(Intent.Total, Measure.Spending, Period.Named(NamedPeriod.LastMonth)), ledger()) as Outcome.Answered).answer
        assertTrue(all.sentence, all.sentence.contains("across all payees"))
        assertTrue(all.restatement, all.restatement.contains("across all payees"))
        val one = (Executor.run(AskQuery(Intent.Total, Measure.Spending, Period.Named(NamedPeriod.LastMonth), filters = Filters(payees = listOf("asha"))), ledger()) as Outcome.Answered).answer
        assertTrue(one.sentence, one.sentence.contains("to Asha Verma Rao (4 spellings)"))
        assertFalse(one.sentence.contains("across all payees"))
    }

    // ---- a. a clarifying question owns the next reply ----

    private val ravi = listOf(row("2026-11-04", -700.0, "Ravi Menon", "People"), row("2026-11-06", -300.0, "Ravi Shankar", "People"), row("2026-11-07", 200.0, "Ravi", "People"))

    @Test fun aTypedReplyIsMatchedToTheChoicesOnThePhone() {
        val l = ledger(rows(ravi))
        val clarify = Executor.run(AskQuery(Intent.Total, Measure.Exchange, Period.Named(NamedPeriod.LastMonth), filters = Filters(payees = listOf("ravi"))), l) as Outcome.Clarify
        assertEquals("All 3 · same person", clarify.choices.first().label)
        val isQ = { t: String -> Rules.parse(t, today) is Rules.Understood }
        for (t in listOf("all", "All of them", "all 3", "All are same", "all same", "same person", "they are the same", "everyone", "sab", "sab ek hi hai", "dono"))
            assertEquals(t, clarify.choices[0], (ClarifyReply.of(t, clarify, isQ) as ClarifyReply.Picked).choice)
        val labels = clarify.choices.drop(1).map { it.label }
        assertEquals(labels[0], (ClarifyReply.of("first", clarify, isQ) as ClarifyReply.Picked).choice.label)
        assertEquals(labels[1], (ClarifyReply.of("2nd", clarify, isQ) as ClarifyReply.Picked).choice.label)
        assertEquals(labels.last(), (ClarifyReply.of("last", clarify, isQ) as ClarifyReply.Picked).choice.label)
        assertEquals("Ravi Shankar", (ClarifyReply.of("the shankar one", clarify, isQ) as ClarifyReply.Picked).choice.label)
        assertEquals("Ravi Menon", (ClarifyReply.of("ravi menon", clarify, isQ) as ClarifyReply.Picked).choice.label)
        assertEquals(ClarifyReply.NewQuestion, ClarifyReply.of("how much did I spend last month", clarify, isQ))
        assertEquals(ClarifyReply.Unclear, ClarifyReply.of("hmm not sure", clarify, isQ))
    }

    @Test fun theTranscriptAllAreSameAnswersForThePersonNeverTheMonthsTotal() = runTest {
        val l = ledger(rows(ravi))
        // A model that, given "All are same" as a fresh question, would drop the payee: it must never be asked.
        val nano = FakeModel(Source.Nano, mutableListOf("""{"v":1,"intent":"total","measure":"spending","period":{"named":"last_month"}}"""))
        val interpreter = Interpreter(listOf(nano))
        val first = AskPipeline.run("How much exchange take place between me and ravi last month??", null, today, l, interpreter).toList()
        val clarify = (first.last() as AskEvent.Finished).outcome as Outcome.Clarify
        var remembered: Set<String>? = null
        val reply = AskPipeline.run("All are same", null, today, l, interpreter, pending = clarify, samePerson = { remembered = it }).toList()
        val a = ((reply.last() as AskEvent.Finished).outcome as Outcome.Answered).answer
        assertEquals(0, nano.prompts.size)
        assertEquals(Measure.Exchange, a.query.measure)
        assertEquals(3, remembered?.size)
        // Sent 700 + 300, received 200: the three spellings' money, both ways, for November.
        assertEquals(Figure.Money(-800_00, signed = true), a.figure)
        assertTrue(a.sentence, a.sentence.startsWith("With ") && a.sentence.contains("you sent ₹1,000 and received ₹200"))
        // Remembered: the same question is not asked again.
        val again = Executor.run(AskQuery(Intent.Total, Measure.Exchange, Period.Named(NamedPeriod.LastMonth), filters = Filters(payees = listOf("ravi"))), ledger(rows(ravi), aliases = listOf(remembered!!)))
        assertTrue(again is Outcome.Answered)
        assertTrue(Present.blocks((again as Outcome.Answered).answer, ledger(rows(ravi), aliases = listOf(remembered!!))).any { it is Block.SamePerson && it.text.startsWith("Counting 3 spellings as one person") })
        // With Asha's four spellings nothing is even asked: they are one person by spelling.
        val asha = AskPipeline.run("How much exchange take place between me and asha last month??", null, today, l, interpreter).toList()
        assertTrue((asha.last() as AskEvent.Finished).outcome is Outcome.Answered)
    }

    @Test fun anUnclearReplyIsAskedAgainWithNoFigureAndNoModel() = runTest {
        val l = ledger(rows(ravi))
        val nano = FakeModel(Source.Nano, mutableListOf())
        val clarify = Executor.run(AskQuery(Intent.Total, Measure.Exchange, Period.Named(NamedPeriod.LastMonth), filters = Filters(payees = listOf("ravi"))), l) as Outcome.Clarify
        val e = AskPipeline.run("hmm not sure", null, today, l, Interpreter(listOf(nano)), pending = clarify).toList()
        val o = (e.last() as AskEvent.Finished).outcome as Outcome.Clarify
        assertEquals(ClarifyReply.AGAIN, o.question); assertEquals(clarify.choices, o.choices)
        assertEquals(0, nano.prompts.size)
    }

    // ---- b. a model may not drop what the owner asked about ----

    @Test fun aContentlessReplyWithNothingOpenNeverYieldsAFigure() = runTest {
        val nano = FakeModel(Source.Nano, mutableListOf("""{"v":1,"intent":"total","measure":"spending","period":{"named":"last_month"}}"""))
        val prev = AskQuery(Intent.Total, Measure.Exchange, Period.Named(NamedPeriod.LastMonth), filters = Filters(payees = listOf("ravi")))
        for (t in listOf("All are same", "ok", "that one", "yes"))
            assertTrue(t, Interpreter(listOf(nano)).interpret(t, prev, today) is Interpreter.NotRead)
        assertEquals(0, nano.prompts.size)
    }

    @Test fun aFollowUpReadByAModelKeepsThePayeeUnlessTheOwnerTakesItAway() {
        val prev = AskQuery(Intent.Total, Measure.Exchange, Period.Named(NamedPeriod.LastMonth), filters = Filters(payees = listOf("ravi")))
        val dropped = AskQuery(Intent.Total, Measure.Spending, Period.Named(NamedPeriod.ThisMonth))
        assertEquals(listOf("ravi"), Guard.amend(prev, dropped, "and this month, how much did i spend")!!.filters.payees)
        assertEquals(emptyList<String>(), Guard.amend(prev, dropped, "and overall this month")!!.filters.payees)
        assertEquals(Period.Named(NamedPeriod.LastMonth), Guard.amend(prev, AskQuery(Intent.List, Measure.Spending), "show those")!!.period)
    }

    @Test fun aFreshQuestionNamingAPayeeIsRefusedWhenTheModelDropsIt() = runTest {
        val l = ledger(rows(ravi))
        val known = Rules.Known.of(l)
        // Rules can't read it; the model drops "menon" twice.
        val wrong = """{"v":1,"intent":"total","measure":"spending","period":{"named":"last_month"}}"""
        val nano = FakeModel(Source.Nano, mutableListOf(wrong, wrong))
        val r = Interpreter(listOf(nano)).interpret("what did menon cost me in the evenings lately", null, today, known)
        assertEquals(Interpreter.NotRead(listOf(Interpreter.COULD_NOT)), r)
        assertEquals(2, nano.prompts.size)
        assertTrue(nano.prompts[1].contains("menon"))
        assertTrue(Guard.uncovered("what did menon cost me", AskQuery(Intent.Total, Measure.Spending, filters = Filters(payees = listOf("menon"))), known).isEmpty())
        assertNull(Guard.uncovered("what did i spend", AskQuery(Intent.Total, Measure.Spending), known).firstOrNull())
    }
}
