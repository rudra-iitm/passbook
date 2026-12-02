package app.passbook.data

import android.content.Context
import androidx.room.withTransaction
import app.passbook.data.Routines.Facts
import app.passbook.data.Routines.Prior
import app.passbook.data.Routines.Routine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.withLock
import java.time.YearMonth

/**
 * The owner's routines ([Routines]) where they are kept and where they act on the ledger.
 *
 * Kept like budgets and goals: in settings on this phone (`passbook-routines`), one entry per routine as text, so they travel in a
 * backup with the other things the owner added ([app.passbook.backup.BackupRunner]), come back on a restore, and go with "Delete all
 * my data", which empties every settings file. Beside them, under [FILED], what each routine filed and what that payment had before:
 * deleting or narrowing a routine puts back exactly what the automatic categoriser had chosen, without rebuilding the ledger. The
 * sample ledger keeps its own routines apart ([SAMPLE_PREFS]), so trying routines on sample data never touches real ones.
 */
object RoutineBook {
    const val PREFS = "passbook-routines"
    const val SAMPLE_PREFS = "passbook-routines-sample"
    private const val PREFIX = "routine."
    const val FILED = "filed"

    data class State(val routines: List<Routine> = emptyList(), val filed: Map<Long, Prior> = emptyMap()) {
        fun nameFor(txnId: Long): String? = filed[txnId]?.let { p -> routines.firstOrNull { it.id == p.routineId }?.name }
    }
    val state = MutableStateFlow(State())

    fun prefsName(context: Context): String = if ((context.applicationContext as? app.passbook.PassbookApp)?.demo == true) SAMPLE_PREFS else PREFS
    private fun prefs(context: Context) = context.getSharedPreferences(prefsName(context), Context.MODE_PRIVATE)

    /** Reads what is kept, and returns it. Cheap: a handful of short entries. */
    fun load(context: Context): State {
        val all = prefs(context).all
        val s = State(all.filterKeys { it.startsWith(PREFIX) }.values.mapNotNull { (it as? String)?.let(Routines::decode) }.sortedBy { it.createdAt },
            Routines.decodeFiled(all[FILED] as? String))
        state.value = s
        return s
    }

    private fun write(context: Context, routines: List<Routine>?, filed: Map<Long, Prior>?) {
        val e = prefs(context).edit()
        if (routines != null) {
            prefs(context).all.keys.filter { it.startsWith(PREFIX) }.forEach { e.remove(it) }
            routines.forEach { e.putString(PREFIX + it.id, Routines.encode(it)) }
        }
        if (filed != null) e.putString(FILED, Routines.encodeFiled(filed))
        e.commit()
        load(context)
    }

    // ---- for the chatbot and other pages ----

    fun names(context: Context): List<String> = load(context).routines.map { it.name }
    /** What the routine called [name] filed in [month] (see [Routines.totalFor]). */
    fun totalFor(context: Context, name: String, rows: List<TxnRow>, month: YearMonth): Routines.Total = load(context).let { Routines.totalFor(name, it.routines, it.filed, rows, month) }

    // ---- reading the ledger ----

    /** Payees that are known not to be people: the merchant table and its chains, payment apps, fund houses, card bills. */
    fun shop(payee: String?): Boolean {
        if (payee.isNullOrBlank()) return false
        val key = app.passbook.gmail.PayeeKey.of(payee)
        return app.passbook.gmail.Categoriser.fromMerchant(payee, true) != null || key?.let { app.passbook.gmail.Categoriser.fromChains(it, true) } != null ||
            app.passbook.gmail.Reconcile.isPaymentRail(payee) || app.passbook.gmail.Reconcile.isInvestmentRail(payee) || app.passbook.gmail.Reconcile.isCardBill(payee)
    }

    /**
     * The ledger as the routines see it: every counted row, with a row a routine filed shown as it was before ([filed]), so routines
     * are always matched against what the automatic categoriser chose. [missing] counts routine rows whose "before" is not known.
     */
    class Ledger(val facts: List<Facts>, val rows: Map<Long, TxnRow>, val missing: Int)

    suspend fun ledger(dao: PassbookDao, filed: Map<Long, Prior>): Ledger {
        val rows = dao.countedTxnsNow()
        val arrivals = dao.emailTxnIds().groupBy({ it.txnId }, { it.receivedAt })
        // The owner's payee rules, carried to every spelling of the payee as the ledger build carries them.
        val owners = dao.rules().filter { it.origin == "you" && (it.key.startsWith("out|") || it.key.startsWith("in|")) && it.categoryId != null }
            .mapNotNull { r -> app.passbook.gmail.PayeeKey.of(r.key.substringAfter('|'))?.let { r.key.substringBefore('|') + "|" + it } }.toSet()
        val kinds = Categories.current.rows().associate { it.id to it.kind }
        var missing = 0
        val facts = rows.map { r ->
            var cat = r.categoryId; var src = r.categorySource
            if (src == Routines.SOURCE) { val p = filed[r.id]; if (p == null) missing++ else { cat = p.categoryId; src = p.source } }
            val dir = if (r.amountMinor < 0) "out|" else "in|"
            val owned = listOfNotNull(r.payeeRaw, r.payee).any { p -> app.passbook.gmail.PayeeKey.of(p)?.let { dir + it in owners } == true }
            Facts(r.id, r.amountMinor, r.postedAt, Routines.timeKnown(r.postedAt, arrivals[r.id].orEmpty()), r.mode, "${r.accountName}|${r.masked}", r.payee ?: r.payeeRaw,
                shop(r.payeeRaw) || shop(r.payee), owned, cat, src, cat?.let { kinds[it] }, r.excluded)
        }
        return Ledger(facts, rows.associateBy { it.id }, missing)
    }

    /** What one run of the routines did. [filed] is the new record of what each filed; [missing] > 0 means nothing was done. */
    data class Applied(val filed: Map<Long, Prior>, val changed: Int, val missing: Int)

    /**
     * Files the ledger by [routines]: rows a routine no longer takes get back what they had before; rows one takes are filed under
     * its category with source "routine". Touches category and source only, never an amount, payee or id. Run inside a database
     * transaction. When a routine row's "before" is unknown nothing is changed and [Applied.missing] says so: the caller then
     * rebuilds the ledger, which knows the automatic choice afresh.
     */
    suspend fun apply(dao: PassbookDao, routines: List<Routine>, filed: Map<Long, Prior>): Applied {
        val l = ledger(dao, filed)
        if (l.missing > 0) return Applied(filed, 0, l.missing)
        val plan = Routines.plan(routines, l.facts)
        val byId = routines.associateBy { it.id }
        val now = HashMap<Long, Prior>(); var changed = 0
        for (f in l.facts) {
            val row = l.rows.getValue(f.id)
            val to = plan[f.id]?.let(byId::get)
            if (to != null) {
                now[f.id] = Prior(to.id, f.categoryId, f.categorySource)
                if (row.categoryId != to.categoryId || row.categorySource != Routines.SOURCE) { dao.setTxnChoice(f.id, to.categoryId, Routines.SOURCE, row.payee); changed++ }
            } else if (row.categorySource == Routines.SOURCE) {
                dao.setTxnChoice(f.id, f.categoryId, f.categorySource, row.payee); changed++
            }
        }
        return Applied(now, changed, 0)
    }

    /** Handed to the ledger build ([app.passbook.gmail.Ingest.rebuild]): the routines to file by, and where to keep what they filed. */
    class Run(val routines: List<Routine>, val keep: (Map<Long, Prior>) -> Unit)

    fun forRebuild(context: Context): Run = load(context).let { s -> Run(s.routines) { filed -> write(context, null, filed) } }

    // ---- the owner's changes ----

    /** What saving or deleting did: payments filed or put back, or that the ledger is being rebuilt to do it. */
    data class Outcome(val changed: Int, val rebuilding: Boolean)

    /** Saves [r] (a new one when its id is 0) and files the ledger by it at once. Returns the routine as saved. */
    suspend fun save(context: Context, db: PassbookDb, r: Routine): Pair<Routine, Outcome> {
        val s = load(context)
        val saved = if (r.id == 0L) r.copy(id = (s.routines.maxOfOrNull { it.id } ?: 0) + 1, createdAt = if (r.createdAt == 0L) System.currentTimeMillis() else r.createdAt) else r
        write(context, s.routines.filter { it.id != saved.id } + saved, null)
        return saved to reapply(context, db)
    }

    /**
     * After the owner deletes a category ([CategoryActions.delete]): routines that filed under a moved id file where its payments went,
     * and what each filed before is rewritten the same way. The ledger rows themselves were moved with the delete.
     */
    fun moveCategories(context: Context, moves: Map<Long, Long>) {
        if (moves.isEmpty()) return
        val s = load(context)
        val (routines, filed) = CategoryLedger.movedRoutines(s.routines, s.filed, moves)
        if (routines != s.routines || filed != s.filed) write(context, routines, filed)
    }

    /** Deletes routine [id]; what it filed goes back to what the automatic categoriser had chosen. */
    suspend fun delete(context: Context, db: PassbookDb, id: Long): Outcome {
        write(context, load(context).routines.filter { it.id != id }, null)
        return reapply(context, db)
    }

    /**
     * Runs the routines step alone, not a rebuild. Waits for a sync that is running (its rebuild may have read the routines before
     * this change), then works in one database transaction.
     */
    suspend fun reapply(context: Context, db: PassbookDb): Outcome {
        val done = app.passbook.sync.SyncState.lock.withLock {
            val s = load(context)
            db.withTransaction { apply(db.dao(), s.routines, s.filed) }
        }
        if (done.missing > 0) { app.passbook.sync.SyncWork.now(context, fetch = false); return Outcome(0, true) }
        write(context, null, done.filed)
        return Outcome(done.changed, false)
    }
}
