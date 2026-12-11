package app.passbook.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * What the owner adds on top of the ledger (tags, titles, notes, goals, limits, typed balances and values) is kept apart from what
 * they add while sample data is open. Regression: these were one file for both, and sample and real entries share ids, so a note
 * on sample entry #1 showed on the real entry #1, and a restore made while sample data was open replaced the real files.
 * What a ledger build found wrong with the balances is kept the same way. It was one file too, so with sample data open the
 * Ledger health page listed the owner's bank, the account's last digits and the amounts.
 */
class OwnerPrefsGuardTest {
    /** The settings files that hold owner additions, and the file and object that keep each. */
    private val stores = mapOf(
        "ui/MoneyScreens.kt" to listOf("object TxnExtras", "object GoalStore"),
        "ui/BudgetScreen.kt" to listOf("object BudgetStore"),
        "ui/TagStore.kt" to listOf("object TagStore"),
        "ui/HoldingsSection.kt" to listOf("object HeldValues"),
        "sync/Sync.kt" to listOf("object StatedBalances"),
        "ui/HealthScreen.kt" to listOf("object DriftStore"),
    )

    @Test fun everyStoreOfOwnerAdditionsGoesThroughOwnerPrefs() {
        val root = File("src/main/java/app/passbook")
        for ((path, objects) in stores) {
            val text = File(root, path).readText()
            for (o in objects) {
                val start = text.indexOf(o); assertTrue("$o in $path", start >= 0)
                val body = text.substring(start, text.indexOf("\n}\n", start))
                assertTrue("$o reads its settings directly", !body.contains("getSharedPreferences(PREFS"))
                assertTrue("$o does not use OwnerPrefs", body.contains("OwnerPrefs.of(context, PREFS)"))
            }
        }
    }

    /**
     * A store that holds its values in memory shows the other data's until it is read again. Sample data is entered and left by a
     * restart, which reads everything afresh, but a debug launch can switch before any database is open: that reads them here.
     */
    @Test fun whatAStoreHoldsInMemoryIsReadAgainWhenTheDataIsSwitched() {
        val text = File("src/main/java/app/passbook/MainActivity.kt").readText()
        fun body(of: String): String { val start = text.indexOf(of); assertTrue(of, start >= 0); return text.substring(start, text.indexOf("\n    }\n", start)) }
        val read = body("fun loadOwnerAdditions()")
        for (store in listOf("BudgetStore", "HeldValues", "TxnExtras", "GoalStore", "DriftStore")) assertTrue("$store is not read again", read.contains("$store.load(this)"))
        assertTrue("the launch flag's switch does not read them again", body("fun useDemo(").contains("loadOwnerAdditions()"))
        assertTrue("they are not read as the app starts", body("override fun onCreate() {").contains("loadOwnerAdditions()"))
    }

    @Test fun backupsAndRestoresAreRefusedWhileSampleDataIsOpen() {
        val text = File("src/main/java/app/passbook/backup/BackupRunner.kt").readText()
        // Both the private export every backup goes through and restore begin by refusing sample data.
        assertEquals(2, Regex("if \\(app\\.demo\\) throw SampleOpen\\(\\)").findAll(text).count())
    }
}
