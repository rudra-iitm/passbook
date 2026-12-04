package app.passbook.statements

import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/** What the reader said about one part of a statement, as text exactly as it answered. */
data class ParsedRow(
    val date: String, val description: String, val amount: String, val direction: String, val balance: String = "",
    val reference: String = "", val payee: String = "", val mode: String = "", val category: String = "",
)
data class ParsedPart(
    val institution: String = "", val accountKind: String = "", val last4: String = "", val periodFrom: String = "", val periodTo: String = "",
    val opening: String = "", val closing: String = "", val rows: List<ParsedRow> = emptyList(),
)

/** A row that passed the check against the statement's text. [amountMinor] is not signed yet. */
data class CheckedRow(
    val day: LocalDate, val amountMinor: Long, val out: Boolean, val balanceMinor: Long?, val description: String,
    val reference: String?, val payee: String?, val mode: String?, val category: String?,
    val byColumn: Boolean = false,   // the direction was read off the column the amount is printed in
)

data class SignedRow(val row: CheckedRow, val amountMinor: Long, val chained: Boolean)

data class Assembled(val rows: List<SignedRow>, val openingMinor: Long?, val closingMinor: Long?, val balanced: Boolean?)

/**
 * Nothing the reader says about a statement is taken on trust.
 *  - Each row's amount and date must be printed in the part of the statement it was read from.
 *  - Where the statement prints a running balance, the balance decides whether a row is money in or out.
 *  - Opening balance plus every row must equal the closing balance; a statement that fails this is marked, not hidden.
 */
object StatementCheck {
    private val forms = listOf("dd-MM-yyyy", "dd/MM/yyyy", "dd-MM-yy", "dd/MM/yy", "dd.MM.yyyy", "dd MMM yyyy", "dd-MMM-yyyy", "dd MMM yy", "dd-MMM-yy", "dd/MMM/yyyy", "dd MMM, yyyy", "MMM dd, yyyy", "dd MMM", "dd-MMM", "d MMM yyyy", "yyyy-MM-dd")
        .map { DateTimeFormatter.ofPattern(it, Locale.ENGLISH) }

    /** Pages grouped into parts small enough for one request, never splitting a page. */
    fun parts(pages: List<String>, limit: Int = 6000): List<String> {
        val out = mutableListOf<StringBuilder>()
        for (page in pages) {
            if (page.isBlank()) continue
            if (out.isEmpty() || (out.last().isNotEmpty() && out.last().length + page.length > limit)) out += StringBuilder()
            out.last().append(page).append('\n')
        }
        return out.map { it.toString() }
    }

    private val currency = Regex("(?i)^(?:inr|rs)\\.?\\s*|\\s*(?:inr|rs)\\.?$")
    private val side = Regex("(?i)\\s*\\b(?:cr|dr)\\.?$")

    /**
     * An amount as statements print it: "Rs. 1,234.00", "Rs.1,23,456.78", "INR 1,234", "₹1,234.5", "1,234.00 Cr". Cr and Dr are dropped
     * (the column or the running balance says which way it went); "(1,234.00)" and "-1,234.00" are negative.
     */
    fun money(s: String): Long? {
        var t = s.replace(Regex("\\[[a-z]+]"), "").replace(",", "").replace("₹", "").trim().replace(side, "").replace(currency, "").trim()
        val bracketed = t.length > 2 && t.startsWith("(") && t.endsWith(")")
        if (bracketed) t = t.substring(1, t.length - 1).trim()
        val v = t.toBigDecimalOrNull() ?: return null
        if (v.scale() > 2) return null
        return v.movePointRight(2).toLong().let { if (bracketed) -it else it }
    }

    private fun flat(text: String) = text.replace(",", "").replace(Regex("[\\s\\u00A0]+"), " ").lowercase()

    private fun numberIn(minor: Long, flat: String): Boolean {
        val v = BigDecimal(abs(minor)).movePointLeft(2)
        val shapes = setOf(v.setScale(2).toPlainString(), v.stripTrailingZeros().toPlainString())
        return shapes.any { Regex("(?<![0-9.])" + Regex.escape(it) + "(?![0-9])").containsMatchIn(flat) }
    }

    private fun dateIn(day: LocalDate, flat: String): Boolean = forms.any { flat.contains(it.format(day).lowercase()) }

    /** A row is kept only if its date and amount are printed in [text]. [earliest]..[latest] bound what a sensible date is. */
    fun check(row: ParsedRow, text: String, earliest: LocalDate, latest: LocalDate, why: (String) -> Unit = {}): CheckedRow? {
        val written = row.date.trim()
        val day = forms.firstNotNullOfOrNull { f -> runCatching { LocalDate.parse(written, f) }.getOrNull() }
            ?: runCatching { LocalDate.parse(written.take(10)) }.getOrNull() ?: return null.also { why("date not understood") }
        if (day < earliest || day > latest) return null.also { why("date out of range ($written)") }
        val amount = money(row.amount)?.takeIf { it > 0 } ?: return null.also { why("amount not understood") }
        val f = flat(text)
        if (!numberIn(amount, f)) return null.also { why("amount not printed") }
        if (!dateIn(day, f)) return null.also { why("date not printed") }
        var balance = money(row.balance)?.takeIf { numberIn(it, f) }
        // Where the text carries column tags, the line with this date and amount says which way the money went.
        val shapes = BigDecimal(amount).movePointLeft(2).let { setOf(it.setScale(2).toPlainString(), it.stripTrailingZeros().toPlainString()) }
        val tags = HashSet<String>(); var tagged: Long? = null; var lines = 0
        for (line in text.lineSequence()) {
            val l = line.replace(",", "").lowercase()
            if (forms.none { l.contains(it.format(day).lowercase()) }) continue
            val hit = shapes.firstNotNullOfOrNull { Regex("(?<![0-9.])" + Regex.escape(it) + "\\[(withdrawal|deposit)]").find(l) } ?: continue
            tags += hit.groupValues[1]; lines++
            tagged = Regex("([0-9]+\\.[0-9]{2})\\[balance]").find(l)?.groupValues?.get(1)?.let(::money)
        }
        val byColumn = tags.size == 1
        if (byColumn && lines == 1 && tagged != null) balance = tagged
        val description = row.description.replace(Regex("\\s+"), " ").trim().take(240)
        if (description.isEmpty()) return null.also { why("no description") }
        val out = if (byColumn) tags.first() == "withdrawal" else !row.direction.trim().equals("in", ignoreCase = true)
        return CheckedRow(day, amount, out, balance, description.replace(Regex("\\[(withdrawal|deposit|balance)]"), ""),
            row.reference.trim().ifEmpty { null }, row.payee.trim().ifEmpty { null }, row.mode.trim().uppercase().ifEmpty { null }, row.category.trim().ifEmpty { null }, byColumn)
    }

    /**
     * Signs the rows and checks the totals.
     * For a bank account balances are as printed. For a card, what is owed is negative, so a purchase lowers the balance like any spend:
     * [opening] is the previous amount due and [closing] the total amount due, both as printed (positive).
     */
    fun assemble(card: Boolean, checked: List<CheckedRow>, opening: Long?, closing: Long?): Assembled {
        if (card) {
            val rows = checked.map { SignedRow(it, if (it.out) -it.amountMinor else it.amountMinor, false) }
            val open = opening?.let { -it }; val close = closing?.let { -it }
            val balanced = if (open != null && close != null) open + rows.sumOf { it.amountMinor } == close else null
            return Assembled(rows, open, close, balanced)
        }
        var list = checked
        // Some statements list the newest row first. The running balance tells which way the rows run.
        fun fits(l: List<CheckedRow>) = (1 until l.size).count { i -> val a = l[i - 1].balanceMinor; val b = l[i].balanceMinor; a != null && b != null && abs(b - a) == l[i].amountMinor }
        if (list.size > 1 && fits(list.reversed()) > fits(list)) list = list.reversed()

        val rows = ArrayList<SignedRow>(list.size)
        // An opening balance that does not lead into the first row is either misread or proof that rows before it were lost. The
        // rows still sign one another by their own balances, but the check is made against the printed opening: a statement with its
        // first rows missing must never "add up", because a statement that adds up decides which alerts are not counted.
        // Only when no opening is printed at all is one worked out from the first row.
        val first = list.firstOrNull()
        val usable = opening?.takeIf { first?.balanceMinor == null || abs(first.balanceMinor - it) == first.amountMinor }
        var previous: Long? = usable
        var derivedOpening = opening
        for ((i, r) in list.withIndex()) {
            val b = r.balanceMinor
            val proved = previous != null && b != null && abs(b - previous) == r.amountMinor
            val signed = if (proved) b - previous else if (r.out) -r.amountMinor else r.amountMinor
            rows += SignedRow(r, signed, proved || r.byColumn)
            if (i == 0 && derivedOpening == null && b != null) derivedOpening = b - signed
            previous = b ?: previous?.plus(signed)
        }
        val close = closing ?: list.lastOrNull()?.balanceMinor
        val balanced = if (derivedOpening != null && close != null && rows.isNotEmpty()) derivedOpening + rows.sumOf { it.amountMinor } == close else null
        return Assembled(rows, derivedOpening, close, balanced)
    }
}
