package app.passbook.ui

import app.passbook.data.TxnRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewQueueTest {
    private fun row(id: Long, payee: String?, amount: Long, categoryId: Long? = null, kind: String? = null, source: String? = null, raw: String? = payee, at: Long = id) =
        TxnRow(id, at, amount, payee, categoryId, categoryId?.let { "Category $it" }, kind, "Kaveri Bank", "4821", false, "2026-11", raw, source)

    private val megaNew = row(5, "Mega Mart", -120000)
    private val megaOld = row(2, "Mega Mart", -80000)
    private val megaRefund = row(3, "Mega Mart", 50000)
    private val megaCaps = row(4, "MEGA MART", -30000, raw = "MEGA MART")
    private val nobody = row(6, null, -43500)
    private val cafe = row(1, "Cafe Aroma", -25000, categoryId = 3, kind = "expense")
    private val rows = listOf(megaNew, megaOld, megaRefund, megaCaps, nobody, cafe)

    @Test fun `only rows that need a decision wait, newest first, skipped ones last`() {
        assertEquals(listOf(6L, 5L, 4L, 3L, 2L), ReviewQueue.waiting(rows, emptySet()).map { it.id })
        assertEquals(listOf(5L, 4L, 3L, 2L, 6L), ReviewQueue.waiting(rows, setOf(6L)).map { it.id })
        assertEquals("skipping everything still leaves the queue to go round again", 5, ReviewQueue.waiting(rows, setOf(2L, 3L, 4L, 5L, 6L)).size)
    }

    @Test fun `a row the owner has decided on is settled, even with nobody named`() {
        assertTrue(nobody.needsAttention)
        assertFalse(nobody.copy(categoryId = 5, categoryName = "Shopping", categorySource = "you").needsAttention)
        assertTrue("a reader's category does not name the payee", nobody.copy(categoryId = 5, categoryName = "Shopping", categorySource = "ai").needsAttention)
        assertFalse(row(9, null, -100, categoryId = 9, kind = "transfer", source = "transfer").needsAttention)
        assertTrue(megaNew.needsAttention); assertFalse(cafe.needsAttention)
    }

    @Test fun `similar rows share the payee as written and the direction`() {
        assertEquals(listOf(2L, 4L), ReviewQueue.similar(rows, megaNew).map { it.id }.sorted())   // capitals do not matter; the refund goes the other way
        assertEquals(emptyList<TxnRow>(), ReviewQueue.similar(rows, megaRefund))
        assertEquals("nobody named: nothing for a rule to follow", emptyList<TxnRow>(), ReviewQueue.similar(rows + row(7, null, -43500), nobody))
        val moved = row(8, "Mega Mart", -1000, categoryId = 9, kind = "transfer", source = "transfer")
        assertFalse(ReviewQueue.similar(rows + moved, megaNew).any { it.id == 8L })
    }

    @Test fun `categories fit the direction and the most used come first`() {
        val used = rows + row(10, "Dosa Corner", -100, categoryId = 3, kind = "expense") + row(11, "Greenbasket", -100, categoryId = 2, kind = "expense")
        val out = ReviewQueue.choices(used, megaNew)
        assertEquals(3L, out.first().id)
        assertTrue(out.none { it.kind == "income" })
        val incoming = ReviewQueue.choices(used, megaRefund)
        assertTrue(incoming.none { it.kind == "expense" }); assertTrue(incoming.any { it.name == "Refund" })
    }

    @Test fun `a filing says who, under what, and how many others left the queue with it`() {
        val forAll = ReviewQueue.filing(rows, megaNew, "Groceries", all = true)
        assertEquals("Mega Mart under Groceries, with 2 other payments to the same payee that were waiting", forAll.text)
        assertEquals("the count on the page goes up by what left the queue", 3, forAll.count)
        val one = ReviewQueue.filing(listOf(megaNew, megaOld), megaNew, "Groceries", all = true)
        assertEquals("Mega Mart under Groceries, with 1 other payment to the same payee that was waiting", one.text)
        val alone = ReviewQueue.filing(rows, megaNew, "Groceries", all = false)
        assertEquals("Mega Mart under Groceries", alone.text); assertEquals(1, alone.count)
        assertEquals("one already filed is not counted as waiting", 2, ReviewQueue.filing(rows + megaOld.copy(id = 9, categoryId = 2, categoryName = "Groceries", categorySource = "you"), megaNew, "Groceries", all = true).others)
    }

    @Test fun `a payment with nobody named is told by the name the owner gave it, or as unknown`() {
        assertEquals("Tea stall under Eating out", ReviewQueue.filing(rows, nobody, "Eating out", all = true, name = "  Tea stall ").text)
        assertEquals("Unknown payee under Eating out", ReviewQueue.filing(rows, nobody, "Eating out", all = false).text)
        assertEquals("Unknown sender under it", ReviewQueue.filing(rows, nobody.copy(amountMinor = 43500), null, all = false).text)
        assertEquals("no payee, so no rule and no others", 0, ReviewQueue.filing(rows + row(7, null, -43500), nobody, "Eating out", all = true).others)
    }

    @Test fun `undo says how many payments it put back`() {
        fun told(rows: Int) = ReviewQueue.putBack(app.passbook.data.PutBack(rows))
        assertEquals(ReviewQueue.Told("Put back.", "5 payments are as they were.", PillTone.Ok), told(5))
        assertEquals(ReviewQueue.Told("Put back.", "1 payment is as it was.", PillTone.Ok), told(1))
        assertEquals(ReviewQueue.Told("Put back.", "Nothing had changed.", PillTone.Ok), told(0))
    }

    // A payment or a rule changed after the filing is not put back, and "Put back." alone would say it was.
    @Test fun `undo says what it left alone because it was changed after the filing`() {
        fun told(rows: Int, rowsLeft: Int, ruleLeft: Boolean = false) = ReviewQueue.putBack(app.passbook.data.PutBack(rows, rowsLeft, ruleLeft))
        assertEquals(ReviewQueue.Told("Put back.", "3 payments are as they were. 1 payment was changed after this filing and is left as it is now.", PillTone.Stale), told(3, 1))
        assertEquals(ReviewQueue.Told("Put back.", "1 payment is as it was. 2 payments were changed after this filing and are left as they are now.", PillTone.Stale), told(1, 2))
        assertEquals("nothing came back, so it does not say Put back",
            ReviewQueue.Told("Nothing put back.", "4 payments and the rule this filing made were changed after it and are left as they are now.", PillTone.Stale), told(0, 4, ruleLeft = true))
        assertEquals(ReviewQueue.Told("Nothing put back.", "1 payment and the rule this filing made were changed after it and are left as they are now.", PillTone.Stale), told(0, 1, ruleLeft = true))
        assertEquals(ReviewQueue.Told("Nothing put back.", "1 payment was changed after this filing and is left as it is now.", PillTone.Stale), told(0, 1))
        assertEquals(ReviewQueue.Told("Nothing put back.", "The rule this filing made was changed after it and is left as it is now.", PillTone.Stale), told(0, 0, ruleLeft = true))
        assertEquals("a failure is told apart from a choice left alone", PillTone.Error, ReviewQueue.notPutBack.tone)
        assertEquals("Not put back.", ReviewQueue.notPutBack.title)
    }
}
