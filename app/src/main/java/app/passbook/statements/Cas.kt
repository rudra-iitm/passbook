package app.passbook.statements

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

/**
 * The consolidated account statement (CAS): one PDF a month from a depository (NSDL or CDSL) listing every demat holding and
 * mutual fund folio held under the owner's PAN, whichever broker or fund house each is with. A registrar's CAS (CAMS, KFintech)
 * lists fund folios the same way. It is read as a holdings statement is, and since it covers every broker it is preferred to one
 * broker's own statement of about the same date ([StatementDao.latestHoldings]).
 */
object Cas {
    const val NSDL = "NSDL CAS"
    const val CDSL = "CDSL CAS"
    const val REGISTRAR = "CAMS and KFintech CAS"
    /** The names a CAS is stored under. Each ends in "CAS", which is how one is told from a broker's statement. */
    val names: List<String> = listOf(NSDL, CDSL, REGISTRAR)

    /** A sender is one of these domains exactly, or a subdomain of one: a lookalike that merely contains the name is not. */
    private val domains = listOf("nsdl.co.in" to NSDL, "nsdl.com" to NSDL, "cdslindia.co.in" to CDSL, "cdslindia.com" to CDSL, "cdslstatement.com" to CDSL,
        "camsonline.com" to REGISTRAR, "kfintech.com" to REGISTRAR)

    /** Which CAS [sender]'s address is the issuer of, or null when it is not one. */
    fun institution(sender: String): String? {
        val host = sender.substringAfterLast('@').trim().trimEnd('>').lowercase()
        return domains.firstOrNull { (d, _) -> host == d || host.endsWith(".$d") }?.second
    }

    fun isCas(institution: String?): Boolean = institution != null && institution.endsWith("CAS")

    /** What Gmail is asked for CAS mail by. */
    fun query(days: Int): String =
        "from:(nsdl OR cdslindia OR cdslstatement OR camsonline OR kfintech) has:attachment filename:pdf subject:(CAS OR \"Consolidated Account Statement\") newer_than:${days}d"

    /** What these PDFs open with, where the issuer's own published rule is known. */
    fun passwordHint(institution: String?): String? = when (institution) {
        NSDL, CDSL -> "A CAS opens with your PAN, in capital letters (the first holder's PAN for a joint account)."
        REGISTRAR -> "This statement opens with the password you chose when you asked CAMS or KFintech for it."
        else -> null
    }
}

/** What the reader said an EPF passbook's last line holds, as text exactly as it answered. */
data class ParsedEpf(val memberId: String, val establishment: String, val asOn: String, val employee: String, val employer: String, val pension: String, val total: String)

/**
 * A member's provident fund balance as one EPFO passbook states it: the employee's and the employer's share, each with its
 * interest so far. Those two are the balance. The pension contribution (EPS) is printed beside them but is not money that can be
 * withdrawn as a balance, so it is kept apart and never added in.
 */
@androidx.room.Entity
data class EpfBalance(
    @androidx.room.PrimaryKey val docId: String,
    val member: String,                  // the member ID as printed; kept on the phone only
    val establishment: String,
    val asOn: String?,                   // yyyy-MM-dd of the passbook's last line
    val employeeMinor: Long,
    val employerMinor: Long,
    val pensionMinor: Long?,
) {
    val balanceMinor: Long get() = employeeMinor + employerMinor
}

/** Nothing the reader says about a passbook is taken on trust: every figure must be printed in it. */
object EpfCheck {
    private fun rupees(s: String): BigDecimal? = s.replace(",", "").replace("₹", "").trim().toBigDecimalOrNull()?.takeIf { it.signum() >= 0 }
    private fun printed(v: BigDecimal, flat: String): Boolean =
        setOf(v.toPlainString(), v.setScale(2, RoundingMode.HALF_UP).toPlainString(), v.stripTrailingZeros().toPlainString(), v.setScale(0, RoundingMode.DOWN).toPlainString().takeIf { v.scale() <= 0 || v.remainder(BigDecimal.ONE).signum() == 0 })
            .filterNotNull().any { Regex("(?<![0-9.])" + Regex.escape(it) + "(?![0-9])").containsMatchIn(flat) }
    private fun minor(v: BigDecimal): Long = v.movePointRight(2).setScale(0, RoundingMode.HALF_UP).toLong()

    /**
     * The balance, or null when it cannot be relied on: either share is not printed in [text], both are nothing, or the passbook
     * prints a total that the two shares do not add up to. A total the reader gave that is not printed is ignored.
     */
    fun check(p: ParsedEpf, text: String, docId: String = ""): EpfBalance? {
        val flat = text.replace(",", "")
        val employee = rupees(p.employee)?.takeIf { printed(it, flat) } ?: return null
        val employer = rupees(p.employer)?.takeIf { printed(it, flat) } ?: return null
        if ((employee + employer).signum() <= 0) return null
        val total = rupees(p.total)?.takeIf { it.signum() > 0 && printed(it, flat) }
        if (total != null && (total - employee - employer).abs() > BigDecimal.ONE) return null
        val pension = rupees(p.pension)?.takeIf { printed(it, flat) }
        val asOn = runCatching { LocalDate.parse(p.asOn.trim()) }.getOrNull()
        return EpfBalance(docId, p.memberId.trim(), p.establishment.replace(Regex("\\s+"), " ").trim(), asOn?.toString(), minor(employee), minor(employer), pension?.let(::minor))
    }
}

/** What the passbooks read so far come to. A member who changed jobs has a passbook per employer; each one's newest counts. */
object Epf {
    const val LABEL = "Provident fund (EPF)"
    /** The newest passbook of each member ID. */
    fun current(all: List<EpfBalance>): List<EpfBalance> = all.groupBy { it.member.ifBlank { it.docId } }.values.map { list -> list.maxWith(compareBy<EpfBalance> { it.asOn ?: "" }.thenBy { it.docId }) }.sortedBy { it.docId }
    fun totalMinor(all: List<EpfBalance>): Long = current(all).sumOf { it.balanceMinor }
    /** The day the figure is for: the oldest of the passbooks in it, so it is never said to be newer than it is. */
    fun asOn(all: List<EpfBalance>): LocalDate? = current(all).mapNotNull { e -> e.asOn?.let { runCatching { LocalDate.parse(it) }.getOrNull() } }.minOrNull()
}
