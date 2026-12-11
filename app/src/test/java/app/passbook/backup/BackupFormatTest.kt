package app.passbook.backup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BackupFormatTest {
    @get:Rule val tmp = TemporaryFolder()

    private val manifest = BackupFormat.Manifest(BackupFormat.FORMAT, 1_794_000_000_000L, "0.1", 6, 5, false, sortedMapOf("transactions" to 304, "rules" to 12))

    /** A file with a SQLite header whose user_version is [version]. */
    private fun fakeDb(version: Int, body: String = "rows"): ByteArray {
        val head = ByteArray(100)
        "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII).copyInto(head)
        head[60] = (version ushr 24).toByte(); head[61] = (version ushr 16).toByte(); head[62] = (version ushr 8).toByte(); head[63] = version.toByte()
        return head + body.toByteArray()
    }

    private fun backup(m: BackupFormat.Manifest = manifest, extra: List<BackupFormat.Entry> = emptyList()): ByteArray = ByteArrayOutputStream().also { out ->
        BackupFormat.write(out, m, listOf(
            BackupFormat.Entry(BackupFormat.LEDGER) { it.write(fakeDb(6, "ledger")) },
            BackupFormat.Entry(BackupFormat.STATEMENTS) { it.write(fakeDb(5, "statements")) },
            BackupFormat.Entry(BackupFormat.PDF_DIR + "abc_0.pdf", "%PDF"),
            BackupFormat.Entry(BackupFormat.PREFS_DIR + "profile.properties", BackupFormat.propertiesText(mapOf("name" to "Asha"))),
            BackupFormat.Entry(BackupFormat.CSV_DIR + "transactions.csv", "date,amount\r\n"),
        ) + extra)
    }.toByteArray()

    @Test fun `a backup comes back as it went in`() {
        val bytes = backup()
        assertEquals(manifest, BackupFormat.readManifest(ByteArrayInputStream(bytes)))
        val dest = tmp.newFolder("in")
        assertEquals(manifest, BackupFormat.extract(ByteArrayInputStream(bytes), dest))
        assertArrayEquals(fakeDb(6, "ledger"), File(dest, BackupFormat.LEDGER).readBytes())
        assertEquals(6, DbFiles.userVersion(File(dest, BackupFormat.LEDGER)))
        assertEquals(5, DbFiles.userVersion(File(dest, BackupFormat.STATEMENTS)))
        assertEquals("%PDF", File(dest, "statements/abc_0.pdf").readText())
        assertTrue(File(dest, "prefs/profile.properties").readText().contains("name=Asha"))
        assertFalse("spreadsheets are for reading elsewhere, not for restoring", File(dest, "csv").exists())
    }

    @Test fun `a file that is not a backup is refused before anything is written`() {
        val notOurs = ByteArrayOutputStream().also { out -> ZipOutputStream(out).use { z -> z.putNextEntry(ZipEntry("ledger.db")); z.write(fakeDb(6)); z.closeEntry() } }.toByteArray()
        val dest = tmp.newFolder("bad")
        assertThrows(BackupFormat.BadBackup::class.java) { BackupFormat.extract(ByteArrayInputStream(notOurs), dest) }
        assertThrows(BackupFormat.BadBackup::class.java) { BackupFormat.readManifest(ByteArrayInputStream(notOurs)) }
        assertThrows(BackupFormat.BadBackup::class.java) { BackupFormat.readManifest(ByteArrayInputStream("hello".toByteArray())) }
        assertEquals(0, dest.listFiles()!!.size)
    }

    @Test fun `an entry that would land outside the folder is refused`() {
        val dest = tmp.newFolder("slip")
        val evil = backup(extra = listOf(BackupFormat.Entry("statements/../../escaped.pdf", "x")))
        assertThrows(BackupFormat.BadBackup::class.java) { BackupFormat.extract(ByteArrayInputStream(evil), dest) }
        assertFalse(File(dest.parentFile, "escaped.pdf").exists())
    }

    @Test fun `a backup without its databases is refused`() {
        val empty = ByteArrayOutputStream().also { BackupFormat.write(it, manifest, emptyList()) }.toByteArray()
        assertThrows(BackupFormat.BadBackup::class.java) { BackupFormat.extract(ByteArrayInputStream(empty), tmp.newFolder("empty")) }
    }

    @Test fun `a backup from a newer app is refused, an older one is accepted`() {
        assertNull(BackupFormat.refusal(manifest, ledgerVersion = 6, statementsVersion = 5))
        assertNull("older data is migrated forward on first open", BackupFormat.refusal(manifest, ledgerVersion = 8, statementsVersion = 6))
        assertNotNull(BackupFormat.refusal(manifest.copy(ledgerVersion = 7), 6, 5))
        assertNotNull(BackupFormat.refusal(manifest.copy(statementsVersion = 6), 6, 5))
        assertNotNull(BackupFormat.refusal(manifest.copy(format = BackupFormat.FORMAT + 1), 6, 5))
    }

    @Test fun `a backup too old for its statements, or made from sample data, is refused`() {
        assertNotNull("statements older than any version kept would be emptied on opening", BackupFormat.refusal(manifest.copy(statementsVersion = 4), 8, 5))
        assertNotNull(BackupFormat.refusal(manifest.copy(ledgerVersion = 5), 8, 5))
        assertNotNull("sample data never replaces a ledger of the owner's own", BackupFormat.refusal(manifest.copy(demo = true), 8, 5))
        assertNull(BackupFormat.refusal(manifest, 8, 5))
    }

    /** Regression: the description was read whole into memory whatever its size, so a huge first entry crashed the app on choosing the file. */
    @Test fun `a description too large to be one is refused before it is read`() {
        val huge = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip ->
                zip.putNextEntry(ZipEntry(BackupFormat.MANIFEST))
                zip.write(("app=app.passbook\n" + "# " + "x".repeat(BackupFormat.MAX_MANIFEST_BYTES)).toByteArray())
                zip.closeEntry()
            }
        }.toByteArray()
        assertThrows(BackupFormat.BadBackup::class.java) { BackupFormat.readManifest(ByteArrayInputStream(huge)) }
        assertThrows(BackupFormat.BadBackup::class.java) { BackupFormat.extract(ByteArrayInputStream(huge), tmp.newFolder()) }
    }

    /** Regression: with two descriptions the dialog showed the first and the restore went by the last. */
    @Test fun `a backup with two descriptions is refused`() {
        val other = "manifest.propertieX"
        val two = backup(extra = listOf(BackupFormat.Entry(other, BackupFormat.propertiesText(mapOf("app" to "app.passbook")))))
        // A zip cannot be written with one name twice, so the second name is patched in afterwards; it has the same length.
        val text = String(two, Charsets.ISO_8859_1).replace(other, BackupFormat.MANIFEST)
        val ex = assertThrows(BackupFormat.BadBackup::class.java) { BackupFormat.extract(ByteArrayInputStream(text.toByteArray(Charsets.ISO_8859_1)), tmp.newFolder()) }
        assertEquals("The backup has two descriptions.", ex.message)
    }

    @Test fun `spreadsheet cells are quoted and cannot run as formulas`() {
        val csv = BackupFormat.csv(listOf("payee", "amount_rupees", "note"), listOf(
            listOf("Cafe, Aroma", "-480.00", null),
            listOf("He said \"hi\"", "1050.00", "two\nlines"),
            listOf("=HYPERLINK(\"x\")", 12L, "+91 98"),
        ))
        assertEquals(
            "payee,amount_rupees,note\r\n" +
                "\"Cafe, Aroma\",-480.00,\r\n" +
                "\"He said \"\"hi\"\"\",1050.00,\"two\nlines\"\r\n" +
                "\"'=HYPERLINK(\"\"x\"\")\",12,'+91 98\r\n", csv)
    }

    private fun props(text: String) = java.util.Properties().apply { load(ByteArrayInputStream(text.toByteArray(Charsets.ISO_8859_1))) }

    @Test fun `switches travel in a backup beside the text settings`() {
        val text = BackupFormat.prefsText(mapOf("name" to "Asha", "theme" to "dark", "webLogos" to false, "lock" to true, "since" to 12L))
        assertEquals(mapOf("name" to "Asha", "theme" to "dark", "webLogos" to false, "lock" to true), BackupFormat.prefsValues(props(text)))
    }

    @Test fun `a backup made before switches travelled still restores its text settings`() {
        val old = BackupFormat.propertiesText(mapOf("name" to "Asha", "theme" to "light"))
        assertEquals(mapOf("name" to "Asha", "theme" to "light"), BackupFormat.prefsValues(props(old)))
    }

    @Test fun `a restore never turns this phone's app lock off, nor on`() {
        val backup = mapOf<String, Any>("name" to "Asha", "lock" to false, "webLogos" to false)
        assertEquals(mapOf("name" to "Asha", "lock" to true, "webLogos" to false), BackupFormat.restoredPrefs(backup, current = mapOf("lock" to true, "name" to "Old"), kept = setOf("lock")))
        assertEquals("a lock the phone does not have is not added", mapOf<String, Any>("name" to "Asha", "webLogos" to false),
            BackupFormat.restoredPrefs(backup + ("lock" to true), current = emptyMap<String, Any>(), kept = setOf("lock")))
        assertEquals("an old backup with no switches leaves the lock as it is", mapOf("name" to "Asha", "lock" to true),
            BackupFormat.restoredPrefs(mapOf("name" to "Asha"), current = mapOf("lock" to true), kept = setOf("lock")))
    }

    @Test fun `the schema version is read from the file header`() {
        val db = tmp.newFile("x.db").apply { writeBytes(fakeDb(6)) }
        assertEquals(6, DbFiles.userVersion(db))
        assertNull(DbFiles.userVersion(tmp.newFile("short.db").apply { writeText("nope") }))
        assertNull(DbFiles.userVersion(tmp.newFile("other.db").apply { writeBytes(ByteArray(200)) }))
        assertNull(DbFiles.userVersion(File(tmp.root, "missing.db")))
    }

    @Test fun `a copy is kept before an upgrade and only then`() {
        val db = tmp.newFile("passbook.db").apply { writeBytes(fakeDb(6)) }
        File(db.path + "-wal").writeText("wal")
        val keep = File(tmp.root, "backups/before-upgrade")
        assertNull("same version: nothing to keep", DbFiles.keepCopyBeforeUpgrade(db, 6, keep))
        assertNull("no file yet: a first install", DbFiles.keepCopyBeforeUpgrade(File(tmp.root, "none.db"), 6, keep))
        val copy = DbFiles.keepCopyBeforeUpgrade(db, 7, keep)!!
        assertEquals("passbook.db.v6", copy.name)
        assertArrayEquals(db.readBytes(), copy.readBytes())
        assertEquals("wal", File(copy.path + "-wal").readText())
    }

    @Test fun `only the newest copy from before an upgrade is kept`() {
        val db = tmp.newFile("passbook.db").apply { writeBytes(fakeDb(5)) }
        val other = tmp.newFile("statements.db").apply { writeBytes(fakeDb(4)) }
        val keep = File(tmp.root, "backups/before-upgrade")
        DbFiles.keepCopyBeforeUpgrade(db, 6, keep)
        DbFiles.keepCopyBeforeUpgrade(other, 5, keep)
        db.writeBytes(fakeDb(6)); File(keep, "passbook.db.v5-wal").writeText("wal")
        DbFiles.keepCopyBeforeUpgrade(db, 7, keep)
        assertEquals(listOf("passbook.db.v6", "statements.db.v4"), keep.list()!!.sorted())
    }
    @Test fun `a copy is kept before the first rebuild with new ledger rules, and only then`() {
        assertTrue("an existing install that never stored a rules version", app.passbook.gmail.LedgerRules.copyDue(stored = 0, current = 2))
        assertTrue(app.passbook.gmail.LedgerRules.copyDue(stored = 1, current = 2))
        assertFalse(app.passbook.gmail.LedgerRules.copyDue(stored = 2, current = 2))
        assertFalse("a newer app's value, after a downgrade", app.passbook.gmail.LedgerRules.copyDue(stored = 3, current = 2))
        assertTrue(app.passbook.gmail.LedgerRules.copyDue(stored = 0, current = app.passbook.gmail.Ingest.RULES))
    }

    @Test fun `a copy before new ledger rules and a copy before a schema upgrade are each kept`() {
        val db = tmp.newFile("passbook.db").apply { writeBytes(fakeDb(5)) }
        val keep = File(tmp.root, "backups/before-upgrade")
        DbFiles.keepCopyBeforeUpgrade(db, 6, keep)
        val rules = DbFiles.keepCopy(db, keep, "rules0")!!
        assertEquals("passbook.db.rules0", rules.name); assertArrayEquals(db.readBytes(), rules.readBytes())
        db.writeBytes(fakeDb(6))
        DbFiles.keepCopyBeforeUpgrade(db, 7, keep)                 // a later schema upgrade does not delete the rules copy
        DbFiles.keepCopy(db, keep, "rules1")                       // and a later rules copy replaces only the older rules copy
        assertEquals(listOf("passbook.db.rules1", "passbook.db.v6"), keep.list()!!.sorted())
    }
}
