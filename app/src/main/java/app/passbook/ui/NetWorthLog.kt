package app.passbook.ui

import app.passbook.PassbookApp
import app.passbook.data.MoneyTime
import app.passbook.data.NetWorthDay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * The record of net worth, one line a day ([NetWorthDay]), and what is read off it: how much net worth changed since the last
 * recorded day and since the month began, and the line the net worth page draws. A line is written whenever the figure may have
 * moved: after the daily prices come in, after a sync, and when the app is opened.
 */
object NetWorthLog {
    /** What the page's line can show. */
    enum class Line(val label: String, val title: String) { Net("Net worth", "Net worth over time"), Assets("Assets", "What you have, over time"), Owed("Owed", "What you owe, over time") }

    /**
     * Under the figure on the first day of the record. Not "the first day on record": the chart may already show earlier days,
     * filled in from bank balances and statements, and those leave out card debt, so no change is counted from them.
     */
    const val FIRST_DAY = "Daily records start today, so the change from one day to the next shows from tomorrow."

    /** A change in net worth since the end of [since]. */
    data class Change(val since: LocalDate, val minor: Long)

    /**
     * The line for [day] from net worth as it stands, in the figures the page shows. Null when there is no figure to keep: no
     * balance is known, nothing is held at all, or investments are not read or not valued yet. A line short of the investments
     * would be drawn later as a fall that never happened.
     */
    fun dayOf(n: NetWorth, day: LocalDate, at: Long): NetWorthDay? {
        if (!n.ready || n.balanceUnknown || n.investedFigureMinor == null) return null
        if (n.bankParts.isEmpty() && n.owedParts.isEmpty() && n.shown.heldOnCardsMinor == 0L && n.investedShownMinor == 0L && n.shown.providentMinor == 0L) return null
        return NetWorthDay(day.toString(), n.bankShownMinor, n.fundsShownMinor, n.sharesShownMinor, n.shown.heldOnCardsMinor, n.owedShownMinor, at, n.shown.providentMinor)
    }

    private fun dayOf(d: NetWorthDay): LocalDate? = runCatching { LocalDate.parse(d.day) }.getOrNull()

    /** Against the last day recorded before [today]; null on the first day there is a record. */
    fun sinceLast(days: List<NetWorthDay>, today: LocalDate, netNowMinor: Long): Change? =
        days.mapNotNull { d -> dayOf(d)?.takeIf { it.isBefore(today) }?.let { it to d } }.maxByOrNull { it.first }?.let { (day, d) -> Change(day, netNowMinor - d.netMinor) }

    /**
     * Against the last day recorded before this month began; when last month has no record, against the first day recorded
     * this month. Null when that leaves nothing before [today] to compare with.
     */
    fun thisMonth(days: List<NetWorthDay>, today: LocalDate, netNowMinor: Long): Change? {
        val first = today.withDayOfMonth(1)
        val dated = days.mapNotNull { d -> dayOf(d)?.takeIf { it.isBefore(today) }?.let { it to d } }.sortedBy { it.first }
        val base = dated.lastOrNull { it.first.isBefore(first) } ?: dated.firstOrNull() ?: return null
        return Change(base.first, netNowMinor - base.second.netMinor)
    }

    /** The change and the day it is counted from, as the pill under the figure reads: "▲ ₹1,500" and "since 10 Dec". */
    fun words(c: Change): Pair<String, String> = BankChange.words(c.minor) to "since ${Dates.dayMonth(c.since.atTime(12, 0).atZone(MoneyTime.zone).toInstant().toEpochMilli())}"

    /** One point per recorded day, at that day's evening. */
    fun points(days: List<NetWorthDay>, line: Line, zone: ZoneId = MoneyTime.zone): List<TrendPoint> = days.mapNotNull { d ->
        val day = dayOf(d) ?: return@mapNotNull null
        TrendPoint(day.atTime(18, 0).atZone(zone).toInstant().toEpochMilli(), when (line) { Line.Net -> d.netMinor; Line.Assets -> d.assetsMinor; Line.Owed -> d.owedMinor })
    }.sortedBy { it.at }

    /**
     * Days before the record began ([first] is its first day, null when there is none), as far as they can be known: the bank
     * balance at the close of each day it moved ([bankDaily]) plus the total of the newest holdings statement dated on or before
     * that day ([statements]). What cards were owed on those days is not known, so it is not in these points, and the page says so.
     */
    fun earlier(first: LocalDate?, bankDaily: List<TrendPoint>, statements: List<TrendPoint>, zone: ZoneId = MoneyTime.zone): List<TrendPoint> {
        val held = statements.sortedBy { it.at }
        return bankDaily.sortedBy { it.at }.mapNotNull { p ->
            val day = Instant.ofEpochMilli(p.at).atZone(zone).toLocalDate()
            if (first != null && !day.isBefore(first)) return@mapNotNull null
            val endOfDay = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            TrendPoint(day.atTime(18, 0).atZone(zone).toInstant().toEpochMilli(), p.value + (held.lastOrNull { it.at < endOfDay }?.value ?: 0L))
        }
    }

    /** The points of one line, and the first recorded day when days before it were filled in ([earlier]); null when none were. */
    class Series(val points: List<TrendPoint>, val filledBefore: LocalDate?)

    /**
     * The line the page draws: days before the record began, filled in as far as they can be; then each recorded day before
     * [today]; then the figure on screen now. Today's stored line is left out, since the figure on screen is today's and may
     * have moved since it was stored. What was owed on days before the record began is not known, so that line has none of them.
     */
    fun series(days: List<NetWorthDay>, line: Line, today: LocalDate, nowMinor: Long, nowAt: Long, bankDaily: List<TrendPoint>, statements: List<TrendPoint>, zone: ZoneId = MoneyTime.zone): Series {
        val past = days.filter { d -> dayOf(d)?.isBefore(today) == true }
        val first = past.mapNotNull { dayOf(it) }.minOrNull()
        val before = if (line == Line.Owed) emptyList() else earlier(first ?: today, bankDaily, statements, zone)
        // With no day recorded before today, the filled-in days run up to today, and the page says so: they are not days it showed.
        return Series(before + points(past, line, zone) + TrendPoint(nowAt, nowMinor), (first ?: today).takeIf { before.isNotEmpty() })
    }

    /** Each card and what is owed on it ([CardBalance.owedMinor]); null where the card's balance is not known. */
    fun owed(accounts: List<app.passbook.data.Account>): List<Pair<app.passbook.data.Account, Long?>> =
        accounts.filter { it.kind == "card" }.map { it to it.balanceMinor?.let(CardBalance::owedMinor) }

    /**
     * Works out net worth as it stands, exactly as the net worth page does ([NetWorth.assemble]), and keeps it as today's line.
     * Never throws except for cancellation: the record is a convenience on top of whatever it runs after.
     */
    suspend fun take(host: PassbookApp, today: LocalDate = MoneyTime.today(), at: Long = System.currentTimeMillis()) {
        try {
            val dao = host.db.dao(); val sdao = host.statements.dao()
            val n = NetWorth.assemble(
                dao.accounts().first(), emptyList(), sdao.latestHoldingsNow(), sdao.latestHoldingsDoc().first(), dao.fundBuys().first(), host.db.priceDao().pricesNow(),
                HeldValues.all.value, today, app.passbook.statements.HoldingNames.names.value, sdao.epfNow(),
            )
            dayOf(n, today, at)?.let { host.db.netWorthDao().put(it) }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { app.passbook.ErrorLog.note("Net worth was not recorded for the day", e) }
    }
}
