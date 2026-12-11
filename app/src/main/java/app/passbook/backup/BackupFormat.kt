package app.passbook.backup

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * The backup file: an ordinary zip. Plain Kotlin with no Android in it, so it can be tested on its own.
 *
 *  - `manifest.properties`  what the file is, when it was made, and which database versions it holds (always the first entry)
 *  - `ledger.db`            emails, readings, rules, bills, prices and the ledger built from them
 *  - `statements.db`        statement text, rows and holdings
 *  - `statements/…pdf`      the statement PDFs as downloaded
 *  - `documents/…`          the files the owner added (payslips, statements, receipts)
 *  - `prefs/….properties`   your name and the holding names
 *  - `csv/….csv`            the same data as spreadsheets, for reading elsewhere; never read back on restore
 *
 * Not in it: the Gemini key and PDF passwords. They are encrypted by this phone's own hardware key and would be unreadable anywhere else.
 */
object BackupFormat {
    const val FORMAT = 1
    const val MANIFEST = "manifest.properties"
    const val LEDGER = "ledger.db"
    const val STATEMENTS = "statements.db"
    const val PDF_DIR = "statements/"
    const val DOC_DIR = "documents/"
    const val PREFS_DIR = "prefs/"
    const val CSV_DIR = "csv/"
    /** No single entry of a real backup comes near this; a file claiming more is refused rather than filling the phone. */
    const val MAX_ENTRY_BYTES = 512L * 1024 * 1024
    const val MAX_TOTAL_BYTES = 2L * 1024 * 1024 * 1024
    const val MAX_FILES = 20_000

    open class BadBackup(message: String) : IOException(message)

    data class Manifest(
        val format: Int, val createdAt: Long, val appVersion: String, val ledgerVersion: Int, val statementsVersion: Int,
        val demo: Boolean, val counts: Map<String, Int>,
    ) {
        fun toProperties(): Properties = Properties().apply {
            setProperty("app", APP); setProperty("format", format.toString()); setProperty("createdAt", createdAt.toString()); setProperty("appVersion", appVersion)
            setProperty("ledgerVersion", ledgerVersion.toString()); setProperty("statementsVersion", statementsVersion.toString()); setProperty("demo", demo.toString())
            counts.forEach { (k, v) -> setProperty("count.$k", v.toString()) }
        }

        companion object {
            const val APP = "app.passbook"
            fun from(p: Properties): Manifest {
                if (p.getProperty("app") != APP) throw BadBackup("This is not a Passbook backup.")
                fun int(k: String) = p.getProperty(k)?.toIntOrNull() ?: throw BadBackup("The backup's description is incomplete ($k).")
                return Manifest(
                    int("format"), p.getProperty("createdAt")?.toLongOrNull() ?: throw BadBackup("The backup's description is incomplete (createdAt)."),
                    p.getProperty("appVersion").orEmpty(), int("ledgerVersion"), int("statementsVersion"), p.getProperty("demo") == "true",
                    p.stringPropertyNames().filter { it.startsWith("count.") }.associate { it.removePrefix("count.") to (p.getProperty(it).toIntOrNull() ?: 0) }.toSortedMap(),
                )
            }
        }
    }

    /** One file in the backup: its name and something that writes its bytes. */
    class Entry(val name: String, val write: (OutputStream) -> Unit) {
        constructor(name: String, file: File) : this(name, { out -> file.inputStream().use { it.copyTo(out) } })
        constructor(name: String, text: String) : this(name, { out -> out.write(text.toByteArray(Charsets.UTF_8)) })
    }

    fun write(out: OutputStream, manifest: Manifest, entries: List<Entry>) {
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry(MANIFEST))
            manifest.toProperties().store(zip, "Passbook backup")
            zip.closeEntry()
            for (e in entries) { zip.putNextEntry(ZipEntry(e.name)); e.write(zip); zip.closeEntry() }
        }
    }

    /**
     * What the restore dialog says about a file this phone cannot vouch for, when this phone locks its own backups. A file that is not
     * locked is a plain zip anyone could have made or changed. A file locked with some other password ([ownPassword] false: it did
     * not open with the one saved here) was locked by whoever chose that password, which says nothing about who made it.
     * Null when there is nothing to say: the file opened with this phone's own password, or this phone locks nothing.
     */
    fun restoreWarning(fileLocked: Boolean, ownPassword: Boolean, passwordSet: Boolean): String? = when {
        !passwordSet -> null
        !fileLocked -> "This file is not locked with a password, but this phone locks its backups. Anyone could have made or changed an unlocked file. Restore it only if you know where it came from."
        !ownPassword -> "This file is locked with a different password from the one this phone locks its backups with, so this phone did not make it as it is set up now. Restore it only if you know where it came from."
        else -> null
    }

    /** Why this backup cannot be restored by this version of the app, or null when it can. */
    fun refusal(m: Manifest, ledgerVersion: Int, statementsVersion: Int): String? = when {
        m.format > FORMAT -> "This backup was made by a newer version of Passbook. Update the app, then restore."
        m.ledgerVersion > ledgerVersion || m.statementsVersion > statementsVersion -> "This backup was made by a newer version of Passbook. Update the app, then restore."
        m.ledgerVersion < 1 || m.statementsVersion < 1 -> "The backup's description is not valid."
        // Older than the oldest version the app can bring forward: opening it would start from an empty ledger.
        m.ledgerVersion < app.passbook.data.PassbookDb.FIRST_KEPT || m.statementsVersion < app.passbook.statements.StatementDb.FIRST_KEPT ->
            "This backup was made by a version of Passbook too old for this one to read."
        // Backups are made of the owner's own ledger only; one that says it holds sample data was not made by this app as it is now.
        m.demo -> "This backup holds sample data, not a ledger of your own, so it is not restored over yours."
        else -> null
    }

    /** A real description is a few hundred bytes. One claiming more is refused before it is read into memory. */
    const val MAX_MANIFEST_BYTES = 64 * 1024

    private fun manifest(zip: InputStream): Manifest {
        val bytes = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (true) {
            val n = zip.read(buffer); if (n < 0) break
            if (bytes.size() + n > MAX_MANIFEST_BYTES) throw BadBackup("The backup's description is not valid.")
            bytes.write(buffer, 0, n)
        }
        return Manifest.from(Properties().apply { load(bytes.toByteArray().inputStream()) })
    }

    /** Reads only the description, which is the first entry. */
    fun readManifest(input: InputStream): Manifest = ZipInputStream(input).use { zip ->
        val first = zip.nextEntry ?: throw BadBackup("This file is not a Passbook backup.")
        if (first.name != MANIFEST) throw BadBackup("This file is not a Passbook backup.")
        manifest(zip)
    }

    /**
     * Unpacks a backup into [dest] and returns its description. Only the entries a restore uses are written; a name that
     * would land outside [dest] is refused. Nothing outside [dest] is touched, so a bad file changes nothing.
     */
    fun extract(input: InputStream, dest: File): Manifest {
        dest.mkdirs()
        val root = dest.canonicalFile
        var manifest: Manifest? = null
        var all = 0L; var files = 0
        ZipInputStream(input).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                val name = e.name
                if (name == MANIFEST) {
                    // One description, the one the owner was shown: a second could say something else about the same files.
                    if (manifest != null) throw BadBackup("The backup has two descriptions.")
                    manifest = manifest(zip); continue
                }
                if (manifest == null) throw BadBackup("This file is not a Passbook backup.")
                val wanted = name == LEDGER || name == STATEMENTS || (name.startsWith(PDF_DIR) && name.endsWith(".pdf")) || (name.startsWith(PREFS_DIR) && name.endsWith(".properties")) ||
                    (name.startsWith(DOC_DIR) && name.length > DOC_DIR.length && '/' !in name.removePrefix(DOC_DIR))
                if (e.isDirectory || !wanted) continue
                val target = File(root, name).canonicalFile
                if (!target.path.startsWith(root.path + File.separator)) throw BadBackup("The backup contains a file name that is not allowed.")
                if (++files > MAX_FILES) throw BadBackup("The backup holds more files than a Passbook backup can.")
                target.parentFile?.mkdirs()
                target.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024); var total = 0L
                    while (true) {
                        val n = zip.read(buffer); if (n < 0) break
                        total += n; all += n
                        if (total > MAX_ENTRY_BYTES || all > MAX_TOTAL_BYTES) throw BadBackup("The backup is larger than a Passbook backup can be.")
                        out.write(buffer, 0, n)
                    }
                }
            }
        }
        val m = manifest ?: throw BadBackup("This file is not a Passbook backup.")
        if (!File(root, LEDGER).isFile || !File(root, STATEMENTS).isFile) throw BadBackup("The backup is missing its data files.")
        return m
    }

    /** A spreadsheet-safe CSV: every field that needs it is quoted, and a leading = + - @ is defused so no cell runs as a formula. */
    fun csv(header: List<String>, rows: List<List<Any?>>): String = buildString {
        fun cell(v: Any?): String {
            var s = v?.toString().orEmpty()
            if (v is String && s.isNotEmpty() && s[0] in "=+-@" && !plainNumber.matches(s)) s = "'$s"   // "-480.00" stays a number
            return if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s
        }
        append(header.joinToString(",") { cell(it) }).append("\r\n")
        for (r in rows) append(r.joinToString(",") { cell(it) }).append("\r\n")
    }

    fun propertiesText(values: Map<String, String>): String =
        ByteArrayOutputStream().also { out -> Properties().apply { values.forEach { (k, v) -> setProperty(k, v) } }.store(out, null) }.toString("ISO-8859-1")

    /**
     * Switches (on/off settings) are written beside the text settings, each under this prefix with "true" or "false". Backups made
     * before switches travelled have none, and restore exactly as before; an older app reading a newer file sees only unknown names.
     */
    const val SWITCH_PREFIX = "switch:"

    /** One group of settings as a backup file: text settings as they are, switches under [SWITCH_PREFIX]. Numbers are counters and stamps of this phone and stay behind. */
    fun prefsText(values: Map<String, Any?>): String = propertiesText(values.mapNotNull { (k, v) ->
        when (v) { is String -> k to v; is Boolean -> SWITCH_PREFIX + k to v.toString(); else -> null }
    }.toMap())

    /** The settings in one backup file, text and switches, ready to be written back. */
    fun prefsValues(p: Properties): Map<String, Any> = p.stringPropertyNames().associate { k ->
        val v = p.getProperty(k)
        if (k.startsWith(SWITCH_PREFIX) && (v == "true" || v == "false")) k.removePrefix(SWITCH_PREFIX) to v.toBoolean() else k to v
    }

    /**
     * What a restore writes into one group of settings: the backup's, except the [kept] names, which keep this phone's own value or stay
     * unset. That is how a restore can never switch off this phone's app lock, nor switch on a lock this phone may not be able to open.
     */
    fun restoredPrefs(backup: Map<String, Any>, current: Map<String, *>, kept: Set<String>): Map<String, Any> =
        backup.filterKeys { it !in kept } + kept.mapNotNull { k -> (current[k] as? Any)?.let { k to it } }
}

private val plainNumber = Regex("[+-]?[0-9]+(\\.[0-9]+)?")

/** What can be told about a SQLite file without opening it as a database. */
object DbFiles {
    private val MAGIC = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

    /** The schema version Room wrote (`PRAGMA user_version`, bytes 60–63 of the header); null when the file is not a SQLite database. */
    fun userVersion(file: File): Int? {
        if (!file.isFile || file.length() < 100) return null
        val head = ByteArray(100)
        file.inputStream().use { if (it.read(head) < 100) return null }
        if (!head.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) return null
        return ((head[60].toInt() and 0xFF) shl 24) or ((head[61].toInt() and 0xFF) shl 16) or ((head[62].toInt() and 0xFF) shl 8) or (head[63].toInt() and 0xFF)
    }

    /**
     * The identity hash Room writes into each database for every schema version this app still opens, as recorded in
     * `app/schemas/<database>/<version>.json`. `SchemaGuardTest` fails until a new version's hash is added here.
     */
    val LEDGER_SCHEMAS = mapOf(6 to "6d45f3e948c7d864a88097e16bda2070", 7 to "ec9f9cc0a65b9ff44c4b533cabd88a11", 8 to "e3972224810a04f01bdb1e52b0f205aa", 9 to "695d0549a18f963ba12aa6717c3d6c53", 10 to "5f4d7ed839ec40d4fb485f2d598c980a")
    val STATEMENT_SCHEMAS = mapOf(5 to "1fa2362c4750956c77d3071d789635fa", 6 to "4f9df360bbef393db45416fcee48391a", 7 to "7826c9b08b7ea9718201e71225735fc8")

    /** The identity hash Room wrote into the database, or null when there is none (not a Room database, or not one at all). */
    fun identityHash(file: File): String? = try {
        android.database.sqlite.SQLiteDatabase.openDatabase(file.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("SELECT identity_hash FROM room_master_table WHERE id = 42", null).use { if (it.moveToFirst()) it.getString(0) else null }
        }
    } catch (e: android.database.sqlite.SQLiteException) { null }

    /**
     * Whether a database file at [version] has the shape Room expects of that version, so a restore never puts in place a file the
     * app then cannot open, on every launch. A version with no recorded hash (older than any kept) is rebuilt by Room on opening,
     * whatever it holds, and passes.
     */
    fun shapeMatches(file: File, version: Int, known: Map<Int, String>): Boolean = known[version]?.let { identityHash(file) == it } ?: true

    /** One thing a database says it holds: a row of its own list (`sqlite_master`), with the type in lower case and the SQL's spacing evened out. */
    data class Thing(val type: String, val name: String, val table: String, val sql: String?)

    private val spaces = Regex("\\s+")

    /** Everything the database file says it holds, or null when it cannot be read as a database. Reads the list only, never a table. */
    fun things(file: File): List<Thing>? = try {
        android.database.sqlite.SQLiteDatabase.openDatabase(file.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("SELECT type, name, tbl_name, sql FROM sqlite_master", null).use { c ->
                buildList { while (c.moveToNext()) add(Thing(c.getString(0).orEmpty().lowercase(), c.getString(1).orEmpty(), c.getString(2).orEmpty(), c.getString(3)?.replace(spaces, " ")?.trim())) }
            }
        }
    } catch (e: android.database.sqlite.SQLiteException) { null }

    private val plainTable = Regex("(?i)^CREATE TABLE\\b.*")
    private val plainIndex = Regex("(?i)^CREATE (UNIQUE )?INDEX\\b.*")

    /**
     * Whether the file holds only ordinary tables and indexes, going by the SQL each was made with and not by the type written beside
     * it (which a crafted file can set to anything). No trigger, view or virtual table: those are code that runs when the database
     * is used, and Passbook makes none (`SchemaGuardTest`). Checked before the file is opened for anything else.
     */
    fun plain(file: File): Boolean = things(file)?.all { t ->
        when (t.type) {
            "table" -> t.sql != null && plainTable.matches(t.sql)
            "index" -> t.sql == null || plainIndex.matches(t.sql)   // an index SQLite made for a key has no SQL of its own
            else -> false
        }
    } ?: false

    /** Tables SQLite itself adds to remember how big the others are. Plain tables with no code, and not part of the app's shape. */
    private val statistics = Regex("sqlite_stat[1-4]")
    private fun own(t: Thing) = !(t.type == "table" && statistics.matches(t.name) && t.sql?.startsWith("CREATE TABLE sqlite_stat") == true)

    /**
     * Whether [file] holds exactly what [fresh] holds: the same tables and indexes, made with the same SQL. [fresh] is a database
     * this build has just made, so this is the whole shape and nothing else: a table missing, an index added (one can make the
     * app's own writes silently drop or replace rows), a rule added to a table, a trigger, a view, anything, and the file is refused.
     * Room's identity hash cannot answer this: it is a line of text inside the same file.
     */
    fun sameThings(file: File, fresh: File): Boolean {
        val a = things(file)?.filter(::own) ?: return false
        val b = things(fresh)?.filter(::own) ?: return false
        return a.size == b.size && a.toSet() == b.toSet()
    }

    /** Whether SQLite finds the file whole: every page readable, and every index holding exactly what its table holds. */
    fun sound(file: File): Boolean = try {
        android.database.sqlite.SQLiteDatabase.openDatabase(file.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("PRAGMA integrity_check", null).use { c -> c.moveToFirst() && c.getString(0) == "ok" && !c.moveToNext() }
        }
    } catch (e: android.database.sqlite.SQLiteException) { false }

    /** The database file and the two files SQLite keeps beside it. */
    fun family(db: File): List<File> = listOf(db, File(db.path + "-wal"), File(db.path + "-shm"))

    /** Copies a database (with its side files) into [dir], replacing an earlier copy of the same name. Returns the copy, or null when there was nothing to copy. */
    fun copyInto(db: File, dir: File, name: String = db.name): File? {
        if (!db.isFile) return null
        dir.mkdirs()
        val copy = File(dir, name)
        family(copy).forEach { it.delete() }
        family(db).zip(family(copy)).forEach { (from, to) -> if (from.isFile) from.copyTo(to, overwrite = true) }
        return copy
    }

    /**
     * Called before a database is opened. If the file on disk is from an older schema version, the app is about to migrate it:
     * a copy is kept first, so a migration that goes wrong can be undone by hand.
     */
    fun keepCopyBeforeUpgrade(db: File, currentVersion: Int, dir: File): File? {
        val onDisk = userVersion(db) ?: return null
        if (onDisk <= 0 || onDisk >= currentVersion) return null
        return keepCopy(db, dir, "v$onDisk")
    }

    /**
     * Keeps a copy of a database (with its side files) in [dir] as "<name>.<tag>", [tag] being a reason followed by a number ("v6"
     * before schema 6 is upgraded, "rules0" before the ledger is first rebuilt with new rules). Only the newest copy for each reason is
     * kept: every older one is a whole earlier ledger left lying in storage. A copy for another reason is never touched. Null when
     * there was nothing to copy or the copy could not be made; a full disk must not stop the app.
     */
    fun keepCopy(db: File, dir: File, tag: String): File? {
        val copy = try { copyInto(db, dir, "${db.name}.$tag") } catch (e: IOException) { null } ?: return null
        val older = Regex(Regex.escape(db.name) + "\\." + Regex.escape(tag.trimEnd { it.isDigit() }) + "[0-9]+(-wal|-shm)?")
        val mine = family(copy).map { it.name }.toSet()
        dir.listFiles().orEmpty().filter { older.matches(it.name) && it.name !in mine }.forEach { it.delete() }
        return copy
    }
}
