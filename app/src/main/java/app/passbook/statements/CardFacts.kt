package app.passbook.statements

import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * What a credit card statement says about itself, read from its own text: nothing is estimated. The one layout known exactly
 * is read by exact patterns. Any other issuer's is read by the words it prints beside each figure ([CardLabels]), so the amount
 * due, the due date and the limit are known whichever bank the card is from. A field found neither way stays null.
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
            // What the exact patterns did not find is looked for by its label. The exact reading, where there is one, always stands.
            val by = if (s != null && l != null) emptyMap() else CardLabels.read(text)
            fun amount(f: CardLabels.Field) = by[f]?.let(CardLabels::money)
            fun day(f: CardLabels.Field) = by[f]?.let(CardLabels::day)
            val total = if (s != null) s[1].let(::money) else amount(CardLabels.Field.TotalDue)
            // A minimum due above the total, or an available limit above the limit, is a figure read from the wrong place.
            val min = (if (s != null) s[2].let(::money) else amount(CardLabels.Field.MinDue))?.takeIf { total == null || it <= total }
            val limit = if (l != null) l[1].let(::money) else amount(CardLabels.Field.Limit)
            val available = (if (l != null) l[2].let(::money) else amount(CardLabels.Field.Available))?.takeIf { limit == null || it <= limit }
            return CardFacts(product, total, min, s?.get(3)?.let(::date), s?.get(4)?.let(::date), if (s != null) s[5].let(::date) else day(CardLabels.Field.DueDate),
                if (s != null) s[6].let(::date) else day(CardLabels.Field.StatementDate), limit, available)
        }

        /**
         * A statement's facts. Where its text does not print its period in the one layout known exactly, the period is the one
         * the statement was read as covering, and failing that it ends on the day the statement was made.
         */
        fun of(doc: StatementDoc): CardFacts = parse(doc.text.orEmpty().replace('\u000C', '\n'), doc.subject).let { f ->
            fun stored(s: String?) = s?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            f.copy(from = f.from ?: stored(doc.periodFrom), to = f.to ?: stored(doc.periodTo) ?: f.generated)
        }
    }
}
