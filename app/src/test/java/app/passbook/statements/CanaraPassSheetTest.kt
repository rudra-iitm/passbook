package app.passbook.statements

import app.passbook.gmail.Extract
import app.passbook.gmail.Gmail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Canara Bank's "E- Pass Sheet" emails: statements with a password-protected PDF. Every number here is invented. */
class CanaraPassSheetTest {
    private val subject = "E- Pass Sheet For Your Account Number: XXXXXXXX9372"
    private val body = "Dear Customer, Thank you for banking with us. Your account Pass sheet is now available through E Mail in password protected PDF format. The password for opening the PDF is your Customer ID . Your account details are attached."

    @Test fun aPassSheetWithItsPdfIsAStatementOfThatAccount() {
        val r = Extract.read(subject, body, hasAttachment = true)
        assertEquals("statement", r.kind); assertEquals("9372", r.last4)
        assertEquals("bank" to "9372", Statements.subjectAccount(subject))
        assertNull(Statements.subjectAccount("Customer Satisfaction Survey"))
    }

    @Test fun gmailIsAskedForPassSheetsToo() {
        val q = Gmail.statementQuery(400)
        assertTrue(q, q.contains("subject:(statement OR \"pass sheet\")"))
        assertTrue(q, q.contains("has:attachment filename:pdf"))
    }

    @Test fun theOwnerIsToldThePasswordIsTheCustomerId() {
        val hint = Statements.passwordHint(body)!!
        assertTrue(hint, hint.contains("Customer ID"))
        // Where the email itself says nothing about the password, Canara's own rule is said.
        assertEquals("Canara Bank's statements open with your Customer ID.", Statements.hintFor("canarabank@canarabank.com", "Dear Customer, please find attached."))
        assertNull(Statements.hintFor("alerts@kotak.com", "Dear Customer, please find attached."))
    }
}
