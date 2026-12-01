package app.passbook.data

object Seed {
    const val OWN_TRANSFER = 9L
    const val PEOPLE = 19L
    const val CASH = 20L
    /** Money back with no payment matched to it is filed here, an income category; a matched refund is filed under its payment's category instead. */
    const val REFUND = 11L
    val categories = listOf(
        Category(1, "Rent", "expense"), Category(2, "Groceries", "expense"), Category(3, "Eating out", "expense"),
        Category(4, "Transport", "expense"), Category(5, "Shopping", "expense"), Category(6, "Health", "expense"),
        Category(7, "Subscriptions", "expense"), Category(8, "Salary", "income"), Category(OWN_TRANSFER, "Own transfer", "transfer"),
        Category(10, "Card payment", "transfer"), Category(11, "Refund", "income"), Category(12, "Bills", "expense"),
        Category(13, "Travel", "expense"), Category(14, "Entertainment", "expense"), Category(15, "Investment", "transfer"),
        Category(16, "Family and friends", "expense"), Category(17, "Other income", "income"), Category(18, "Fees and charges", "expense"),
        // A payment to an individual whose tie to the owner is not known: a driver, a seller, a stranger. "Family and friends" is only ever chosen by the owner.
        Category(PEOPLE, "People", "expense"),
        // Money taken out as cash has not been spent yet; what it went on is recorded, if at all, by hand against the cash account.
        Category(CASH, "Cash withdrawal", "transfer"),
    )
}
