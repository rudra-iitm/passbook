package app.passbook.ask

import app.passbook.data.Spending
import app.passbook.ui.Masked
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.time.Instant
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

/**
 * What Gemini is told about the owner's money once, at the start of a full-context conversation, so it can tell "sushant" from "office
 * travel" from "my salary account" by itself: the owner's own names and the shape of their records, with a few headline figures that
 * the app worked out with the screens' own rules. Built here, purely, from the [Ledger]; every text in it is then cut by
 * [AskPrivacy.redact] before it is sent. Account numbers appear only as their last four digits. Never in it: statement text, email
 * text, the Gemini key, Gmail tokens or statement passwords (none of them is in a [Ledger] to begin with).
 *
 * Kept under [MAX_CHARS] (about 6,000 tokens) by trimming the longest lists first.
 */
object ContextPack {
    const val MAX_CHARS = 24_000
    /** How far back "top payees" looks. */
    const val PAYEE_MONTHS = 6L
    const val MONTHS = 3

    /** Rupees as a JSON number: whole rupees when whole, otherwise with paise. */
    fun rupees(minor: Long): Any = if (minor % 100 == 0L) minor / 100 else BigDecimal(minor).movePointLeft(2)

    fun build(ledger: Ledger, owner: String? = null): JSONObject {
        val full = assemble(ledger, owner, Limits())
        if (full.toString().length <= MAX_CHARS) return full
        // Trim, longest lists first, until it fits.
        for (l in listOf(Limits(payees = 40, titles = 25, tags = 40), Limits(payees = 30, titles = 15, tags = 30, routines = 20), Limits(payees = 20, titles = 10, tags = 20, routines = 10, categoryLines = 6),
            Limits(payees = 12, titles = 5, tags = 12, routines = 6, categoryLines = 4, ownCategories = 30, holdings = 5), Limits(payees = 6, titles = 0, tags = 6, routines = 3, categoryLines = 3, ownCategories = 12, holdings = 3, accounts = 12))) {
            val p = assemble(ledger, owner, l)
            if (p.toString().length <= MAX_CHARS) return p
        }
        return assemble(ledger, owner, Limits(payees = 3, titles = 0, tags = 3, routines = 0, categoryLines = 2, ownCategories = 5, holdings = 0, accounts = 6))
    }

    data class Limits(val payees: Int = 50, val titles: Int = 40, val tags: Int = 60, val routines: Int = 30, val categoryLines: Int = 12, val ownCategories: Int = 80, val holdings: Int = 10, val accounts: Int = 30)

    private fun day(ms: Long, ledger: Ledger) = Instant.ofEpochMilli(ms).atZone(ledger.zone).toLocalDate()

    private fun assemble(ledger: Ledger, owner: String?, lim: Limits): JSONObject {
        val o = JSONObject()
        val today = ledger.today
        o.put("today", today.toString()).put("weekday", today.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)).put("timezone", "Asia/Kolkata (Indian time)")
        owner?.trim()?.takeIf { it.isNotEmpty() }?.let { o.put("owner", it) }
        o.put("currency", "INR (₹); amounts in this pack and in tool results are rupees")
        val rows = ledger.rows
        o.put("records", JSONObject().put("first_day", ledger.firstDay?.toString() ?: JSONObject.NULL)
            .put("last_day", rows.maxOfOrNull { it.postedAt }?.let { day(it, ledger).toString() } ?: JSONObject.NULL)
            .put("transactions", rows.size).put("not_counted", ledger.notCounted.size))

        o.put("accounts", JSONArray().also { a ->
            ledger.accounts.take(lim.accounts).forEach { acc ->
                a.put(JSONObject().put("name", acc.name).put("kind", acc.kind).put("last4", Masked.digits(acc.masked).takeLast(4))
                    .put("balance", acc.balanceMinor?.let(::rupees) ?: JSONObject.NULL)
                    .put("as_of", acc.balanceAsOf?.let { day(it, ledger).toString() } ?: JSONObject.NULL)
                    .put("counts_in_spending", acc.countInSpend))
            }
        })

        val book = ledger.categories
        o.put("categories", JSONObject().put("built_in", JSONArray(Vocab.categories))
            .put("own", JSONArray().also { a -> book.own.take(lim.ownCategories).forEach { c ->
                a.put(JSONObject().put("name", c.name).put("kind", book.kindOf(c.id) ?: c.kind).also { j -> book.parentOf(c.id)?.let { p -> j.put("inside", book.name(p)) } })
            } }))

        fun counted(m: Map<String, Int>, n: Int, key: String) = JSONArray().also { a -> m.entries.sortedByDescending { it.value }.take(n).forEach { (k, v) -> a.put(JSONObject().put(key, k).put("payments", v)) } }
        val ids = rows.map { it.id }.toSet()
        val tagCounts = LinkedHashMap<String, Int>()
        ledger.tags.filterKeys { it in ids }.values.flatten().forEach { t -> val k = tagCounts.keys.firstOrNull { it.equals(t, ignoreCase = true) } ?: t; tagCounts[k] = (tagCounts[k] ?: 0) + 1 }
        o.put("tags", counted(tagCounts, lim.tags, "name"))
        if (lim.titles > 0) {
            val titleCounts = LinkedHashMap<String, Int>()
            ledger.titles.filterKeys { it in ids }.values.forEach { t -> val k = titleCounts.keys.firstOrNull { it.equals(t, ignoreCase = true) } ?: t; titleCounts[k] = (titleCounts[k] ?: 0) + 1 }
            o.put("titles", counted(titleCounts, lim.titles, "title"))
        }
        if (lim.routines > 0) o.put("routines", counted(ledger.routines.mapValues { (_, v) -> v.count { it in ids } }, lim.routines, "name"))

        // The payees the owner spends most with over the last six months, with the other spellings counted as the same person.
        val since = YearMonth.from(today).minusMonths(PAYEE_MONTHS - 1).atDay(1)
        val recent = rows.filter { !day(it.postedAt, ledger).isBefore(since) && ledger.counts(it) && Spending.isSpend(it) }
        val all = Resolver.payees(rows)
        val names = all.associate { it.key to it.name }
        val groups = Spellings.group(all, ledger.aliases(), ledger.apart())
        val spentBy = recent.groupBy { Resolver.payeeKey(it) }.filterKeys { it != null }.mapValues { (_, l) -> -l.sumOf { it.amountMinor } to l.size }
        val people = groups.mapNotNull { g ->
            val keys = g.map { it.key }
            val spent = keys.sumOf { spentBy[it]?.first ?: 0L }; val n = keys.sumOf { spentBy[it]?.second ?: 0 }
            if (n == 0) null else Triple(g, spent, n)
        }.sortedByDescending { it.second }.take(lim.payees)
        o.put("top_payees_last_6_months", JSONArray().also { a ->
            people.forEach { (g, spent, n) ->
                val j = JSONObject().put("name", Spellings.nameOf(g)).put("payments", n).put("spent", rupees(spent))
                if (g.size > 1) j.put("also_written_as", JSONArray(g.map { it.name }.filter { it != Spellings.nameOf(g) }.distinct().take(5)))
                a.put(j)
            }
        })
        // Spellings the owner has said are one person, beyond those already shown together above.
        val said = ledger.aliases().map { s -> s.mapNotNull { names[it] }.distinct() }.filter { it.size > 1 }.take(20)
        if (said.isNotEmpty()) o.put("same_person", JSONArray(said.map { JSONArray(it) }))

        ledger.bills?.let { b ->
            o.put("bills", JSONArray().also { a ->
                (b.overdue + b.upcoming + b.paid).take(20).forEach { s ->
                    a.put(JSONObject().put("name", s.bill.name).put("expected", rupees(s.bill.expectedAmountMinor)).put("status", s.status.word).put("due", s.dueDate.toString()).put("cadence", s.bill.cadence))
                }
            })
        }
        ledger.holdings?.let { h ->
            o.put("holdings", JSONObject().put("count", h.size)
                .put("value", rupees(app.passbook.ui.Rounded.total(h.mapNotNull { it.valueMinor }))).put("not_valued", h.count { it.valueMinor == null })
                // Holdings in the value at a price older than today's: how many, and the oldest price's day, so it can be said.
                .also { j -> h.filter { it.valueMinor != null && it.olderPriceAsOf != null }.takeIf { it.isNotEmpty() }?.let { old -> j.put("older_prices", JSONObject().put("count", old.size).put("as_of", old.minOf { it.olderPriceAsOf!! }.toString())) } }
                .also { j -> if (lim.holdings > 0) j.put("largest", JSONArray().also { a -> h.sortedByDescending { it.valueMinor ?: 0L }.take(lim.holdings).forEach { x -> a.put(JSONObject().put("name", x.name).put("value", x.valueMinor?.let(::rupees) ?: JSONObject.NULL)) } }) })
        }
        // Net worth as Home and the net worth page draw it ([app.passbook.ui.NetWorthShown]): the parts as their tiles read and the
        // total as those parts added up. A part with no figure on the screens is null here, never 0: funds held and none valued, or
        // no balance known (then the total is null too).
        ledger.netWorth?.let { n ->
            val tiles = n.tiles().toMap()
            fun part(label: String): Any = tiles[label]?.let(::rupees) ?: JSONObject.NULL
            o.put("net_worth", JSONObject().put("bank", part(app.passbook.ui.NetWorthShown.IN_BANK)).put("invested", part(app.passbook.ui.NetWorthShown.INVESTED))
                .put("cards_owed", part(app.passbook.ui.NetWorthShown.ON_CARDS))
                .also { j -> if (n.shown.heldOnCardsMinor != 0L) j.put("held_on_cards", rupees(n.shown.heldOnCardsMinor)) }
                .also { j -> if (n.investedFigureMinor == null) j.put("investments_not_valued", n.notValued) }
                .put("total", if (n.balanceUnknown) JSONObject.NULL else rupees(n.totalShownMinor)).put("accounts_without_balance", n.unknown))
        }

        // The last three months as Home and the breakdown count them: worked out by the executor, so they equal the screens.
        o.put("months", JSONArray().also { a ->
            for (i in 0 until MONTHS) {
                val m = YearMonth.from(today).minusMonths(i.toLong())
                val p = Period.Month(m)
                fun total(measure: Measure) = ((Executor.run(AskQuery(Intent.Total, measure, p), ledger) as? Outcome.Answered)?.answer?.figure as? Figure.Money)?.minor ?: 0L
                val top = (Executor.run(AskQuery(Intent.Top, Measure.Spending, p, by = GroupBy.Category, n = lim.categoryLines), ledger) as? Outcome.Answered)?.answer?.items.orEmpty()
                a.put(JSONObject().put("month", m.toString()).put("partial", i == 0).put("spending", rupees(total(Measure.Spending))).put("money_in", rupees(total(Measure.Income)))
                    .put("invested", rupees(total(Measure.Invested)))
                    .put("spending_by_category", JSONObject().also { j -> top.forEach { it.minor?.let { v -> j.put(it.label, rupees(v)) } } }))
            }
        })
        ledger.coverage?.let { cov ->
            o.put("statements", JSONArray().also { a -> cov.forEach { c -> a.put(JSONObject().put("account", Resolver.label(c.account).let { l -> AskPrivacy.redact(l) }).put("coverage", c.result.caption)) } })
        }
        return o
    }
}
