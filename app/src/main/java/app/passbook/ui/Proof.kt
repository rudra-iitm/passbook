package app.passbook.ui

import app.passbook.data.Account
import app.passbook.statements.StatementDoc
import app.passbook.statements.Statements
import java.time.LocalDate
import java.time.ZoneId

/**
 * Which statements belong to which account, and what they prove. One place, so the account page, Ledger health, Home and the
 * statement proof page always say the same thing about the same statements.
 */
object Proof {
    /** A statement is an account's when its kind matches and its last digits do (or, when it prints none, its bank's name does). */
    fun belongs(a: Account, d: StatementDoc): Boolean =
        d.accountKind == a.kind && (d.last4?.takeIf { it.isNotEmpty() }?.let { l -> a.masked.endsWith(l) || l.endsWith(a.masked) }
            ?: (d.institution != null && a.name.startsWith(d.institution)))

    /** Read statements of [a], newest period first. */
    fun docsFor(a: Account, docs: List<StatementDoc>): List<StatementDoc> =
        docs.filter { it.status == StatementDoc.READ && it.filename.isNotEmpty() && belongs(a, it) }.sortedByDescending { it.periodTo ?: "" }

    /** The last day a statement of [a] that adds up reaches, or null. */
    fun addsUpTo(a: Account, docs: List<StatementDoc>): LocalDate? =
        docsFor(a, docs).filter { it.balanced == true }.mapNotNull { it.periodTo?.let { t -> runCatching { LocalDate.parse(t) }.getOrNull() } }.maxOrNull()

    /** Statements whose own totals do not add up, by how much: closing less (opening plus every row). [rowTotals] is per document. */
    fun gapMinor(d: StatementDoc, rowTotal: Long?): Long? {
        val open = d.openingMinor ?: return null; val close = d.closingMinor ?: return null
        return close - (open + (rowTotal ?: return null))
    }

    fun shut(docs: List<StatementDoc>): List<StatementDoc> = docs.filter { it.filename.isNotEmpty() && (it.status == StatementDoc.LOCKED || it.status == StatementDoc.WRONG) }
    fun waiting(docs: List<StatementDoc>): List<StatementDoc> = docs.filter { it.filename.isNotEmpty() && it.status == StatementDoc.TEXT && it.accountKind != Statements.HOLDINGS }

    /** "Kaveri Bank" from an account or a statement, for a line that names it. */
    fun bankName(d: StatementDoc, accounts: List<Account>): String =
        accounts.firstOrNull { belongs(it, d) }?.let(::bankOf) ?: d.institution ?: d.sender.substringAfter("@").substringBefore(".")

    /** What Home says under net worth about the statements. Never a percentage, never "0". */
    sealed interface Line {
        /** Nothing has been checked against a statement yet. */
        data object NotChecked : Line
        /**
         * [covered] of [of] accounts have a statement that adds up, the newest reaching [to] for all of them; [gaps] stretches before
         * that no statement speaks for ([Coverage.reach]), so "to [to]" is never said as if cover were unbroken.
         */
        data class AddsUp(val covered: Int, val of: Int, val to: LocalDate, val gaps: Int = 0) : Line
        /** A statement was read and does not add up. */
        data class Off(val bank: String, val month: String, val gapMinor: Long?) : Line
        /** Statements that cannot be opened until the owner gives their password. */
        data class Locked(val count: Int) : Line
    }

    private val shortMonth = java.time.format.DateTimeFormatter.ofPattern("MMM", java.util.Locale.ENGLISH)

    /**
     * The line, from the statements read and the coverage the Sources page draws ([Coverage.perAccount]). Something wrong wins over
     * something fine: a statement that is off, then one that is locked, then how far the ones that add up reach, and with how many gaps.
     */
    fun line(accounts: List<Account>, docs: List<StatementDoc>, rowTotals: Map<String, Long>, coverage: Map<Account, Coverage.Result>?): Line {
        val off = docs.filter { it.status == StatementDoc.READ && it.balanced == false && it.accountKind != Statements.HOLDINGS }.maxByOrNull { it.periodTo ?: "" }
        if (off != null) return Line.Off(bankName(off, accounts), off.periodTo?.let { runCatching { LocalDate.parse(it).format(shortMonth) }.getOrNull() } ?: "a statement", gapMinor(off, rowTotals[off.id])?.let(Math::abs))
        val locked = shut(docs)
        if (locked.isNotEmpty()) return Line.Locked(locked.size)
        val counted = accounts.filter { it.kind == "bank" || it.kind == "card" }
        val reaches = counted.mapNotNull { a -> coverage?.get(a)?.let(Coverage::reach) }
        if (reaches.isEmpty()) return Line.NotChecked
        return Line.AddsUp(reaches.size, counted.size, reaches.minOf { it.to }, reaches.sumOf { it.gaps })
    }

    private fun gaps(n: Int) = when (n) { 0 -> ""; 1 -> " · 1 gap"; else -> " · $n gaps" }

    /** "Adds up to your bank statements · to 30 Nov", "2 of 3 accounts add up · to 31 Oct · 4 gaps". */
    fun words(l: Line.AddsUp): String = (if (l.covered == l.of) "Adds up to your bank statements" else "${l.covered} of ${l.of} accounts add up") + " · to ${l.to.short()}" + gaps(l.gaps)

    /** The account page's word for how far its statements that add up reach: "Confirmed to 30 Nov · 2 gaps", or null. */
    fun confirmed(r: Coverage.Reach?): String? = r?.let { "Confirmed to ${it.to.short()}" + gaps(it.gaps) }
}
