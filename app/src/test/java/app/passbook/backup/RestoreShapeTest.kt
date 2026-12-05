package app.passbook.backup

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.passbook.data.PassbookDb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * A restore puts in place only databases the app can open.
 * Regression: only the version number in the file header was checked, so a backup whose database had the right number but another
 * shape (damaged, or edited: an unlocked backup is a plain zip) was swapped in, and Room then refused to open it on every launch.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class RestoreShapeTest {
    @get:Rule val tmp = TemporaryFolder()
    private var n = 0

    private fun db(version: Int, hash: String?): File {
        val f = File(tmp.root, "db${n++}.db")
        SQLiteDatabase.openOrCreateDatabase(f, null).use { d ->
            d.execSQL("CREATE TABLE t (a TEXT)")
            if (hash != null) {
                d.execSQL("CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
                d.execSQL("INSERT INTO room_master_table VALUES (42, '$hash')")
            }
            d.version = version
        }
        return f
    }

    @Test fun theLedgerRoomWritesTodayHasTheShapeARestoreExpects() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val room = Room.databaseBuilder(context, PassbookDb::class.java, "shape-check.db").allowMainThreadQueries().build()
        room.openHelper.writableDatabase   // creating it writes the identity hash
        room.close()
        val file = context.getDatabasePath("shape-check.db")
        assertEquals(DbFiles.LEDGER_SCHEMAS[PassbookDb.VERSION], DbFiles.identityHash(file))
        assertTrue(DbFiles.shapeMatches(file, PassbookDb.VERSION, DbFiles.LEDGER_SCHEMAS))
    }

    @Test fun theRightVersionNumberWithAnotherShapeIsRefused() {
        assertTrue(DbFiles.shapeMatches(db(8, DbFiles.LEDGER_SCHEMAS[8]), 8, DbFiles.LEDGER_SCHEMAS))
        assertFalse(DbFiles.shapeMatches(db(8, DbFiles.LEDGER_SCHEMAS[7]), 8, DbFiles.LEDGER_SCHEMAS))
        assertFalse(DbFiles.shapeMatches(db(8, "0123456789abcdef"), 8, DbFiles.LEDGER_SCHEMAS))
        assertFalse("not a Room database", DbFiles.shapeMatches(db(8, null), 8, DbFiles.LEDGER_SCHEMAS))
    }

    @Test fun aFileThatIsNotADatabaseHasNoShape() {
        val junk = File(tmp.root, "junk.db").apply { writeBytes(ByteArray(4096) { 7 }) }
        assertNull(DbFiles.identityHash(junk))
        assertFalse(DbFiles.shapeMatches(junk, 8, DbFiles.LEDGER_SCHEMAS))
    }

    /** Older than any version kept, Room rebuilds it on opening whatever it holds, as it did before this check. */
    @Test fun aVersionOlderThanAnyKeptIsLeftToRoom() {
        assertTrue(DbFiles.shapeMatches(db(4, null), 4, DbFiles.STATEMENT_SCHEMAS))
    }

    /** Room's hash says nothing of triggers or views; Passbook makes neither, so a restored file holding one is refused. */
    @Test fun aTriggerOrAViewInABackupIsFound() {
        val plain = db(8, DbFiles.LEDGER_SCHEMAS[8])
        assertEquals(emptyList<String>(), DbFiles.extras(plain))
        val trigger = db(8, DbFiles.LEDGER_SCHEMAS[8])
        SQLiteDatabase.openDatabase(trigger.path, null, SQLiteDatabase.OPEN_READWRITE).use { it.execSQL("CREATE TRIGGER sneak AFTER INSERT ON t BEGIN DELETE FROM t; END") }
        assertEquals(listOf("trigger sneak"), DbFiles.extras(trigger))
        val view = db(8, DbFiles.LEDGER_SCHEMAS[8])
        SQLiteDatabase.openDatabase(view.path, null, SQLiteDatabase.OPEN_READWRITE).use { it.execSQL("CREATE VIEW peek AS SELECT a FROM t") }
        assertEquals(listOf("view peek"), DbFiles.extras(view))
        val junk = File(tmp.root, "junk2.db").apply { writeBytes(ByteArray(4096) { 7 }) }
        assertEquals(listOf("unreadable"), DbFiles.extras(junk))
    }

    @Test fun anUnlockedFileIsNamedOnlyWhenThisPhoneLocksItsBackups() {
        assertNull(BackupFormat.unlockedWarning(fileLocked = true, passwordSet = true))
        assertNull(BackupFormat.unlockedWarning(fileLocked = false, passwordSet = false))
        assertTrue(BackupFormat.unlockedWarning(fileLocked = false, passwordSet = true)!!.startsWith("This file is not locked"))
    }

    @Test fun restoreChecksTheShapeBeforeAnythingIsSwapped() {
        val text = File("src/main/java/app/passbook/backup/BackupRunner.kt").readText()
        val check = text.indexOf("DbFiles.shapeMatches(ledger, m.ledgerVersion")
        assertTrue(check > 0)
        assertTrue(check < text.indexOf("swapped = true"))
        val extras = text.indexOf("DbFiles.extras(ledger).isNotEmpty() || DbFiles.extras(statements).isNotEmpty()")
        assertTrue(extras > 0)
        assertTrue(extras < text.indexOf("swapped = true"))
    }
}
