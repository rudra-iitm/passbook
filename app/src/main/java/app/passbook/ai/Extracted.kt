package app.passbook.ai

import app.passbook.data.Email
import app.passbook.data.EmailReading
import app.passbook.gmail.Readers
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs

/** What a language model says an email contains. Untrusted until [Verify] has checked it against the email. */
data class Extracted(
    val type: String, val direction: String = "", val amount: String = "", val last4: String = "", val accountKind: String = "",
    val institution: String = "", val date: String = "", val time: String = "", val payee: String = "", val payeeRaw: String = "",
    val mode: String = "", val reference: String = "", val category: String = "",
    val scheme: String = "", val units: String = "", val nav: String = "", val orderId: String = "",
)

object Categories {
    val outgoing = listOf("Groceries", "Eating out", "Transport", "Shopping", "Health", "Subscriptions", "Bills", "Travel", "Entertainment", "Rent", "Investment", "People", "Fees and charges", "Card payment")
    val incoming = listOf("Salary", "Refund", "Other income")
    val all = outgoing + incoming
}

/**
 * A model can misread a digit, so nothing it says about money is taken on trust:
 * the amount, the account digits and the reference must each appear in the email itself.
 * A reading that fails is dropped and the next reader gets the email.
 */
object Verify {
    private val IST: ZoneId = ZoneId.of("Asia/Kolkata")

    fun normalise(email: Email): String = (email.subject + " " + email.body).replace(Regex("[\\s\\u00A0\\u200B\\u200C\\uFEFF]+"), " ")

    /**
     * The amount must be printed whole: "100" is not found in "100.75", nor "1000" in "11000".
     * A full stop straight before it is allowed unless a digit precedes that: banks write "Rs.100.75", which used to be refused.
     */
    internal fun amountInText(amount: BigDecimal, text: String): Boolean {
        val flat = text.replace(",", "")
        val forms = setOf(amount.setScale(2, java.math.RoundingMode.UNNECESSARY).toPlainString(), amount.stripTrailingZeros().toPlainString(), amount.setScale(1, java.math.RoundingMode.DOWN).toPlainString())
        return forms.any { f -> Regex("(?<![0-9])(?<![0-9]\\.)" + Regex.escape(f) + "(?![0-9]|\\.[0-9])").containsMatchIn(flat) }
    }

    private fun money(s: String): BigDecimal? = s.replace(",", "").replace("₹", "").trim().toBigDecimalOrNull()?.takeIf { it.signum() > 0 && it.scale() <= 2 }

    fun toReading(x: Extracted, email: Email, readBy: String): EmailReading? {
        val text = normalise(email)
        val received = Instant.ofEpochMilli(email.receivedAt).atZone(IST)
        return when (x.type.lowercase()) {
            "none" -> EmailReading(email.id, readBy, "none")
            // A payment the bank refused moved no money, whatever a model made of it.
            "transaction" -> if (Readers.refused(text)) EmailReading(email.id, readBy, "none") else {
                val amount = money(x.amount) ?: return null
                if (!amountInText(amount, text)) return null
                val last4 = x.last4.filter(Char::isDigit)
                if (last4.isNotEmpty() && (last4.length !in 3..6 || !text.contains(last4))) return null
                val outgoing = when (x.direction.lowercase()) { "out" -> true; "in" -> false; else -> return null }
                val institution = x.institution.trim().takeIf { it.length in 2..40 } ?: return null
                // The date must be close to when the email arrived; otherwise the arrival day is used.
                val day = runCatching { LocalDate.parse(x.date.trim()) }.getOrNull()?.takeIf { abs(it.toEpochDay() - received.toLocalDate().toEpochDay()) <= 3 } ?: received.toLocalDate()
                val time = runCatching { LocalTime.parse(x.time.trim()) }.getOrNull()
                val raw = x.payeeRaw.trim().takeIf { it.length in 2..80 && text.contains(it, ignoreCase = true) }
                val name = x.payee.trim().takeIf { raw != null && it.length in 2..40 } ?: raw?.let(Readers::tidy)
                val allowed = if (outgoing) Categories.outgoing else Categories.incoming
                EmailReading(
                    email.id, readBy, "txn", institution, if (x.accountKind.equals("card", true)) "card" else "bank", last4,
                    amount.movePointRight(2).toLong().let { if (outgoing) -it else it }, day.toString(),
                    time?.let { day.atTime(it).atZone(IST).toInstant().toEpochMilli() },
                    name, raw, x.mode.trim().uppercase().take(12).ifEmpty { "OTHER" },
                    x.reference.trim().takeIf { it.length >= 6 && text.contains(it) },
                    allowed.firstOrNull { it.equals(x.category.trim(), ignoreCase = true) },
                    source = quote(text, amount),
                )
            }
            "balance" -> {
                val amount = money(x.amount) ?: return null
                val last4 = x.last4.filter(Char::isDigit)
                if (!amountInText(amount, text) || last4.length !in 3..6 || !text.contains(last4)) return null
                EmailReading(email.id, readBy, "balance", x.institution.trim().take(40).ifEmpty { return null }, "bank", last4, amount.movePointRight(2).toLong(),
                    received.toLocalDate().toString(), source = quote(text, amount))
            }
            "fund_purchase" -> {
                val amount = money(x.amount) ?: return null
                val scheme = x.scheme.trim()
                if (!amountInText(amount, text) || scheme.length < 4 || !text.contains(scheme, ignoreCase = true)) return null
                val units = x.units.trim().takeIf { it.toBigDecimalOrNull() != null && text.contains(it) } ?: return null
                val nav = x.nav.trim().takeIf { it.toBigDecimalOrNull() != null && text.contains(it) } ?: return null
                EmailReading(email.id, readBy, "fund", amountMinor = amount.movePointRight(2).toLong(), scheme = scheme, units = units, nav = nav,
                    orderId = x.orderId.trim().takeIf { it.isNotEmpty() && text.contains(it) } ?: email.id, source = quote(text, amount))
            }
            else -> null
        }
    }

    /** The stretch of the email around the amount: what a person would point at as the evidence. */
    private fun quote(text: String, amount: BigDecimal): String {
        val flat = amount.stripTrailingZeros().toPlainString().substringBefore(".")
        val i = text.replace(",", "").indexOf(flat).let { if (it < 0) 0 else it }
        val start = (i - 120).coerceAtLeast(0); val end = (i + 260).coerceAtMost(text.length)
        return text.substring(start, end).trim()
    }

    /** The exact, rule-based reading of the same email, in the same shape, when the wording is one the rules know. */
    fun fromRules(email: Email): EmailReading? = when (val r = Readers.read(email.sender, email.subject, email.body)) {
        is Readers.BankTxn -> EmailReading(email.id, "rules", "txn", r.institution, r.accountKind, r.last4, r.amountMinor, r.day.toString(), r.at, r.payee, r.payee, r.mode, r.reference, null, source = r.source)
        is Readers.Balance -> EmailReading(email.id, "rules", "balance", r.institution, "bank", r.last4, r.balanceMinor, r.day.toString(), source = r.source)
        is Readers.FundBuy -> EmailReading(email.id, "rules", "fund", amountMinor = r.amountMinor, scheme = r.scheme, units = r.units.toPlainString(), nav = r.nav.toPlainString(), orderId = r.orderId, source = r.source)
        null -> null
    }

    /**
     * A model's reading of an email the rules also read as a payment, combined in memory while the ledger is built (the stored
     * reading is never changed). A reader written for this bank's own wording ([Readers.exact]) reads every word, so the amount,
     * which way it went, the account and the day are its. The cautious general reader only finds an amount next to "debited" or
     * "credited", so it is trusted for those two and nothing else: its account pattern takes "card ending 4821" for an account.
     * Everything else stays as the model read it, the time included: a transaction's id is made from its moment, and the owner's
     * notes and one-off choices hang off that id. A category is kept only where it fits the direction.
     */
    fun settle(ai: EmailReading, rules: EmailReading?, email: Email): EmailReading {
        if (rules?.kind != "txn" || ai.readBy == "rules") return ai
        val exact = Readers.exact(email.sender)
        if (ai.kind != "txn") return if (exact) rules.copy(agreesWithRules = false) else ai
        val amount = rules.amountMinor ?: return ai
        val allowed = if (amount < 0) Categories.outgoing else Categories.incoming
        val settled = if (exact) ai.copy(amountMinor = amount, accountKind = rules.accountKind, last4 = rules.last4, day = rules.day) else ai.copy(amountMinor = amount)
        return settled.copy(category = ai.category?.takeIf { it in allowed }, agreesWithRules = ai.agreesWithRules ?: agree(ai, rules))
    }

    fun agree(a: EmailReading, rules: EmailReading?): Boolean? = when {
        rules == null -> null
        a.kind != rules.kind -> false
        else -> a.amountMinor == rules.amountMinor && (a.last4.isNullOrEmpty() || rules.last4.isNullOrEmpty() || a.last4 == rules.last4)
    }
}
