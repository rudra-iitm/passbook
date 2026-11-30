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
}
