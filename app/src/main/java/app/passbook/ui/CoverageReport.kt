package app.passbook.ui

import app.passbook.data.SenderSummary
import app.passbook.gmail.Institutions
import app.passbook.statements.StatementDoc
import app.passbook.statements.Statements
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * How well Passbook read this phone's mail, as counts only, so a beta tester can send it with none of their amounts, names or account numbers in it.
 *
 * Per bank: emails read as a payment, balance or fund order; emails that looked like an alert and were read as nothing (the misses);
 * the bank's other mail (offers, codes, statement emails), which is stored but is not an alert; and emails not read yet. Then
 * statements that add up, do not, give no totals to check, are locked, or are not read. No amount, payee, account number, email address, subject or email text is in
 * it. A bank is named only by [Institutions.of] on the sender's address, or for a statement added by hand by the known bank chosen for
 * it (never by what a reader or a model wrote), and every sender it does not know is counted under [OTHER]. Plain Kotlin, so what it can and cannot contain is tested.
 */
object CoverageReport {
    /** Above the report on its sheet: what it is for, and what is left out, by name. */
    const val ABOUT = "How well Passbook read your bank mail, as counts only. It tells the developer which banks fail, without any of your amounts, names or account numbers. Below is all of it; nothing is added when you share it."
    const val OTHER = "Other senders"

    data class Bank(
        val name: String,
        val emails: Int = 0, val read: Int = 0, val missed: Int = 0, val other: Int = 0, val notYet: Int = 0,
        val statements: Int = 0, val addUp: Int = 0, val off: Int = 0, val unchecked: Int = 0, val locked: Int = 0, val notRead: Int = 0,
        val holdings: Int = 0,
    ) {
        /**
         * Alerts read, out of 100, rounded: of the emails that were read as something or looked like an alert and were not, how many
         * were read. The bank's other mail is no part of it. Null when there was no alert to read.
         */
        val readShare: Int? get() = if (read + missed == 0) null else Math.round(100.0 * read / (read + missed)).toInt()
    }

    fun banks(senders: List<SenderSummary>, docs: List<StatementDoc>): List<Bank> {
        val by = LinkedHashMap<String, Bank>()
        fun bank(name: String) = by.getOrPut(name) { Bank(name) }
        for (s in senders) {
            val b = bank(Institutions.of(s.sender) ?: OTHER)
            val read = s.txns + s.balances + s.funds
            by[b.name] = b.copy(
                emails = b.emails + s.total, read = b.read + read, missed = b.missed + s.missed, notYet = b.notYet + s.unread,
                other = b.other + (s.total - read - s.missed - s.unread).coerceAtLeast(0),
            )
        }
        for (d in docs) {
            val b = bank(bankOf(d))
            by[b.name] = when {
                d.status == StatementDoc.LOCKED || d.status == StatementDoc.WRONG -> b.copy(statements = b.statements + 1, locked = b.locked + 1)
                d.status != StatementDoc.READ -> b.copy(statements = b.statements + 1, notRead = b.notRead + 1)
                d.accountKind == "holdings" -> b.copy(statements = b.statements + 1, holdings = b.holdings + 1)
                d.balanced == true -> b.copy(statements = b.statements + 1, addUp = b.addUp + 1)
                d.balanced == false -> b.copy(statements = b.statements + 1, off = b.off + 1)
                else -> b.copy(statements = b.statements + 1, unchecked = b.unchecked + 1)
            }
        }
        return by.values.sortedWith(compareBy<Bank> { it.name == OTHER }.thenByDescending { it.emails + it.statements }.thenBy { it.name })
    }

    /**
     * A statement's bank: from its sender's address, or, for one the owner added by hand, the bank they chose for it, but only when that
     * is a bank this build knows by name (the choice is an account's name, which the owner may have typed).
     */
    private fun bankOf(d: StatementDoc): String = Institutions.of(d.sender)
        ?: d.institution?.takeIf { d.sender == Statements.ADDED && (it in Institutions.exactly || it in Institutions.generally) } ?: OTHER

    /** How this build reads a bank's alerts and statements, in the words the Welcome page uses. Empty for [OTHER]. */
    fun readers(name: String): String = when (name) {
        OTHER -> ""
        else -> listOf(
            when (name) { in Institutions.exactly -> "exact alert reader"; in Institutions.generally -> "general alert reader"; else -> "no alert reader" },
            if (name in Statements.onPhoneBanks) "statements checked on this phone" else "statements checked only with a Gemini key",
        ).joinToString(" · ")
    }

    private val day = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK)

    /**
     * The text shown in full before it is shared. [gemini]: a Gemini key is saved, so that reader may have read some of it.
     * [sample]: the counts are of the app's sample ledger, which the report then says so it is never taken for a real phone's.
     */
    fun text(banks: List<Bank>, version: String, android: String, today: LocalDate, gemini: Boolean, sample: Boolean = false): String = buildString {
        appendLine("Passbook coverage report")
        appendLine("Version $version · Android $android · ${today.format(day)}")
        appendLine("Counts only: no amounts, names, account numbers, addresses or email text.")
        appendLine("Email reader: ${if (gemini) "this phone's rules, and Gemini with the tester's own key" else "this phone only"}")
        if (sample) appendLine("Sample data: these are counts of the app's sample ledger, not of anyone's mail.")
        if (banks.isEmpty()) { appendLine(); append("No bank emails or statements yet."); return@buildString }
        for (b in banks) {
            appendLine()
            val how = readers(b.name)
            appendLine(if (how.isEmpty()) b.name else "${b.name} · $how")
            // The text of mail from a sender this build does not know is not kept, so there is nothing to read or miss.
            if (b.name == OTHER) appendLine("  Emails: ${b.emails}. Their text is not kept, so none are read.")
            else {
                appendLine("  Emails: ${b.emails}. Read as a payment, balance or fund order: ${b.read}. Looked like an alert but read as nothing: ${b.missed}. Other mail: ${b.other}. Not read yet: ${b.notYet}.")
                b.readShare?.let { appendLine("  Alerts read: $it%.") }
            }
            append("  Statements: ${b.statements}.")
            if (b.statements > 0) {
                append(" Add up: ${b.addUp}. Do not add up: ${b.off}. No totals to check: ${b.unchecked}. Locked: ${b.locked}. Not read: ${b.notRead}.")
                if (b.holdings > 0) append(" Fund holdings: ${b.holdings}.")
            }
            appendLine()
        }
    }.trimEnd()
}
