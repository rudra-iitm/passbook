package app.passbook.ask

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.passbook.data.Account
import app.passbook.data.MoneyTime
import app.passbook.data.PassbookDb
import app.passbook.data.Seed
import app.passbook.data.Spending
import app.passbook.data.Txn
import app.passbook.data.TxnRow
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.Assert.assertEquals
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

/**
 * A small invented ledger written row by row into a real (in-memory) database, so a screen-equality test says exactly what is in it and
 * then reads it back the way the screens do: through the DAOs. Every time is Indian ([MoneyTime.zone]), whatever zone the test runs in.
 * A row's cash-flow month is the month it was posted in, as the ledger build files it; a matched refund is moved to its payment's
 * category and month by the build's own update ([app.passbook.data.PassbookDao.settleRefund]). Every name and amount put here is invented.
 */
internal class ScreenBook {
    val db: PassbookDb = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PassbookDb::class.java).allowMainThreadQueries().build()
    val dao get() = db.dao()
    val home get() = db.homeDao()
    fun close() = db.close()

    /** The built-in categories and these accounts: what every ledger starts from. */
    suspend fun open(vararg accounts: Account) { dao.insertCategories(Seed.categories); dao.insertAccounts(accounts.toList()) }

    fun at(day: LocalDate, time: LocalTime = LocalTime.NOON): Long = day.atTime(time).atZone(MoneyTime.zone).toInstant().toEpochMilli()

    /** One row on the account [account]; [minor] is signed as the ledger keeps it (money out is negative). Returns its id. */
    suspend fun add(account: Long, day: LocalDate, minor: Long, payee: String?, category: Long?, time: LocalTime = LocalTime.NOON, source: String? = null, mode: String = "UPI"): Long =
        dao.insertTxn(Txn(accountId = account, postedAt = at(day, time), amountMinor = minor, payee = payee, categoryId = category, mode = mode, reference = null, inStatement = false,
            cashflowMonth = YearMonth.from(day).toString(), payeeRaw = payee, categorySource = source))

    /** Money back matched to the payment [paid]: marked as the ledger build marks it, then filed by the build's own update. */
    suspend fun refund(account: Long, day: LocalDate, minor: Long, payee: String, paid: Long, time: LocalTime = LocalTime.NOON): Long =
        add(account, day, minor, payee, Seed.REFUND, time, Spending.REFUND_SOURCE).also { dao.settleRefund(it, paid, Seed.REFUND) }

    /** Marks rows "Not counted": how a screen is told to leave a payment out of every figure. */
    fun notCounted(vararg ids: Long) = ids.forEach { db.openHelper.writableDatabase.execSQL("UPDATE Txn SET excluded = 1 WHERE id = $it") }

    /** Every row kept, counted or not: what the Ask screen hands the ledger and what the Transactions list draws. */
    suspend fun rows(): List<TxnRow> = dao.everyTxn().first()
    suspend fun accounts(): List<Account> = dao.accounts().first()
}

/** The day a row was posted, in Indian time: the day the Transactions list files it under. */
internal fun TxnRow.day(): LocalDate = Instant.ofEpochMilli(postedAt).atZone(MoneyTime.zone).toLocalDate()

internal val Outcome.answered: Answer get() = (this as Outcome.Answered).answer
/** An answer's figure, in paise. */
internal val Outcome.paise: Long get() = (answered.figure as Figure.Money).minor

/** A full-context tool call, as Gemini would make it; the result must be a figure, not a question back. */
internal fun tool(l: Ledger, name: String, args: JSONObject = JSONObject()): JSONObject =
    AgentTools.run(name, args, l, Rules.Known.of(l), AgentTools.State()).json.also { assertEquals(it.toString(), true, it.optBoolean("ok")) }
/** Rupees in a tool result or the context pack, as paise. */
internal fun paiseOf(v: Any): Long = BigDecimal(v.toString()).movePointRight(2).toLong()
internal fun figureOf(j: JSONObject): Long = paiseOf(j.getJSONObject("figure").get("rupees"))
