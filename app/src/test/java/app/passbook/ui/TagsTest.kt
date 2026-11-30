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
}
