package app.passbook.backup

import app.passbook.ai.Secrets
import android.content.Context
import android.net.Uri
import app.passbook.PassbookApp
import app.passbook.data.DocumentFiles
import app.passbook.data.PassbookDb
import app.passbook.statements.StatementDb
import app.passbook.sync.SyncState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Properties

/**
 * Saves everything the app holds into one file the owner chooses, and puts such a file back.
 * Both run while holding the sync lock, so the databases are not being written to while they are copied or replaced.
 */
object BackupRunner {
    internal const val PREFS = "passbook-backup"
    private const val PROFILE_PREFS = "passbook-profile"
    private const val NAMES_PREFS = "passbook-holding-names"
    /** What the owner has added on top of the ledger: tags, notes and shares; goals; budget limits; routines; their own categories. Each travels as its own file. */
    internal val OWNER_PREFS = listOf("extras.properties" to "passbook-extras", "goals.properties" to "passbook-goals", "budget.properties" to "passbook-budget", "held.properties" to "passbook-held", "stated.properties" to "passbook-stated", "routines.properties" to app.passbook.data.RoutineBook.PREFS, "categories.properties" to app.passbook.data.Categories.PREFS, "payee-aliases.properties" to app.passbook.ask.PayeeAliases.PREFS)
    private val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    /** A backup bound for Google Drive is never sent unlocked. Not an IOException: trying again cannot help until a password is set. */
    class NoPassword : Exception("Backups sent to Google Drive must be locked with a backup password first.")
    class Busy : Exception("A sync is running. Try again when it has finished.")
    /**
     * Backups are of the owner's own ledger. While sample data is open neither is allowed: a backup would carry the real settings
     * files beside the sample ledger, and a restore would replace the real settings while only the sample databases were set aside.
     */
    class SampleOpen : Exception("Backups are of your own ledger. Leave sample data first, from the banner on Home.")
    /** The restore failed after the app's databases were closed, and the earlier data was put back. The app must still be restarted. */
    class RolledBack(cause: Exception) : Exception("The backup could not be put in place (${cause.message ?: cause.javaClass.simpleName}).", cause)

    fun lastBackupAt(context: Context): Long? = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("lastBackupAt", 0L).takeIf { it > 0 }

    /** "passbook-backup-2026-11-14.zip" */
    fun suggestedName(now: Long = System.currentTimeMillis()): String =
        "passbook-backup-" + Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate() + ".zip"

    private fun rupees(minor: Long): String = BigDecimal(minor).movePointLeft(2).toPlainString()
    private fun time(ms: Long?): String = ms?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(stamp) }.orEmpty()

    private fun checkpoint(db: androidx.room.RoomDatabase) {
        // Moves everything from the write-ahead log into the main file, so the file alone is the whole database.
        db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
    }

    private fun prefsText(context: Context, name: String): String = BackupFormat.prefsText(context.getSharedPreferences(name, Context.MODE_PRIVATE).all)

    /**
     * Settings a restore leaves as this phone has them, whatever the backup says: how the app is locked, and whether merchant names
     * are sent to a logo service, are this phone's own business. A backup can neither switch them on nor off.
     */
    internal val KEPT_ON_RESTORE = mapOf(PROFILE_PREFS to setOf("lock", "webLogos"))

    /** Writes a backup to [uri] (a file the owner picked) and returns what went into it. */
    suspend fun export(app: PassbookApp, uri: Uri): BackupFormat.Manifest =
        export(app, record = true) { app.contentResolver.openOutputStream(uri, "wt") ?: throw java.io.IOException("The chosen file could not be opened for writing.") }

    /** Writes a backup to a file in the app's own storage, on its way to somewhere else (Google Drive). Refused without a backup password. */
    suspend fun exportTo(app: PassbookApp, file: File): BackupFormat.Manifest = export(app, record = false, mustLock = true) { file.outputStream() }

    private suspend fun export(app: PassbookApp, record: Boolean, mustLock: Boolean = false, open: () -> java.io.OutputStream): BackupFormat.Manifest = withContext(Dispatchers.IO) {
        if (app.demo) throw SampleOpen()
        if (mustLock && Secrets(app).backupPassword == null) throw NoPassword()
        if (!SyncState.lock.tryLock()) throw Busy()
        val work = File(app.cacheDir, "backup-out").apply { deleteRecursively(); mkdirs() }
        try {
            val dao = app.db.dao(); val sdao = app.statements.dao()
            val txns = dao.everyTxn().first()   // every stored row, counted or not
            val accounts = dao.accounts().first()
            val rules = dao.rules()
            val bills = app.db.billsDao().bills().first()
            val buys = dao.fundBuys().first()
            val holdings = sdao.latestHoldingsNow()
            val documents = app.db.documentDao().allNow().map { DocumentFiles.file(app, it) }.filter { it.isFile }
            val pdfs = File(app.filesDir, "statements").listFiles { f -> f.isFile && f.name.endsWith(".pdf") }.orEmpty().sortedBy { it.name }

            // The databases are copied first, as one quick step; the slow part (writing the zip to wherever the owner chose) then reads the copies.
            checkpoint(app.db); checkpoint(app.statements)
            val ledger = app.getDatabasePath(app.ledgerFile).copyTo(File(work, BackupFormat.LEDGER), overwrite = true)
            val statements = app.getDatabasePath(app.statementsFile).copyTo(File(work, BackupFormat.STATEMENTS), overwrite = true)

            val manifest = BackupFormat.Manifest(
                BackupFormat.FORMAT, System.currentTimeMillis(), app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty(),
                PassbookDb.VERSION, StatementDb.VERSION, app.demo,
                mapOf("transactions" to txns.size, "accounts" to accounts.size, "emails" to dao.emailCountNow(), "rules" to rules.size,
                    "bills" to bills.size, "statements" to sdao.emailIds().size, "pdfs" to pdfs.size, "documents" to documents.size),
            )
            val entries = buildList {
                add(BackupFormat.Entry(BackupFormat.LEDGER, ledger))
                add(BackupFormat.Entry(BackupFormat.STATEMENTS, statements))
                pdfs.forEach { add(BackupFormat.Entry(BackupFormat.PDF_DIR + it.name, it)) }
                documents.forEach { add(BackupFormat.Entry(BackupFormat.DOC_DIR + it.name, it)) }
                add(BackupFormat.Entry(BackupFormat.PREFS_DIR + "profile.properties", prefsText(app, PROFILE_PREFS)))
                add(BackupFormat.Entry(BackupFormat.PREFS_DIR + "holding-names.properties", prefsText(app, NAMES_PREFS)))
                OWNER_PREFS.forEach { (file, prefs) -> add(BackupFormat.Entry(BackupFormat.PREFS_DIR + file, prefsText(app, prefs))) }
                add(BackupFormat.Entry(BackupFormat.CSV_DIR + "transactions.csv", BackupFormat.csv(
                    listOf("date", "account", "account_ending", "amount_rupees", "payee", "payee_as_written", "category", "category_set_by", "in_statement", "month"),
                    txns.map { listOf(time(it.postedAt), it.accountName, it.masked, rupees(it.amountMinor), it.payee, it.payeeRaw, it.categoryName, it.categorySource, if (it.inStatement) "yes" else "no", it.cashflowMonth) })))
                add(BackupFormat.Entry(BackupFormat.CSV_DIR + "accounts.csv", BackupFormat.csv(
                    listOf("name", "kind", "ending", "balance_rupees", "balance_as_of", "balance_from", "statement_to"),
                    accounts.map { listOf(it.name, it.kind, it.masked, it.balanceMinor?.let(::rupees), time(it.balanceAsOf), it.balanceSource, time(it.reconciledTo)) })))
                add(BackupFormat.Entry(BackupFormat.CSV_DIR + "rules.csv", BackupFormat.csv(
                    listOf("key", "shown_as", "category_id", "set_by"), rules.map { listOf(it.key, it.displayName, it.categoryId, it.origin) })))
                add(BackupFormat.Entry(BackupFormat.CSV_DIR + "bills.csv", BackupFormat.csv(
                    listOf("name", "expected_rupees", "cadence", "status", "added", "last_paid"),
                    bills.map { listOf(it.name, rupees(it.expectedAmountMinor), it.cadence, it.status, time(it.createdAt), time(it.lastPaidAt)) })))
                add(BackupFormat.Entry(BackupFormat.CSV_DIR + "fund-purchases.csv", BackupFormat.csv(
                    listOf("date", "scheme", "amount_rupees", "units", "nav", "order_id"), buys.map { listOf(time(it.at), it.scheme, rupees(it.amountMinor), it.units, it.nav, it.orderId) })))
                if (holdings.isNotEmpty()) add(BackupFormat.Entry(BackupFormat.CSV_DIR + "holdings.csv", BackupFormat.csv(
                    listOf("isin", "name", "quantity", "value_rupees"), holdings.map { listOf(it.isin, it.name, it.quantity, rupees(it.valueMinor)) })))
            }
            // With a backup password set, the whole file is locked with it; without one it is a plain zip as before.
            val password = Secrets(app).backupPassword
            (if (password == null) open() else BackupCrypto.lock(open(), password)).use { BackupFormat.write(it, manifest, entries) }
            if (record) app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong("lastBackupAt", manifest.createdAt).apply()
            manifest
        } finally {
            work.deleteRecursively()
            SyncState.lock.unlock()
        }
    }

    private fun picked(context: Context) = File(context.cacheDir, "backup-picked.zip")

    /**
     * Copies the file the owner picked into the app's own storage and answers where the copy is. Everything after (what the dialog
     * says the file holds, whether it is locked, and the restore itself) reads that one copy, so the place the file came from cannot
     * show one file to be looked at and hand over another to be restored. A file already the app's own (a Drive download) is used as it is.
     */
    suspend fun take(app: PassbookApp, uri: Uri): Uri = withContext(Dispatchers.IO) {
        if (uri.scheme == "file" && uri.path?.startsWith(app.cacheDir.path + File.separator) == true) return@withContext uri
        val copy = picked(app)
        try {
            (app.contentResolver.openInputStream(uri) ?: throw java.io.IOException("The chosen file could not be opened.")).use { input ->
                copy.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024); var total = 0L
                    while (true) {
                        val n = input.read(buffer); if (n < 0) break
                        total += n
                        if (total > BackupFormat.MAX_TOTAL_BYTES) throw BackupFormat.BadBackup("The backup is larger than a Passbook backup can be.")
                        out.write(buffer, 0, n)
                    }
                }
            }
        } catch (e: Exception) { copy.delete(); throw e }
        Uri.fromFile(copy)
    }

    /** Removes the copy [take] made, if there is one. [uri] limits it to when that copy is the file in hand. */
    fun discardPicked(context: Context, uri: Uri? = null) {
        val file = picked(context)
        if (uri == null || uri == Uri.fromFile(file)) file.delete()
    }

    /** Whether the file at [uri] is locked with a password. Reads its first bytes only; changes nothing. */
    suspend fun isLocked(app: PassbookApp, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        app.contentResolver.openInputStream(uri)?.use { BackupCrypto.isLocked(it) } ?: false
    }

    /** What a chosen file says about itself, and why it cannot be restored (null when it can). Changes nothing. */
    suspend fun inspect(app: PassbookApp, uri: Uri, password: String? = null): Pair<BackupFormat.Manifest, String?> = withContext(Dispatchers.IO) {
        val m = unlocked(app, uri, password) { BackupFormat.readManifest(it) }
        m to BackupFormat.refusal(m, PassbookDb.VERSION, StatementDb.VERSION)
    }

    /**
     * Replaces what is on the phone with the backup at [uri]. The file is unpacked and checked in full before anything is touched,
     * and the data being replaced is first copied to `files/backups/before-restore`. On success the databases have been swapped under
     * the running app, so the caller must restart the process straight away; the sync lock is deliberately left held until it does.
     */
    /**
     * Runs [read] over the plain zip in the file at [uri], unlocking it first if it is locked. [password] is what the owner typed
     * for this file; without it the phone's own backup password is tried, which opens backups this phone made.
     */
    private fun <T> unlocked(app: PassbookApp, uri: Uri, password: String?, read: (java.io.InputStream) -> T): T {
        val input = app.contentResolver.openInputStream(uri) ?: throw java.io.IOException("The chosen file could not be opened.")
        return try { BackupCrypto.open(input, password ?: Secrets(app).backupPassword).use(read) }
        catch (e: java.io.IOException) { if (BackupCrypto.wrong(e)) throw BackupCrypto.WrongPassword() else throw e }
    }

    /**
     * A backup's ledger names the file of each document. Any name that is not a plain file name (one that could point outside the
     * documents folder) is blanked before the ledger is put in place, so that document simply shows as missing.
     */
    private fun forgetOddDocumentNames(ledger: File) {
        val db = android.database.sqlite.SQLiteDatabase.openDatabase(ledger.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READWRITE)
        try {
            val odd = try {
                db.rawQuery("SELECT id, fileName FROM Document", null).use { c -> buildList { while (c.moveToNext()) if (!DocumentFiles.plainName(c.getString(1).orEmpty())) add(c.getLong(0)) } }
            } catch (e: android.database.sqlite.SQLiteException) { emptyList() }   // a ledger from before documents existed
            odd.forEach { db.execSQL("UPDATE Document SET fileName = '' WHERE id = ?", arrayOf(it)) }
        } finally { db.close() }
    }

    private const val CHANGED = "The backup's data files were changed: they are not built the way Passbook builds them."

    /** Makes the database a builder describes, or brings an older one at that path forward, and closes it with nothing left beside the file. */
    private fun <T : androidx.room.RoomDatabase> made(builder: androidx.room.RoomDatabase.Builder<T>) {
        val db = builder.setJournalMode(androidx.room.RoomDatabase.JournalMode.TRUNCATE).build()
        try { db.openHelper.writableDatabase } finally { db.close() }
    }

    /**
     * Why a backup's two databases cannot be put in place, or null when they can. Works only on the unpacked copies in [work]:
     *  1. each is a real database at the version the description names;
     *  2. each holds only ordinary tables and indexes, going by its own list, read before any table in it is touched;
     *  3. each carries the mark Room wrote for that version;
     *  4. an older ledger is brought forward here, as the app itself would on opening it, so that
     *  5. each holds exactly what a database this build has just made holds, no more and no less ([DbFiles.sameThings]);
     *  6. and SQLite finds each one whole.
     * A file that passes is one the app can open and that does nothing the app's own databases do not.
     */
    internal fun unfit(context: Context, m: BackupFormat.Manifest, ledger: File, statements: File, work: File): String? {
        if (DbFiles.userVersion(ledger) != m.ledgerVersion || DbFiles.userVersion(statements) != m.statementsVersion) return "The backup's data files are damaged."
        if (!DbFiles.plain(ledger) || !DbFiles.plain(statements)) return CHANGED
        if (!DbFiles.shapeMatches(ledger, m.ledgerVersion, DbFiles.LEDGER_SCHEMAS) || !DbFiles.shapeMatches(statements, m.statementsVersion, DbFiles.STATEMENT_SCHEMAS))
            return "The backup's data files are damaged or were changed."
        return try {
            if (m.ledgerVersion < PassbookDb.VERSION) made(androidx.room.Room.databaseBuilder(context, PassbookDb::class.java, ledger.absolutePath).addMigrations(*PassbookDb.MIGRATIONS))
            if (m.statementsVersion < StatementDb.VERSION) made(androidx.room.Room.databaseBuilder(context, StatementDb::class.java, statements.absolutePath).addMigrations(*StatementDb.MIGRATIONS))
            val freshLedger = File(work, "fresh-ledger.db"); val freshStatements = File(work, "fresh-statements.db")
            made(androidx.room.Room.databaseBuilder(context, PassbookDb::class.java, freshLedger.absolutePath))
            made(androidx.room.Room.databaseBuilder(context, StatementDb::class.java, freshStatements.absolutePath))
            when {
                !DbFiles.sameThings(ledger, freshLedger) || !DbFiles.sameThings(statements, freshStatements) -> CHANGED
                !DbFiles.sound(ledger) || !DbFiles.sound(statements) -> "The backup's data files are damaged."
                else -> null
            }
        } catch (e: Exception) { "The backup's data files are damaged or were changed." }   // a file Room could not bring forward
    }

    suspend fun restore(app: PassbookApp, uri: Uri, password: String? = null): BackupFormat.Manifest = withContext(Dispatchers.IO) {
        if (app.demo) throw SampleOpen()
        if (!SyncState.lock.tryLock()) throw Busy()
        val work = File(app.cacheDir, "backup-in").apply { deleteRecursively(); mkdirs() }
        var swapped = false
        try {
            val m = unlocked(app, uri, password) { BackupFormat.extract(it, work) }
            BackupFormat.refusal(m, PassbookDb.VERSION, StatementDb.VERSION)?.let { throw BackupFormat.BadBackup(it) }
            val ledger = File(work, BackupFormat.LEDGER); val statements = File(work, BackupFormat.STATEMENTS)
            // The databases must be ones the app can open and that hold nothing its own do not: a file Room refuses would stop the
            // app opening at all after the swap, and one with something added could change what the app's own writes do.
            unfit(app, m, ledger, statements, work)?.let { throw BackupFormat.BadBackup(it) }
            forgetOddDocumentNames(ledger)

            val ledgerPath = app.getDatabasePath(app.ledgerFile); val statementsPath = app.getDatabasePath(app.statementsFile)
            checkpoint(app.db); checkpoint(app.statements)
            val keep = File(app.filesDir, "backups/before-restore")
            DbFiles.copyInto(ledgerPath, keep); DbFiles.copyInto(statementsPath, keep)

            // From here the running app's databases are closed, so this stretch runs to its end even if the screen that started it goes
            // away, and it ends in one of two states only: the backup in place, or the data that was there before put back.
            swapped = true
            withContext(kotlinx.coroutines.NonCancellable) {
                app.db.close(); app.statements.close()
                val pairs = listOf(ledger to ledgerPath, statements to statementsPath)
                try {
                    // Each new database is first copied whole next to its destination, so the swap itself is a rename, not a long copy.
                    val staged = pairs.map { (from, to) -> File(to.parentFile, to.name + ".restoring").also { from.copyTo(it, overwrite = true) } to to }
                    for ((tmp, to) in staged) {
                        DbFiles.family(to).forEach { it.delete() }
                        if (!tmp.renameTo(to)) throw java.io.IOException("The restored data could not be put in place.")
                    }
                } catch (e: Exception) {
                    // Put back what was there. Each step is tried on its own, and the caller is always told the same thing: the restore
                    // did not happen and the app must restart on the files now in place.
                    for ((_, to) in pairs) runCatching {
                        File(to.parentFile, to.name + ".restoring").delete()
                        val kept = File(keep, to.name)
                        if (kept.isFile) { DbFiles.family(to).forEach { it.delete() }; DbFiles.copyInto(kept, to.parentFile!!) }
                    }
                    throw RolledBack(e)
                }
                // Past this point the restored databases are in place. The files around them are brought in line one by one; a file
                // that cannot be copied is skipped rather than undoing a restore that has otherwise worked.
                File(work, BackupFormat.PDF_DIR).listFiles().orEmpty().forEach { f -> runCatching { f.copyTo(File(File(app.filesDir, "statements").apply { mkdirs() }, f.name), overwrite = true) } }
                // The restored database lists exactly the documents in the backup, so the folder is made to match it.
                val docs = DocumentFiles.dir(app)
                // What was there is set aside with the pre-restore copy of the databases, not deleted.
                val aside = File(keep, "documents").apply { deleteRecursively(); mkdirs() }
                docs.listFiles().orEmpty().forEach { if (!it.renameTo(File(aside, it.name))) it.delete() }
                File(work, BackupFormat.DOC_DIR).listFiles().orEmpty().forEach { f -> runCatching { f.copyTo(File(docs, f.name), overwrite = true) } }
                for ((file, prefs) in listOf("profile.properties" to PROFILE_PREFS, "holding-names.properties" to NAMES_PREFS) + OWNER_PREFS) {
                    val f = File(work, BackupFormat.PREFS_DIR + file)
                    if (!f.isFile) continue
                    runCatching {
                        val p = Properties().apply { f.inputStream().use { load(it) } }
                        val shared = app.getSharedPreferences(prefs, Context.MODE_PRIVATE)
                        val values = BackupFormat.restoredPrefs(BackupFormat.prefsValues(p), shared.all, KEPT_ON_RESTORE[prefs].orEmpty())
                        val e = shared.edit().clear()
                        values.forEach { (k, v) -> if (v is Boolean) e.putBoolean(k, v) else e.putString(k, v.toString()) }
                        e.commit()
                    }
                }
            }
            m
        } finally {
            work.deleteRecursively()
            DriveBackup.discardDownload(app, uri)   // a backup brought down from Drive, or copied in from a picked file, is not kept once it has been used
            if (!swapped) SyncState.lock.unlock()
        }
    }
}
