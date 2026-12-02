package app.passbook.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.passbook.gmail.Ingest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

/**
 * The owner's categories in a real (in-memory) ledger: a ledger with none comes out exactly as before; filing payments under a
 * subcategory never changes a parent's figure or the month's total; deleting one puts its payments back; and the ledger after each
 * change is the one a full rebuild makes. Every name and amount here is invented.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CategoriesLedgerTest {
    private lateinit var db: PassbookDb
    private val dao get() = db.dao()
    private val zone = ZoneId.of("Asia/Kolkata")
    private var n = 0
    private val months = listOf("2026-11")
    private val transport = 4L

    @Before fun open() { db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PassbookDb::class.java).allowMainThreadQueries().build() }
    @After fun close() { db.close() }

    private fun at(day: Int, h: Int) = LocalDate.of(2026, 11, day).atTime(h, 0).atZone(zone).toInstant().toEpochMilli()

    private suspend fun alert(day: Int, rupees: Long, payee: String, category: String?, hour: Int) {
        val e = Email("p${++n}", "alerts@axisbank.com", "Axis Bank", "Alert", at(day, hour), "Dear Customer, INR ${kotlin.math.abs(rupees)} was ${if (rupees < 0) "debited from" else "credited to"} your account.", false, "candidate", null, null)
        dao.insertEmails(listOf(e))
        dao.insertReadings(listOf(EmailReading(e.id, "cloud", "txn", "Axis Bank", "bank", "4821", rupees * 100, LocalDate.of(2026, 11, day).toString(), at(day, hour), payee, payee, "UPI", null, category, source = "INR ${kotlin.math.abs(rupees)} $payee")))
    }

    private suspend fun fixture() {
        alert(3, -180, "Auto ride", "Transport", 9); alert(5, -220, "Auto ride", "Transport", 18); alert(7, -200, "AUTO RIDE", "Transport", 9)
        alert(8, -640, "Metro card", "Transport", 10); alert(9, -900, "Corner Depot", "Groceries", 12); alert(10, -450, "Cafe Aroma", "Eating out", 13)
        // Money back from the auto driver for exactly the ride on the 7th: a refund matched to that payment.
        alert(9, 200, "AUTO RIDE", null, 20)
    }

    private data class Snapshot(val txns: List<Txn>, val categories: List<Category>)
    private suspend fun snapshot(): Snapshot {
        val sql = db.openHelper.readableDatabase
        val txns = ArrayList<Txn>()
        sql.query("SELECT id, accountId, postedAt, amountMinor, payee, categoryId, mode, reference, inStatement, cashflowMonth, excluded, note, payeeRaw, categorySource FROM Txn ORDER BY id").use { c ->
            while (c.moveToNext()) txns += Txn(c.getLong(0), c.getLong(1), c.getLong(2), c.getLong(3), c.getString(4), if (c.isNull(5)) null else c.getLong(5), c.getString(6), c.getString(7), c.getInt(8) == 1, c.getString(9), c.getInt(10) == 1, c.getString(11), c.getString(12), c.getString(13))
        }
        return Snapshot(txns, dao.categoriesNow())
    }
    private suspend fun lines(book: CategoryBook) = Categories.rollUp(db.homeDao().cells(months).first(), book)
    private suspend fun spend() = db.homeDao().spend(months).first()

    private val office = (CategoryBook().add("Office travel", transport, glyph = "Clock", hue = 2) as CategoryBook.Edit.Done)
    private val book = office.book

    @Test fun aLedgerWithNoOwnCategoriesComesOutExactlyAsBefore() = runBlocking {
        fixture()
        Ingest.rebuild(dao)
        val before = snapshot()
        assertEquals(Seed.categories, before.categories)
        // The same emails rebuilt with an empty book, and with a book whose categories nothing is filed under: the same rows and ids.
        Ingest.rebuild(dao, categories = CategoryBook())
        assertEquals(before, snapshot())
        Ingest.rebuild(dao, categories = book)
        val after = snapshot()
        assertEquals(before.txns, after.txns)
        assertEquals(Seed.categories + Category(office.id, "Office travel", "expense"), after.categories)
        // And the rolled-up figures are today's: per category, and in total.
        val sql = db.homeDao().breakdown(months).first().map { it.categoryId to it.totalMinor }
        assertEquals(sql.toSet(), lines(book).map { it.categoryId to it.totalMinor }.toSet())
        assertEquals(spend(), Categories.total(lines(book)))
    }

    @Test fun filingUnderASubcategoryKeepsTheParentAndTheTotalAndARebuildAgrees() = runBlocking {
        fixture()
        Ingest.rebuild(dao, categories = book)
        val total = spend()
        val transportBefore = lines(book).single { it.categoryId == transport }.totalMinor
        // The owner files every payment to the auto driver under Office travel (a payee rule, as the transaction page makes).
        val ride = dao.allTxns().first().first { it.payeeRaw == "Auto ride" && it.amountMinor < 0 }
        dao.decide(ride, office.id, applyToSimilar = true)
        Ingest.rebuild(dao, categories = book)   // a rebuild carries the choice to every spelling ("AUTO RIDE") and to the matched refund
        val rows = dao.allTxns().first()
        val filed = rows.filter { it.categoryId == office.id }
        assertEquals(4, filed.size)   // three rides and the refund of one
        assertTrue(filed.all { it.categoryName == "Office travel" })
        assertTrue(!dao.anyMissingCategory())
        // Transport, counted with Office travel inside it, is what it was; so is the month; and nothing is counted twice.
        val l = lines(book)
        assertEquals(transportBefore, l.single { it.categoryId == transport }.totalMinor)
        assertEquals(total, Categories.total(l))
        val split = l.single { it.categoryId == transport }.parts
        assertEquals(listOf(transport to 640_00L, office.id to (180_00L + 220_00L + 200_00L - 200_00L)), split.map { it.categoryId to it.totalMinor })
        assertEquals(total, Spending.ofRows(rows, book))
        // Today's per-category SQL counts Office travel as a category of its own; with no refund beyond a payment it agrees here.
        assertEquals(total, spend())
        // The page that lists Transport's payments with its subcategory's: every row once.
        val listed = db.homeDao().spendTxnsIn(months, listOf(transport, office.id)).first()
        assertEquals(listed.map { it.id }.toSet().size, listed.size)
        assertEquals(transportBefore, -listed.sumOf { it.amountMinor })
    }

    @Test fun deletingASubcategoryPutsItsPaymentsBackAsARebuildWould() = runBlocking {
        fixture()
        Ingest.rebuild(dao, categories = book)
        val asBuilt = lines(book)
        dao.decide(dao.allTxns().first().first { it.payeeRaw == "Auto ride" && it.amountMinor < 0 }, office.id)
        dao.decide(dao.allTxns().first().first { it.payee == "Metro card" }, office.id, applyToSimilar = false)
        Ingest.rebuild(dao, categories = book)
        val removal = book.removal(office.id, null)!!
        CategoryLedger.remove(dao, removal)
        val quick = snapshot()
        assertTrue(quick.txns.none { it.categoryId == office.id })
        assertTrue(dao.rules().none { it.categoryId == office.id })
        assertEquals(Seed.categories, quick.categories)
        assertEquals(asBuilt.map { it.categoryId to it.totalMinor }, lines(removal.book).map { it.categoryId to it.totalMinor })
        // A full rebuild from the emails comes to the very same ledger.
        Ingest.rebuild(dao, categories = removal.book)
        assertEquals(quick, snapshot())
    }

    @Test fun deletingATopLevelCategoryMovesItsPaymentsToTheChosenOne() = runBlocking {
        fixture()
        val home = (book.add("Home office", null, "expense") as CategoryBook.Edit.Done)
        val desk = (home.book.add("Desk", home.id) as CategoryBook.Edit.Done)
        Ingest.rebuild(dao, categories = desk.book)
        val total = spend()
        dao.decide(dao.allTxns().first().first { it.payee == "Corner Depot" }, home.id)
        dao.decide(dao.allTxns().first().first { it.payee == "Cafe Aroma" }, desk.id)
        Ingest.rebuild(dao, categories = desk.book)
        assertEquals(total, Categories.total(lines(desk.book)))
        assertEquals(1_350_00L, lines(desk.book).single { it.categoryId == home.id }.totalMinor)
        // Into Shopping: Desk goes with it, as a subcategory of Shopping.
        val removal = desk.book.removal(home.id, 5L)!!
        CategoryLedger.remove(dao, removal)
        val quick = snapshot()
        assertEquals(5L, removal.book.parentOf(desk.id))
        assertEquals(5L, quick.txns.single { it.payee == "Corner Depot" }.categoryId)
        assertEquals(desk.id, quick.txns.single { it.payee == "Cafe Aroma" }.categoryId)
        assertEquals(total, Categories.total(lines(removal.book)))
        assertEquals(1_350_00L, lines(removal.book).single { it.categoryId == 5L }.totalMinor)
        Ingest.rebuild(dao, categories = removal.book)
        assertEquals(quick, snapshot())
    }

    @Test fun aChoiceForACategoryThatIsGoneFilesNothing() = runBlocking {
        fixture()
        Ingest.rebuild(dao, categories = book)
        dao.decide(dao.allTxns().first().first { it.payee == "Corner Depot" }, office.id)
        // The owner's categories are lost (a database restored without its settings): the choice is kept, and the row waits for a category.
        Ingest.rebuild(dao)
        assertTrue(!dao.anyMissingCategory())
        assertNull(dao.allTxns().first().single { it.payee == "Corner Depot" }.categoryId)
        // They come back: so does the choice.
        Ingest.rebuild(dao, categories = book)
        assertEquals(office.id, dao.allTxns().first().single { it.payee == "Corner Depot" }.categoryId)
    }
}
