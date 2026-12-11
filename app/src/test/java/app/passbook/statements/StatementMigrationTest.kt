package app.passbook.statements

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Opens a statements database exactly as each kept old version wrote it and lets the app upgrade it, as [app.passbook.data.MigrationTest]
 * does for the ledger: Room refuses to open on any difference, so a migration that forgets a column fails here, not on a phone.
 * The holding is invented.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class StatementMigrationTest {
    private val context get() = ApplicationProvider.getApplicationContext<android.app.Application>()

    private fun makeOld(name: String, version: Int) {
        val schema = JSONObject(File("schemas/app.passbook.statements.StatementDb/$version.json").readText()).getJSONObject("database")
        val path = context.getDatabasePath(name).apply { parentFile!!.mkdirs(); delete() }
        SQLiteDatabase.openOrCreateDatabase(path, null).use { db ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) { val e = entities.getJSONObject(i); db.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", e.getString("tableName"))) }
            db.execSQL("INSERT INTO StatementDoc (id, emailId, sender, subject, filename, receivedAt, status, pages, rows, dropped, matched, added, accountKind, periodTo) VALUES ('m1:0', 'm1', 's@broker.example', 'Holdings', 'h.pdf', 1, 'read', 1, 1, 0, 0, 0, 'holdings', '2026-11-30')")
            db.execSQL("INSERT INTO Holding (docId, idx, isin, name, quantity, rate, valueMinor, navText, navDate) VALUES ('m1:0', 0, 'INF000A01011', 'ZENITH FLEXI DP GR', '100', '90.0000', 900000, '94.8149', '2026-12-09')")
            db.version = version
        }
    }

    @Test fun everyKeptVersionUpgradesAndKeepsItsHoldingsAndTheirPrices() {
        for (version in StatementDb.FIRST_KEPT until StatementDb.VERSION) {
            makeOld("old-statements-$version.db", version)
            val db = Room.databaseBuilder(context, StatementDb::class.java, "old-statements-$version.db").addMigrations(*StatementDb.MIGRATIONS).allowMainThreadQueries().build()
            try {
                val h = runBlocking { db.dao().latestHoldingsNow() }.single()
                assertEquals("from version $version", "94.8149", h.navText)
                // Only AMFI gave prices before a price had a source, and a price with no source is read as AMFI's ([Holding.source]).
                assertNull(h.navSource); assertEquals(app.passbook.prices.Quote.AMFI, h.source)
            } finally { db.close() }
        }
    }

    @Test fun theStatementsDatabaseIsNowAtTheVersionThatRecordsWhereAPriceCameFrom() { assertTrue(StatementDb.VERSION >= 6) }
}
