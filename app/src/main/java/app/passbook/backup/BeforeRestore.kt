package app.passbook.backup

import android.content.Context
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import app.passbook.PassbookApp
import app.passbook.data.PassbookDb
import app.passbook.statements.StatementDb
import app.passbook.sync.SyncState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Properties

/**
 * The copy of the phone's own data that a restore keeps before replacing it, and the way back to it: if the backup turns out to
 * be the wrong one, an old one or a half empty one, the owner can put back what was there.
 *
 * It sits in `files/backups/before-restore`, laid out much as a backup is: `passbook.db` and `statements.db`, `statements/`
 * (the PDFs), `documents/`, `prefs/` (the settings a restore replaces), and `kept.properties`, which says when it was made and
 * is written last, when the copy is whole. A copy with no such file was left by a version that kept only the databases and the
 * documents; it still goes back, as far as it goes.
 *
 * How long it is kept: until the next restore, which replaces it with what that restore replaces, or [KEEP_DAYS] days after it
 * was made, whichever comes first. One whole earlier ledger is enough to leave lying in storage, and not for ever. Putting it
 * back keeps what it replaces in the same way, so one step back, and one step forward again, is always there within that time.
 * "Delete all my data" removes it with everything else under the app's files, and no backup ever includes it
 * ([BackupRunner.statementPdfs]).
 */
object BeforeRestore {
    const val KEEP_DAYS = 30
    private const val KEEP_MS = KEEP_DAYS * 24L * 60 * 60 * 1000
    internal const val NAME = "before-restore"
    /**
     * The next copy while a swap is building it. One found at any other time was left by a swap the phone cut off half-way. It is
     * never offered, because nothing says it is whole, but it may hold the only copy of what was there, so it is not deleted on
     * sight either: it goes when its time is up, or when the next swap needs the name.
     */
    internal const val HALF_MADE = "before-restore.new"
    internal const val LEDGER = "passbook.db"
    internal const val STATEMENTS = "statements.db"
    internal const val MARK = "kept.properties"

    private const val NOTHING = "There is no earlier data kept on this phone to put back."
    private const val DAMAGED = "The data kept from before the restore is damaged, so it was not put back."

    /**
     * What is kept: when it was made, and how many transactions and accounts its ledger holds (null when the ledger cannot be
     * counted). [settings] is false for a copy from before settings were kept with it.
     */
    data class Kept(val madeAt: Long, val transactions: Int?, val accounts: Int?, val settings: Boolean)

    /** The folder the kept copy lives in, beside the copies kept before upgrades. */
    fun root(context: Context): File = File(context.filesDir, "backups")

    /** When the copy in [dir] was made: what it says itself, or for one with nothing written in it, when its ledger was copied. */
    private fun madeAt(dir: File): Long {
        val mark = File(dir, MARK)
        val said = if (mark.isFile) runCatching { Properties().apply { mark.inputStream().use { load(it) } }.getProperty("madeAt")?.toLongOrNull() }.getOrNull() else null
        return said ?: File(dir, LEDGER).takeIf { it.isFile }?.lastModified() ?: dir.lastModified()
    }

    private fun count(db: SQLiteDatabase, table: String): Int? = try { db.rawQuery("SELECT COUNT(*) FROM $table", null).use { c -> if (c.moveToFirst()) c.getInt(0) else null } } catch (e: SQLiteException) { null }

    /**
     * The kept copy under [root] as it is at [now], or null when there is none to offer: nothing kept, or its time is up.
     * Reads the copy's ledger and changes nothing in it.
     */
    fun describe(root: File, now: Long): Kept? {
        val dir = File(root, NAME)
        val ledger = File(dir, LEDGER)
        if (!ledger.isFile || !File(dir, STATEMENTS).isFile) return null
        val made = madeAt(dir)
        if (now - made >= KEEP_MS) return null
        val (transactions, accounts) = try {
            // Opened with a handler that does nothing. Android's own answer to a database it finds damaged is to delete the file,
            // and this one must stay exactly as it is, whatever state it is in.
            SQLiteDatabase.openDatabase(ledger.path, null, SQLiteDatabase.OPEN_READONLY, DatabaseErrorHandler { }).use { db -> count(db, "Txn") to count(db, "Account") }
        } catch (e: SQLiteException) { null to null }
        return Kept(made, transactions, accounts, settings = File(dir, MARK).isFile)
    }

    /** Deletes the kept copy, and one a swap left half made, once its time is up. Nothing else under [root] is touched. */
    fun tidy(root: File, now: Long) {
        for (name in listOf(NAME, HALF_MADE)) {
            val dir = File(root, name)
            if (dir.exists() && now - madeAt(dir) >= KEEP_MS) dir.deleteRecursively()
        }
    }

    private fun plural(n: Int, one: String) = app.passbook.ui.Money.groupIndian(n.toLong()) + " " + if (n == 1) one else one + "s"

    /** "Before the restore on 11 Dec: 1,240 transactions in 3 accounts." [day] is the day the copy was made, as the page writes days. */
    fun line(k: Kept, day: String): String =
        if (k.transactions == null || k.accounts == null) "Before the restore on $day."
        else "Before the restore on $day: ${plural(k.transactions, "transaction")} in ${plural(k.accounts, "account")}."

    /** What the owner is asked before it is put back: what comes back, what it replaces, and that the step can be taken back. */
    fun question(k: Kept, day: String): String =
        line(k, day) + "\n\nEverything now in the app is replaced by it." +
            (if (k.settings) "" else " Your settings, budgets, goals and tags were not kept with it. They stay as they are now.") +
            " What is on the phone now is kept in its place, so you can undo this once. Passbook then restarts."

    /** What the Backup page offers to put back, after clearing away a copy whose time is up. Never anything while sample data is open. */
    internal fun look(site: Site, now: Long): Kept? {
        if (site.demo) return null
        val root = root(site.context)
        tidy(root, now)
        return describe(root, now)
    }

    suspend fun look(app: PassbookApp): Kept? = withContext(Dispatchers.IO) { look(BackupRunner.site(app), System.currentTimeMillis()) }

    /** Clears away a kept copy whose time is up. Called when the app starts; never throws. */
    fun tidy(context: Context) { runCatching { tidy(root(context), System.currentTimeMillis()) } }

    /** Why databases at these versions cannot be put back by this build, or null when they can. */
    private fun refusal(ledgerVersion: Int?, statementsVersion: Int?): String? = when {
        ledgerVersion == null || statementsVersion == null || ledgerVersion < 1 || statementsVersion < 1 -> DAMAGED
        // The app was moved back to an older version since the restore: this build cannot open what a newer one wrote.
        ledgerVersion > PassbookDb.VERSION || statementsVersion > StatementDb.VERSION -> "The data kept from before the restore was saved by a newer version of Passbook. Update the app, then put it back."
        ledgerVersion < PassbookDb.FIRST_KEPT || statementsVersion < StatementDb.FIRST_KEPT -> "The data kept from before the restore is from a version of Passbook too old for this one to read."
        else -> null
    }

    /**
     * Puts the kept copy back in place of what the phone holds, through the same swap a restore uses, so exactly the same things
     * are replaced and what is replaced becomes the kept copy in its turn.
     *
     * The copy is the app's own earlier data, but it has sat on disk since, and the app may have been updated: its databases go
     * through the checks a backup's do (not newer than this build, brought forward if older, built as this build builds them,
     * whole), on copies in [work], so a copy that fails stays exactly as it was and nothing on the phone is touched.
     * [begun] is as for [Swap.run].
     */
    internal fun putBack(site: Site, work: File, now: Long, begun: () -> Unit) {
        if (site.demo) throw BackupRunner.SampleOpen()
        val root = root(site.context)
        describe(root, now) ?: throw BackupFormat.BadBackup(NOTHING)
        val keep = File(root, NAME)
        val ledger = DbFiles.copyInto(File(keep, LEDGER), work, BackupFormat.LEDGER) ?: throw BackupFormat.BadBackup(DAMAGED)
        val statements = DbFiles.copyInto(File(keep, STATEMENTS), work, BackupFormat.STATEMENTS) ?: throw BackupFormat.BadBackup(DAMAGED)
        val ledgerVersion = DbFiles.userVersion(ledger); val statementsVersion = DbFiles.userVersion(statements)
        refusal(ledgerVersion, statementsVersion)?.let { throw BackupFormat.BadBackup(it) }
        val described = BackupFormat.Manifest(BackupFormat.FORMAT, now, "", ledgerVersion!!, statementsVersion!!, false, emptyMap())
        if (BackupRunner.unfit(site.context, described, ledger, statements, work) != null) throw BackupFormat.BadBackup(DAMAGED)
        fun held(name: String) = File(keep, name).takeIf { it.isDirectory }
        Swap.run(site, Incoming(ledger, statements, held(BackupFormat.PDF_DIR), held(BackupFormat.DOC_DIR), held(BackupFormat.PREFS_DIR)), now, begun)
    }

    /**
     * Puts back what was on the phone before the last restore. On success, and after [BackupRunner.RolledBack], the databases
     * have been closed under the running app: the caller must restart the process straight away, and the sync lock is left held
     * until it does. Anything else thrown means nothing was touched.
     */
    suspend fun putBack(app: PassbookApp): Unit = withContext(Dispatchers.IO) {
        if (app.demo) throw BackupRunner.SampleOpen()
        if (!SyncState.lock.tryLock()) throw BackupRunner.Busy()
        val work = File(app.cacheDir, "backup-in").apply { deleteRecursively(); mkdirs() }
        var swapped = false
        try { withContext(NonCancellable) { putBack(BackupRunner.site(app), work, System.currentTimeMillis()) { swapped = true } } }
        finally {
            work.deleteRecursively()
            if (!swapped) SyncState.lock.unlock()
        }
    }
}
