package app.passbook.prices

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * The latest known price of one held scheme, and how the last check went.
 *
 * The price fields ([schemeCode], [sourceName], [navText], [navDate], [fetchedAt]) always describe the
 * last SUCCESSFUL fetch and are never cleared by a later failure. [lastAttemptAt] and [lastError] describe
 * the most recent attempt only, so the screen can say "Price from 12 Nov; last check failed".
 *
 * Currency: AMFI publishes NAVs in Indian rupees, so [navText] is rupees per unit.
 */
@Entity
data class FundPrice(
    @PrimaryKey val scheme: String,      // exactly FundBuy.scheme
    val schemeCode: String?,             // AMFI scheme code of the matched scheme
    val sourceName: String?,             // the matched scheme as AMFI names it, so the match can be checked by eye
    val navText: String?,                // decimal text as published, rupees per unit; null = no price stored
    val navDate: String?,                // yyyy-MM-dd, the date AMFI gives for this NAV
    val fetchedAt: Long?,                // when navText was last fetched successfully
    val status: String,                  // ok | unmatched | ambiguous
    val lastAttemptAt: Long?,
    val lastError: String?,              // null when the last attempt worked for this scheme
) {
    companion object {
        const val OK = "ok"
        const val UNMATCHED = "unmatched"
        const val AMBIGUOUS = "ambiguous"
    }
}

@Dao
interface PriceDao {
    @Query("SELECT * FROM FundPrice") fun prices(): Flow<List<FundPrice>>
    @Query("SELECT * FROM FundPrice") suspend fun pricesNow(): List<FundPrice>
    @Query("SELECT DISTINCT scheme FROM FundBuy") suspend fun heldSchemes(): List<String>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(items: List<FundPrice>)
}
