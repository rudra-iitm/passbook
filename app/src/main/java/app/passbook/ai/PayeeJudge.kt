package app.passbook.ai

import app.passbook.data.PassbookDao
import app.passbook.data.PayeeRule
import app.passbook.data.Seed
import app.passbook.ui.Money

/**
 * Gemini Nano, asked about payees and not about emails.
 *
 * Reading an email needs exact digits, which a small on-device model gets wrong often enough that every number is checked.
 * Sorting a payee into a category needs only judgement, which is what the small model is good at, and a wrong answer costs a
 * mislabel the owner can change, never a wrong amount. So the model is used where it is strong:
 *  - it is asked once per payee the ledger could not place, not once per payment;
 *  - it is shown how this owner's ledger already sorts payees it is sure of, so its answers follow the owner's habits;
 *  - its answer must be one of the allowed category names, word for word; when the readers had already narrowed a payee to
 *    two or three categories, it may only pick among those;
 *  - "Unsure" is an allowed answer and is remembered, so the same payee is not asked again on every sync.
 * Answers are kept as [PayeeRule] rows under [PREFIX], so they survive the ledger being rebuilt, travel with a backup, and are
 * always outranked by a decision the owner makes. Nothing leaves the phone.
 */
object PayeeJudge {
    const val PREFIX = "judge|"
    private const val PER_RUN = 24   // the system rations on-device requests per app; a sync must not spend the day's allowance

    /** A payee the ledger could not place. [group] is `out|key` or `in|key`; [options] are the categories the readers split between, if any. */
    class Question(val group: String, val name: String, val count: Int, val typicalMinor: Long, val mode: String, val options: List<String>) {
        val outgoing: Boolean get() = group.startsWith("out|")
    }

    /** A payee this ledger sorts with confidence. */
    class Example(val name: String, val category: String, val outgoing: Boolean)

    /** What the judge may answer. Categories the money itself decides, or that a name cannot show, are never offered to it. */
    internal fun allowed(q: Question): List<String> = (q.options.takeIf { it.size >= 2 } ?: if (q.outgoing) Categories.outgoing else Categories.incoming).filter { it !in app.passbook.gmail.Categoriser.judgeBarred }

    internal fun system(q: Question): String =
        "You sort the payees of one person's Indian bank account into categories. " +
            (if (q.outgoing) "The person paid this payee." else "This payee paid the person.") +
            " Answer with exactly one category from the list, copied as written, and nothing else. " +
            "A person's name with no sign of a business is \"${if (q.outgoing) "People" else "Other income"}\". If the name does not tell you, answer Unsure."

    internal fun prompt(q: Question, examples: List<Example>): String = buildString {
        append("## Categories\n").append(allowed(q).joinToString("\n")).append("\nUnsure\n\n")
        // A few of each category at most, so one busy category does not crowd out the rest.
        val shown = examples.filter { it.outgoing == q.outgoing && it.category in allowed(q) }.groupBy { it.category }.flatMap { it.value.take(2) }.take(12)
        if (shown.isNotEmpty()) { append("## How this account sorts payees it knows\n"); shown.forEach { append(it.name.take(40)).append(" -> ").append(it.category).append('\n') }; append('\n') }
        append("## Payee\n").append(q.name.take(60)).append('\n')
        append(if (q.outgoing) "Paid " else "Received ").append(if (q.count == 1) "once" else "${q.count} times").append(", usually about ").append(Money.plain(q.typicalMinor, false))
        if (q.mode != "OTHER") append(", by ").append(q.mode)
        append(".\n\n## Category\n")
    }

    /**
     * The category the model named, or null for "Unsure" and for anything that is not one of [allowed] word for word.
     * A sentence that mentions two categories is not an answer.
     */
    internal fun parse(answer: String, allowed: List<String>): String? {
        val line = answer.lineSequence().map { it.trim().trim('"', '\'', '`', '*', '.', '-', ' ') }.firstOrNull { it.isNotEmpty() } ?: return null
        allowed.firstOrNull { it.equals(line, ignoreCase = true) }?.let { return it }
        val named = allowed.filter { Regex("(?i)(?<![a-z])" + Regex.escape(it) + "(?![a-z])").containsMatchIn(answer) }
        return named.singleOrNull()
    }

    /**
     * Asks about up to [PER_RUN] payees, most-paid first, and stores each answer. Returns how many payees were placed.
     * Stops quietly the moment the model refuses for a reason that will not pass (app in the background, allowance spent, no model).
     */
    suspend fun run(dao: PassbookDao, questions: List<Question>, examples: List<Example>, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }): Int {
        if (questions.isEmpty() || !OnDevice.usable()) return 0
        // Payees usually paid large sums are left for the owner; a wrong label there distorts the month.
        val todo = questions.filter { it.typicalMinor < app.passbook.gmail.Categoriser.JUDGE_CAP_MINOR }.take(PER_RUN)
        var placed = 0; var failures = 0
        for ((i, q) in todo.withIndex()) {
            onProgress(i, todo.size)
            when (val a = OnDevice.ask(system(q), prompt(q, examples), maxOutputTokens = 16, timeoutMs = 20_000, temperature = 0f)) {
                is OnDevice.Text -> {
                    val category = parse(a.text, allowed(q))
                    dao.upsertRule(PayeeRule(PREFIX + q.group, q.name.take(40), Seed.categories.firstOrNull { it.name == category }?.id, "device"))
                    if (category != null) placed++
                    failures = 0
                }
                is OnDevice.Refused -> if (!OnDevice.worthRetrying(a.why) || ++failures >= 3) return placed
            }
        }
        return placed
    }
}
