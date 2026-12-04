package app.passbook.gmail

import app.passbook.ai.Categories
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Adding a brand to the logo table ([app.passbook.ui.MerchantBrands]) must not move any payment's category. The expected lines
 * (test resource categoriser-logo-golden.txt) were produced by the categoriser before the brands for tag and title logos were added;
 * every payee is a brand (old or new) in several spellings, a near-miss, or a sample-data payee. Invented people's names only.
 */
class CategoriserLogoTableTest {
    private val payees = listOf(
        "Ola", "OLA", "Ola Cabs", "OLACABS", "Ola Fernandes", "ANI Technologies Pvt Ltd", "Ola Money", "Ola Electric", "Ola Auto",
        "BluSmart", "BLUSMART MOBILITY", "Blu Smart", "BigBasket", "BIG BASKET", "Supermarket Grocery Supplies", "bigbasket.com", "BIGBASKE",
        "Dunzo", "DUNZO DAILY", "IRCTC", "IRCTC WEB", "IRCTC E TICKETING", "BSES", "BSES Rajdhani", "BSES YAMUNA POWER", "Tata Power", "TATA POWER DDL",
        "Rapido", "RAPIDO BIKE", "Roppen Transportation", "Uber", "Uber India Systems", "Namma Yatri", "Blinkit", "Zepto", "JioMart", "Swiggy", "Zomato",
        "PhonePe", "Paytm", "PAYTM FASTAG", "Amazon", "Flipkart", "Myntra", "MakeMyTrip", "BookMyShow", "Netflix", "Hotstar", "Disney Hotstar", "Spotify",
        "Airtel", "Jio", "Jio Prepaid", "Vi", "Vodafone Idea", "Kolkata Sweets", "Rapid Transfer", "Olam Foods", "Cafe Aroma", "Greenbasket", "Metro Card",
        "Auto ride", "Dosa Corner", "Pharma Plus", "City Parking", "Brightwear", "Mega Mart", "Streamly", "ola.cabs@axis", "rapido@ybl", "bigbasket@hdfc",
    )
    private val readings = listOf(null, "People", "Shopping", "Transport")

    private fun lines(): List<String> = buildList {
        for (p in payees) for (out in listOf(true, false)) for (r in readings) {
            val d = Categoriser.decide(listOf(Categoriser.Item(p, p, out, r, "cloud")), emptyMap(), Categories.outgoing, Categories.incoming).single()
            add("$p|${if (out) "out" else "in"}|$r|${d.category}|${d.source}|${d.unsettled}")
        }
    }

    @Test fun theLogoTableMovesNoCategory() {
        val now = lines()
        System.getenv("PRINT_GOLDEN")?.let { java.io.File(it).writeText(now.joinToString("\n")); return }
        val expected = javaClass.getResource("/categoriser-logo-golden.txt")!!.readText().trim().lines()
        assertEquals(expected.size, now.size)
        expected.zip(now).forEach { (e, n) -> assertEquals(e, n) }
    }
}
