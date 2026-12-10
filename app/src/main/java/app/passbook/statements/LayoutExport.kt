package app.passbook.statements

import app.passbook.gmail.Institutions
import java.util.Locale

/**
 * The layout of one statement with the owner's data taken out, so that a reader can be written for a bank whose statements Passbook
 * cannot yet check on the phone ([Statements.onPhoneBanks]). A reader is written from the exact text of a statement: the order of the
 * columns, how a date and an amount are printed, where Dr and Cr sit, what each page begins and ends with. None of that needs a real
 * name or figure.
 *
 * What goes in is the text the on-phone reader sees ([StatementDoc.text]: what [PdfText] took out of the PDF, pages parted by a form
 * feed). What comes out keeps every line, space and punctuation mark where it was, and changes the rest:
 *
 *  - **Amounts** all come out as one shape, so that none shows its size. An amount is a number with a decimal part ("1,23,456.78",
 *    "22930.17"), a number with grouping commas ("1,50,000"), or a whole number printed straight after Rs, INR, ₹, Amount, Amt,
 *    Balance or Total ("Dr Amount:105693": some statements drop ".00" from whole rupees). Its whole part becomes "0,000" when any
 *    amount among the lines kept is printed with commas, and "0" when none is; its decimals stay as many as printed, each a 0. That
 *    choice is made once for the whole text, not amount by amount: a bank that groups prints "250.00" without a comma and "1,250.00"
 *    with one, and telling them apart would say which amounts reach a thousand. For the same reason Indian grouping (1,23,456) is not
 *    told from western (123,456): only an amount of a lakh or more shows which it is, and a reader takes the commas out either way.
 *    A whole number straight after "Count" becomes a single 0, so a footer does not say how many rows there were.
 *  - **Every other digit** becomes 0 and its run keeps its length: in a date, a reference or an account number the length is layout.
 *  - **Every word** (a run of letters, in any script) is masked letter by letter, x for a small letter and X for a capital, unless it
 *    is layout vocabulary: a word of [words] (column headings and banking terms, as a whole word in any case); "B/F", "C/F" and "A/C";
 *    a month's name or short form printed beside a day or a year ("30-Jun-2026" keeps its month, a payee called June does not); and
 *    the name of the statement's own bank where it is printed in full. Any other bank named in a narration is somebody the owner
 *    paid or was paid by, so it is masked like every other name.
 *  - **Only the start and the end** are kept: [HEAD] lines, [GAP] on a line of its own, then [TAIL] lines. That is enough for the
 *    headers, a run of rows and the footer, and does not show how many rows a long statement has. Where the PDF began a new page
 *    there is a line saying [PAGE]. A line longer than [MAX_LINE] is cut there and ends with [GAP].
 *
 * What it cannot hide: how long each word and each number other than an amount is, and which characters of a reference are letters
 * and which digits; a whole-number amount or count printed with no comma, no decimals and none of those words before it (it keeps
 * its length, as a reference does); the months of the dates printed; and, for a statement short enough to be kept whole, how many
 * lines it has.
 * Plain Kotlin, so what it can and cannot contain is tested.
 */
object LayoutExport {
    /** Lines kept from the start of the text. */
    const val HEAD = 120
    /** Lines kept from its end. */
    const val TAIL = 40
    /** No row of a statement is this long; a longer line is cut here. */
    const val MAX_LINE = 300
    /** Stands for the lines left out between the start and the end, and ends a line that was cut. */
    const val GAP = "…"
    /** Stands where the PDF began a new page. */
    const val PAGE = "[new page]"

    /**
     * The words left readable, in lower case. Kept short on purpose: only what a statement of any bank prints about itself, never a
     * word that is mostly a person's or a shop's name, and no word that says what a payment was for beyond how the money moved.
     */
    internal val words: Set<String> = setOf(
        // Column headings.
        "date", "value", "narration", "particulars", "description", "details", "remarks", "chq", "cheque", "ref", "reference", "no", "number",
        "withdrawal", "withdrawals", "deposit", "deposits", "debit", "debits", "credit", "credits", "dr", "cr", "balance", "amount", "amt",
        "txn", "transaction", "transactions", "mode", "type", "time",
        // What a statement says about itself.
        "statement", "account", "summary", "opening", "closing", "total", "count", "brought", "carried", "forward", "period", "from", "to",
        "page", "of", "end", "generated", "for", "the", "and",
        "bank", "branch", "ifsc", "micr", "code", "currency", "inr", "rs", "card", "customer", "name",
        // How the money moved.
        "upi", "neft", "imps", "rtgs", "atm", "pos", "ach", "nach", "ecs", "emi", "tds", "gst",
    )

    /** Months, in full and short. Readable only beside a day or a year ([besideADate]), since several are also people's names. */
    internal val months: Set<String> = setOf("january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november", "december",
        "jan", "feb", "mar", "apr", "jun", "jul", "aug", "sep", "sept", "oct", "nov", "dec")

    /** Brought forward, carried forward and account, as statements abbreviate them. */
    private val slashed = Regex("(?<![\\p{L}\\p{M}])(?:B/F|C/F|A/C)(?![\\p{L}\\p{M}])", RegexOption.IGNORE_CASE)

    private const val N = "[0-9]"
    private const val GROUPED = "$N{1,3}(?:,$N{2,3})*,$N{3}"
    /**
     * An amount as printed. Group 1 is a whole part with grouping commas and group 2 its decimals, if it has any; group 3 is a whole
     * part without commas and group 4 its decimals. A date written with dots ("01.07.2026") is not one: nothing here starts straight
     * after a digit and a dot, or runs on into a dot or comma and another digit.
     */
    private val amount = Regex("(?<!$N)(?<!$N[.,])(?:($GROUPED)(\\.$N+)?|($N+)(\\.$N+))(?!$N)(?![.,]$N)")
    /** A whole number straight after a money word or "Count" (group 1, with what stands between). A date or a time there is left alone. */
    private val labelled = Regex("((?:\\b(?:Rs|INR|Amount|Amt|Balance|Total|Count)\\b[ .:]{0,3}|₹ ?))$N+(?!$N)(?![.,]$N)(?![/:-]$N)", RegexOption.IGNORE_CASE)

    private fun known(bank: String?): String? = bank?.takeIf { it in Institutions.exactly || it in Institutions.generally }

    /**
     * The bank a statement is from, when it is one this build knows by name: from the sender's address, or, for a statement the owner
     * added by hand, the bank they chose for it. Never what a reader or a model wrote, and never an account's name the owner typed.
     */
    fun bankOf(doc: StatementDoc): String? = Institutions.of(doc.sender) ?: known(doc.institution.takeIf { doc.sender == Statements.ADDED })

    /**
     * The statements that carry the offer to share their layout: for each bank, and for its cards apart from its accounts, the newest
     * statement whose text is on the phone and which this build cannot check on the phone. One the rules read, or would read, is not
     * wanted, nor is a statement of holdings; a Canara sheet in a layout the reader does not know is.
     */
    fun offered(docs: List<StatementDoc>): Set<String> = docs
        .filter { it.accountKind != Statements.HOLDINGS && !it.text.isNullOrBlank() && !Statements.readByRules(it) && !Statements.readsOnPhone(it) }
        .sortedByDescending { it.receivedAt }
        .distinctBy { d -> ((if (d.sender == Statements.ADDED) d.institution else Institutions.of(d.sender)) ?: d.sender) to
            (d.accountKind == "card" || (d.accountKind == null && d.subject.contains("card", ignoreCase = true))) }
        .map { it.id }.toSet()

    /** The whole of what is shared: three lines saying what it is, then the layout. No file name, no date, nothing of the email. */
    fun text(statement: String, version: String, bank: String? = null): String = buildString {
        appendLine("Passbook statement layout")
        appendLine("Version $version" + (known(bank)?.let { " · $it" } ?: ""))
        appendLine("Layout only: every digit is 0 and every word is masked except column headings and bank words.")
        appendLine()
        append(redact(statement, bank))
    }

    /**
     * The layout of [statement] and nothing else, by the rules above. [bank] is the bank it is from ([bankOf]); its name is left
     * readable only when it is one this build knows.
     */
    fun redact(statement: String, bank: String? = null): String {
        // Every line in order; null stands where a new page begins. The line break that ends a page is not one more line.
        val all = ArrayList<String?>()
        statement.replace("\r\n", "\n").replace('\r', '\n').split('\u000C').forEachIndexed { n, page ->
            if (n > 0) all += null
            val body = page.trimEnd('\n')
            if (body.isNotEmpty()) all += body.split('\n')
        }
        val capped = all.size > HEAD + TAIL
        val head = if (capped) all.take(HEAD) else all
        val tail = if (capped) all.takeLast(TAIL) else emptyList()
        // Decided from the lines kept, so nothing left out has a say in what is shown.
        val whole = if ((head + tail).any { l -> l != null && amount.findAll(l).any { it.groups[1] != null } }) "0,000" else "0"
        val own = known(bank)?.let { name ->
            Regex("(?<![\\p{L}\\p{M}])" + name.split(' ').joinToString("[ \\t\\u00A0]+") { Regex.escape(it) } + "(?![\\p{L}\\p{M}])", RegexOption.IGNORE_CASE)
        }
        fun out(l: String?) = if (l == null) PAGE else line(l, whole, own)
        return (head.map(::out) + (if (capped) listOf(GAP) + tail.map(::out) else emptyList())).joinToString("\n")
    }

    private const val LETTER = 0
    private const val DIGIT = 1
    private const val MARK = 2

    /**
     * What a character is to the masking. Anything that could help spell a word counts as a letter, in any script: the marks that sit
     * on letters, and characters Unicode gives no meaning to (a PDF's own font can put its letters there). Every kind of numeral is a digit.
     */
    private fun kind(cp: Int): Int = when (Character.getType(cp).toByte()) {
        Character.UPPERCASE_LETTER, Character.LOWERCASE_LETTER, Character.TITLECASE_LETTER, Character.MODIFIER_LETTER, Character.OTHER_LETTER,
        Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK,
        Character.PRIVATE_USE, Character.SURROGATE, Character.UNASSIGNED -> LETTER
        Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER -> DIGIT
        else -> MARK
    }

    /**
     * Whether the word from [from] up to [to] has a day or a year printed beside it: one to four digits before or after, with at most
     * two of space - / . , ' between. A name after a twelve-digit reference is not beside a date.
     */
    private fun besideADate(s: String, from: Int, to: Int): Boolean {
        fun number(start: Int, step: Int): Boolean {
            var i = start; var between = 0; var digits = 0
            while (i in s.indices && between < 2 && s[i] in " -/.,'") { i += step; between++ }
            while (i in s.indices && s[i] in '0'..'9') { i += step; digits++ }
            return digits in 1..4
        }
        return number(from - 1, -1) || number(to, 1)
    }

    /** One line: amounts first, while their digits and commas are still as printed, then words, then every digit left. */
    private fun line(printed: String, whole: String, bank: Regex?): String {
        val cut = printed.length > MAX_LINE
        val s = (if (cut) printed.take(MAX_LINE) else printed)
            .let { amount.replace(it) { m -> whole + ((m.groups[2] ?: m.groups[4])?.value?.let { d -> "." + "0".repeat(d.length - 1) } ?: "") } }
            .let { labelled.replace(it) { m -> m.groupValues[1] + if (m.groupValues[1].startsWith("count", ignoreCase = true)) "0" else whole } }
        val readable = (slashed.findAll(s) + (bank?.findAll(s) ?: emptySequence())).map { it.range }.toList()
        val out = StringBuilder(s.length + 1)
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            when (kind(cp)) {
                LETTER -> {
                    var j = i
                    while (j < s.length && kind(s.codePointAt(j)) == LETTER) j += Character.charCount(s.codePointAt(j))
                    val word = s.substring(i, j); val key = word.lowercase(Locale.ROOT)
                    if (key in words || (key in months && besideADate(s, i, j)) || readable.any { i >= it.first && j - 1 <= it.last }) out.append(word)
                    else { var k = i; while (k < j) { val c = s.codePointAt(k); out.append(if (Character.isUpperCase(c) || Character.isTitleCase(c)) 'X' else 'x'); k += Character.charCount(c) } }
                    i = j
                }
                DIGIT -> { out.append('0'); i += Character.charCount(cp) }
                // Spacing and punctuation stay as printed. A control character is neither, and has no place in an email: it becomes a space.
                else -> { if (Character.isISOControl(cp) && cp != '\t'.code) out.append(' ') else out.appendCodePoint(cp); i += Character.charCount(cp) }
            }
        }
        if (cut) out.append(GAP)
        return out.toString()
    }
}
