package app.passbook.backup

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.passbook.data.PassbookDb
import app.passbook.statements.StatementDb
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

    // ---- The whole check a restore makes ([BackupRunner.unfit]) ----

    private val context get() = ApplicationProvider.getApplicationContext<android.app.Application>()
    private fun manifest(ledger: Int = PassbookDb.VERSION, statements: Int = StatementDb.VERSION) = BackupFormat.Manifest(BackupFormat.FORMAT, 1_794_000_000_000L, "0.1", ledger, statements, false, sortedMapOf())
    private fun work() = File(tmp.root, "work${n++}").apply { mkdirs() }

    /** A database exactly as the app makes it today, with nothing left beside the file. */
    private fun <T : androidx.room.RoomDatabase> roomMade(klass: Class<T>): File {
        val f = File(tmp.root, "room${n++}.db")
        val db = Room.databaseBuilder(context, klass, f.absolutePath).setJournalMode(androidx.room.RoomDatabase.JournalMode.TRUNCATE).allowMainThreadQueries().build()
        try { db.openHelper.writableDatabase } finally { db.close() }
        return f
    }
    private fun ledger() = roomMade(PassbookDb::class.java)
    private fun statements() = roomMade(StatementDb::class.java)
    private fun File.sql(vararg statements: String) = apply { SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE).use { d -> statements.forEach { d.execSQL(it) } } }

    /** A ledger exactly as [version] of the app wrote it, from the schema Room recorded then; [tweak] alters one table's SQL on the way. */
    private fun ledgerAsWritten(version: Int, tweak: (String, String) -> String = { _, sql -> sql }): File {
        val schema = org.json.JSONObject(File("schemas/app.passbook.data.PassbookDb/$version.json").readText()).getJSONObject("database")
        val f = File(tmp.root, "old${n++}.db")
        SQLiteDatabase.openOrCreateDatabase(f, null).use { d ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val e = entities.getJSONObject(i); val table = e.getString("tableName")
                d.execSQL(tweak(table, e.getString("createSql").replace("\${TABLE_NAME}", table)))
                val indices = e.optJSONArray("indices")
                if (indices != null) for (j in 0 until indices.length()) d.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) d.execSQL(setup.getString(i))
            d.execSQL("INSERT INTO PayeeRule (`key`, displayName, categoryId, origin) VALUES ('out|corner depot', 'Corner Depot', 2, 'you')")
            d.version = version
        }
        return f
    }

    private val changed = "The backup's data files were changed: they are not built the way Passbook builds them."

    @Test fun whatTheAppMakesTodayIsFitToRestore() {
        assertNull(BackupRunner.unfit(context, manifest(), ledger(), statements(), work()))
    }

    /** SQLite adds tables of its own when asked how big the others are; they are no part of the app's shape and no reason to refuse. */
    @Test fun aLedgerThatWasAnalysedIsStillFit() {
        val analysed = ledger().sql("INSERT INTO PayeeRule (`key`, displayName, categoryId, origin) VALUES ('out|corner depot', 'Corner Depot', 2, 'you')", "ANALYZE")
        assertNull(BackupRunner.unfit(context, manifest(), analysed, statements(), work()))
    }

    /** A backup made by an older version: brought forward on the unpacked copy, it must come out exactly as a ledger made today. */
    @Test fun aLedgerFromEveryKeptVersionIsBroughtForwardAndFits() {
        for (version in PassbookDb.FIRST_KEPT..PassbookDb.VERSION) {
            val old = ledgerAsWritten(version)
            assertNull("from version $version", BackupRunner.unfit(context, manifest(ledger = version), old, statements(), work()))
            assertEquals("from version $version", PassbookDb.VERSION, DbFiles.userVersion(old))
            SQLiteDatabase.openDatabase(old.path, null, SQLiteDatabase.OPEN_READONLY).use { d ->
                d.rawQuery("SELECT COUNT(*) FROM PayeeRule", null).use { c -> c.moveToFirst(); assertEquals("its rules are kept", 1, c.getInt(0)) }
            }
        }
    }

    /** Code that would run on the phone whenever the app writes: Passbook makes none, so a file holding any was changed by someone. */
    @Test fun aTriggerOrAViewIsRefusedInEitherDatabase() {
        assertEquals(changed, BackupRunner.unfit(context, manifest(), ledger().sql("CREATE TRIGGER sneak AFTER INSERT ON Email BEGIN DELETE FROM Email; END"), statements(), work()))
        assertEquals(changed, BackupRunner.unfit(context, manifest(), ledger().sql("CREATE VIEW peek AS SELECT sender FROM Email"), statements(), work()))
        assertEquals(changed, BackupRunner.unfit(context, manifest(), ledger(), statements().sql("CREATE TRIGGER sneak AFTER INSERT ON StatementDoc BEGIN DELETE FROM StatementDoc; END"), work()))
    }

    /** The type written beside a thing can be set to anything in a crafted file; the SQL it was made with is what SQLite runs. */
    @Test fun aTriggerCalledATableIsStillFound() {
        val forged = ledger().sql("CREATE TRIGGER sneak AFTER INSERT ON Email BEGIN DELETE FROM Email; END")
        val rewritten = runCatching { forged.sql("PRAGMA writable_schema = ON", "UPDATE sqlite_master SET type = 'table' WHERE name = 'sneak'", "PRAGMA writable_schema = OFF") }.isSuccess
        org.junit.Assume.assumeTrue("this SQLite lets its own list be rewritten", rewritten)
        assertFalse(DbFiles.plain(forged))
        assertEquals(changed, BackupRunner.unfit(context, manifest(), forged, statements(), work()))
    }

    /**
     * Regression: only triggers and views were looked for. An added index does a trigger's work: the app stores emails with
     * "insert, or ignore if it clashes", so a unique index on the sender makes every later email from a bank vanish without an error.
     */
    @Test fun anIndexTheAppDoesNotMakeIsRefused() {
        val crafted = ledger().sql("CREATE UNIQUE INDEX quiet ON Email(sender) WHERE receivedAt > 1800000000000")
        assertTrue("only tables and indexes, so the first look passes", DbFiles.plain(crafted))
        assertEquals(changed, BackupRunner.unfit(context, manifest(), crafted, statements(), work()))
    }

    /** A rule added to a table's own SQL makes the app's writes fail or vanish the same way. */
    @Test fun aTableMadeWithOtherSqlIsRefused() {
        val crafted = ledgerAsWritten(PassbookDb.VERSION) { table, sql -> if (table == "Email") sql.dropLast(1) + ", CHECK (length(sender) < 3))" else sql }
        assertEquals(changed, BackupRunner.unfit(context, manifest(), crafted, statements(), work()))
    }

    /** Regression: a file with the right version and Room's mark but none of the app's tables passed, and the app then could not open. */
    @Test fun aFileWithoutTheAppsTablesIsRefused() {
        assertEquals(changed, BackupRunner.unfit(context, manifest(), db(PassbookDb.VERSION, DbFiles.LEDGER_SCHEMAS[PassbookDb.VERSION]), statements(), work()))
    }

    @Test fun aTableWhoseRowsLiveInCodeIsRefused() {
        val crafted = ledger()
        org.junit.Assume.assumeTrue("this SQLite has a full-text module", runCatching { crafted.sql("CREATE VIRTUAL TABLE notes USING fts4(body)") }.isSuccess)
        assertFalse(DbFiles.plain(crafted))
        assertEquals(changed, BackupRunner.unfit(context, manifest(), crafted, statements(), work()))
    }

    /** A file cut short still has its list of tables on the first page; only reading all of it shows the damage. */
    @Test fun aDamagedFileIsRefused() {
        val whole = ledger().sql(*(1..400).map { "INSERT INTO PayeeRule (`key`, displayName, categoryId, origin) VALUES ('out|shop $it', 'Shop $it with a long name to fill pages', 2, 'you')" }.toTypedArray())
        assertTrue(DbFiles.sound(whole))
        val cut = File(tmp.root, "cut.db").apply { writeBytes(whole.readBytes().let { it.copyOf(it.size - 4096) }) }
        assertFalse(DbFiles.sound(cut))
        assertTrue(BackupRunner.unfit(context, manifest(), cut, statements(), work()) != null)
        val junk = File(tmp.root, "junk2.db").apply { writeBytes(ByteArray(4096) { 7 }) }
        assertFalse(DbFiles.plain(junk)); assertFalse(DbFiles.sound(junk)); assertNull(DbFiles.things(junk))
    }

    @Test fun aVersionTheDescriptionDoesNotNameIsRefused() {
        assertEquals("The backup's data files are damaged.", BackupRunner.unfit(context, manifest(ledger = 7), ledger(), statements(), work()))
    }

    /** This phone vouches only for a file its own saved password opens. */
    @Test fun aFileThisPhoneCannotVouchForIsNamedWhenThisPhoneLocksItsBackups() {
        assertNull(BackupFormat.restoreWarning(fileLocked = true, ownPassword = true, passwordSet = true))
        assertNull("this phone locks nothing, so no file stands out", BackupFormat.restoreWarning(fileLocked = false, ownPassword = true, passwordSet = false))
        assertNull(BackupFormat.restoreWarning(fileLocked = true, ownPassword = false, passwordSet = false))
        assertTrue(BackupFormat.restoreWarning(fileLocked = false, ownPassword = true, passwordSet = true)!!.startsWith("This file is not locked"))
        // Regression: a file locked with a password someone else chose, and told the owner, raised no warning.
        assertTrue(BackupFormat.restoreWarning(fileLocked = true, ownPassword = false, passwordSet = true)!!.startsWith("This file is locked with a different password"))
    }

    @Test fun restoreChecksTheDatabasesBeforeAnythingIsSwapped() {
        val text = File("src/main/java/app/passbook/backup/BackupRunner.kt").readText()
        val check = text.indexOf("unfit(app, m, ledger, statements, work)?.let { throw BackupFormat.BadBackup(it) }")
        assertTrue(check > 0)
        assertTrue(check < text.indexOf("swapped = true"))
        // And on one copy of the file: what is looked at is what is restored.
        assertTrue(File("src/main/java/app/passbook/ui/BackupScreen.kt").readText().contains("look(BackupRunner.take(app, uri))"))
    }

    @Test fun aRestoreLeavesThisPhonesLockAndLogoChoiceAlone() {
        assertEquals(setOf("lock", "webLogos"), BackupRunner.KEPT_ON_RESTORE.values.single())
    }
}
