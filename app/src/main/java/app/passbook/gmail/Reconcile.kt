package app.passbook.gmail

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * The rules that tie separate records of the same money together. Pure Kotlin, so each rule is tested on its own.
 *  - Who the owner is, from how the banks address them, so money to or from that name is known to be their own.
 *  - Which bank debit paid for which fund purchase, allowing for one debit covering several purchases and for stamp duty.
 *  - Which payees are investment rails (the clearing corporations mutual fund money is paid through).
 */
object Reconcile {
    private val greeting = Regex("""Dear\s+(?:Mr\.?|Mrs\.?|Ms\.?|Shri|Smt\.?)?\s*([A-Za-z][A-Za-z .]{3,40}?)\s*,""")
    private val generic = setOf("customer", "card holder", "cardholder", "sir", "madam", "investor", "user", "member", "valued customer", "sir madam", "account holder")

    private fun words(s: String): List<String> = s.lowercase().split(Regex("[^a-z]+")).filter { it.length >= 2 && it !in setOf("mr", "mrs", "ms", "shri", "smt") }

    /** The names banks greet the owner by, as word sets. A name counts once it has been used in at least five emails. */
    fun ownerNames(bodies: Sequence<String>): Set<Set<String>> {
        val seen = HashMap<Set<String>, Int>()
        for (b in bodies) greeting.find(b)?.groupValues?.get(1)?.let { n ->
            val w = words(n)
            if (w.size >= 2 && w.joinToString(" ") !in generic) seen.merge(w.toSet(), 1, Int::plus)
        }
        return seen.filter { it.value >= 5 }.keys
    }

    /** What banks write for money moved between the owner's own accounts, in place of a name. */
    private val self = Regex("""(?i)^\s*(self|own (?:account|a/c)|to self|by self)\s*$""")
    fun isSelf(payee: String?): Boolean = payee != null && self.matches(payee)

    /**
     * Services that carry money for the owner and are nobody's shop and nobody else: card-bill apps, payment gateways, wallets, and
     * the bank's own words for a card bill or an autopay. Money through one of them can be the owner paying their own card.
     */
    private val paymentRail = Regex("""(?i)\b(cred(?:\s*club)?|billdesk|razorpay|payu|amazon\s*pay|paytm|phone\s*pe|google\s*pay|gpay|tata\s*neu|mobikwik|cheq|bbps|credit\s*card\s*payment|cc\s*payment|card\s*payment|autopay)\b""")
    fun isPaymentRail(payee: String?): Boolean = payee != null && paymentRail.containsMatchIn(payee)

    /** A payee that is itself a credit card or its bill: "ICICI Bank Credit Card", "Credit Card Payment", "CC BILL". */
    private val cardBill = Regex("""(?i)\bcredit\s*card\b|\bcard\s*(?:bill|payment)\b|\bcc\s*(?:bill|payment)\b""")
    fun isCardBill(payee: String?): Boolean = payee != null && cardBill.containsMatchIn(payee)

    private val honorific = setOf("mr", "mrs", "ms", "miss", "dr", "shri", "smt", "sri", "kumari")
    /** Words a bank puts around a name on a transfer, which say nothing about whose name it is. */
    private val noise = setOf("neft", "imps", "rtgs", "upi", "cr", "dr", "by", "from", "to", "trf", "transfer", "ft", "inb", "mob", "ib")

    /**
     * Whether [name] can be the owner, whose name is [owner] (lower-case words, as [ownerNames] gives them), however a bank wrote it:
     * any case, spacing and punctuation, initials ("T M VARMA"), words run together ("TARUNMOHAN VARMA") and names cut short. Every word of [name]
     * must be one of the owner's words, its initial, or two or three of them joined; a word that is none of these is someone else.
     */
    fun couldBeOwner(name: String, owner: Set<String>): Boolean {
        val words = name.lowercase().split(Regex("[^a-z]+")).filter { it.isNotEmpty() && it !in honorific && it !in noise }
        if (words.isEmpty() || owner.isEmpty()) return false
        val joined = owner.flatMap { a -> owner.filter { it != a }.flatMap { b -> listOf(a + b) + owner.filter { it != a && it != b }.map { a + b + it } } }.toSet()
        // A bank's field is short, and a name is cut wherever it ends ("TARU", "Tarun Moh", "TARUNMOH"): a word of three letters or
        // more that begins one of the owner's words, or their joined form, is the owner's.
        return words.all { w -> w in owner || w in joined || (w.length == 1 && owner.any { it.startsWith(w) }) ||
            (w.length >= 3 && (owner.any { it.startsWith(w) } || joined.any { it.startsWith(w) })) }
    }

    /**
     * True when [payee] names someone the owner is not: the owner's names are known and the payee could be none of them. With no
     * name learned yet nothing is known to contradict, so a named credit is not taken for someone else's money.
     */
    fun isSomeoneElse(payee: String?, owners: Set<Set<String>>): Boolean =
        payee != null && owners.isNotEmpty() && !isSelf(payee) && !isPaymentRail(payee) && owners.none { couldBeOwner(payee, it) }

    /**
     * True when [payee] is the owner's own name: the same words, or at least two of them with nothing foreign
     * ("Tarun M Varma" would not pass; "TARUN MOHAN VARMA" and "Mr Tarun Mohan Varma" do).
     */
    fun isOwner(payee: String?, owners: Set<Set<String>>): Boolean {
        val w = words(payee ?: return false).toSet()
        if (w.size < 2) return false
        return owners.any { o -> w == o || (w.size >= 2 && o.containsAll(w)) || (o.size >= 2 && w.containsAll(o) && w.size <= o.size + 1) }
    }

    /** A fund house names itself by its group and a fund word: "HDFC MF", "ICICI Prudential AMC", "SBI Funds Management". */
    private const val FUND = """(?:mf|amc|mutual\s*funds?|asset\s*management|funds?\s*management|investment\s*managers)"""
    // A bank's field is short and a name is cut wherever it ends. These are the words that say "fund" and "clearing corporation",
    // with as much of each as must be left for it still to be that word. The same words serve money going in and money coming back.
    /** "Mutual Fund", down to "MUTUAL FU"; "Mutual Finance" is not one. */
    private const val MUTUAL = """mutual\s*fu(?:n(?:ds?)?)?"""
    /** "Indian Clearing Corporation" is "INDIAN CLEARING CORP" on most statements; NSE's is "NSE Clearing" or "NSCCL". */
    private const val CLEARING = """indian\s*clearing|clearing\s*corp\w*|iccl|nse\s*clearing|nsccl"""
    /** "MF" as the last word of a name, or before a folio or order number: "HDFC MF", "ICICI Prudential MF/123", "Axis MF 4471". Not "MF Traders". */
    private const val MF = """mf(?=\s*(?:$|[/-]|\d))"""
    /** "Redemption", with as much of it as a bank's cut may leave, down to "RED". The word must end there: "Reddy" and "Redkar" are people. */
    private const val REDEMPTION = """red(?:e(?:m(?:p(?:t(?:i(?:o(?:ns?)?)?)?)?)?)?)?"""
    private val rail = Regex("""(?i)\b(?:(?:""" +
        // Any fund house, by the words it uses for itself.
        """$MUTUAL|asset\s*management|funds\s*management|investment\s*managers""" +
        // Fund houses whose own name says it, with or without a fund word after it.
        """|nippon\s*india|mirae\s*asset|ppfas|parag\s*parikh|canara\s*robeco|franklin\s*templeton|invesco|dsp|""" +
        // Groups that also sell insurance or run a bank: a fund house only with a fund word.
        """(?:hdfc|icici\s*prudential|sbi|axis|kotak(?:\s*mahindra)?|uti|motilal\s*oswal|aditya\s*birla\s*sun\s*life|tata|edelweiss|quant|bandhan|hsbc)\s*$FUND""" +
        // Clearing corporations, exchanges' fund platforms, registrars and investing apps.
        """|$CLEARING|bse\s*star\s*mf|billdesk\W*mf|zerodha|coin\s*by\s*zerodha|groww|kuvera|indmoney|smallcase|cams|kfintech|kfin\s*technologies|et\s*money""" +
        """)\b|$MF)""")
    /**
     * Money to a fund house, a clearing corporation or an investing platform is an investment, whatever else is known about it. Checked
     * before the merchant table, so "ICICI Prudential MF" is an investment though "ICICI Prudential" (its life insurer) is a bill.
     */
    fun isInvestmentRail(payee: String?): Boolean = payee != null && rail.containsMatchIn(payee)

    /**
     * A name that itself says the money is a fund's or is cleared for one: a fund word, a clearing corporation, an exchange's fund
     * platform. A fund's pooled account for money back is often written short: "MF RED A/C", "MF REDEM POOL". "MF" before any
     * other word says nothing: "MF Reddy" is someone's initials and surname.
     */
    private val fundSaid = Regex("""(?i)\b(?:(?:$MUTUAL|mf\s*$REDEMPTION|redemption|$CLEARING|bse\s*star\s*mf)\b|$MF)""")
    /** Registrars and investing apps: they pay money back out of investments, and each is also a company with staff of its own. */
    private val platforms = Regex("""(?i)\b(?:zerodha|groww|kuvera|indmoney|cams|kfintech|kfin\s*technologies|et\s*money)\b""")
    /**
     * Fund houses that run funds and nothing else, so their own name is enough with no fund word: "PPFAS", "NIPPON INDIA", or a name
     * the bank cut before the word ("FRANKLIN TEMPLETON M"). Groups that also bank, insure or lend (HDFC, Kotak, Tata) are not
     * here: they are a fund only with a fund word.
     */
    private val house = Regex("""(?i)\b(?:nippon\s*india|ppfas|canara\s*robeco|franklin\s*templeton|mirae\s*asset|invesco)\b""")
    /** One of a fund house's schemes, named with the house and "Fund" ("DSP Midcap Fund", "Parag Parikh Flexi Cap Fu"). Two houses carry names a person or a small firm can have, and are known only this way. */
    private val scheme = Regex("""(?i)\b(?:nippon\s*india|ppfas|canara\s*robeco|franklin\s*templeton|mirae\s*asset|invesco|parag\s*parikh|dsp)\b.*\bfu(?:n(?:ds?)?)?\b""")
    /**
     * Words of the company behind a fund house, not of its fund: the asset manager, its trustee, a services or broking arm. Such a
     * company pays its staff, and what it pays is not a fund's money. Each word with as much of it as a bank's cut may leave.
     */
    private val company = Regex("""(?i)\b(?:asset\s*ma\w*|invest\w*|amc|trustee\w*|serv\w*|intern\w*|intl|pvt|private|ltd|limited|llp|capital|sharekhan|financ\w*|global|secur\w*)\b""")
    /**
     * Money in that is not a holding sold. Earned: a dividend (IDCW, or "DIV" as banks cut it), pay and what goes with it (the
     * investing apps and registrars have staff too), and what a fund or its registrar pays a distributor. Or simply not an
     * investment: card points and cashback are "redeemed" as well.
     * "Dividend" is also part of what some schemes are called: "UTI Dividend Yield Fund", "Dividend Opportunities Fund". There it
     * names the scheme and says nothing about what was paid, so it is not read as a dividend when "yield" follows it, or a fund
     * word does, at once or after one more word. "Dividend HDFC Mutual Fund" is still a dividend: there the fund word is the
     * house's name. A dividend that such a scheme pays says so again ("... Dividend Yield Fund IDCW").
     */
    private val earned = Regex("""(?i)\b(?:idcw|div(?:idends?)?\b(?!\s+yield\b)(?!(?:\s+(?!mutual\b)[a-z0-9&]+)?\s+fu(?:n(?:ds?)?)?\b)|interest|sal|salary|payroll|stipend|bonus|incentive|reimb\w*|commission|brokerage|cashback|rewards?)\b""")

    /**
     * True when [payee]'s own words say a fund or a clearing corporation is paying: a fund word, a clearing corporation, or one of
     * a fund house's schemes by name. False for a registrar, a broker, an investing app and a fund house named with no fund word:
     * those pay money back too ([isFromInvestments]), but each is a company, and its name alone does not say whose money it is paying.
     */
    fun saysFund(payee: String?): Boolean = payee != null && (fundSaid.containsMatchIn(payee) || scheme.containsMatchIn(payee))

    /**
     * Money back from investments: a fund sold, paid out by the fund house, its registrar, or the clearing corporation an investing
     * app uses. The other side of [isInvestmentRail], and narrower on purpose: a company called "... Asset Management" also pays its
     * staff, so for money in only a fund word ("Mutual Fund", "MF"), a registrar, a clearing corporation, an investing app or a
     * house that runs nothing but funds counts, and a dividend or a salary never does. [platform]: the payee is a broker or
     * investing app the merchant table already files payments to under Investment (Upstox, Angel One), so what it pays back is the
     * same money returning. [narration]: the statement's own line for this payment, where there is one; a line that says the money
     * was earned ("NEFT CR-SALARY-...") settles it, whatever the payee's name.
     */
    fun isFromInvestments(payee: String?, platform: Boolean = false, narration: String? = null): Boolean =
        payee != null && (platform || saysFund(payee) || platforms.containsMatchIn(payee) || (house.containsMatchIn(payee) && !company.containsMatchIn(payee))) &&
            !earned.containsMatchIn(payee) && (narration == null || !earned.containsMatchIn(narration))

    /**
     * Whether [a] and [b] are one payer under two spellings: the same name once what a bank adds around it is dropped ([PayeeKey]),
     * or one the beginning of the other as whole words ("Groww" and "Groww Invest Tech Pvt Ltd", "Zerodha" and "ZERODHA BROKING").
     * For payers of money back only ([isFromInvestments]), where a brand's name alone and its company's full name are one
     * company; among shops the same test would join "Swiggy" to "Swiggy Instamart".
     */
    fun samePayer(a: String, b: String): Boolean {
        val x = PayeeKey.of(a) ?: return false; val y = PayeeKey.of(b) ?: return false
        return x == y || x.startsWith("$y ") || y.startsWith("$x ")
    }

    /** Money that came in, for [regularPay]: [key] of the payment, who paid it as the bank wrote the name, how much and on which day. */
    class Credit(val key: Int, val payee: String, val amountMinor: Long, val day: LocalDate)

    /**
     * Credits that come like pay: from one payer at least three months running, each about a month after the last (26 to 35 days,
     * so the last working day and the 1st both fit) and within 15% of the one before. A holding sold comes when the owner sells,
     * for whatever it fetched; pay comes on its day for about the same sum. One payer under every spelling of its name
     * ([PayeeKey]) is one payer, and its other credits, which fit no such run, are left out. Returns the keys of the credits in a run.
     */
    fun regularPay(credits: List<Credit>): Set<Int> {
        val out = HashSet<Int>()
        val same = PayeeKey.merge(credits.mapNotNull { PayeeKey.of(it.payee) }.toSet())
        for ((payer, list) in credits.groupBy { c -> PayeeKey.of(c.payee)?.let { same[it] ?: it } }) {
            if (payer == null || list.size < 3) continue
            val byDay = list.sortedBy { it.day }
            val used = HashSet<Int>()
            for (first in byDay) {
                if (first.key in used) continue
                val run = mutableListOf(first)
                for (next in byDay) {
                    if (next.key in used || !next.day.isAfter(run.last().day)) continue
                    val last = run.last()
                    if (ChronoUnit.DAYS.between(last.day, next.day) in 26..35 && kotlin.math.abs(next.amountMinor - last.amountMinor) * 100 <= last.amountMinor * 15) run += next
                }
                if (run.size >= 3) { run.forEach { used += it.key }; out += run.map { it.key } }
            }
        }
        return out
    }

    class Buy(val id: String, val scheme: String, val amountMinor: Long, val day: LocalDate)
    class Debit(val key: Int, val amountMinor: Long, val day: LocalDate)   // amountMinor is positive: what left the account

    /**
     * Pairs each debit with the purchase or purchases it paid for. A debit is paid a few days before units are allotted
     * and is a few rupees more than the amount invested (stamp duty), and one debit may cover up to three purchases made together.
     * Returns debit key to the purchases it covers. Each purchase is used once.
     */
    fun matchBuys(debits: List<Debit>, buys: List<Buy>): Map<Int, List<Buy>> {
        val free = buys.toMutableList()
        val out = LinkedHashMap<Int, List<Buy>>()
        fun fits(debit: Long, sum: Long) = debit >= sum && debit - sum <= maxOf(500L, sum / 500)   // up to ₹5 or 0.2%
        // Exact one-to-one pairs first, so a combined debit cannot take a purchase that has its own debit.
        for (pass in 1..3) for (d in debits.sortedBy { it.day }) {
            if (d.key in out) continue
            val near = free.filter { val gap = ChronoUnit.DAYS.between(d.day, it.day); gap in -1..8 }
            val pick: List<Buy>? = when (pass) {
                1 -> near.filter { fits(d.amountMinor, it.amountMinor) }.minByOrNull { ChronoUnit.DAYS.between(d.day, it.day) }?.let { listOf(it) }
                2 -> near.indices.firstNotNullOfOrNull { i -> (i + 1 until near.size).firstOrNull { j -> near[i].day == near[j].day && fits(d.amountMinor, near[i].amountMinor + near[j].amountMinor) }?.let { j -> listOf(near[i], near[j]) } }
                else -> near.indices.firstNotNullOfOrNull { i -> (i + 1 until near.size).firstNotNullOfOrNull { j -> (j + 1 until near.size).firstOrNull { k ->
                    near[i].day == near[j].day && near[j].day == near[k].day && fits(d.amountMinor, near[i].amountMinor + near[j].amountMinor + near[k].amountMinor) }?.let { k -> listOf(near[i], near[j], near[k]) } } }
            }
            if (pick != null) { out[d.key] = pick; free.removeAll(pick) }
        }
        return out
    }

    /** A card statement's total: what was owed ([owedMinor], positive) when it closed on [closed]. */
    class Bill(val key: String, val owedMinor: Long, val closed: LocalDate)
    /** A payment out of a bank account: [key] of the payment, what left ([paidMinor], positive) and when. */
    class Paid(val key: Int, val paidMinor: Long, val day: LocalDate)

    /**
     * A card bill paid through a payment app shows at the bank as a payment to that app, with nothing to say it was a card bill.
     * The amount gives it away: a payment for exactly a statement's total, to the paisa, made after that statement closed and within
     * fifty days, is that bill being paid. Each payment settles one bill and each bill is settled once; the earliest payment wins.
     * Totals under ₹100 are left alone, since small round sums coincide. Returns payment key to bill key.
     */
    fun billPayments(bills: List<Bill>, paid: List<Paid>): Map<Int, String> {
        val out = LinkedHashMap<Int, String>()
        for (b in bills.sortedBy { it.closed }) {
            if (b.owedMinor < 10_000) continue
            val hit = paid.filter { it.key !in out && it.paidMinor == b.owedMinor && it.day.isAfter(b.closed) && ChronoUnit.DAYS.between(b.closed, it.day) <= 50 }.minByOrNull { it.day } ?: continue
            out[hit.key] = b.key
        }
        return out
    }

    /** Words in a bank's name that do not say which bank it is. */
    private val bankWords = setOf("bank", "card", "credit", "of", "the", "india", "first", "small", "finance", "ltd", "limited")
    private fun issuerWords(name: String): Set<String> = name.lowercase().split(Regex("[^a-z]+")).filter { it.length >= 3 && it !in bankWords }.toSet()

    /**
     * Which of the owner's cards a bill paid from a bank account went into, where no statement's total says ([billPayments]).
     * First the bank the payee names, when it is one of the owner's cards' banks and has one card there: "ICICI Bank Credit Card"
     * paid from an HDFC account is the ICICI card, not the HDFC one. Failing that, the one card of the bank the money left, or the
     * only card there is. Null when none of these settles it, and then no card is said to have been paid. [bank] is the name of the
     * account the money left ("HDFC Bank"); [cards] are the owner's cards, by id, with their account names ("ICICI Bank Card").
     * [inView]: the cards the ledger lists, where the owner's first day leaves some out (null: all of them). A card heard from only
     * before that day is on no page, and must not stop the one card the owner sees from being "the one card": each "one card" above
     * is looked for among the cards in view first, and among them all only where none of those it is choosing between is in view.
     * So a bill whose payee names the bank of a card that is not listed still goes to that card.
     */
    fun cardPaid(bank: String, payee: String?, cards: Map<Long, String>, inView: Set<Long>? = null): Long? {
        fun issuer(card: String) = card.removeSuffix(" Card")
        fun one(of: Set<Long>) = (if (inView == null) of else of.filter { it in inView }.ifEmpty { of }).singleOrNull()
        val said = payee?.let(::issuerWords).orEmpty()
        val named = cards.values.map(::issuer).distinct().filter { issuerWords(it).any { w -> w in said } }
        if (named.size == 1) return one(cards.filterValues { issuer(it) == named.single() }.keys)
        return one(cards.filterValues { issuer(it) == bank }.keys) ?: one(cards.keys)
    }

    private val standing = Regex("""(?i)\b(mandate\w*|autopay|auto[- ]?debit|standing instruction|e-?nach|nach|si[- ]debit|recurring)\b""")
    /** True when the bank's own wording says a payment was taken under a standing instruction: an autopay, a mandate, a NACH debit. */
    fun isStanding(text: String?): Boolean = text != null && standing.containsMatchIn(text)

    /** One movement of money for [refunds]. [amountMinor] is signed like the ledger; [free] is false when its category is already settled. */
    class Move(val key: Int, val payee: String?, val amountMinor: Long, val day: LocalDate, val free: Boolean)

    /**
     * Pairs money that came back with the payment it undoes: the same payee, exactly the same amount, the payment first and the
     * money back within 60 days. Each payment is refunded once; of several candidates the latest payment before the refund is taken.
     * Returns the incoming movement's key to the payment's key.
     */
    fun refunds(moves: List<Move>): Map<Int, Int> {
        val out = LinkedHashMap<Int, Int>()
        val used = HashSet<Int>()
        for (back in moves.filter { it.amountMinor > 0 && it.free && it.payee != null }.sortedBy { it.day }) {
            val paid = moves.filter { it.amountMinor == -back.amountMinor && it.payee == back.payee && it.key !in used && it.free && ChronoUnit.DAYS.between(it.day, back.day) in 0..60 }.maxByOrNull { it.day } ?: continue
            out[back.key] = paid.key; used += paid.key
        }
        return out
    }

    /**
     * Money back that is less than what was paid: one item of an order returned, or a fee kept. The same payee, a payment of
     * more than the amount returned, within 60 days. Exact refunds ([refunds]) are taken first and passed in as [taken]; a
     * payment may be part-refunded more than once, as long as the parts do not come to more than was paid.
     * Returns the incoming movement's key to the payment's key.
     */
    fun partRefunds(moves: List<Move>, taken: Map<Int, Int>): Map<Int, Int> {
        val out = LinkedHashMap<Int, Int>()
        val left = HashMap<Int, Long>()
        for (back in moves.filter { it.amountMinor > 0 && it.free && it.payee != null && it.key !in taken.keys }.sortedBy { it.day }) {
            val paid = moves.filter { it.amountMinor < 0 && it.payee == back.payee && it.free && it.key !in taken.values && ChronoUnit.DAYS.between(it.day, back.day) in 0..60 &&
                (left[it.key] ?: -it.amountMinor) > back.amountMinor }.maxByOrNull { it.day } ?: continue
            out[back.key] = paid.key; left[paid.key] = (left[paid.key] ?: -paid.amountMinor) - back.amountMinor
        }
        return out
    }

    private val undone = Regex("""(?i)\b(revers(al|ed)|refund(ed)?|returned|failed|credited back)\b""")
    /** One movement for [reversals]: [accountId] it happened on, and the wording of the record that announced it. */
    class Raw(val key: Int, val accountId: Long, val amountMinor: Long, val day: LocalDate, val named: Boolean, val text: String, val free: Boolean)

    /**
     * A payment the bank took and gave back: a credit that names no payee, on the same account, for exactly the amount of a
     * payment made in the five days before, whose own wording says it is a reversal or refund. Returns credit key to payment key.
     */
    fun reversals(moves: List<Raw>): Map<Int, Int> {
        val out = LinkedHashMap<Int, Int>()
        val used = HashSet<Int>()
        for (back in moves.filter { it.amountMinor > 0 && it.free && !it.named && undone.containsMatchIn(it.text) }.sortedBy { it.day }) {
            val paid = moves.filter { it.amountMinor == -back.amountMinor && it.accountId == back.accountId && it.key !in used && it.free && ChronoUnit.DAYS.between(it.day, back.day) in 0..5 }.maxByOrNull { it.day } ?: continue
            out[back.key] = paid.key; used += paid.key
        }
        return out
    }

    /** A balance a bank stated at a moment, and a movement on the same account. Amounts are signed like the ledger. */
    class Stated(val at: Long, val balanceMinor: Long)
    class Moved(val at: Long, val amountMinor: Long)
    /** Between two stated balances the movements seen came to [seenMinor], but the balance changed by [changedMinor]. */
    data class Drift(val fromAt: Long, val toAt: Long, val seenMinor: Long, val changedMinor: Long) { val gapMinor: Long get() = changedMinor - seenMinor }

    /**
     * Where a bank's own balances disagree with the payments read between them. Each pair of consecutive stated balances is
     * checked: the second should be the first plus everything that moved in between. A gap means money moved that no alert or
     * statement row announced (or one was read twice). Only gaps are returned, oldest first. Nothing is assumed about the gap.
     */
    fun drift(stated: List<Stated>, moved: List<Moved>): List<Drift> {
        val s = stated.sortedBy { it.at }
        return s.zipWithNext().mapNotNull { (a, b) ->
            if (a.at == b.at) return@mapNotNull null
            val seen = moved.filter { it.at > a.at && it.at <= b.at }.sumOf { it.amountMinor }
            Drift(a.at, b.at, seen, b.balanceMinor - a.balanceMinor).takeIf { it.gapMinor != 0L }
        }
    }
}
