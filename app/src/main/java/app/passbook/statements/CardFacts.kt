package app.passbook.statements

import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * What a credit card statement says about itself, read from its own text with exact patterns: nothing is estimated.
 * A field the statement does not print in the expected place stays null.
 */
data class CardFacts(
    val product: String?,               // "Flipkart Axis Bank", from the email subject
    val totalDueMinor: Long?, val minDueMinor: Long?,
    val from: LocalDate?, val to: LocalDate?, val dueDate: LocalDate?, val generated: LocalDate?,
    val limitMinor: Long?, val availableMinor: Long?,
) {
    companion object {
        private val day = DateTimeFormatter.ofPattern("dd/MM/yyyy")
        private const val AMT = """([0-9][0-9,]*\.[0-9]{2})"""
        private const val DATE = """([0-9]{2}/[0-9]{2}/[0-9]{4})"""
        // "11,563.00 Dr 580.00 Dr 15/09/2026 - 13/10/2026 02/11/2026 13/10/2026": total due, minimum due, period, due date, generated.
        private val summary = Regex("""(?m)^\s*$AMT\s*(?:Dr|Cr)?\s+$AMT\s*(?:Dr|Cr)?\s+$DATE\s*-\s*$DATE\s+$DATE\s+$DATE""")
        // "533467******1973 1,50,000.00 1,38,437.00 15,000.00": card number, credit limit, available limit, cash limit.
        private val limits = Regex("""(?m)^\s*[0-9]{4,6}[*xX]+[0-9]{4}\s+$AMT\s+$AMT(?:\s+$AMT)?""")
        private fun money(s: String): Long? = s.replace(",", "").toBigDecimalOrNull()?.movePointRight(2)?.toLong()
        private fun date(s: String): LocalDate? = runCatching { LocalDate.parse(s, day) }.getOrNull()

        fun parse(text: String, subject: String): CardFacts {
            val s = summary.find(text)?.groupValues
            val l = limits.find(text)?.groupValues
            val product = Regex("""(?i)^(.*?)\s+credit card statement""").find(subject.trim())?.groupValues?.get(1)?.trim()?.takeIf { it.length in 3..40 }
            return CardFacts(product, s?.get(1)?.let(::money), s?.get(2)?.let(::money), s?.get(3)?.let(::date), s?.get(4)?.let(::date), s?.get(5)?.let(::date), s?.get(6)?.let(::date),
                l?.get(1)?.let(::money), l?.get(2)?.let(::money))
        }

        fun of(doc: StatementDoc): CardFacts = parse(doc.text.orEmpty().replace('\u000C', '\n'), doc.subject)
    }
}
