package app.passbook.backup

import android.content.Context
import app.passbook.data.DocumentFiles
import java.io.File
import java.io.IOException
import java.util.Properties

/** Where the phone's own data sits, named apart from the running app so that a swap can be run, and tested, on its own. */
internal class Site(
    val context: Context, val ledger: File, val statements: File,
    /** Sample data is open. Nothing is ever swapped then: the databases in use are the sample ones, the settings the owner's own. */
    val demo: Boolean,
    /** Moves everything written so far into the two database files, so each file alone is the whole database. */
    val checkpoint: () -> Unit,
    /** Closes both databases. After this the app must restart before it reads either again. */
    val close: () -> Unit,
) {
    val pdfs: File get() = File(context.filesDir, "statements")
    val documents: File get() = DocumentFiles.dir(context)
}

/**
 * What is to be put in place, laid out as a backup is once unpacked: the two databases, a folder of statement PDFs, a folder of
 * documents, and a folder of settings files. A folder that is null is one this data never held, and the phone's own is left alone.
 */
internal class Incoming(val ledger: File, val statements: File, val pdfs: File?, val documents: File?, val prefs: File?)

/**
 * The one way the data on the phone is replaced: by a restore, and by putting back what a restore replaced ([BeforeRestore]).
 * Both go through here, so both replace exactly the same things, and both leave what they replaced as the kept copy.
 */
internal object Swap {
    /** The settings that are replaced: each group's file name in a backup, and its name on the phone. */
    val GROUPS = listOf("profile.properties" to BackupRunner.PROFILE_PREFS, "holding-names.properties" to BackupRunner.NAMES_PREFS) + BackupRunner.OWNER_PREFS

    private const val STAGED = ".restoring"

    /**
     * Puts [incoming] in place of what the phone holds. What was there is first kept whole ([BeforeRestore]): both databases, the
     * statement PDFs, the documents and the settings about to be replaced. The copy is built beside the one already kept and
     * takes its place only at the end, so a swap that fails leaves the earlier copy as it was.
     *
     * [begun] is called at the point of no return, just before the app's databases are closed. Anything thrown before it means
     * nothing was touched. After it the swap runs to its end in one of two states only: [incoming] in place, or the data that was
     * there put back ([BackupRunner.RolledBack]). Either way the app must restart.
     */
    fun run(site: Site, incoming: Incoming, now: Long, begun: () -> Unit) {
        val root = BeforeRestore.root(site.context)
        val keep = File(root, BeforeRestore.NAME)
        val next = File(root, BeforeRestore.HALF_MADE).apply { deleteRecursively(); mkdirs() }
        try {
            site.checkpoint()
            DbFiles.copyInto(site.ledger, next, BeforeRestore.LEDGER); DbFiles.copyInto(site.statements, next, BeforeRestore.STATEMENTS)
            // The settings as they are now, written the way a backup writes them, so that putting them back is a restore like any other.
            val prefs = File(next, BackupFormat.PREFS_DIR).apply { mkdirs() }
            for ((file, group) in GROUPS) File(prefs, file).writeText(BackupFormat.prefsText(site.context.getSharedPreferences(group, Context.MODE_PRIVATE).all))
        } catch (e: Exception) { next.deleteRecursively(); throw e }

        begun()
        site.close()
        val pairs = listOf(Triple(incoming.ledger, site.ledger, BeforeRestore.LEDGER), Triple(incoming.statements, site.statements, BeforeRestore.STATEMENTS))
        try {
            // Each new database is first copied whole next to its destination, so the swap itself is a rename, not a long copy.
            val staged = pairs.map { (from, to, _) -> File(to.parentFile, to.name + STAGED).also { from.copyTo(it, overwrite = true) } to to }
            for ((tmp, to) in staged) {
                DbFiles.family(to).forEach { it.delete() }
                if (!tmp.renameTo(to)) throw IOException("The restored data could not be put in place.")
            }
        } catch (e: Exception) {
            // Put back what was there. Each step is tried on its own, and the caller is always told the same thing: the swap
            // did not happen and the app must restart on the files now in place.
            for ((_, to, name) in pairs) runCatching {
                File(to.parentFile, to.name + STAGED).delete()
                val kept = File(next, name)
                if (kept.isFile) { DbFiles.family(to).forEach { it.delete() }; DbFiles.copyInto(kept, to.parentFile!!, to.name) }
            }
            next.deleteRecursively()
            throw BackupRunner.RolledBack(e)
        }
        // Past this point the new databases are in place. The files around them are brought in line one by one; a file that
        // cannot be moved is skipped rather than undoing a swap that has otherwise worked.
        // Each database lists exactly the PDFs and documents that came with it, so each folder is made to match: what was there
        // is set aside with the kept copy, not deleted and not left mixed in with what arrives.
        incoming.pdfs?.let { replace(site.pdfs, it, File(next, BackupFormat.PDF_DIR)) }
        incoming.documents?.let { replace(site.documents, it, File(next, BackupFormat.DOC_DIR)) }
        if (incoming.prefs != null) for ((file, group) in GROUPS) {
            val f = File(incoming.prefs, file)
            if (!f.isFile) continue
            runCatching {
                val p = Properties().apply { f.inputStream().use { load(it) } }
                val shared = site.context.getSharedPreferences(group, Context.MODE_PRIVATE)
                val values = BackupFormat.restoredPrefs(BackupFormat.prefsValues(p), shared.all, BackupRunner.KEPT_ON_RESTORE[group].orEmpty())
                val e = shared.edit().clear()
                values.forEach { (k, v) -> if (v is Boolean) e.putBoolean(k, v) else e.putString(k, v.toString()) }
                e.commit()
            }
        }
        // The statements that arrived were read when the backup was made. The mark that says which reader read them lives with the
        // sync's own settings, which a backup does not carry, so a fresh install read it as "never read": the first sync after a
        // restore sent every statement back to be read again, and without a Gemini key on the new phone they then stayed out of
        // the ledger (a real move: 672 transactions became 647, none matched to a statement).
        runCatching { site.context.getSharedPreferences("passbook-sync", Context.MODE_PRIVATE).edit().putInt("statementReader", app.passbook.statements.Statements.READER).commit() }
        // The copy is whole only now. Its mark is written last, and it then takes the place of the one kept before.
        runCatching {
            File(next, BeforeRestore.MARK).writeText("madeAt=$now\n")
            keep.deleteRecursively()
            next.renameTo(keep)
        }
    }

    /** Makes [live] hold what [from] holds: what was in [live] is moved to [aside], then the files of [from] are moved in. */
    private fun replace(live: File, from: File, aside: File) {
        live.mkdirs(); aside.mkdirs()
        // Moved, not copied: a few hundred MB of PDFs then needs no second helping of storage on a phone that may have little left.
        live.listFiles().orEmpty().forEach { if (!it.renameTo(File(aside, it.name))) it.deleteRecursively() }
        from.listFiles().orEmpty().filter { it.isFile }.forEach { f ->
            val to = File(live, f.name)
            if (!f.renameTo(to)) runCatching { f.copyTo(to, overwrite = true) }
        }
    }
}
