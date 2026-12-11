package app.passbook.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * Net worth on one day, by what it was made of: the figures as the net worth page showed them the last time that day's worth
 * was worked out. One line a day is what gives the page a change since yesterday and a line over time; nothing else in the
 * ledger remembers what investments or card debt came to on a past day. Rebuilding the ledger from email does not touch it.
 * Amounts are paise, each already rounded to the rupee as shown, and [owedMinor] is positive while money is owed.
 */
@Entity
data class NetWorthDay(
    @PrimaryKey val day: String,         // yyyy-MM-dd, Indian time
    val bankMinor: Long,
    val fundsMinor: Long,                // mutual funds
    val sharesMinor: Long,               // shares and ETFs
    val heldOnCardsMinor: Long,          // what cards in credit hold for the owner
    val owedMinor: Long,                 // card debt
    val takenAt: Long,
    @androidx.room.ColumnInfo(defaultValue = "0") val epfMinor: Long = 0,   // provident fund balances read from EPF passbooks
) {
    val assetsMinor: Long get() = bankMinor + fundsMinor + sharesMinor + epfMinor + heldOnCardsMinor
    val netMinor: Long get() = assetsMinor - owedMinor
}

@Dao
interface NetWorthDao {
    @Query("SELECT * FROM NetWorthDay ORDER BY day") fun days(): Flow<List<NetWorthDay>>
    @Query("SELECT * FROM NetWorthDay ORDER BY day") suspend fun daysNow(): List<NetWorthDay>
    /** The day's line, replacing an earlier reading of the same day. */
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(day: NetWorthDay)
}
