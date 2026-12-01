package app.passbook.ui

import app.passbook.ui.Coverage.Kind
import app.passbook.ui.Coverage.Segment
import app.passbook.ui.Coverage.Stmt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class CoverageTest {
    private fun d(s: String) = LocalDate.parse("2026-$s")
    private fun s(from: String, to: String, balanced: Boolean? = true) = Stmt(d(from), d(to), balanced)
    private fun seg(from: String, to: String, kind: Kind) = Segment(d(from), d(to), kind)

    @Test fun backToBackMonthsAreOneContinuousStretch() {
        val r = Coverage.of(listOf(s("01-01", "01-31"), s("02-01", "02-28"), s("03-01", "03-31")), d("01-01"), d("03-31"))
        assertEquals(listOf(seg("01-01", "03-31", Kind.AddsUp)), r.segments)
        assertEquals("Statements cover 1 Jan – 31 Mar.", r.caption)
    }

    @Test fun aGapBetweenStatementsIsMissing() {
        val r = Coverage.of(listOf(s("01-01", "03-17"), s("04-17", "05-01")), d("01-01"), d("05-01"))
        assertEquals(listOf(seg("01-01", "03-17", Kind.AddsUp), seg("03-18", "04-16", Kind.Uncovered), seg("04-17", "05-01", Kind.AddsUp)), r.segments)
        assertEquals("Statements cover 1 Jan – 17 Mar, 17 Apr – 1 May. Missing: 18 Mar – 16 Apr.", r.caption)
    }

    @Test fun aStatementThatDoesNotAddUpIsItsOwnStretchAndSaidSo() {
        val r = Coverage.of(listOf(s("01-01", "01-31"), s("02-01", "02-28", balanced = false), s("03-01", "03-31")), d("01-01"), d("03-31"))
        assertEquals(listOf(seg("01-01", "01-31", Kind.AddsUp), seg("02-01", "02-28", Kind.Off), seg("03-01", "03-31", Kind.AddsUp)), r.segments)
        assertEquals("Statements cover 1 Jan – 31 Mar. Does not add up: 1 – 28 Feb.", r.caption)
    }

    @Test fun aStatementWithNoTotalsCoversButIsNotProof() {
        val r = Coverage.of(listOf(s("01-01", "01-31", balanced = null)), d("01-01"), d("01-31"))
        assertEquals(listOf(seg("01-01", "01-31", Kind.Unchecked)), r.segments)
        assertEquals("Statements cover 1 – 31 Jan.", r.caption)
    }

    @Test fun overlappingStatementsMergeAndTheWorseResultWinsWhereTheyOverlap() {
        val r = Coverage.of(listOf(s("01-01", "01-20"), s("01-10", "02-10", balanced = false)), d("01-01"), d("02-10"))
        assertEquals(listOf(seg("01-01", "01-09", Kind.AddsUp), seg("01-10", "02-10", Kind.Off)), r.segments)
        assertTrue(r.caption.startsWith("Statements cover 1 Jan – 10 Feb."))
    }

    @Test fun aStatementStartingOnTheDayTheLastEndsIsContinuous() {
        val r = Coverage.of(listOf(s("01-16", "02-15"), s("02-15", "03-15")), d("01-16"), d("03-15"))
        assertEquals(listOf(seg("01-16", "03-15", Kind.AddsUp)), r.segments)
        assertEquals("Statements cover 16 Jan – 15 Mar.", r.caption)
    }

    @Test fun aSingleDayBetweenStatementsIsAGap() {
        val r = Coverage.of(listOf(s("01-01", "01-15"), s("01-17", "01-31")), d("01-01"), d("01-31"))
        assertEquals(seg("01-16", "01-16", Kind.Uncovered), r.segments[1])
        assertTrue(r.caption.contains("Missing: 16 Jan."))
    }

    @Test fun noStatementsIsAlertsOnlyForTheWholeLedger() {
        val r = Coverage.of(emptyList(), d("01-05"), d("03-20"))
        assertEquals(listOf(seg("01-05", "03-20", Kind.Uncovered)), r.segments)
        assertEquals("No statement read yet. Alerts only, 5 Jan – 20 Mar.", r.caption)
    }

    @Test fun nothingAtAllDrawsNothing() {
        val r = Coverage.of(emptyList(), null, null)
        assertTrue(r.segments.isEmpty()); assertNull(r.from); assertEquals(0L, r.days)
    }

    @Test fun ledgerBeforeTheFirstStatementIsMissingAndAfterTheLastIsAlertsOnly() {
        val r = Coverage.of(listOf(s("02-01", "02-28"), s("03-01", "03-31")), d("01-10"), d("04-12"))
        assertEquals(listOf(seg("01-10", "01-31", Kind.Uncovered), seg("02-01", "03-31", Kind.AddsUp), seg("04-01", "04-12", Kind.Uncovered)), r.segments)
        assertEquals("Statements cover 1 Feb – 31 Mar. Missing: 10 – 31 Jan. Alerts only since 1 Apr.", r.caption)
    }

    @Test fun aStatementReachingPastTheLedgerWidensTheStretchRatherThanBeingCut() {
        val r = Coverage.of(listOf(s("01-01", "01-31")), d("01-10"), d("01-20"))
        assertEquals(d("01-01"), r.from); assertEquals(d("01-31"), r.to)
        assertEquals("Statements cover 1 – 31 Jan.", r.caption)
    }

    @Test fun segmentsFillTheStretchExactly() {
        val r = Coverage.of(listOf(s("01-03", "01-05"), s("01-09", "01-09", false)), d("01-01"), d("01-12"))
        assertEquals(r.days, r.segments.sumOf { it.days })
        r.segments.zipWithNext { a, b -> assertEquals(a.to.plusDays(1), b.from) }
    }

    @Test fun longListsNameTheFirstTwoAndCountTheRest() {
        val months = (1..6).map { m -> s("%02d-01".format(m), "%02d-10".format(m)) }
        val r = Coverage.of(months, d("01-01"), d("06-10"))
        assertEquals("Statements cover 1 – 10 Jan, 1 – 10 Feb and 4 more. Missing: 11 – 31 Jan, 11 – 28 Feb and 3 more.", r.caption)
    }

    @Test fun threeAreAllNamed() {
        assertEquals("a, b, c", Coverage.list(listOf("a", "b", "c")))
        assertEquals("a, b and 2 more", Coverage.list(listOf("a", "b", "c", "d")))
    }

    @Test fun rangesAreWrittenShortAndCarryTheYearOnlyAcrossOne() {
        assertEquals("4 May", Coverage.range(d("05-04"), d("05-04")))
        assertEquals("2 – 16 May", Coverage.range(d("05-02"), d("05-16")))
        assertEquals("18 Mar – 16 Apr", Coverage.range(d("03-18"), d("04-16")))
        assertEquals("18 Dec 2025 – 16 Jan 2026", Coverage.range(LocalDate.parse("2025-12-18"), d("01-16")))
    }

    @Test fun statementsWithoutBothDatesAreLeftOut() {
        val doc = app.passbook.statements.StatementDoc("a", "e", "s", "subj", "f.pdf", 0L, null, "read", periodFrom = "2026-01-01", periodTo = null)
        assertTrue(Coverage.stmts(listOf(doc)).isEmpty())
        assertEquals(listOf(s("01-01", "01-31")), Coverage.stmts(listOf(doc.copy(periodTo = "2026-01-31", balanced = true))))
    }
}
