package app.passbook.ui

import app.passbook.data.TxnRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Names of people and reference numbers here are made up. */
class MerchantBrandsTest {
    private fun name(payee: String?) = MerchantBrands.match(payee)?.name
    private fun domain(payee: String?) = MerchantBrands.match(payee)?.domain

    @Test fun plainMerchants() {
        assertEquals("Swiggy", name("Swiggy"))
        assertEquals("swiggy.com", domain("SWIGGY"))
        assertEquals("Zomato", name("Zomato Ltd"))
        assertEquals("Blinkit", name("Blinkit"))
        assertEquals("Zepto", name("ZEPTO MARKETPLACE PRIVATE LIMITED"))
        assertEquals("Flipkart", name("Flipkart Internet Pvt Ltd"))
        assertEquals("Uber", name("Uber India Systems"))
        assertEquals("Netflix", name("NETFLIX.COM"))
        assertEquals("Airtel", name("Airtel Payments"))
        assertEquals("MakeMyTrip", name("Make My Trip India"))
        assertEquals("IndianOil", name("INDIAN OIL CORPORATION"))
        assertEquals("Google Play", name("Google Play"))
        assertEquals("Domino's", name("Domino's Pizza"))
    }

    @Test fun trailingPlaceOrOrderIsFine() {
        assertEquals("Swiggy", name("Swiggy Bangalore"))
        assertEquals("Zomato", name("ZOMATO ORDER 48213"))
    }

    @Test fun swishAndItsLegalName() {
        assertEquals("justswish.in", domain("Swish"))
        assertEquals("Swish", name("MUNCHMART TECHNOLOG"))
        assertEquals("Swish", name("Munchmart Technologies Private Limited"))
        assertEquals("Swish", name("M/S MUNCHMART TECHNOLOGIES PRIV"))
        assertNull(name("Swish Fernandes"))
        assertNull(name("Swishy Salon"))
    }

    @Test fun legalNamesAndTruncation() {
        assertEquals("Swiggy", name("BUNDL TECHNOLOGIES P"))
        assertEquals("Swiggy", name("BUNDL TECHNOLO"))
        assertEquals("Zepto", name("KIRANAKART TECH"))
        assertEquals("Rapido", name("Roppen Transportation Services"))
        assertNull("only the first word is not enough", name("Bundl"))
        assertNull(name("Technologies Bundl"))
    }

    @Test fun longerPhraseWins() {
        assertEquals("Amazon Pay", name("Amazon Pay"))
        assertEquals("Amazon Pay", name("AMAZON PAY INDIA PRIVA"))
        assertEquals("Amazon Pay", name("AMAZONPAY"))
        assertEquals("Amazon", name("Amazon"))
        assertEquals("Amazon", name("Amazon Seller Services"))
        assertEquals("Swiggy Instamart", name("Swiggy Instamart"))
        assertEquals("Prime Video", name("Amazon Prime Video"))
        assertEquals("Google", name("Google India Digital"))
        assertEquals("Google One", name("GOOGLE ONE"))
    }

    @Test fun gatewayPrefixes() {
        assertEquals("Swiggy", name("PAYU*SWIGGY"))
        assertEquals("Zomato", name("WWW ZOMATO COM"))
        assertEquals("MakeMyTrip", name("CCA*MAKEMYTRIP"))
        assertEquals("BookMyShow", name("RAZORPAY BOOKMYSHOW"))
    }

    @Test fun appleTheCompanyAndAppleThePerson() {
        assertEquals("Apple", name("Apple"))
        assertEquals("Apple", name("APPLE.COM/BILL"))
        assertEquals("Apple", name("Apple Media Services"))
        assertEquals("Apple", name("Apple India Pvt Ltd"))
        assertEquals("Apple", name("APPLE SERVIC"))
        assertNull(name("Apple Mathew"))
        assertNull(name("Apple K"))
        assertNull(name("Applewood Furniture"))
        assertNull(name("Green Apple Stores"))
    }

    @Test fun ordinaryWordsNeedContext() {
        assertEquals("Jio", name("Jio Prepaid"))
        assertEquals("Jio", name("Reliance Jio Infocomm"))
        assertNull(name("Jio Thomas"))
        assertEquals("Shell", name("Shell Petrol"))
        assertNull(name("Shell Dsouza"))
        assertEquals("IndiGo", name("Indigo Airlines"))
        assertNull(name("Indigo Paints"))
        assertEquals("CRED", name("CRED"))
        assertNull(name("Cred Avenue Finance"))
        assertNull(name("Steam"))
        assertNull(name("Booking"))
    }

    @Test fun peoplesNames() {
        assertNull(name("Asha Rao"))
        assertNull(name("Meera K"))
        assertNull(name("Rohan Uberoi"))
        assertNull("a brand word after a first name is a person or a small shop", name("Ravi Zomato"))
        assertNull(name("Nayara Menon"))
        assertNull(name("Behrouz Irani"))
        assertNull(name("Haldiram Agarwal"))
        assertNull(name("Pvr Rao"))
        assertNull(name("Amazonia Travels"))
        assertNull(name("Sri Airtel Recharge Point"))
    }

    @Test fun upiHandles() {
        assertEquals("Swiggy", name("swiggy.stores@axb"))
        assertEquals("Zomato", name("zomato-order@ptybl"))
        assertNull("the bank part of a handle says nothing about the payee", name("asha.rao@paytm"))
        assertNull(name("meera.apple@okbank"))
        assertNull(name("apple@okbank"))
        assertNull(name("paytmqr2810050501011abc@paytm"))
        assertNull(name("9800000000@ybl"))
    }

    @Test fun nothingToMatch() {
        assertNull(name(null)); assertNull(name("")); assertNull(name("   ")); assertNull(name("***"))
    }

    // ---- Own transfers ----

    private fun row(id: Long, amount: Long, account: String, at: Long, source: String? = "transfer") = TxnRow(
        id, at, amount, null, 9, "Own transfer", "transfer", account, "0000", false, "2026-11", null, source,
    )

    @Test fun transferEndsArePaired() {
        val hour = 3_600_000L
        val rows = listOf(
            row(1, -500000, "Kaveri Bank Savings", 10 * hour), row(2, 500000, "Sahyadri Bank Salary", 11 * hour),
            row(3, -500000, "Kaveri Bank Savings", 200 * hour),                 // other end never seen
            row(4, 70000, "Kaveri Bank Savings", 12 * hour, source = "cloud"),  // no outgoing row of the same amount
        )
        val pairs = Transfers.counterparts(rows)
        assertEquals(2L, pairs[1]?.id); assertEquals(1L, pairs[2]?.id)
        assertNull(pairs[3]); assertNull(pairs[4])
    }

    @Test fun transferNeverPairsWithinOneAccount() {
        val rows = listOf(row(1, -100, "Kaveri Bank Savings", 0), row(2, 100, "Kaveri Bank Savings", 1000))
        assertEquals(0, Transfers.counterparts(rows).size)
    }
}

/** Canara cuts a payee to about twelve characters. Only what the merchant table already knows is mapped. Names are made up. */
class CutPayeeTest {
    private fun name(payee: String?) = MerchantBrands.match(payee)?.name

    @Test fun exactShortBrandsAreKnown() {
        assertEquals("Jio", name("Jio")); assertEquals("Airtel", name("Airtel")); assertEquals("Meesho", name("Meesho"))
    }

    @Test fun aBrandCutShortInItsOnlyWordIsKnownByEightLettersOrMore() {
        assertEquals("MakeMyTrip", name("Makemytr"))
        assertEquals("BookMyShow", name("BOOKMYSHO"))
        assertEquals("Travel", app.passbook.gmail.Categoriser.fromMerchant("Makemytr", true))
    }

    @Test fun anythingLessCertainIsLeftForReview() {
        assertNull(name("Makemy"))            // fewer than eight letters
        assertNull(name("Bharatpe"))          // not the beginning of any one brand word in the table
        assertNull(name("Bharat Conne"))
        assertNull(name("Sandeep stor"))
        assertNull(name("Ravi So Ku"))
        assertNull(name("Makemytr Ravi"))     // a cut word is the last word, never one followed by more
    }

    @Test fun aStatementWritesTheHandleOutWithItsGateway() {
        assertEquals("Uber", name("UPI/UBER/uber.payu@hdfc"))
        assertEquals("Swiggy", name("UPI/SWIGGY/swiggy@icici/Payment"))
        assertNull(name("UPI/RAHUL SHARMA/rahul.s@okhdfc"))
    }

    @Test fun aHiddenCardNumberInFrontOfTheMerchantIsSkipped() {
        assertEquals("Zomato", name("POS 4521XXXXXXXX1234 ZOMATO LTD"))
        assertEquals("Amazon", name("XX1234 AMAZON"))
        assertNull(name("POS 4521XXXXXXXX1234 RAVI KUMAR"))
        assertNull(name("1234 ZOMATO"))   // plain digits are not a hidden card number
    }
}
