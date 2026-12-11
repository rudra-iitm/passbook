package app.passbook.data

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** One sender, with what its emails were read as. [unread] emails have not been through a reader yet. */
data class SenderSummary(
    val sender: String, val senderName: String, val total: Int,
    val txns: Int, val balances: Int, val funds: Int, val unread: Int, val latest: Long,
    /** Emails that looked like an alert when they were fetched and that a reader then made nothing of: the real misses. */
    val missed: Int = 0,
)

/** One stored email with the reading made of it, if any. The read* fields are null until a reader has gone through it. */
data class EmailWithReading(
    @Embedded val email: Email,
    val readBy: String?,              // cloud | device | rules
    val readKind: String?,            // txn | balance | fund | none
    val readAmountMinor: Long?,       // signed for txn
    val readLast4: String?,
    val readPayee: String?,
    val readScheme: String?,
    val readAgrees: Boolean?,         // false when the reading differs from the exact rules
)

/** Queries for the Sources screens: emails joined with what the readers made of them. */
@Dao
interface SourcesDao {
    @Query("""
        SELECT e.sender AS sender, MAX(e.senderName) AS senderName, COUNT(*) AS total,
               SUM(CASE WHEN r.kind = 'txn' THEN 1 ELSE 0 END) AS txns,
               SUM(CASE WHEN r.kind = 'balance' THEN 1 ELSE 0 END) AS balances,
               SUM(CASE WHEN r.kind = 'fund' THEN 1 ELSE 0 END) AS funds,
               SUM(CASE WHEN r.emailId IS NULL THEN 1 ELSE 0 END) AS unread,
               MAX(e.receivedAt) AS latest,
               SUM(CASE WHEN e.kind = 'candidate' AND r.kind = 'none' THEN 1 ELSE 0 END) AS missed
        FROM Email e LEFT JOIN EmailReading r ON r.emailId = e.id
        GROUP BY e.sender ORDER BY total DESC, e.sender
    """)
    fun senderSummaries(): Flow<List<SenderSummary>>

    @Query("""
        SELECT e.*, r.readBy AS readBy, r.kind AS readKind, r.amountMinor AS readAmountMinor, r.last4 AS readLast4,
               r.payee AS readPayee, r.scheme AS readScheme, r.agreesWithRules AS readAgrees
        FROM Email e LEFT JOIN EmailReading r ON r.emailId = e.id
        WHERE e.sender = :sender ORDER BY e.receivedAt DESC LIMIT 200
    """)
    fun emailsWithReadings(sender: String): Flow<List<EmailWithReading>>
}
