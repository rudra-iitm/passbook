package app.passbook.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.withLock
import androidx.room.withTransaction

/** Money is stored as integer paise. Times are epoch milliseconds. */

@Entity
data class Account(
    @PrimaryKey val id: Long,
    val name: String,
    val kind: String,            // bank | card
    val masked: String,
    val balanceMinor: Long?,     // null until an email or statement states it
    val balanceAsOf: Long?,
    val balanceSource: String?,  // "alert email" | "statement"
    val reconciledTo: Long?,
    val countInSpend: Boolean = true,
)

@Entity
data class Category(
    @PrimaryKey val id: Long,
    val name: String,
    val kind: String,            // expense | income | transfer
)

@Entity
data class Txn(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val accountId: Long,
    val postedAt: Long,
    val amountMinor: Long,       // negative = outgoing
    val payee: String?,          // null = unknown, shown as a prompt
    val categoryId: Long?,       // null = uncategorised, shown as a prompt
    val mode: String,
    val reference: String?,
    val inStatement: Boolean,
    val cashflowMonth: String,   // yyyy-MM
    val excluded: Boolean = false,
    val note: String? = null,
    val payeeRaw: String? = null,        // the payee as the reader extracted it, before any relabelling
    val categorySource: String? = null,  // transfer | ai | you
)

/** A remembered decision about one payee: its display name and category, and who decided. */
@Entity
data class PayeeRule(
    @PrimaryKey val key: String,         // "out|<payee text lowercased>" or "in|…"
    val displayName: String,
    val categoryId: Long?,
    val origin: String,                  // ai | you
)


/**
 * What a reader made of one email. Kept separately from the email so emails can be re-read
 * by a better reader without fetching them again. Every value here was checked against the email text.
 */
@Entity
data class EmailReading(
    @PrimaryKey val emailId: String,
    val readBy: String,                  // cloud | device | rules
    val kind: String,                    // txn | balance | fund | none
    val institution: String? = null,
    val accountKind: String? = null,     // bank | card
    val last4: String? = null,
    val amountMinor: Long? = null,       // signed for txn
    val day: String? = null,             // yyyy-MM-dd
    val atMs: Long? = null,
    val payee: String? = null,           // display name
    val payeeRaw: String? = null,        // as written in the email
    val mode: String? = null,
    val reference: String? = null,
    val category: String? = null,
    val scheme: String? = null,
    val units: String? = null,
    val nav: String? = null,
    val orderId: String? = null,
    val source: String? = null,          // the quoted part of the email
    val agreesWithRules: Boolean? = null,
)

data class ReaderCount(val readBy: String, val kind: String, val n: Int)

data class EmailTxnId(val txnId: Long, val origin: String, val receivedAt: Long)
/** A card bill paid from a bank account ([txnId]) and the card it paid, as "name|masked" ([app.passbook.gmail.Ingest.PAID_INTO]). */
data class PaidInto(val txnId: Long, val card: String)
/** A bank payment ([txnId]) and one fund purchase it paid for, by the purchase's order id ([app.passbook.gmail.Ingest.PAID_FOR]). */
data class PaidFor(val txnId: Long, val orderId: String)

@Entity
data class RawRecord(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val txnId: Long,
    val kind: String,            // email | statement
    val origin: String,          // sender or file name
    val receivedAt: Long,
    val locator: String?,        // e.g. "October 2026 · row 41"
    val rawText: String,
)

/** One email as received. The text is kept unedited; extracted fields are a first reading, not yet a transaction. */
@Entity
data class Email(
    @PrimaryKey val id: String,          // Gmail message id
    val sender: String,                  // address only
    val senderName: String,
    val subject: String,
    val receivedAt: Long,
    val body: String,
    val hasAttachment: Boolean,
    val kind: String,                    // candidate | statement | other
    val amountMinor: Long?,              // signed; null when no amount was read
    val accountLast4: String?,
)

/** One mutual fund purchase, as confirmed by email. */
@Entity
data class FundBuy(
    @PrimaryKey val orderId: String,
    val scheme: String,
    val amountMinor: Long,
    val units: String,                   // decimal text, to keep full precision
    val nav: String,
    val at: Long,
    val rawText: String,
)

/**
 * A transaction's id, made from what the transaction is and not from where it falls in the list. The ledger is rebuilt from the
 * emails on every sync; an id that was only a row number moved whenever an older payment turned up, taking notes, open pages
 * and decisions with it. Ids from here are negative, which keeps them apart from typed-in transactions (see [Manual.BASE]).
 */
object TxnIds {
    /** [ordinal] counts payments that are otherwise identical (same account, moment and amount), starting at 1. */
    fun of(accountName: String, masked: String, postedAt: Long, amountMinor: Long, ordinal: Int): Long {
        val d = java.security.MessageDigest.getInstance("SHA-256").digest("$accountName|$masked|$postedAt|$amountMinor|$ordinal".toByteArray())
        var x = 0L
        for (i in 0 until 8) x = (x shl 8) or (d[i].toLong() and 0xff)
        return -((x and 0x000F_FFFF_FFFF_FFFFL) + 1)
    }
}

/** Keys of [PayeeRule]. Built here and matched in SQL by [PassbookDao.applyRules] and [PassbookDao.applyTxnChoices], so both sides must agree. */
object RuleKeys {
    /** SQLite's lower() folds ASCII letters only; the key is folded the same way so a payee with other capitals still matches its rule. */
    private fun asciiLower(s: String) = buildString(s.length) { for (ch in s) append(if (ch in 'A'..'Z') ch + 32 else ch) }
    fun payee(outgoing: Boolean, payeeRaw: String): String = (if (outgoing) "out|" else "in|") + asciiLower(payeeRaw)
    fun txn(accountName: String, masked: String, postedAt: Long, amountMinor: Long): String = "txn|$accountName|$masked|$postedAt|$amountMinor"
    /** A decision about one transaction, by its lasting id ([TxnIds]). Unlike [txn] it tells two same-day, same-amount payments apart. */
    fun txnId(id: Long): String = "txnid|$id"
    /**
     * The owner's choice to count one transaction the ledger found not in the bank's statement. Its own key beside [txnId], so it
     * never takes the place of a category chosen for the same transaction, and no rule that matches payees can read it.
     */
    fun countAnyway(id: Long): String = "txnid|$id|count"
}

/** Counts a transaction the ledger left out, by the owner's choice, kept across rebuilds. */
suspend fun PassbookDao.countAnyway(id: Long) {
    upsertRule(PayeeRule(RuleKeys.countAnyway(id), "", null, "you"))
    applyCountChoices()
}

/** Undoes [countAnyway]: the row is not counted again, as the ledger found. */
suspend fun PassbookDao.dontCount(id: Long) {
    deleteRule(RuleKeys.countAnyway(id))
    leaveUncounted(id)
}

/**
 * Records the owner's decision about a transaction and applies it.
 *  - [applyToSimilar] with a payee the bank named: a rule for that payee, so every payment to it, past and future, follows.
 *  - otherwise: a decision for this one transaction, with [name] as its payee when the bank gave none.
 */
suspend fun PassbookDao.decide(t: TxnRow, categoryId: Long, applyToSimilar: Boolean = true, name: String? = null) {
    val raw = t.payeeRaw
    val single = RuleKeys.txnId(t.id)
    // Decisions made before transactions had lasting ids were kept under the older key; a new decision replaces such a one.
    deleteRule(RuleKeys.txn(t.accountName, t.masked, t.postedAt, t.amountMinor))
    if (raw != null && applyToSimilar) {
        deleteRule(single)   // an earlier one-off decision would otherwise still win over the rule being set now
        upsertRule(PayeeRule(RuleKeys.payee(t.amountMinor < 0, raw), t.payee ?: raw, categoryId, "you"))
    } else {
        upsertRule(PayeeRule(single, if (t.payee == null) name?.trim()?.take(40).orEmpty() else "", categoryId, "you"))
    }
    applyRules(); applyTxnChoices(); applyTxnIdChoices()
}

/** One transaction's category, who chose it, and its payee: what a category decision can change on a row. */
data class TxnChoice(val id: Long, val categoryId: Long?, val categorySource: String?, val payee: String?)

/**
 * One rule key a category decision may have written or removed: the rule it held [before], and the rule the decision left there
 * ([after]). Null: none. [forPayee]: the key is the payee's, the rule every payment to it follows; the others are for one payment.
 */
data class RuleChange(val key: String, val before: PayeeRule?, val after: PayeeRule?, val forPayee: Boolean = false)

/**
 * What a category decision changed, kept so [undoDecision] can put back what was there. What the decision left is kept beside
 * what was there before: an undo puts a rule or a row back only while it still reads as the decision left it. One that reads
 * differently was changed by a later choice (the payment filed again on its own page, the payee's rule changed from Payees),
 * which is not this decision's to take away.
 */
data class DecisionUndo(
    /** Every rule key the decision may have written or removed. */
    val rules: List<RuleChange>,
    /** The rows the decision changed, as they were before it. */
    val rows: List<TxnChoice>,
    /** The same rows as the decision left them, by id. */
    val left: Map<Long, TxnChoice>,
)

/**
 * What [undoDecision] did. [rows]: payments that are as they were before the decision. [rowsLeft]: payments the decision had
 * changed that were changed again since, and so stay as they are now. [ruleLeft]: the same, for the payee's rule it wrote.
 */
data class PutBack(val rows: Int, val rowsLeft: Int = 0, val ruleLeft: Boolean = false)

/** [decide], returning what undoes it. Run inside one transaction, so the "before" is the state the decision was made on. */
suspend fun PassbookDao.decideUndoable(t: TxnRow, categoryId: Long, applyToSimilar: Boolean = true, name: String? = null): DecisionUndo {
    val payee = t.payeeRaw?.let { RuleKeys.payee(t.amountMinor < 0, it) }
    val keys = listOfNotNull(RuleKeys.txn(t.accountName, t.masked, t.postedAt, t.amountMinor), RuleKeys.txnId(t.id), payee)
    val rulesBefore = keys.map { it to rule(it) }
    val before = txnChoices().associateBy { it.id }
    decide(t, categoryId, applyToSimilar, name)
    val changed = txnChoices().filter { it.id in before && before[it.id] != it }
    return DecisionUndo(rulesBefore.map { (key, was) -> RuleChange(key, was, rule(key), key == payee) }, changed.map { before.getValue(it.id) }, changed.associateBy { it.id })
}

/**
 * Puts back what [decideUndoable] changed, where it still stands: its rules as they were (the new one gone, a replaced one back),
 * then each row it touched. A rule or a row that no longer reads as the decision left it was changed since, and is left alone.
 * Putting it back all the same undid the later choice too: a payment filed again on its own page went back to having no category
 * while its own rule stayed, and a payee's rule changed from Payees was deleted and its payments emptied.
 *
 * The choices made for one payment alone are then applied once more. One made since can stand on a row that still reads as the
 * decision left it (the same category, chosen again for that one payment); its rule is kept, so the row has to follow it.
 */
suspend fun PassbookDao.undoDecision(u: DecisionUndo): PutBack {
    var ruleLeft = false
    for (r in u.rules) {
        if (r.before == r.after) continue   // a key the decision looked at and did not change: nothing of its own is there to take back
        // A rule for one payment that was changed since is that payment's later choice; the payment is counted below, by how it reads.
        if (rule(r.key) != r.after) { if (r.forPayee) ruleLeft = true; continue }
        if (r.before == null) deleteRule(r.key) else upsertRule(r.before)
    }
    val now = txnChoices().associateBy { it.id }
    for (r in u.rows) if (now[r.id] != null && now[r.id] == u.left[r.id]) setTxnChoice(r.id, r.categoryId, r.categorySource, r.payee)
    applyTxnChoices(); applyTxnIdChoices()
    // Counted from how the rows read at the end. A payment the ledger no longer holds is neither back nor left.
    val then = txnChoices().associateBy { it.id }
    val kept = u.rows.filter { it.id in then }
    val back = kept.count { then[it.id] == it }
    return PutBack(back, kept.size - back, ruleLeft)
}

/**
 * Category changes made from a transaction's page and from Review, and their undo. One lock serialises them, and an undo waits for
 * the change it undoes, so an Undo tapped before the change was saved cannot run first and then be overwritten by it. Each runs in
 * one database transaction, on a scope that outlives the page, so leaving the page does not cut a change short.
 */
object Decisions {
    val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
    private val lock = kotlinx.coroutines.sync.Mutex()

    suspend fun change(db: PassbookDb, t: TxnRow, categoryId: Long, applyToSimilar: Boolean = true, name: String? = null): DecisionUndo =
        lock.withLock { db.withTransaction { db.dao().decideUndoable(t, categoryId, applyToSimilar, name) } }

    /** Counts a transaction the ledger left out ([PassbookDao.countAnyway]), or puts it back out ([PassbookDao.dontCount]). */
    suspend fun count(db: PassbookDb, id: Long, counted: Boolean) =
        lock.withLock { db.withTransaction { if (counted) db.dao().countAnyway(id) else db.dao().dontCount(id) } }

    /** Undoes [change] once it is saved, and says what was put back and what a later choice kept as it is ([PutBack]). */
    suspend fun undo(db: PassbookDb, change: kotlinx.coroutines.Deferred<DecisionUndo>): PutBack {
        val u = change.await()
        return lock.withLock { db.withTransaction { db.dao().undoDecision(u) } }
    }
}


data class CategoryTotal(val categoryId: Long?, val name: String?, val totalMinor: Long, val count: Int)
data class TxnRow(
    val id: Long, val postedAt: Long, val amountMinor: Long, val payee: String?,
    val categoryId: Long?, val categoryName: String?, val categoryKind: String?,
    val accountName: String, val masked: String, val inStatement: Boolean, val cashflowMonth: String,
    val payeeRaw: String?, val categorySource: String?,
    /** How it was paid, as the bank said: UPI, CARD, ATM, MANDATE (a standing instruction or autopay) and so on. */
    val mode: String = "OTHER",
    /** Not counted anywhere ([NotCounted]): shown, never added up. Only [PassbookDao.everyTxn] and [PassbookDao.notCounted] return such rows. */
    val excluded: Boolean = false,
    /** The ledger found this not in the bank's statement, and the owner chose to count it all the same. */
    val countedByYou: Boolean = false,
)

/** Only the rows that count. Every figure is made from these; [TxnRow.excluded] rows are for showing, never for adding up. */
fun List<TxnRow>.counted(): List<TxnRow> = filter { !it.excluded }

/**
 * Transactions the ledger keeps and shows but does not count: alerts that statements which add up prove never moved money
 * (app.passbook.gmail.Ingest). The owner can count one anyway; that choice is kept as a [PayeeRule] under [RuleKeys.countAnyway].
 */
object NotCounted {
    /** Words of the ledger's note that mark a row as found not in the statement. Free of quotes so SQL can look for them as they are. */
    const val MARK = "which adds up without it"
}

/** The columns of a [TxnRow], after SELECT. Shared by every query that returns one, so none forgets a column. */
internal const val TXN_ROW_COLUMNS = """
    t.id, t.postedAt, t.amountMinor, t.payee, t.categoryId, c.name AS categoryName, c.kind AS categoryKind,
    a.name AS accountName, a.masked, t.inStatement, t.cashflowMonth, t.payeeRaw, t.categorySource, t.mode, t.excluded,
    (t.excluded = 0 AND COALESCE(instr(t.note, '${NotCounted.MARK}'), 0) > 0 AND EXISTS (SELECT 1 FROM PayeeRule r WHERE r.`key` = 'txnid|' || t.id || '|count')) AS countedByYou
"""

private const val TXN_ROW = """
    SELECT $TXN_ROW_COLUMNS
    FROM Txn t JOIN Account a ON a.id = t.accountId LEFT JOIN Category c ON c.id = t.categoryId
"""

/** A row counts as spending when it is outgoing, not excluded, on a counted account, and not a transfer. */
private const val IS_SPEND = """
    t.amountMinor < 0 AND t.excluded = 0 AND a.countInSpend = 1 AND (c.kind IS NULL OR c.kind = 'expense')
"""

@Dao
interface PassbookDao {
    @Query("SELECT * FROM Account ORDER BY id") fun accounts(): Flow<List<Account>>
    @Query("SELECT * FROM Category ORDER BY name") fun categories(): Flow<List<Category>>
    @Query("SELECT COUNT(*) FROM Txn") suspend fun txnCount(): Int



    /**
     * Every transaction that counts, newest first. Every total, list of payees, review queue and notice is made from this, so a row
     * the ledger does not count ([TxnRow.excluded]) can never be added up by a figure that forgets to look.
     */
    @Query("$TXN_ROW WHERE t.excluded = 0 ORDER BY t.postedAt DESC") fun allTxns(): Flow<List<TxnRow>>
    /** Every transaction kept, counted or not: only for the screens that show them in place (NotCountedGuardTest names them). */
    @Query("$TXN_ROW ORDER BY t.postedAt DESC") fun everyTxn(): Flow<List<TxnRow>>
    /** The transactions kept but not counted, newest first. */
    @Query("$TXN_ROW WHERE t.excluded = 1 ORDER BY t.postedAt DESC") fun notCounted(): Flow<List<TxnRow>>


    /** [allTxns] read once, for work done inside a database transaction (a Flow there reads on another connection). */
    @Query("$TXN_ROW WHERE t.excluded = 0") suspend fun countedTxnsNow(): List<TxnRow>
    @Query("$TXN_ROW WHERE t.id = :id") fun txn(id: Long): Flow<TxnRow?>
    @Query("SELECT note FROM Txn WHERE id = :id") fun txnNote(id: Long): Flow<String?>
    @Query("$TXN_ROW WHERE t.accountId = :accountId AND t.excluded = 0 ORDER BY t.postedAt DESC") fun accountTxns(accountId: Long): Flow<List<TxnRow>>
    @Query("SELECT * FROM Account WHERE id = :id") fun account(id: Long): Flow<Account?>
    /** Where a transaction was read: its emails and statement rows. Which card a bill paid is not one of them, and is left out. */
    @Query("SELECT * FROM RawRecord WHERE txnId = :id AND kind NOT IN ('${app.passbook.gmail.Ingest.PAID_INTO}', '${app.passbook.gmail.Ingest.PAID_FOR}') ORDER BY receivedAt") fun records(id: Long): Flow<List<RawRecord>>
    /** Fund purchases, each with the bank payment the ledger paired it with when it was built ([app.passbook.gmail.Ingest.PAID_FOR]). */
    @Query("SELECT txnId, origin AS orderId FROM RawRecord WHERE kind = '${app.passbook.gmail.Ingest.PAID_FOR}'") fun paidFor(): Flow<List<PaidFor>>
    /** The counted payments [paidFor] names: the few rows a holding's page reads, where it used to walk every transaction to find them. */
    @Query("$TXN_ROW WHERE t.excluded = 0 AND t.id IN (SELECT txnId FROM RawRecord WHERE kind = '${app.passbook.gmail.Ingest.PAID_FOR}') ORDER BY t.postedAt DESC") fun fundPayments(): Flow<List<TxnRow>>
    /** Counted money in filed under Investment: what came back from funds and shares. The Investments page reads these few rows to say what a holdings statement cannot know. */
    @Query("$TXN_ROW WHERE t.excluded = 0 AND t.amountMinor > 0 AND c.name = 'Investment' ORDER BY t.postedAt DESC") fun investmentCredits(): Flow<List<TxnRow>>
    /** Card bills paid from a bank account, each with the card the ledger gave it to ([app.passbook.gmail.Ingest.PAID_INTO]). */
    @Query("SELECT txnId, origin AS card FROM RawRecord WHERE kind = '${app.passbook.gmail.Ingest.PAID_INTO}'") fun paidInto(): Flow<List<PaidInto>>

    /** The same rule as `TxnRow.needsAttention`: no category, kept for the owner to check, or no payee on anything but an own transfer. Home's count and the filtered list must agree. */
    @Query("SELECT COUNT(*) FROM Txn WHERE excluded = 0 AND (categoryId IS NULL OR categorySource = 'check' OR (payee IS NULL AND COALESCE(categorySource, '') NOT IN ('transfer', 'you', 'routine') AND categoryId != ${Seed.OWN_TRANSFER}))") fun attentionCount(): Flow<Int>
    @Query("SELECT MAX(postedAt) FROM Txn") fun latestTxnAt(): Flow<Long?>
    @Query("SELECT COUNT(*) FROM Account WHERE countInSpend = 1") fun countedAccounts(): Flow<Int>


    @Insert(onConflict = androidx.room.OnConflictStrategy.IGNORE) suspend fun insertEmails(items: List<Email>)
    @Query("SELECT id FROM Email") suspend fun emailIds(): List<String>
    /** The Gmail message a source record was read from: the same sender at the same moment. Null when the email is no longer stored. */
    @Query("SELECT id FROM Email WHERE sender = :sender AND receivedAt = :at LIMIT 1") suspend fun emailIdFor(sender: String, at: Long): String?
    @Query("SELECT COUNT(*) FROM Email") fun emailCount(): Flow<Int>
    @Query("SELECT MAX(receivedAt) FROM Email") fun latestEmailAt(): Flow<Long?>

    @Query("SELECT * FROM Email ORDER BY receivedAt") suspend fun allEmails(): List<Email>
    @Query("SELECT COUNT(*) FROM Email") suspend fun emailCountNow(): Int
    @Query("DELETE FROM Txn") suspend fun clearTxns()
    /** Which transaction each stored email became, read before the ledger is cleared so a rebuilt transaction can keep its id. */
    @Query("SELECT txnId, origin, receivedAt FROM RawRecord WHERE kind = 'email'") suspend fun emailTxnIds(): List<EmailTxnId>
    @Query("DELETE FROM RawRecord") suspend fun clearRecords()
    @Query("DELETE FROM Account") suspend fun clearAccounts()
    @Query("DELETE FROM Category") suspend fun clearCategories()
    @Query("DELETE FROM FundBuy") suspend fun clearFundBuys()
    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE) suspend fun insertFundBuys(items: List<FundBuy>)
    @Query("SELECT * FROM FundBuy ORDER BY at DESC") fun fundBuys(): Flow<List<FundBuy>>

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE) suspend fun upsertRule(rule: PayeeRule)
    @Query("SELECT * FROM PayeeRule ORDER BY `key`") suspend fun rules(): List<PayeeRule>
    @Query("SELECT * FROM PayeeRule WHERE `key` = :key") suspend fun rule(key: String): PayeeRule?
    @Query("SELECT id, categoryId, categorySource, payee FROM Txn") suspend fun txnChoices(): List<TxnChoice>
    @Query("UPDATE Txn SET categoryId = :categoryId, categorySource = :categorySource, payee = :payee WHERE id = :id")
    suspend fun setTxnChoice(id: Long, categoryId: Long?, categorySource: String?, payee: String?)
    /**
     * Rules never touch amounts or own transfers; they set the display name and category only. A transaction kept for the owner
     * to check (`check`) stays in the review queue under any rule but the owner's own: the doubt is about that one payment.
     * A refund matched to its payment (`refund`) is changed only by the owner's own rule: the money has said what it is. So is a row a
     * routine filed (`routine`, [Routines]): a routine outranks every automatic rule, and only the owner's own word outranks it.
     */
    @Query("""
        UPDATE Txn SET
          payee = (SELECT p.displayName FROM PayeeRule p WHERE p.key = (CASE WHEN Txn.amountMinor < 0 THEN 'out|' ELSE 'in|' END) || lower(Txn.payeeRaw)),
          categoryId = (SELECT p.categoryId FROM PayeeRule p WHERE p.key = (CASE WHEN Txn.amountMinor < 0 THEN 'out|' ELSE 'in|' END) || lower(Txn.payeeRaw)),
          categorySource = (SELECT CASE WHEN Txn.categorySource = 'check' AND p.origin != 'you' THEN 'check' ELSE p.origin END FROM PayeeRule p WHERE p.key = (CASE WHEN Txn.amountMinor < 0 THEN 'out|' ELSE 'in|' END) || lower(Txn.payeeRaw))
        WHERE payeeRaw IS NOT NULL AND (categorySource IS NULL OR categorySource != 'transfer')
          AND EXISTS (SELECT 1 FROM PayeeRule p WHERE p.key = (CASE WHEN Txn.amountMinor < 0 THEN 'out|' ELSE 'in|' END) || lower(Txn.payeeRaw)
            AND (COALESCE(Txn.categorySource, '') NOT IN ('refund', 'routine') OR p.origin = 'you'))
    """)
    suspend fun applyRules()

    /**
     * A matched refund ([back]) is filed under the category its payment ([paid]) has, in the payment's cash-flow month, when that
     * category is spending; then spending totals take it off there ([Spending]). Otherwise it stays under [refundCategory] in its own
     * month, as before. Only a row still marked `refund` is touched: one the owner has filed is theirs.
     */
    @Query("""
        UPDATE Txn SET
          categoryId = CASE WHEN (SELECT c.kind FROM Txn p JOIN Category c ON c.id = p.categoryId WHERE p.id = :paid AND p.amountMinor < 0) = 'expense'
            THEN (SELECT p.categoryId FROM Txn p WHERE p.id = :paid) ELSE :refundCategory END,
          cashflowMonth = CASE WHEN (SELECT c.kind FROM Txn p JOIN Category c ON c.id = p.categoryId WHERE p.id = :paid AND p.amountMinor < 0) = 'expense'
            THEN (SELECT p.cashflowMonth FROM Txn p WHERE p.id = :paid) ELSE cashflowMonth END
        WHERE id = :back AND categorySource = 'refund' AND amountMinor > 0
    """)
    suspend fun settleRefund(back: Long, paid: Long, refundCategory: Long)

    /**
     * A decision made about one transaction rather than about its payee: a category, and a name where the bank gave none.
     * It is kept as a [PayeeRule] under [RuleKeys.txn] and put back after every rebuild. Run after [applyRules], so the single
     * decision wins over the payee's rule; it is the owner's own choice, so it also applies to transfers.
     */
    @Query("""
        UPDATE Txn SET
          categoryId = (SELECT p.categoryId FROM PayeeRule p WHERE p.key = 'txn|' || (SELECT a.name || '|' || a.masked FROM Account a WHERE a.id = Txn.accountId) || '|' || Txn.postedAt || '|' || Txn.amountMinor),
          payee = COALESCE((SELECT NULLIF(p.displayName, '') FROM PayeeRule p WHERE p.key = 'txn|' || (SELECT a.name || '|' || a.masked FROM Account a WHERE a.id = Txn.accountId) || '|' || Txn.postedAt || '|' || Txn.amountMinor), payee),
          categorySource = 'you'
        WHERE EXISTS (SELECT 1 FROM PayeeRule p WHERE p.key = 'txn|' || (SELECT a.name || '|' || a.masked FROM Account a WHERE a.id = Txn.accountId) || '|' || Txn.postedAt || '|' || Txn.amountMinor)
    """)
    suspend fun applyTxnChoices()

    /** The same, for decisions kept under [RuleKeys.txnId]. Run last: it is the most exact thing the owner has said. */
    @Query("""
        UPDATE Txn SET
          categoryId = (SELECT p.categoryId FROM PayeeRule p WHERE p.key = 'txnid|' || Txn.id),
          payee = COALESCE((SELECT NULLIF(p.displayName, '') FROM PayeeRule p WHERE p.key = 'txnid|' || Txn.id), payee),
          categorySource = 'you'
        WHERE EXISTS (SELECT 1 FROM PayeeRule p WHERE p.key = 'txnid|' || Txn.id)
    """)
    suspend fun applyTxnIdChoices()

    @Query("DELETE FROM PayeeRule WHERE `key` = :key") suspend fun deleteRule(key: String)

    /** A row filed under a category the table does not hold is left with none, to be filed again: no row ever points at a missing category. */
    @Query("UPDATE Txn SET categoryId = NULL, categorySource = NULL WHERE categoryId IS NOT NULL AND categoryId NOT IN (SELECT id FROM Category)")
    suspend fun dropMissingCategories(): Int
    /** Any stored row, counted or not, filed under a category the table does not hold. Never true after a rebuild or a category change. */
    @Query("SELECT EXISTS (SELECT 1 FROM Txn WHERE categoryId IS NOT NULL AND categoryId NOT IN (SELECT id FROM Category))") suspend fun anyMissingCategory(): Boolean

    // ---- the owner's own categories ([Categories]) ----
    @Query("DELETE FROM Category WHERE id >= ${CategoryBook.FIRST_ID}") suspend fun clearOwnCategories()
    @Query("SELECT * FROM Category ORDER BY id") suspend fun categoriesNow(): List<Category>
    /** Everything the owner said about [from] now says [to]: payee rules, one-off choices and the judge's stored answers. */
    @Query("UPDATE PayeeRule SET categoryId = :to WHERE categoryId = :from") suspend fun moveRules(from: Long, to: Long)
    /** Rows filed under [from], whatever filed them (a rule, a one-off, a routine, a refund following its payment), now under [to]. */
    @Query("UPDATE Txn SET categoryId = :to WHERE categoryId = :from") suspend fun moveTxns(from: Long, to: Long)
    @Query("UPDATE ManualTxn SET categoryId = :to WHERE categoryId = :from") suspend fun moveManual(from: Long, to: Long)

    /** The owner's choice to count a row the ledger found not in the statement ([RuleKeys.countAnyway]), laid back after every rebuild. */
    @Query("UPDATE Txn SET excluded = 0 WHERE excluded = 1 AND EXISTS (SELECT 1 FROM PayeeRule p WHERE p.`key` = 'txnid|' || Txn.id || '|count')")
    suspend fun applyCountChoices()

    /** Takes one row back out of the figures, where the ledger itself had found it not in the statement (its note says so). */
    @Query("UPDATE Txn SET excluded = 1 WHERE id = :id AND COALESCE(instr(note, '${NotCounted.MARK}'), 0) > 0")
    suspend fun leaveUncounted(id: Long)

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE) suspend fun insertReadings(items: List<EmailReading>)
    @Query("SELECT * FROM EmailReading") suspend fun allReadings(): List<EmailReading>
    @Query("DELETE FROM EmailReading") suspend fun clearReadings()
    @Query("SELECT readBy, kind, COUNT(*) AS n FROM EmailReading GROUP BY readBy, kind") fun readerCounts(): Flow<List<ReaderCount>>
    /** Cloud or on-device readings that differ from the exact rules. A rules reading marked false only records that the cloud's answer was unusable. */
    @Query("SELECT COUNT(*) FROM EmailReading WHERE agreesWithRules = 0 AND readBy != 'rules'") fun disagreements(): Flow<Int>
    @Query("SELECT COUNT(*) FROM Email WHERE id NOT IN (SELECT emailId FROM EmailReading)") fun unreadCount(): Flow<Int>

    @Insert suspend fun insertAccounts(items: List<Account>)
    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE) suspend fun insertCategories(items: List<Category>)
    @Insert suspend fun insertTxn(item: Txn): Long
    @Insert suspend fun insertRecords(items: List<RawRecord>)
}

@Database(entities = [Account::class, Category::class, Txn::class, RawRecord::class, Email::class, FundBuy::class, PayeeRule::class, EmailReading::class, app.passbook.bills.Bill::class, app.passbook.prices.FundPrice::class, ManualTxn::class, Document::class, NetWorthDay::class], version = PassbookDb.VERSION, exportSchema = true)
abstract class PassbookDb : RoomDatabase() {
    abstract fun dao(): PassbookDao
    abstract fun homeDao(): HomeDao
    abstract fun priceDao(): app.passbook.prices.PriceDao
    abstract fun sourcesDao(): SourcesDao
    abstract fun billsDao(): app.passbook.bills.BillsDao
    abstract fun manualDao(): ManualDao
    abstract fun documentDao(): DocumentDao
    abstract fun netWorthDao(): NetWorthDao

    companion object {
        /**
         * The schema version. Its exact shape is recorded in `app/schemas/app.passbook.data.PassbookDb/<version>.json`.
         * To change the schema: raise this by one, add the step to [MIGRATIONS], and build (which writes the new JSON).
         * `SchemaGuardTest` fails until all three are done, because a missing step would stop the app from opening.
         */
        const val VERSION = 10
        /** The first version whose data is carried forward. Anything older was a development build and is rebuilt from the emails. */
        const val FIRST_KEPT = 6
        /** One step per version after [FIRST_KEPT], each `Migration(n, n + 1)`. Rules, bills and stored emails survive only through these. */
        val MIGRATIONS: Array<androidx.room.migration.Migration> = arrayOf(
            // 7: transactions typed in by the owner. A new table; nothing existing is touched.
            object : androidx.room.migration.Migration(6, 7) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE IF NOT EXISTS `ManualTxn` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `accountName` TEXT NOT NULL, `accountKind` TEXT NOT NULL, `masked` TEXT NOT NULL, `postedAt` INTEGER NOT NULL, `amountMinor` INTEGER NOT NULL, `payee` TEXT NOT NULL, `categoryId` INTEGER, `note` TEXT, `createdAt` INTEGER NOT NULL)")
                }
            },
            // 8: documents the owner adds (payslips, statements, receipts). A new table and its index; nothing existing is touched.
            object : androidx.room.migration.Migration(7, 8) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE IF NOT EXISTS `Document` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `kind` TEXT NOT NULL, `mime` TEXT NOT NULL, `fileName` TEXT NOT NULL, `sizeBytes` INTEGER NOT NULL, `addedAt` INTEGER NOT NULL, `forMonth` TEXT, `txnKey` TEXT, `note` TEXT)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_Document_txnKey` ON `Document` (`txnKey`)")
                }
            },
            // 9: net worth, one line a day, for the net worth page's change and trend. A new table; nothing existing is touched.
            object : androidx.room.migration.Migration(8, 9) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE IF NOT EXISTS `NetWorthDay` (`day` TEXT NOT NULL, `bankMinor` INTEGER NOT NULL, `fundsMinor` INTEGER NOT NULL, `sharesMinor` INTEGER NOT NULL, `heldOnCardsMinor` INTEGER NOT NULL, `owedMinor` INTEGER NOT NULL, `takenAt` INTEGER NOT NULL, PRIMARY KEY(`day`))")
                }
            },
            // 10: a day's net worth also records the provident fund balance in it.
            object : androidx.room.migration.Migration(9, 10) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { db.execSQL("ALTER TABLE NetWorthDay ADD COLUMN `epfMinor` INTEGER NOT NULL DEFAULT 0") }
            },
        )

        /**
         * The built-in categories are in every ledger from the moment it is opened. They used to be written only by the first
         * rebuild after a sync, so a ledger kept by hand, with no Gmail, had none: a typed-in payment's category had no name
         * ("Add category"), and no kind, which the spending rule reads as spending, so an own transfer was counted as spent.
         * A row already there is left as it is.
         */
        private object BuiltIn : Callback() {
            override fun onOpen(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                Seed.categories.forEach { db.execSQL("INSERT OR IGNORE INTO Category (id, name, kind) VALUES (?, ?, ?)", arrayOf<Any>(it.id, it.name, it.kind)) }
            }
        }

        fun open(context: Context, name: String = "passbook.db"): PassbookDb {
            app.passbook.backup.DbFiles.keepCopyBeforeUpgrade(context.getDatabasePath(name), VERSION, java.io.File(context.filesDir, "backups/before-upgrade"))
            return Room.databaseBuilder(context, PassbookDb::class.java, name)
                .addMigrations(*MIGRATIONS)
                .fallbackToDestructiveMigrationFrom(true, *(1 until FIRST_KEPT).toList().toIntArray())
                .addCallback(BuiltIn)
                .build()
        }
    }
}
