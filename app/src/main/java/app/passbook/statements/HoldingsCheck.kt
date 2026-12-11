package app.passbook.statements

import java.math.BigDecimal
import java.math.RoundingMode

data class ParsedHolding(val isin: String, val name: String, val quantity: String, val rate: String, val value: String)

data class CheckedHolding(val isin: String, val name: String, val quantity: BigDecimal, val rate: BigDecimal, val valueMinor: Long)

/**
 * A holdings line is kept only if its ISIN, quantity, rate and value are printed in the statement
 * and quantity × rate comes to the value. The lines must then add up to the statement's printed total.
 */
object HoldingsCheck {
    private val isinShape = Regex("^IN[A-Z0-9]{10}$")
    private fun num(s: String): BigDecimal? = s.replace(",", "").trim().toBigDecimalOrNull()?.takeIf { it.signum() >= 0 }
    private fun printed(v: BigDecimal, flat: String): Boolean =
        setOf(v.toPlainString(), v.setScale(2, RoundingMode.HALF_UP).toPlainString(), v.stripTrailingZeros().toPlainString())
            .any { Regex("(?<![0-9.])" + Regex.escape(it) + "(?![0-9])").containsMatchIn(flat) }

    fun check(h: ParsedHolding, text: String): CheckedHolding? {
        val flat = text.replace(",", "")
        val isin = h.isin.trim().uppercase()
        // A long ISIN can wrap onto the next line in the table; its first eleven characters are still printed together.
        if (!isinShape.matches(isin) || !(flat.contains(isin) || flat.contains(isin.take(11)))) return null
        val q = num(h.quantity)?.takeIf { it.signum() > 0 } ?: return null
        val r = num(h.rate) ?: return null
        val v = num(h.value) ?: return null
        if (!printed(q, flat) || !printed(r, flat) || !printed(v, flat)) return null
        // The statement rounds; allow a rupee or half a percent, whichever is larger.
        val slack = maxOf(BigDecimal.ONE, v.multiply(BigDecimal("0.005")))
        if ((q.multiply(r) - v).abs() > slack) return null
        val name = h.name.replace(Regex("\\s+"), " ").trim().ifEmpty { return null }
        return CheckedHolding(isin, name, q, r, v.movePointRight(2).setScale(0, RoundingMode.HALF_UP).toLong())
    }

    /**
     * One line per ISIN. A consolidated statement lists the same share once for each demat account it is held in, and the same
     * fund once per folio: those are added together. A line that comes back twice exactly as it was (same quantity, same value)
     * is the reader repeating itself, and is counted once.
     */
    fun merge(rows: List<CheckedHolding>): List<CheckedHolding> = rows.groupBy { it.isin }.map { (_, lines) ->
        val distinct = lines.distinctBy { it.quantity.stripTrailingZeros() to it.valueMinor }
        if (distinct.size == 1) distinct[0] else distinct[0].copy(quantity = distinct.fold(java.math.BigDecimal.ZERO) { a, b -> a + b.quantity }, valueMinor = distinct.sumOf { it.valueMinor })
    }

    /** True when the lines add up to [total] (within a rupee); null when the statement prints no total. */
    fun addsUp(rows: List<CheckedHolding>, total: String, text: String): Boolean? {
        val t = num(total)?.takeIf { printed(it, text.replace(",", "")) } ?: return null
        return kotlin.math.abs(rows.sumOf { it.valueMinor } - t.movePointRight(2).toLong()) <= 100
    }
}
