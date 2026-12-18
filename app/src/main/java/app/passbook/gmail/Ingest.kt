package app.passbook.gmail

import app.passbook.data.Account
import app.passbook.data.FundBuy
import app.passbook.data.PassbookDao
import app.passbook.data.RawRecord
import app.passbook.data.Seed
import app.passbook.data.Txn
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

/**
 * Rebuilds the ledger from the stored emails. The emails are the record; the ledger is derived,
 * so it can be thrown away and rebuilt whenever a reader improves.
 */
object Ingest {
    /**
     * The version of the rules this file builds the ledger by. Raise it whenever a change can make an existing ledger come out
     * differently on its next rebuild: before the first rebuild under new rules a copy of both databases is kept ([LedgerRules]).
     */
    const val RULES = 11   // 2: a matched refund nets against its payment's category and month. 3: emails read again by newer rules (Canara). 4: statement rows meet alerts by reference whatever the day, and lend their payee. 5: an alert statements that add up prove never moved money is not counted. 6: a card bill paid from a bank account goes to the card its payee names before the bank's own card, and one the statements prove never happened pays no card. 7: a card bill's debit at the bank pairs with the card's credit for it up to five days later. 8: money back from a fund, registrar, clearing corporation or investing app is a transfer out of investments, not income. 9: the first day only hides payments, so balances count the ones before it and the rest are filed as if it were not set; money to or from a clearing corporation or fund is known by its cut-short name, and money back from a broker is not income. 10: money back is not hidden from income when its reader called it salary or it comes monthly like pay, a statement row with no payee is filed by its narration, a house that only runs funds is known by its own name, a payment to a fund is never half of an own transfer, and a balance counts a payment from its statement's last days that the statement does not list. 11: with a first day chosen, "the only account of this bank" and "the only card" are the only ones the ledger lists, so an account heard from only before that day no longer leaves a nameless alert, a debit card's purchase, a statement with no number or a card bill without a home, and the accounts listed are numbered without the ones that are not; money from a person whose name begins "MF", or from a short name that is all the bank wrote, is not taken for a fund sold, a scheme called "Dividend Yield" is not a dividend, and what the owner says of a payer of money back holds under every spelling of its name; a balance says which days no mail was read for by the day mail was fetched from, where the sync has kept it, not by the first day chosen
    private val IST: ZoneId = ZoneId.of("Asia/Kolkata")
    private val monthKey = DateTimeFormatter.ofPattern("yyyy-MM")
    private const val CARD_PAYMENT = 10L   // Seed category "Card payment"
    private const val INVESTMENT = 15L     // Seed category "Investment"
    private const val REFUND = 11L         // Seed category "Refund"
    private const val SALARY = 8L          // Seed category "Salary"
    private val dayMonth = DateTimeFormatter.ofPattern("d MMM", java.util.Locale.ENGLISH)
    /** How many days after an alert a statement can post its payment. */
    private const val POSTING_DAYS = 3L
    /** How many days after a card bill left the bank the card's own credit for it can arrive, when the bill went through a gateway. */
    private const val LATE_CARD_CREDIT_DAYS = 5L
    private val debitCard = Regex("debit\\s+card", RegexOption.IGNORE_CASE)

    /**
     * [matched]: statement rows that confirmed an alert, per statement. [added]: rows no alert had announced. These two,
     * [transactions] and [accounts] count what the ledger shows: nothing dated before the owner's first day.
     */
    data class Result(val emails: Int, val transactions: Int, val accounts: Int, val fundBuys: Int, val matched: Map<String, Int> = emptyMap(), val added: Map<String, Int> = emptyMap(),
        val unsettled: List<app.passbook.ai.PayeeJudge.Question> = emptyList(), val settled: List<app.passbook.ai.PayeeJudge.Example> = emptyList(),
        /** Per account ("name|masked"), where its stated balances and the payments read between them disagree. */
        val drifts: Map<String, List<Reconcile.Drift>> = emptyMap(),
        /**
         * Per account ("name|masked"), the first and last day after its balance was stated from which no mail has been read: a
         * payment on one of those days is missing from the balance, and the account's own balance source says so.
         */
        val unread: Map<String, Pair<LocalDate, LocalDate>> = emptyMap())

    /** One line of a read statement. [amountMinor] is signed like the ledger. */
    class StatementLine(val day: LocalDate, val amountMinor: Long, val description: String, val payee: String?, val category: String?, val mode: String?, val reference: String?, val balanceMinor: Long?, val number: Int,
        /** The day the payment was made, where the statement prints it apart from the day it was posted ([day]). */
        val txnDay: LocalDate? = null)

    /**
     * A statement that has been read and checked. [closingMinor] is signed like the ledger: what is owed on a card is negative.
     * [readBy] is who read it: "cloud" (Gemini) or "rules" (on the phone), and is the source of the categories its own rows carry.
     */
    class Statement(
        val docId: String, val institution: String, val kind: String, val last4: String, val from: LocalDate?, val to: LocalDate?, val closingMinor: Long?, val balanced: Boolean?,
        val origin: String, val receivedAt: Long, val label: String, val rows: List<StatementLine>, val readBy: String = "cloud",
    )

    private class Pending(
        val accountId: Long, var reading: Readers.BankTxn, val postedAt: Long, val sender: String, val receivedAt: Long, var categoryId: Long? = null, var source: String = "rules",
        var statement: Statement? = null, var line: StatementLine? = null, val fromStatement: Boolean = false, var note: String? = null, var display: String? = null,
        /** The bank's wording says this was taken under a standing instruction (autopay, mandate). */
        var standing: Boolean = false,
        /** Read by a model, and the email's own words do not say the money went the way it read. */
        val doubtful: Boolean = false,
        /** Kept as filed, and put in the owner's review queue to be confirmed ([CHECK]). */
        var check: Boolean = false,
        /** The category the reader that read it voted for. */
        val voted: String? = null,
    ) {
        /** Statements that add up cover its day and the days a payment can take to post, and none has it: it is not counted. */
        var absent: Boolean = false
        /** A statement that adds up covers its day but not every day it could have posted on, so nothing is proved yet. */
        var unproved: Statement? = null
        /** Money back from investments, filed as a transfer by rule ([MONEY_BACK] is its note). */
        var paidBack: Boolean = false
        /** A note that says how the row is counted on a guess and asks the owner to confirm it. Left off once the owner has filed the row. */
        var ask: String? = null
    }

    const val UNCHECKED_ROW = "From a statement that does not add up; this row is unchecked."

    /**
     * The note on money back from investments. It says how the row is counted, so it is left off a row the owner has filed themselves.
     * The payer's name does not say what was held (a broker pays for shares, a bare "redemption" can be a deposit or a bond that
     * matured), so the note names them as examples and claims none.
     */
    const val MONEY_BACK = "Money back from investments, such as a fund or shares sold or a deposit or bond that matured, so it is not counted as money in. If it was income, change its category."

    /** The note on money from a broker, an investing app, a registrar or a fund house that arrives like pay ([Reconcile.regularPay]). */
    const val LIKE_PAY = "This comes every month for about the same sum, like pay, so it is counted as money in and not as money back from investments. If it was a holding sold, file it under Investment."

    /** The note on an alert that statements which add up prove never moved money ([app.passbook.data.NotCounted]). */
    const val NOT_IN_STATEMENT = "Not in your bank's statement for these days, ${app.passbook.data.NotCounted.MARK}, so it is not counted. The payment may have failed, or been announced twice."

    /** The category source of a transaction kept as filed but waiting in the review queue for the owner to confirm it. */
    const val CHECK = "check"

    /**
     * The kind of [RawRecord] that says which card a card bill paid from a bank account went into; its origin is the card's
     * "name|masked". The Cards page reads it ([PassbookDao.paidInto]) rather than guess again. It is not a source of the payment,
     * so the payment's own page does not list it ([PassbookDao.records]).
     */
    const val PAID_INTO = "card"

    /**
     * The kind of [RawRecord] that says which fund purchase a bank payment paid for; its origin is the purchase's order id, and a
     * payment that covered several purchases has one for each. A holding's page reads it ([PassbookDao.paidFor]) rather than pair
     * the two again: paired a second time, from the stored rows in another order, two purchases of one amount on one day could
     * each be shown the other's payment. Like [PAID_INTO] it is not a source of the payment ([PassbookDao.records]).
     */
    const val PAID_FOR = "purchase"

    private val umrn = Regex("(?i)\\bUMRN\\b")
    /** The reference is a standing mandate's (its UMRN), the same on every debit it takes, not one payment's own. */
    private fun mandate(r: Readers.BankTxn) = r.mode == "MANDATE" || umrn.containsMatchIn(r.source)

    private fun bank(sender: String, said: String?, kind: String?): String? =
        // Only the sender's address names the institution. A reader's own idea of the bank ([said]) is not used: it comes from the
        // email's text, which anyone can write, and an unknown sender must never be able to open an account in the ledger.
        Institutions.of(sender)?.let { if (kind == "card" && !it.endsWith("Card")) "$it Card" else it }

    /** What an account's balance source adds when no mail was read for the days [first] to [last], which come after its balance was stated. */
    private fun unreadNote(first: LocalDate, last: LocalDate): String =
        if (first == last) "No mail of ${first.format(dayMonth)} has been read, so a payment on that day is not in this figure"
        else "No mail from ${first.format(dayMonth)} to ${last.format(dayMonth)} has been read, so payments on those days are not in this figure"

    /**
     * [from]: the owner's chosen first day. Payments dated before it are left out of the ledger, whether an alert or a statement row
     * announced them, and that is all the day does. The ledger is worked out from every stored email and statement row, as it would
     * be with no first day, and only then are the earlier payments left out of what is stored. So what an account holds never
     * depends on the day (a balance is what the bank stated plus every payment after that, shown or not), and neither does what a
     * payment that stays is: the half of an own transfer that arrived on the first day is still a transfer, and money back for a
     * payment made before it is still a refund. Where mail between the day a balance was stated and the first day was never
     * fetched, the balance cannot be right, and its source says so ([Result.unread]).
     * One thing does follow the day: which accounts are listed. An account heard from only before it is on no page, and where a
     * payment or a statement names no account, "the only account of its bank" means the only one that is listed.
     */
    suspend fun rebuild(dao: PassbookDao, statements: List<Statement> = emptyList(), manual: app.passbook.data.ManualDao? = null, from: LocalDate? = null,
        /** Balances the owner has typed in from their bank's own app, by account ("name|masked"). */
        stated: Map<String, Reconcile.Stated> = emptyMap(),
        /** The owner's routines ([app.passbook.data.Routines]), applied last; null leaves routines out. */
        routines: app.passbook.data.RoutineBook.Run? = null,
        /**
         * The owner's own categories ([app.passbook.data.Categories]): put in the Category table beside the built-in list, so the owner's
         * rules and choices that file payments under them hold. Nothing automatic ever files a payment under one of them.
         */
        categories: app.passbook.data.CategoryBook = app.passbook.data.CategoryBook(),
        /**
         * The earliest day a fetch of mail has completed for ([MailReach]), as the sync keeps it: mail from this day on has been
         * read. A balance stated before it says which days in between it knows nothing of ([Result.unread]). Null where no such
         * day has been kept yet; mail is then taken to reach back to [from], or to the oldest stored email if that is earlier.
         */
        mailFrom: LocalDate? = null): Result? {
        val emails = dao.allEmails()
        val byId = emails.associateBy { it.id }
        val labels = HashMap<Readers.BankTxn, Pair<String?, String>>()   // category name and which reader, per transaction
        val doubtful = HashSet<Readers.BankTxn>()   // a model's reading whose direction the email's own words do not bear out
        val fundDay = HashMap<Readers.FundBuy, String?>()   // the allotment day a fund purchase's reading gives, if any
        val readings = dao.allReadings().mapNotNull { stored ->
            val e = byId[stored.emailId] ?: return@mapNotNull null
            // Where the rules read the same email as a payment, they settle the money ([app.passbook.ai.Verify.settle]), here in memory
            // only: the stored reading is left as its reader gave it. agreesWithRules is null only when the rules read nothing there.
            val rules = if (stored.readBy != "rules" && stored.agreesWithRules != null) runCatching { app.passbook.ai.Verify.fromRules(e) }.getOrNull() else null
            val x = app.passbook.ai.Verify.settle(stored, rules, e)
            // The moment the transaction is filed at is worked out from the stored reading, exactly as it always was: its id is made
            // from that moment, and the owner's notes, tags and one-off choices hang off the id. Settling may correct the day the
            // money is counted on; it never moves the transaction to a new id.
            val anchor = (if (stored.kind == "txn" && stored.day != null) stored else x).let { s -> s.atMs ?: s.day?.let { d -> runCatching { LocalDate.parse(d) }.getOrNull() }?.let { d ->
                if (Instant.ofEpochMilli(e.receivedAt).atZone(IST).toLocalDate() == d) e.receivedAt else d.atTime(12, 0).atZone(IST).toInstant().toEpochMilli() } }
            val reading: Readers.Reading? = when (x.kind) {
                // A payment the bank refused moved no money; this also drops such readings stored before that check was made.
                "txn" -> if (Readers.refused(app.passbook.ai.Verify.normalise(e))) null else Readers.BankTxn(bank(e.sender, x.institution, x.accountKind) ?: return@mapNotNull null, x.accountKind ?: "bank", x.last4.orEmpty(), x.amountMinor ?: return@mapNotNull null,
                    x.atMs, java.time.LocalDate.parse(x.day ?: return@mapNotNull null), x.payee, null, x.mode ?: "OTHER", x.reference, x.source.orEmpty()).also {
                    labels[it] = x.category to x.readBy
                    if (x.readBy != "rules" && rules == null && !Readers.saysDirection(app.passbook.ai.Verify.normalise(e), it.amountMinor < 0)) doubtful += it
                }
                "balance" -> Readers.Balance(bank(e.sender, x.institution, "bank") ?: return@mapNotNull null, x.last4.orEmpty(), x.amountMinor ?: return@mapNotNull null, java.time.LocalDate.parse(x.day ?: return@mapNotNull null), x.source.orEmpty())
                "fund" -> Readers.FundBuy(x.scheme ?: return@mapNotNull null, x.amountMinor ?: return@mapNotNull null, (x.units ?: "0").toBigDecimal(), (x.nav ?: "0").toBigDecimal(), x.orderId ?: x.emailId, x.source.orEmpty()).also { fundDay[it] = x.day }
                else -> null
            }
            reading?.let { Triple(e, it, anchor) }
        }
        // Dated before the owner's first day: worked out like every other payment and counted in balances, but not stored in the ledger.
        fun hidden(p: Pending) = from != null && p.reading.day < from
        // "3 alerts since", and how many of those the ledger does not show, so the figure can be squared with the rows on the page.
        fun counted(of: List<Pending>, what: String): String {
            val n = of.size; val early = of.count(::hidden)
            return "$n alert${if (n == 1) "" else "s"} $what" + when { early == 0 -> ""; n == 1 -> ", before your start day"; early == n -> ", all before your start day"; else -> ", $early of them before your start day" }
        }
        fun alertsSince(since: List<Pending>) = counted(since, "since")
        // Alerts from a statement's own last days that it has no row for, counted on top of its closing balance (see the balance below).
        fun lateAlerts(late: List<Pending>) = counted(late, "from its last days that it does not list")
        // A bank that prints the balance on every alert (Canara) gives two facts in one email: the payment, stored as its reading, and
        // the balance after it, read again from the email here ([Readers.alertBalance]). It is taken only beside a payment read above.
        val alertBalances = readings.mapNotNull { (e, r, anchor) ->
            if (r !is Readers.BankTxn || !Readers.exact(e.sender)) return@mapNotNull null
            val b = Readers.alertBalance(e.sender, e.subject, e.body) ?: return@mapNotNull null
            Triple(e, b.copy(institution = bank(e.sender, null, "bank") ?: return@mapNotNull null) as Readers.Reading, anchor)
        }
        val read = (readings + alertBalances).sortedBy { it.first.receivedAt }
        if (read.isEmpty()) return null

        // Accounts are discovered from the emails that name them.
        val accountIds = LinkedHashMap<String, Long>()
        val accounts = LinkedHashMap<Long, Account>()
        // A shorter or longer form of a number already known for this institution ([AccountMasks]) is that account, shown by the
        // fuller form; every form seen is remembered as a key to it. Banks whose emails always print the same number are unaffected.
        fun accountFor(institution: String, kind: String, last4: String): Long =
            accountIds.getOrPut("$institution|$last4") {
                val mine = accounts.values.filter { it.name == institution }
                val onto = AccountMasks.onto(mine.map { it.masked }, last4)?.let { m -> mine.first { it.masked == m } }
                if (onto != null) { accounts[onto.id] = onto.copy(masked = AccountMasks.fuller(onto.masked, last4)); return@getOrPut onto.id }
                val id = accounts.size + 1L
                accounts[id] = Account(id, institution, kind, last4, null, null, null, null)
                id
            }
        // With a first day chosen, an account heard from only in mail before it is not listed (see where the accounts are stored,
        // below), and the owner does not know it is there. It must not stop the one account they do see from being "the only account
        // of this bank" or "the only card": an alert that names no account, a debit card's purchase, a statement that prints no
        // number, a balance typed in against a shorter number and a card bill paid through an app would each be left without a home
        // by an account that is on no page. So each of those is decided among the accounts in view: the ones with a payment on or
        // after the first day, a statement, or a balance that their bank or the owner stated. Where none of the accounts it is
        // choosing between is in view, it is decided among them all, as it is with no first day, when every account is in view.
        // Which payments are hidden makes no difference to this: a payment before the first day goes where one after it would.
        val inView = HashSet<Long>()
        fun inViewFirst(of: List<Account>): List<Account> = if (from == null) of else of.filter { it.id in inView }.ifEmpty { of }
        fun accountName(s: Statement) = if (s.kind == "card" && !s.institution.endsWith("Card")) "${s.institution} Card" else s.institution
        fun numbered(a: Account, s: Statement) = s.last4.isNotEmpty() && (a.masked.endsWith(s.last4) || s.last4.endsWith(a.masked))
        // The account a balance the owner typed in belongs to. It was typed in against the number then shown; a fuller form of it
        // found since is the same account.
        fun statedFor(key: String): Account? = accounts.values.firstOrNull { "${it.name}|${it.masked}" == key }
            ?: inViewFirst(accounts.values.filter { it.name == key.substringBeforeLast('|') && AccountMasks.same(it.masked, key.substringAfterLast('|')) }).singleOrNull()
        // A debit card spends from its bank account; it is not an account of its own.
        fun viaDebitCard(r: Readers.BankTxn) = r.accountKind == "card" && debitCard.containsMatchIn(r.source)
        fun homeAccount(r: Readers.BankTxn): Long? =
            if (viaDebitCard(r)) inViewFirst(accounts.values.filter { it.kind == "bank" && it.name == r.institution.removeSuffix(" Card") }).singleOrNull()?.id else null
        read.forEach { (_, r) -> if (r is Readers.BankTxn && r.last4.isNotEmpty() && !viaDebitCard(r)) accountFor(r.institution, r.accountKind, r.last4).also { if (from != null && r.day >= from) inView += it } }
        // What puts an account in view besides its own payments, as far as it is known before any payment is given an account: a
        // balance email that names it, a statement that prints its number, a balance the owner typed in for it.
        if (from != null) {
            read.forEach { (_, r) -> if (r is Readers.Balance) accountIds["${r.institution}|${r.last4}"]?.let { inView += it } }
            statements.forEach { s -> accounts.values.firstOrNull { it.name == accountName(s) && numbered(it, s) }?.let { inView += it.id } }
            stated.keys.forEach { key -> statedFor(key)?.let { inView += it.id } }
        }
        read.forEach { (_, r) -> if (r is Readers.BankTxn && r.last4.isNotEmpty() && viaDebitCard(r) && homeAccount(r) == null) accountFor(r.institution, r.accountKind, r.last4).also { if (from != null && r.day >= from) inView += it } }

        val pending = mutableListOf<Pending>()
        val seen = HashSet<String>()
        for ((e, r, anchor) in read) {
            if (r !is Readers.BankTxn) continue
            val accountId = homeAccount(r) ?: if (r.last4.isNotEmpty()) accountFor(r.institution, r.accountKind, r.last4)
            else inViewFirst(accounts.values.filter { it.name == r.institution }).singleOrNull()?.id ?: continue   // account not named and not unique: leave unread
            // The same event can be announced by two emails; a payment's own reference (UPI, IMPS, NEFT, an order id) tells them apart
            // whatever day each was read as: one alert on 31 July and a second read on 1 August are one payment. A mandate's UMRN is
            // different: it is printed on every month's debit, and next month's debit is a payment of its own, so its day is part of it.
            if (r.reference != null && !seen.add("$accountId|${r.amountMinor}|${r.reference}" + (if (mandate(r)) "|${r.day}" else ""))) continue
            // The same alert stored twice (read from two linked Gmail accounts) and naming no reference repeats the moment to the second.
            // Where no time is printed, nothing stored proves two emails are one message (neither the mailbox nor the Message-ID is
            // kept), and two ₹120 metro fares on one day are worded alike: such alerts are all counted.
            if (r.at != null && !seen.add("at|$accountId|${r.amountMinor}|${r.at}")) continue
            val postedAt = anchor ?: r.at ?: if (Instant.ofEpochMilli(e.receivedAt).atZone(IST).toLocalDate() == r.day) e.receivedAt else r.day.atTime(12, 0).atZone(IST).toInstant().toEpochMilli()
            val (categoryName, readBy) = labels[r] ?: (null to "rules")
            pending += Pending(accountId, r, postedAt, e.sender, e.receivedAt, Seed.categories.firstOrNull { it.name == categoryName }?.id, readBy, standing = Reconcile.isStanding(r.source), doubtful = r in doubtful, voted = categoryName)
        }
        // An account one of those payments was given to (the only account of its bank there is) is in view from here on, if the
        // payment is one the ledger shows. Added only now, so every payment above was placed by the same accounts in view.
        if (from != null) pending.forEach { if (!hidden(it)) inView += it.accountId }

        // Statements. A row that matches an alert confirms it; a row no alert announced becomes a transaction of its own.
        val matched = HashMap<String, Int>(); val added = HashMap<String, Int>()
        val statementAccount = HashMap<String, Long>()
        val counted = HashMap<String, Int>()   // rows already taken from an earlier statement of the same account (periods can overlap)
        for (s in statements.sortedWith(compareBy<Statement> { it.balanced != true }.thenBy { it.to ?: LocalDate.MAX })) {
            val name = accountName(s)
            val sameBank = accounts.values.filter { it.name == name }
            val accountId = sameBank.firstOrNull { numbered(it, s) }
                ?.also { a -> if (AccountMasks.same(a.masked, s.last4)) accounts[a.id] = a.copy(masked = AccountMasks.fuller(a.masked, s.last4)) }?.id
                ?: inViewFirst(sameBank).singleOrNull()?.id
                ?: accountFor(name, s.kind, s.last4.ifEmpty { "····" })
            statementAccount[s.docId] = accountId; inView += accountId   // an account with a statement is listed
            // The account's alerts no row has confirmed yet, by amount and in the order they came: a row is only ever set against
            // alerts of its own amount, and a ledger of some years has thousands of alerts and of rows.
            val open = pending.filter { it.accountId == accountId && it.line == null && !it.fromStatement }.groupByTo(HashMap()) { it.reading.amountMinor }
            val local = HashMap<String, Int>()
            for (row in s.rows) {
                // Two statements of one account word the same row differently, so a row is known by its day and amount alone;
                // the count per statement keeps genuine repeats (two ₹40 payments on one day).
                val k = "$accountId|${row.day}|${row.amountMinor}"
                val n = local.merge(k, 1, Int::plus)!!
                if (n <= (counted[k] ?: 0)) continue
                // A payment's own reference printed on both is the same payment, whatever day each gives (the statement prints the day it
                // was posted, which can be after the day the alert gave). A mandate's UMRN is on every month's debit, so it says nothing here.
                fun refOf(p: Pending) = p.reading.reference?.takeIf { it.length >= 6 && !mandate(p.reading) }
                fun sameRef(p: Pending) = refOf(p)?.let { row.reference == it || row.description.contains(it) } == true
                // Otherwise the nearest alert of the same amount within three days, from the day the row says the payment was made when it
                // prints one. On a statement read by the rules, whose references are copied exactly, an alert whose own reference the row
                // does not carry, where the row has one of its own, is another payment. (A model's reading of a reference is not trusted so far.)
                fun days(p: Pending) = minOf(abs(ChronoUnit.DAYS.between(p.reading.day, row.day)), row.txnDay?.let { abs(ChronoUnit.DAYS.between(p.reading.day, it)) } ?: Long.MAX_VALUE)
                val same: List<Pending> = open[row.amountMinor].orEmpty()
                val hit = same.firstOrNull(::sameRef)
                    ?: same.filter { days(it) <= 3 && !(s.readBy == "rules" && refOf(it) != null && (row.reference?.length ?: 0) >= 6) }.minByOrNull(::days)
                if (hit != null) {
                    // Rows are counted for the statement's page only where their payment is one the ledger shows.
                    hit.statement = s; hit.line = row; hit.note = null; open[row.amountMinor]?.remove(hit); if (!hidden(hit)) matched.merge(s.docId, 1, Int::plus)
                    // An alert that named nobody (Canara's "DEBITED to your account") gains the statement's payee and reference. What the
                    // alert itself said is never replaced, and the transaction keeps the id its email gave it.
                    if (hit.reading.payee == null && row.payee != null || hit.reading.reference == null && row.reference != null)
                        hit.reading = hit.reading.copy(payee = hit.reading.payee ?: row.payee, reference = hit.reading.reference ?: row.reference)
                    if (Reconcile.isStanding(row.description)) hit.standing = true
                } else {
                    val a = accounts.getValue(accountId)
                    val r = Readers.BankTxn(a.name, a.kind, a.masked, row.amountMinor, null, row.day, row.payee, null, row.mode ?: "OTHER", row.reference, row.description)
                    pending += Pending(accountId, r, row.day.atTime(12, 0).atZone(IST).toInstant().toEpochMilli(), s.origin, s.receivedAt,
                        Seed.categories.firstOrNull { it.name == row.category }?.id, s.readBy, s, row, fromStatement = true, standing = Reconcile.isStanding(row.description))
                    // A statement whose printed totals do not add up had a row misread somewhere. Each row is still printed on it and is
                    // often the only record of that money: it is added, and its note (written below) says it is unchecked.
                    if (!hidden(pending.last())) added.merge(s.docId, 1, Int::plus)
                }
            }
            local.forEach { (k, n) -> counted[k] = maxOf(counted[k] ?: 0, n) }
        }

        // A statement that adds up holds every movement of its account in its period. An alert no row of any statement confirmed,
        // where such statements cover its day and the three days after it (a payment can post that much later than it is announced;
        // the last days of one period are covered by the next), never moved money as announced: it failed and was reversed, or the
        // bank announced it twice. It is kept and shown, and counted nowhere. A gap between statements proves nothing.
        val covered = HashMap<Long, HashSet<LocalDate>>()
        for (s in statements) {
            if (s.balanced != true || s.from == null || s.to == null) continue
            val days = covered.getOrPut(statementAccount[s.docId] ?: continue) { HashSet() }
            var d: LocalDate = s.from
            while (!d.isAfter(s.to)) { days += d; d = d.plusDays(1) }
        }
        for (p in pending) {
            if (p.fromStatement || p.line != null) continue
            val days = covered[p.accountId] ?: continue
            if ((0L..POSTING_DAYS).all { p.reading.day.plusDays(it) in days }) p.absent = true
            else if (p.reading.day in days) p.unproved = statements.firstOrNull { it.balanced == true && statementAccount[it.docId] == p.accountId && it.from != null && it.to != null && p.reading.day >= it.from && p.reading.day <= it.to }
        }

        // Money leaving one of your accounts and arriving in another within a day and a half is your own transfer. Not when either
        // side shows otherwise: a purchase on a credit card is spending, a debit to a shop the merchant table knows is a purchase, and
        // a credit naming someone the owner cannot be (once the owner's names are known) is their money. A payment app or gateway
        // (CRED, Amazon Pay, BillDesk) is neither a shop nor someone else: it is how a card bill is usually paid.
        val owners = Reconcile.ownerNames(emails.asSequence().map { it.body })
        val shops = HashMap<String, Boolean>()   // each name is looked up in the merchant table once, however many payments carry it
        fun shop(payee: String?) = payee != null && shops.getOrPut(payee) { !Reconcile.isPaymentRail(payee) &&
            (Categoriser.fromMerchant(payee, true) ?: PayeeKey.of(payee)?.let { Categoriser.fromChains(it, true) })?.let { it !in Categoriser.moneyDecides } == true }
        // The outgoing side can itself say where the money went: it names the other account's number ("*8531"), or it is the bank's
        // own card payment into a card. Then whatever name the credit carries (a branch, "MB") contradicts nothing.
        fun namesIt(out: Pending, into: Pending): Boolean {
            val p = out.reading.payee ?: return false; val dest = accounts.getValue(into.accountId)
            return dest.masked.filter { it.isDigit() }.let { it.length >= 4 && p.contains(it) } || (dest.kind == "card" && Reconcile.isPaymentRail(p))
        }
        // Who a payment says it went to or came from: the payee, or where neither the alert nor the statement's row names one, the
        // row's own narration ("ACH D- INDIAN CLEARING CORP-000123"), which is then all there is to go by.
        fun who(p: Pending): String? = p.reading.payee ?: p.line?.description
        // Money back from investments into a bank account: paid by a fund, a registrar or a clearing corporation, or by a broker or
        // investing app that payments to are already filed under Investment by the merchant table. Worked out once, for the
        // places below that ask. A short name that is the whole of what the bank wrote ("Dhan") is not taken for the broker here:
        // it is as likely a person, and money from a person is income.
        fun investing(payee: String) = (Categoriser.fromMerchant(payee, true) ?: PayeeKey.of(payee)?.let { Categoriser.fromChains(it, true, alone = false) }) == "Investment"
        val fromInvestments = pending.filterTo(HashSet()) { p -> p.reading.amountMinor > 0 && accounts.getValue(p.accountId).kind == "bank" &&
            who(p)?.let { Reconcile.isFromInvestments(it, investing(it), p.line?.description) } == true }
        // A broker, an investing app, a registrar and a fund house are companies too, and pay their own staff under the same name
        // with no word for pay in it. Two things tell that pay from a holding sold. The reader of the email, which saw all of it,
        // called this credit salary: nothing has changed its category yet, so what it holds here is that reader's word. Or it comes
        // like pay, each month for about the same sum ([Reconcile.regularPay]); that one is a guess between two readings of the same
        // facts, so the owner is asked ([LIKE_PAY]). A name that itself says "fund" or "clearing corporation" is not asked about:
        // a fund's monthly payout comes just as regularly, and it is the fund's money.
        val saidPay = fromInvestments.filterTo(HashSet()) { it.categoryId == SALARY }
        val likePay = Reconcile.regularPay(pending.withIndex().filter { (_, p) -> p in fromInvestments && !p.absent && !Reconcile.saysFund(who(p)) }
            .map { (i, p) -> Reconcile.Credit(i, who(p)!!, p.reading.amountMinor, p.reading.day) }).mapTo(HashSet()) { pending[it] }
        val paidBack = fromInvestments.filterTo(HashSet()) { it !in saidPay && it !in likePay }
        // An alert proved never to have moved money pairs with nothing below: it would take a real payment's place.
        val incoming = pending.filter { it.reading.amountMinor > 0 && !it.absent }.toMutableList()
        // The same credits by amount, in the same order: the other half of a transfer is looked for among credits of its own amount only.
        val incomingOf = incoming.groupByTo(HashMap()) { it.reading.amountMinor }
        // Cash from a machine went into a pocket, never into another account. And a fund or a clearing corporation is never the
        // owner's other account, whether or not the owner's names are known yet: what it pays in is not the other half of anything,
        // and money paid to it has gone into investments, whatever else arrived elsewhere for the same sum that day.
        for (out in pending.filter { it.reading.amountMinor < 0 && !it.absent && accounts.getValue(it.accountId).kind != "card" && it.reading.mode != "ATM" && !shop(it.reading.payee) && !Reconcile.isInvestmentRail(who(it)) }) {
            val match = incomingOf[-out.reading.amountMinor]?.firstOrNull { it.accountId != out.accountId && abs(it.postedAt - out.postedAt) <= 36 * 3600_000L &&
                it !in fromInvestments && (!Reconcile.isSomeoneElse(it.reading.payee, owners) || namesIt(out, it)) } ?: continue
            // Into a credit card it is the bill being paid; between bank accounts it is money moved.
            val kind = if (accounts.getValue(match.accountId).kind == "card") CARD_PAYMENT else Seed.OWN_TRANSFER
            out.categoryId = kind; match.categoryId = kind; out.source = "transfer"; match.source = "transfer"; incoming.remove(match); incomingOf[match.reading.amountMinor]?.remove(match)
        }

        // Money to or from the owner's own name is theirs even when only one side of it was seen.
        for (p in pending) if (p.source != "transfer" && Reconcile.isOwner(p.reading.payee, owners)) { p.categoryId = Seed.OWN_TRANSFER; p.source = "transfer" }

        // A bank debit that paid for a fund purchase is an investment, and says which fund. One debit can cover several purchases.
        val buysRead = read.mapNotNull { (e, r) -> (r as? Readers.FundBuy)?.let { Reconcile.Buy(it.orderId, it.scheme, it.amountMinor, Instant.ofEpochMilli(e.receivedAt).atZone(IST).toLocalDate()) } }
        val outgoing = pending.withIndex().filter { (_, p) -> p.reading.amountMinor < 0 && p.source != "transfer" && !p.absent }
        val paidFor = Reconcile.matchBuys(outgoing.map { (i, p) -> Reconcile.Debit(i, -p.reading.amountMinor, p.reading.day) }, buysRead)
        val purchasesPaid = HashMap<Pending, List<Reconcile.Buy>>()   // written down with the payment ([PAID_FOR])
        for ((i, p) in outgoing) {
            val bought = paidFor[i]
            if (bought != null) {
                purchasesPaid[p] = bought
                p.categoryId = INVESTMENT; p.source = "match"
                p.note = "Paid for " + bought.joinToString(" and ") { it.scheme } + " (units allotted ${bought.first().day.format(dayMonth)})."
            } else if (Reconcile.isInvestmentRail(who(p))) { p.categoryId = INVESTMENT; p.source = "rule" }   // whatever a reader called it
        }
        val rules = dao.rules()
        // The owner's choice for a payee is stored against the exact text it was made on; here it is carried to every spelling of that payee.
        // A choice of one of the owner's own categories goes to the categoriser as a token no built-in name can be ([OwnToken]), so it is
        // carried to every spelling of the payee like any other choice of theirs, and no name of the owner's reaches the payee judge.
        val said = rules.filter { it.origin == "you" && (it.key.startsWith("out|") || it.key.startsWith("in|")) && it.categoryId != null }.mapNotNull { rule ->
            val name = Seed.categories.firstOrNull { it.id == rule.categoryId }?.name ?: rule.categoryId?.takeIf { categories.own(it) != null }?.let(OwnToken::of) ?: return@mapNotNull null
            rule.key to name
        }
        val yours = said.mapNotNull { (key, name) -> PayeeKey.of(key.substringAfter('|'))?.let { key.substringBefore('|') + "|" + it to name } }.toMap()
        // What the owner has said about a payer of money back comes before the rule below. "What Groww pays me is income" is said
        // of Groww, under every name the bank writes it by ("Groww", "Groww Invest Tech Pvt Ltd"), not of one spelling: the rule
        // is applied to none of them, and each is filed as the owner said, further down. A choice counts for another spelling only
        // when it was made on a name the rule itself takes for such a payer, so one made about "HDFC" says nothing of "HDFC Mutual Fund".
        val saidOfPayer = HashMap<Pending, String>()
        said.filter { (key, _) -> key.startsWith("in|") && key.substringAfter('|').let { Reconcile.isFromInvestments(it, investing(it)) } }.let { payers ->
            for (p in fromInvestments) {
                val payee = p.reading.payee ?: continue
                (PayeeKey.of(payee)?.let { yours["in|$it"] } ?: payers.firstOrNull { (key, _) -> Reconcile.samePayer(key.substringAfter('|'), payee) }?.second)?.let { saidOfPayer[p] = it }
            }
        }
        // Money back from investments (a fund sold) is the other side of a purchase: it moves out of investments, as a purchase moved
        // in, and is not income. Into a bank account only, and only by the narrower test, so a salary from a fund house stays income.
        // Filed by rule, so the owner's own choice for the payee still wins on every rebuild.
        for (p in pending) if (p in paidBack && p !in saidOfPayer && !p.absent && p.source != "transfer") { p.categoryId = INVESTMENT; p.source = "rule"; p.paidBack = true }
        // What comes like pay is filed as any other money in, by what its readers and its payer's name say, and waits in Review.
        for (p in likePay) if (p !in saidPay && p !in saidOfPayer && !p.absent && p.source != "transfer") { p.ask = LIKE_PAY; p.check = true }

        // A card bill paid through a payment app: a bank payment for exactly a card statement's total, after it closed.
        val billPaidFor = HashMap<Pending, Long>()   // the payment, and the card account it settled
        run {
            val cardBills = statements.filter { it.kind == "card" && it.to != null && (it.closingMinor ?: 0) < 0 && statementAccount[it.docId] != null }
            val fromBank = pending.withIndex().filter { (_, p) -> accounts.getValue(p.accountId).kind == "bank" && p.reading.amountMinor < 0 && p.source != "transfer" && p.source != "match" && !p.absent }
            val settled = Reconcile.billPayments(cardBills.map { Reconcile.Bill(it.docId, -it.closingMinor!!, it.to!!) }, fromBank.map { (i, p) -> Reconcile.Paid(i, -p.reading.amountMinor, p.reading.day) })
            for ((i, docId) in settled) {
                val p = pending[i]; val bill = cardBills.first { it.docId == docId }
                p.categoryId = CARD_PAYMENT; p.source = "match"; p.note = "Paid the ${bill.label} in full."
                billPaidFor[p] = statementAccount.getValue(docId)
            }
        }

        // A card bill paid through a gateway can reach the card days after it left the bank: the bank's debit to BillDesk at 22:00
        // on the 10th, the card's own credit at 11:00 on the 13th, too late for the day and a half above. A debit already known to be
        // a card bill (it paid a statement's total exactly, or its payee is a credit card the reader also called a card payment) is
        // that credit's other side when the card it paid shows exactly the same amount arriving within five days after it. Only such
        // a debit: an equal debit and credit days apart prove nothing about anything else, and the day and a half stays the rule for
        // every other pair. Then the bill is counted once, as the card's credit, and the bank's debit pays nothing on top of it.
        val cardIds = accounts.values.filter { it.kind == "card" }.associate { it.id to it.name }
        val cardsInView: Set<Long>? = if (from == null) null else inView   // "the only card" is the only one in view ([Reconcile.cardPaid])
        for (out in pending.filter { p -> p.reading.amountMinor < 0 && !p.absent && p.source != "transfer" && p.categoryId != INVESTMENT && accounts.getValue(p.accountId).kind == "bank" &&
                (p in billPaidFor || p.voted == "Card payment" && Reconcile.isCardBill(p.reading.payee)) }.sortedBy { it.postedAt }) {
            val card = billPaidFor[out] ?: Reconcile.cardPaid(accounts.getValue(out.accountId).name, out.reading.payee, cardIds, cardsInView) ?: continue
            val match = incoming.filter { it.accountId == card && it.source != "transfer" && it.reading.amountMinor == -out.reading.amountMinor &&
                it.postedAt >= out.postedAt && it.postedAt - out.postedAt <= LATE_CARD_CREDIT_DAYS * 86_400_000L && !shop(it.reading.payee) && !Reconcile.isSomeoneElse(it.reading.payee, owners) }
                .minByOrNull { it.postedAt } ?: continue
            out.categoryId = CARD_PAYMENT; match.categoryId = CARD_PAYMENT; out.source = "transfer"; match.source = "transfer"; incoming.remove(match)
            billPaidFor.remove(out)
        }

        // Categories, decided per payee from everything known about it (see [Categoriser]). What the money itself settled above
        // (own transfers, card payments, fund purchases) is left alone.
        val settledBy = setOf("transfer", "match", "rule")
        val judged = rules.filter { it.key.startsWith(app.passbook.ai.PayeeJudge.PREFIX) }
            .associate { it.key.removePrefix(app.passbook.ai.PayeeJudge.PREFIX) to Seed.categories.firstOrNull { c -> c.id == it.categoryId }?.name }
        val decisions = Categoriser.decide(
            pending.map { p -> Categoriser.Item(p.reading.payee, p.reading.payee, p.reading.amountMinor < 0, Seed.categories.firstOrNull { it.id == p.categoryId }?.name, p.source, locked = p.categoryId != null && p.source in settledBy, amountMinor = p.reading.amountMinor) },
            judged, app.passbook.ai.Categories.outgoing, app.passbook.ai.Categories.incoming, yours)
        pending.forEachIndexed { i, p ->
            val d = decisions[i]
            p.display = d.payee
            if (!(p.categoryId != null && p.source in settledBy)) { p.categoryId = Seed.categories.firstOrNull { it.name == d.category }?.id ?: OwnToken.id(d.category)?.takeIf { categories.own(it) != null }; if (d.source != null) p.source = d.source }
        }
        // A payer of money back the owner has spoken for, under whichever of its names this payment carries ([saidOfPayer]).
        for ((p, name) in saidOfPayer) if (!(p.categoryId != null && p.source in settledBy)) {
            (Seed.categories.firstOrNull { it.name == name }?.id ?: OwnToken.id(name)?.takeIf { categories.own(it) != null })?.let { p.categoryId = it; p.source = "you" }
        }
        // A reader's vote for a card payment or an investment that nothing in the money bore out (no card credit, statement total,
        // fund allotment or fund house) is not used: such a category takes the payment out of spending. Nor is it dropped silently:
        // the payment waits in the review queue with the suggestion, unless the merchant table or the owner has placed it.
        for (p in pending) {
            val said = p.voted?.takeIf { it in Categoriser.moneyDecides } ?: continue
            if (p.categoryId != null && p.source in settledBy || p.source == "merchant" || p.source == "you") continue
            // Money leaving a bank account to a payee that is itself a credit card is that card's bill, whether or not the card's
            // own alerts were ever emailed: here the payee's words bear the vote out.
            if (said == "Card payment" && p.reading.amountMinor < 0 && accounts.getValue(p.accountId).kind == "bank" && Reconcile.isCardBill(p.reading.payee)) { p.categoryId = CARD_PAYMENT; p.source = "rule"; continue }
            p.note = listOfNotNull(p.note, "The reader thought this was ${if (said == "Investment") "an investment" else "a card payment"}. Confirm it in Review.").joinToString(" ")
            if (p.categoryId != null) p.check = true
        }

        // Money back from a shop for exactly what was paid there earlier is that payment's refund.
        val refunds = Reconcile.refunds(pending.mapIndexedNotNull { i, p -> if (p.absent) null else Reconcile.Move(i, decisions[i].key, p.reading.amountMinor, p.reading.day,
            free = !(p.categoryId != null && p.source in settledBy) && p !in saidOfPayer && p.categoryId != Seed.PEOPLE && Seed.categories.firstOrNull { it.id == p.categoryId }?.name != Categoriser.FRIENDS) })
        val refundOf = LinkedHashMap<Pending, Pending>()   // a matched refund, and the payment it returns ([settleRefund])
        // The day of the payment a refund returns, said in the refund's note; the ledger may not show that payment.
        fun paidOn(p: Pending) = p.reading.day.format(dayMonth) + if (hidden(p)) " (before your start day)" else ""
        for ((back, paid) in refunds) {
            refundOf[pending[back]] = pending[paid]
            pending[back].categoryId = REFUND; pending[back].source = "refund"
            pending[back].note = "Refund of the payment on ${paidOn(pending[paid])}."
            if (pending[paid].note == null) pending[paid].note = "Refunded in full on ${pending[back].reading.day.format(dayMonth)}."
        }
        // Less than was paid coming back from the same place is part of that payment returned.
        val moves = pending.mapIndexedNotNull { i, p -> if (p.absent) null else Reconcile.Move(i, decisions[i].key, p.reading.amountMinor, p.reading.day,
            free = !(p.categoryId != null && p.source in settledBy) && p !in saidOfPayer && p.categoryId != Seed.PEOPLE && Seed.categories.firstOrNull { it.id == p.categoryId }?.name != Categoriser.FRIENDS) }
        for ((back, paid) in Reconcile.partRefunds(moves, refunds)) {
            refundOf[pending[back]] = pending[paid]
            pending[back].categoryId = REFUND; pending[back].source = "refund"
            pending[back].note = "Part refund of the payment on ${paidOn(pending[paid])}."
        }
        // A payment the bank took and gave back, where the credit names nobody.
        for ((back, paid) in Reconcile.reversals(pending.mapIndexedNotNull { i, p -> if (p.absent) null else Reconcile.Raw(i, p.accountId, p.reading.amountMinor, p.reading.day, p.reading.payee != null,
            p.line?.description ?: p.reading.source, free = !(p.categoryId != null && p.source in settledBy)) })) {
            refundOf[pending[back]] = pending[paid]
            pending[back].categoryId = REFUND; pending[back].source = "refund"
            pending[back].note = "The payment on ${paidOn(pending[paid])} was returned."
            if (pending[paid].note == null) pending[paid].note = "Returned by the bank on ${pending[back].reading.day.format(dayMonth)}."
        }
        // Cash from a machine is cash moved, not money spent.
        for (p in pending) if (p.reading.mode == "ATM" && p.reading.amountMinor < 0 && !(p.categoryId != null && p.source in settledBy) && p.source != "refund") { p.categoryId = Seed.CASH; p.source = "rule" }

        // Which way the money went was a model's guess the email does not bear out. Nothing about the transaction is changed: it is
        // kept as filed, with a note, and put in the owner's review queue. Paired with the other side of an own transfer, the money
        // itself has confirmed it.
        for (p in pending) if (p.doubtful && p.source != "transfer") {
            p.note = listOfNotNull(p.note, "The email does not clearly say whether this money went out or came in. Please check it.").joinToString(" "); p.check = true
        }

        // Payees nothing above could place go to the payee judge; payees placed firmly are its examples of how this ledger is sorted.
        // A payee paid only before the owner's first day is on no page, so the judge is not asked about it.
        val asked = judged.keys
        val unsettled = pending.indices.filter { decisions[it].unsettled && decisions[it].key != null && pending[it].source != "refund" }
            .groupBy { (if (pending[it].reading.amountMinor < 0) "out|" else "in|") + decisions[it].key }.filter { it.key !in asked && it.value.any { i -> !hidden(pending[i]) } }
            .map { (group, at) ->
                val amounts = at.map { abs(pending[it].reading.amountMinor) }.sorted()
                app.passbook.ai.PayeeJudge.Question(group, decisions[at.first()].payee ?: decisions[at.first()].key!!, at.size, amounts[amounts.size / 2],
                    at.groupingBy { pending[it].reading.mode }.eachCount().maxBy { it.value }.key, at.mapNotNull { decisions[it].category }.distinct())
            }.sortedByDescending { it.count }
        val settled = pending.indices.filter { decisions[it].source in setOf("merchant", "payee", "you") && decisions[it].payee != null && decisions[it].category != null }
            .groupBy { decisions[it].key }.entries
            // The owner's own choices lead: they are the best statement of how this ledger is sorted. Then the most-paid payees.
            .sortedWith(compareByDescending<Map.Entry<String?, List<Int>>> { decisions[it.value.first()].source == "you" }.thenByDescending { it.value.size })
            // An example filed under one of the owner's categories is given as the built-in category it counts in, or left out: the
            // owner's own names never reach a model.
            .mapNotNull { (_, at) ->
                val said = decisions[at.first()].category!!
                val cat = when (val own = OwnToken.id(said)) { null -> said; else -> categories.rootOf(own)?.takeIf { !categories.isOwn(it) }?.let(categories::name) ?: return@mapNotNull null }
                app.passbook.ai.PayeeJudge.Example(decisions[at.first()].payee!!, cat, pending[at.first()].reading.amountMinor < 0) }

        val alertAt = HashMap<Long, Long>()   // when the newest balance an alert email stated was given, per account
        val alertDay = HashMap<Long, LocalDate>()   // and the day that balance is as of
        for ((e, r) in read) {
            if (r !is Readers.Balance) continue
            val id = accountFor(r.institution, "bank", r.last4); inView += id   // an account whose bank has stated its balance is listed
            val a = accounts.getValue(id)
            if (a.balanceAsOf == null || e.receivedAt > a.balanceAsOf) { accounts[id] = a.copy(balanceMinor = r.balanceMinor, balanceAsOf = e.receivedAt, balanceSource = "alert email"); alertAt[id] = e.receivedAt; alertDay[id] = r.day }
        }

        // A card bill paid from a bank account is often announced only by the bank. Such a payment, not paired with a credit on the
        // card, still pays a card: the one whose statement total it paid, else the one its payee or its bank points to
        // ([Reconcile.cardPaid]). Decided once, here: the card's balance below takes it off, and the Cards page reads the same answer
        // from the ledger ([PAID_INTO]), so the two can never give one payment to different cards. A payment the statements prove
        // never happened pays nothing.
        val paidInto = LinkedHashMap<Pending, Long>()
        for (p in pending) {
            val from = accounts.getValue(p.accountId)
            if (from.kind != "bank" || p.categoryId != CARD_PAYMENT || p.source == "transfer" || p.reading.amountMinor >= 0 || p.absent) continue
            (billPaidFor[p] ?: Reconcile.cardPaid(from.name, p.reading.payee, cardIds, cardsInView))?.let { paidInto[p] = it }
        }

        // The newest statement gives each account a balance; alerts since then are added on top. Only one whose printed totals add
        // up confirms it (reconciledTo). One with no totals to check, or whose totals do not add up, still gives its closing balance,
        // which may be the only one known, and says which it is.
        // "Alerts since" are all of them, whether or not the owner's first day leaves them out of the ledger: here and in the two
        // blocks after this one, a balance is what was stated plus everything that moved after it.
        val statedOn = HashMap<Long, LocalDate>()   // the day a statement or the owner gave the balance an account now stands on
        val postedLate = HashMap<Pending, Statement>()   // alerts counted on top of the closing balance of the statement whose period they fall in
        for ((accountId, list) in statements.filter { it.closingMinor != null && it.to != null && statementAccount[it.docId] != null }.groupBy { statementAccount.getValue(it.docId) }) {
            val s = list.maxWith(compareBy<Statement> { it.to!! }.thenBy { it.balanced == true })
            val a = accounts.getValue(accountId)
            val end = s.to!!.plusDays(1).atStartOfDay(IST).toInstant().toEpochMilli() - 1
            val since = pending.filter { it.accountId == accountId && !it.absent && it.reading.day > s.to }
            // A payment made in a statement's last days can be posted after it closed: paid at 23:00 on the 31st, posted on the 1st. A
            // statement that adds up lists everything in its closing balance, so an alert from its period that it has no row for is not
            // in that balance. Unless every day it could have been posted on is covered ([absent], dropped above), the ledger counts it,
            // and so must the balance, or the two disagree by that payment until the next statement settles which it was. A
            // statement that does not add up, or has no totals, proves nothing about what its closing balance holds: it is left as it is.
            val late = if (s.balanced != true || s.from == null) emptyList()
                else pending.filter { it.accountId == accountId && !it.absent && !it.fromStatement && it.line == null && !it.reading.day.isBefore(s.from) && !it.reading.day.isAfter(s.to) }
            // Card bills paid from a bank account into this card after the statement closed reduce what it is owed. So does one paid in
            // the statement's last days that reached the card after it closed: the statement, which adds up, shows no such sum
            // arriving in those days. (Where it does show one, the closing balance already has the payment.)
            fun reachedLate(p: Pending) = s.balanced == true && s.from != null && p.reading.day > s.to.minusDays(POSTING_DAYS) && !p.reading.day.isAfter(s.to) &&
                pending.none { it.accountId == accountId && !it.absent && it.reading.amountMinor == -p.reading.amountMinor && it.reading.day > s.to.minusDays(2 * POSTING_DAYS) && !it.reading.day.isAfter(s.to) }
            val paidBy = if (a.kind != "card") emptyList() else paidInto.filter { (p, card) -> card == accountId && (p.reading.day > s.to || reachedLate(p)) }.keys.toList()
            val paid = paidBy.sumOf { -it.reading.amountMinor }
            val checked = s.balanced == true
            val from = when (s.balanced) { true -> "statement"; false -> "statement that does not add up"; null -> "statement (not checked)" }
            val plus = listOfNotNull(lateAlerts(late).takeIf { late.isNotEmpty() }, alertsSince(since).takeIf { since.isNotEmpty() }).joinToString(", and ")
            // The figure is dated to the newest payment it counts: one on the account itself, or a bill paid into a card from a bank.
            val newest = maxOf(end, (late + since + paidBy).maxOfOrNull { it.postedAt } ?: end)
            accounts[accountId] = if (a.balanceAsOf != null && a.balanceAsOf > end) a.copy(reconciledTo = end.takeIf { checked })
            else a.copy(balanceMinor = s.closingMinor!! + (late + since).sumOf { it.reading.amountMinor } + paid, balanceAsOf = newest,
                balanceSource = (if (plus.isEmpty()) from else "$from plus $plus") + (if (paid > 0) ", less payments from your bank" else ""), reconciledTo = end.takeIf { checked })
                .also { statedOn[accountId] = s.to!!; late.forEach { postedLate[it] = s } }
        }

        // A balance stated in an alert email, where no newer statement replaced it: payments made after it are added. When an alert
        // arrived says nothing about when its payment was made (a payment at 08:50 can be announced at 09:05, after a 09:00 balance
        // that already counts it), so only the day decides: a payment on a later day is after the balance; one on the same day is
        // taken to be inside it, since banks print no time on a balance. Adding it twice would be worse than adding it a day late.
        // One same-day case is certain: the balance is no later than its own email, so a payment whose alert prints a time after
        // that email arrived was made after the balance.
        for ((id, at) in alertAt) {
            val a = accounts.getValue(id)
            if (a.balanceSource != "alert email") continue
            val day = alertDay.getValue(id)
            val since = pending.filter { it.accountId == id && !it.absent && (it.reading.day > day || it.reading.day == day && (it.reading.at ?: 0L) > at) }.ifEmpty { continue }
            accounts[id] = a.copy(balanceMinor = a.balanceMinor!! + since.sumOf { it.reading.amountMinor }, balanceAsOf = since.maxOf { it.postedAt },
                balanceSource = "alert email plus ${alertsSince(since)}")
        }

        // A balance the owner typed in from their bank's own app outranks one worked out here, from the moment they gave it:
        // payments read after that moment are added on top. What it differed by is kept, so the gap is shown and not hidden.
        val corrections = LinkedHashMap<String, List<Reconcile.Drift>>()
        for ((key, said) in stated) {
            val a = statedFor(key) ?: continue
            if ((alertAt[a.id] ?: Long.MIN_VALUE) > said.at && a.balanceSource?.startsWith("alert email") == true) continue   // the bank has itself stated a newer balance
            val since = pending.filter { it.accountId == a.id && !it.absent && it.postedAt > said.at }   // a payment the statements prove never happened moved no balance
            val before = a.balanceMinor?.let { it - since.sumOf { p -> p.reading.amountMinor } }
            val sign = if (a.kind == "card") -1 else 1   // what is owed on a card is kept negative, and typed in as a plain amount
            val now = sign * said.balanceMinor + since.sumOf { it.reading.amountMinor }
            if (before != null && before != sign * said.balanceMinor) corrections[key] = listOf(Reconcile.Drift(a.reconciledTo ?: said.at, said.at, before, sign * said.balanceMinor))
            accounts[a.id] = a.copy(balanceMinor = now, balanceAsOf = since.maxOfOrNull { it.postedAt } ?: said.at,
                balanceSource = "the balance you entered" + if (since.isEmpty()) "" else " plus ${alertsSince(since)}")
            postedLate.keys.removeAll { it.accountId == a.id }   // the balance no longer stands on a statement's closing figure
            statedOn[a.id] = Instant.ofEpochMilli(said.at).atZone(IST).toLocalDate()
        }

        // A balance is right only if every payment after the day it was stated has been read. How far back mail has been read is
        // what the sync keeps ([mailFrom]): the earliest day a fetch has completed for. It is not the owner's first day. That day
        // can be moved back before the older mail is fetched, and then the days in between are still unread; and it can be moved
        // forward long after mail from before it was read, and then they are not. A statement can close before the day mail was
        // read from (a card's cycle that ended on the 24th, with mail read from the 1st): what moved in the days between is not
        // known, the balance leaves it out, and its source says so in plain words. A balance from an alert email is itself mail
        // that was read, so it has no such gap.
        // Where the sync has kept no day yet, the old reckoning stands: mail is taken to have been fetched from the first day on, or
        // from the oldest stored email if that is earlier, and with no first day chosen nothing is said.
        val unread = LinkedHashMap<String, Pair<LocalDate, LocalDate>>()
        val readFrom = mailFrom ?: from?.let { first -> minOf(first, emails.minOfOrNull { Instant.ofEpochMilli(it.receivedAt).atZone(IST).toLocalDate() } ?: first) }
        if (readFrom != null) for ((id, day) in statedOn) {
            val a = accounts.getValue(id)
            if (!day.plusDays(1).isBefore(readFrom)) continue
            val gap = day.plusDays(1) to readFrom.minusDays(1)
            unread["${a.name}|${a.masked}"] = gap
            accounts[id] = a.copy(balanceSource = "${a.balanceSource}. ${unreadNote(gap.first, gap.second)}")
        }

        // The id each email's transaction has now. An id is first made from the transaction's facts ([app.passbook.data.TxnIds]); once
        // made it stays with the email it came from, so reading that email better (another amount, a time found) corrects the
        // transaction without moving the owner's note, tags or one-off choice off it. Two emails arriving from one sender in the same
        // millisecond cannot be told apart here and inherit nothing.
        val keptIds = dao.emailTxnIds().groupBy { "${it.origin}|${it.receivedAt}" }.filterValues { it.size == 1 }.mapValues { it.value.single().txnId }
        dao.clearRecords(); dao.clearTxns(); dao.clearAccounts(); dao.clearCategories(); dao.clearFundBuys()
        dao.insertCategories(categories.rows())   // the built-in list exactly as before, then the owner's own
        // With a first day chosen, an account heard from only before it, with no balance and no statement, has nothing to show
        // and is not listed. One that a payment still shown was paid into stays, so that payment's card is there to be named.
        val shown = pending.filterNot(::hidden)
        val listed = if (from == null) accounts.values.toList() else (shown.map { it.accountId } + statementAccount.values + paidInto.filterKeys { !hidden(it) }.values).toSet()
            .let { live -> accounts.values.filter { it.balanceMinor != null || it.id in live } }
        // An account's id is its place among the accounts, and it is kept outside the ledger (a goal saved against an account). Above,
        // every account took a number as its mail was read, the ones that are not listed too, so an account on no page moved the id
        // of every account found after it. The accounts that are listed are numbered here, in the same order and without the others:
        // each has the id it would have if the accounts not listed had never been heard from. With no first day every account is
        // listed and keeps the number it has.
        val numberOf: Map<Long, Long> = if (from == null) emptyMap() else listed.withIndex().associate { (i, a) -> a.id to i + 1L }
        dao.insertAccounts(listed.map { a -> numberOf[a.id]?.let { a.copy(id = it) } ?: a })
        // What the owner has decided themselves, by the keys their decisions are kept under ([app.passbook.data.RuleKeys]).
        val ownerKeys = rules.filter { it.origin == "you" }.mapTo(HashSet()) { it.key }
        // Each transaction's id comes from what it is ([app.passbook.data.TxnIds]), so it is the same after every rebuild whatever
        // else has turned up, and an open page, a note or a decision stays with its transaction. Ids are given to every payment,
        // those before the first day too, so a payment has the same id wherever that day is put.
        val twins = HashMap<String, Int>(); val givenIds = HashSet<Long>(); val idOf = HashMap<Pending, Long>()
        val inherited = HashMap<Pending, Long>()
        for (p in pending) if (!p.fromStatement) keptIds["${p.sender}|${p.receivedAt}"]?.let { if (givenIds.add(it)) inherited[p] = it }
        for (p in pending.sortedWith(compareBy<Pending> { it.postedAt }.thenBy { it.line?.number ?: 0 }.thenBy { it.receivedAt })) {
            val r = p.reading
            val of = accounts.getValue(p.accountId)
            var nth = twins.merge("${of.name}|${of.masked}|${p.postedAt}|${r.amountMinor}", 1, Int::plus)!!
            var stable = inherited[p] ?: app.passbook.data.TxnIds.of(of.name, of.masked, p.postedAt, r.amountMinor, nth)
            if (p !in inherited) while (!givenIds.add(stable)) stable = app.passbook.data.TxnIds.of(of.name, of.masked, p.postedAt, r.amountMinor, ++nth + 1000)
            if (hidden(p)) continue
            // The owner's own word about this payment or its payee is applied below and replaces the rule's filing; the rule's note,
            // which says the money is not counted as money in, would then be untrue.
            val ownerFiled = app.passbook.data.RuleKeys.txnId(stable) in ownerKeys || app.passbook.data.RuleKeys.txn(of.name, of.masked, p.postedAt, r.amountMinor) in ownerKeys ||
                r.payee?.let { app.passbook.data.RuleKeys.payee(r.amountMinor < 0, it) in ownerKeys } == true
            val id = dao.insertTxn(
                Txn(id = stable, accountId = numberOf[p.accountId] ?: p.accountId, postedAt = p.postedAt, amountMinor = r.amountMinor, payee = p.display ?: r.payee ?: "Cash withdrawal".takeIf { r.mode == "ATM" }, payeeRaw = r.payee, categoryId = p.categoryId, categorySource = if (p.categoryId != null) (if (p.check) CHECK else p.source) else null,
                    mode = if (p.standing && r.mode != "ATM") "MANDATE" else r.mode, reference = r.reference, inStatement = p.line != null, cashflowMonth = r.day.format(monthKey),
                    excluded = p.absent,
                    note = listOfNotNull(MONEY_BACK.takeIf { p.paidBack && !ownerFiled }, p.ask.takeIf { !ownerFiled }, p.note, UNCHECKED_ROW.takeIf { p.fromStatement && p.statement?.balanced == false }, NOT_IN_STATEMENT.takeIf { p.absent },
                        postedLate[p]?.let { "No matching row in the ${it.label}, so it is counted on top of that statement's closing balance, as a payment posted after it closed. It may instead have failed or been reversed." }
                            ?: p.unproved?.let { "No matching row in the ${it.label}. The payment may have failed or been reversed." }).joinToString(" ").ifEmpty { null })
            )
            idOf[p] = id
            val records = ArrayList<RawRecord>(2)
            if (!p.fromStatement) records += RawRecord(txnId = id, kind = "email", origin = p.sender, receivedAt = p.receivedAt, locator = null, rawText = r.source)
            val s = p.statement; val line = p.line
            if (s != null && line != null) records += RawRecord(txnId = id, kind = "statement", origin = s.origin, receivedAt = s.receivedAt, locator = "${s.label} · row ${line.number}",
                rawText = line.description + " · " + app.passbook.ui.Money.plain(line.amountMinor, true) + (line.balanceMinor?.let { " · balance " + app.passbook.ui.Money.plain(it, true) } ?: ""))
            paidInto[p]?.let { accounts.getValue(it) }?.let { card ->
                records += RawRecord(txnId = id, kind = PAID_INTO, origin = "${card.name}|${card.masked}", receivedAt = p.receivedAt, locator = null, rawText = "Paid into ${card.name} ${card.masked}")
            }
            purchasesPaid[p]?.forEach { b -> records += RawRecord(txnId = id, kind = PAID_FOR, origin = b.id, receivedAt = p.receivedAt, locator = null, rawText = "Paid for ${b.scheme}") }
            dao.insertRecords(records)
        }
        // Dated by the allotment day the email gives, else by its arrival (app.passbook.statements.HoldingsTopUp.at).
        val buys = read.mapNotNull { (e, r) -> (r as? Readers.FundBuy)?.let { FundBuy(it.orderId, it.scheme, it.amountMinor, it.units.toPlainString(), it.nav.toPlainString(),
            app.passbook.statements.HoldingsTopUp.at(fundDay[it], e.receivedAt, IST), it.source) } }
        dao.insertFundBuys(buys)
        dao.applyRules()   // decisions already made about payees survive a rebuild
        dao.applyTxnChoices()   // and so do categories chosen for single transactions that name no payee
        dao.applyTxnIdChoices()
        dao.applyCountChoices()   // and the owner's choice to count an alert the statements do not have
        if (manual != null) app.passbook.data.Manual.apply(dao, manual)   // what the owner typed in is laid back over the rebuilt ledger
        // The owner's routines file the payments they match: after every choice of the owner's above, which they never override, and
        // before a refund takes its payment's category below, so money back for a payment a routine filed follows it.
        if (routines != null) routines.keep(app.passbook.data.RoutineBook.apply(dao, routines.routines, emptyMap()).filed)
        // A matched refund takes the category and cash-flow month its payment has now, after every rule and choice above, so it is
        // taken off that spending (app.passbook.data.Spending). A refund the owner has filed themselves is left as they filed it.
        // Where the payment is before the owner's first day and so not in the ledger, its refund stays under Refund in its own month:
        // it is not money in, and it must not lower the spending that is shown, none of which it returns.
        for ((back, paid) in refundOf) dao.settleRefund(idOf[back] ?: continue, idOf[paid] ?: continue, REFUND)
        // A choice kept for a category that is no longer there (a backup restored without the owner's categories) files nothing: such a
        // row waits for a category in Review rather than pointing at none. With every category present this changes no row.
        dao.dropMissingCategories()
        // The banks' own balances, set against the payments read between them, those before the owner's first day included.
        val drifts = read.mapNotNull { (e, r) -> (r as? Readers.Balance)?.let { b -> (accountIds["${b.institution}|${b.last4}"] ?: return@mapNotNull null) to Reconcile.Stated(e.receivedAt, b.balanceMinor) } }
            .groupBy({ it.first }, { it.second }).mapNotNull { (accountId, stated) ->
                val a = accounts.getValue(accountId)
                Reconcile.drift(stated, pending.filter { it.accountId == accountId && !it.absent }.map { Reconcile.Moved(it.postedAt, it.reading.amountMinor) }).takeIf { it.isNotEmpty() }?.let { "${a.name}|${a.masked}" to it }
            }.toMap() + corrections
        return Result(emails.size, shown.size, listed.size, buys.size, matched, added, unsettled, settled, drifts, unread)
    }
}

/**
 * How a choice of one of the owner's own categories travels through the categoriser, which works with names: as "#<id>", which no
 * built-in name can be. Only the owner's choices are ever written so; nothing automatic produces one.
 */
object OwnToken {
    fun of(id: Long): String = "#$id"
    fun id(name: String?): Long? = name?.takeIf { it.startsWith("#") }?.drop(1)?.toLongOrNull()
}

/** The safety net for a change in how the ledger is built. Pure, so the decision is tested on its own. */
object LedgerRules {
    /** A copy of the databases is due when the ledger was last built by older rules than [current] (0: never recorded). */
    fun copyDue(stored: Int, current: Int = Ingest.RULES): Boolean = stored < current
}

/**
 * One account however its number is masked. Canara's alerts print "XXX372" and its pass sheets "XXXXXXXX9372": the same account.
 * Pure, so the rule is tested on its own.
 */
object AccountMasks {
    /** Both masks name at least three digits and one ends with the other. Equal masks are the same account already. */
    fun same(a: String, b: String): Boolean = a.length >= 3 && b.length >= 3 && a.all(Char::isDigit) && b.all(Char::isDigit) && (a.endsWith(b) || b.endsWith(a))

    /** The one mask among [known] (one bank's accounts) that [mask] is another form of, or null when there is none or more than one. */
    fun onto(known: Collection<String>, mask: String): String? = known.filter { it != mask && same(it, mask) }.distinct().singleOrNull()

    /** The fuller of two forms of one mask, which is the one shown. */
    fun fuller(a: String, b: String): String = if (b.length > a.length) b else a
}
