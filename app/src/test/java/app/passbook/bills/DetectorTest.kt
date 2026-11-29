package app.passbook.bills

import app.passbook.bills.Fixtures.day
import app.passbook.bills.Fixtures.pay
import app.passbook.bills.Fixtures.zone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DetectorTest {
    private val today = day("2026-11-14")
    private fun detect(vararg t: BillTxn) = Detector.detect(t.toList(), today, zone)

    @Test fun `two identical monthly payments are a subscription`() {
        val s = detect(pay("Streamly", "2026-10-05", 199), pay("Streamly", "2026-11-05", 199)).single()
        assertEquals(Cadence.Monthly, s.cadence)
        assertEquals(19_900L, s.expectedAmountMinor)
        assertEquals("Subscription", s.tag)
        assertEquals(day("2026-12-05"), s.nextDue)
        assertEquals("₹199 to Streamly on 5 Oct, 5 Nov — about monthly", s.reason)
    }

    @Test fun `reason lists the dates seen`() {
        val s = detect(pay("Streamly", "2026-09-05", 199), pay("Streamly", "2026-10-05", 199), pay("Streamly", "2026-11-05", 199)).single()
        assertEquals("₹199 to Streamly on 5 Sep, 5 Oct, 5 Nov — about monthly", s.reason)
    }

    @Test fun `reason shortens a long run and keeps the count`() {
        val s = detect(*(5..11).map { pay("Streamly", "2026-%02d-05".format(it), 199) }.toTypedArray()).single()
        assertEquals("₹199 to Streamly on 5 Aug, 5 Sep, 5 Oct, 5 Nov and 3 earlier — about monthly", s.reason)
    }

    @Test fun `monthly allows five days either side`() {
        assertEquals(1, detect(pay("Streamly", "2026-10-05", 199), pay("Streamly", "2026-11-10", 199)).size)
        assertEquals(1, detect(pay("Streamly", "2026-10-05", 199), pay("Streamly", "2026-10-31", 199)).size)
        assertTrue(detect(pay("Streamly", "2026-10-05", 199), pay("Streamly", "2026-11-12", 199)).isEmpty())
        assertTrue(detect(pay("Streamly", "2026-10-05", 199), pay("Streamly", "2026-10-20", 199)).isEmpty())
    }

    @Test fun `varying amounts need three payments`() {
        assertTrue(detect(pay("City Power", "2026-10-07", 1180, "Bills"), pay("City Power", "2026-11-08", 1240, "Bills")).isEmpty())
        val s = detect(pay("City Power", "2026-09-06", 1100, "Bills"), pay("City Power", "2026-10-07", 1180, "Bills"), pay("City Power", "2026-11-08", 1240, "Bills")).single()
        assertEquals("Bill", s.tag)
        assertEquals(118_000L, s.expectedAmountMinor)
        assertFalse(s.sameAmount)
        assertEquals("Between ₹1,100 and ₹1,240 to City Power on 6 Sep, 7 Oct, 8 Nov — about monthly", s.reason)
    }

    @Test fun `a shop visited at irregular gaps is not a bill`() {
        assertTrue(detect(
            pay("Corner Mart", "2026-10-01", 240, "Groceries"), pay("Corner Mart", "2026-10-04", 250, "Groceries"),
            pay("Corner Mart", "2026-10-19", 245, "Groceries"), pay("Corner Mart", "2026-11-02", 260, "Groceries"),
        ).isEmpty())
    }

    @Test fun `unrelated amounts at the same payee do not hide a subscription`() {
        val s = detect(
            pay("Big Store", "2026-10-03", 299), pay("Big Store", "2026-11-03", 299),
            pay("Big Store", "2026-10-11", 2450, "Shopping"), pay("Big Store", "2026-10-28", 780, "Shopping"),
        ).single()
        assertEquals(29_900L, s.expectedAmountMinor)
        assertEquals(2, s.occurrences.size)
    }

    @Test fun `weekly needs three identical payments`() {
        assertTrue(detect(pay("Milk Route", "2026-11-03", 350, "Groceries"), pay("Milk Route", "2026-11-10", 350, "Groceries")).isEmpty())
        val s = detect(pay("Milk Route", "2026-10-27", 350, "Groceries"), pay("Milk Route", "2026-11-03", 350, "Groceries"), pay("Milk Route", "2026-11-10", 350, "Groceries")).single()
        assertEquals(Cadence.Weekly, s.cadence)
        assertEquals(day("2026-11-17"), s.nextDue)
    }

    @Test fun `quarterly is found`() {
        val s = detect(pay("Safe Cover", "2026-05-12", 4500, "Bills"), pay("Safe Cover", "2026-08-14", 4500, "Bills"), pay("Safe Cover", "2026-11-11", 4500, "Bills")).single()
        assertEquals(Cadence.Quarterly, s.cadence)
        assertEquals(day("2027-02-11"), s.nextDue)
    }

    @Test fun `one missed month is allowed once there are three payments`() {
        val s = detect(pay("Streamly", "2026-07-05", 199), pay("Streamly", "2026-08-05", 199), pay("Streamly", "2026-10-05", 199), pay("Streamly", "2026-11-05", 199)).single()
        assertEquals(4, s.occurrences.size)
        assertTrue(detect(pay("Streamly", "2026-09-05", 199), pay("Streamly", "2026-11-05", 199)).isEmpty())
    }

    @Test fun `own transfers never count`() {
        assertTrue(detect(
            pay("Self Savings", "2026-09-01", 10000, "Own transfer", "transfer"), pay("Self Savings", "2026-10-01", 10000, "Own transfer", "transfer"),
            pay("Self Savings", "2026-11-01", 10000, "Own transfer", "transfer"),
        ).isEmpty())
    }

    @Test fun `payments to a person count only when very regular`() {
        val friend = "Family and friends"
        assertTrue(detect(pay("A Friend", "2026-10-02", 500, friend), pay("A Friend", "2026-11-02", 500, friend)).isEmpty())
        assertTrue(detect(pay("A Friend", "2026-09-02", 500, friend), pay("A Friend", "2026-10-02", 550, friend), pay("A Friend", "2026-11-02", 520, friend)).isEmpty())
        val rent = detect(pay("A Landlord", "2026-09-02", 18000, friend), pay("A Landlord", "2026-10-02", 18000, friend), pay("A Landlord", "2026-11-03", 18000, friend)).single()
        assertEquals("Regular payment", rent.tag)
        assertEquals(Cadence.Monthly, rent.cadence)
    }

    @Test fun `a payment that stopped long ago is not suggested`() {
        assertTrue(detect(pay("Old Gym", "2026-05-05", 999), pay("Old Gym", "2026-06-05", 999), pay("Old Gym", "2026-07-05", 999)).isEmpty())
    }

    @Test fun `payee text is matched ignoring case and spacing`() {
        assertEquals(1, detect(pay("STREAMLY  India", "2026-10-05", 199), pay("Streamly India", "2026-11-05", 199)).size)
    }

    @Test fun `payments with no payee are skipped`() {
        assertTrue(detect(pay(null, "2026-10-05", 2000, null), pay(null, "2026-11-05", 2000, null)).isEmpty())
    }

    @Test fun `an answered suggestion does not come back`() {
        val txns = listOf(pay("Streamly", "2026-10-05", 199), pay("Streamly", "2026-11-05", 199), pay("Cloud Box", "2026-10-09", 130), pay("Cloud Box", "2026-11-09", 130))
        val ignored = Fixtures.bill("Streamly", 199, "2026-11-05", status = Bill.IGNORED)
        assertEquals(listOf("Cloud Box"), Detector.suggest(txns, listOf(ignored), today, zone).map { it.name })
        val added = Fixtures.bill("Cloud Box", 130, "2026-11-09", id = 2)
        assertTrue(Detector.suggest(txns, listOf(ignored, added), today, zone).isEmpty())
        // Still ignored after the ledger is rebuilt with new row ids and one more payment.
        val rebuilt = txns.map { it.copy(id = it.id + 1000) } + pay("Streamly", "2026-12-05", 199)
        assertTrue(Detector.suggest(rebuilt, listOf(ignored, added), day("2026-12-06"), zone).isEmpty())
    }
}
