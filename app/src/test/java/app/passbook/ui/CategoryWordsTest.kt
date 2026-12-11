package app.passbook.ui

import app.passbook.data.Categories
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The words on the Categories page and in the mark and colour chooser, as they are read and as they are said. */
class CategoryWordsTest {
    @Test fun `a row's count names the period its amount is for`() {
        assertEquals("Built in · 4 payments this month", CategoriesSummary.row(builtIn = true, sub = false, figure = Categories.Figure(4, 1_250_00)))
        assertEquals("Subcategory · 1 payment this month", CategoriesSummary.row(builtIn = false, sub = true, figure = Categories.Figure(1, 300_00)))
        // Nothing this month, or not a spending category: whose it is, and no count from some other period.
        assertEquals("Yours", CategoriesSummary.row(builtIn = false, sub = false, figure = null))
        assertEquals("Built in", CategoriesSummary.row(builtIn = true, sub = false, figure = Categories.Figure(0, 0)))
        assertTrue(CategoriesSummary.NOTE.startsWith("Amounts and payment counts are this month's spending."))
    }

    @Test fun `every mark offered is said as what it shows, not by its name in the code`() {
        val said = CategoryColour.glyphs.associateWith(LookWords::glyph)
        assertEquals("Card", said[Glyph.CardIcon]); assertEquals("Document", said[Glyph.Doc]); assertEquals("House", said[Glyph.Home])
        assertEquals("Shop", said[Glyph.Store]); assertEquals("Picture", said[Glyph.Image]); assertEquals("Box", said[Glyph.Archive])
        assertEquals("Tag", said[Glyph.Tag]); assertEquals("Wallet", said[Glyph.Wallet])
        // Each is its own word, so two marks are never told apart by position alone.
        assertEquals(said.size, said.values.toSet().size)
        // A built-in category's own mark comes first and may be any glyph: none is left to its code name.
        Glyph.entries.forEach { g -> assertFalse("$g", LookWords.glyph(g).contains("Icon")); assertTrue("$g", LookWords.glyph(g).isNotBlank()) }
        assertEquals("Tag, the usual mark", LookWords.mark(Glyph.Tag, usual = true))
        assertEquals("Bank", LookWords.mark(Glyph.Bank, usual = false))
    }

    @Test fun `every colour offered has a name`() {
        // The same number of names as hues, on both themes: a colour is never "Colour 3".
        for (theme in listOf(InkColors, PaperColors)) {
            val names = PbData.hues(theme).indices.map(LookWords::hue)
            assertEquals(listOf("Indigo", "Amber", "Pink", "Teal", "Purple", "Green", "Orange", "Blue"), names)
        }
        // One past the names known still says something.
        assertEquals("Colour 9", LookWords.hue(8))
    }
}
