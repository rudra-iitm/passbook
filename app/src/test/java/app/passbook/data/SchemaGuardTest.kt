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

    @Test fun `the ledger database can be upgraded from every version that is kept`() =
        check("app.passbook.data.PassbookDb", PassbookDb.VERSION, PassbookDb.FIRST_KEPT, PassbookDb.MIGRATIONS)

    @Test fun `the statements database can be upgraded from every version that is kept`() =
        check("app.passbook.statements.StatementDb", StatementDb.VERSION, StatementDb.FIRST_KEPT, StatementDb.MIGRATIONS)
}
