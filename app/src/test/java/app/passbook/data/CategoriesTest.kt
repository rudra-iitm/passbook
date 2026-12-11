package app.passbook.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The owner's own categories: the model, its validation, its codec, deleting, and the one roll-up rule every figure uses. */
class CategoriesTest {
    private val transport = 4L
    private val shopping = 5L

    private fun ok(e: CategoryBook.Edit): CategoryBook.Edit.Done = e as? CategoryBook.Edit.Done ?: throw AssertionError("refused: ${(e as CategoryBook.Edit.Refused).reason}")
    private fun refused(e: CategoryBook.Edit): String = (e as? CategoryBook.Edit.Refused)?.reason ?: throw AssertionError("expected a refusal")

    private val office: CategoryBook.Edit.Done = ok(CategoryBook().add("Office travel", transport, glyph = "Clock", hue = 3))

    @Test fun aSubcategoryGetsAReservedIdItsParentsKindAndALabel() {
        val b = office.book
        assertEquals(10_000L, office.id)
        assertEquals(10_001L, b.next)
        assertEquals("expense", b.kindOf(office.id))
        assertEquals(transport, b.parentOf(office.id))
        assertEquals(transport, b.rootOf(office.id))
        assertEquals(transport, b.rootOf(transport))
        assertNull(b.parentOf(transport))
        assertEquals("Transport › Office travel", b.label(office.id))
        assertEquals("Transport", b.label(transport))
        assertEquals(listOf(office.id), b.children(transport).map { it.id })
        // The table rows: every built-in category exactly as before, then the owner's.
        assertEquals(Seed.categories, b.rows().take(Seed.categories.size))
        assertEquals(Category(office.id, "Office travel", "expense"), b.rows().last())
    }

    @Test fun idsAreNeverReusedAfterADelete() {
        val b = office.book
        val gone = b.removal(office.id, null)!!.book
        assertTrue(gone.own.isEmpty())
        val again = ok(gone.add("Office travel", transport))
        assertEquals(10_001L, again.id)
    }

    @Test fun namesAreCheckedForClashes() {
        val b = office.book
        assertTrue(refused(b.add("office TRAVEL", transport)).contains("already"))
        assertTrue(refused(b.add("Groceries", transport)).contains("built-in"))
        assertTrue(refused(b.add("  ", transport)).isNotEmpty())
        assertTrue(refused(b.add("x".repeat(CategoryBook.MAX_NAME + 1), transport)).isNotEmpty())
        // The same subcategory name under another parent is allowed; a top-level name may not repeat any parent's or subcategory's.
        ok(b.add("Office travel", shopping))
        assertTrue(refused(b.add("Office travel", null, "expense")).isNotEmpty())
        val home = ok(b.add("Home office", null, "expense"))
        assertTrue(refused(home.book.add("home office", transport)).isNotEmpty())
        assertTrue(refused(home.book.rename(office.id, "Home Office")).isNotEmpty())
        ok(home.book.rename(office.id, "Office trips"))
        assertTrue(refused(home.book.rename(transport, "Rides")).contains("built-in"))
    }

    @Test fun oneLevelOnlyAndNotUnderCategoriesTheMoneyDecides() {
        val b = office.book
        assertTrue(refused(b.add("Airport", office.id)).isNotEmpty())   // a subcategory cannot have children
        for (id in listOf(Seed.OWN_TRANSFER, 10L, 15L, Seed.CASH, Seed.REFUND)) assertTrue("under $id", refused(b.add("Mine", id)).isNotEmpty())
        assertTrue(refused(b.add("Mine", 999L)).isNotEmpty())
        val salary = ok(b.add("Bonus", 8L))
        assertEquals("income", salary.book.kindOf(salary.id))
        val top = ok(b.add("Side work", null, "income"))
        val sub = ok(top.book.add("Design jobs", top.id))
        assertEquals("income", sub.book.kindOf(sub.id))
        assertTrue(refused(b.add("Bad kind", null, "transfer")).isNotEmpty())
    }

    @Test fun builtInCategoriesAreRecolouredOnly() {
        val b = ok(office.book.restyle(transport, "Bank", 2)).book
        assertEquals(CategoryBook.Look("Bank", 2), b.looks[transport])
        assertEquals(Seed.categories, b.rows().take(Seed.categories.size))
        assertNull(b.removal(transport, shopping))
    }

    @Test fun anOrphanIsTopLevelAndReported() {
        val b = CategoryBook(listOf(OwnCategory(10_003, "Lost", "expense", parentId = 10_009)), next = 10_004)
        assertNull(b.parentOf(10_003))
        assertEquals(listOf(10_003L), b.orphans.map { it.id })
        // A parent that is itself a subcategory is no parent: no chains, no cycles.
        val c = CategoryBook(listOf(OwnCategory(10_000, "A", "expense", parentId = 10_001), OwnCategory(10_001, "B", "expense", parentId = 10_000)), next = 10_002)
        assertNull(c.parentOf(10_000)); assertNull(c.parentOf(10_001))
        assertEquals(10_000L, c.rootOf(10_000))
    }

    @Test fun theCodecKeepsEverythingAndToleratesDamage() {
        val b = ok(ok(office.book.restyle(transport, "Bank", 2)).book.add("Side work", null, "income")).book
        assertEquals(b, CategoryCodec.decode(CategoryCodec.encode(b)))
        assertEquals(CategoryBook(), CategoryCodec.decode(null))
        assertEquals(CategoryBook(), CategoryCodec.decode("not json"))
        // An id below the reserved range or repeated is dropped; the counter never goes back below an id in use.
        val bad = """{"v":1,"next":3,"own":[{"id":5,"name":"Low","kind":"expense"},{"id":10004,"name":"A","kind":"expense"},{"id":10004,"name":"B","kind":"expense"}]}"""
        val d = CategoryCodec.decode(bad)
        assertEquals(listOf(10_004L), d.own.map { it.id })
        assertEquals(10_005L, d.next)
    }

    @Test fun deletingASubcategoryMovesItsPaymentsToItsParent() {
        val r = office.book.removal(office.id, null)!!
        assertEquals(mapOf(office.id to transport), r.moves)
        assertTrue(r.book.own.isEmpty())
    }

    @Test fun deletingATopLevelCategoryNeedsADestinationOfTheSameKind() {
        val top = ok(office.book.add("Home office", null, "expense", glyph = "Home"))
        val desk = ok(top.book.add("Desk", top.id))
        val chair = ok(desk.book.add("Chair", top.id))
        val b = chair.book
        assertNull("a destination is needed", b.removal(top.id, null))
        assertNull("not into itself", b.removal(top.id, top.id))
        assertNull("not into its own subcategory", b.removal(top.id, desk.id))
        assertNull("not into money in", b.removal(top.id, 8L))
        // Into a top-level category: its subcategories go with it.
        val intoShopping = b.removal(top.id, shopping)!!
        assertEquals(mapOf(top.id to shopping), intoShopping.moves)
        assertEquals(shopping, intoShopping.book.parentOf(desk.id))
        assertEquals(shopping, intoShopping.book.parentOf(chair.id))
        assertNull(intoShopping.book.own.firstOrNull { it.id == top.id })
        // Into a subcategory: they are flattened into it.
        val intoOffice = b.removal(top.id, office.id)!!
        assertEquals(mapOf(top.id to office.id, desk.id to office.id, chair.id to office.id), intoOffice.moves)
        assertEquals(listOf(office.id), intoOffice.book.own.map { it.id })
        // Into a parent that already has a subcategory of the same name: merged into that one.
        val other = ok(b.add("Desk", shopping))
        val merged = other.book.removal(top.id, shopping)!!
        assertEquals(mapOf(top.id to shopping, desk.id to other.id), merged.moves)
        assertEquals(shopping, merged.book.parentOf(chair.id))
        assertNull(merged.book.own.firstOrNull { it.id == desk.id })
        // Nothing left points at a missing id.
        for (r in listOf(intoShopping, intoOffice, merged)) for (to in r.moves.values) assertNotNull(r.book.category(to))
    }

    // ---- the roll-up ----

    private fun cell(month: String, id: Long?, net: Long, n: Int = 1) = Categories.Cell(month, id, net, n)

    @Test fun withNoSubcategoriesTheRollUpIsTodaysPerCategoryNetting() {
        val cells = listOf(cell("2026-11", transport, 500_00, 2), cell("2026-11", shopping, 300_00), cell("2026-12", transport, -100_00, 0), cell("2026-12", shopping, 250_00), cell("2026-12", null, 40_00))
        val lines = Categories.rollUp(cells, CategoryBook())
        // Today's rule: each category's month counts no less than nothing, then months add up; a category at nothing is left out.
        assertEquals(listOf(transport to 500_00L, shopping to 550_00L, null to 40_00L).sortedByDescending { it.second }, lines.map { it.categoryId to it.totalMinor })
        assertTrue(lines.all { it.parts.isEmpty() })
        assertEquals(1_090_00L, Categories.total(lines))
    }

    @Test fun aSubcategoryCountsInsideItsParentOnce() {
        val b = office.book; val o = office.id
        val cells = listOf(cell("2026-12", transport, 300_00, 3), cell("2026-12", o, 200_00, 2), cell("2026-12", shopping, 100_00))
        val lines = Categories.rollUp(cells, b)
        assertEquals(listOf(transport to 500_00L, shopping to 100_00L), lines.map { it.categoryId to it.totalMinor })
        assertEquals(5, lines.first().count)
        assertEquals(600_00L, Categories.total(lines))
        // The split: the parent's own payments ("Other Transport") and each subcategory.
        assertEquals(listOf(Categories.Part(transport, 300_00, 3, own = true), Categories.Part(o, 200_00, 2, own = false)), lines.first().parts)
        assertEquals("Other Transport", Categories.partName(lines.first().parts.first(), b))
        assertEquals("Office travel", Categories.partName(lines.first().parts.last(), b))
    }

    /**
     * The rule for refunds: a parent's figure nets every row of the parent and its subcategories together, per month, and counts no less
     * than nothing; a subcategory's figure nets its own rows per month. So filing payments under a subcategory never changes the parent's
     * figure or the month's total: they are exactly what they were when the payments sat in the parent.
     */
    @Test fun aRefundFiledUnderASubcategoryNetsWithinItsParent() {
        val b = office.book; val o = office.id
        // Before: everything in Transport. Rides ₹300, a cab ₹200 refunded ₹250 (more than the cab, a goodwill credit).
        val before = Categories.rollUp(listOf(cell("2026-12", transport, 300_00 + 200_00 - 250_00, 2)), b)
        // After: the cab and its refund filed under Office travel.
        val after = Categories.rollUp(listOf(cell("2026-12", transport, 300_00, 1), cell("2026-12", o, 200_00 - 250_00, 1)), b)
        assertEquals(before.single().totalMinor, after.single().totalMinor)
        assertEquals(250_00L, after.single().totalMinor)
        assertEquals(Categories.total(before), Categories.total(after))
        // The subcategory alone counts no less than nothing, so it drops out of the split; the split then adds up to more than the
        // parent (300 against 250), which the category page says in words rather than hide.
        assertEquals(listOf(transport to 300_00L), after.single().parts.map { it.categoryId to it.totalMinor })
        assertFalse(Categories.splitAddsUp(after.single()))
        // A refund within the subcategory's own spending nets there.
        val small = Categories.rollUp(listOf(cell("2026-12", transport, 300_00, 1), cell("2026-12", o, 200_00 - 50_00, 1)), b).single()
        assertEquals(450_00L, small.totalMinor)
        assertEquals(listOf(300_00L, 150_00L), small.parts.map { it.totalMinor })
        assertEquals(small.totalMinor, small.parts.sumOf { it.totalMinor })
        assertTrue(Categories.splitAddsUp(small))
    }

    @Test fun spendingOfRowsRollsUpTheSameWay() {
        val b = office.book; val o = office.id
        fun row(id: Long?, amount: Long, source: String? = null) = TxnRow(id = amount + (id ?: 0), postedAt = 0, amountMinor = amount, payee = "x", categoryId = id, categoryName = id?.let { b.name(it) }, categoryKind = "expense",
            accountName = "A", masked = "1", inStatement = false, cashflowMonth = "2026-12", payeeRaw = null, categorySource = source)
        val rows = listOf(row(transport, -300_00), row(o, -200_00), row(o, 250_00, Spending.REFUND_SOURCE))
        assertEquals(250_00L, Spending.ofRows(rows, b))
        // Without the parent link (today's book), the subcategory would be counted on its own and clamped: 300 + 0.
        assertEquals(300_00L, Spending.ofRows(rows, CategoryBook(listOf(OwnCategory(o, "Office travel", "expense")), next = o + 1)))
        // Spend rows (Brief, Budget) by name roll up to the parent's name.
        val spends = listOf(app.passbook.ai.Spend(0, 300_00, "x", "Transport", "2026-12", transport), app.passbook.ai.Spend(0, 200_00, "y", "Office travel", "2026-12", o))
        assertEquals(mapOf<String?, Long>("Transport" to 500_00), Spending.byCategory(spends, b))
    }

    // ---- one category's row on the Categories page ----

    @Test fun aCategorysRowCountsThePaymentsItsAmountIsMadeOf() {
        val b = office.book; val o = office.id
        // December: three payments filed under Transport itself, two under its subcategory Office travel, one under Shopping.
        val lines = Categories.rollUp(listOf(cell("2026-12", transport, 300_00, 3), cell("2026-12", o, 200_00, 2), cell("2026-12", shopping, 100_00)), b)
        // Transport's amount takes in Office travel's, so its count does too: five payments, not the three of its own.
        assertEquals(Categories.Figure(5, 500_00), Categories.figure(lines, b, transport))
        assertEquals(Categories.Figure(2, 200_00), Categories.figure(lines, b, o))
        assertEquals(Categories.Figure(1, 100_00), Categories.figure(lines, b, shopping))
    }

    @Test fun aCategoryWithNothingSpentInThePeriodHasNoFigure() {
        val b = office.book; val o = office.id
        // Only Transport's own payments this month. What was filed under the others in the months before is not this month's.
        val lines = Categories.rollUp(listOf(cell("2026-12", transport, 300_00, 3)), b)
        assertEquals(Categories.Figure(3, 300_00), Categories.figure(lines, b, transport))
        assertNull(Categories.figure(lines, b, o))
        assertNull(Categories.figure(lines, b, shopping))
        // A category that is not spending is never in the roll-up.
        assertNull(Categories.figure(lines, b, Seed.OWN_TRANSFER))
    }

    @Test fun categoriesWithoutChildrenAreAllowedSubcategoryParents() {
        assertFalse(CategoryBook().canHoldChildren(Seed.REFUND))
        assertTrue(CategoryBook().canHoldChildren(transport))
    }
}
