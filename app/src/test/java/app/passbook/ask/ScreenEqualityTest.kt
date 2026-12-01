package app.passbook.ask

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.passbook.data.CashFlow
import app.passbook.data.FakeData
import app.passbook.data.PassbookDb
import app.passbook.prices.Valuation
import app.passbook.ui.InvestedValue
import app.passbook.ui.NetWorth
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.YearMonth

/**
 * An answer is the figure the screens show for the same thing. The sample ledger is built in a real (in-memory) database, and each
 * answer is checked against the very query Home, the breakdown, the cash-flow page and the review count run.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ScreenEqualityTest {
    private lateinit var db: PassbookDb
    private val today = LocalDate.of(2026, 12, 15)

    @Before fun open() { db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PassbookDb::class.java).allowMainThreadQueries().build() }
    @After fun close() { db.close() }

    private suspend fun ledger(netWorth: NetWorth? = null) = Ledger(db.dao().everyTxn().first(), db.dao().accounts().first(), today, netWorth = netWorth)
    private fun money(o: Outcome) = ((o as Outcome.Answered).answer.figure as Figure.Money).minor

    @Test fun everyFigureEqualsTheScreens() = runBlocking {
        FakeData.seedIfEmpty(db.dao(), today)
        val l = ledger()
        for (m in listOf(YearMonth.of(2026, 12), YearMonth.of(2026, 11), YearMonth.of(2026, 10))) {
            val months = listOf(m.toString())
            val p = Period.Month(m)
            // Home's spending figure.
            assertEquals("spending $m", db.homeDao().spend(months).first(), money(Executor.run(AskQuery(Intent.Total, Measure.Spending, p), l)))
            // The breakdown: each category's total, and the top categories in the same order.
            val breakdown = db.homeDao().breakdown(months).first()
            assertTrue(breakdown.isNotEmpty())
            for (c in breakdown) {
                val name = c.name ?: "Uncategorised"
                assertEquals("$name $m", c.totalMinor, money(Executor.run(AskQuery(Intent.Total, Measure.Spending, p, filters = Filters(categories = listOf(name))), l)))
            }
            val top = (Executor.run(AskQuery(Intent.Top, Measure.Spending, p, by = GroupBy.Category, n = 50), l) as Outcome.Answered).answer
            assertEquals(breakdown.map { (it.name ?: "Uncategorised") to it.totalMinor }, top.items.map { it.label to it.minor })
            // The cash-flow page's money in and net.
            val flow = CashFlow.of(db.homeDao().flowRows(months).first())
            assertEquals("in $m", flow.inMinor, money(Executor.run(AskQuery(Intent.Total, Measure.Income, p), l)))
            assertEquals("net $m", flow.netMinor, money(Executor.run(AskQuery(Intent.Total, Measure.Net, p), l)))
            // Home's "Invested".
            assertEquals("invested $m", db.homeDao().invested(months).first(), money(Executor.run(AskQuery(Intent.Total, Measure.Invested, p), l)))
        }
        // The same months asked as named periods give the same figures.
        assertEquals(db.homeDao().spend(listOf("2026-12")).first(), money(Executor.run(AskQuery(Intent.Total, Measure.Spending, Period.Named(NamedPeriod.ThisMonth)), l)))
        assertEquals(db.homeDao().spend(listOf("2026-11")).first(), money(Executor.run(AskQuery(Intent.Total, Measure.Spending, Period.Named(NamedPeriod.LastMonth)), l)))
        // The review count on Home.
        val review = (Executor.run(AskQuery(Intent.Review), l) as Outcome.Answered).answer.figure as Figure.Count
        assertEquals(db.dao().attentionCount().first(), review.n)
    }

    @Test fun netWorthIsNetWorthsOwnTotal() = runBlocking {
        FakeData.seedIfEmpty(db.dao(), today)
        val accounts = db.dao().accounts().first()
        val invested = InvestedValue.of(Valuation.portfolio(db.dao().fundBuys().first(), db.priceDao().prices().first(), today))
        val n = NetWorth.of(accounts, invested, "purchases read from email", emptyList())
        assertEquals(n.totalMinor, money(Executor.run(AskQuery(Intent.Balance, balance = BalanceOf.NetWorth), ledger(n))))
        assertEquals(NetWorth.owedMinor(accounts), money(Executor.run(AskQuery(Intent.Balance, balance = BalanceOf.CardOwed), ledger(n))))
        assertEquals(n.bankMinor, money(Executor.run(AskQuery(Intent.Balance, balance = BalanceOf.All), ledger(n))))
    }
}
