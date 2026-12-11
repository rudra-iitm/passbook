package app.passbook.statements

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.util.Locale

/**
 * What a card statement says about itself, found by the words it prints beside each figure: "Total Amount Due", "Minimum Amount
 * Due", "Payment Due Date", "Credit Limit", "Available Credit Limit", "Statement Date". Issuers lay these out differently but
 * name them alike, so this reads a statement from any of them, where [CardFacts]' exact patterns know one layout.
 *
 * Two layouts are read. A label with its figure after it on the same line ("Payment Due Date : 02 Nov 2026"). And a row of
 * labels with the row of figures beneath it, taken only when the figures on that row are exactly as many as the labels ask for,
 * amounts for amounts and dates for dates, so a figure is never handed to the wrong label. Nothing is worked out or estimated: a
 * field whose figure is not found in one of these two ways stays empty.
 */
object CardLabels {
    enum class Field(val isDate: Boolean) { TotalDue(false), MinDue(false), DueDate(true), Limit(false), Available(false), CashLimit(false), StatementDate(true) }

    // Longest wording first within the pattern, so "Minimum Amount Due" is never read as "Amount Due".
    private val labels: List<Pair<Field, String>> = listOf(
        Field.MinDue to """min(?:imum)?\.?\s+(?:amount\s+|payment\s+)?due|minimum\s+amt\.?\s+due""",
        Field.TotalDue to """total\s+(?:amount\s+|payment\s+|amt\.?\s+)?dues?|amount\s+due""",
        Field.DueDate to """payment\s+due\s+date|due\s+date|pay\s+by(?:\s+date)?""",
        Field.CashLimit to """(?:available\s+)?cash\s+limit""",
        Field.Available to """available\s+(?:credit\s+)?limit|available\s+credit""",
        Field.Limit to """(?:total\s+)?credit\s+limit""",
        Field.StatementDate to """statement\s+(?:generation\s+)?date|statement\s+generated\s+on""",
    )
    private val anyLabel = Regex(labels.joinToString("|") { "(${it.second})" }, RegexOption.IGNORE_CASE)
    private fun fieldOf(m: MatchResult): Field = labels[(1..labels.size).first { m.groups[it] != null } - 1].first

    private const val AMOUNT = """[0-9][0-9,]*\.[0-9]{2}"""
    private const val DATE = """[0-9]{1,2}[/-][0-9]{1,2}[/-][0-9]{2,4}|[0-9]{1,2}[ -][A-Za-z]{3,9}[ ,-]{1,2}[0-9]{2,4}|[A-Za-z]{3,9} [0-9]{1,2}, ?[0-9]{4}"""
    private val amount = Regex("(?<![0-9.,])$AMOUNT(?![0-9])")
    private val date = Regex("(?<![0-9A-Za-z])(?:$DATE)(?![0-9])")
    private val value = Regex("(?<![0-9A-Za-z.,])(?:($DATE)|($AMOUNT))(?![0-9])")

    private val forms = listOf("d/M/uuuu", "d-M-uuuu", "d/M/uu", "d-M-uu", "d MMM uuuu", "d-MMM-uuuu", "d MMM uu", "d-MMM-uu", "d MMMM uuuu", "d MMM, uuuu", "d MMMM, uuuu", "MMM d, uuuu", "MMMM d, uuuu", "MMM d,uuuu")
        .map { DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(it).toFormatter(Locale.ENGLISH).withResolverStyle(java.time.format.ResolverStyle.STRICT) }
    fun day(s: String): LocalDate? = s.trim().replace(Regex("\\s+"), " ").let { t -> forms.firstNotNullOfOrNull { f: DateTimeFormatter -> runCatching { LocalDate.parse(t, f) }.getOrNull() } }?.takeIf { it.year in 2000..2100 }
    fun money(s: String): Long? = s.replace(",", "").toBigDecimalOrNull()?.movePointRight(2)?.toLong()

    /** Each field's figure as printed, by the first place it is found. */
    fun read(text: String): Map<Field, String> {
        val found = LinkedHashMap<Field, String>()
        val lines = text.lines()
        for ((i, line) in lines.withIndex()) {
            val marks = anyLabel.findAll(line).toList()
            if (marks.isEmpty()) continue
            // A figure after its own label, before the next label on the line.
            var inline = 0
            marks.forEachIndexed { k, m ->
                val field = fieldOf(m)
                val rest = line.substring(m.range.last + 1, marks.getOrNull(k + 1)?.range?.first ?: line.length)
                val v = (if (field.isDate) date else amount).find(rest)?.value
                if (v != null) { inline++; found.putIfAbsent(field, v) }
            }
            if (inline > 0) continue
            // A row of labels with nothing after any of them: the figures are on the next line that has any.
            val below = lines.drop(i + 1).take(3).firstOrNull { value.containsMatchIn(it) } ?: continue
            if (anyLabel.containsMatchIn(below)) continue
            val values = value.findAll(below).toList()
            val dates = values.filter { it.groups[1] != null }.map { it.value }; val amounts = values.filter { it.groups[2] != null }.map { it.value }
            val fields = marks.map(::fieldOf)
            if (dates.size != fields.count { it.isDate } || amounts.size != fields.count { !it.isDate }) continue
            var d = 0; var a = 0
            fields.forEach { f -> found.putIfAbsent(f, if (f.isDate) dates[d++] else amounts[a++]) }
        }
        return found
    }
}
