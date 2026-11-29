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
}
