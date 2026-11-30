package app.passbook.statements

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.passbook.ai.Secrets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** A PDF that breaks the reader must cost one failed statement, never the sync, and never every sync after it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class PdfGuardTest {
    private lateinit var db: StatementDb
    private val context get() = ApplicationProvider.getApplicationContext<android.app.Application>()

    @Before fun open() { db = Room.inMemoryDatabaseBuilder(context, StatementDb::class.java).allowMainThreadQueries().build() }
    @After fun close() { db.close() }

    @Test fun anyErrorWhileReadingIsAFailedStatementNotACrash() {
        assertTrue(PdfText.guarded { throw StackOverflowError() } is PdfText.Result.Failed)
        assertTrue(PdfText.guarded { throw OutOfMemoryError() } is PdfText.Result.Failed)
        assertTrue(PdfText.guarded { throw IllegalStateException("bad xref") } is PdfText.Result.Failed)
        assertTrue(PdfText.guarded { throw NoClassDefFoundError("x") } is PdfText.Result.Failed)
        assertThrows(CancellationException::class.java) { PdfText.guarded { throw CancellationException("stopped") } }
    }

    @Test fun aPdfWithFarMorePagesThanAStatementIsNotRead() {
        assertEquals(null, PdfText.pageRefusal(12))
        assertEquals(null, PdfText.pageRefusal(PdfText.MAX_PAGES))
        assertTrue(PdfText.pageRefusal(PdfText.MAX_PAGES + 1)!!.contains("${PdfText.MAX_PAGES}"))
    }

    @Test fun aPdfThatStoppedTheAppTwiceIsNotTriedAgain() = runBlocking {
        val dao = db.dao()
        val id = "m1:0"
        File(File(context.filesDir, "statements").apply { mkdirs() }, "m1_0.pdf").writeText("%PDF-1.4 not really")
        // Two earlier runs began opening it and never finished: the process died inside the PDF reader.
        dao.upsert(StatementDoc(id, "m1", "alerts@bank.example", "Statement", "s.pdf", 1L, null, StatementDoc.LOCKED, note = Statements.opening(2)))
        Statements.unlock(context, dao, Secrets(context))
        val after = dao.allDocs().single()
        assertEquals(StatementDoc.FAILED, after.status)
        assertTrue(after.note!!.contains("not tried again"))
    }

    @Test fun anAttemptIsCountedBeforeThePdfIsOpened() {
        assertEquals(0, Statements.attempts(null))
        assertEquals(0, Statements.attempts("The saved password did not open this file."))
        assertEquals(1, Statements.attempts(Statements.opening(1)))
        assertEquals(2, Statements.attempts(Statements.opening(2)))
    }
}
