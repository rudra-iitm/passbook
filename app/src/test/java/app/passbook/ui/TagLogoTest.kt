package app.passbook.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** A tag's or title's brand, and the logo it lends a row whose payee has none. Invented people's names only. */
class TagLogoTest {
    private fun of(label: String?) = BrandFromLabel.of(label)?.name

    @Test fun aLabelNamesTheBrandAnywhereInIt() {
        assertEquals("Rapido", of("Rapido"))
        assertEquals("Rapido", of("rapido rides"))
        assertEquals("Rapido", of("RAPIDO!"))
        assertEquals("Rapido", of("Office (Rapido)"))
        assertEquals("Uber", of("Uber auto"))
        assertEquals("Swiggy", of("Swiggy dinner"))
        assertEquals("Swiggy", of("Dinner from Swiggy"))
        assertEquals("Zomato", of("Zomato"))
        assertEquals("Netflix", of("Netflix"))
        assertEquals("Airtel", of("Airtel recharge"))
        assertEquals("BigBasket", of("BigBasket"))
        assertEquals("BigBasket", of("big basket weekly"))
        assertEquals("Ola", of("Ola"))
        assertEquals("Ola", of("Ola auto"))
        assertEquals("Namma Yatri", of("Namma Yatri to office"))
        assertEquals("Blinkit", of("blinkit"))
        assertEquals("Zepto", of("Zepto top-up"))
        assertEquals("JioMart", of("JioMart"))
        assertEquals("PhonePe", of("PhonePe"))
        assertEquals("Paytm", of("Paytm wallet"))
        assertEquals("Amazon", of("Amazon order"))
        assertEquals("Flipkart", of("Flipkart sale"))
        assertEquals("Myntra", of("Myntra"))
        assertEquals("IRCTC", of("IRCTC tickets"))
        assertEquals("MakeMyTrip", of("MakeMyTrip Goa"))
        assertEquals("BookMyShow", of("BookMyShow"))
        assertEquals("JioHotstar", of("Hotstar"))
        assertEquals("Spotify", of("Spotify family"))
        assertEquals("Jio", of("Jio"))
        assertEquals("Jio", of("Jio recharge"))
        assertEquals("Vi", of("Vi recharge"))
        assertEquals("Vi", of("Vi"))
        assertEquals("BSES", of("BSES bill"))
        assertEquals("Tata Power", of("Tata Power"))
    }

    @Test fun theLongestBrandWinsAndOnlyOneBrandMayBeNamed() {
        assertEquals("Swiggy Instamart", of("Swiggy Instamart run"))
        assertEquals("Prime Video", of("Amazon Prime Video"))
        assertNull(of("Swiggy and Zomato"))
        assertNull(of("Uber or Rapido"))
        assertNull(of("Swiggy Instamart and Zepto"))
        assertEquals("Swiggy", of("Swiggy Swiggy"))
    }

    @Test fun wholeWordsOnlyAndOrdinaryWordsAreNotBrands() {
        assertNull(of("Rapid transfer"))
        assertNull(of("Kolkata trip"))
        assertNull(of("Olam"))
        assertNull(of("Office travel"))
        assertNull(of("Auto ride"))
        assertNull(of("Apple pie"))          // a strict brand needs nothing but its own words around it
        assertNull(of("Vineet"))
        assertNull(of("Uberoi"))
        assertNull(of("Jiotastic"))
        assertNull(of(""))
        assertNull(of("   "))
        assertNull(of(null))
    }

    @Test fun aLabelIsResolvedOnceAndRemembered() {
        val a = BrandFromLabel.of("Rapido rides")
        assertSame(a, BrandFromLabel.of("Rapido rides"))
        assertSame(BrandFromLabel.of("rapido rides"), BrandFromLabel.of("Rapido  Rides"))
    }

    @Test fun theNewBrandsAlsoNameAPayeeStrictly() {
        assertEquals("Ola", MerchantBrands.match("OLA")?.name)
        assertEquals("Ola", MerchantBrands.match("Ola Cabs")?.name)
        assertEquals("Ola", MerchantBrands.match("ANI Technologies Pvt Ltd")?.name)
        assertNull(MerchantBrands.match("Ola Fernandes"))
        assertEquals("BigBasket", MerchantBrands.match("BIGBASKET")?.name)
        assertEquals("IRCTC", MerchantBrands.match("IRCTC WEB")?.name)
        assertEquals("BSES", MerchantBrands.match("BSES Rajdhani")?.name)
        // Brands whose sites serve no usable icon (or another company's) are left out: a wrong logo is worse than none.
        assertNull(MerchantBrands.match("BLUSMART MOBILITY"))
        assertNull(MerchantBrands.match("DUNZO DAILY"))
        // "Vi" alone is a label word only: a payee called "Vi" is not the telecom company.
        assertNull(MerchantBrands.match("Vi"))
    }

    @Test fun everyBrandCanBeFoundByNameForChoosingByHand() {
        assertEquals("rapido.bike", MerchantBrands.byName("rapido")?.domain)
        assertNull(MerchantBrands.byName("Nobody"))
        val names = MerchantBrands.all.map { it.name }
        assertEquals(names.distinct(), names)
        assertTrue("Rapido" in names && "Ola" in names && "BigBasket" in names)
        assertEquals(listOf("Rapido"), MerchantBrands.search("rapi").map { it.name })
        assertTrue(MerchantBrands.search("swig").map { it.name }.containsAll(listOf("Swiggy", "Swiggy Instamart")))
    }

    // ---- The row's mark ----

    private val swiggy = MerchantBrands.byName("Swiggy")!!
    private fun mark(payee: String, title: String? = null, tags: List<String> = emptyList(), sub: String? = null, purpose: Boolean = false, tagBrand: (String) -> Brand? = BrandFromLabel::of): RowLabel.Mark {
        val label = if (purpose) RowLabel.of(payee, title, tags, "Teal", null, subcategory = sub) else null
        return RowLabel.mark(Brands.merchant(payee), title, tags, sub, label, tagBrand)
    }
    private fun logo(m: RowLabel.Mark) = (m as? RowLabel.Mark.Logo)?.brand?.name

    @Test fun thePayeesOwnLogoComesFirst() {
        val m = mark("Swiggy", title = "Rapido", tags = listOf("Uber"), purpose = true)
        assertEquals("Swiggy", logo(m)); assertTrue((m as RowLabel.Mark.Logo).own)
        // By purpose with a purpose that names no brand, a branded payee still keeps its logo.
        assertEquals(RowLabel.Mark.Logo(swiggy, own = true), mark("Swiggy", tags = listOf("Goa trip"), purpose = true))
    }

    @Test fun aStrangersPaymentTakesTheBrandOfItsTitleThenTagThenSubcategory() {
        assertEquals("Rapido", logo(mark("R. Venkat", tags = listOf("Rapido"))))
        assertEquals("Rapido", logo(mark("R. Venkat", tags = listOf("Rapido"), purpose = true)))
        assertEquals("Swiggy", logo(mark("Cafe Aroma", title = "Swiggy dinner", tags = listOf("Rapido"), sub = "Uber rides")))
        assertEquals("Rapido", logo(mark("R. Venkat", title = "Ride home", tags = listOf(TxnExtras.BOOKMARK, "Office travel", "Rapido"), sub = "Uber rides", purpose = true)))
        assertEquals("Uber", logo(mark("R. Venkat", title = "Ride home", tags = listOf("Office travel"), sub = "Uber rides", purpose = true)))
        assertTrue(!(mark("R. Venkat", tags = listOf("Rapido")) as RowLabel.Mark.Logo).own)
    }

    @Test fun thePurposeGlyphOnlyWhenNothingNamesABrandAndOnlyByPurpose() {
        assertEquals(RowLabel.Mark.Purpose, mark("R. Venkat", tags = listOf("Office travel"), purpose = true))
        assertEquals(RowLabel.Mark.Monogram, mark("R. Venkat", tags = listOf("Office travel")))
        assertEquals(RowLabel.Mark.Monogram, mark("R. Venkat", purpose = true))
        assertEquals(RowLabel.Mark.Monogram, mark("R. Venkat", tags = listOf(TxnExtras.BOOKMARK), purpose = true))
    }

    @Test fun aTagsOwnChoiceDecidesWhatItNames() {
        val none: (String) -> Brand? = { null }
        assertEquals(RowLabel.Mark.Purpose, mark("R. Venkat", tags = listOf("Rapido"), purpose = true, tagBrand = none))
        val style = TagStore.Style(logo = TagStore.Style.NO_LOGO)
        assertNull(TagStore.brandOf("Rapido", style))
        assertEquals("Rapido", TagStore.brandOf("Rapido", null)?.name)
        assertEquals("Rapido", TagStore.brandOf("Rapido", TagStore.Style(Glyph.Clock, 2))?.name)   // a colour or glyph set earlier keeps the default
        assertEquals("Uber", TagStore.brandOf("Office travel", TagStore.Style(logo = "Uber"))?.name)
        assertNull(TagStore.brandOf("Office travel", null))
        assertNull(TagStore.brandOf("Office travel", TagStore.Style(logo = "No such brand")))
    }

    @Test fun aTagStylesLogoIsStoredBesideItsGlyphAndColour() {
        val s = TagStore.Style(Glyph.Clock, 3, logo = "Uber")
        assertEquals("Clock|3|Uber", s.text)
        assertEquals(s, TagStore.Style.parse(s.text))
        val off = TagStore.Style(Glyph.Tag, null, logo = TagStore.Style.NO_LOGO)
        assertEquals(off, TagStore.Style.parse(off.text))
        // A style with no logo choice is written as before, so an older copy of the app still reads it.
        assertEquals("Clock|3", TagStore.Style(Glyph.Clock, 3).text)
        assertEquals(TagStore.Style(Glyph.Clock, 3), TagStore.Style.parse("Clock|3"))
        assertEquals(mapOf("office travel" to s), TagStore.read(mapOf("tagstyle.office travel" to "Clock|3|Uber")).styles)
        // Renamed, the choice goes with the tag.
        assertEquals(mapOf("tagstyle.office travel" to null, "tagstyle.commute" to "Clock|3|Uber"), TagStore.moved(TagStore.read(mapOf("tagstyle.office travel" to "Clock|3|Uber")), "Office travel", "Commute"))
    }

    @Test fun theStyleSheetDefaultsToTheNamesBrandAndStoresOnlyAChange() {
        // Opened on "Rapido" and saved untouched: nothing is stored, and the tag shows Rapido's logo.
        assertNull(TagStore.saved("Rapido", Glyph.Tag, null, null))
        assertNull(TagStore.saved("Rapido", Glyph.Tag, null, "Rapido"))
        assertEquals("Rapido", TagStore.brandOf("Rapido", TagStore.saved("Rapido", Glyph.Tag, null, null))?.name)
        // Switched back to a glyph: kept, so the name no longer lends its logo.
        val glyph = TagStore.saved("Rapido", Glyph.Clock, null, TagStore.Style.NO_LOGO)
        assertEquals(TagStore.Style(Glyph.Clock, null, TagStore.Style.NO_LOGO), glyph)
        assertNull(TagStore.brandOf("Rapido", glyph))
        // A tag that names nothing: "no logo" is simply the default; a brand chosen by hand is kept by its name.
        assertNull(TagStore.saved("Office travel", Glyph.Tag, null, TagStore.Style.NO_LOGO))
        assertEquals(TagStore.Style(logo = "Uber"), TagStore.saved("Office travel", Glyph.Tag, null, "uber"))
        assertEquals("Uber", TagStore.brandOf("Office travel", TagStore.saved("Office travel", Glyph.Tag, null, "Uber"))?.name)
        assertNull(TagStore.saved("Office travel", Glyph.Tag, null, "Nonsense"))
    }

    @Test fun withLogosOffABrandLentByALabelShowsTheBrandsColouredInitial() {
        val rapido = MerchantBrands.byName("Rapido")!!
        val t = RowLabel.Mark.Logo(rapido, own = false).tile("R. Venkat")
        assertEquals("Rapido", t.fallback)               // the tile's letters are the brand's, not the stranger's
        assertEquals(BrandLook.colour(rapido), t.tint)
        assertTrue(t.tint != null)
        // The payee's own brand keeps the payee's letters and hue, as before.
        val own = RowLabel.Mark.Logo(swiggy, own = true).tile("Swiggy Bangalore")
        assertEquals("Swiggy Bangalore", own.fallback); assertNull(own.tint)
        assertEquals("R", BrandLook.initials("Rapido")); assertEquals("NY", BrandLook.initials("Namma Yatri"))
    }
}
