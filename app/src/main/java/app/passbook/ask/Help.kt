package app.passbook.ask

/**
 * Questions about Ask itself ("what can you do?", "hi", "thanks", "who are you?"), answered on the phone by fixed rules before any
 * model is tried. A newcomer's first question is never refused. Pure, so every phrasing is tested.
 */
object Help {
    enum class Kind { Help, Greeting, Thanks, Identity }

    private fun norm(text: String) = text.lowercase().replace('’', '\'').replace(Regex("[^a-z0-9' ]"), " ").replace(Regex("\\s+"), " ").trim()

    private val help = Regex("^(?:(?:so |ok |okay |and )?(?:what (?:all |else )?(?:can|could|do) (?:you|u) (?:do|help with|help me with|tell me)(?: for me| for us)?(?: here)?|what can i ask(?: you)?(?: here)?|what should i ask|what do you know(?: about me)?|what are you capable of|what are your features|how (?:does|do) (?:this|it|you) work|how do i use (?:this|you|it)|how to use(?: this| you| it)?|help|help me|i need help|need help|show me what you can do|(?:tum |aap )?kya (?:kya )?kar sakte ho|kya kar sakta hai|kaise kaam karta hai|what is ask passbook|commands|options|menu))$")
    private val greeting = Regex("^(?:hi+|hello+|hey+|hiya|yo|namaste|namaskar|hola|good (?:morning|afternoon|evening)|hi there|hello there|hey there)(?: passbook)?$")
    private val thanks = Regex("^(?:thanks|thank you|thank you so much|thanks a lot|thanks so much|thx|ty|ok|okay|ok thanks|okay thanks|great|great thanks|cool|nice|perfect|got it|awesome|shukriya|dhanyavad|dhanyawad)$")
    private val identity = Regex("^(?:who are you|what are you|who r u|what r u|who is this|what is this|tum kaun ho|aap kaun ho|are you a bot|are you human)$")

    /** Which kind of question about Ask this is, or null when it is about money (or nothing). */
    fun kind(text: String): Kind? {
        if (text.isNotBlank() && text.trim().all { it == '?' }) return Kind.Help
        val t = norm(text)
        if (t.isEmpty()) return null
        return when {
            help.matches(t) -> Kind.Help
            greeting.matches(t) -> Kind.Greeting
            thanks.matches(t) -> Kind.Thanks
            identity.matches(t) -> Kind.Identity
            else -> null
        }
    }

    const val LEAD = "I answer questions about your own money, from what Passbook has read on this phone."
    const val LIMITS = "I only report what your records show. I don't give advice or predictions."
    const val HELLO = "Hello. Ask me about your own money: what you spent, who you paid, what you have."
    const val WELCOME = "You're welcome."
    const val WHO = "I'm Passbook's own question-answerer. I work from your records on this phone: every figure is worked out here, by the same rules as the app's pages."
    const val WHAT_CAN_YOU_DO = "What can you do?"

    data class Group(val title: String, val chips: List<String>)

    /** The chips a greeting offers. */
    val starters = listOf("How much did I spend this month?", "Top 5 payees this month", WHAT_CAN_YOU_DO)

    /**
     * What Ask can do, in small groups of example questions built from the owner's own ledger where it can be: their top category, a
     * tag or title or routine, a real account. Every chip is a question the rules read on the phone ([parses]); a group with nothing in
     * the ledger behind it (no bills, no holdings) is left out.
     */
    fun groups(ledger: Ledger, known: Rules.Known, parses: (String) -> Boolean): List<Group> {
        val topCategory = ledger.rows.filter { it.amountMinor < 0 && it.categoryName != null && it.categoryKind != "transfer" && it.categoryName !in setOf("Own transfer", "Card payment", "Investment") }
            .groupBy { ledger.topCategory(it) }.mapValues { (_, r) -> r.sumOf { -it.amountMinor } }.maxByOrNull { it.value }?.key
        val purpose = known.tags.firstOrNull { it != app.passbook.ui.TxnExtras.BOOKMARK } ?: known.routines.firstOrNull() ?: known.titles.firstOrNull() ?: known.categories.firstOrNull()
        val account = ledger.accounts.firstOrNull { it.kind == "bank" }
        fun ok(vararg q: String?) = q.filterNotNull().filter(parses).distinct()
        val out = listOf(
            Group("Spending", ok("How much did I spend this month?", topCategory?.let { "How much on $it last month?" })),
            Group("Payees and purposes", ok("Top 5 payees this month", purpose?.let { "$it by month" })),
            Group("Compare and trends", ok("Compare this month with last month", "Spending by month")),
            Group("Balances and net worth", ok("What's my net worth?", account?.let { "Balance in ${it.name}" })),
            Group("Bills and regular money", if (ledger.bills?.active?.isNotEmpty() == true) ok("What's due next?", "What are my regular payments?") else ok("What are my regular payments?")),
            Group("Investments", if (!ledger.holdings.isNullOrEmpty()) ok("What are my investments worth?") else emptyList()),
            Group("Checks", ok("Which statements add up?", "How many need a category?")),
        )
        return out.filter { it.chips.isNotEmpty() }
    }
}
