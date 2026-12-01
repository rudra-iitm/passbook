package app.passbook.data

/** What a payee name the bank wrote says about who was paid. Pure. */
object PayeeNames {
    /** Words that say how money moved or where it sat, never who was paid. */
    private val howWords = setOf(
        "bank", "account", "acct", "ac", "beneficiary", "beneficiarys", "upi", "neft", "imps", "rtgs", "transfer", "trf",
        "fund", "funds", "payment", "pay", "self", "to", "from", "by", "the", "your", "own", "no", "ref", "txn", "p2a", "p2p",
    )
    private val vpa = Regex("^[a-z0-9._-]+@[a-z]+$")
    /** An account number or its mask: digits, with X or * standing in for the hidden ones. */
    private val accountNumber = Regex("^[x*]*\\d{3,}$|^[x*]{2,}\\d*$")

    /**
     * True when [raw] names no one: no name, a bare UPI address, an account number or mask, or only words like "Bank Account",
     * "beneficiary's account", "UPI", "NEFT", "IMPS" or "Transfer". A choice made for such a name would catch unrelated payments,
     * so a category change is offered for that one payment by default.
     */
    fun isGeneric(raw: String?): Boolean {
        val s = raw?.trim()?.lowercase().orEmpty().replace(Regex("['’]"), "").replace(Regex("\\ba/c\\b"), "ac")
        if (s.isBlank() || vpa.matches(s)) return true
        return s.split(Regex("[\\s/\\-:,.()#]+")).filter { it.isNotEmpty() }
            .all { it in howWords || accountNumber.matches(it) || it.none(Char::isLetter) }
    }
}
