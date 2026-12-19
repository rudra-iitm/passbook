package app.passbook.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.passbook.PassbookApp
import app.passbook.data.FundBuy
import app.passbook.data.MoneyTime
import app.passbook.data.PassbookDao
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * The money that pays for a goal: the funds and shares set aside for it, the SIPs that pay into it, a bank balance shared with
 * goals due earlier, and money kept where Passbook cannot see it. Pure, so it is tested; [rememberGoalMoney] feeds it.
 */
object GoalMoney {
    private val byDay = java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.ENGLISH)
    /** A fund or share that can be set aside for a goal. [key] is its [HoldingKey]; [valueMinor] its worth at the latest price. */
    data class Fundable(val key: String, val name: String, val valueMinor: Long)

    /** A monthly instalment found in the fund purchases ([app.passbook.data.FundKinds.sips]). [stopped]: none for over 40 days. */
    data class Sip(val scheme: String, val monthlyMinor: Long, val stopped: Boolean)

    /** Where a goal's money comes from today. [missing]: funds or shares set aside for it that the latest statement no longer lists. */
    data class Funding(val fromHoldingsMinor: Long, val fromSavedMinor: Long, val fromBankMinor: Long, val missing: Int) {
        val totalMinor: Long get() = fromHoldingsMinor + fromSavedMinor + fromBankMinor
    }

    /** [Look]: something set aside for it has gone (a stopped SIP, a fund no longer held), so the figure needs a look. */
    enum class State { Reached, OnCourse, Behind, NoPlan, Late, Look }

    /** [projectedMinor]: what it holds plus its SIPs until its date, before any growth. [gapMinor]: more needed each month to close the gap. */
    data class Course(val state: State, val projectedMinor: Long, val gapMinor: Long, val sipMonthlyMinor: Long)

    /** Funds bought on a monthly rhythm, each with whether it is still going. A SIP with no instalment for 40 days has stopped. */
    fun sips(buys: List<FundBuy>, today: LocalDate, zone: ZoneId = MoneyTime.zone): List<Sip> =
        app.passbook.data.FundKinds.sips(buys, zone).map { (scheme, amount) ->
            val last = buys.filter { it.scheme == scheme && it.amountMinor == amount }.maxOfOrNull { it.at }
            val lastDay = last?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
            Sip(scheme, amount, lastDay == null || ChronoUnit.DAYS.between(lastDay, today) > 40)
        }.sortedBy { it.scheme.lowercase() }

    /**
     * Each goal's [Funding]. Goals are filled in the order they fall due: a fund named by two goals counts for the one due first, and
     * the bank balance goes to the earlier goals first, each taking only what its funds and the money kept elsewhere leave to find.
     * [balance] is an account's balance by id, 0 meaning every bank account together.
     */
    fun funding(goals: List<GoalStore.Goal>, held: List<Fundable>, balance: (Long) -> Long): Map<Long, Funding> {
        val value = held.associate { it.key to it.valueMinor }
        val taken = HashSet<String>()
        val pools = HashMap<Long, Long>()
        var total = balance(0L).coerceAtLeast(0)
        val out = HashMap<Long, Funding>()
        for (g in goals.sortedWith(compareBy<GoalStore.Goal> { it.by }.thenBy { it.id })) {
            val mine = g.holdings.filter { it in value && taken.add(it) }
            val fromHoldings = mine.sumOf { value.getValue(it) }
            val missing = g.holdings.count { it !in value }
            val saved = (g.savedMinor ?: 0).coerceAtLeast(0)
            val need = (g.targetMinor - fromHoldings - saved).coerceAtLeast(0)
            val fromBank = if (!g.usesBank) 0L else {
                val pool = if (g.accountId == 0L) total else minOf(pools.getOrPut(g.accountId) { balance(g.accountId).coerceAtLeast(0) }, total)
                minOf(need, pool).also { t -> if (g.accountId != 0L) pools[g.accountId] = pool - t; total -= minOf(t, total) }
            }
            out[g.id] = Funding(fromHoldings, saved, fromBank, missing)
        }
        return out
    }

    /** The SIPs paying into each goal, a month: a SIP named by two goals pays into the one due first. With how many of them stopped. */
    fun sipsInto(goals: List<GoalStore.Goal>, sips: List<Sip>): Map<Long, Pair<Long, Int>> {
        val by = sips.associateBy { it.scheme }
        val taken = HashSet<String>()
        return goals.sortedWith(compareBy<GoalStore.Goal> { it.by }.thenBy { it.id }).associate { g ->
            val mine = g.sips.filter { taken.add(it) }.mapNotNull { by[it] }
            g.id to (mine.filter { !it.stopped }.sumOf { it.monthlyMinor } to (mine.count { it.stopped } + g.sips.count { it !in by }))
        }
    }

    /** Where a goal is heading. On course assumes no growth: what it holds today plus its SIPs until its date. */
    fun course(g: GoalStore.Goal, f: Funding, sipMonthlyMinor: Long, stoppedSips: Int, today: LocalDate): Course {
        val p = GoalStore.progress(g, f.totalMinor, today)
        val projected = sipMonthlyMinor * p.monthsLeft + f.totalMinor
        val gap = if (projected >= g.targetMinor) 0L else (g.targetMinor - projected + p.monthsLeft - 1) / p.monthsLeft
        val state = when {
            p.reached -> State.Reached
            g.by.isBefore(today) -> State.Late
            f.missing > 0 || stoppedSips > 0 -> State.Look
            sipMonthlyMinor == 0L -> State.NoPlan
            projected >= g.targetMinor -> State.OnCourse
            else -> State.Behind
        }
        return Course(state, projected, gap, sipMonthlyMinor)
    }

    /** What is still to be put by for a goal this month, beyond its SIPs: nothing for one reached, late or on course. */
    fun stillThisMonth(g: GoalStore.Goal, f: Funding, c: Course, today: LocalDate): Long = when (c.state) {
        State.Reached, State.Late, State.OnCourse -> 0L
        State.Behind -> c.gapMinor
        State.NoPlan, State.Look -> (GoalStore.progress(g, f.totalMinor, today).perMonthMinor - c.sipMonthlyMinor).coerceAtLeast(0)
    }

    /** A goal's line under its bar. Pure. */
    fun line(g: GoalStore.Goal, f: Funding, c: Course, today: LocalDate): String {
        val p = GoalStore.progress(g, f.totalMinor, today)
        val nothing = f.totalMinor == 0L && c.sipMonthlyMinor == 0L && g.holdings.isEmpty() && g.sips.isEmpty() && !g.usesBank && g.savedMinor == null
        return when (c.state) {
            State.Reached -> if (f.fromBankMinor > 0) "Covered today, partly by a bank balance that is not set aside, so this can change when you spend."
                else "The money set aside for it covers the target. Funds and shares still move with the market."
            State.Late -> "The date has passed with ${Money.plain(p.leftMinor)} to go."
            State.Look -> if (f.missing > 0) "A fund or share set aside for it is not in your latest statement. Open the goal to check what it holds."
                else "A SIP set aside for it looks stopped. Open the goal to check what it holds."
            State.OnCourse -> "Your SIPs of ${Money.plain(c.sipMonthlyMinor)} a month reach the target by ${g.by.format(byDay)}."
            State.Behind -> "Your SIPs leave it ${Money.plain(g.targetMinor - c.projectedMinor)} short. About ${Money.plain(c.gapMinor)} more a month closes that."
            State.NoPlan -> if (nothing) "Nothing is set aside for it yet. Open it to choose funds, SIPs or an account."
                else "${Money.plain(p.leftMinor)} to go: about ${Money.plain(p.perMonthMinor)} a month for ${p.monthsLeft} month${if (p.monthsLeft == 1) "" else "s"}, before any growth."
        }
    }

    /** The figure beside the amounts: a share, "Covered" when a balance that is not set aside covers it. */
    fun figure(g: GoalStore.Goal, f: Funding, c: Course): String =
        if (c.state == State.Reached && f.fromBankMinor > 0) "Covered" else "${percentReached(f.totalMinor, g.targetMinor)}%"

    /** Where the money comes from, in words: "From 2 funds and shares, ₹5,000 a month in SIPs and your bank balance, after goals due earlier." */
    fun from(g: GoalStore.Goal, sipMonthlyMinor: Long, bankWords: String?): String? {
        val parts = buildList {
            if (g.holdings.isNotEmpty()) add(if (g.holdings.size == 1) "1 fund or share" else "${g.holdings.size} funds and shares")
            if (sipMonthlyMinor > 0) add("${Money.plain(sipMonthlyMinor)} a month in SIPs")
            g.savedMinor?.takeIf { it > 0 }?.let { add("${Money.plain(it)} kept elsewhere") }
            if (g.usesBank && bankWords != null) add(bankWords)
        }
        if (parts.isEmpty()) return null
        val joined = if (parts.size == 1) parts[0] else parts.dropLast(1).joinToString(", ") + " and " + parts.last()
        return "From $joined" + (if (g.usesBank) ", after goals due earlier" else "") + "."
    }

    const val ABOUT = "Funds and shares count at their latest price. A fund or a balance set aside for two goals goes to the one due first. On course assumes no growth, so the real figure is likely to be higher."
    const val EMPTY = "Name an amount and a date, then set aside the funds, SIPs or account that pay for it. Passbook keeps the figure up to date as prices and balances change."

    /** Everything a goal's card and the safe-to-spend figure need, for every goal. */
    data class Picture(val held: List<Fundable>, val sips: List<Sip>, val funding: Map<Long, Funding>, val courses: Map<Long, Course>) {
        /** What all goals still need put by this month beyond their SIPs. */
        fun stillThisMonth(goals: List<GoalStore.Goal>, today: LocalDate): Long =
            goals.sumOf { g -> val f = funding[g.id]; val c = courses[g.id]; if (f == null || c == null || g.by.isBefore(today)) 0L else stillThisMonth(g, f, c, today) }
        /** Every SIP still going, a month: they come out of take-home pay whether or not a goal names them. */
        val sipMonthlyMinor: Long get() = sips.filter { !it.stopped }.sumOf { it.monthlyMinor }
    }

    fun picture(goals: List<GoalStore.Goal>, held: List<Fundable>, sips: List<Sip>, balance: (Long) -> Long, today: LocalDate): Picture {
        val f = funding(goals, held, balance)
        val into = sipsInto(goals, sips)
        val courses = goals.associate { g -> val (m, stopped) = into[g.id] ?: (0L to 0); g.id to course(g, f.getValue(g.id), m, stopped, today) }
        return Picture(held, sips, f, courses)
    }
}

/**
 * The goals' picture from what is stored: the latest holdings statement at its latest prices (or, with none, the funds bought by
 * email at their NAVs), the SIPs in the fund purchases, and the bank balances. Null until all of it has loaded.
 */
@Composable
fun rememberGoalMoney(dao: PassbookDao, goals: List<GoalStore.Goal>): GoalMoney.Picture? {
    val host = LocalContext.current.applicationContext as PassbookApp
    val today = remember { MoneyTime.today() }
    val sdao = remember(host) { host.statements.dao() }
    val accounts by remember(dao) { dao.accounts() }.collectAsStateWithLifecycle(null as List<app.passbook.data.Account>?)
    val buys by remember(dao) { dao.fundBuys() }.collectAsStateWithLifecycle(null as List<FundBuy>?)
    val held by remember(sdao) { sdao.latestHoldings() }.collectAsStateWithLifecycle(null as List<app.passbook.statements.Holding>?)
    val heldDoc by remember(sdao) { sdao.latestHoldingsDoc() }.collectAsStateWithLifecycle(null)
    val prices by remember(host) { host.db.priceDao().prices() }.collectAsStateWithLifecycle(null as List<app.passbook.prices.FundPrice>?)
    val entered by HeldValues.all.collectAsStateWithLifecycle()
    return remember(goals, accounts, buys, held, heldDoc, prices, entered) {
        val a = accounts; val b = buys; val h = held; val p = prices
        if (a == null || b == null || h == null || p == null) return@remember null
        val asOn = heldDoc?.periodTo?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val fundables = if (h.isNotEmpty()) h.map { GoalMoney.Fundable(HoldingKey.held(it.isin), it.name, HoldingValue(it, asOn, entered[it.isin]).valueMinor) }
            else app.passbook.prices.Valuation.portfolio(b, p, today).holdings.filter { it.counted }.map { GoalMoney.Fundable(HoldingKey.fund(it.scheme), it.scheme, it.valueMinor ?: 0L) }
        val banks = a.filter { it.kind == "bank" }
        GoalMoney.picture(goals, fundables.sortedByDescending { it.valueMinor }, GoalMoney.sips(b, today), { id -> (if (id == 0L) banks else banks.filter { it.id == id }).mapNotNull { it.balanceMinor }.sum() }, today)
    }
}
