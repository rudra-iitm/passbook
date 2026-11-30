package app.passbook.gmail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LinksTest {
    private val sender = "hdfcbanksmartstatement@hdfcbank.bank.in"
    private val html = """
        <p>Dear Customer</p>
        <a href="https://offers.example.com/win">Win a prize</a>
        <a style="x" href='https://smart.hdfcbank.com/v/abc?x=1&amp;y=2'><b>View your</b> SmartStatement</a>
        <a href="https://www.hdfcbank.com/help">Need help?</a>
        <a href="http://smart.hdfcbank.com/v/plain">View statement</a>
        <a href="https://hdfcbank.com.example.net/v/abc">View your statement</a>
        <a href="https://smart.hdfcbank.com/v/abc?x=1&amp;y=2">Download statement</a>
    """

    @Test fun onlyTheBanksOwnHttpsLinksThatSpeakOfAStatementAreTaken() {
        assertEquals(listOf("https://smart.hdfcbank.com/v/abc?x=1&y=2"), Links.statement(html, sender))
    }

    @Test fun aLinkIsAllowedOnlyOnTheSendersOwnBanksHosts() {
        assertTrue(Links.allowed("https://smart.hdfcbank.com/a", sender)); assertTrue(Links.allowed("https://x.hdfcbank.bank.in/a", sender))
        assertFalse(Links.allowed("http://smart.hdfcbank.com/a", sender))                 // not https
        assertFalse(Links.allowed("https://hdfcbank.com.example.net/a", sender))          // the bank's name in someone else's address
        assertFalse(Links.allowed("https://www.axisbank.com/a", sender))                  // another bank
        assertFalse(Links.allowed("https://smart.hdfcbank.com/a", "someone@example.com")) // a sender that is no bank
        assertFalse(Links.allowed("not a link", sender))
    }

    @Test fun everyHostLinkedToIsListedForTheExplanation() {
        assertEquals(listOf("offers.example.com", "smart.hdfcbank.com", "www.hdfcbank.com", "hdfcbank.com.example.net"), Links.hosts(html))
    }

    @Test fun anAddressWrittenWithCharacterReferencesIsReadBack() {
        assertEquals("https://smart.hdfcbank.com/v?a=1&b=2", Links.unescape(" https://smart.hdfcbank.com/v?a&#x3D;1&amp;b&#61;2\n"))
    }

    @Test fun aSignpostPageIsFollowedToWhereItPoints() {
        assertEquals("https://smart.hdfcbank.com/f/s.pdf?k=1", Links.forward("<html><meta http-equiv=\"refresh\" content=\"0; url=/f/s.pdf?k=1\"></html>", "https://smart.hdfcbank.com/v/abc"))
        assertEquals("https://smart.hdfcbank.com/v/s.pdf", Links.forward("<a href=\"s.pdf\">Download</a>", "https://smart.hdfcbank.com/v/abc"))
        assertEquals(null, Links.forward("<p>Please sign in</p>", "https://smart.hdfcbank.com/v/abc"))
    }

    @Test fun theShapeOfAnAddressHidesWhatIsInIt() {
        assertEquals("smart.hdfcbank.com/x/xxxxxxx-xx?token&id", Links.shape("https://smart.hdfcbank.com/v/abcDefg-12?token=SECRET9&id=4821"))
    }
}
