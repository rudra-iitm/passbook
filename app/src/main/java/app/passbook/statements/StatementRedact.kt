package app.passbook.statements

/**
 * Takes the numbers that identify the owner out of a statement's text before it is sent to Gemini cloud, and puts them back
 * into Gemini's answer on the phone.
 *
 * Reading a statement needs its dates, amounts and narrations. It never needs a whole account number, card number, PAN,
 * customer number or phone number, so none leaves the phone: each is replaced by a short stand-in that keeps only its last four
 * digits, "[N3-6789]" for the third such number in the text. The stand-in still tells one account from another and still lets
 * the reader report "the last four digits", and because each stands for exactly one original, a reference or narration in the
 * answer is turned back into what the statement printed ([Sendable.restore]) before anything is checked or stored.
 *
 * What is replaced:
 *  - a PAN (five letters, four digits, a letter);
 *  - a card number written in groups (4-4-4-4, or 4-6-5), with spaces or dashes;
 *  - a phone number written "+91 98765 43210" or "98765 43210";
 *  - any run of nine or more digits: account numbers, card numbers run together, phone numbers, and the long reference numbers
 *    of UPI, IMPS and NEFT payments, which are not the owner's but need not leave either;
 *  - a shorter number (six digits or more) that follows a label naming it as a customer, CIF, CRN, CKYC, Aadhaar, mobile or
 *    phone number, or as an account or card number.
 * Not replaced: amounts (they carry a decimal point), dates, ISINs, and numbers a bank has already masked ("XXXXXX1234").
 */
object StatementRedact {
    /**
     * Statement text that has been through [redact], and the only form of it that can be sent ([Statements] takes nothing else).
     * [text] is what leaves the phone; the originals stay here.
     */
    class Sendable internal constructor(val text: String, private val originals: Map<String, String>) {
        /** How many numbers were taken out. */
        val removed: Int get() = originals.size
        /** [answer] with every stand-in turned back into the number it stands for. */
        fun restore(answer: String): String = if (originals.isEmpty()) answer else STAND_IN.replace(answer) { m -> originals[m.value] ?: m.value }
        /** A further text with the same numbers taken out under the same stand-ins: a prompt built around [text], say. */
        internal fun wrap(build: (String) -> String): Sendable = Sendable(build(text), originals)
    }

    private val STAND_IN = Regex("\\[(?:N|PAN)[0-9]+(?:-[0-9]{1,4})?]")

    private val pan = Regex("(?<![A-Za-z0-9])[A-Z]{5}[0-9]{4}[A-Z](?![A-Za-z0-9])")
    /** 4-4-4-4 (most cards) or 4-6-5 (American Express), each group apart by one space or dash. */
    private val cardGroups = Regex("(?<![0-9.,])(?:[0-9]{4}[ -][0-9]{4}[ -][0-9]{4}[ -][0-9]{4}|[0-9]{4}[ -][0-9]{6}[ -][0-9]{5})(?![0-9]|[.,][0-9])")
    private val phone = Regex("(?<![0-9.,])(?:\\+91[ -]?)?[6-9][0-9]{4}[ -][0-9]{5}(?![0-9]|[.,][0-9])")
    /** Nine digits or more in one run. One followed by a decimal point and digits is an amount printed without commas, and is left. */
    private val longRun = Regex("(?<![0-9.,])[0-9]{9,}(?![0-9]|\\.[0-9])")
    private val labelled = Regex("(?i)\\b((?:customer|cust|client|crn|cif|ckyc|aadhaar|aadhar|uid|mobile|phone|tel|account|a/c|acct|card)\\.?\\s*(?:id|no|number|num|#)?\\.?\\s*[:\\-]?\\s*)([0-9][0-9 ]{4,}[0-9])(?![0-9]|[.,][0-9])")

    /** The text with every identifying number replaced by its stand-in. Pure: the same text always gives the same stand-ins. */
    fun redact(text: String): Sendable {
        val byOriginal = LinkedHashMap<String, String>()
        fun standIn(original: String, kind: String): String = byOriginal.getOrPut(original) {
            val digits = original.filter(Char::isDigit)
            if (kind == "PAN") "[PAN${byOriginal.size + 1}]" else "[N${byOriginal.size + 1}-${digits.takeLast(4)}]"
        }
        var t = pan.replace(text) { standIn(it.value, "PAN") }
        t = cardGroups.replace(t) { standIn(it.value, "N") }
        t = phone.replace(t) { standIn(it.value, "N") }
        t = longRun.replace(t) { standIn(it.value, "N") }
        t = labelled.replace(t) { m -> val n = m.groupValues[2]; if (n.count(Char::isDigit) < 6) m.value else m.groupValues[1] + standIn(n, "N") }
        return Sendable(t, byOriginal.entries.associate { (original, token) -> token to original })
    }
}
