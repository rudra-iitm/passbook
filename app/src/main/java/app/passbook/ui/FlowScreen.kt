package app.passbook.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.passbook.data.CashFlow
import app.passbook.data.HomeDao
import java.time.ZoneId

/** The words a net cash flow figure is qualified with, kept apart from the screens so Home and the cash flow page say the same and it is tested. */
internal object FlowWords {
    /**
     * Said under a net cash flow figure when money went into investments in its period ([HomeDao.invested]). Buying into a fund is a
     * transfer, so it is in neither money in nor money out, and a month in which a lot was put away would otherwise read as money
     * piling up. Null when nothing was invested, when the amount has not been read yet, or when it is too small to read as a rupee:
     * then there is nothing to say and no line is drawn.
     */
    fun investedNote(investedMinor: Long?): String? =
        investedMinor?.takeIf { it > 0 && Money.rupees(it) > 0 }?.let { "${Money.plain(it)} moved into investments is not in this." }

    /**
     * The net figure Home's card and the cash flow page both draw: every part of [CashFlow.netMinor] as it reads, added up
     * ([Rounded.total]), so the figure agrees to the rupee with the ones under it. What was refunded beyond the period's payments is
     * one of the parts: it did arrive, and leaving it out made a period that holds only a refund read as nothing.
     */
    fun shownNet(flow: CashFlow): Long = Rounded.total(flow.inMinor, flow.refundsMinor, flow.refundedBeyondMinor, -flow.outMinor)

    /**
     * Said under the net figure when the period's matched refunds came to more than its payments: the rest is in the net, and no
     * figure under it shows it, so the words do. Null when there is none, or too little to read as a rupee.
     */
    fun beyondNote(refundedBeyondMinor: Long): String? =
        refundedBeyondMinor.takeIf { it > 0 && Money.rupees(it) > 0 }?.let { "${Money.plain(it)} refunded beyond this period's payments is in this." }

    /**
     * Home's small cash flow chart in one sentence. It ends at [shownNetMinor], the net figure drawn beside it: that figure is
     * money in less money out as each of those reads, and the exact net rounded on its own can read a rupee apart from it. A
     * listener then heard one amount where the screen showed another.
     */
    fun homeChart(period: String, firstDay: String?, lastDay: String?, days: Int, shownNetMinor: Long): String = when {
        days <= 0 || firstDay == null || lastDay == null -> "Net cash flow chart, no transactions in $period"
        days == 1 -> "Net cash flow chart, $firstDay, the one day with transactions, ending at ${Money.spoken(shownNetMinor)}"
        else -> "Net cash flow chart, $firstDay to $lastDay, one point for each of $days days with transactions, ending at ${Money.spoken(shownNetMinor)}"
    }
}

/**
 * Cash flow in full, opened from the graph on Home: the running total as a chart you can read with a finger,
 * what came in and went out, each day's net as a bar, and the movements that mattered most.
 */
@Composable
fun FlowScreen(homeDao: HomeDao, periodKey: String, onBack: () -> Unit, openTxn: (Long) -> Unit) {
    val c = LocalPb.current
    val now = remember { Dates.currentMonth() }
    var key by rememberSaveable { mutableStateOf(periodKey) }
    val period = Period.of(key)
    val months = remember(period, now) { period.monthKeys(now) }
    val zone = app.passbook.data.MoneyTime.zone   // a day of cash flow is an Indian day, as its month is
    val flowRows by remember(months) { homeDao.flowRows(months) }.collectAsStateWithLifecycle(null)
    val top by remember(months) { homeDao.flowTxns(months) }.collectAsStateWithLifecycle(emptyList())
    val flow = remember(flowRows) { flowRows?.let { CashFlow.of(it, zone) } ?: CashFlow.Empty }
    val investedMinor by remember(months) { homeDao.invested(months) }.collectAsStateWithLifecycle<Long?>(null)
    val points = remember(flow) { flow.days.map { TrendPoint(it.day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli(), it.runningMinor) } }
    var held by remember(points) { mutableStateOf<TrendPoint?>(null) }

    Screen(c.toneHome, "Cash flow", root = false, onBack = onBack) {
        item(key = "period") {
            Row(Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                Period.entries.forEach { p -> ChoiceChip(p.chip, p == period, { key = p.key }) }
            }
        }
        item(key = "hero") {
            Column {
                PageHero(held?.let { "Running total · ${Dates.dayMonth(it.at)}" } ?: "Net · ${period.span(now)}", below = {
                    // Money put into investments is in neither side, so the net is before it: said under the figure, as on Home.
                    FlowWords.investedNote(investedMinor.takeIf { flowRows != null })?.let {
                        T(it, PbType.caption, c.inkMuted, Modifier.padding(top = PbSpace.s2))
                    }
                    // Refunds that came to more than the period's payments: the rest is in the net and in no figure below, so it is said.
                    FlowWords.beyondNote(flow.refundedBeyondMinor)?.let {
                        T(it, PbType.caption, c.inkMuted, Modifier.padding(top = PbSpace.s1))
                    }
                }) {
                    // Every part of the net as it reads, added up ([FlowWords.shownNet]), so it agrees with the figures below to the rupee.
                    // A new period rolls the figure from the old net to the new, so the change is seen; a finger on the line reads each
                    // day as it passes, so there it changes at once.
                    val point = held
                    if (point != null) Amount(point.value, PbType.amountHero, showSign = true, showPaise = false)
                    else app.passbook.ui.motion.RollingAmount(FlowWords.shownNet(flow), PbType.amountHero, showSign = true)
                }
                // With one or two days of transactions a line would be a dot or a stroke over an axis from a day to itself; the figures stand alone.
                // Told in one sentence from its own points: where the running total starts and ends, and its lowest and highest between.
                if (flow.chartable) Card { TrendChart(points, remember(points) { Spoken.trend("Running net cash flow", points) }, zeroLine = true, onSelect = { held = it }) }
            }
        }
        item(key = "sides") {
            // The two sides of the net, in one container ruled down the middle: they are halves of one figure, not two cards.
            Card(padded = false) {
                Row(Modifier.height(androidx.compose.foundation.layout.IntrinsicSize.Min)) {
                    Column(Modifier.weight(1f).padding(PbSpace.s4)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s1)) { FlowArrow(true, c.gain); T("Money in", PbType.caption, c.gain) }
                        Amount(flow.inMinor, PbType.amountLg, Modifier.padding(top = PbSpace.s1), showPaise = false)
                        T("${flow.inCount} transaction${if (flow.inCount == 1) "" else "s"}", PbType.caption, c.inkMuted)
                    }
                    androidx.compose.foundation.layout.Box(Modifier.padding(vertical = PbSpace.s4).width(androidx.compose.ui.unit.Dp(1f)).fillMaxHeight().background(c.hairline))
                    Column(Modifier.weight(1f).padding(PbSpace.s4)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s1)) { FlowArrow(false, c.loss); T("Money out", PbType.caption, c.loss) }
                        Amount(flow.outMinor, PbType.amountLg, Modifier.padding(top = PbSpace.s1), showPaise = false)
                        T("${flow.outCount} transaction${if (flow.outCount == 1) "" else "s"}", PbType.caption, c.inkMuted)
                    }
                }
            }
        }
        // Money back that no payment was matched to: not earned, so not money in, but it did arrive and is in the net.
        if (flow.refundsMinor != 0L) item(key = "refunds") {
            Card(padded = false) {
                ValueRow("Refunds", "${flow.refundCount} not matched to a payment; in the net, not in money in", trailing = { Amount(flow.refundsMinor, PbType.rowAmount, showPaise = false) })
            }
        }
        if (flow.days.size > 1) item(key = "days") {
            Card {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label("Each day's net", Modifier.weight(1f))
                    val best = flow.days.maxBy { it.netMinor }; val worst = flow.days.minBy { it.netMinor }
                    T("best ${best.day.short()} · heaviest ${worst.day.short()}", PbType.caption, c.inkMuted, maxLines = 1)
                }
                Gap(PbSpace.s3)
                // Each day goes in under the name it is said by ("1 Dec"), so the bars' sentence names the best and the heaviest day.
                val days = remember(flow) { flow.days.map { it.day.short() to it.netMinor } }
                DayBars(days, says = remember(days) { dayBarsSpoken(days) })
                Row(Modifier.fillMaxWidth().padding(top = PbSpace.s1)) {
                    T(flow.days.first().day.short(), PbType.caption, c.inkMuted, Modifier.weight(1f))
                    T(flow.days.last().day.short(), PbType.caption, c.inkMuted)
                }
            }
        }
        val outs = top.filter { it.amountMinor < 0 }.take(5)
        if (outs.isNotEmpty()) {
            section("Largest payments")
            item(key = "outs") { Card(padded = false) { outs.forEachIndexed { i, r -> if (i > 0) Rule(); TxnRowItem(r, onClick = { openTxn(r.id) }) } } }
        }
        val ins = top.filter { it.amountMinor > 0 && !app.passbook.data.Spending.isRefund(it) }.take(3)
        if (ins.isNotEmpty()) {
            section("Money in")
            item(key = "ins") { Card(padded = false) { ins.forEachIndexed { i, r -> if (i > 0) Rule(); TxnRowItem(r, onClick = { openTxn(r.id) }) } } }
        }
        item(key = "note") { T("Transfers between your own accounts and card payments are left out on both sides.", PbType.caption, c.inkMuted) }
    }
}
