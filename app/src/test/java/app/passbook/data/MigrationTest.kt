package app.passbook.data

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Opens a database exactly as each kept old version wrote it and lets the app upgrade it. Room checks the upgraded tables against
 * what the code expects and refuses to open on any difference, so a migration that forgets a column fails here, not on a phone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class MigrationTest {
    private val context get() = ApplicationProvider.getApplicationContext<android.app.Application>()

    /** Builds a database file at [version] from the schema Room recorded for that version, with one rule in it. */
    private fun makeOld(name: String, version: Int) {
        val schema = JSONObject(File("schemas/app.passbook.data.PassbookDb/$version.json").readText()).getJSONObject("database")
        val path = context.getDatabasePath(name).apply { parentFile!!.mkdirs(); delete() }
        SQLiteDatabase.openOrCreateDatabase(path, null).use { db ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val e = entities.getJSONObject(i); val table = e.getString("tableName")
                db.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", table))
                val indices = e.optJSONArray("indices")
                if (indices != null) for (j in 0 until indices.length()) db.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
            }
            db.execSQL("INSERT INTO PayeeRule (`key`, displayName, categoryId, origin) VALUES ('out|corner depot', 'Corner Depot', 2, 'you')")
            db.version = version
        }
    }

    private fun upgradeAndCount(name: String): Int {
        val db = Room.databaseBuilder(context, PassbookDb::class.java, name).addMigrations(*PassbookDb.MIGRATIONS).allowMainThreadQueries().build()
        try { return db.openHelper.writableDatabase.query("SELECT COUNT(*) FROM PayeeRule").use { it.moveToFirst(); it.getInt(0) } } finally { db.close() }
    }

    @Test fun everyKeptVersionUpgradesToTheCurrentOneAndKeepsItsRules() {
        for (version in PassbookDb.FIRST_KEPT until PassbookDb.VERSION) {
            makeOld("old-$version.db", version)
            assertEquals("from version $version", 1, upgradeAndCount("old-$version.db"))
        }
    }

    @Test fun theCurrentVersionOpensAsItIs() {
        makeOld("now.db", PassbookDb.VERSION)
        assertEquals(1, upgradeAndCount("now.db"))
    }
}
