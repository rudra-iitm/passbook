package app.passbook.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a logo tile draws, for each kind of brand and each position of the "Merchant logos" switch. The fund names are schemes
 * anyone can buy; no holding, payee or amount here is anyone's.
 */
class LogoShownTest {
    // One fund house whose mark ships inside the app, one whose logo is asked of the web, and a bank of each kind.
    private val bundledFund = Brands.fund("UTI Nifty 50 Index Fund Direct Growth")
    private val fetchedFund = Brands.fund("Parag Parikh Flexi Cap Fund Direct Growth")
    private val bundledBank = Brands.bank("Axis Bank")
    private val fetchedBank = Brands.bank("Kotak Mahindra Bank")

    @Test fun `the brands this test stands on are the kinds it says they are`() {
        assertNotNull(bundledFund!!.res); assertNotNull(bundledBank!!.res)
        assertEquals(null, fetchedFund!!.res); assertEquals(null, fetchedBank!!.res)
    }

    @Test fun `with logos off nothing is asked of the web, and a mark that ships inside the app is still drawn`() {
        for (brand in listOf(fetchedFund, fetchedBank, Brands.gmail, null))
            assertSame("$brand", LogoShown.Initials, LogoShown.of(brand, logosOn = false))
        // A bundled mark asks nothing of any server, so the switch does not hide it.
        assertEquals(LogoShown.Bundled(bundledFund!!.res!!), LogoShown.of(bundledFund, logosOn = false))
        assertEquals(LogoShown.Bundled(bundledBank!!.res!!), LogoShown.of(bundledBank, logosOn = false))
        // Whatever the brand, off never yields a fetch.
        for (brand in listOf(bundledFund, fetchedFund, bundledBank, fetchedBank, Brands.gmail, null))
            assertTrue("$brand", LogoShown.of(brand, logosOn = false) !is LogoShown.Fetched)
    }

    @Test fun `with logos on a mark inside the app is drawn from the app, and nothing is asked of the web for it`() {
        assertEquals(LogoShown.Bundled(bundledFund!!.res!!), LogoShown.of(bundledFund, logosOn = true))
        assertEquals(LogoShown.Bundled(bundledBank!!.res!!), LogoShown.of(bundledBank, logosOn = true))
    }

    @Test fun `with logos on a brand with no mark inside the app is asked of the icon service by its domain`() {
        val fund = LogoShown.of(fetchedFund, logosOn = true) as LogoShown.Fetched
        assertTrue(fund.url, fund.url.contains("domain=${fetchedFund!!.domain}"))
        assertEquals(false, fund.own)
        // A brand that names its own artwork is fetched from there, and set in from the tile's edge.
        assertEquals(LogoShown.Fetched(Brands.gmail.icon!!, own = true), LogoShown.of(Brands.gmail, logosOn = true))
    }

    @Test fun `a name with no known brand is initials whatever the switch says`() {
        assertSame(LogoShown.Initials, LogoShown.of(null, logosOn = true))
        assertSame(LogoShown.Initials, LogoShown.of(Brands.fund("Corner Depot Growth Fund"), logosOn = true))
    }
}
