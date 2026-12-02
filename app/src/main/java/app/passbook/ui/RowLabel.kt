package app.passbook.ui

import app.passbook.data.TxnRow
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * What a transaction's row says, in the list "by purpose": what the money was for first, who it went to second. One rule, here, so the
 * list, search and any other row agree. Pure.
 */
object RowLabel {
    enum class Source { Title, Subcategory, Tag, Payee }

    /** [title] is the row's first line; [second] its quiet line; [tag] the tag that named it, when one did. */
    data class Label(val title: String, val second: String, val source: Source, val tag: String? = null)

    /**
     * The first line: the owner's own title when there is one; else the owner's subcategory the row is filed under ("Office travel");
     * else the first tag (not the bookmark); else the payee as the list has always named it. The second
     * line: the payee, unless the first line already is the payee, then the account and the time, each once.
     */
    fun of(payee: String, title: String?, tags: List<String>, account: String, time: String?, subcategory: String? = null): Label {
        val tag = tags.firstOrNull { it != TxnExtras.BOOKMARK }
        val (first, source) = when {
            !title.isNullOrBlank() -> title.trim() to Source.Title
            !subcategory.isNullOrBlank() -> subcategory to Source.Subcategory
            tag != null -> tag to Source.Tag
            else -> payee to Source.Payee
        }
        val second = listOfNotNull(payee.takeIf { source != Source.Payee && !it.equals(first, ignoreCase = true) }, account.takeIf { it.isNotEmpty() }, time).joinToString(" · ")
        return Label(first, second, source, tag.takeIf { source == Source.Tag })
    }

    /** What a row's leading mark is: the purpose's glyph on its colour, or the payee's own mark (logo, else initials) as "By payee" draws it. */
    enum class Avatar { Purpose, Payee }

    /**
     * The purpose glyph only when a purpose the owner set (a title, a subcategory, a tag) names the row. A row that falls back to its payee
     * looks exactly as it does by payee, logo and all; so does every row in a list that is not by purpose ([label] null).
     */
    fun avatar(label: Label?): Avatar = if (label != null && label.source != Source.Payee) Avatar.Purpose else Avatar.Payee

    /** "Yes" once the owner has given anything a title or a tag: only then does the list open by purpose, so a new owner sees no change. */
    fun purposeByDefault(extras: Map<Long, TxnExtras.Extra>): Boolean = extras.values.any { x -> x.title.isNotEmpty() || x.tags.any { it != TxnExtras.BOOKMARK } }
}

/** A day's header in the list: its name and what it came to. Pure. */
object DayHeader {
    private val en = Locale.ENGLISH
    private val dm = DateTimeFormatter.ofPattern("d MMMM", en)
    private val dmy = DateTimeFormatter.ofPattern("d MMMM yyyy", en)

    /** "Today, 2 December", "Yesterday, 1 December", "Monday, 30 November"; a day of another year carries its year. */
    fun label(day: LocalDate, today: LocalDate): String {
        val date = day.format(if (day.year == today.year) dm else dmy)
        return when (day) {
            today -> "Today, $date"
            today.minusDays(1) -> "Yesterday, $date"
            else -> day.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, en) + ", " + date
        }
    }

    /**
     * Money in less money out for the day, as cash flow counts it: only rows the ledger counts, and never money moved between the owner's
     * own accounts, card bills or investments (a transfer kind), which would add nothing but noise.
     */
    fun net(rows: List<TxnRow>): Long = rows.filter { !it.excluded && it.categoryKind != "transfer" && it.categorySource != "transfer" && it.categoryName != "Own transfer" }.sumOf { it.amountMinor }
}

/** The mark a category gets when a row is shown by purpose: a glyph from the app's own set. Its colour is its name's hue, as everywhere. */
object CategoryLook {
    fun glyph(category: String?): Glyph = when (category) {
        "Rent" -> Glyph.Home; "Groceries" -> Glyph.Store; "Eating out" -> Glyph.Receipt; "Transport", "Travel" -> Glyph.Clock
        "Shopping" -> Glyph.Store; "Health" -> Glyph.Plus; "Subscriptions" -> Glyph.Calendar; "Salary", "Other income" -> Glyph.Wallet
        "Bills" -> Glyph.Doc; "Entertainment" -> Glyph.Image; "Investment" -> Glyph.Chart; "Family and friends", "People" -> Glyph.Person
        "Fees and charges" -> Glyph.Receipt; "Card payment" -> Glyph.CardIcon; "Own transfer" -> Glyph.Bank; "Cash withdrawal" -> Glyph.Wallet
        "Refund" -> Glyph.History; null -> Glyph.Info; else -> Glyph.Tag
    }
}
