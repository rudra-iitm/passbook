package app.passbook.statements

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatterBuilder
import java.time.format.ResolverStyle
import java.util.Locale
import kotlin.math.abs

/**
 * Canara Bank's "e-Pass Sheet", read on the phone from the text pdfbox takes out of the PDF. Nothing is sent anywhere and nothing is
 * guessed: every figure is copied as printed and parsed exactly, and the statement is said to add up only when every check below holds.
 *
 * What the text looks like. One account, one period, one to three pages with no header repeated between pages. Each transaction has
 * exactly one money line, "dd-MMM-yyyy <amount> <balance>" (older sheets: a two-digit year, and column tags such as "40.00[withdrawal]"
 * where pdfbox found the column header). The narration wraps onto the lines before and after the money line, because the PDF centres the
 * date in its cell; a short row can print its narration on the money line itself ("06-Jul-2026 NEFT SC Cheque No.:0 18.00 22930.17").
 * The current layout prints no debit or credit column, so which way the money went comes from the running balance.
 *
 * When the statement adds up ([Parsed.balanced]):
 *  - every row leads on from the balance before it: |balance - previous balance| = amount, exactly, starting from the opening balance;
 *  - the way the balance moved agrees with the row's column tag and with its own words (UPI/DR/, NEFT CR-, ...) wherever they say;
 *  - the last balance is the printed closing balance (with no rows, opening equals closing);
 *  - the debit and credit counts equal the printed Dr Count and Cr Count;
 *  - the debits and credits each sum exactly to the printed Dr Amount and Cr Amount. The footer prints a total with its paise when it
 *    has any ("121307.55") and without them when it is whole rupees ("105693" for 1,05,693.00): the same footer shows both forms, and
 *    a value-dependent format can only be one that drops ".00". So a total printed without decimals is compared exactly, as whole rupees;
 *    a sum with paise against it does not add up, whether the paise were cut (truncation) or rounded;
 *  - every row is dated inside the printed period, and no line that starts with a date fails to read as a money line.
 * A row whose direction the balance does not prove takes it from its column tag or its own words when they say, else it has none
 * ([Row.amountMinor] is null) and is never given one.
 */
object CanaraPassSheet {
    data class Row(
        /** 1-based, in printed order. */
        val number: Int,
        /** The posting date printed on the money line. */
        val day: LocalDate,
        /** The amount as printed, never signed. */
        val printedMinor: Long,
        /** Signed like the ledger (negative is money out); null when nothing printed proves which way it went. */
        val amountMinor: Long?,
        val balanceMinor: Long,
        /** The narration's lines joined with a space, as printed. */
        val description: String,
        val payee: String?,
        val reference: String?,
        val mode: String,
        val category: String?,
        /** The moment of the payment printed inside the narration, which can be the day before [day]. */
        val at: LocalDateTime?,
        /** True when the running balance proved the direction. */
        val chained: Boolean,
    )

    data class Parsed(
        val from: LocalDate, val to: LocalDate,
        /** The account number as printed, and its last four digits. */
        val account: String, val last4: String,
        val openingMinor: Long?, val closingMinor: Long?,
        val drCount: Int?, val crCount: Int?, val drMinor: Long?, val crMinor: Long?,
        val rows: List<Row>,
        val balanced: Boolean,
        /** Which check failed first, and where; null when [balanced]. */
        val why: String?,
    )

    private const val AMT = "-?[0-9][0-9,]*\\.[0-9]{2}"
    private const val DATE = "\\d{2}-[A-Za-z]{3}-(?:\\d{4}|\\d{2})"
    private val title = Regex("(?i)\\be-?\\s?pass\\s?sheet\\b")
    private val period = Regex("(?i)Report is generated for the period from ($DATE) to ($DATE)")
    private val accountNo = Regex("(?i)Account Number\\s*:\\s*(\\d{6,20})\\b")
    private val openingLine = Regex("(?i)^(?:Opening Balance|OPENING_BALANCE)\\s+($AMT)(?:\\[[a-z]+])?$")
    private val footerOpening = Regex("(?i)^Opening Balance\\s*:\\s*($AMT)")
    private val closing = Regex("(?i)Closing Balance\\s*:\\s*($AMT)")
    private val footerStart = Regex("(?i)^(?:Total\\s*:|Opening Balance\\s*:|Closing Balance\\s*:|UNLESS THE CONSTITUENT|COMPUTER OUTPUT|-+\\s*End of Statement)")
    private fun count(side: String) = Regex("(?i)\\b$side Count\\s*:\\s*(\\d+)")
    private fun total(side: String) = Regex("(?i)\\b$side Amount\\s*:\\s*(-?[0-9][0-9,]*(?:\\.[0-9]{1,2})?)")
    private val moneyLine = Regex("^($DATE)\\s+(?:(.*?)\\s+)?($AMT)(?:\\[(withdrawal|deposit)])?\\s+($AMT)(?:\\[balance])?$")
    private val startsWithDate = Regex("^$DATE(?:\\s|$)")
    private val columnHeader = Regex("(?i)^(?:Txn )?Date\\b.*\\bBalance$")
    /** Where a row's narration ends: "Cheque No.:<ref>", or "No:<ref>" on the line after one ending in "Cheque". */
    private val chequeNo = Regex("(?i)Cheque\\s*No\\b")
    private val noLine = Regex("(?i)^No\\s*[.:]")
    /** Words a row's narration begins with, used only when no "Cheque No" says where the row before ended. */
    private val starts = Regex("^(?:UPI/(?:DR|CR)/|NEFT |RTGS |INET-|IMPS|SBINT|NACH|ACH )")

    private val upi = Regex("^UPI/(DR|CR)/(\\d{6,22})/(?:([^/]+)/([A-Z]{4})/)?")
    private val transfer = Regex("^(NEFT|RTGS) (?:DR|CR)-\\s*([A-Z0-9]{6,30})\\s*-\\s*[A-Z]{4}0[A-Z0-9]{6}\\s*-\\s*(.*)$")
    private val imps = Regex("^INET-IMPS-(?:DR|CR)/([^/]+)/")
    private val impsRef = Regex("^INET-IMPS-(?:DR|CR)/[^/]+/[^/]*/(\\d{12})(?!\\d)")
    private val chequeRef = Regex("(?i)Cheque\\s*No\\.?\\s*:\\s*(\\d+)")
    private val chequePhrase = Regex("(?i)\\s*Cheque\\s*No\\.?\\s*:\\s*\\d*")
    private val saysOut = Regex("/DR/| DR-|-DR/|^DR-")
    private val saysIn = Regex("/CR/| CR-|-CR/|^CR-")
    private val stampRe = Regex("/(\\d{2})/(\\d{2})/(\\d{4})(\\d{2}):(\\d{2}):(\\d{2})")

    private val dates = listOf("dd-MMM-uuuu", "dd-MMM-uu").map {
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(it).toFormatter(Locale.ENGLISH).withResolverStyle(ResolverStyle.STRICT)
    }
    private fun date(s: String): LocalDate? = dates.firstNotNullOfOrNull { f -> runCatching { LocalDate.parse(s, f) }.getOrNull() }
    private fun minor(s: String): Long? = StatementCheck.money(s)
    private fun rupees(v: Long): String = java.math.BigDecimal(v).movePointLeft(2).toPlainString()

    /**
     * The moment printed inside a narration ("…/29/06/2026 21:07:44"), found however the line breaks cut it: spaces are taken out
     * before looking, since a wrapped line is joined back with one. Used for the row's own description too, as the ledger keeps it.
     */
    fun stamp(description: String): LocalDateTime? {
        val m = stampRe.find(description.replace(Regex("\\s+"), "")) ?: return null
        val (d, mo, y, h, mi, s) = m.destructured
        return runCatching { LocalDateTime.of(y.toInt(), mo.toInt(), d.toInt(), h.toInt(), mi.toInt(), s.toInt()) }.getOrNull()
    }

    /** The day a row's payment was made, from its narration, when that is plausibly the posting [day] or up to a week before it. */
    fun txnDay(description: String, day: LocalDate): LocalDate? = stamp(description)?.toLocalDate()?.takeIf { it <= day && it >= day.minusDays(7) }

    /** [minus]: the amount was printed with a minus sign, as the bank prints money taken back; [printed] is its size. */
    private class Money(val at: Int, val day: LocalDate, val inline: String, val printed: Long, val tag: Int?, val balance: Long, val minus: Boolean = false)

    /** The statement this text is, or null when it is not a Canara pass sheet. */
    fun parse(text: String): Parsed? {
        val lines = text.replace("\r", "").split('\n', '\u000C')
            .map { it.replace(' ', ' ').filter { c -> c == '\t' || !Character.isISOControl(c) }.trim() }
            .filter { it.isNotEmpty() }
        val head = lines.take(12).joinToString("\n")
        if (!title.containsMatchIn(head)) return null
        val p = period.find(head) ?: return null
        val from = date(p.groupValues[1]) ?: return null; val to = date(p.groupValues[2]) ?: return null
        val account = accountNo.find(head)?.groupValues?.get(1) ?: return null

        val problems = ArrayList<String>()
        val openAt = lines.indexOfFirst { openingLine.matches(it) }
        val bodyFrom = if (openAt >= 0) openAt + 1 else lines.size
        if (openAt < 0) problems += "The opening balance line was not found, so no row could be read."
        val bodyTo = (bodyFrom until lines.size).firstOrNull { footerStart.containsMatchIn(lines[it]) } ?: lines.size
        val body = lines.subList(bodyFrom, bodyTo).filterNot { columnHeader.matches(it) }
        val footer = lines.subList(bodyTo, lines.size).joinToString("\n")
        val bodyOpening = if (openAt >= 0) minor(openingLine.find(lines[openAt])!!.groupValues[1]) else null
        val printedOpening = lines.subList(bodyTo, lines.size).firstNotNullOfOrNull { footerOpening.find(it) }?.groupValues?.get(1)?.let(::minor)
        val closingMinor = closing.find(footer)?.groupValues?.get(1)?.let(::minor)
        val drCount = count("Dr").find(footer)?.groupValues?.get(1)?.toIntOrNull(); val crCount = count("Cr").find(footer)?.groupValues?.get(1)?.toIntOrNull()
        val drMinor = total("Dr").find(footer)?.groupValues?.get(1)?.let(::minor); val crMinor = total("Cr").find(footer)?.groupValues?.get(1)?.let(::minor)

        // The money lines, and anything starting with a date that is not one.
        val money = ArrayList<Money>()
        for ((i, l) in body.withIndex()) {
            val m = moneyLine.matchEntire(l)
            if (m == null) { if (startsWithDate.containsMatchIn(l)) problems += "A line starting with a date could not be read: \"${l.take(60)}\"."; continue }
            val day = date(m.groupValues[1]); val amount = minor(m.groupValues[3]); val balance = minor(m.groupValues[5])
            if (day == null || amount == null || balance == null || amount == 0L) { problems += "A money line could not be read: \"${l.take(60)}\"."; continue }
            money += Money(i, day, m.groupValues[2].trim(), abs(amount), when (m.groupValues[4]) { "withdrawal" -> -1; "deposit" -> 1; else -> null }, balance, minus = amount < 0)
        }

        // Each row's narration: the lines before its money line, any words on it, and the lines after it.
        val before = ArrayList<List<String>>(); val after = ArrayList<List<String>>()
        for ((j, m) in money.withIndex()) {
            val start = if (j == 0) 0 else money[j - 1].at + 1
            val gap = body.subList(start, m.at)
            if (j == 0) { before += gap; continue }
            val prevEndsCheque = (before[j - 1] + listOfNotNull(money[j - 1].inline.ifEmpty { null })).lastOrNull()?.endsWith("Cheque", ignoreCase = true) == true
            val marker = gap.indices.firstOrNull { i -> chequeNo.containsMatchIn(gap[i]) ||
                noLine.containsMatchIn(gap[i]) && (if (i == 0) prevEndsCheque else gap[i - 1].endsWith("Cheque", ignoreCase = true)) }
            val cut = when {
                marker != null -> marker + 1
                // A row printed on its money line alone owns nothing around it.
                else -> gap.indices.firstOrNull { starts.containsMatchIn(gap[it]) } ?: minOf(gap.size, if (money[j - 1].inline.isNotEmpty() && before[j - 1].isEmpty()) 0 else before[j - 1].size)
            }
            after += gap.subList(0, cut); before += gap.subList(cut, gap.size)
        }
        if (money.isNotEmpty()) after += body.subList(money.last().at + 1, body.size)

        val opening = bodyOpening ?: printedOpening
        if (opening == null) problems += "The opening balance is not printed."
        if (bodyOpening != null && printedOpening != null && bodyOpening != printedOpening) problems += "The opening balance is printed as ${rupees(bodyOpening)} and as ${rupees(printedOpening)}."

        val rows = ArrayList<Row>(money.size)
        var previous = opening
        for ((j, m) in money.withIndex()) {
            val n = j + 1
            val parts = before[j] + listOfNotNull(m.inline.ifEmpty { null }) + after[j]
            val description = parts.joinToString(" ").replace(Regex("\\s+"), " ").trim()
            val said = when { saysOut.containsMatchIn(description) && !saysIn.containsMatchIn(description) -> -1; saysIn.containsMatchIn(description) && !saysOut.containsMatchIn(description) -> 1; else -> null }
            val byBalance = previous?.let { prev -> (m.balance - prev).takeIf { abs(it) == m.printed }?.let { if (it < 0) -1 else 1 } }
            var chained = false
            val direction: Int? = when {
                // The running balance proves which way the money went, and the printed counts and totals check it again below. A
                // column label is not evidence against it: one generation of the sheet labels every amount "[deposit]", payments
                // out included. The row's own DR/CR word is evidence, and a row whose word contradicts its balance is left unknown.
                byBalance != null && (said == null || said == byBalance) -> { chained = true; byBalance }
                byBalance != null -> {
                    problems += "On row $n (${m.day}, ${rupees(m.printed)}) the balance shows money ${if (byBalance < 0) "out" else "in"} but its own words say otherwise."
                    null
                }
                else -> {
                    problems += "The balance on row $n (${m.day}, ${rupees(m.printed)}) does not follow from the one before it."
                    if (m.tag != null && said != null && m.tag != said) null else m.tag ?: said
                }
            }
            previous = m.balance
            // A sheet is generated the morning after its period and can carry a row posted that day, or one from the eve of it.
            if (m.day < from.minusDays(1) || m.day > to.plusDays(1)) problems += "Row $n is dated ${m.day}, outside the statement's period."
            rows += describe(n, m.day, m.printed, direction?.let { it * m.printed }, m.balance, description, chained)
        }

        if (closingMinor == null) problems += "The closing balance is not printed."
        else if (rows.isEmpty()) { if (opening != null && opening != closingMinor) problems += "There are no rows, yet the opening and closing balances differ." }
        else if (rows.last().balanceMinor != closingMinor) problems += "The last row's balance ${rupees(rows.last().balanceMinor)} is not the closing balance ${rupees(closingMinor)}."
        val known = rows.mapNotNull { it.amountMinor }
        if (known.size == rows.size) {
            // An amount printed with a minus is money the other way (the balance has already shown which). The bank may count it as
            // an entry on that side, or as a negative entry in the column it was printed in; the footer's four figures say which.
            fun tally(minusInItsColumn: Boolean): List<Long> {
                var drN = 0L; var crN = 0L; var dr = 0L; var cr = 0L
                for ((j, v) in known.withIndex()) {
                    val flipped = minusInItsColumn && money[j].minus
                    when {
                        v < 0 && !flipped -> { drN++; dr += -v }
                        v > 0 && !flipped -> { crN++; cr += v }
                        v > 0 -> { drN++; dr -= v }      // money back, printed as a negative debit
                        else -> { crN++; cr -= -v }      // money taken, printed as a negative credit
                    }
                }
                return listOf(drN, crN, dr, cr)
            }
            if (drCount == null || crCount == null) problems += "The debit and credit counts are not printed."
            if (drMinor == null || crMinor == null) problems += "The debit and credit totals are not printed."
            if (drCount != null && crCount != null && drMinor != null && crMinor != null) {
                val printed = listOf(drCount.toLong(), crCount.toLong(), drMinor, crMinor)
                val plain = tally(false)
                if (plain != printed && !(money.any { it.minus } && tally(true) == printed)) {
                    if (plain[0] != printed[0]) problems += "There are ${plain[0]} debits, not the $drCount printed."
                    if (plain[1] != printed[1]) problems += "There are ${plain[1]} credits, not the $crCount printed."
                    if (plain[2] != printed[2]) problems += "The debits add up to ${rupees(plain[2])}, not the ${rupees(drMinor)} printed."
                    if (plain[3] != printed[3]) problems += "The credits add up to ${rupees(plain[3])}, not the ${rupees(crMinor)} printed."
                }
            }
        }
        val why = problems.firstOrNull()?.let { if (problems.size > 1) "$it (${problems.size - 1} more check${if (problems.size == 2) "" else "s"} failed.)" else it }
        return Parsed(from, to, account, account.takeLast(4), opening, closingMinor, drCount, crCount, drMinor, crMinor, rows, problems.isEmpty(), why)
    }

    /** Payee, reference, mode and category from a row's narration. An unknown narration keeps its words and names nobody. */
    private fun describe(n: Int, day: LocalDate, printed: Long, signed: Long?, balance: Long, d: String, chained: Boolean): Row {
        val flat = d   // the description, joined with spaces
        val noGaps = flat.replace(" /", "/")
        var payee: String? = null; var reference: String? = null; var mode = "OTHER"; var category: String? = null
        val u = upi.find(flat); val t = transfer.find(flat); val i = imps.find(flat)
        if (u != null) {
            mode = "UPI"; reference = u.groupValues[2]
            payee = u.groupValues[3].trim().replace(Regex("\\s+"), " ").ifEmpty { null }
        } else if (t != null) {
            mode = t.groupValues[1]; reference = t.groupValues[2]
            payee = t.groupValues[3].replace(chequePhrase, "").substringBefore('/').trim().trimEnd('-').trim().ifEmpty { null }
        } else if (i != null) {
            mode = "IMPS"; payee = i.groupValues[1].trim().ifEmpty { null }
            reference = impsRef.find(noGaps)?.groupValues?.get(1)
        } else if (flat.startsWith("SBINT")) { payee = "Canara Bank"; category = "Other income" }
        else if (flat.startsWith("NEFT SC")) { payee = "Canara Bank"; category = "Fees and charges" }
        else reference = chequeRef.find(flat)?.groupValues?.get(1)?.takeIf { r -> r.any { it != '0' } }
        return Row(n, day, printed, signed, balance, d, payee, reference, mode, category, stamp(d)?.takeIf { it.toLocalDate() <= day && it.toLocalDate() >= day.minusDays(7) }, chained)
    }
}
