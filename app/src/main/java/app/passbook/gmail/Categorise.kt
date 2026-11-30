package app.passbook.gmail

import app.passbook.ui.MerchantBrands

/**
 * One name for one payee. A bank alert writes "Cafe Aroma", the statement writes "CAFE AROMA PVT LTD" and a card string
 * "PAYU*CAFE AROMA 4471"; all three are the same place and must share a category and a display name.
 */
object PayeeKey {
    private val gateway = setOf("www", "http", "https", "payu", "razorpay", "rzp", "ccavenue", "cca", "billdesk", "cashfree", "pos", "ecom", "upi", "ms", "mr", "mrs", "shri", "smt")
    private val boilerplate = setOf("pvt", "private", "ltd", "limited", "llp", "inc", "llc", "co", "com", "in")

    fun words(raw: String): List<String> {
        val handle = raw.substringBefore('@')   // a UPI handle names the payee before the @; after it is only the bank
        val all = handle.lowercase().replace("'", "").replace("’", "").split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
        // Long runs of digits are terminal or order numbers, different on every payment.
        val kept = all.dropWhile { it in gateway }.filter { !(it.length >= 4 && it.all(Char::isDigit)) }.dropLastWhile { it in boilerplate }
        return kept.ifEmpty { all }
    }

    fun of(raw: String?): String? = raw?.let { words(it).joinToString(" ") }?.takeIf { it.length >= 2 }

    /**
     * Bank strings are cut short ("MUNCHMART TECHNOLOG"). A key that is the beginning of exactly one longer key, breaking inside a
     * word and at least ten letters in, is that longer payee. Returns each key's final key.
     */
    fun merge(keys: Set<String>): Map<String, String> {
        val out = HashMap<String, String>()
        for (k in keys) {
            val longer = if (k.length < 10) emptyList() else keys.filter { it.length > k.length && it.startsWith(k) && it[k.length] != ' ' }
            out[k] = longer.singleOrNull() ?: k
        }
        // A cut-off key may point at another cut-off key; follow to the end.
        return out.mapValues { (_, v) -> var x = v; var hops = 0; while (out[x] != null && out[x] != x && hops++ < 4) x = out.getValue(x); x }
    }
}

/**
 * Decides every transaction's category from everything known about its payee, not from one email at a time.
 *
 * A language model reads each email on its own, so the same shop comes back as "Groceries" on Monday and "Shopping" on Friday.
 * Here the payments are first grouped by payee ([PayeeKey]) and direction, and one answer is chosen for the group, from the
 * strongest evidence there is. In order:
 *  1. a merchant in the app's own table (Swiggy is eating out, whatever a model said);
 *  2. what the readers said, when at least two readings agree and they are 60% or more of the group;
 *  3. a telling word in the name ("pharmacy", "petrol", "salary"), where the readers gave nothing firm;
 *  4. a stored answer from the payee judge ([app.passbook.ai.PayeeJudge]: Gemini Nano on the phone, asked once per payee);
 *  5. the single or most common reading, marked as unsettled so the judge is asked about it.
 * "People" is what a reader says about any payment to a name it does not know, so it gives way to a merchant or a telling
 * word. "Family and friends" is never chosen here: who is family is for the owner to say, and a stored reading that says it
 * is taken as "People". Pure Kotlin: no clock, no storage, no model.
 */
object Categoriser {
    /** [locked]: already settled by the money itself (own transfer, fund purchase, card payment) and never touched here. */
    class Item(val payeeRaw: String?, val payee: String?, val outgoing: Boolean, val category: String?, val readBy: String, val locked: Boolean = false)

    /** [source] is stored with the transaction and shown to the owner. [unsettled]: the evidence disagreed or there was none. */
    data class Decision(val category: String?, val source: String?, val payee: String?, val key: String?, val unsettled: Boolean)

    /** What a reader says of a payment to a name it does not know. */
    const val PEOPLE = "People"
    /** Only the owner knows who is family or a friend, so no reader or rule ever chooses this; a reading that says it means [PEOPLE]. */
    const val FRIENDS = "Family and friends"

    private val brandCategory: Map<String, String> = buildMap {
        fun put(category: String, vararg brands: String) { for (b in brands) this[b] = category }
        put("Eating out", "Swiggy", "Zomato", "Swish", "EatSure", "EatClub", "Box8", "Behrouz Biryani", "Wow! Momo", "Domino's", "McDonald's", "KFC", "Pizza Hut", "Burger King", "Starbucks", "Third Wave Coffee", "Blue Tokai", "Theobroma", "Haldiram's", "magicpin")
        put("Groceries", "Swiggy Instamart", "Blinkit", "Zepto", "JioMart", "DMart", "Country Delight", "Nature's Basket")
        put("Shopping", "Amazon", "Flipkart", "Myntra", "Meesho", "Ajio", "Nykaa", "Tata CLiQ", "Tata Neu", "Snapdeal", "FirstCry", "Croma", "Reliance Digital", "Vijay Sales", "Decathlon", "IKEA", "Lenskart", "Samsung", "OnePlus")
        put("Transport", "Uber", "Rapido", "Namma Yatri", "IndianOil", "Bharat Petroleum", "Shell", "Nayara Energy")
        put("Travel", "MakeMyTrip", "Goibibo", "Cleartrip", "ixigo", "EaseMyTrip", "AbhiBus", "ConfirmTkt", "IndiGo", "Air India", "Akasa Air", "SpiceJet", "OYO", "Airbnb", "Agoda", "Booking.com")
        put("Bills", "Airtel", "Jio", "Vi", "ACT Fibernet", "Tata Power")
        put("Subscriptions", "Netflix", "Spotify", "Prime Video", "JioHotstar", "Sony LIV", "ZEE5", "YouTube", "JioSaavn", "Audible", "Google One", "Apple", "Microsoft", "OpenAI", "ChatGPT", "Anthropic", "Claude", "GitHub", "LinkedIn", "Adobe", "Canva")
        put("Entertainment", "BookMyShow", "PVR INOX", "PlayStation", "Steam", "Google Play")
        put("Health", "PharmEasy", "Tata 1mg", "Apollo Pharmacy", "Netmeds", "Practo", "cult.fit")
        put("Investment", "Groww", "Zerodha", "Upstox")
        put("Card payment", "CRED")
    }

    /** Words that say what a place sells. Whole words only; the first list that has one of the payee's words wins. */
    private val telling: List<Pair<String, Set<String>>> = listOf(
        "Health" to setOf("pharmacy", "pharma", "pharmacies", "medical", "medicals", "medicos", "chemist", "chemists", "hospital", "hospitals", "clinic", "clinics", "diagnostic", "diagnostics", "dental", "labs", "pathology", "nursing"),
        "Transport" to setOf("petrol", "petroleum", "fuel", "fuels", "metro", "parking", "fastag", "toll", "cabs", "taxi", "autos", "travels"),
        "Groceries" to setOf("kirana", "provision", "provisions", "supermarket", "supermarkets", "grocery", "groceries", "grocers", "mart", "dairy", "vegetables", "vegetable", "fruits", "fruit", "departmental", "superstore", "hypermarket"),
        "Eating out" to setOf("restaurant", "restaurants", "cafe", "cafes", "kitchen", "kitchens", "bakery", "bakers", "dhaba", "biryani", "sweets", "hotel", "canteen", "juice", "tea", "chai", "coffee", "pizza", "bar", "mess", "tiffin", "tiffins", "foods", "eatery", "bistro", "diner", "momos", "chaat", "caterers"),
        "Bills" to setOf("electricity", "broadband", "recharge", "bescom", "discom", "gas", "water", "postpaid", "prepaid", "dth", "insurance", "telecom"),
        "Entertainment" to setOf("cinema", "cinemas", "movies", "multiplex", "gaming", "games"),
        "Travel" to setOf("airlines", "airways", "railway", "railways", "irctc", "resort", "resorts"),
        "Shopping" to setOf("store", "stores", "fashion", "fashions", "garments", "textiles", "electronics", "footwear", "jewellers", "jewellery", "emporium", "boutique", "mobiles", "opticals", "furniture", "stationery", "stationers", "bookstore", "books"),
        "Rent" to setOf("rent", "landlord"),
        "Fees and charges" to setOf("charges", "fee", "fees", "penalty", "gst"),
    )
    private val tellingIn: List<Pair<String, Set<String>>> = listOf(
        "Salary" to setOf("salary", "payroll", "stipend"),
        "Refund" to setOf("refund", "refunds", "reversal", "cashback", "chargeback"),
        "Other income" to setOf("interest", "dividend"),
    )

    internal fun fromMerchant(raw: String, outgoing: Boolean): String? = MerchantBrands.match(raw)?.let { brandCategory[it.name] }?.let { c ->
        // Money back from a shop is a refund; money back from a broker is proceeds, which the table cannot name.
        if (outgoing) c else if (c == "Investment" || c == "Card payment") null else "Refund"
    }

    internal fun fromWords(key: String, outgoing: Boolean): String? {
        val w = key.split(' ').toSet()
        return (if (outgoing) telling else tellingIn).firstOrNull { (_, words) -> words.any { it in w } }?.first
    }

    private fun display(members: List<Item>): String? {
        // The reading a person would write: mixed case if any reader gave one, and the commonest of those.
        val names = members.mapNotNull { it.payee?.trim()?.takeIf(String::isNotEmpty) }
        val mixed = names.filter { n -> n.any(Char::isLowerCase) }
        return (mixed.ifEmpty { names }).groupingBy { it }.eachCount().maxWithOrNull(compareBy<Map.Entry<String, Int>> { it.value }.thenBy { it.key.length })?.key?.let(Readers::tidy)
    }

    /**
     * [guesses]: stored answers from the payee judge, by `out|key` or `in|key`; a null value means the judge was asked and could
     * not say. [allowedOut] and [allowedIn] are the category names a reader may give for each direction.
     */
    fun decide(items: List<Item>, guesses: Map<String, String?>, allowedOut: List<String>, allowedIn: List<String>): List<Decision> {
        val firstKeys = items.map { PayeeKey.of(it.payeeRaw ?: it.payee) }
        val final = PayeeKey.merge(firstKeys.filterNotNull().toSet())
        val keys = firstKeys.map { it?.let(final::getValue) }
        val out = arrayOfNulls<Decision>(items.size)
        items.indices.groupBy { i -> keys[i]?.let { (if (items[i].outgoing) "out|" else "in|") + it } }.forEach { (group, at) ->
            val members = at.map { items[it] }
            if (group == null) {
                // No payee at all: nothing to pool, so each keeps what its reader said.
                at.forEach { i -> val said = if (items[i].category == FRIENDS && !items[i].locked) PEOPLE else items[i].category; out[i] = Decision(said, said?.let { _ -> items[i].readBy }, items[i].payee, null, said == null && !items[i].locked) }
                return@forEach
            }
            val outgoing = members.first().outgoing
            val key = group.substringAfter('|')
            val allowed = if (outgoing) allowedOut else allowedIn
            val name = display(members)
            val free = members.filter { !it.locked }
            val votes = free.mapNotNull { (if (it.category == FRIENDS) PEOPLE else it.category)?.takeIf { c -> c in allowed } }.groupingBy { it }.eachCount()
            val top = votes.maxWithOrNull(compareBy<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            val agreed = top != null && top.value >= 2 && top.value * 10 >= votes.values.sum() * 6
            val merchant = members.firstNotNullOfOrNull { it.payeeRaw?.let { r -> fromMerchant(r, outgoing) } }?.takeIf { it in allowed }
            val word = fromWords(key, outgoing)?.takeIf { it in allowed }
            val guess = guesses[group]?.takeIf { it in allowed }
            val (category, source, unsettled) = when {
                merchant != null -> Triple(merchant, "merchant", false)
                agreed && !(top!!.key == PEOPLE && word != null) -> Triple(top.key, null, false)
                // A telling word settles a payee no reader placed, one read only as "a person", or one the readers split on.
                word != null && (top == null || top.key == PEOPLE || votes.size > 1) -> Triple(word, "name", false)
                guess != null -> Triple(guess, "judge", false)
                top != null -> Triple(top.key, null, votes.size > 1)
                else -> Triple(null, null, true)
            }
            at.forEach { i ->
                val it = items[i]
                out[i] = if (it.locked) Decision(it.category, it.readBy, name ?: it.payee, key, false)
                // A group of one that its own reader settled keeps that reader's name as the source.
                else Decision(category, if (category == null) null else source ?: (if (it.category == category || (it.category == FRIENDS && category == PEOPLE)) it.readBy else "payee"), name ?: it.payee, key, unsettled)
            }
        }
        return out.map { it!! }
    }
}
