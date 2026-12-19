package app.passbook.ui

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * What the owner sets on a tag itself: a monthly limit, and the one tag pinned to Home. Kept in the budget's settings file beside the
 * category limits ([BudgetStore]), so it travels in every backup with them and goes with "Delete all my data". Read whenever the
 * budget is ([BudgetStore.load]). Tags are matched without regard to case, as everywhere.
 */
object TagStore {
    internal const val PREFS = "passbook-budget"
    internal const val LIMIT = "taglimit."
    internal const val PIN = "tagpin"
    internal const val STYLE = "tagstyle."
    /** Monthly limits in paise, by tag name in lower case. */
    val limits = MutableStateFlow<Map<String, Long>>(emptyMap())
    val pinned = MutableStateFlow<String?>(null)
    /** A tag's own mark and colour, by tag name in lower case. A tag with none set gets [Glyph.Tag] and its name's hue. */
    val styles = MutableStateFlow<Map<String, Style>>(emptyMap())

    /**
     * [hue] indexes [PbData.hues]; null keeps the hue the name gives. [logo]: null shows the logo of the brand the tag's name names, if
     * any ([BrandFromLabel]); [NO_LOGO] keeps the glyph even then; otherwise the name of a brand in [MerchantBrands] the owner chose.
     */
    data class Style(val glyph: Glyph = Glyph.Tag, val hue: Int? = null, val logo: String? = null) {
        /** Without a logo choice the text is exactly what it always was, so an older copy of the app reads it. */
        val text: String get() = glyph.name + "|" + (hue?.toString() ?: "") + (logo?.let { "|$it" } ?: "")
        companion object {
            const val NO_LOGO = "-"
            fun parse(text: String?): Style? = text?.split("|")?.takeIf { it.size == 2 || it.size == 3 }?.let { p ->
                runCatching { Style(Glyph.valueOf(p[0]), p[1].toIntOrNull(), p.getOrNull(2)?.takeIf { it.isNotBlank() }) }.getOrNull()
            }
            /** The marks offered for a tag: the app's own glyphs that read as a purpose. */
            val glyphs = listOf(Glyph.Tag, Glyph.Clock, Glyph.Home, Glyph.Store, Glyph.Receipt, Glyph.Wallet, Glyph.CardIcon, Glyph.Bank, Glyph.Person, Glyph.Calendar, Glyph.Target, Glyph.Doc, Glyph.Image, Glyph.Chart, Glyph.Bell, Glyph.Archive,
                Glyph.Cart, Glyph.Bag, Glyph.Food, Glyph.Car, Glyph.Plane, Glyph.Heart, Glyph.Film, Glyph.Bolt, Glyph.Gift, Glyph.Book, Glyph.Cash, Glyph.Fee, Glyph.Refund, Glyph.Grid)
        }
    }
    /** A key in the budget's settings that is a tag's, not a category's. */
    fun ours(key: String): Boolean = key.startsWith(LIMIT) || key == PIN || key.startsWith(STYLE)

    internal data class State(val limits: Map<String, Long>, val pinned: String?, val styles: Map<String, Style> = emptyMap())

    internal fun read(all: Map<String, *>): State = State(
        all.filterKeys { it.startsWith(LIMIT) }.mapNotNull { (k, v) -> ((v as? Long) ?: (v as? String)?.toLongOrNull())?.takeIf { it > 0 }?.let { k.removePrefix(LIMIT).lowercase() to it } }.toMap(),
        (all[PIN] as? String)?.takeIf { it.isNotBlank() },
        all.filterKeys { it.startsWith(STYLE) }.mapNotNull { (k, v) -> Style.parse(v as? String)?.let { k.removePrefix(STYLE).lowercase() to it } }.toMap(),
    )

    internal fun load(all: Map<String, *>) { val s = read(all); limits.value = s.limits; pinned.value = s.pinned; styles.value = s.styles }
    private fun prefs(context: Context) = app.passbook.data.OwnerPrefs.of(context, PREFS)
    private fun reload(context: Context) = load(prefs(context).all)

    fun limit(tag: String): Long? = limits.value[tag.lowercase()]

    /**
     * What the style sheet saves for [tag]: null when everything is as the name gives it (no style kept). A logo choice that is what the
     * name already gives is not stored, nor is "no logo" for a name that names no brand. Pure.
     */
    fun saved(tag: String, glyph: Glyph, hue: Int?, logo: String?): Style? {
        val auto = BrandFromLabel.of(tag)
        val l = when {
            logo == null -> null
            logo == Style.NO_LOGO -> if (auto == null) null else Style.NO_LOGO
            auto != null && logo.equals(auto.name, ignoreCase = true) -> null
            else -> MerchantBrands.byName(logo)?.name
        }
        return if (glyph == Glyph.Tag && hue == null && l == null) null else Style(glyph, hue, l)
    }

    /** The brand whose logo [tag] shows, given its [style]: the owner's choice, none if they chose the glyph, else the one its name names. Pure. */
    fun brandOf(tag: String, style: Style?): Brand? = when (val l = style?.logo) {
        null -> BrandFromLabel.of(tag)
        Style.NO_LOGO -> null
        else -> MerchantBrands.byName(l)
    }

    /** A null or zero [minor] removes the limit. Kept as text, as the category limits are, so it travels in a backup. */
    fun setLimit(context: Context, tag: String, minor: Long?) {
        val e = prefs(context).edit()
        if (minor == null || minor <= 0) e.remove(LIMIT + tag.lowercase()) else e.putString(LIMIT + tag.lowercase(), minor.toString())
        e.commit(); reload(context)
    }

    /** Sets [tag]'s mark and colour; null goes back to the ones its name gives. */
    fun setStyle(context: Context, tag: String, style: Style?) {
        val e = prefs(context).edit()
        if (style == null) e.remove(STYLE + tag.lowercase()) else e.putString(STYLE + tag.lowercase(), style.text)
        e.commit(); reload(context)
    }

    /** Pins [tag] to Home, in place of any other; null unpins. */
    fun pin(context: Context, tag: String?) {
        val e = prefs(context).edit()
        if (tag.isNullOrBlank()) e.remove(PIN) else e.putString(PIN, tag)
        e.commit(); reload(context)
    }

    /**
     * What a rename, merge or removal of [old] does to what is set on it: the limit and the pin follow it to [new]; merged into a tag that
     * has a limit of its own, that one's limit stands; removed ([new] empty), both go. Pure: the settings to write (null removes the key).
     */
    internal fun moved(s: State, old: String, new: String): Map<String, String?> {
        val out = LinkedHashMap<String, String?>()
        val from = old.lowercase(); val to = new.trim().lowercase()
        if (from == to) return out
        s.limits[from]?.let { minor ->
            out[LIMIT + from] = null
            if (to.isNotEmpty() && s.limits[to] == null) out[LIMIT + to] = minor.toString()
        }
        s.styles[from]?.let { st ->
            out[STYLE + from] = null
            if (to.isNotEmpty() && s.styles[to] == null) out[STYLE + to] = st.text
        }
        if (s.pinned?.lowercase() == from) out[PIN] = new.trim().takeIf { it.isNotEmpty() }
        return out
    }

    fun renamed(context: Context, old: String, new: String) {
        val changes = moved(read(prefs(context).all), old, new)
        if (changes.isEmpty()) return
        val e = prefs(context).edit()
        changes.forEach { (k, v) -> if (v == null) e.remove(k) else e.putString(k, v) }
        e.commit(); reload(context)
    }
}

/** The owner's changes to a tag as a whole: on its transactions, and on its limit and pin, together. */
object TagActions {
    /** Renames [old] to [new], or merges it into [new] when that tag is in use. */
    fun rename(context: Context, old: String, new: String) { val to = TxnExtras.tag(new); if (to.isEmpty()) return; TxnExtras.rename(context, old, to); TagStore.renamed(context, old, to) }
    /** Takes [tag] off every transaction carrying it; the transactions themselves are not touched. Its limit and pin go too. */
    fun remove(context: Context, tag: String) { TxnExtras.rename(context, tag, ""); TagStore.renamed(context, tag, "") }
}
