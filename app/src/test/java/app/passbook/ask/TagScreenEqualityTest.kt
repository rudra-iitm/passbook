package app.passbook.ask

import app.passbook.data.Account
import app.passbook.data.TagAnalysis
import app.passbook.ui.Tags
import app.passbook.ui.TxnExtras
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.YearMonth

/**
 * Spending under one of the owner's tags is the figure the tag's own page shows, for each period that page offers, and the figure
 * beside it on the list of tags and on Home's pinned tag. The ledger is a small one written by hand: a trip tagged over three months
 * (once in another spelling), a second tag sharing one payment with it, a refund that carries the tag and one that does not, a
 * friend's share coming in, money back from a shop that no payment was matched to (not received: cash flow keeps it apart from money
 * in), and tagged rows that must stay out: one on an account left out of spending, one not counted, one that only moves money between
 * the owner's accounts. Invented names and amounts; today is 15 December 2026.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class TagScreenEqualityTest {
    private lateinit var b: ScreenBook
    private val today = LocalDate.of(2026, 12, 15)
    private val eating = 3L; private val transport = 4L; private val shopping = 5L; private val health = 6L; private val ownTransfer = 9L; private val travel = 13L; private val otherIncome = 17L
    private val refundCategory = 11L
    /** The owner's tags as the phone keeps them, by transaction: what the Tags pages and the Ask screen are both handed. */
    private val extras = LinkedHashMap<Long, TxnExtras.Extra>()

    @Before fun open() { b = ScreenBook() }
    @After fun close() { b.close() }

    private fun day(m: Int, d: Int) = LocalDate.of(2026, m, d)
    private fun tag(id: Long, vararg tags: String): Long { extras[id] = TxnExtras.Extra(tags = tags.toList()); return id }

    private suspend fun ledger(): Ledger {
        b.open(Account(1, "Juniper Bank Savings", "bank", "5512", 52_900_00, b.at(day(12, 14)), "alert email", null),
            Account(2, "Larch Card", "card", "8043", -18_240_00, b.at(day(12, 14)), "alert email", null),
            Account(3, "Pebble Wallet", "bank", "0077", 900_00, b.at(day(12, 1)), "you", null, countInSpend = false))
        // The trip. October: the flight. November: the stay, a deposit that came back in December (untagged), meals, one part-refunded.
        tag(b.add(2, day(10, 20), -8_400_00, "Coastline Air", travel), "Goa trip")
        tag(b.add(2, day(11, 14), -12_600_00, "Sandbar Stays", travel), "Goa trip")
        b.refund(2, day(12, 2), 3_000_00, "Sandbar Stays", tag(b.add(2, day(11, 10), -3_000_00, "Sandbar Stays", travel), "Goa trip"))
        tag(b.add(1, day(11, 15), -1_850_50, "Shack 21", eating), "Goa trip")
        tag(b.refund(1, day(11, 18), 200_00, "Shack 21", tag(b.add(1, day(11, 16), -640_00, "Shack 21", eating), "Goa trip")), "Goa trip")
        tag(b.add(1, day(11, 14), -700_00, "Pet Taxi", travel), "Goa trip", "Dog")
        // December: the last of it, the tag typed in small letters once, and a friend's share coming in.
        tag(b.add(1, day(12, 1), -900_00, "Palm Scooters", transport), "goa trip")
        tag(b.add(2, day(12, 2), -1_275_75, "Driftwood Crafts", shopping), "Goa trip")
        tag(b.add(1, day(12, 3), 5_000_00, "Kabir N", otherIncome), "Goa trip")
        tag(b.add(2, day(12, 9), 350_00, "Driftwood Crafts", refundCategory), "Goa trip")        // money back, no payment matched to it
        // Tagged, and out of every figure: on the wallet, not counted, and a move between the owner's own accounts.
        tag(b.add(3, day(11, 15), -300_00, "Shack 21", eating), "Goa trip")
        tag(b.add(2, day(11, 21), -4_000_00, "Sandbar Stays", travel), "Goa trip").also { b.notCounted(it) }
        tag(b.add(1, day(11, 13), -2_000_00, "Pebble Wallet", ownTransfer, source = "transfer"), "Goa trip")
        // The dog.
        tag(b.add(1, day(12, 5), -1_400_00, "Paws Clinic", health), "Dog")
        tag(b.add(2, day(11, 7), -2_250_00, "Kibble Barn", shopping), "Dog")
        // Untagged.
        b.add(1, day(12, 6), -480_00, "Shack 21", eating); b.add(2, day(11, 9), -3_300_00, "Coastline Air", travel)
        // As the Ask screen builds it: the tags of every transaction that has any.
        return Ledger(b.rows(), b.accounts(), today, tags = extras.mapValues { it.value.tags }.filterValues { it.isNotEmpty() }, titles = emptyMap())
    }

    /** The tag's page: its rows as the page takes them, for the period chosen on it. */
    private suspend fun page(tag: String) = TagAnalysis.input(b.rows(), Tags.byId(extras), tag, Tags.outOfSpend(b.accounts()))

    private fun under(tag: String) = Filters(tags = listOf(tag), tagExact = true)
    private fun ask(l: Ledger, tag: String, m: Measure, p: Period) = Executor.ask(AskQuery(Intent.Total, m, p, filters = under(tag)), l)

    /** The period Ask is asked about for each choice on the tag's page. */
    private fun periodOf(p: TagAnalysis.Period): Period = when (p) {
        TagAnalysis.Period.ThisMonth -> Period.Named(NamedPeriod.ThisMonth)
        TagAnalysis.Period.LastMonth -> Period.Named(NamedPeriod.LastMonth)
        TagAnalysis.Period.ThreeMonths -> Period.LastMonths(3)
        TagAnalysis.Period.ThisYear -> Period.Named(NamedPeriod.ThisYear)
        TagAnalysis.Period.All -> Period.Named(NamedPeriod.All)
    }

    @Test fun spendUnderATagIsTheTagPagesFigureForEveryPeriodItOffers() = runBlocking {
        val l = ledger()
        for (tag in listOf("Goa trip", "Dog")) {
            val input = page(tag)
            for (choice in TagAnalysis.Period.entries) {
                val range = TagAnalysis.range(choice, today)
                val f = TagAnalysis.figures(input.rows, range)
                val p = periodOf(choice)
                val what = "$tag, ${choice.label}"
                val spent = ask(l, tag, Measure.Spending, p)
                assertEquals("$what: spent", f.spentMinor, spent.paise)
                assertEquals("$what: payments", f.payments, (Executor.ask(AskQuery(Intent.Count, Measure.Spending, p, filters = under(tag)), l).answered.figure as Figure.Count).n)
                assertEquals("$what: refunded and taken off", f.refundsMinor, spent.answered.rows.filter { it.amountMinor > 0 }.sumOf { it.amountMinor })
                assertEquals("$what: received", f.receivedMinor, ask(l, tag, Measure.Income, p).paise)
                // The page's net is spent less received; Ask's is money in less money out, the same sum the other way up.
                assertEquals("$what: net", -f.netMinor, ask(l, tag, Measure.Net, p).paise)
                // The page's split by category.
                val shares = TagAnalysis.breakdown(input.rows, range, TagAnalysis::categoryOf).filter { it.minor > 0 }
                val top = Executor.ask(AskQuery(Intent.Top, Measure.Spending, p, filters = under(tag), by = GroupBy.Category, n = 50), l).answered
                assertEquals("$what: by category", shares.map { it.name to it.minor }.toSet(), top.items.map { it.label to it.minor }.toSet())
                // Every row the page lists for the period that Ask counts, and no other.
                val listed = TagAnalysis.groups(input.rows, range).flatMap { it.rows }.filter { TagAnalysis.isSpent(it) }
                assertEquals("$what: rows", listed.map { it.id }.sorted(), spent.answered.rows.map { it.id }.sorted())
            }
            // Month by month, as the page's chart and table have it.
            for (line in TagAnalysis.months(input.rows, today)) {
                assertEquals("$tag ${line.month}", line.spentMinor, ask(l, tag, Measure.Spending, Period.Month(line.month)).paise)
                assertEquals("$tag ${line.month} received", line.receivedMinor, ask(l, tag, Measure.Income, Period.Month(line.month)).paise)
            }
        }
        // The trip was spent on, came back in part, and was shared: the figures above were not all nothing.
        val trip = TagAnalysis.figures(page("Goa trip").rows, TagAnalysis.range(TagAnalysis.Period.All, today))
        assertTrue(trip.spentMinor > 0 && trip.receivedMinor > 0 && trip.refundsMinor > 0)
        // Received is the friend's ₹5,000 alone, as Ask's money in and the cash-flow page have it; the ₹350 back is its own figure.
        assertEquals(5_000_00L, trip.receivedMinor)
        assertEquals(350_00L, trip.backMinor)
        assertEquals(5_000_00L, ask(l, "Goa trip", Measure.Income, Period.Named(NamedPeriod.All)).paise)
        assertEquals(350_00L, ask(l, "Goa trip", Measure.Refunds, Period.Named(NamedPeriod.ThisMonth)).answered.rows.filter { app.passbook.data.Spending.isUnmatchedRefund(it) }.sumOf { it.amountMinor })
        assertEquals("the wallet's row and the one not counted are left out", 2, page("Goa trip").leftOut)
    }

    @Test fun theListOfTagsAndHomesPinnedTagSayWhatAskSays() = runBlocking {
        val l = ledger()
        val out = Tags.outOfSpend(b.accounts())
        val summaries = TagAnalysis.summaries(b.dao.allTxns().first().filter { (it.accountName to it.masked) !in out }, Tags.byId(extras), today, skip = setOf(TxnExtras.BOOKMARK))
        assertEquals(setOf("Goa trip", "Dog"), summaries.map { it.name }.toSet())
        for (s in summaries) {
            assertEquals("${s.name} this month", s.thisMonth, ask(l, s.name, Measure.Spending, Period.Named(NamedPeriod.ThisMonth)).paise)
            assertEquals("${s.name} last month", s.lastMonth, ask(l, s.name, Measure.Spending, Period.Named(NamedPeriod.LastMonth)).paise)
            // The spark: each of the last six months, oldest first.
            val months = (5 downTo 0).map { YearMonth.from(today).minusMonths(it.toLong()) }
            assertEquals("${s.name} six months", s.spark, months.map { ask(l, s.name, Measure.Spending, Period.Month(it)).paise })
            // Home's pinned tag: this month's figure for the tag.
            val pinned = TagAnalysis.figures(TagAnalysis.input(b.rows(), Tags.byId(extras), s.name, out).rows, TagAnalysis.range(TagAnalysis.Period.ThisMonth, today))
            assertEquals("${s.name} pinned", pinned.spentMinor, ask(l, s.name, Measure.Spending, Period.Named(NamedPeriod.ThisMonth)).paise)
        }
        // "Top tags" for a month ranks the same figures.
        for (m in listOf(YearMonth.of(2026, 12), YearMonth.of(2026, 11))) {
            val top = Executor.ask(AskQuery(Intent.Top, Measure.Spending, Period.Month(m), by = GroupBy.Tag, n = 50), l).answered
            val listed = summaries.associate { it.name to it.spark[it.spark.size - 1 - (YearMonth.from(today).monthValue - m.monthValue)] }.filterValues { it > 0 }
            assertEquals("top tags $m", listed, top.items.associate { it.label to it.minor!! })
        }
    }

    /** The same question as it is typed, and as full context asks it through a tool. */
    @Test fun typedAndToolQuestionsUnderATagAgreeToo() = runBlocking {
        val l = ledger()
        val f = TagAnalysis.figures(page("Goa trip").rows, TagAnalysis.range(TagAnalysis.Period.LastMonth, today))
        val typed = (Rules.parse("how much did I spend on goa trip last month", today, Rules.Known.of(l)) as Rules.Understood).query
        // "trip" is also a word for Travel: here it is the owner's tag, and no category is read into it.
        assertEquals(listOf("goa trip"), typed.filters.tags.map { it.lowercase() })
        assertTrue(typed.filters.categories.isEmpty())
        assertEquals(f.spentMinor, Executor.ask(typed, l).paise)
        assertEquals(f.spentMinor, figureOf(tool(l, "query_total", JSONObject().put("period", JSONObject().put("month", "2026-11")).put("filters", JSONObject().put("tag", JSONArray().put("Goa trip"))))))
    }
}
