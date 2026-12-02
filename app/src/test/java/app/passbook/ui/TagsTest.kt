package app.passbook.ui

import app.passbook.data.TxnRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TagsTest {
    private var next = 0L
    private fun row(at: Long, rupees: Long, payee: String, category: String? = null) = TxnRow(++next, at, rupees * 100, payee, 1, category, "expense", "Kaveri Bank", "4821", false, "2026-03", payee, "cloud")
    private fun tagged(vararg tags: String) = TxnExtras.Extra(tags = tags.toList())

    @Test fun aTagGathersItsTransactionsWithTheirTotal() {
        val rows = listOf(row(100, -4_500, "Beach Shack", "Eating out"), row(300, -12_000, "Sea View Stay", "Travel"), row(200, -800, "Scooter Hire", "Transport"), row(400, 1_000, "Sea View Stay"), row(500, -60, "Cafe Aroma"))
        val extras = mapOf(rows[0].id to tagged("Goa trip"), rows[1].id to tagged("goa trip", "Work"), rows[2].id to tagged("Goa trip"), rows[3].id to tagged("Goa trip"))
        val g = Tags.group("GOA TRIP", rows, extras)
        assertEquals("Goa trip", g.name)                       // the first spelling is the one shown
        assertEquals(4, g.rows.size); assertEquals(1_730_000L, g.spentMinor); assertEquals(100_000L, g.receivedMinor)
        assertEquals(100L, g.from); assertEquals(400L, g.to)
        assertEquals(listOf("Travel", "Eating out", "Transport"), g.byCategory.map { it.first })
        assertEquals(listOf(400L, 300L, 200L, 100L), g.rows.map { it.postedAt })
    }

    @Test fun tagsAreListedMostRecentFirstWithBookmarksLeading() {
        val rows = listOf(row(100, -10, "A"), row(900, -10, "B"), row(500, -10, "C"))
        val extras = mapOf(rows[0].id to tagged(TxnExtras.BOOKMARK), rows[1].id to tagged("Wedding"), rows[2].id to tagged("Goa trip"))
        assertEquals(listOf(TxnExtras.BOOKMARK, "Wedding", "Goa trip"), Tags.groups(rows, extras).map { it.name })
        assertEquals(listOf("Wedding", "Goa trip"), Tags.suggestions(rows, extras))
    }

    @Test fun aTagWhoseTransactionsAreGoneIsStillATagWithNothingInIt() {
        val g = Tags.groups(emptyList(), mapOf(77L to tagged("Old trip"))).single()
        assertTrue(g.rows.isEmpty()); assertEquals(0L, g.spentMinor)
    }

    @Test fun aTagMayBeSeveralWordsAndIsTidied() {
        assertEquals("Goa trip", TxnExtras.tag("  #Goa   trip "))
        assertEquals("a b", TxnExtras.tag("a,b"))
        assertEquals(24, TxnExtras.tag("x".repeat(60)).length)
        assertEquals("", TxnExtras.tag("  # "))
    }

    @Test fun oneSearchFindsATagByName() {
        val rows = listOf(row(100, -4_500, "Beach Shack"))
        val found = Finder.search("goa", rows, mapOf(rows[0].id to tagged("Goa trip")), emptyList(), emptyList())
        assertEquals(listOf("Goa trip"), found.tags.map { it.name }); assertEquals(listOf("Beach Shack"), found.txns.map { it.payee })
    }

    @Test fun tagsNotesAndSharesSurviveTheTripThroughABackupFile() {
        val x = TxnExtras.Extra("Scooter, two days = fun!", listOf("Goa trip", "Work"), "Asha", 40_000, false)
        val text = app.passbook.backup.BackupFormat.propertiesText(mapOf("-42" to TxnExtras.encode(x)))
        val back = java.util.Properties().apply { load(text.reader()) }
        assertEquals(x, TxnExtras.decode(back.getProperty("-42")))
    }

    @Test fun entriesSavedInTheOlderFormAreStillRead() {
        val old = listOf("A note", "Goa trip,Work", "Asha", "40000", "0").joinToString("\u001F")
        assertEquals(TxnExtras.Extra("A note", listOf("Goa trip", "Work"), "Asha", 40_000, false), TxnExtras.decode(old))
        assertTrue('\t' in TxnExtras.encode(TxnExtras.Extra("A note")))
    }

    @Test fun manyTransactionsAreTaggedAtOnceAndOnlyThoseThatChangeAreWritten() {
        val full = TxnExtras.Extra(tags = (1..8).map { "t$it" })
        val current = mapOf(1L to tagged("office travel"), 2L to TxnExtras.Extra(note = "kept"), 4L to full)
        val on = TxnExtras.tagged(current, listOf(1L, 2L, 3L, 3L, 4L), "Office travel", add = true)
        assertEquals(setOf(2L, 3L), on.keys)                      // 1 has it already, in its own spelling; 4 has eight tags
        assertEquals(TxnExtras.Extra(note = "kept", tags = listOf("Office travel")), on[2L])
        val off = TxnExtras.tagged(current + on, listOf(1L, 2L, 3L), "OFFICE TRAVEL", add = false)
        assertEquals(setOf(1L, 2L, 3L), off.keys); assertTrue(off[3L]!!.empty); assertEquals("kept", off[2L]!!.note)
        assertTrue(TxnExtras.tagged(current, listOf(1L), "  # ", add = true).isEmpty())
    }

    @Test fun aRenameOntoATagInUseIsAMergeAndRemovingLeavesTheRestAlone() {
        val current = mapOf(1L to tagged("Cab", "Work"), 2L to tagged("cab", "Office travel"), 3L to tagged("Goa trip"))
        val merged = TxnExtras.renamed(current, "CAB", "office travel")
        assertEquals(setOf(1L, 2L), merged.keys)
        assertEquals(listOf("Work", "office travel"), merged[1L]!!.tags)
        assertEquals(listOf("Office travel"), merged[2L]!!.tags)       // carried both: one is kept, in the spelling it already had
        assertEquals(listOf("Work"), TxnExtras.renamed(current, "cab", "")[1L]!!.tags)
    }

    @Test fun aTagsLimitAndPinLiveBesideTheBudgetAndFollowARename() {
        val prefs = mapOf("limit." to "500000", "limit.Groceries" to "800000", "taglimit.office travel" to "550000", "taglimit.goa trip" to "0", "tagpin" to "Office travel")
        val s = TagStore.read(prefs)
        assertEquals(mapOf("office travel" to 550_000L), s.limits); assertEquals("Office travel", s.pinned)
        assertEquals(listOf("limit.", "limit.Groceries"), prefs.keys.filterNot(TagStore::ours))
        assertEquals(mapOf("taglimit.office travel" to null, "taglimit.commute" to "550000", "tagpin" to "Commute"), TagStore.moved(s, "Office Travel", "Commute"))
        // Merged into a tag with its own limit: that limit stands.
        assertEquals(mapOf("taglimit.office travel" to null, "tagpin" to "Goa"), TagStore.moved(TagStore.State(mapOf("office travel" to 1L, "goa" to 2L), "office travel"), "office travel", "Goa"))
        assertEquals(mapOf("taglimit.office travel" to null, "tagpin" to null), TagStore.moved(s, "office travel", ""))
        assertTrue(TagStore.moved(s, "Chai", "Tea").isEmpty())
    }
}
