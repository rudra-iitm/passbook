package app.passbook.ui

import app.passbook.ui.motion.Assurance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** What a payment's page says its records prove. Accounts, references and amounts are invented. */
class EvidenceTest {
    private val day = LocalDate.of(2026, 10, 14)
    private val alert = "Rs 486.00 debited from A/c XX1234 on 14-10-26 to SWIGGY. UPI Ref 6123447102. -Bank"
    private fun facts(balanced: Boolean? = true, rowDay: LocalDate? = day, amount: Long? = -48_600, ref: String? = "6123447102", last4: String? = "1234") =
        Evidence.StatementFacts("Oct 2026 statement", balanced, last4, rowDay, amount, ref)
    private fun of(inStatement: Boolean = true, excluded: Boolean = false, alertText: String? = alert, f: Evidence.StatementFacts? = facts()) =
        Evidence.of(inStatement, excluded, -48_600, day, "··1234", alertText, f)

    @Test fun aMatchOnAStatementThatAddsUpIsConfirmedAndSaysWhy() {
        val f = of()
        assertEquals(Assurance.Confirmed, f.assurance)
        assertEquals("Confirmed by the Oct 2026 statement", f.headline)
        assertEquals(Evidence.Grade.Strong, f.grade)
        assertTrue(f.signals.all { it.holds })
        assertEquals(listOf("Same amount on both: ₹486.00", "Same day on the alert and the statement", "Reference ··7102 on both", "Same account ··1234"),
            f.signals.take(4).map { it.words })
        assertEquals(Evidence.HOW, f.how)
    }

    /** The bug this replaces: a row in a statement that does not add up was shown with a green "Confirmed" (against decision F5). */
    @Test fun aMatchOnAStatementThatDoesNotAddUpIsNeverConfirmed() {
        val f = of(f = facts(balanced = false))
        assertEquals(Assurance.Partial, f.assurance)
        assertEquals("In the Oct 2026 statement, which does not add up yet", f.headline)
        assertFalse(f.signals.last().holds)
    }

    @Test fun aStatementWithNoTotalsToCheckIsNotConfirmedEither() {
        val f = of(f = facts(balanced = null))
        assertEquals(Assurance.Partial, f.assurance)
        assertEquals("In the Oct 2026 statement, which has no totals to check", f.headline)
    }

    @Test fun aRowOnlyTheStatementKnowsIsTakenFromItAndHasNothingToMatch() {
        val f = of(alertText = null)
        assertEquals(Assurance.Confirmed, f.assurance)
        assertEquals("Taken from the Oct 2026 statement", f.headline)
        assertNull(f.grade)
        assertEquals(1, f.signals.size)
        val unchecked = of(alertText = null, f = facts(balanced = false))
        assertEquals(Assurance.Partial, unchecked.assurance)
    }

    @Test fun theGradeFollowsTheSignalsNotAGuess() {
        // A day apart with no reference: good. Two or three days apart with no reference: possible.
        assertEquals(Evidence.Grade.Good, of(f = facts(rowDay = day.plusDays(1), ref = null)).grade)
        assertEquals(Evidence.Grade.Possible, of(f = facts(rowDay = day.plusDays(3), ref = null)).grade)
        // The same reference on both is strong however far apart the days are.
        assertEquals(Evidence.Grade.Strong, of(f = facts(rowDay = day.plusDays(3))).grade)
        // A reference the alert does not carry is said, and does not lift the grade.
        val other = of(f = facts(rowDay = day.plusDays(2), ref = "999888777"))
        assertEquals(Evidence.Grade.Possible, other.grade)
        assertTrue(other.signals.any { it.words == "The statement's reference is not in the alert" && !it.holds })
    }

    @Test fun paymentsNotInAnyStatementOrLeftOutSaySo() {
        assertEquals(Assurance.Unchecked, of(inStatement = false).assurance)
        assertEquals("From an alert email; no statement yet", of(inStatement = false).headline)
        assertEquals(Assurance.LeftOut, of(excluded = true).assurance)
    }

    @Test fun theStatementRecordsLocatorGivesItsNameAndRow() {
        assertEquals("Oct 2026 statement", Evidence.labelOf("Oct 2026 statement · row 41"))
        assertEquals(41, Evidence.rowOf("Oct 2026 statement · row 41"))
        assertNull(Evidence.rowOf("Emailed statement"))
        assertNull(Evidence.labelOf(null))
    }
}
