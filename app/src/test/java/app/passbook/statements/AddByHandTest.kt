package app.passbook.statements

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AddByHandTest {
    @Test fun aPdfOfAReasonableSizeIsTaken() { assertNull(Statements.refusal("%PDF-1.7".toByteArray(), 300_000)) }
    @Test fun whatIsNotAPdfIsRefused() {
        assertEquals("That file is not a PDF.", Statements.refusal("<html>".toByteArray(), 300_000))
        assertEquals("That file is not a PDF.", Statements.refusal(ByteArray(0), 0))
    }
    @Test fun anOversizedFileIsRefused() { assertEquals("The file is larger than a statement can be (12 MB).", Statements.refusal("%PDF-1.7".toByteArray(), 13L * 1024 * 1024)) }
}
