package app.passbook.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * A transaction the owner typed in: cash, or anything no email or statement reports.
 * The ledger (Txn) is thrown away and rebuilt on every sync, so these live in a table of their own and are laid over the
 * ledger after each rebuild by [Manual.apply].
 */
@Entity
data class ManualTxn(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val accountName: String,     // "Cash", or the name of an account the app already knows
    val accountKind: String,     // cash | bank | card
    val masked: String,          // empty for cash
    val postedAt: Long,
    val amountMinor: Long,       // signed like the ledger: negative = outgoing
    val payee: String,
    val categoryId: Long?,       // null = decide later; it then waits in the review queue
    val note: String?,
    val createdAt: Long,
)

@Dao
interface ManualDao {
    @Insert suspend fun insert(item: ManualTxn): Long
    @Update suspend fun update(item: ManualTxn)
    @Query("DELETE FROM ManualTxn WHERE id = :id") suspend fun delete(id: Long)
    @Query("SELECT * FROM ManualTxn WHERE id = :id") suspend fun get(id: Long): ManualTxn?
    @Query("SELECT * FROM ManualTxn ORDER BY postedAt, id") suspend fun all(): List<ManualTxn>

    @Query("DELETE FROM RawRecord WHERE txnId >= :base") suspend fun clearLedgerRecords(base: Long)
    @Query("DELETE FROM Txn WHERE id >= :base") suspend fun clearLedgerRows(base: Long)
    @Query("SELECT * FROM Account ORDER BY id") suspend fun accountsNow(): List<Account>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putAccount(account: Account)
    @Query("DELETE FROM Account WHERE id = :id AND NOT EXISTS (SELECT 1 FROM Txn WHERE accountId = :id)") suspend fun dropAccountIfEmpty(id: Long)
}

object Manual {
    /** Ledger ids from here up belong to typed-in transactions: `BASE + ManualTxn.id`, so an entry keeps its id across rebuilds. */
    const val BASE = 1_000_000L
    /** The account cash entries sit under. It has no balance, is not a bank account, and exists only while it has entries. */
    const val CASH_ID = 900_000L
    const val CASH = "Cash"
    const val KIND_CASH = "cash"
    private val IST: ZoneId = ZoneId.of("Asia/Kolkata")
    private val monthKey = DateTimeFormatter.ofPattern("yyyy-MM")
    private val day = DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.ENGLISH)

    fun isManual(txnId: Long): Boolean = txnId >= BASE
    fun manualId(txnId: Long): Long = txnId - BASE

    /** The ledger row a typed-in entry becomes. The month is the Indian calendar month, as for every other row. */
    internal fun toTxn(m: ManualTxn, accountId: Long): Txn = Txn(
        id = BASE + m.id, accountId = accountId, postedAt = m.postedAt, amountMinor = m.amountMinor, payee = m.payee,
        // With a category chosen in the form, the entry is the owner's own word and no payee rule may change it.
        // Without one, it carries the payee so an existing rule can file it.
        payeeRaw = if (m.categoryId == null) m.payee else null,
        categoryId = m.categoryId, categorySource = if (m.categoryId != null) "you" else null,
        mode = if (m.accountKind == KIND_CASH) "CASH" else "MANUAL", reference = null, inStatement = false,
        cashflowMonth = Instant.ofEpochMilli(m.postedAt).atZone(IST).format(monthKey), note = m.note,
    )

    /**
     * Lays the typed-in entries over the ledger: removes the ones there now and writes the current set.
     * Run inside a transaction, after every rebuild and after every add, edit or delete.
     */
    suspend fun apply(dao: PassbookDao, manual: ManualDao) {
        manual.clearLedgerRecords(BASE)
        manual.clearLedgerRows(BASE)
        val entries = manual.all()
        val accounts = manual.accountsNow().toMutableList()
        for (m in entries) {
            val account = accounts.firstOrNull { it.name == m.accountName && it.masked == m.masked }
                // Entered against a shorter or longer form of the number the account is now shown by.
                ?: accounts.filter { it.name == m.accountName && it.kind == m.accountKind && app.passbook.gmail.AccountMasks.same(it.masked, m.masked) }.singleOrNull()
                ?: Account(
                    // Cash has a fixed place. A bank or card the ledger no longer lists (its emails are gone) is put back so the entry is not lost.
                    id = if (m.accountKind == KIND_CASH) CASH_ID else (accounts.maxOfOrNull { it.id } ?: 0L).coerceAtLeast(CASH_ID) + 1,
                    name = m.accountName, kind = m.accountKind, masked = m.masked, balanceMinor = null, balanceAsOf = null, balanceSource = null, reconciledTo = null,
                ).also { manual.putAccount(it); accounts += it }
            val id = dao.insertTxn(toTxn(m, account.id))
            dao.insertRecords(listOf(RawRecord(txnId = id, kind = "manual", origin = "Entered by you", receivedAt = m.createdAt, locator = null,
                rawText = m.note?.takeIf { it.isNotBlank() } ?: "Added on ${Instant.ofEpochMilli(m.createdAt).atZone(IST).format(day)}")))
        }
        if (entries.none { it.accountKind == KIND_CASH }) manual.dropAccountIfEmpty(CASH_ID)
        dao.applyRules(); dao.applyTxnChoices(); dao.applyTxnIdChoices()
    }
}
