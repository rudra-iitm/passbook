package app.passbook.gmail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A forged bank alert must not reach the ledger.
 * Regression: the address was taken from the first <...> in the From header, so `"HDFC <alerts@hdfcbank.net>" <x@forger.example>`,
 * sent from the forger's own domain with every check passing, was read as HDFC Bank's; and Gmail's own verdict was never looked at.
 */
class SendersTest {
    private val hdfc = "alerts@hdfcbank.net"
    private val gmailPass = "mx.google.com; dkim=pass header.i=@hdfcbank.net header.s=s1 header.b=AbC; spf=pass (google.com: domain of alerts@hdfcbank.net designates 203.0.113.7 as permitted sender) smtp.mailfrom=alerts@hdfcbank.net; dmarc=pass (p=REJECT sp=REJECT dis=NONE) header.from=hdfcbank.net"

    @Test fun theAddressIsTheOneAtTheEndNotOneInsideTheDisplayName() {
        val forged = "\"HDFC <alerts@hdfcbank.net>\" <hdfcbank@forger.example>"
        assertEquals("hdfcbank@forger.example", Senders.address(forged))
        assertNull(Institutions.of(Senders.address(forged)))
        assertEquals("HDFC <alerts@hdfcbank.net>", Senders.name(forged))
    }

    @Test fun ordinaryFromHeadersReadAsBefore() {
        assertEquals(hdfc, Senders.address("HDFC Bank InstaAlerts <alerts@hdfcbank.net>"))
        assertEquals("HDFC Bank InstaAlerts", Senders.name("HDFC Bank InstaAlerts <alerts@hdfcbank.net>"))
        assertEquals(hdfc, Senders.address("\"HDFC Bank\" <alerts@hdfcbank.net>"))
        assertEquals(hdfc, Senders.address("alerts@hdfcbank.net"))
        assertEquals(hdfc, Senders.name("alerts@hdfcbank.net"))
        assertEquals(hdfc, Senders.address("<alerts@hdfcbank.net> (HDFC Bank)"))
    }

    @Test fun genuineBankMailPasses() {
        assertTrue(Senders.authentic(listOf(gmailPass), hdfc))
        // Sent through a mailing service: SPF passes for the service's domain, DKIM and DMARC for the bank's.
        assertTrue(Senders.authentic(listOf("mx.google.com; dkim=pass header.i=@hdfcbank.net; spf=pass smtp.mailfrom=bounce@mailer.example; dmarc=pass (p=REJECT) header.from=hdfcbank.net"), hdfc))
        // A subdomain of the bank's own domain.
        assertTrue(Senders.authentic(listOf("mx.google.com; dkim=pass; spf=pass; dmarc=pass (p=NONE) header.from=alerts.hdfcbank.net"), "x@alerts.hdfcbank.net"))
    }

    @Test fun anExplicitFailureIsRefused() {
        assertFalse(Senders.authentic(listOf("mx.google.com; dkim=none; spf=softfail (google.com: domain of transitioning alerts@hdfcbank.net does not designate 198.51.100.9 as permitted sender) smtp.mailfrom=alerts@hdfcbank.net; dmarc=fail (p=NONE sp=NONE dis=NONE) header.from=hdfcbank.net"), hdfc))
        // No DMARC record at all, and nothing else vouches for it.
        assertFalse(Senders.authentic(listOf("mx.google.com; spf=fail smtp.mailfrom=alerts@bankofbaroda.in"), "alerts@bankofbaroda.in"))
    }

    @Test fun aVerdictForAnotherDomainIsRefused() {
        assertFalse(Senders.authentic(listOf("mx.google.com; dkim=pass header.i=@forger.example; spf=pass; dmarc=pass (p=REJECT) header.from=forger.example"), hdfc))
    }

    @Test fun onlyGmailsOwnVerdictCountsNotOneTheSenderWrote() {
        val forgedBelow = "mx.google.com; dkim=pass; spf=pass; dmarc=pass header.from=hdfcbank.net"
        val gmails = "mx.google.com; spf=fail smtp.mailfrom=alerts@hdfcbank.net; dmarc=fail (p=REJECT) header.from=hdfcbank.net"
        assertFalse(Senders.authentic(listOf(gmails, forgedBelow), hdfc))
        // A verdict from another server is not Gmail's and decides nothing.
        assertTrue(Senders.authentic(listOf("relay.example; dmarc=fail header.from=hdfcbank.net"), hdfc))
    }

    @Test fun mailWithNoVerdictIsReadAsBefore() {
        assertTrue(Senders.authentic(emptyList(), hdfc))
    }
}
