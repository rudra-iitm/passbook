package app.passbook.ask

import app.passbook.data.Spending
import java.time.YearMonth

/**
 * Questions to offer: near ones when a question cannot be answered, and starters on an empty page drawn from what the ledger
 * actually holds. Every one is phrased so the rules parser understands it with no model ([RulesTest] checks this).
 */
object Suggest {
    /** Two or three questions close to [q] that can be answered. */
    fun near(q: AskQuery?): List<String> {
        val cat = q?.filters?.categories?.firstOrNull()?.takeIf { it != "Uncategorised" }
        return when (q?.intent) {
            Intent.Balance, Intent.Holdings -> listOf("What's my net worth?", "What are my investments worth?", "How much do I owe on cards?")
            Intent.Bills, Intent.Recurring -> listOf("What's due next?", "Which bills are overdue?", "What are my regular payments?")
            else -> listOfNotNull(
                if (cat != null) "How much did I spend on $cat this month?" else "How much did I spend this month?",
                "Top 5 payees this month",
                if (cat != null) "Compare $cat this month with last month" else "What's my net worth?",
            )
        }
    }

    /** Fallback suggestions for a question nothing could read. */
    val general = listOf("How much did I spend this month?", "What's my net worth?", "What's due next?")

    /** Starter chips for an empty page, from the ledger: the top category this month, a real bill, net worth, the biggest payment. */
    fun starters(ledger: Ledger): List<String> {
        val month = YearMonth.from(ledger.today).toString()
        val spend = ledger.rows.filter { it.cashflowMonth == month && ledger.counts(it) && (Spending.isSpend(it) || Spending.nets(it)) }
        val top = spend.groupBy { it.categoryName }.filterKeys { it != null }.mapValues { Spending.ofRows(it.value) }.maxByOrNull { it.value }?.takeIf { it.value > 0 }?.key
        val bill = ledger.bills?.let { b -> (b.upcoming + b.overdue + b.paid).firstOrNull()?.bill?.name }
        return listOfNotNull(
            "How much did I spend this month?",
            top?.let { "How much on $it this month?" },
            bill?.let { "When is $it due?" },
            "What's my net worth?",
            "Biggest payment last month",
            "Spending by month",
        ).distinct()
    }
}
