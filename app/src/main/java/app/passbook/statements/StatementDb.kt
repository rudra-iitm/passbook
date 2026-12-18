package app.passbook.statements

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/**
 * One statement PDF that arrived by email, and how far the app has got with it.
 * Statements live in their own database file, so adding them never touches the stored emails or the decisions made about payees.
 */
@Entity
data class StatementDoc(
    @PrimaryKey val id: String,          // "<gmail message id>:<attachment number>"
    val emailId: String,
    val sender: String,                  // address, lower case; also the key the PDF password is saved under
    val subject: String,
    val filename: String,
    val receivedAt: Long,
    val passwordHint: String?,           // what the email itself says about the password
    val status: String,                  // locked | wrong_password | text | read | failed
    val pages: Int = 0,
    val text: String? = null,            // extracted text, pages separated by a form feed
    val institution: String? = null,
    val accountKind: String? = null,     // bank | card
    val last4: String? = null,
    val periodFrom: String? = null,      // yyyy-MM-dd
    val periodTo: String? = null,
    val openingMinor: Long? = null,      // signed like the ledger: money owed on a card is negative
    val closingMinor: Long? = null,
    val rows: Int = 0,
    val dropped: Int = 0,                // rows the reader returned that failed the check against the text
    val balanced: Boolean? = null,       // opening + rows = closing; null when the statement gives no totals to check
    val note: String? = null,
    val matched: Int = 0,                // rows that confirmed an alert already in the ledger
    val added: Int = 0,                  // rows that became transactions because no alert had announced them
) {
    companion object {
        const val LOCKED = "locked"; const val WRONG = "wrong_password"; const val TEXT = "text"; const val READ = "read"; const val FAILED = "failed"
    }
}

/** One transaction line of a statement, checked against the statement's own text. */
@Entity
data class StatementRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val docId: String,
    val idx: Int,
    val day: String,                     // yyyy-MM-dd
    val amountMinor: Long,               // signed: negative = money out (for a card: a purchase)
    val description: String,
    val payee: String?,
    val category: String?,
    val mode: String?,
    val reference: String?,
    val balanceMinor: Long?,             // running balance after this row, when the statement prints one
    val chained: Boolean,                // true when the direction was proved by the running balance
)

/** One line of a holdings statement: what is held, how much, and what the statement valued it at. */
@Entity(primaryKeys = ["docId", "idx"])
data class Holding(
    val docId: String,
    val idx: Int,
    val isin: String,
    val name: String,
    val quantity: String,                // decimal text as printed
    val rate: String,                    // rupees per unit on the statement date, as printed
    val valueMinor: Long,                // the statement's own value for this line
    val navText: String? = null,         // latest AMFI NAV for this ISIN, when it is a mutual fund AMFI lists
    val navDate: String? = null,         // yyyy-MM-dd
    val navSource: String? = null,       // amfi | bse: where navText came from ([app.passbook.prices.Quote]); null on a price stored before sources were recorded
)

/** Where a holding's price came from, or null when it has none. Before BSE's closing prices were read, AMFI was the only source there was. */
val Holding.source: String? get() = if (navText == null) null else navSource ?: app.passbook.prices.Quote.AMFI

/**
 * Which holdings statement is the one shown: the newest by the day it is for, except that a CAS, which lists every broker's
 * holdings, counts as forty days newer than it is. One broker's own statement for the following month arrives days before that
 * month's CAS and would otherwise hide everything held elsewhere until the CAS came; a CAS months out of date still gives way.
 */
private const val NEWEST_HOLDINGS = "(CASE WHEN d.institution LIKE '%CAS' THEN date(d.periodTo, '+40 days') ELSE d.periodTo END) DESC, d.receivedAt DESC"
private const val NEWEST_HOLDINGS_DOC = "(CASE WHEN institution LIKE '%CAS' THEN date(periodTo, '+40 days') ELSE periodTo END) DESC, receivedAt DESC"

@Dao
interface StatementDao {
    /** Holdings of the newest holdings statement that has been read. */
    @Query("SELECT h.* FROM Holding h WHERE h.docId = (SELECT d.id FROM StatementDoc d WHERE d.accountKind = 'holdings' AND d.status = 'read' AND d.rows > 0 ORDER BY $NEWEST_HOLDINGS LIMIT 1) ORDER BY h.valueMinor DESC")
    fun latestHoldings(): Flow<List<Holding>>
    @Query("SELECT h.* FROM Holding h WHERE h.docId = (SELECT d.id FROM StatementDoc d WHERE d.accountKind = 'holdings' AND d.status = 'read' AND d.rows > 0 ORDER BY $NEWEST_HOLDINGS LIMIT 1)")
    suspend fun latestHoldingsNow(): List<Holding>
    @Query("SELECT * FROM StatementDoc WHERE accountKind = 'holdings' AND status = 'read' AND rows > 0 ORDER BY " + NEWEST_HOLDINGS_DOC + " LIMIT 1") fun latestHoldingsDoc(): Flow<StatementDoc?>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertHoldings(rows: List<Holding>)
    @Query("DELETE FROM Holding WHERE docId = :docId") suspend fun clearHoldings(docId: String)
    /** The latest price of [isin] and the day and source it is from, on every statement line that holds it. */
    @Query("UPDATE Holding SET navText = :price, navDate = :date, navSource = :source WHERE isin = :isin") suspend fun setPrice(isin: String, price: String, date: String, source: String)
    @Transaction
    suspend fun saveHoldings(doc: StatementDoc, rows: List<Holding>) { clearHoldings(doc.id); insertHoldings(rows); upsert(doc) }

    /** Every provident fund balance read from a passbook the owner added ([Epf.current] picks each member's newest). */
    @Query("SELECT * FROM EpfBalance") fun epf(): Flow<List<EpfBalance>>
    @Query("SELECT * FROM EpfBalance") suspend fun epfNow(): List<EpfBalance>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putEpf(row: EpfBalance)
    @Transaction
    suspend fun saveEpf(doc: StatementDoc, row: EpfBalance) { putEpf(row); upsert(doc) }

    @Query("SELECT * FROM StatementDoc ORDER BY receivedAt DESC") fun docs(): Flow<List<StatementDoc>>
    @Query("SELECT * FROM StatementDoc ORDER BY receivedAt DESC") suspend fun allDocs(): List<StatementDoc>
    @Query("SELECT emailId FROM StatementDoc") suspend fun emailIds(): List<String>
    @Query("SELECT * FROM StatementRow ORDER BY docId, idx") suspend fun allRows(): List<StatementRow>
    /** The statements that arrived at [at]: a transaction's statement record names its statement by arrival and file name. */
    @Query("SELECT * FROM StatementDoc WHERE receivedAt = :at") suspend fun docsAt(at: Long): List<StatementDoc>
    /** One row of a statement, by its place in the statement (counted from 0). */
    @Query("SELECT * FROM StatementRow WHERE docId = :docId AND idx = :idx LIMIT 1") suspend fun row(docId: String, idx: Int): StatementRow?
    @Query("SELECT * FROM StatementRow ORDER BY docId, idx") fun rows(): Flow<List<StatementRow>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(doc: StatementDoc)
    @Insert suspend fun insertRows(rows: List<StatementRow>)
    @Query("DELETE FROM StatementRow WHERE docId = :docId") suspend fun clearRows(docId: String)
    @Query("UPDATE StatementDoc SET status = 'text', note = NULL WHERE status IN ('read', 'failed') AND text IS NOT NULL") suspend fun markAllForReading()

    @Query("UPDATE StatementDoc SET matched = :matched, added = :added WHERE id = :id") suspend fun setCounts(id: String, matched: Int, added: Int)

    @Transaction
    suspend fun saveReading(doc: StatementDoc, rows: List<StatementRow>) { clearRows(doc.id); insertRows(rows); upsert(doc) }
}

@Database(entities = [StatementDoc::class, StatementRow::class, Holding::class, EpfBalance::class], version = StatementDb.VERSION, exportSchema = true)
abstract class StatementDb : RoomDatabase() {
    abstract fun dao(): StatementDao
    companion object {
        /** See [app.passbook.data.PassbookDb.VERSION]: the same three steps apply here, with the JSON under `app/schemas/app.passbook.statements.StatementDb/`. */
        const val VERSION = 7
        const val FIRST_KEPT = 5
        val MIGRATIONS: Array<androidx.room.migration.Migration> = arrayOf(
            // 5 -> 6: a holding's price records where it came from (AMFI's NAV or BSE's closing price).
            object : androidx.room.migration.Migration(5, 6) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { db.execSQL("ALTER TABLE Holding ADD COLUMN navSource TEXT") }
            },
            // 6 -> 7: provident fund balances read from EPF passbooks. A new table; nothing existing is touched.
            object : androidx.room.migration.Migration(6, 7) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE IF NOT EXISTS `EpfBalance` (`docId` TEXT NOT NULL, `member` TEXT NOT NULL, `establishment` TEXT NOT NULL, `asOn` TEXT, `employeeMinor` INTEGER NOT NULL, `employerMinor` INTEGER NOT NULL, `pensionMinor` INTEGER, PRIMARY KEY(`docId`))")
                }
            },
        )

        fun open(context: Context, name: String = "statements.db"): StatementDb {
            app.passbook.backup.DbFiles.keepCopyBeforeUpgrade(context.getDatabasePath(name), VERSION, java.io.File(context.filesDir, "backups/before-upgrade"))
            return Room.databaseBuilder(context, StatementDb::class.java, name)
                .addMigrations(*MIGRATIONS)
                .fallbackToDestructiveMigrationFrom(true, *(1 until FIRST_KEPT).toList().toIntArray())
                .build()
        }
    }
}
