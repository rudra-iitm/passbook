package app.passbook.ui

import app.passbook.data.TxnRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Rows by purpose: the owner's titles, how a row is named, day headers, and a tag's own mark and colour. Invented names only. */
class PurposeRowsTest {
    private var next = 0L
    private fun row(payee: String?, rupees: Long, kind: String? = "expense", source: String? = "cloud", excluded: Boolean = false, cat: String? = "People") =
        TxnRow(++next, 1_000L * next, rupees * 100, payee, 1, cat, kind, "Teal Bank", "3141", true, "2026-12", payee, source, "UPI", excluded)

    @Test fun aTitleIsASixthFieldThatOlderEntriesDoNotHave() {
        val x = TxnExtras.Extra(note = "n", tags = listOf("Office travel"), title = "Cab")
        assertEquals(x, TxnExtras.decode(TxnExtras.encode(x)))
        val plain = TxnExtras.Extra(note = "n")
        assertEquals(5, TxnExtras.encode(plain).split("\t").size)          // read by an older copy of the app exactly as before
        assertFalse(TxnExtras.Extra(title = "Cab").empty)
        assertEquals("Hair oil", TxnExtras.title("  Hair   oil "))
    }

    @Test fun manyRowsAreTitledAtOnceAndTitlesAreOfferedPayeeFirstThenMostUsed() {
        val current = mapOf(1L to TxnExtras.Extra(title = "Cab"), 2L to TxnExtras.Extra(title = "Cab"), 3L to TxnExtras.Extra(title = "Flat"), 4L to TxnExtras.Extra(title = "Hair oil"))
        assertEquals(setOf(3L, 5L), TxnExtras.titled(current, listOf(1L, 3L, 5L), "Cab").keys)
        assertTrue(TxnExtras.titled(current, listOf(1L), "")[1L]!!.empty)
        val payees = mapOf(1L to "R. Venkat", 2L to "S. Iyer", 3L to "Lakeview Homes", 4L to "Lotus Pharmacy")
        assertEquals(listOf("Flat", "Cab", "Hair oil"), TxnExtras.titleSuggestions(current, "lakeview homes", payees::get))
        assertEquals(listOf("Cab", "Flat", "Hair oil"), TxnExtras.titleSuggestions(current, "Nobody", payees::get))
        assertEquals(listOf("Hair oil"), TxnExtras.titleSuggestions(current, null, payees::get, typed = "oil"))
    }

    @Test fun aRowIsNamedByTitleThenSubcategoryThenTagThenPayee() {
        val t = RowLabel.of("R. Venkat", "Cab", listOf("Office travel"), "Teal ··3141", "9:10 am")
        assertEquals("Cab", t.title); assertEquals("R. Venkat · Teal ··3141 · 9:10 am", t.second); assertEquals(RowLabel.Source.Title, t.source)
        assertEquals(RowLabel.Source.Subcategory, RowLabel.of("R. Venkat", "", listOf("Office travel"), "Teal", null, subcategory = "Office cabs").source)
        val byTag = RowLabel.of("R. Venkat", null, listOf(TxnExtras.BOOKMARK, "Office travel"), "Teal", null)
        assertEquals("Office travel", byTag.title); assertEquals("Office travel", byTag.tag); assertEquals("R. Venkat · Teal", byTag.second)
        val byPayee = RowLabel.of("R. Venkat", " ", listOf(TxnExtras.BOOKMARK), "Teal", "9:10 am")
        assertEquals("R. Venkat", byPayee.title); assertEquals("Teal · 9:10 am", byPayee.second); assertEquals(RowLabel.Source.Payee, byPayee.source)
        // A title that is the payee's own name is not said twice.
        assertEquals("Teal", RowLabel.of("Lakeview Homes", "lakeview homes", emptyList(), "Teal", null).second)
    }

    @Test fun theAvatarIsThePurposeGlyphOnlyWhenTheOwnersPurposeNamesTheRow() {
        assertEquals(RowLabel.Avatar.Purpose, RowLabel.avatar(RowLabel.of("Swiggy Instamart", "Party snacks", emptyList(), "Teal", null)))
        assertEquals(RowLabel.Avatar.Purpose, RowLabel.avatar(RowLabel.of("Swiggy Instamart", null, emptyList(), "Teal", null, subcategory = "Office cabs")))
        assertEquals(RowLabel.Avatar.Purpose, RowLabel.avatar(RowLabel.of("Swiggy Instamart", null, listOf("Goa trip"), "Teal", null)))
        // Nothing set by the owner (a bookmark is not a purpose): the row keeps its payee's logo or initials, as by payee.
        assertEquals(RowLabel.Avatar.Payee, RowLabel.avatar(RowLabel.of("Swiggy Instamart", " ", listOf(TxnExtras.BOOKMARK), "Teal", null)))
        assertEquals(RowLabel.Avatar.Payee, RowLabel.avatar(RowLabel.of("R. Venkat", null, emptyList(), "Teal", null)))
        // Not by purpose at all: the payee's mark.
        assertEquals(RowLabel.Avatar.Payee, RowLabel.avatar(null))
    }

    @Test fun theListOpensByPurposeOnlyOnceTheOwnerHasNamedSomething() {
        assertFalse(RowLabel.purposeByDefault(emptyMap()))
        assertFalse(RowLabel.purposeByDefault(mapOf(1L to TxnExtras.Extra(note = "x", tags = listOf(TxnExtras.BOOKMARK)))))
        assertTrue(RowLabel.purposeByDefault(mapOf(1L to TxnExtras.Extra(title = "Cab"))))
        assertTrue(RowLabel.purposeByDefault(mapOf(1L to TxnExtras.Extra(tags = listOf("Goa trip")))))
    }

    @Test fun dayHeadersNameTheDayAndNetOnlyCountedMoneyThatIsNotATransfer() {
        val today = LocalDate.of(2026, 12, 2)
        assertEquals("Today, 2 December", DayHeader.label(today, today))
        assertEquals("Yesterday, 1 December", DayHeader.label(today.minusDays(1), today))
        assertEquals("Monday, 30 November", DayHeader.label(LocalDate.of(2026, 11, 30), today))
        assertEquals("Wednesday, 31 December 2025", DayHeader.label(LocalDate.of(2025, 12, 31), today))
        val rows = listOf(row("Cab", -120), row("Salary", 50_000, kind = "income", cat = "Salary"), row("Me", -10_000, kind = "transfer", source = "transfer", cat = "Own transfer"),
            row("Ghost", -999, excluded = true), row("Card", -5_000, kind = "transfer", cat = "Card payment"))
        assertEquals(4_988_000L, DayHeader.net(rows))
    }

    @Test fun aTagsMarkAndColourAreKeptAndFollowARename() {
        val st = TagStore.Style(Glyph.Clock, 3)
        assertEquals(st, TagStore.Style.parse(st.text)); assertEquals(null, TagStore.Style.parse("Nonsense|2"))
        val s = TagStore.read(mapOf("tagstyle.office travel" to "Clock|3", "limit.Rent" to "100"))
        assertEquals(mapOf("office travel" to st), s.styles)
        assertTrue(TagStore.ours("tagstyle.office travel"))
        assertEquals(mapOf("tagstyle.office travel" to null, "tagstyle.commute" to "Clock|3"), TagStore.moved(s, "Office travel", "Commute"))
    }
}
