package app.passbook.ask

import app.passbook.bills.BillsUi
import app.passbook.data.Account
import app.passbook.data.MoneyTime
import app.passbook.data.Spending
import app.passbook.data.TxnRow
import app.passbook.gmail.PayeeKey
import app.passbook.gmail.Reconcile
import app.passbook.ui.Coverage
import app.passbook.ui.NetWorth
import java.time.LocalDate
import java.time.ZoneId

/**
 * One holding as the Investments page values it: a statement line at its live or entered price, or a fund bought by email.
 * [olderPriceAsOf]: the day of the price it is valued at, when that price is older than today's (the page says "at its price as of
 * 1 Oct"); null for a holding at today's price, one not valued, or one whose price has no day.
 */
data class HoldingLine(val name: String, val valueMinor: Long?, val investedMinor: Long?, val olderPriceAsOf: LocalDate? = null)

/** One read statement of the account [accountId]: the days it covers, both included. */
data class StatementSpan(val accountId: Long, val from: LocalDate, val to: LocalDate)

/** What the Sources page says about one account's statements. */
data class AccountCoverage(val account: Account, val result: Coverage.Result)

/**
 * Everything a question can be answered from, as plain lists. Built by the screen from the same sources the other pages use; the
 * executor never reads the database. [rows] may include rows the ledger does not count: they are dropped here, once, as everywhere.
 */
class Ledger(
    rows: List<TxnRow>,
    val accounts: List<Account>,
    val today: LocalDate,
    val zone: ZoneId = MoneyTime.zone,
    /** The owner's tags, by transaction id. */
    val tags: Map<Long, List<String>> = emptyMap(),
    val bills: BillsUi? = null,
    val netWorth: NetWorth? = null,
    val holdings: List<HoldingLine>? = null,
    val coverage: List<AccountCoverage>? = null,
    /** The owner's routines by name, each with the rows it filed ([app.passbook.data.Routines.filedIds]). Never sent anywhere. */
    val routines: Map<String, Set<Long>> = emptyMap(),
    /** Payee keys the owner has said are one person ([PayeeAliases]). Read when a question is resolved, so a choice just made counts. */
    val aliases: () -> List<Set<String>> = { PayeeAliases.all.value },
    /** Payee keys the owner split apart: never grouped by spelling. */
    val apart: () -> List<Set<String>> = { PayeeAliases.apart.value },
    /** Each read bank or card statement: whose it is and which days it covers. Used only to say where an answer's rows are confirmed. */
    val statements: List<StatementSpan> = emptyList(),
    /**
     * The owner's titles ("what it was for"), by transaction id: searched by a question's words, never sent anywhere. Taken from what is
     * kept on the phone when the screen building this does not pass them.
     */
    val titles: Map<Long, String> = app.passbook.ui.TxnExtras.all.value.filterValues { it.title.isNotEmpty() }.mapValues { it.value.title },
    /**
     * The owner's own categories and how they nest ([app.passbook.data.Categories]): a question naming a category counts its subcategories
     * too, and "by category" lists top-level categories. Their names are matched here, on the phone, and never sent anywhere.
     */
    val categories: app.passbook.data.CategoryBook = app.passbook.data.Categories.current,
    /**
     * Card bills paid from a bank account, each with the card the ledger gave it ([app.passbook.data.PassbookDao.paidInto]). A card's
     * balance has taken them off, so they are part of when that balance is true ([countedOn]).
     */
    val paidInto: List<app.passbook.data.PaidInto> = emptyList(),
) {
    /**
     * When each thing the balance of the card [a] counts was posted: the card's own rows, and the bills paid into it from a bank
     * account. The Cards page dates a card's figure by the same list ([app.passbook.ui.CardAsOf]).
     */
    fun countedOn(a: Account): List<Long> {
        val paid = paidInto.filter { it.card == "${a.name}|${a.masked}" }.map { it.txnId }.toSet()
        return rows.filter { it.accountName == a.name && it.masked == a.masked || it.id in paid && it.amountMinor < 0 }.map { it.postedAt }
    }

    /**
     * Whether [r] is in the category called [name]: filed under it, or under one of its subcategories. A subcategory's name matches only
     * its own rows. "Uncategorised" matches rows with none.
     */
    fun inCategory(r: TxnRow, name: String): Boolean =
        if (name == "Uncategorised") r.categoryName == null
        else r.categoryName.equals(name, ignoreCase = true) || categories.rootName(r.categoryId).equals(name, ignoreCase = true) && categories.parentOf(r.categoryId) != null
    /** The top-level category [r] counts in, by name, as "by category" lists it. */
    fun topCategory(r: TxnRow): String = categories.rootName(r.categoryId, r.categoryName) ?: "Uncategorised"
    /** Only the rows that count ([app.passbook.data.counted]); a "Not counted" row is never added up here. */
    val rows: List<TxnRow> = rows.filter { !it.excluded }
    /** The rows the ledger keeps but does not count. Never added up; an answer only says how many of them it left out. */
    val notCounted: List<TxnRow> = rows.filter { it.excluded }
    private val outOfSpend: Set<Pair<String, String>> = accounts.filter { !it.countInSpend }.map { it.name to it.masked }.toSet()
    /** The account is one whose money counts towards spending and cash flow (Home's `a.countInSpend = 1`). */
    fun counts(r: TxnRow): Boolean = (r.accountName to r.masked) !in outOfSpend
    val firstDay: LocalDate? by lazy { this.rows.minOfOrNull { it.postedAt }?.let { java.time.Instant.ofEpochMilli(it).atZone(zone).toLocalDate() } }

    /**
     * The payment each matched refund returns, by the refund's id, so that a payment left out of a question takes its refund with it
     * ([Executor]). The ledger keeps no link between the two, so they are paired again here the way the ledger build paired them
     * (app.passbook.gmail.Ingest), among only the rows it marked as matched refunds: [Reconcile.refunds] for the whole amount back,
     * [Reconcile.partRefunds] for part of it, [Reconcile.reversals] for a bank's credit that names nobody. A refund that nets was filed
     * under its payment's category and cash-flow month ([app.passbook.data.PassbookDao.settleRefund]), so only a payment of that category
     * and month can be its own; one still unpaired (filed under Refund because its payment was not spending) is paired by payee alone, after.
     */
    val paymentOf: Map<Long, TxnRow> by lazy {
        val all = this.rows.filter { it.amountMinor < 0 || it.amountMinor > 0 && it.categorySource == Spending.REFUND_SOURCE }
        if (all.none { it.amountMinor > 0 }) return@lazy emptyMap()
        val final = PayeeKey.merge(all.mapNotNull(Resolver::payeeKey).toSet())
        fun key(t: TxnRow) = Resolver.payeeKey(t)?.let(final::getValue)
        fun day(t: TxnRow) = java.time.Instant.ofEpochMilli(t.postedAt).atZone(zone).toLocalDate()
        val out = LinkedHashMap<Long, TxnRow>()
        fun pair(moves: List<Reconcile.Move>) {
            val exact = Reconcile.refunds(moves)
            for ((back, paid) in exact + Reconcile.partRefunds(moves, exact)) out[all[back].id] = all[paid]
        }
        pair(all.mapIndexedNotNull { i, t ->
            if (t.amountMinor > 0 && !Spending.nets(t)) null
            else Reconcile.Move(i, key(t)?.let { "$it|${t.categoryId}|${t.cashflowMonth}" }, t.amountMinor, day(t), free = true)
        })
        var paired = out.keys + out.values.map { it.id }
        pair(all.mapIndexed { i, t -> Reconcile.Move(i, key(t), t.amountMinor, day(t), free = t.id !in paired) })
        // A reversal: its wording was read when the ledger was built, and marking it a refund is what that reading said.
        paired = out.keys + out.values.map { it.id }
        val account = this.accounts.map { it.name to it.masked }.withIndex().associate { it.value to it.index.toLong() }
        val raws = all.mapIndexed { i, t -> Reconcile.Raw(i, account[t.accountName to t.masked] ?: -1L, t.amountMinor, day(t), named = key(t) != null, text = Spending.REFUND_SOURCE, free = t.id !in paired) }
        for ((back, paid) in Reconcile.reversals(raws)) out[all[back].id] = all[paid]
        out
    }
}

sealed interface Figure {
    data class Money(val minor: Long, val signed: Boolean = false) : Figure
    data class Count(val n: Int, val noun: String) : Figure
    data class Words(val text: String) : Figure
}

/** A line under an answer: a payee, a category, a month, a bill, an account. [ask] is the question tapping it asks; [txnId] opens a transaction. */
data class Item(val label: String, val minor: Long?, val detail: String? = null, val ask: AskQuery? = null, val txnId: Long? = null)

data class Bar(val label: String, val minor: Long)

/**
 * A sum of money an answer's words state beside its figure and its items' (a difference, a sum, what was left out), with the count of
 * payments it is made of where the words say one. Always worked out from the ledger, never a number taken from the question. Full
 * context hands these to the model as figures it may write ([AgentTools]), since the check never reads a figure out of the words.
 */
data class Stated(val minor: Long, val count: Int? = null)

/**
 * An answer, made only from the ledger by fixed rules. [sentence] is written by a template, never by a model, and says the figure,
 * so a screen reader reads the whole answer as one sentence. [restatement] says in plain words what was counted.
 */
data class Answer(
    val query: AskQuery,
    val figure: Figure,
    val sentence: String,
    val restatement: String,
    val heroLabel: String? = null,
    val rows: List<TxnRow> = emptyList(),
    val items: List<Item> = emptyList(),
    val bars: List<Bar> = emptyList(),
    val note: String? = null,
    val stated: List<Stated> = emptyList(),
)

/** [samePerson]: picking it says these payee keys are one person, which Ask remembers ([PayeeAliases]). */
data class Choice(val label: String, val query: AskQuery, val samePerson: Set<String>? = null)

sealed interface Outcome {
    data class Answered(val answer: Answer) : Outcome
    /** Something in the question fits more than one thing in the ledger; each choice is the question asked about one of them. */
    data class Clarify(val question: String, val choices: List<Choice>) : Outcome
    /** Never a guessed number: why not, and questions close to it that can be answered. */
    data class CantAnswer(val message: String, val suggestions: List<String>, val note: String? = null) : Outcome
    /** "What can you do?": what Ask answers, in groups of example questions from the owner's own ledger ([Help]). */
    data class Help(val lead: String, val groups: List<app.passbook.ask.Help.Group>, val limits: String) : Outcome
    /** Small talk ("hi", "thanks", "who are you?"): a line, and a few questions to start from. Never a figure. */
    data class Said(val text: String, val chips: List<String>) : Outcome
    /** Asked for advice or a prediction. The facts that bear on it, when there are some. */
    data class Advice(val message: String, val facts: Answer? = null) : Outcome
    /**
     * Full context ([AskAgent]): Gemini's own words, every figure in them checked against what the app worked out ([Grounding]), set out
     * above the blocks of the result they rest on ([answer]). [tools] says each tool call made, in plain words. [grounded] false: the
     * model's words could not be checked, so [text] is the app's own sentence instead and [note] says so. [clarify]: a tool found a name
     * fitting several things; its choices are offered as chips. [answer] is only ever the one result Gemini named as the answer
     * (final_answer) whose figure its words state; a figure it did not give as the answer is never made the headline.
     */
    data class Composed(val text: String, val answer: Answer?, val tools: List<String>, val note: String? = null, val clarify: Clarify? = null, val grounded: Boolean = true,
        /** Every result worked out for it, in words: listed quietly under the words when no one result is the answer ([answer] null). */
        val used: List<String> = emptyList()) : Outcome
}
