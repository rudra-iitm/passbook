package app.passbook.data

import androidx.room.migration.Migration
import app.passbook.statements.StatementDb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A schema change without a migration would stop the app from opening on the owner's phone, and before these checks existed it
 * silently wiped rules, bills and stored emails instead. These fail the build until the version, its recorded schema and its migration agree.
 */
class SchemaGuardTest {
    private fun check(name: String, version: Int, firstKept: Int, migrations: Array<Migration>) {
        val dir = File("schemas/$name")
        assertTrue("$name: build the app so Room writes schemas/$name/$version.json, and keep that file", File(dir, "$version.json").isFile)
        val recorded = dir.listFiles().orEmpty().mapNotNull { it.name.removeSuffix(".json").toIntOrNull() }.maxOrNull()
        assertEquals("$name: a schema newer than VERSION is recorded; VERSION was not raised", version, recorded)
        assertEquals("$name: one migration for each step from $firstKept to $version, in order",
            (firstKept until version).map { it to it + 1 }, migrations.map { it.startVersion to it.endVersion })
        assertTrue("$name: FIRST_KEPT cannot be after VERSION", firstKept <= version)
    }

    /** A restore checks each database's Room identity hash against these, so a version missing from the list could never be restored. */
    private fun hashes(name: String, firstKept: Int, version: Int, known: Map<Int, String>) {
        val recorded = (firstKept..version).associateWith { v ->
            Regex("\"identityHash\"\\s*:\\s*\"([0-9a-f]+)\"").find(File("schemas/$name/$v.json").readText())!!.groupValues[1]
        }
        assertEquals("$name: DbFiles' list of identity hashes must match schemas/$name", recorded, known)
    }

    /** A restore refuses anything that is not an ordinary table or index ([app.passbook.backup.DbFiles.plain]), which holds only while no schema has one. */
    @Test fun `no kept schema has a trigger or a view`() {
        listOf("app.passbook.data.PassbookDb", "app.passbook.statements.StatementDb").forEach { name ->
            File("schemas/$name").listFiles().orEmpty().filter { it.name.endsWith(".json") }.forEach { f ->
                val text = f.readText()
                assertTrue("${f.path} has views", !text.contains("\"views\""))
                assertTrue("${f.path} has a trigger", !text.contains("TRIGGER", ignoreCase = true))
            }
        }
    }

    @Test fun `a restore knows the shape of every ledger version that is kept`() =
        hashes("app.passbook.data.PassbookDb", PassbookDb.FIRST_KEPT, PassbookDb.VERSION, app.passbook.backup.DbFiles.LEDGER_SCHEMAS)

    @Test fun `a restore knows the shape of every statements version that is kept`() =
        hashes("app.passbook.statements.StatementDb", StatementDb.FIRST_KEPT, StatementDb.VERSION, app.passbook.backup.DbFiles.STATEMENT_SCHEMAS)

    @Test fun `the ledger database can be upgraded from every version that is kept`() =
        check("app.passbook.data.PassbookDb", PassbookDb.VERSION, PassbookDb.FIRST_KEPT, PassbookDb.MIGRATIONS)

    @Test fun `the statements database can be upgraded from every version that is kept`() =
        check("app.passbook.statements.StatementDb", StatementDb.VERSION, StatementDb.FIRST_KEPT, StatementDb.MIGRATIONS)
}
