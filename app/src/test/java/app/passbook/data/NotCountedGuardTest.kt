package app.passbook.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A transaction the ledger does not count ([Txn.excluded]) is left out of [PassbookDao.allTxns], which every figure is made from.
 * Only the screens that show such rows read them, through [PassbookDao.everyTxn] or [PassbookDao.notCounted]. This fails when a new
 * place reads them, so a new total cannot pick them up by accident: it must be added here, with a reason, and must sum only
 * `counted()` rows.
 */
class NotCountedGuardTest {
    private val allowed = mapOf(
        "ui/LedgerScreen.kt" to "the Transactions list shows them in place, marked Not counted",
        "ui/SearchScreen.kt" to "search finds them; its payee and tag totals use counted()",
        "ui/HealthScreen.kt" to "Ledger health says how many there are",
        "ui/TagScreens.kt" to "a tag's page says how many of its rows are not counted; every figure there comes through TagAnalysis.input, which leaves them out",
        "ui/AskScreen.kt" to "an answer says how many matching rows it left out as Not counted; the Ask Ledger drops them from every figure",
        "backup/BackupRunner.kt" to "a backup's manifest counts every stored row",
    )

    @Test fun onlyTheScreensThatShowThemReadTransactionsThatAreNotCounted() {
        val root = File("src/main/java/app/passbook")
        assertTrue(root.isDirectory)
        val readers = root.walkTopDown().filter { it.isFile && it.extension == "kt" && it.name != "Db.kt" }
            .filter { f -> f.readText().let { it.contains("everyTxn()") || it.contains("notCounted()") } }
            .map { it.relativeTo(root).invariantSeparatorsPath }.toSet()
        assertEquals(allowed.keys, readers)
    }

    @Test fun everySqlTotalLeavesOutWhatIsNotCounted() {
        // Each query over Txn that adds money up, or counts rows for a figure, names the excluded column.
        val root = File("src/main/java/app/passbook")
        val sums = Regex("@Query\\(\"{1,3}([\\s\\S]*?)\"{1,3}\\)")
        val missing = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { f ->
            // txnCount counts stored rows (has the ledger anything at all), not money.
            sums.findAll(f.readText()).map { it.groupValues[1] }.filter { q -> Regex("\\bTxn\\b|\\\$JOINED").containsMatchIn(q) }
                .filter { q -> q.contains("SUM(") || q.contains("COUNT(*) FROM Txn") && q.trim() != "SELECT COUNT(*) FROM Txn" }
                .filter { q -> !q.contains("excluded") && !q.contains("IS_SPEND") && !q.contains("IS_NETTED") && !q.contains("IS_FLOW") }
                .map { "${f.name}: ${it.trim().take(80)}" }
        }.toList()
        assertEquals(emptyList<String>(), missing)
    }
}
