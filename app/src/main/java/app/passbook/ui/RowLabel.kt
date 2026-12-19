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

    /** A row's leading mark, as drawn: a brand's logo (the payee's [own], or one the owner's words lend it), the purpose glyph, or the payee's monogram. */
    sealed interface Mark {
        data class Logo(val brand: Brand, val own: Boolean) : Mark {
            /**
             * What the tile is given. The payee's own brand keeps the payee's letters as its fallback, as always. A lent brand falls back to
             * the brand's own initials in its colour ("R" in Rapido's yellow), never the stranger's initials, when its logo cannot be shown.
             */
            fun tile(payee: String): Tile = if (own) Tile(brand, payee, null) else Tile(brand, brand.name, BrandLook.colour(brand))
        }
        data object Purpose : Mark
        data object Monogram : Mark
    }

    /** What [Logo] is handed: the brand, the text its monogram is made from, and that monogram's colour (null: the text's own hue). */
    data class Tile(val brand: Brand?, val fallback: String, val tint: Long?)

    /**
     * Which mark a row gets, in both "By purpose" and "By payee". In order: the payee's own logo; else the logo of the brand named by the
     * owner's title, then by the first of its tags that names one ([tagBrand], which honours the tag's own choice), then by its
     * subcategory; else, by purpose ([label] not null) and named by the owner, the purpose glyph; else the payee's monogram.
     */
    fun mark(payeeBrand: Brand?, title: String?, tags: List<String>, subcategory: String?, label: Label?, tagBrand: (String) -> Brand? = BrandFromLabel::of): Mark {
        if (payeeBrand != null) return Mark.Logo(payeeBrand, own = true)
        val lent = BrandFromLabel.of(title)
            ?: tags.asSequence().filter { it != TxnExtras.BOOKMARK }.firstNotNullOfOrNull(tagBrand)
            ?: BrandFromLabel.of(subcategory)
        return when {
            lent != null -> Mark.Logo(lent, own = false)
            avatar(label) == Avatar.Purpose -> Mark.Purpose
            else -> Mark.Monogram
        }
    }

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
     * Money in less money out for the day, as cash flow counts it: only rows the ledger counts, on accounts that count towards
     * spending, and never money moved between the owner's own accounts, card bills or investments (a transfer kind), which would add
     * nothing but noise. [outOfSpend] names the accounts ("name" to "masked") the owner keeps out of spending ([Tags.outOfSpend]):
     * cash flow leaves their rows out either way, so the header does too, or the day would not come to what Home and Ask say.
     */
    fun net(rows: List<TxnRow>, outOfSpend: Set<Pair<String, String>> = emptySet()): Long =
        rows.filter { !it.excluded && (it.accountName to it.masked) !in outOfSpend && it.categoryKind != "transfer" && it.categorySource != "transfer" && it.categoryName != "Own transfer" }.sumOf { it.amountMinor }
}

/** The mark a category gets when a row is shown by purpose: a glyph from the app's own set. Its colour is its name's hue, as everywhere. */
object CategoryLook {
    fun glyph(category: String?): Glyph = when (category) {
        // Each built-in category has a mark of its own, as on the owner's phone build: a trolley for groceries, a plane for travel.
        "Rent" -> Glyph.Home; "Groceries" -> Glyph.Cart; "Eating out" -> Glyph.Food; "Transport" -> Glyph.Car; "Travel" -> Glyph.Plane
        "Shopping" -> Glyph.Bag; "Health" -> Glyph.Heart; "Subscriptions" -> Glyph.Calendar; "Salary" -> Glyph.Wallet; "Other income" -> Glyph.Gift
        "Bills" -> Glyph.Bolt; "Entertainment" -> Glyph.Film; "Investment" -> Glyph.Chart; "Family and friends", "People" -> Glyph.Person
        "Fees and charges" -> Glyph.Fee; "Card payment" -> Glyph.CardIcon; "Own transfer" -> Glyph.Bank; "Cash withdrawal" -> Glyph.Cash
        "Education" -> Glyph.Book; "Refund" -> Glyph.Refund; null -> Glyph.Info; else -> Glyph.Tag
    }
}
