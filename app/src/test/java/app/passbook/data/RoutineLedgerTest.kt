package app.passbook.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.passbook.backup.BackupFormat
import app.passbook.backup.BackupRunner
import app.passbook.data.Routines.Routine
import app.passbook.data.Routines.Window
import app.passbook.gmail.Ingest
import app.passbook.ui.needsAttention
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.time.LocalDate

/**
 * Routines acting on a real ledger built by [Ingest.rebuild]: what they file, what they never touch, and that editing and deleting
 * one puts back what the automatic categoriser chose without a rebuild. Then where routines are kept: in backups, back on a
 * restore, gone with "Delete all my data". Every name and amount here is invented.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class RoutineLedgerTest {
    private lateinit var db: PassbookDb
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val zone = MoneyTime.zone
    private var n = 0
    private val TRAVEL = 13L

    @Before fun open() { db = Room.inMemoryDatabaseBuilder(context, PassbookDb::class.java).allowMainThreadQueries().build() }
    @After fun close() { db.close(); context.getSharedPreferences(RoutineBook.PREFS, Context.MODE_PRIVATE).edit().clear().commit() }

    private fun on(d: LocalDate, h: Int, m: Int = 0) = d.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
    private fun nov(day: Int) = LocalDate.of(2026, 11, day)   // 9 Nov 2026 is a Monday

    /** An alert read by the cloud, with the time it gave ([hour] null: a day and no time, the email arriving the next morning). */
    private suspend fun alert(day: Int, rupees: Long, payee: String, category: String?, hour: Int?, minute: Int = 0) {
        val received = if (hour == null) on(nov(day + 1), 8) else on(nov(day), hour, minute + 1)
        val e = Email("r${++n}", "alerts@axisbank.com", "Axis Bank", "Alert", received, "Dear Customer, INR ${kotlin.math.abs(rupees)} was ${if (rupees < 0) "debited from" else "credited to"} your account.", false, "candidate", null, null)
        db.dao().insertEmails(listOf(e))
        db.dao().insertReadings(listOf(EmailReading(e.id, "cloud", "txn", "Axis Bank", "bank", "4821", rupees * 100, nov(day).toString(), hour?.let { on(nov(day), it, minute) }, payee, payee, "UPI", null, category, source = "INR ${kotlin.math.abs(rupees)} $payee")))
    }

    private suspend fun fixture() {
        alert(9, -120, "Ramesh Kumar", "People", 11, 5)      // a ride: morning window, Monday
        alert(9, -140, "Suresh Yadav", "People", 19, 40)     // a ride: evening window
        alert(10, -110, "Anil Sharma", "People", 10, 50)     // a ride
        alert(10, -130, "Swiggy", "Eating out", 11, 0)       // a known shop, inside the window
        alert(11, -125, "Priya Nair", "People", 11, 10)      // the owner has a rule for her
        alert(11, -130, "Mohan Das", "People", null)         // no time printed, email the next day: filed at noon
        alert(14, -120, "Vijay Singh", "People", 11, 0)      // a Saturday
        alert(10, -450, "Cafe Aroma", "Eating out", 10, 0)   // too much
        alert(12, -135, "Ravi Patel", "People", 11, 40)      // ten minutes late
        alert(13, 50_000, "Acme Payroll", "Salary", 9, 0)    // money in
        db.dao().upsertRule(PayeeRule("out|priya nair", "Priya Nair", 16, "you"))
    }

    private val rides = Routine(1, "Office travel", TRAVEL, 10_000, 15_000, listOf(Window.of(10, 30, 11, 30), Window.of(19, 0, 20, 0)), createdAt = 1)
    private var kept: Map<Long, Routines.Prior> = emptyMap()
    private suspend fun rebuild(vararg routines: Routine) = Ingest.rebuild(db.dao(), routines = RoutineBook.Run(routines.toList()) { kept = it })
    private suspend fun rows() = db.dao().allTxns().first()
    private fun List<TxnRow>.by(payee: String) = single { it.payee == payee }
    private fun List<TxnRow>.spending() = filter { it.amountMinor < 0 && it.categoryKind == "expense" }.sumOf { it.amountMinor }
    private fun List<TxnRow>.spentOn(id: Long) = filter { it.amountMinor < 0 && it.categoryId == id }.sumOf { it.amountMinor }

    @Test fun routinesFileTheRidesAndNothingElseWithIdsAndTheOverallTotalKept() = runBlocking {
        fixture()
        rebuild()
        val auto = rows()
        rebuild(rides)
        val filed = rows()
        assertEquals("ids kept", auto.map { it.id }.toSet(), filed.map { it.id }.toSet())
        for (p in listOf("Ramesh Kumar", "Suresh Yadav", "Anil Sharma")) {
            assertEquals(p, TRAVEL, filed.by(p).categoryId); assertEquals(p, Routines.SOURCE, filed.by(p).categorySource)
            assertEquals(p, 1L, kept[filed.by(p).id]?.routineId)
            assertEquals("what it had before is kept", auto.by(p).categoryId, kept[filed.by(p).id]?.categoryId)
        }
        for (p in listOf("Swiggy", "Priya Nair", "Mohan Das", "Vijay Singh", "Cafe Aroma", "Ravi Patel", "Acme Payroll"))
            assertEquals(p, auto.by(p).let { it.categoryId to it.categorySource }, filed.by(p).let { it.categoryId to it.categorySource })
        assertEquals("the owner's rule wins", "you", filed.by("Priya Nair").categorySource)
        assertEquals("spending moves between categories, its total does not", auto.spending(), filed.spending())
        assertEquals(auto.spentOn(TRAVEL) - 37_000, filed.spentOn(TRAVEL))
        assertEquals(3, kept.size)
        assertFalse("not in Review", filed.filter { it.categorySource == Routines.SOURCE }.any { it.needsAttentionHere() })
    }

    @Test fun aLedgerWithNoRoutinesComesOutTheSameWithTheRoutineStep() = runBlocking {
        fixture()
        Ingest.rebuild(db.dao())
        val without = rows()
        rebuild()
        assertEquals(without, rows())
        assertTrue(kept.isEmpty())
    }

    @Test fun editingAndDeletingARoutinePutsBackTheAutomaticChoiceWithoutARebuild() = runBlocking {
        fixture()
        rebuild()
        val auto = rows()
        rebuild(rides)
        // Narrowed to the evening only: the morning rides go back to what they were.
        val evening = rides.copy(windows = listOf(Window.of(19, 0, 20, 0)))
        val edited = RoutineBook.apply(db.dao(), listOf(evening), kept)
        assertEquals(2, edited.changed)
        kept = edited.filed
        var now = rows()
        assertEquals(Routines.SOURCE, now.by("Suresh Yadav").categorySource)
        for (p in listOf("Ramesh Kumar", "Anil Sharma")) assertEquals(p, auto.by(p).let { it.categoryId to it.categorySource }, now.by(p).let { it.categoryId to it.categorySource })
        // Widened by ten minutes: the late ride joins.
        val wider = rides.copy(windows = listOf(Window.of(10, 30, 11, 45), Window.of(19, 0, 20, 0)))
        kept = RoutineBook.apply(db.dao(), listOf(wider), kept).filed
        assertEquals(TRAVEL, rows().by("Ravi Patel").categoryId)
        // Deleted: every row is as the automatic categoriser left it, exactly.
        val gone = RoutineBook.apply(db.dao(), emptyList(), kept)
        assertTrue(gone.filed.isEmpty())
        now = rows()
        assertEquals(auto, now)
        assertEquals("running it again changes nothing", 0, RoutineBook.apply(db.dao(), emptyList(), gone.filed).changed)
    }

    @Test fun aRoutineRowWithNoRecordOfItsPastIsLeftAloneAndAsksForARebuild() = runBlocking {
        fixture()
        rebuild(rides)
        val before = rows()
        val r = RoutineBook.apply(db.dao(), emptyList(), emptyMap())
        assertEquals(3, r.missing); assertEquals(0, r.changed)
        assertEquals(before, rows())
    }

    @Test fun theOwnersLaterChoiceWinsAndOutlivesARebuildAndNoAutomaticRuleOverridesARoutine() = runBlocking {
        fixture()
        rebuild(rides)
        // A payee rule the payee judge wrote (origin "ai") is applied after a later decision of the owner's elsewhere: it must not reach a routine's row.
        db.dao().upsertRule(PayeeRule("out|ramesh kumar", "Ramesh Kumar", 3, "ai"))
        db.dao().decide(rows().by("Cafe Aroma"), 3, applyToSimilar = false)
        assertEquals(TRAVEL, rows().by("Ramesh Kumar").categoryId)
        assertEquals(Routines.SOURCE, rows().by("Ramesh Kumar").categorySource)
        // The owner files one ride themselves: theirs, now and after a rebuild.
        db.dao().decide(rows().by("Anil Sharma"), 4, applyToSimilar = false)
        assertEquals(4L to "you", rows().by("Anil Sharma").let { it.categoryId to it.categorySource })
        rebuild(rides)
        assertEquals(4L to "you", rows().by("Anil Sharma").let { it.categoryId to it.categorySource })
        assertEquals(Routines.SOURCE, rows().by("Suresh Yadav").categorySource)
        assertFalse(rows().by("Anil Sharma").id in kept)
    }

    @Test fun ownTransfersAreNeverFiledByARoutine() = runBlocking {
        // ₹120 out of one account and into another a minute later is money moved, whatever its time and amount.
        val e1 = Email("t1", "alerts@axisbank.com", "Axis Bank", "Alert", on(nov(9), 11, 1), "INR 120 was debited from your account.", false, "candidate", null, null)
        val e2 = Email("t2", "alerts@hdfcbank.bank.in", "HDFC Bank", "Alert", on(nov(9), 11, 2), "INR 120 was credited to your account.", false, "candidate", null, null)
        db.dao().insertEmails(listOf(e1, e2))
        db.dao().insertReadings(listOf(
            EmailReading("t1", "cloud", "txn", "Axis Bank", "bank", "4821", -12_000, nov(9).toString(), on(nov(9), 11, 0), "Asha Rao", "Asha Rao", "UPI", null, "People", source = "INR 120"),
            EmailReading("t2", "cloud", "txn", "HDFC Bank", "bank", "4321", 12_000, nov(9).toString(), on(nov(9), 11, 1), null, null, "UPI", null, null, source = "INR 120")))
        rebuild(rides)
        val out = rows().single { it.amountMinor == -12_000L }
        assertEquals("transfer", out.categorySource)
        assertTrue(kept.isEmpty())
    }

    @Test fun thePreviewReadsTheLedgerAsTheCategoriserLeftIt() = runBlocking {
        fixture()
        rebuild(rides)
        val l = RoutineBook.ledger(db.dao(), kept)
        assertEquals(0, l.missing)
        val p = Routines.preview(rides, l.facts, emptyList())
        assertEquals(setOf("Ramesh Kumar", "Suresh Yadav", "Anil Sharma"), p.rows.map { it.payee }.toSet())
        assertEquals(37_000L, p.totalMinor)
        assertEquals("Swiggy", 1, p.nearShop)
        assertEquals("Ravi Patel, ten minutes late", 1, p.nearTime)
        assertEquals("Mohan Das, filed at noon", 1, p.timeUnknown)
        assertFalse(l.facts.single { it.payee == "Mohan Das" }.timeKnown)
        assertTrue(l.facts.single { it.payee == "Ramesh Kumar" }.timeKnown)
        assertTrue(l.facts.single { it.payee == "Swiggy" }.shop)
        assertTrue(l.facts.single { it.payee == "Priya Nair" }.ownerRule)
    }

    // ---- where routines are kept ----

    @Test fun savingFilesAtOnceAndDeletingPutsBack() = runBlocking {
        fixture()
        rebuild()
        val auto = rows()
        val (saved, outcome) = RoutineBook.save(context, db, rides.copy(id = 0, createdAt = 0))
        assertEquals(1L, saved.id); assertTrue(saved.createdAt > 0)
        assertEquals(3, outcome.changed); assertFalse(outcome.rebuilding)
        assertEquals(listOf("Office travel"), RoutineBook.names(context))
        assertEquals("By your routine", "Office travel", RoutineBook.state.value.nameFor(rows().by("Ramesh Kumar").id))
        assertEquals(Routines.Total(37_000, 3), RoutineBook.totalFor(context, "office travel", rows(), java.time.YearMonth.of(2026, 11)))
        RoutineBook.delete(context, db, saved.id)
        assertEquals(auto, rows())
        assertTrue(RoutineBook.names(context).isEmpty())
    }

    @Test fun routinesTravelInABackupAndComeBackOnARestore() {
        assertTrue(BackupRunner.OWNER_PREFS.any { it.second == RoutineBook.PREFS })
        val prefs = context.getSharedPreferences(RoutineBook.PREFS, Context.MODE_PRIVATE)
        prefs.edit().putString("routine.1", Routines.encode(rides)).putString("routine.2", Routines.encode(rides.copy(id = 2, name = "Gym, 6–7", mode = null)))
            .putString(RoutineBook.FILED, Routines.encodeFiled(mapOf(-5L to Routines.Prior(1, 19, "cloud")))).commit()
        val was = RoutineBook.load(context)
        // As the backup writes it, and as a restore puts it back (BackupRunner.export and restore).
        val text = BackupFormat.prefsText(prefs.all)
        prefs.edit().clear().commit()
        assertTrue(RoutineBook.load(context).routines.isEmpty())
        val values = BackupFormat.restoredPrefs(BackupFormat.prefsValues(java.util.Properties().apply { load(ByteArrayInputStream(text.toByteArray(Charsets.ISO_8859_1))) }), prefs.all, emptySet())
        prefs.edit().clear().apply { values.forEach { (k, v) -> if (v is Boolean) putBoolean(k, v) else putString(k, v.toString()) } }.commit()
        assertEquals(was, RoutineBook.load(context))
        assertEquals(2, was.routines.size)
    }

    @Test fun routinesAreKeptInASettingsFileThatDeletingAllDataEmpties() {
        context.getSharedPreferences(RoutineBook.PREFS, Context.MODE_PRIVATE).edit().putString("routine.1", Routines.encode(rides)).commit()
        // "Delete all my data" (ui.Wipe.everything) clears and deletes every settings file in this folder, then empties it.
        val dir = File(context.applicationInfo.dataDir, "shared_prefs")
        assertTrue(File(dir, RoutineBook.PREFS + ".xml").isFile)
        dir.listFiles().orEmpty().map { it.name.removeSuffix(".xml") }.forEach { context.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit(); context.deleteSharedPreferences(it) }
        assertTrue(app.passbook.ui.Wipe.emptyFolders(listOf(dir)).isEmpty())
        assertTrue(RoutineBook.load(context).routines.isEmpty())
    }

    private fun TxnRow.needsAttentionHere() = needsAttention

    @Test fun aRowARoutineFiledIsNotInReviewEvenWithNoPayeeNamed() = runBlocking {
        val nobody = TxnRow(-1, on(nov(9), 11), -12_000, null, TRAVEL, "Travel", "expense", "Axis Bank", "4821", false, "2026-11", null, Routines.SOURCE, "UPI")
        assertFalse(nobody.needsAttention)
        assertTrue("an automatic category on a nameless row still is", nobody.copy(categorySource = "cloud").needsAttention)
    }
}
