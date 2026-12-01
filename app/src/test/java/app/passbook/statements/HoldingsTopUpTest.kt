package app.passbook.statements

import app.passbook.data.FundBuy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** Which fund purchases read from email are added on top of a holdings statement. Invented schemes and amounts. */
class HoldingsTopUpTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private fun at(day: LocalDate, hour: Int = 12) = day.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
    private val asOn = LocalDate.of(2026, 3, 31)
    private val held = listOf("Acme Flexi Cap Fund Direct Growth", "Banyan Liquid Fund - Direct Plan - Growth Option")
    private fun buy(order: String, scheme: String, day: LocalDate, rupees: Long = 5000) = FundBuy(order, scheme, rupees * 100, "10.5", "476.19", at(day), "")

    @Test fun aPurchaseDatedOnOrBeforeTheStatementIsInsideItEvenWhenEmailedLater() {
        // Allotted on 30 March, emailed on 2 April: FundBuy.at carries the allotment day (HoldingsTopUp.at).
        val b = buy("G1", "Acme Flexi Cap Fund Direct Growth", LocalDate.of(2026, 3, 30))
        assertEquals(emptyList<FundBuy>(), HoldingsTopUp.pick(listOf(b), asOn, held, zone))
        assertEquals(emptyList<FundBuy>(), HoldingsTopUp.pick(listOf(buy("G2", "Acme Flexi Cap Fund Direct Growth", asOn)), asOn, held, zone))
    }

    @Test fun aPurchaseAfterTheStatementIsAdded() {
        val b = buy("G1", "ACME FLEXI CAP FUND - DIRECT PLAN - GROWTH", LocalDate.of(2026, 4, 2))
        assertEquals(listOf(b), HoldingsTopUp.pick(listOf(b), asOn, held, zone))
    }

    @Test fun oneOrderReadTwiceIsCountedOnce() {
        val a = buy("G1", "Acme Flexi Cap Fund Direct Growth", LocalDate.of(2026, 4, 2))
        val again = a.copy(at = at(LocalDate.of(2026, 4, 3)), rawText = "second email")
        assertEquals(listOf(a), HoldingsTopUp.pick(listOf(again, a), asOn, held, zone))
    }

    @Test fun anEarlierPurchaseInASchemeTheStatementDoesNotHoldIsNotAdded() {
        val b = buy("G9", "Cedar Small Cap Fund Direct Growth", LocalDate.of(2026, 3, 10))
        assertEquals(emptyList<FundBuy>(), HoldingsTopUp.pick(listOf(b), asOn, held, zone))
        // Bought after the statement, it is added.
        val later = buy("G10", "Cedar Small Cap Fund Direct Growth", asOn.plusDays(3))
        assertEquals(listOf(later), HoldingsTopUp.pick(listOf(later), asOn, held, zone))
    }

    @Test fun withNoStatementNothingIsAddedOnTopOfIt() {
        assertEquals(emptyList<FundBuy>(), HoldingsTopUp.pick(listOf(buy("G1", "Acme Flexi Cap Fund Direct Growth", LocalDate.of(2026, 4, 2))), null, held, zone))
    }

    @Test fun theSameFundIsKnownUnderEitherSpelling() {
        assertTrue(HoldingsTopUp.sameFund("Banyan Liquid Fund - Direct Plan - Growth Option", "Banyan Liquid Direct Growth"))
        assertTrue(HoldingsTopUp.sameFund("Acme Flexi Cap Fund", "Acme Flexi Cap Fund Direct Growth"))   // a name that does not state its plan
        assertFalse(HoldingsTopUp.sameFund("Acme Flexi Cap Fund Direct Growth", "Acme Flexi Cap Fund Direct IDCW"))
        assertFalse(HoldingsTopUp.sameFund("Acme Flexi Cap Fund Direct Growth", "Acme Mid Cap Fund Direct Growth"))
    }

    @Test fun aPurchaseIsDatedByItsAllotmentWhenTheEmailGivesOneAndByArrivalOtherwise() {
        val received = at(LocalDate.of(2026, 4, 2), 9)
        assertEquals(at(LocalDate.of(2026, 3, 30)), HoldingsTopUp.at("2026-03-30", received, zone))
        assertEquals(received, HoldingsTopUp.at(null, received, zone))
        assertEquals(received, HoldingsTopUp.at("not a date", received, zone))
    }
}
