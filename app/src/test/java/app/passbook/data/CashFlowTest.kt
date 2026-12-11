package app.passbook.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class CashFlowTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private fun at(day: String, hour: Int = 12) = LocalDate.parse(day).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    @Test fun emptyHasNoDays() {
        val f = CashFlow.of(emptyList(), zone)
        assertEquals(CashFlow.Empty, f)
        assertEquals(0L, f.netMinor)
    }

    @Test fun totalsAndRunningLineAgree() {
        val f = CashFlow.of(listOf(
            FlowRow(at("2026-03-02"), -1500_00), FlowRow(at("2026-03-02", 18), 200_00),
            FlowRow(at("2026-03-05"), 9000_00), FlowRow(at("2026-03-09"), -250_50),
        ), zone)
        assertEquals(9200_00L, f.inMinor); assertEquals(1750_50L, f.outMinor)
        assertEquals(2, f.inCount); assertEquals(2, f.outCount)
        assertEquals(listOf("2026-03-02", "2026-03-05", "2026-03-09"), f.days.map { it.day.toString() })
        assertEquals(listOf(-1300_00L, 7700_00L, 7449_50L), f.days.map { it.runningMinor })
        assertEquals(f.netMinor, f.days.last().runningMinor)
    }

    @Test fun aRefundLargerThanThePeriodsPaymentsStaysInTheNet() {
        // A day whose only movement is ₹700 back for a payment made days before. Nothing went out that day, so money out is nothing,
        // never less than nothing; and ₹700 did arrive, so the day's net is +₹700, as its header on the Transactions list says.
        val alone = CashFlow.of(listOf(FlowRow(at("2026-12-02"), 700_00, refund = true, month = "2026-12")), zone)
        assertEquals(0L, alone.outMinor); assertEquals(0L, alone.inMinor); assertEquals(0L, alone.refundsMinor)
        assertEquals(700_00L, alone.netMinor)
        assertEquals(700_00L, alone.refundedBeyondMinor)
        assertEquals(alone.netMinor, alone.days.last().runningMinor)
        // With a smaller payment the same day: ₹200 out and ₹700 back. Money out is still nothing, and the net is the ₹500 left over.
        val both = CashFlow.of(listOf(FlowRow(at("2026-12-02", 9), -200_00, month = "2026-12"), FlowRow(at("2026-12-02", 15), 700_00, refund = true, month = "2026-12")), zone)
        assertEquals(0L, both.outMinor); assertEquals(500_00L, both.netMinor)
        assertEquals(both.netMinor, both.days.last().runningMinor)
        // A refund smaller than the payments is taken off money out, as it always was, and nothing is left over.
        val usual = CashFlow.of(listOf(FlowRow(at("2026-12-02", 9), -900_00, month = "2026-12"), FlowRow(at("2026-12-02", 15), 700_00, refund = true, month = "2026-12")), zone)
        assertEquals(200_00L, usual.outMinor); assertEquals(-200_00L, usual.netMinor); assertEquals(0L, usual.refundedBeyondMinor)
        assertEquals(usual.netMinor, usual.days.last().runningMinor)
        // The parts a page draws, with what is left over, still add up to the net.
        for (f in listOf(alone, both, usual)) assertEquals(f.netMinor, f.inMinor + f.refundsMinor + f.refundedBeyondMinor - f.outMinor)
    }

    @Test fun aLineIsDrawnOnlyFromTheThirdDayWithTransactions() {
        // On the 1st, with one day of data, a line would be a lone dot over an axis from "1 Dec" to "1 Dec".
        assertEquals(false, CashFlow.of(listOf(FlowRow(at("2026-12-01"), -100_00), FlowRow(at("2026-12-01", 18), 50_00)), zone).chartable)
        assertEquals(false, CashFlow.of(listOf(FlowRow(at("2026-12-01"), -100_00), FlowRow(at("2026-12-02"), 50_00)), zone).chartable)
        assertEquals(true, CashFlow.of(listOf(FlowRow(at("2026-12-01"), -100_00), FlowRow(at("2026-12-02"), 50_00), FlowRow(at("2026-12-03"), -10_00)), zone).chartable)
        assertEquals(false, CashFlow.Empty.chartable)
    }

    @Test fun daysFollowTheLocalCalendar() {
        // 23:30 and 00:30 local time are different days even though they are an hour apart.
        val f = CashFlow.of(listOf(FlowRow(at("2026-03-02", 23) + 30 * 60_000, -100), FlowRow(at("2026-03-03", 0) + 30 * 60_000, -100)), zone)
        assertEquals(2, f.days.size)
    }
}
