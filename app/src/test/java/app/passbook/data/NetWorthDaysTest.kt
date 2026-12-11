package app.passbook.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** One line of net worth a day in the ledger database. Amounts are invented. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class NetWorthDaysTest {
    private lateinit var db: PassbookDb
    @Before fun open() { db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PassbookDb::class.java).allowMainThreadQueries().build() }
    @After fun close() { db.close() }

    @Test fun aDayHasOneLineAndALaterReadingOfTheSameDayReplacesIt() = runBlocking {
        val dao = db.netWorthDao()
        dao.put(NetWorthDay("2026-12-10", 100, 20, 5, 0, 10, 1))
        dao.put(NetWorthDay("2026-12-11", 110, 20, 5, 0, 10, 2))
        dao.put(NetWorthDay("2026-12-11", 120, 25, 5, 1, 10, 3))
        assertEquals(listOf("2026-12-10" to 115L, "2026-12-11" to 141L), dao.days().first().map { it.day to it.netMinor })
    }

    @Test fun rebuildingTheLedgerLeavesTheRecordAlone() = runBlocking {
        db.netWorthDao().put(NetWorthDay("2026-12-10", 100, 20, 5, 0, 10, 1))
        val dao = db.dao()
        dao.clearRecords(); dao.clearTxns(); dao.clearAccounts(); dao.clearFundBuys()
        assertEquals(1, db.netWorthDao().daysNow().size)
    }
}
