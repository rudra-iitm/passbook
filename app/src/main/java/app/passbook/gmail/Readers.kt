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
     * The institution a sender's address belongs to, or null when the address is not one of theirs. The whole domain is checked, not a
     * fragment of it: "hdfcbank@anything.example" and "hdfcbank.example.com" are nobody. Under .bank.in, a registry only regulated
     * banks can register in, the bank's name within the domain is enough; everywhere else the domain must be one listed above.
     */
    fun of(sender: String): String? {
        if (sender.count { it == '@' } != 1) return null
        val d = sender.substringAfter("@").lowercase().trim().trimEnd('.')
        if (d.endsWith(".bank.in")) return d.removeSuffix(".bank.in").let { name -> known.firstOrNull { it.first != "groww" && name.contains(it.first) }?.second }
        return domains.firstOrNull { d == it.first || d.endsWith("." + it.first) }?.second
    }
}

/**
 * Per-institution readers. Each one matches a wording that was checked against real messages.
 * Pure Kotlin: no Android classes, so the readers run in plain unit tests.
 * A reader either recognises a message completely or returns null; nothing is guessed.
 */
object Readers {
    const val VERSION = 1
    private val IST: ZoneId = ZoneId.of("Asia/Kolkata")

    sealed interface Reading { val source: String }

    data class BankTxn(
        val institution: String, val accountKind: String, val last4: String, val amountMinor: Long,
        val at: Long?, val day: LocalDate, val payee: String?, val handle: String?, val mode: String, val reference: String?,
        override val source: String,
    ) : Reading

    data class Balance(val institution: String, val last4: String, val balanceMinor: Long, val day: LocalDate, override val source: String) : Reading

    data class FundBuy(val scheme: String, val amountMinor: Long, val units: BigDecimal, val nav: BigDecimal, val orderId: String, override val source: String) : Reading

    fun read(sender: String, subject: String, body: String): Reading? {
        val text = body.replace(Regex("[\\s\\u00A0\\u200B\\u200C\\uFEFF]+"), " ").trim()
        return when {
            // Who sent it is decided by the full sender domain; mail that only mentions a bank in its address is not read at all.
            else -> when (Institutions.of(sender)) { "Axis Bank" -> axis(text); "HDFC Bank" -> hdfc(text); "Groww" -> groww(subject, text); else -> null }
        }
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
