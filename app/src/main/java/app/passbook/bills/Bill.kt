package app.passbook.bills

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * A recurring payment the owner has confirmed (active) or dismissed (ignored).
 *
 * Transactions are wiped and rebuilt on every sync, so a bill never points at a Txn id.
 * It is linked to its payments by [payeeKey] plus amount and date matching (see [BillStates]).
 * An ignored row is what keeps a dismissed suggestion from coming back.
 */
@Entity(indices = [Index("payeeKey")])
data class Bill(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,                 // display name, as the payee was shown when the bill was added
    val payeeKey: String,             // BillTxn.payeeKey: the payee text, lowercased, spaces collapsed
    val expectedAmountMinor: Long,    // positive paise
    val cadence: String,              // weekly | monthly | quarterly | yearly
    val anchorEpochDay: Long,         // one known due date (LocalDate.toEpochDay); later due dates step from it
    val status: String,               // active | ignored
    val createdFrom: String,          // suggested | manual
    val createdAt: Long,
    val lastPaidAt: Long? = null,     // remembered from the last matching payment seen, survives a ledger rebuild
) {
    companion object {
        const val ACTIVE = "active"
        const val IGNORED = "ignored"
        const val SUGGESTED = "suggested"
        const val MANUAL = "manual"
    }
}

/** One outgoing payment, as much of it as bills need. Amounts here are negative, as in Txn. */
data class BillTxn(
    val id: Long,
    val postedAt: Long,
    val amountMinor: Long,
    val payee: String?,
    val payeeRaw: String?,
    val categoryName: String?,
    val categoryKind: String?,
    val categorySource: String?,
    val mode: String,
    val accountName: String,
    val masked: String,
) {
    /** Positive paise. */
    val paidMinor: Long get() = -amountMinor
    val payeeKey: String? get() = keyOf(payeeRaw ?: payee)
    val isOwnTransfer: Boolean get() = categorySource == "transfer" || categoryName == "Own transfer"
    /** Money sent to a person rather than a business, as far as the category says. */
    val isPerson: Boolean get() = categoryName == "Family and friends" || categoryName == "People"

    companion object {
        fun keyOf(text: String?): String? = text?.trim()?.lowercase()?.replace(Regex("\\s+"), " ")?.ifEmpty { null }
    }
}

@Dao
interface BillsDao {
    @Query("SELECT * FROM Bill ORDER BY id") fun bills(): Flow<List<Bill>>
    @Query("SELECT * FROM Bill WHERE id = :id") fun bill(id: Long): Flow<Bill?>
    @Insert suspend fun insert(bill: Bill): Long

    @Query("UPDATE Bill SET status = :status WHERE id = :id") suspend fun setStatus(id: Long, status: String)
    @Query("UPDATE Bill SET expectedAmountMinor = :amountMinor WHERE id = :id") suspend fun setExpectedAmount(id: Long, amountMinor: Long)
    @Query("UPDATE Bill SET anchorEpochDay = :epochDay WHERE id = :id") suspend fun setAnchor(id: Long, epochDay: Long)
    @Query("UPDATE Bill SET lastPaidAt = :at WHERE id = :id") suspend fun setLastPaidAt(id: Long, at: Long)

    /** Every outgoing payment that is not excluded, oldest first. Read-only over the ledger tables. */
    @Query("""
        SELECT t.id, t.postedAt, t.amountMinor, t.payee, t.payeeRaw, c.name AS categoryName, c.kind AS categoryKind,
               t.categorySource, t.mode, a.name AS accountName, a.masked
        FROM Txn t JOIN Account a ON a.id = t.accountId LEFT JOIN Category c ON c.id = t.categoryId
        WHERE t.amountMinor < 0 AND t.excluded = 0
        ORDER BY t.postedAt
    """)
    fun outgoing(): Flow<List<BillTxn>>
}
