package app.passbook.gmail

/**
 * Who really sent a message. Pure, so it is tested without a network.
 *
 * Anyone can email the owner, and a forged bank alert would put a payment that never happened into the ledger. Two things stand
 * between a forger and the ledger: the address is read the way mail software reads it (the angle-address at the end of the From
 * header, never one written inside the display name), and Gmail's own verdict on the sender, which it adds to every message it
 * receives, is checked for an explicit failure.
 */
object Senders {
    private val trailingAddress = Regex("<([^<>]*)>\\s*(?:\\([^()]*\\)\\s*)?$")
    private val comment = Regex("\\([^()]*\\)")

    /**
     * The address a From header names. `"HDFC <alerts@hdfcbank.net>" <x@forger.example>` is from x@forger.example: what sits inside
     * the quotes is only a display name, whatever it looks like.
     */
    fun address(from: String): String {
        val f = from.trim()
        return trailingAddress.find(f)?.groupValues?.get(1)?.trim() ?: f
    }

    /** The display name, or the address when there is none. */
    fun name(from: String): String {
        val f = from.trim()
        val m = trailingAddress.find(f) ?: return f
        return f.substring(0, m.range.first).trim().trim('"').trim().ifEmpty { address(f) }
    }

    /**
     * Whether Gmail's verdict on the message lets it be read as coming from [sender]. [authResults] are the message's
     * Authentication-Results headers in order; Gmail puts its own (named mx.google.com) above any the sender wrote, so the first
     * such one is Gmail's.
     *
     * Refused only on an explicit failure, so mail Gmail gives no verdict on (imported over POP, for instance) is read as before:
     * - DMARC failed, or DMARC passed for a different domain than the one in the From address;
     * - no DMARC verdict, no DKIM signature that passed and SPF did not pass either.
     */
    fun authentic(authResults: List<String>, sender: String): Boolean {
        val gmails = authResults.map { it.replace(Regex("\\s+"), " ").trim() }.firstOrNull { it.startsWith("mx.google.com", ignoreCase = true) } ?: return true
        val clauses = comment.replace(gmails, " ").split(';').drop(1).map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        fun result(method: String) = clauses.filter { it.startsWith("$method=") }.map { it.substringAfter('=').substringBefore(' ').trim() }
        val domain = sender.substringAfterLast('@').lowercase().trim().trimEnd('.')
        val dmarc = clauses.firstOrNull { it.startsWith("dmarc=") }
        if (dmarc != null) {
            val verdict = dmarc.substringAfter('=').substringBefore(' ')
            if (verdict == "fail") return false
            val headerFrom = Regex("header\\.from=([^\\s;]+)").find(dmarc)?.groupValues?.get(1)?.trimEnd('.')
            if (headerFrom != null && !aligned(headerFrom, domain)) return false
            if (verdict == "pass" || verdict == "bestguesspass") return true
        }
        val dkimPassed = "pass" in result("dkim")
        val spfPassed = "pass" in result("spf")
        return dkimPassed || spfPassed
    }

    /** The same organisation's domain: equal, or one a subdomain of the other (mail.hdfcbank.net and hdfcbank.net). */
    private fun aligned(a: String, b: String): Boolean = a == b || a.endsWith(".$b") || b.endsWith(".$a")
}
