package app.passbook.statements

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.passbook.ai.GeminiConsent
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Statement text goes to Gemini cloud only when the owner said so, and a statement held back says why. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CloudConsentTest {
    private lateinit var db: StatementDb
    private val context get() = ApplicationProvider.getApplicationContext<android.app.Application>()

    @Before fun open() { db = Room.inMemoryDatabaseBuilder(context, StatementDb::class.java).allowMainThreadQueries().build() }
    @After fun close() { db.close() }

    private fun opened(id: String, kind: String? = null) = StatementDoc(id, id, "alerts@bank.example", "Statement", "s.pdf", 1L, null, StatementDoc.TEXT, pages = 1, text = "ACCOUNT 1234 5678 9012\nrows", accountKind = kind)

    @Test fun withSendingSwitchedOffNoStatementGoesToTheCloud() = runBlocking {
        val dao = db.dao()
        dao.upsert(opened("a:0")); dao.upsert(opened("h:0", Statements.HOLDINGS))
        // The key is real-looking but no request may be made: the run must stop before reaching the network.
        val (read, why) = Statements.read(dao, "AIza-not-a-real-key-000000000", "gemini-x", sendToCloud = false)
        assertEquals(0, read)
        assertEquals(Statements.notReadWhy(hasKey = true, sendStatements = false), why)
        assertEquals(Statements.notReadWhy(hasKey = true, sendStatements = false), Statements.readHoldings(dao, "AIza-not-a-real-key-000000000", "gemini-x", sendToCloud = false))
        assertEquals(0, Statements.nameHoldings(context, dao, "AIza-not-a-real-key-000000000", "gemini-x", sendToCloud = false))
        assertTrue(dao.allDocs().all { it.status == StatementDoc.TEXT })
    }

    @Test fun aHeldBackStatementSaysWhyInPlainWords() {
        assertTrue(Statements.notReadWhy(hasKey = false, sendStatements = false)!!.contains("Gemini key"))
        assertTrue(Statements.notReadWhy(hasKey = true, sendStatements = false)!!.contains("Send statements to Gemini cloud"))
        assertNull(Statements.notReadWhy(hasKey = true, sendStatements = true))
    }

    @Test fun anInstallThatAlreadyHadAKeyKeepsReadingStatementsANewOneStartsOff() {
        assertTrue(GeminiConsent.firstStatements(keySaved = true))
        assertFalse(GeminiConsent.firstStatements(keySaved = false))
    }
}
