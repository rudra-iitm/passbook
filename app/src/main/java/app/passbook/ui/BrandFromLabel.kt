package app.passbook.ui

import java.util.concurrent.ConcurrentHashMap

/**
 * The brand a tag or a title names ("Rapido", "Swiggy dinner", "Airtel recharge"), from the same table that names payees
 * ([MerchantBrands]). A payment to a stranger (a ride paid to the driver by UPI) has no logo of its own; once the owner tags it
 * "Rapido", the row can show Rapido's.
 *
 * Unlike a payee, a label may name the brand anywhere in it, but only as whole words, case and punctuation aside ("Ola" is not in
 * "Kolkata", "Rapid" is not "Rapido"). A brand that is an ordinary word or name (Apple, Ola, Jio, Vi: a strict entry) counts only
 * when every other word of the label is company boilerplate or a word listed for that brand ("Ola auto", "Jio recharge"; not "Apple
 * pie"). A phrase inside a longer one gives way to it ("Amazon Prime Video" is Prime Video). If what is left names more than one
 * brand ("Swiggy and Zomato"), the label names none: a wrong logo is worse than none.
 *
 * Pure, and remembered per label, so a list of hundreds of rows asks for each tag once.
 */
object BrandFromLabel {
    /** Phrases a label may use that a payee may not: "Vi" alone is the telecom company in a tag, but a payee called "Vi" is a person. */
    internal val labelOnly: List<MerchantBrands.Entry> = listOf(
        MerchantBrands.Entry(listOf("vi"), Brand("Vi", "myvi.in"), strict = true, extras = MerchantBrands.words("prepaid postpaid mobile recharge bill").toSet()),
    )

    private object None
    private val memo = ConcurrentHashMap<String, Any>()

    fun of(label: String?): Brand? {
        if (label.isNullOrBlank()) return null
        val tokens = MerchantBrands.words(label)
        if (tokens.isEmpty()) return null
        val key = tokens.joinToString(" ")
        val hit = memo[key] ?: (find(tokens) ?: None).also { if (memo.size < 4096) memo[key] = it }
        return hit as? Brand
    }

    private class Hit(val at: Int, val size: Int, val brand: Brand)

    private fun find(tokens: List<String>): Brand? {
        val hits = ArrayList<Hit>()
        for (e in MerchantBrands.phrases + labelOnly) {
            val n = e.phrase.size
            for (at in 0..tokens.size - n) {
                if ((0 until n).any { tokens[at + it] != e.phrase[it] }) continue
                if (e.strict) {
                    val others = tokens.filterIndexed { i, _ -> i < at || i >= at + n }
                    if (!others.all { it in MerchantBrands.corporate || it in e.extras || it.all(Char::isDigit) }) continue
                }
                hits += Hit(at, n, e.brand)
            }
        }
        // A phrase lying inside a longer one that was also found is part of that one.
        val kept = hits.filter { h -> hits.none { o -> o.size > h.size && o.at <= h.at && h.at + h.size <= o.at + o.size } }
        return kept.map { it.brand }.distinctBy { it.name }.singleOrNull()
    }
}

/** How a brand looks when its logo cannot be shown: its initials in its own colour, where the brand has a well-known one. */
object BrandLook {
    /** Brand colours as ARGB. Only colours that read on both the light and the dark page; a black or navy mark keeps its name's hue. */
    private val colours: Map<String, Long> = mapOf(
        "Rapido" to 0xFFF9C935, "Swiggy" to 0xFFFC8019, "Swiggy Instamart" to 0xFFFC8019, "Zomato" to 0xFFE23744, "Netflix" to 0xFFE50914,
        "Airtel" to 0xFFE40000, "Blinkit" to 0xFFF8CB46, "Zepto" to 0xFF7B2CBF, "BigBasket" to 0xFF84C225, "Amazon" to 0xFFFF9900,
        "Flipkart" to 0xFF2874F0, "Myntra" to 0xFFFF3F6C, "PhonePe" to 0xFF7B3FC4, "Paytm" to 0xFF00BAF2, "Spotify" to 0xFF1DB954,
        "Namma Yatri" to 0xFFFCC32C, "BookMyShow" to 0xFFF84464, "MakeMyTrip" to 0xFFE9332A,
        "JioMart" to 0xFF0A8CF0, "Vi" to 0xFFEE2A54, "Uber" to 0xFF5B5B5B, "Ola" to 0xFF9ACD32,
    )

    fun colour(brand: Brand?): Long? = brand?.let { colours[it.name] }

    /** The letters a tile shows for [name]: the first letter of each of its first two words. */
    fun initials(name: String): String = name.trim().split(" ").filter { it.isNotEmpty() }.take(2).joinToString("") { it.first().uppercase() }.ifEmpty { "?" }
}
