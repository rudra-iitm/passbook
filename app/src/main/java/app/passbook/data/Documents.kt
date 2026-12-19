package app.passbook.data

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.YearMonth

/**
 * A file the owner put into the app: a payslip, a statement, a tax form, a receipt.
 * The file itself is copied into the app's own storage (`files/documents`), so it stays even if the original is moved or deleted.
 * [txnKey] ties it to one transaction in a way that survives a ledger rebuild (see [RuleKeys.txn]).
 */
@Entity(indices = [Index("txnKey")])
data class Document(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,           // shown name; starts as the file's own name without its extension
    val kind: String,            // DocKind.key
    val mime: String,
    val fileName: String,        // the copy's name inside files/documents
    val sizeBytes: Long,
    val addedAt: Long,
    val forMonth: String?,       // yyyy-MM the document is about, when known
    val txnKey: String?,
    val note: String?,
)

enum class DocKind(val key: String, val label: String, val plural: String) {
    Payslip("payslip", "Payslip", "Payslips"), Statement("statement", "Statement", "Statements"), Tax("tax", "Tax", "Tax"),
    Receipt("receipt", "Receipt", "Receipts"), Insurance("insurance", "Insurance", "Insurance"), Other("other", "Other", "Other");

    companion object { fun of(key: String?): DocKind = entries.firstOrNull { it.key == key } ?: Other }
}

@Dao
interface DocumentDao {
    @Query("SELECT * FROM Document ORDER BY COALESCE(forMonth, '') DESC, addedAt DESC") fun all(): Flow<List<Document>>
    @Query("SELECT * FROM Document ORDER BY id") suspend fun allNow(): List<Document>
    @Query("SELECT * FROM Document WHERE txnKey = :txnKey ORDER BY addedAt") fun forTxn(txnKey: String): Flow<List<Document>>
    @Query("SELECT COUNT(*) FROM Document") fun count(): Flow<Int>
    @Insert suspend fun insert(doc: Document): Long
    @Update suspend fun update(doc: Document)
    @Query("DELETE FROM Document WHERE id = :id") suspend fun delete(id: Long)
}

/** What can be worked out about a file from its name alone. Plain Kotlin, so it can be tested. */
object DocGuess {
    private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

    fun kind(name: String, mime: String = ""): DocKind {
        val n = name.lowercase()
        return when {
            Regex("pay ?slip|salary ?slip|payslip|salary").containsMatchIn(n) -> DocKind.Payslip
            Regex("form ?16|26as|\\bitr|\\bais\\b|\\btds\\b|tax").containsMatchIn(n) -> DocKind.Tax
            Regex("statement|stmt|passbook|\\bcas\\b").containsMatchIn(n) -> DocKind.Statement
            Regex("policy|insurance|premium").containsMatchIn(n) -> DocKind.Insurance
            Regex("receipt|invoice|bill").containsMatchIn(n) || mime.startsWith("image/") -> DocKind.Receipt
            else -> DocKind.Other
        }
    }

    /** "Payslip_Oct_2026.pdf", "2026-10 statement", "stmt 10-2026", "October2026": the month a file says it is about, or null. Never a guess from today's date. */
    fun month(name: String): String? {
        val n = name.lowercase()
        fun ym(year: Int, month: Int) = if (year in 2000..2099 && month in 1..12) YearMonth.of(year, month).toString() else null
        Regex("(?<![0-9])(20[0-9]{2})[-_. ]?(0[1-9]|1[0-2])(?![0-9])").find(n)?.let { m -> ym(m.groupValues[1].toInt(), m.groupValues[2].toInt())?.let { return it } }
        Regex("(?<![0-9])(0[1-9]|1[0-2])[-_. ](20[0-9]{2})(?![0-9])").find(n)?.let { m -> ym(m.groupValues[2].toInt(), m.groupValues[1].toInt())?.let { return it } }
        Regex("(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*[-_. ']*((?:20)?[0-9]{2})(?![0-9])").find(n)?.let { m ->
            val y = m.groupValues[2].toInt().let { if (it < 100) 2000 + it else it }
            ym(y, months.indexOf(m.groupValues[1]) + 1)?.let { return it }
        }
        return null
    }

    /** "Payslip_Oct_2026.pdf" -> "Payslip Oct 2026": the file's name as a title. */
    fun title(name: String): String = name.substringBeforeLast('.', name).replace(Regex("[_]+"), " ").replace(Regex("\\s+"), " ").trim().take(80).ifEmpty { "Document" }

    /** A valid "yyyy-MM" typed by the owner, or null. An empty field means "no month". */
    fun typedMonth(text: String): String? = runCatching { YearMonth.parse(text.trim()).toString() }.getOrNull()
}

/** Keeping the files themselves: copying them in, opening them, removing them. */
object DocumentFiles {
    /** Larger than any payslip or statement; a file above this is refused rather than quietly filling the phone and every backup. */
    const val MAX_BYTES = 25L * 1024 * 1024
    /** The file provider's name, from the app's own id ("app.passbook.files" in the release build), as the manifest names it. */
    fun authority(context: android.content.Context): String = context.packageName + ".files"

    class TooLarge : IOException("That file is larger than 25 MB.")
    class NotAllowed : IOException("Only PDFs and pictures can be added.")

    fun dir(context: Context): File = File(context.filesDir, "documents").apply { mkdirs() }
    /**
     * The stored copy of [doc], or a path that does not exist when its recorded name is not a plain file name in the documents folder.
     * A restored database comes from a file anyone could have edited, so its names are never trusted to stay inside the folder.
     */
    fun file(context: Context, doc: Document): File { val dir = dir(context); return inside(dir, doc.fileName) ?: File(dir, "missing") }

    /** "12.pdf": no folder separators, no "." or "..", nothing that is not a character of a name. */
    fun plainName(name: String): Boolean = name.isNotEmpty() && name != "." && name != ".." && name.length <= 128 && name.none { it == '/' || it == '\\' || it == '\u0000' || it.isISOControl() }

    /** [name] inside [dir], or null when it is not a plain name or (through a link) its real path leaves [dir]. Plain Kotlin, so it is tested. */
    internal fun inside(dir: File, name: String): File? {
        if (!plainName(name)) return null
        val root = dir.canonicalFile
        val f = File(root, name).canonicalFile
        return f.takeIf { it.parentFile == root }
    }

    private fun extension(mime: String, name: String): String = when {
        mime == "application/pdf" -> "pdf"; mime == "image/jpeg" -> "jpg"; mime == "image/png" -> "png"; mime == "image/webp" -> "webp"; mime == "image/heic" || mime == "image/heif" -> "heic"
        else -> name.substringAfterLast('.', "").lowercase().filter { it.isLetterOrDigit() }.take(5).ifEmpty { "bin" }
    }

    /**
     * Copies the file the owner picked into the app and records it. The kind and month are read from its name; both can be changed afterwards.
     * Nothing is recorded unless the whole file arrived.
     */
    suspend fun add(context: Context, dao: DocumentDao, uri: Uri, kind: DocKind? = null, txnKey: String? = null): Document = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        var name = "Document"
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst() && !c.isNull(0)) name = c.getString(0) }
        val mime = resolver.getType(uri).orEmpty()
        if (mime != "application/pdf" && !mime.startsWith("image/")) throw NotAllowed()
        val temp = File(dir(context), "incoming-${System.nanoTime()}.tmp")
        try {
            var total = 0L
            (resolver.openInputStream(uri) ?: throw IOException("The file could not be opened.")).use { input ->
                temp.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer); if (n < 0) break
                        total += n
                        if (total > MAX_BYTES) throw TooLarge()
                        out.write(buffer, 0, n)
                    }
                }
            }
            val draft = Document(title = DocGuess.title(name), kind = (kind ?: DocGuess.kind(name, mime)).key, mime = mime, fileName = temp.name, sizeBytes = total,
                addedAt = System.currentTimeMillis(), forMonth = DocGuess.month(name), txnKey = txnKey, note = null)
            val id = dao.insert(draft)
            val kept = File(dir(context), "$id.${extension(mime, name)}")
            if (!temp.renameTo(kept)) { dao.delete(id); throw IOException("The file could not be saved.") }
            draft.copy(id = id, fileName = kept.name).also { dao.update(it) }
        } finally { temp.delete() }
    }

    suspend fun remove(context: Context, dao: DocumentDao, doc: Document) = withContext(Dispatchers.IO) { dao.delete(doc.id); file(context, doc).delete(); Unit }

    /** Hands the file to whatever app on the phone shows PDFs or pictures. False when there is none, or the file is missing. */
    fun open(context: Context, doc: Document): Boolean {
        val f = file(context, doc)
        if (!f.isFile) return false
        val uri = FileProvider.getUriForFile(context, authority(context), f)
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, doc.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        return try { context.startActivity(view); true } catch (e: ActivityNotFoundException) { false }
    }
}
