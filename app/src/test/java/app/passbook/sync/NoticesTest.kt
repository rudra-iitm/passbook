package app.passbook.sync

import app.passbook.data.TxnRow
import app.passbook.ui.Finder
import app.passbook.ui.TxnExtras
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class NoticesTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 4, 21)
    private var next = 0L
    private fun at(day: LocalDate) = day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
    private fun row(day: LocalDate, rupees: Long, payee: String?, kind: String? = "expense", source: String? = "cloud", category: String? = null) =
        TxnRow(++next, at(day), rupees * 100, payee, 1, category, kind, "Kaveri Bank", "4821", false, day.toString().take(7), payee, source)
    private fun decide(rows: List<TxnRow>, spent: Long = 0, limit: Long? = null, lastGood: Long? = null, failing: Boolean = false) =
        Notices.decide(rows, at(today.minusDays(1)), spent, limit, "2026-04", lastGood, failing, at(today), today, zone)

    @Test fun aLargeNewPaymentIsNewsButATransferOrAnOldOneIsNot() {
        val n = decide(listOf(row(today, -25_000, "Corner Depot"), row(today, -40_000, "Self", source = "transfer"), row(today.minusDays(9), -90_000, "Old Shop"), row(today, -900, "Cafe Aroma")))
        assertEquals(1, n.size); assertTrue(n.single().title.contains("25,000")); assertTrue(n.single().title.contains("Corner Depot"))
    }

    @Test fun theBudgetWarnsAtFourFifthsAndAgainWhenPassed() {
        assertTrue(decide(emptyList(), spent = 2_300_000, limit = 3_000_000).isEmpty())
        assertEquals("budget-80|2026-04", decide(emptyList(), spent = 2_400_000, limit = 3_000_000).single().key)
        assertEquals("budget-over|2026-04", decide(emptyList(), spent = 3_100_000, limit = 3_000_000).single().key)
    }

    @Test fun aRegularPaymentIsMentionedTheDayBefore() {
        val rows = (1..4).map { row(today.plusDays(1).minusMonths(it.toLong()), -499, "Streamly") }
        val n = decide(rows).single()
        assertTrue(n.key.startsWith("due|streamly|")); assertTrue(n.title.contains("tomorrow"))
    }

    @Test fun aSyncThatHasFailedForThreeDaysIsSaidOnceADay() {
        assertTrue(decide(emptyList(), lastGood = at(today.minusDays(2)), failing = true).isEmpty())
        assertEquals("sync|$today", decide(emptyList(), lastGood = at(today.minusDays(5)), failing = true).single().key)
        assertTrue(decide(emptyList(), lastGood = at(today.minusDays(5)), failing = false).isEmpty())
    }

    @Test fun theLockScreenShowsOnlyWhatKindOfNoticeItIs() {
        val paid = decide(listOf(row(today, -25_000, "Corner Depot"))).single()
        val public = Notices.publicVersion(paid)
        assertEquals("New payment", public.title)
        listOf("25,000", "Corner Depot", "Kaveri", "4821").forEach { assertFalse("$it must not be on the lock screen", public.title.contains(it) || public.text.contains(it)) }
        assertEquals("About this month's budget", Notices.publicVersion(decide(emptyList(), spent = 3_100_000, limit = 3_000_000).single()).title)
        assertEquals("A payment is due tomorrow", Notices.publicVersion(decide((1..4).map { row(today.plusDays(1).minusMonths(it.toLong()), -499, "Streamly") }).single()).title)
        assertEquals("Bank mail is not being read", Notices.publicVersion(decide(emptyList(), lastGood = at(today.minusDays(5)), failing = true).single()).title)
    }

    @Test fun withTheAppLockOnEvenTheUnlockedPhoneShowsOnlyTheGenericNotice() {
        val paid = decide(listOf(row(today, -25_000, "Corner Depot"))).single()
        assertEquals(paid, Notices.shown(paid, appLocked = false))
        assertEquals(Notices.publicVersion(paid), Notices.shown(paid, appLocked = true))
    }

    @Test fun oneSearchFindsPayeesTransactionsAndTheOwnersNotes() {
        val rows = listOf(row(today, -450, "Cafe Aroma", category = "Eating out"), row(today, -900, "Corner Depot", category = "Groceries"))
        val extras = mapOf(rows[1].id to TxnExtras.Extra(note = "birthday cake", tags = listOf("party")))
        assertEquals(listOf("Cafe Aroma"), Finder.search("cafe", rows, extras, emptyList(), emptyList()).payees.map { it.name })
        assertEquals(listOf("Corner Depot"), Finder.search("birthday", rows, extras, emptyList(), emptyList()).txns.map { it.payee })
        assertEquals(listOf("Corner Depot"), Finder.search("party depot", rows, extras, emptyList(), emptyList()).txns.map { it.payee })
        assertTrue(Finder.search("nothing here", rows, extras, emptyList(), emptyList()).empty)
        assertTrue(Finder.search("  ", rows, extras, emptyList(), emptyList()).empty)
        assertFalse(Finder.search("450", rows, extras, emptyList(), emptyList()).txns.isEmpty())
    }
}
