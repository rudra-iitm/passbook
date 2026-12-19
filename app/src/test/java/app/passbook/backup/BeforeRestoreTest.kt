package app.passbook.backup

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.passbook.data.PassbookDb
import app.passbook.statements.StatementDb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * What a restore replaces is kept, can be put back, and does not stay for ever.
 * Regression: the copy held the two databases and the documents only (settings, budgets, goals and tags were replaced with no copy
 * kept), it was never deleted, and the owner had no way to get it back if the backup turned out to be the wrong one.
 * Every name and figure here is invented.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class BeforeRestoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val context get() = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val day = 24L * 60 * 60 * 1000
    private val t0 = 1_797_000_000_000L
    private var n = 0

    private val root get() = BeforeRestore.root(context)
    private val keep get() = File(root, "before-restore")
    private fun site(demo: Boolean = false) = Site(context, context.getDatabasePath("passbook.db"), context.getDatabasePath("statements.db"), demo, checkpoint = {}, close = {})
    private fun work() = File(tmp.root, "work${n++}").apply { mkdirs() }

    /** Everything the app holds for one owner, as invented for a test. */
    private data class Held(
        val payees: List<String>, val accounts: List<String>, val statementDocs: List<String>,
        val pdfs: Map<String, String>, val documents: Map<String, String>, val settings: Map<String, Map<String, Any>>,
    )

    private fun held(tag: String, txns: Int, accounts: Int, lock: Boolean, webLogos: Boolean) = Held(
        payees = (1..txns).map { "$tag shop $it with a long name to fill pages" },
        accounts = (1..accounts).map { "$tag Bank $it" },
        statementDocs = listOf("$tag-statement:0", "$tag-statement:1"),
        pdfs = mapOf("${tag}_0.pdf" to "%PDF $tag one", "shared_0.pdf" to "%PDF as $tag has it"),
        documents = mapOf("1.pdf" to "$tag payslip", "$tag-receipt.jpg" to "$tag receipt"),
        settings = mapOf(
            "passbook-profile" to mapOf("name" to "$tag Owner", "theme" to "dark", "lock" to lock, "webLogos" to webLogos),
            "passbook-budget" to mapOf("limit:groceries" to "$tag 1200000"),
            "passbook-goals" to mapOf("1" to "$tag goal"),
        ),
    )
    private val mine = held("Harbour", txns = 1240, accounts = 3, lock = true, webLogos = false)
    private val theirs = held("Lantern", txns = 7, accounts = 1, lock = false, webLogos = true)
    private val third = held("Quay", txns = 2, accounts = 2, lock = false, webLogos = true)

    private fun <T : androidx.room.RoomDatabase> roomMade(klass: Class<T>, f: File): File {
        f.parentFile!!.mkdirs()
        DbFiles.family(f).forEach { it.delete() }
        val db = Room.databaseBuilder(context, klass, f.absolutePath).setJournalMode(androidx.room.RoomDatabase.JournalMode.TRUNCATE).allowMainThreadQueries().build()
        try { db.openHelper.writableDatabase } finally { db.close() }
        return f
    }

    private fun writeLedger(f: File, h: Held) {
        roomMade(PassbookDb::class.java, f)
        SQLiteDatabase.openDatabase(f.path, null, SQLiteDatabase.OPEN_READWRITE).use { d ->
            d.beginTransaction()
            h.accounts.forEachIndexed { i, a -> d.execSQL("INSERT INTO Account (id, name, kind, masked, countInSpend) VALUES (?, ?, 'bank', ?, 1)", arrayOf<Any>(i + 1, a, "48${10 + i}")) }
            h.payees.forEach { p -> d.execSQL("INSERT INTO Txn (accountId, postedAt, amountMinor, payee, mode, inStatement, cashflowMonth, excluded) VALUES (1, 1796000000000, -48000, ?, 'upi', 0, '2026-12', 0)", arrayOf<Any>(p)) }
            d.setTransactionSuccessful(); d.endTransaction()
        }
    }

    private fun writeStatements(f: File, h: Held) {
        roomMade(StatementDb::class.java, f)
        SQLiteDatabase.openDatabase(f.path, null, SQLiteDatabase.OPEN_READWRITE).use { d ->
            h.statementDocs.forEach { id ->
                d.execSQL("INSERT INTO StatementDoc (id, emailId, sender, subject, filename, receivedAt, status, pages, `rows`, dropped, matched, added) VALUES (?, ?, 'statements@harbour.example', 'Your statement', 's.pdf', 1796000000000, 'locked', 0, 0, 0, 0, 0)", arrayOf<Any>(id, id.substringBefore(':')))
            }
        }
    }

    private fun writeFiles(dir: File, files: Map<String, String>) { dir.deleteRecursively(); dir.mkdirs(); files.forEach { (name, text) -> File(dir, name).writeText(text) } }

    /** Makes the phone hold [h]: both databases, the statement PDFs, the documents and the settings. */
    private fun phoneHolds(h: Held) {
        writeLedger(context.getDatabasePath("passbook.db"), h)
        writeStatements(context.getDatabasePath("statements.db"), h)
        writeFiles(File(context.filesDir, "statements"), h.pdfs)
        writeFiles(File(context.filesDir, "documents"), h.documents)
        for ((_, group) in Swap.GROUPS) {
            val e = context.getSharedPreferences(group, Context.MODE_PRIVATE).edit().clear()
            h.settings[group].orEmpty().forEach { (k, v) -> if (v is Boolean) e.putBoolean(k, v) else e.putString(k, v.toString()) }
            e.commit()
        }
    }

    /** [h] laid out as a backup is once unpacked and checked: what a restore hands to the swap. */
    private fun unpacked(h: Held): Incoming {
        val dir = work()
        writeLedger(File(dir, BackupFormat.LEDGER), h)
        writeStatements(File(dir, BackupFormat.STATEMENTS), h)
        writeFiles(File(dir, "statements"), h.pdfs)
        writeFiles(File(dir, "documents"), h.documents)
        val prefs = File(dir, "prefs").apply { mkdirs() }
        for ((file, group) in Swap.GROUPS) h.settings[group]?.let { File(prefs, file).writeText(BackupFormat.prefsText(it)) }
        return Incoming(File(dir, BackupFormat.LEDGER), File(dir, BackupFormat.STATEMENTS), File(dir, "statements"), File(dir, "documents"), prefs)
    }
    private fun restore(h: Held, at: Long) = Swap.run(site(), unpacked(h), at) { }

    private fun column(db: File, sql: String): List<String> = SQLiteDatabase.openDatabase(db.path, null, SQLiteDatabase.OPEN_READONLY).use { d ->
        d.rawQuery(sql, null).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
    }
    private fun files(dir: File): Map<String, String> = dir.listFiles().orEmpty().filter { it.isFile }.associate { it.name to it.readText() }.toSortedMap()

    /** What the phone holds now, read back from where the app reads it. */
    private fun phone() = Held(
        column(context.getDatabasePath("passbook.db"), "SELECT payee FROM Txn ORDER BY id"),
        column(context.getDatabasePath("passbook.db"), "SELECT name FROM Account ORDER BY id"),
        column(context.getDatabasePath("statements.db"), "SELECT id FROM StatementDoc ORDER BY id"),
        files(File(context.filesDir, "statements")), files(File(context.filesDir, "documents")),
        Swap.GROUPS.map { it.second }.associateWith { g -> context.getSharedPreferences(g, Context.MODE_PRIVATE).all.mapValues { it.value as Any }.toSortedMap() }.filterValues { it.isNotEmpty() },
    )
    /** [h] as [phone] reads it back. */
    private fun shown(h: Held) = h.copy(pdfs = h.pdfs.toSortedMap(), documents = h.documents.toSortedMap(), settings = h.settings.mapValues { it.value.toSortedMap() })

    /** Every file under the app's own folders with its size and contents, to show that nothing at all was touched. */
    private fun everyFile(): Map<String, Int> {
        val base = context.filesDir.parentFile!!
        return listOf(context.filesDir, context.getDatabasePath("passbook.db").parentFile!!).flatMap { d -> d.walkTopDown().filter { it.isFile }.toList() }
            .associate { it.relativeTo(base).path to it.readBytes().contentHashCode() }.toSortedMap()
    }

    // ---- What is kept, and what is said about it ----

    @Test fun theKeptCopySaysWhenItWasMadeAndWhatItHolds() {
        phoneHolds(mine)
        assertNull("nothing has been restored yet", BeforeRestore.describe(root, t0))
        restore(theirs, at = t0)
        val k = BeforeRestore.describe(root, t0 + 2 * day)!!
        assertEquals(BeforeRestore.Kept(madeAt = t0, transactions = 1240, accounts = 3, settings = true), k)
        assertEquals("Before the restore on 11 Dec: 1,240 transactions in 3 accounts.", BeforeRestore.line(k, "11 Dec"))
    }

    @Test fun theLineReadsRightForOneAndForNoneKnown() {
        assertEquals("Before the restore on 2 Jan: 1 transaction in 1 account.", BeforeRestore.line(BeforeRestore.Kept(t0, 1, 1, true), "2 Jan"))
        assertEquals("Before the restore on 2 Jan: 0 transactions in 2 accounts.", BeforeRestore.line(BeforeRestore.Kept(t0, 0, 2, true), "2 Jan"))
        // A ledger that cannot be counted is still named by its day; whether it can be put back is settled when that is asked for.
        assertEquals("Before the restore on 2 Jan.", BeforeRestore.line(BeforeRestore.Kept(t0, null, null, true), "2 Jan"))
    }

    @Test fun theQuestionSaysWhatIsReplacedAndThatItCanBeUndoneOnce() {
        val text = BeforeRestore.question(BeforeRestore.Kept(t0, 1240, 3, true), "11 Dec")
        assertTrue(text, text.startsWith("Before the restore on 11 Dec: 1,240 transactions in 3 accounts."))
        assertTrue(text, text.contains("Everything now in the app is replaced by it"))
        assertTrue(text, text.contains("What is on the phone now is kept in its place, so you can undo this once."))
        assertTrue(text, text.endsWith("Passbook then restarts."))
        assertFalse("no dash where a full stop will do", text.contains("—"))
        // A copy from before settings were kept with it cannot put them back, and says so.
        val older = BeforeRestore.question(BeforeRestore.Kept(t0, 1240, 3, settings = false), "11 Dec")
        assertTrue(older, older.contains("Your settings, budgets, goals and tags were not kept with it. They stay as they are now."))
    }

    @Test fun restoredStatementsAreNotSentBackToBeRead() {
        phoneHolds(mine)
        val sync = context.getSharedPreferences("passbook-sync", Context.MODE_PRIVATE)
        sync.edit().clear().commit()
        restore(theirs, at = t0)
        // What the first sync after a restore compares with: below the current reader, every statement would be read again.
        assertEquals(app.passbook.statements.Statements.READER, sync.getInt("statementReader", 0))
    }

    @Test fun aRestoreKeepsEverythingItReplaces() {
        phoneHolds(mine)
        restore(theirs, at = t0)
        // The backup is in place, except the two settings a restore never changes on this phone.
        val profile = theirs.settings.getValue("passbook-profile") + mapOf("lock" to true, "webLogos" to false)
        assertEquals(shown(theirs.copy(settings = theirs.settings + ("passbook-profile" to profile))), phone())
        // And all of what was there sits in the kept copy.
        assertEquals(mine.payees, column(File(keep, "passbook.db"), "SELECT payee FROM Txn ORDER BY id"))
        assertEquals(mine.statementDocs, column(File(keep, "statements.db"), "SELECT id FROM StatementDoc ORDER BY id"))
        assertEquals(mine.pdfs.toSortedMap(), files(File(keep, "statements")))
        assertEquals(mine.documents.toSortedMap(), files(File(keep, "documents")))
        assertEquals(Swap.GROUPS.map { it.first }.sorted(), File(keep, "prefs").list()!!.sorted())
        assertTrue(File(keep, "prefs/profile.properties").readText().contains("name=Harbour Owner"))
        assertEquals("one kept copy, and nothing half made beside it", listOf("before-restore"), root.list()!!.sorted())
    }

    /**
     * The swap could not put the new databases in place (here one of them has gone missing from the unpacked backup). By then the
     * app's own are closed, so the caller is told to restart, and it restarts on exactly what was there. The copy kept by the
     * restore before stays as it was, so the way back from that one is still open.
     */
    @Test fun aSwapThatFailsPutsBackWhatWasThereAndLeavesTheEarlierCopyAlone() {
        phoneHolds(mine)
        restore(theirs, at = t0)
        val before = phone()
        val keptBefore = keep.walkTopDown().filter { it.isFile }.associate { it.relativeTo(keep).path to it.readBytes().contentHashCode() }
        val incoming = unpacked(third)
        assertTrue(incoming.statements.delete())
        var begun = 0
        try { Swap.run(site(), incoming, t0 + day) { begun++ }; fail("swapped") }
        catch (e: BackupRunner.RolledBack) { }
        assertEquals(1, begun)
        assertEquals(before, phone())
        assertEquals(keptBefore, keep.walkTopDown().filter { it.isFile }.associate { it.relativeTo(keep).path to it.readBytes().contentHashCode() })
        assertEquals(BeforeRestore.Kept(t0, transactions = 1240, accounts = 3, settings = true), BeforeRestore.describe(root, t0 + day))
        assertEquals("nothing half made is left", listOf("before-restore"), root.list()!!.sorted())
        assertEquals(emptyList<String>(), context.getDatabasePath("passbook.db").parentFile!!.list()!!.filter { it.endsWith(".restoring") })
    }

    // ---- Putting it back ----

    @Test fun puttingBackSwapsExactlyWhatTheRestoreSwapped() {
        phoneHolds(mine)
        val before = phone()
        assertEquals(shown(mine), before)
        restore(theirs, at = t0)
        assertNotEquals(before, phone())
        var begun = 0
        BeforeRestore.putBack(site(), work(), t0 + day) { begun++ }
        assertEquals(before, phone())
        assertEquals("the databases were closed once, at the point of no return", 1, begun)
        // What was replaced is the kept copy now, so the step can be taken back.
        assertEquals(BeforeRestore.Kept(t0 + day, transactions = 7, accounts = 1, settings = true), BeforeRestore.describe(root, t0 + day))
        assertEquals(theirs.pdfs.toSortedMap(), files(File(keep, "statements")))
        assertEquals(listOf("before-restore"), root.list()!!.sorted())
    }

    @Test fun puttingBackLeavesThisPhonesLockAndLogoChoiceAsTheyAreNow() {
        phoneHolds(mine)
        restore(theirs, at = t0)
        // Since the restore the owner turned the app lock off and logos on.
        context.getSharedPreferences("passbook-profile", Context.MODE_PRIVATE).edit().putBoolean("lock", false).putBoolean("webLogos", true).commit()
        BeforeRestore.putBack(site(), work(), t0 + day) { }
        val profile = context.getSharedPreferences("passbook-profile", Context.MODE_PRIVATE).all
        assertEquals("Harbour Owner", profile["name"])
        assertEquals(false, profile["lock"]); assertEquals(true, profile["webLogos"])
        assertEquals(setOf("lock", "webLogos"), BackupRunner.KEPT_ON_RESTORE.values.single())
    }

    @Test fun puttingBackTwiceReturnsToWhatTheRestoreLeft() {
        phoneHolds(mine)
        val first = phone()
        restore(theirs, at = t0)
        val restored = phone()
        BeforeRestore.putBack(site(), work(), t0 + day) { }
        assertEquals(first, phone())
        BeforeRestore.putBack(site(), work(), t0 + 2 * day) { }
        assertEquals(restored, phone())
        BeforeRestore.putBack(site(), work(), t0 + 3 * day) { }
        assertEquals(first, phone())
    }

    @Test fun aDamagedKeptCopyIsRefusedAndNothingIsTouched() {
        phoneHolds(mine)
        restore(theirs, at = t0)
        // The kept ledger loses its last page while it sits on disk. Its first page, with the list of tables, is still there.
        val kept = File(keep, "passbook.db")
        val cut = kept.readBytes().let { it.copyOf(it.size - 4096) }
        // Looked at on copies: Android deletes a database it finds damaged, unless it is opened with care.
        assertTrue(DbFiles.sound(tmp.newFile("whole.db").apply { writeBytes(kept.readBytes()) }))
        assertFalse(DbFiles.sound(tmp.newFile("cut.db").apply { writeBytes(cut) }))
        kept.writeBytes(cut)
        val files = everyFile(); val live = phone()
        try { BeforeRestore.putBack(site(), work(), t0 + day) { fail("the databases were closed") }; fail("put back") }
        catch (e: BackupFormat.BadBackup) { assertEquals("The data kept from before the restore is damaged, so it was not put back.", e.message) }
        assertEquals(live, phone())
        assertEquals("not a file changed, the kept copy included", files, everyFile())
    }

    @Test fun aKeptCopyThisBuildCannotReadIsRefusedInWords() {
        phoneHolds(mine)
        restore(theirs, at = t0)
        val kept = File(keep, "passbook.db"); val whole = kept.readBytes()
        fun refusal(): String = try { BeforeRestore.putBack(site(), work(), t0 + day) { fail("the databases were closed") }; "" } catch (e: BackupFormat.BadBackup) { e.message!! }

        SQLiteDatabase.openDatabase(kept.path, null, SQLiteDatabase.OPEN_READWRITE).use { it.version = PassbookDb.VERSION + 1 }
        var files = everyFile()
        assertEquals("The data kept from before the restore was saved by a newer version of Passbook. Update the app, then put it back.", refusal())
        assertEquals(files, everyFile())

        kept.writeBytes(ByteArray(8192) { 7 })
        files = everyFile()
        assertEquals("The data kept from before the restore is damaged, so it was not put back.", refusal())
        assertEquals(files, everyFile())

        kept.writeBytes(whole)
        SQLiteDatabase.openDatabase(kept.path, null, SQLiteDatabase.OPEN_READWRITE).use { it.execSQL("CREATE TRIGGER sneak AFTER INSERT ON Email BEGIN DELETE FROM Email; END") }
        assertEquals("The data kept from before the restore is damaged, so it was not put back.", refusal())

        // Whole again, it goes back.
        kept.writeBytes(whole)
        BeforeRestore.putBack(site(), work(), t0 + day) { }
        assertEquals(shown(mine), phone())
    }

    @Test fun sampleDataIsNeverSwappedAndTheWayBackIsNotOfferedOverIt() {
        phoneHolds(mine)
        restore(theirs, at = t0)
        val files = everyFile()
        assertNull(BeforeRestore.look(site(demo = true), t0 + day))
        try { BeforeRestore.putBack(site(demo = true), work(), t0 + day) { fail("the databases were closed") }; fail("put back") }
        catch (e: BackupRunner.SampleOpen) { }
        assertEquals(files, everyFile())
        assertEquals(BeforeRestore.Kept(t0, 1240, 3, true), BeforeRestore.look(site(), t0 + day))
    }

    // ---- How long it is kept ----

    @Test fun theKeptCopyIsGoneThirtyDaysAfterItWasMade() {
        assertEquals(30, BeforeRestore.KEEP_DAYS)
        phoneHolds(mine)
        restore(theirs, at = t0)
        File(root, "before-upgrade/passbook.db.v7").apply { parentFile!!.mkdirs(); writeText("a copy kept for another reason") }
        val lastMoment = t0 + 30 * day - 1
        assertTrue(BeforeRestore.describe(root, lastMoment) != null)
        BeforeRestore.tidy(root, lastMoment)
        assertTrue(File(keep, "passbook.db").isFile)

        val timeUp = t0 + 30 * day
        assertNull("not offered from the moment its time is up", BeforeRestore.describe(root, timeUp))
        try { BeforeRestore.putBack(site(), work(), timeUp) { fail("the databases were closed") }; fail("put back") }
        catch (e: BackupFormat.BadBackup) { assertEquals("There is no earlier data kept on this phone to put back.", e.message) }
        BeforeRestore.tidy(root, timeUp)
        assertFalse(keep.exists())
        assertEquals("copies kept for other reasons are not its business", listOf("before-upgrade"), root.list()!!.sorted())
        assertNull(BeforeRestore.look(site(), timeUp))
    }

    @Test fun lookingAtThePageClearsACopyWhoseTimeIsUp() {
        phoneHolds(mine)
        restore(theirs, at = t0)
        assertNull(BeforeRestore.look(site(), t0 + 31 * day))
        assertFalse(keep.exists())
    }

    @Test fun theNextRestoreReplacesTheKeptCopy() {
        phoneHolds(mine)
        restore(theirs, at = t0)
        restore(third, at = t0 + 5 * day)
        // One copy only: what the second restore replaced. The first owner's data is no longer on the phone.
        assertEquals(BeforeRestore.Kept(t0 + 5 * day, transactions = 7, accounts = 1, settings = true), BeforeRestore.describe(root, t0 + 5 * day))
        assertEquals(listOf("before-restore"), root.list()!!.sorted())
        assertFalse(root.walkTopDown().filter { it.isFile }.any { it.readBytes().toString(Charsets.ISO_8859_1).contains("Harbour") })
    }

    /** The phone died half-way through a swap. Nothing says the copy it was building is whole, so it is not offered; it may also be the only copy of what was there, so it is not deleted on sight. */
    @Test fun whatASwapLeftHalfMadeIsNeverOfferedAndGoesWhenItsTimeIsUp() {
        phoneHolds(mine)
        val half = File(root, "before-restore.new")
        File(half, "passbook.db").apply { parentFile!!.mkdirs(); writeText("half a copy") }
        half.walkTopDown().forEach { it.setLastModified(t0) }
        assertNull(BeforeRestore.look(site(), t0 + day))
        assertTrue(half.exists())
        BeforeRestore.tidy(root, t0 + 30 * day)
        assertFalse(half.exists())
        // And the next swap starts its copy afresh.
        File(half, "passbook.db").apply { parentFile!!.mkdirs(); writeText("half a copy") }
        restore(theirs, at = t0 + day)
        assertEquals(listOf("before-restore"), root.list()!!.sorted())
        assertEquals(mine.payees, column(File(keep, "passbook.db"), "SELECT payee FROM Txn ORDER BY id"))
    }

    /** A copy as the version before this one left it: the two databases and the documents, with no settings, no PDFs and no date. */
    @Test fun aCopyKeptByAnEarlierVersionPutsBackTheLedgerAndDocumentsAndLeavesTheRest() {
        phoneHolds(theirs)
        writeLedger(File(keep, "passbook.db"), mine)
        writeStatements(File(keep, "statements.db"), mine)
        writeFiles(File(keep, "documents"), mine.documents)
        keep.walkTopDown().forEach { it.setLastModified(t0) }
        val k = BeforeRestore.describe(root, t0 + day)!!
        assertEquals(BeforeRestore.Kept(madeAt = t0, transactions = 1240, accounts = 3, settings = false), k)
        assertNull("it has its thirty days from when it was made, like any other", BeforeRestore.describe(root, t0 + 30 * day))

        BeforeRestore.putBack(site(), work(), t0 + day) { }
        val now = phone()
        assertEquals(mine.payees, now.payees); assertEquals(mine.statementDocs, now.statementDocs)
        assertEquals(mine.documents.toSortedMap(), now.documents)
        assertEquals("statement PDFs it never held are left alone", theirs.pdfs.toSortedMap(), now.pdfs)
        assertEquals("and so are the settings", shown(theirs).settings, now.settings)
        // What was replaced is kept whole, as every copy now is.
        assertEquals(BeforeRestore.Kept(t0 + day, transactions = 7, accounts = 1, settings = true), BeforeRestore.describe(root, t0 + day))
    }

    /**
     * The copy must not wait for the owner to open the Backup page to be let go. The tidying the app does each time it starts
     * (PassbookApp.onCreate) lets it go too.
     */
    @Test fun startingTheAppLetsGoOfACopyWhoseTimeIsUp() {
        val now = System.currentTimeMillis()
        phoneHolds(mine)
        restore(theirs, at = now - 31 * day)
        assertTrue(keep.isDirectory)
        // Called with a file in hand, as after a restore, it clears that file and nothing else.
        DriveBackup.discardDownload(context, android.net.Uri.fromFile(File(context.cacheDir, "drive-in.zip")))
        assertTrue(keep.isDirectory)
        // Called with none, as when the app starts, it lets the old copy go. That is done off the main thread, so it is waited for.
        DriveBackup.discardDownload(context)
        val until = System.currentTimeMillis() + 5_000
        while (keep.exists() && System.currentTimeMillis() < until) Thread.sleep(20)
        assertFalse(keep.exists())
        // One still within its time is left alone.
        restore(third, at = now)
        BeforeRestore.tidy(context)
        assertTrue(keep.isDirectory)
        // And the app does call it when it starts.
        assertTrue(File("src/main/java/app/passbook/MainActivity.kt").readText().contains("app.passbook.backup.DriveBackup.discardDownload(this)"))
    }

    // ---- "Delete all my data" ----

    /** "Delete all my data" empties the app's files folder (WipeTest), and the kept copy, whole or half made, is all inside it. */
    @Test fun deletingAllDataTakesTheKeptCopyWithIt() {
        phoneHolds(mine)
        restore(theirs, at = t0)
        File(root, "before-restore.new/passbook.db").apply { parentFile!!.mkdirs(); writeText("half a copy") }
        assertTrue(keep.walkTopDown().count { it.isFile } > 6)
        val files = context.filesDir.canonicalPath + File.separator
        root.walkTopDown().forEach { assertTrue(it.path, it.canonicalPath.startsWith(files)) }
        assertEquals(emptyList<File>(), app.passbook.ui.Wipe.emptyFolders(listOf(context.filesDir)))
        assertFalse(root.exists())
        assertNull(BeforeRestore.look(site(), t0))
    }

    // ---- What a new backup takes ----

    @Test fun aNewBackupTakesNothingFromTheKeptCopy() {
        phoneHolds(mine)
        restore(theirs, at = t0)
        // A backup's PDFs are the files in the statements folder itself and nothing under it or beside it.
        assertEquals(theirs.pdfs.keys.sorted(), BackupRunner.statementPdfs(context.filesDir).map { it.name })
        val kept = keep.canonicalPath + File.separator
        assertFalse(File(context.filesDir, "statements").canonicalPath.startsWith(kept))
        assertFalse(File(context.filesDir, "documents").canonicalPath.startsWith(kept))
        assertFalse(context.getDatabasePath("passbook.db").canonicalPath.startsWith(kept))
        // And the export reads its PDFs through that one list.
        val text = File("src/main/java/app/passbook/backup/BackupRunner.kt").readText()
        assertTrue(text.contains("val pdfs = statementPdfs(app.filesDir)"))
        assertFalse(text.contains("before-restore"))
    }
}
