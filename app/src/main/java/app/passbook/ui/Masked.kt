package app.passbook.ui

/**
 * The one way a card or account number is shown: two dots and its last four digits, "··4821". Everything that names an account
 * by its digits goes through here, so the same account never reads "•• 7716" on one page and "•••• 7716" on the next.
 */
object Masked {
    fun digits(masked: String): String {
        val tail = masked.filter { it.isLetterOrDigit() }.takeLast(4)
        return if (tail.isEmpty()) "" else "··$tail"
    }

    /** The same number as a screen reader says it: "ending 4821". The dots are drawn, never spoken. Nothing for a number with no digits. */
    fun spoken(masked: String): String {
        val tail = masked.filter { it.isLetterOrDigit() }.takeLast(4)
        return if (tail.isEmpty()) "" else "ending $tail"
    }
}
