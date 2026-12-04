package app.passbook.gmail

import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One name per institution, taken from the sender's address, so a model's wording ("Axis Bank Ltd.") cannot split an account in two. */
object Institutions {
    private val known = listOf("axis" to "Axis Bank", "hdfc" to "HDFC Bank", "bankofbaroda" to "Bank of Baroda", "bobcard" to "Bank of Baroda", "icici" to "ICICI Bank", "groww" to "Groww")
    /** Domains banks used before the move to .bank.in, and Groww's. A sender matches one of these exactly or as a subdomain. */
    private val domains = listOf("axisbank.com" to "Axis Bank", "hdfcbank.com" to "HDFC Bank", "hdfcbank.net" to "HDFC Bank", "icicibank.com" to "ICICI Bank",
        "bankofbaroda.com" to "Bank of Baroda", "bankofbaroda.co.in" to "Bank of Baroda", "bankofbaroda.in" to "Bank of Baroda", "bobcard.co.in" to "Bank of Baroda", "bobcard.in" to "Bank of Baroda", "groww.in" to "Groww")

    /**
     * More banks and card issuers, by the domains they send from. No wording of theirs has been checked against real mail, so
     * their alerts are read by Gemini and by the cautious general reader ([Readers.general]), never by a bank-specific rule.
     */
    private val more = listOf(
        "sbi.co.in" to "State Bank of India", "onlinesbi.sbi" to "State Bank of India", "sbicard.com" to "SBI Card",
        "kotak.com" to "Kotak Mahindra Bank", "yesbank.in" to "Yes Bank", "idfcfirstbank.com" to "IDFC FIRST Bank", "indusind.com" to "IndusInd Bank",
        "pnb.co.in" to "Punjab National Bank", "federalbank.co.in" to "Federal Bank", "unionbankofindia.co.in" to "Union Bank of India",
        "canarabank.com" to "Canara Bank", "idbi.co.in" to "IDBI Bank", "idbibank.in" to "IDBI Bank", "bankofindia.co.in" to "Bank of India",
        "indianbank.co.in" to "Indian Bank", "indianbank.in" to "Indian Bank", "aubank.in" to "AU Small Finance Bank", "rblbank.com" to "RBL Bank",
        "hsbc.co.in" to "HSBC", "sc.com" to "Standard Chartered", "americanexpress.com" to "American Express", "aexp.com" to "American Express",
    )
    /** Under .bank.in these banks are known by the exact label in front of it, since one bank's name can sit inside another's. */
    private val labels = mapOf(
        "sbi" to "State Bank of India", "onlinesbi" to "State Bank of India", "kotak" to "Kotak Mahindra Bank", "yesbank" to "Yes Bank", "yes" to "Yes Bank",
        "idfcfirstbank" to "IDFC FIRST Bank", "idfcfirst" to "IDFC FIRST Bank", "indusind" to "IndusInd Bank", "pnb" to "Punjab National Bank",
        "federalbank" to "Federal Bank", "federal" to "Federal Bank", "unionbankofindia" to "Union Bank of India", "unionbank" to "Union Bank of India",
        "canarabank" to "Canara Bank", "canara" to "Canara Bank", "idbibank" to "IDBI Bank", "idbi" to "IDBI Bank", "bankofindia" to "Bank of India",
        "indianbank" to "Indian Bank", "aubank" to "AU Small Finance Bank", "rblbank" to "RBL Bank", "rbl" to "RBL Bank", "hsbc" to "HSBC", "sc" to "Standard Chartered",
    )
    /** Institutions whose alerts are read by a reader written for their own wording ([Readers.exact]). */
    val exactly: List<String> = listOf("HDFC Bank", "Axis Bank", "Canara Bank", "Groww")

    /** Every other bank and card issuer whose alerts are read, by the cautious general reader (and Gemini, when the owner adds a key). */
    val generally: List<String> = (known.map { it.second } + more.map { it.second }).distinct().filter { it !in exactly }

    /** What Gmail is asked for: one word of each sender's address. */
    val hints: List<String> = listOf("sbi.co.in", "onlinesbi", "sbicard", "kotak", "yesbank", "idfcfirstbank", "indusind", "pnb.co.in", "federalbank", "unionbankofindia",
        "canarabank", "idbi", "bankofindia", "indianbank", "aubank", "rblbank", "hsbc.co.in", "sc.com", "americanexpress", "aexp")

    /**
     * The institution a sender's address belongs to, or null when the address is not one of theirs. The whole domain is checked, not a
     * fragment of it: "hdfcbank@anything.example" and "hdfcbank.example.com" are nobody. Under .bank.in, a registry only regulated
     * banks can register in, the bank's name within the domain is enough; everywhere else the domain must be one listed above.
     */
    fun of(sender: String): String? {
        if (sender.count { it == '@' } != 1) return null
        val d = sender.substringAfter("@").lowercase().trim().trimEnd('.')
        if (d.endsWith(".bank.in")) return d.removeSuffix(".bank.in").let { name -> labels[name.substringAfterLast('.')] ?: known.firstOrNull { it.first != "groww" && name.contains(it.first) }?.second }
        return (domains + more).firstOrNull { d == it.first || d.endsWith("." + it.first) }?.second
    }
}

/**
 * Per-institution readers. Each one matches a wording that was checked against real messages.
 * Pure Kotlin: no Android classes, so the readers run in plain unit tests.
 * A reader either recognises a message completely or returns null; nothing is guessed.
 */
object Readers {
    /**
     * Raised whenever a reader reads some email differently. On the next sync every email the rules read is read again
     * ([app.passbook.ai.Pipeline.readAgainByRules]): 2, Canara Bank has a reader of its own and the general reader skips a sender's account.
     */
    const val VERSION = 2
    private val IST: ZoneId = ZoneId.of("Asia/Kolkata")

    sealed interface Reading { val source: String }

    data class BankTxn(
        val institution: String, val accountKind: String, val last4: String, val amountMinor: Long,
        val at: Long?, val day: LocalDate, val payee: String?, val handle: String?, val mode: String, val reference: String?,
        override val source: String,
        /** The balance the alert itself states, after this payment. Only a reader for a bank whose alerts print one sets it. */
        val balanceMinor: Long? = null,
    ) : Reading

    data class Balance(val institution: String, val last4: String, val balanceMinor: Long, val day: LocalDate, override val source: String) : Reading

    data class FundBuy(val scheme: String, val amountMinor: Long, val units: BigDecimal, val nav: BigDecimal, val orderId: String, override val source: String) : Reading

    fun read(sender: String, subject: String, body: String): Reading? {
        val text = body.replace(Regex("[\\s\\u00A0\\u200B\\u200C\\uFEFF]+"), " ").trim()
        // Who sent it is decided by the full sender domain; mail that only mentions a bank in its address is not read at all.
        val r = when (val who = Institutions.of(sender)) { "Axis Bank" -> axis(text); "HDFC Bank" -> hdfc(text); "Groww" -> groww(subject, text); "Canara Bank" -> canara(text); null -> null; else -> general(who, text) }
        // A payment the bank refused moved no money, however much of a normal alert's wording it shares.
        return if (r is BankTxn && refused("$subject $text")) null else r
    }

    /** True when a reader written for this sender's own wording reads its mail; false when only the cautious [general] reader does. */
    fun exact(sender: String): Boolean = Institutions.of(sender).let { it != null && it in Institutions.exactly }

    /**
     * The balance an alert states alongside its payment (Canara prints "Total Available Balance" on every one), as of that alert and
     * after its payment. One email is stored as one reading, a payment; the balance is not stored but read again from the email each
     * time the ledger is built, so no new column is needed. Null when the alert states none.
     */
    fun alertBalance(sender: String, subject: String, body: String): Balance? =
        (runCatching { read(sender, subject, body) }.getOrNull() as? BankTxn)?.let { t -> t.balanceMinor?.let { Balance(t.institution, t.last4, it, t.day, t.source) } }

    private val refusedWords = Regex("(?i)\\b(?:transaction|txn|payment|purchase|request|card)\\b(?:[^.]|\\.(?=[0-9])){0,120}?\\b(?:has been|have been|was|is|got|has)\\s+(?:declined|failed|unsuccessful|not successful|rejected)\\b" +
        "|\\bcould not be (?:processed|completed)\\b|\\b(?:transaction|txn|payment) (?:declined|failed|unsuccessful)\\b|\\b(?:payment|transaction) of (?:Rs\\.?|INR|₹)\\s*[0-9][0-9,.]* (?:to|at) [^.]{1,60}? failed\\b")
    /** Money the bank says it has put back. Such an email is a credit, never a refusal, however the failure before it is worded. */
    private val creditedBack = Regex("(?i)\\b(?:credited back|(?:has|have) been (?:reversed|refunded)|was (?:reversed|refunded)|(?:refunded|reversed) to your|as (?:a )?reversal of|reversal of (?:your|the)? ?(?:failed|unsuccessful))\\b")
    /** Help text about what happens if a payment fails ("If this transaction was unsuccessful, ..."), not a statement that it did. */
    private val conditional = Regex("(?i)\\b(?:if|in case|incase|should|unless|whether)\\b")
    /** Sentences and clauses: after . ! ? or ; and before a capital, but not after "no.", "Rs.", "Ref." and the like. */
    private val clauseBreak = Regex("(?<=[.!?;])(?<![Nn]o\\.)(?<![Rr]s\\.)(?<![Rr]ef\\.)(?<![Mm]rs?\\.)(?<![Mm]s\\.)(?<![Dd]r\\.)\\s+(?=[A-Z*])")
    private val abbreviation = Regex("(?i)\\b(no|rs|ref|a/c)\\.(?!\\d)")
    private val yours = Regex("(?i)\\b(?:your|the above)\\b")
    private val printedAmount = Regex("(?i)(?:Rs\\.?|INR|₹)\\s*[0-9]")

    /**
     * The alert says the payment was declined, failed or could not be processed. Only a statement about this payment counts: a
     * clause that carries an amount or speaks of "your" transaction or card, and is not help text ("If this transaction was
     * unsuccessful, ...", "in case of failed transactions ..."). An email that says the money was credited back, reversed or
     * refunded is never refused: that is money returned, and dropping it would leave the payment spent.
     */
    fun refused(text: String): Boolean {
        if (creditedBack.containsMatchIn(text)) return false
        return text.split(clauseBreak).map { it.replace(abbreviation, "$1") }.any { c ->
            (printedAmount.containsMatchIn(c) || yours.containsMatchIn(c)) && refusedWords.findAll(c).any { m -> !conditional.containsMatchIn(c.substring(0, m.range.first)) }
        }
    }

    // ---- Any other bank ----

    private const val MONEY = """(?:Rs\.?|INR|₹)\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)"""
    /** Another party's account ("Sender A/c XXXX2690", "Beneficiary Account ...") is skipped: it is never the owner's. */
    private const val DIGITS = """(?<!(?:sender|beneficiary|remitter|sender's|beneficiary's|remitter's) )(?:a/c|acct?|account|card)(?: no\.?| number)?[ :]*(?:ending(?: with| in)?[ :]*)?(?:[Xx*]+[ -]?)*([0-9]{3,6})\b"""
    private const val MOVED = """(debited|credited|spent|withdrawn|deposited)"""
    private val outWords = Regex("(?i)\\b(debited|spent|withdrawn|withdrawal|deducted|paid|sent|charged|purchase|used for)\\b")
    private val inWords = Regex("(?i)\\b(credited|deposited|received|refunded|reversed)\\b")
    /** Whether the email's own words say money went that way: "debited", "spent", "sent" for out; "credited", "received" for in. */
    fun saysDirection(text: String, outgoing: Boolean): Boolean = (if (outgoing) outWords else inWords).containsMatchIn(text)
    /** "INR 450.00 debited from A/c XX1234": the amount, then what happened, then the account, in one sentence. */
    private val amountFirst = Regex("(?i)$MONEY (?:has been |is |was |have been )?$MOVED\\b[^.]{0,90}?$DIGITS")
    /** "Your A/c XX1234 is debited for Rs 450.00": the account, then what happened, then the amount. */
    private val accountFirst = Regex("(?i)$DIGITS[^.]{0,60}?\\b$MOVED\\b[^.]{0,40}?$MONEY")
    private val anyDate = Regex("""\b(\d{2})[-/](\d{2}|[A-Za-z]{3})[-/](\d{4}|\d{2})\b""")
    private val anyRef = Regex("""(?i)(?:ref(?:erence)?(?: no\.?| number)?|rrn|utr)[ :.#-]*([0-9]{9,18})\b""")
    private val months3 = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

    /**
     * A reader for banks whose wording has not been seen. It accepts only a sentence that states all of: an amount with its
     * currency, whether it was debited or credited, the last digits of the account or card, and a date written out nearby.
     * Anything less is left for the other readers; a payee is never guessed. Deliberately narrow: a missed alert is caught by a
     * statement or by Gemini, a wrong one would put false money in the ledger.
     */
    internal fun general(institution: String, t: String): Reading? {
        val a = amountFirst.find(t); val b = accountFirst.find(t)
        val (span, amount, verb, last4) = when {
            a != null -> listOf(a.value, a.groupValues[1], a.groupValues[2], a.groupValues[3])
            b != null -> listOf(b.value, b.groupValues[3], b.groupValues[2], b.groupValues[1])
            else -> return null
        }
        val at = t.indexOf(span)
        val near = t.substring((at - 40).coerceAtLeast(0), (at + span.length + 140).coerceAtMost(t.length))
        val d = anyDate.find(near) ?: return null
        val month = d.groupValues[2].toIntOrNull() ?: (months3.indexOf(d.groupValues[2].lowercase()) + 1).takeIf { it > 0 } ?: return null
        val year = d.groupValues[3].toInt().let { if (it < 100) 2000 + it else it }
        val day = runCatching { LocalDate.of(year, month, d.groupValues[1].toInt()) }.getOrNull() ?: return null
        val out = verb.lowercase() in setOf("debited", "spent", "withdrawn")
        val card = Regex("(?i)credit card").containsMatchIn(near)
        val mode = when { Regex("(?i)\\bUPI\\b").containsMatchIn(near) -> "UPI"; Regex("(?i)\\bATM\\b").containsMatchIn(near) -> "ATM"; card -> "CARD"; else -> "OTHER" }
        return BankTxn(if (card && !institution.endsWith("Card")) "$institution Card" else institution, if (card) "card" else "bank", last4, signed(amount, out), null, day, null, null, mode,
            anyRef.find(near)?.groupValues?.get(1), near.trim())
    }

    // ---- Canara Bank ----

    private const val INR = """INR\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)"""
    private const val CDATE = """(\d{2}/\d{2}/(?:\d{4}|\d{2}))"""
    private const val CBAL = """\.? ?Total Avail(?:able|\.)? ?bal(?:ance)?\.? $INR"""
    /** "An amount of INR 500.00 has been DEBITED to your account XXX372 on 05/11/2026. Total Avail.bal INR ...": no payee, no reference. */
    private val canaraPlain = Regex("""(?i)An amount of $INR has been (DEBITED|CREDITED) (?:to|from|in) your account X*(\d{3,6}) on $CDATE([^.]{0,40}?)$CBAL""")
    /** "... DEBITED on 01/12/26 from your account XXX372 to RAVI SO KU with UPI Ref No.:615203948172. Total Available Balance INR ..." */
    private val canaraNamed = Regex("""(?i)An amount of $INR has been (DEBITED|CREDITED) on $CDATE (?:from|to) your account X*(\d{3,6}) (?:to|from) (.{1,60}?) with (?:(UPI|IMPS|NEFT|RTGS) )?Ref(?:erence)? No\.?\s*:?\s*([A-Za-z0-9]{6,22})$CBAL""")
    /** "... credited to XXX372 on 01/12/2026 towards NEFT by Sender ACME, IFSC ..., Sender A/c XXXX2690, ..., UTR HDFCH07720915364, Total Avail. Bal INR ...". */
    private val canaraIncoming = Regex("""(?i)An amount of $INR has been credited to X*(\d{3,6}) on $CDATE towards (NEFT|RTGS|IMPS) by (?:Sender )?(.{1,80}?), IFSC [A-Z0-9]+,.{0,200}?UTR(?: No\.?)?\s*:?\s*([A-Za-z0-9]{6,30}),$CBAL""")
    private val slashDate4 = DateTimeFormatter.ofPattern("dd/MM/yyyy")
    private val slashDate2 = DateTimeFormatter.ofPattern("dd/MM/yy")
    private fun slashDay(d: String): LocalDate = LocalDate.parse(d, if (d.length == 10) slashDate4 else slashDate2)

    /**
     * Canara Bank. Its plainest alert says "DEBITED to your account": the verb decides, not the preposition. Only the payment's own
     * sentence can make it a cash withdrawal; the subject ("ATM/IMPS/UPI Transaction Alert") names three kinds at once and the small
     * print speaks of ATM PINs. The sender of an incoming NEFT is printed with their own account number, which is never this account.
     */
    private fun canara(t: String): Reading? {
        canaraNamed.find(t)?.let { m ->
            val (amt, dir, d, last4, who, mode, ref, bal) = m.destructured
            val out = dir.equals("DEBITED", true)
            return BankTxn("Canara Bank", "bank", last4, signed(amt, out), null, slashDay(d), tidy(who), null, mode.uppercase().ifEmpty { "OTHER" }, ref, m.value.trim(), minor(bal))
        }
        canaraIncoming.find(t)?.let { m ->
            val (amt, last4, d, mode, who, utr, bal) = m.destructured
            return BankTxn("Canara Bank", "bank", last4, signed(amt, false), null, slashDay(d), tidy(who), null, mode.uppercase(), utr, m.value.trim(), minor(bal))
        }
        canaraPlain.find(t)?.let { m ->
            val (amt, dir, last4, d, rest, bal) = m.destructured
            val mode = if (Regex("(?i)\\bATM\\b").containsMatchIn(rest)) "ATM" else "OTHER"
            return BankTxn("Canara Bank", "bank", last4, signed(amt, dir.equals("DEBITED", true)), null, slashDay(d), null, null, mode, null, m.value.trim(), minor(bal))
        }
        return null
    }

    // ---- Axis Bank ----

    private val axisAccount = Regex("""Amount (Debited|Credited): INR ([0-9,.]+) Account Number: XX(\d{3,6}) Date & Time: (\d{2}-\d{2}-\d{2}), (\d{2}:\d{2}:\d{2}) IST Transaction Info: (.+?)(?= If this transaction| Feel free| Call us|$)""")
    private val axisCard = Regex("""Transaction Amount: INR ([0-9,.]+) Merchant Name: (.+?) Axis Bank Credit Card No\. XX(\d{3,6}) Date & Time: (\d{2}-\d{2}-\d{4}), (\d{2}:\d{2}:\d{2}) IST""")
    private val axisNotice = Regex("""A/c no\. XX(\d{3,6}) has been (credited|debited) with INR ([0-9,.]+) on (\d{2}-\d{2}-\d{4}) at (\d{2}:\d{2}:\d{2}) IST by (.+?)\. """)
    private val dmy2 = DateTimeFormatter.ofPattern("dd-MM-yy HH:mm:ss")
    private val dmy4 = DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm:ss")

    private fun axis(t: String): Reading? {
        axisAccount.find(t)?.let { m ->
            val (dir, amt, last4, d, time, info) = m.destructured
            val at = LocalDateTime.parse("$d $time", dmy2)
            val parts = info.trim().split("/").map { it.trim() }
            val refIndex = parts.indexOfFirst { it.length >= 9 && it.all(Char::isDigit) }
            val name = if (refIndex >= 0) parts.getOrNull(refIndex + 1) else parts.getOrNull(1)
            return BankTxn("Axis Bank", "bank", last4, signed(amt, dir == "Debited"), at.atZone(IST).toInstant().toEpochMilli(), at.toLocalDate(),
                name?.takeIf { it.isNotBlank() }?.let(::tidy), null, parts.first().uppercase(), parts.getOrNull(refIndex), m.value)
        }
        axisCard.find(t)?.let { m ->
            val (amt, merchant, last4, d, time) = m.destructured
            val at = LocalDateTime.parse("$d $time", dmy4)
            return BankTxn("Axis Bank", "card", last4, signed(amt, true), at.atZone(IST).toInstant().toEpochMilli(), at.toLocalDate(), tidy(merchant), null, "CARD", null, m.value)
        }
        axisNotice.find(t)?.let { m ->
            val (last4, dir, amt, d, time, by) = m.destructured
            val at = LocalDateTime.parse("$d $time", dmy4)
            val parts = by.split("/").map { it.trim() }
            return BankTxn("Axis Bank", "bank", last4, signed(amt, dir == "debited"), at.atZone(IST).toInstant().toEpochMilli(), at.toLocalDate(),
                parts.getOrNull(2)?.takeIf { it.isNotBlank() }?.let(::tidy), null, parts.first().uppercase(), parts.getOrNull(1), m.value.trim())
        }
        return null
    }

    // ---- HDFC Bank ----

    private val hdfcUpiOut = Regex("""Rs\.([0-9,.]+) is debited from your account ending (\d{3,6}) towards VPA (\S+) \((.+?)\) on (\d{2}-\d{2}-\d{2})\. UPI transaction reference no\.: (\d+)""")
    private val hdfcUpiIn = Regex("""Rs\.([0-9,.]+) has been successfully credited to your HDFC Bank account ending in (\d{3,6})\. Transaction Details: a\. Date: (\d{2}-\d{2}-\d{2}) b\. Sender: (.+?) \(VPA: (\S+)\) c\. UPI Reference No\.: (\d+)""")
    private val hdfcMandate = Regex("""Rs\.([0-9,.]+) has been debited from HDFC Bank Account Number X+(\d{3,6}) towards (.+?) with UMRN (\S+) on (\d{2}-[A-Za-z]{3}-\d{4})""")
    private val hdfcBalance = Regex("""available balance in your account ending XX(\d{3,6}) is Rs\. INR ([0-9,.]+) as of (\d{2}-[A-Za-z]{3}-\d{2})""")
    private val hdfcNeftOut = Regex("""Your NEFT transaction of INR ([0-9,.]+), made via NetBanking, was successfully credited to the beneficiary's account on (\d{2}-\d{2}-\d{4}) at (\d{2}:\d{2}:\d{2}) Ref No\.: (\S+)""")
    private val d2 = DateTimeFormatter.ofPattern("dd-MM-yy")
    private val dMon4 = DateTimeFormatter.ofPattern("dd-MMM-yyyy", Locale.ENGLISH)
    private val dMon2 = DateTimeFormatter.ofPattern("dd-MMM-yy", Locale.ENGLISH)

    private fun hdfc(t: String): Reading? {
        hdfcUpiOut.find(t)?.let { m ->
            val (amt, last4, vpa, name, d, ref) = m.destructured
            return BankTxn("HDFC Bank", "bank", last4, signed(amt, true), null, LocalDate.parse(d, d2), tidy(name), vpa, "UPI", ref, m.value)
        }
        hdfcUpiIn.find(t)?.let { m ->
            val (amt, last4, d, name, vpa, ref) = m.destructured
            return BankTxn("HDFC Bank", "bank", last4, signed(amt, false), null, LocalDate.parse(d, d2), tidy(name), vpa, "UPI", ref, m.value)
        }
        hdfcMandate.find(t)?.let { m ->
            val (amt, last4, towards, umrn, d) = m.destructured
            return BankTxn("HDFC Bank", "bank", last4, signed(amt, true), null, LocalDate.parse(titleMonth(d), dMon4), tidy(towards.substringBefore("/")), null, "MANDATE", umrn, m.value)
        }
        hdfcNeftOut.find(t)?.let { m ->
            // This wording names no account. An empty last4 means: the only HDFC account, if there is exactly one.
            val (amt, d, time, ref) = m.destructured
            val at = LocalDateTime.parse("$d $time", dmy4)
            return BankTxn("HDFC Bank", "bank", "", signed(amt, true), at.atZone(IST).toInstant().toEpochMilli(), at.toLocalDate(), null, null, "NEFT", ref, m.value)
        }
        hdfcBalance.find(t)?.let { m ->
            val (last4, amt, d) = m.destructured
            return Balance("HDFC Bank", last4, minor(amt), LocalDate.parse(titleMonth(d), dMon2), m.value)
        }
        return null
    }

    // ---- Groww ----

    private val growwSip = Regex("""SCHEME NAME (.+?) SIP AMOUNT ₹([0-9,.]+) UNITS ALLOCATED ([0-9.]+) NAV ([0-9.]+) ORDER ID (\S+)""")

    private fun groww(subject: String, t: String): Reading? {
        if (!subject.contains("Units allocated", ignoreCase = true)) return null
        return growwSip.find(t)?.let { m ->
            val (scheme, amt, units, nav, order) = m.destructured
            FundBuy(scheme.trim(), minor(amt), units.toBigDecimal(), nav.toBigDecimal(), order, m.value)
        }
    }

    // ---- helpers ----

    private fun minor(amount: String): Long = amount.replace(",", "").trimEnd('.').toBigDecimal().movePointRight(2).toLong()
    private fun signed(amount: String, outgoing: Boolean): Long = minor(amount).let { if (outgoing) -it else it }
    /** "NOV" -> "Nov" so month names parse whatever case the bank used. */
    private fun titleMonth(d: String): String = d.split("-").let { p -> "${p[0]}-${p[1].lowercase().replaceFirstChar(Char::uppercase)}-${p[2]}" }
    /** Banks send names in capitals; show them in title case. The original stays in the source record. */
    fun tidy(name: String): String = name.trim().let { n ->
        if (n.any(Char::isLowerCase)) n else n.lowercase().split(" ").filter { it.isNotEmpty() }.joinToString(" ") { it.replaceFirstChar(Char::uppercase) }
    }
}
