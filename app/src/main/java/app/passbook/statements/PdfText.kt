package app.passbook.statements

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.File

/**
 * Plain text loses which column a number was printed in, and many statements print a withdrawal and a deposit
 * the same way in different columns. This stripper finds the table's header line and writes the column after
 * each amount below it: "1,250.00[withdrawal]", "[deposit]" or "[balance]".
 */
private class ColumnStripper : PDFTextStripper() {
    private class Word(val text: String, val x0: Float, val x1: Float)
    private class Column(val name: String, val centre: Float)
    private val line = ArrayList<Word>()
    private var columns: List<Column> = emptyList()
    private val amount = Regex("^[0-9][0-9,]*\\.[0-9]{2}$")

    init { sortByPosition = true }

    override fun writeString(text: String, positions: List<TextPosition>?) {
        // A chunk can hold several words padded apart with spaces ("NAME      250.00"); each is placed by its own characters.
        if (positions.isNullOrEmpty()) { line += Word(text.trim(), -1f, -1f); return }
        val sb = StringBuilder(); var x0 = 0f; var x1 = 0f
        fun close() { if (sb.isNotEmpty()) { line += Word(sb.toString(), x0, x1); sb.setLength(0) } }
        for (p in positions) {
            val u = p.unicode
            if (u.isNullOrBlank()) { close(); continue }
            if (sb.isEmpty()) x0 = p.xDirAdj
            x1 = p.xDirAdj + p.widthDirAdj
            sb.append(u)
        }
        close()
    }
    override fun writeWordSeparator() {}
    override fun writeLineSeparator() { flush(); super.writeLineSeparator() }
    override fun writePageEnd() { flush(); super.writePageEnd() }

    private fun header(): List<Column>? {
        if (line.size > 10 || line.any { amount.matches(it.text.trim()) }) return null
        val found = line.mapNotNull { w ->
            val k = w.text.lowercase().filter { it.isLetter() }
            val name = when { k.startsWith("withdraw") || k == "debit" || k == "debits" -> "withdrawal"; k.startsWith("deposit") || k == "credit" || k == "credits" -> "deposit"; k == "balance" -> "balance"; else -> null }
            if (name == null || w.x0 < 0) null else Column(name, (w.x0 + w.x1) / 2)
        }
        return found.takeIf { f -> f.any { it.name == "withdrawal" } && f.any { it.name == "deposit" } }
    }

    private fun flush() {
        if (line.isEmpty()) return
        val h = header()
        if (h != null) columns = h
        val text = line.joinToString(" ") { w ->
            val t = w.text.trim()
            if (h == null && columns.isNotEmpty() && w.x0 >= 0 && amount.matches(t)) {
                val centre = (w.x0 + w.x1) / 2
                t + "[" + columns.minBy { kotlin.math.abs(it.centre - centre) }.name + "]"
            } else t
        }
        output.write(text)
        line.clear()
    }
}

/** Opens a statement PDF on the phone and returns its text, page by page. The file and its password never leave the device. */
object PdfText {
    sealed interface Result {
        class Pages(val pages: List<String>) : Result
        data object NeedsPassword : Result
        class Failed(val why: String) : Result
    }

    @Volatile private var ready = false
    /** Far more than any statement runs to. A file claiming more is refused before a page is read, rather than tying up every sync. */
    const val MAX_PAGES = 400

    /** Why a PDF of [pages] pages is not read, or null when it is fine. */
    internal fun pageRefusal(pages: Int): String? = if (pages > MAX_PAGES) "The PDF has $pages pages, more than the $MAX_PAGES a statement could have, so it was not read." else null

    /**
     * Runs the PDF reader so that nothing it does can stop the app: a file built to make it recurse forever or run out of memory
     * costs one failed statement. Only a cancelled sync passes through.
     */
    internal fun guarded(block: () -> Result): Result = try { block() }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: InvalidPasswordException) { Result.NeedsPassword }
        catch (e: OutOfMemoryError) { Result.Failed("The PDF is too large to open on the phone.") }
        catch (e: StackOverflowError) { Result.Failed("The PDF is built in a way the phone cannot read.") }
        catch (e: Throwable) { Result.Failed(e.javaClass.simpleName) }

    fun extract(context: Context, file: File, password: String?): Result {
        if (!ready) { PDFBoxResourceLoader.init(context.applicationContext); ready = true }
        return guarded {
            PDDocument.load(file, password.orEmpty()).use { doc ->
                pageRefusal(doc.numberOfPages)?.let { return@guarded Result.Failed(it) }
                val stripper = ColumnStripper()
                val pages = (1..doc.numberOfPages).map { n -> stripper.startPage = n; stripper.endPage = n; stripper.getText(doc) }
                if (pages.all { it.isBlank() }) Result.Failed("The PDF has no readable text (it may be a scanned image).") else Result.Pages(pages)
            }
        }
    }
}
