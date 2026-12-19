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
     * word and at least eight letters in, is that longer payee. Returns each key's final key.
     */
    fun merge(keys: Set<String>): Map<String, String> {
        val out = HashMap<String, String>()
        for (k in keys) {
            val longer = if (k.length < 8) emptyList() else keys.filter { it.length > k.length && it.startsWith(k) && it[k.length] != ' ' }
            out[k] = longer.singleOrNull() ?: k
        }
        // A cut-off key may point at another cut-off key; follow to the end.
        return out.mapValues { (_, v) -> var x = v; var hops = 0; while (out[x] != null && out[x] != x && hops++ < 4) x = out.getValue(x); x }
    }
}

/** For each key, the one longer key that begins with it as whole words ("kots" and "kots renting"), when there is exactly one. */
internal fun longerForms(keys: Set<String>): Map<String, String> =
    keys.mapNotNull { k -> keys.filter { it.length > k.length && it.startsWith("$k ") }.singleOrNull()?.let { k to it } }.toMap()

/**
 * Decides every transaction's category from everything known about its payee, not from one email at a time.
 *
 * A language model reads each email on its own, so the same shop comes back as "Groceries" on Monday and "Shopping" on Friday.
 * Here the payments are first grouped by payee ([PayeeKey]) and direction, and one answer is chosen for the group, from the
 * strongest evidence there is. In order:
 *  0. what the owner has already said about this payee, under any spelling of its name;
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
    class Item(val payeeRaw: String?, val payee: String?, val outgoing: Boolean, val category: String?, val readBy: String, val locked: Boolean = false, val amountMinor: Long = 0)

    /** [source] is stored with the transaction and shown to the owner. [unsettled]: the evidence disagreed or there was none. */
    data class Decision(val category: String?, val source: String?, val payee: String?, val key: String?, val unsettled: Boolean)

    /** What a reader says of a payment to a name it does not know. */
    const val PEOPLE = "People"
    /** Only the owner knows who is family or a friend, so no reader or rule ever chooses this; a reading that says it means [PEOPLE]. */
    const val FRIENDS = "Family and friends"
    /** Above this usual amount a payee is left for the owner to place, whatever the judge said. */
    const val JUDGE_CAP_MINOR = 1_000_000L
    val judgeBarred = setOf("Fees and charges", "Card payment", "Investment")
    /**
     * Categories that take a payment out of spending, which only the money can show: a debit paired with the card it paid, a
     * statement's total, a fund's allotment. A reader's vote for one is not counted; the matching in [Ingest], the merchant
     * table (CRED, a broker) and the owner can still set them.
     */
    val moneyDecides = setOf("Card payment", "Investment")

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

    /**
     * Chains, utilities and services known by name, with no logo to show for them. A payee is one of these when its name begins
     * with the phrase, whole words only, after any gateway prefix has been dropped by [PayeeKey].
     */
    private val chains: List<Pair<List<String>, String>> = buildList {
        fun put(category: String, vararg names: String) { for (n in names) add(n.split(' ') to category) }
        put("Groceries", "bigbasket", "big basket", "reliance fresh", "reliance smart", "more supermarket", "spencers", "star bazaar", "big bazaar", "lulu hypermarket", "ratnadeep", "nilgiris", "licious", "freshtohome", "fresh to home", "milkbasket", "dunzo", "heritage fresh", "vishal mega mart", "smart bazaar")
        put("Eating out", "cafe coffee day", "chaayos", "chai point", "subway", "barbeque nation", "taco bell", "baskin robbins", "naturals ice cream", "faasos", "rebel foods", "biryani by kilo", "a2b", "adyar ananda bhavan", "saravana bhavan", "mtr", "paradise biryani", "bikanervala", "chaipoint", "dunkin")
        put("Transport", "hindustan petroleum", "hpcl", "ola", "ani technologies", "blusmart", "bmtc", "best undertaking", "dmrc", "delhi metro", "bmrcl", "namma metro", "mumbai metro", "hyderabad metro", "chennai metro", "kochi metro", "netc fastag", "fastag", "paytm fastag", "yulu", "bounce", "zoomcar", "revv")
        put("Travel", "irctc", "indian railways", "redbus", "yatra", "vistara", "air india express", "treebo", "fabhotels", "taj hotels", "marriott", "ksrtc", "msrtc", "tsrtc", "apsrtc")
        put("Bills", "bescom", "tneb", "tangedco", "msedcl", "mahadiscom", "bses", "bses rajdhani", "bses yamuna", "adani electricity", "torrent power", "cesc", "kseb", "tsspdcl", "apspdcl", "uppcl", "pspcl", "dhbvn", "jvvnl", "mahanagar gas", "indraprastha gas", "gujarat gas", "bharat gas", "hp gas", "indane", "bsnl", "mtnl", "hathway", "excitel", "tata play", "dish tv", "airtel digital tv", "d2h", "bwssb", "delhi jal board", "lic", "lic of india", "life insurance corporation", "hdfc life", "icici prudential", "sbi life", "max life", "star health", "niva bupa", "care health", "hdfc ergo", "icici lombard", "bajaj allianz", "digit insurance", "go digit")
        put("Health", "apollo hospitals", "fortis", "manipal hospitals", "max healthcare", "narayana health", "aster", "medplus", "wellness forever", "thyrocare", "dr lal pathlabs", "lal pathlabs", "metropolis", "healthians", "truemeds", "frank ross", "guardian pharmacy")
        put("Shopping", "zara", "h m", "uniqlo", "westside", "pantaloons", "lifestyle", "shoppers stop", "max fashion", "reliance trends", "bata", "nike", "adidas", "puma", "titan", "tanishq", "pepperfry", "urban ladder", "home centre", "miniso", "mr diy", "fabindia", "biba", "levis", "marks spencer", "boat lifestyle", "purplle", "mamaearth", "bewakoof", "the souled store", "caratlane")
        put("Subscriptions", "zoho", "notion", "dropbox", "hostinger", "godaddy", "amazon web services", "aws", "google cloud", "digitalocean", "cloudflare", "figma", "slack", "zoom", "atlassian", "jetbrains", "medium", "substack", "the hindu", "times prime", "kuku fm", "pocket fm", "duolingo", "headspace", "tinder", "bumble")
        put("Entertainment", "cinepolis", "miraj cinemas", "wonderla", "imagicaa", "smaaash", "timezone", "district by zomato", "paytm insider", "insider in")
        put("Investment", "indmoney", "kuvera", "coin by zerodha", "smallcase", "paytm money", "angel one", "icici direct", "hdfc securities", "kotak securities", "5paisa", "dhan", "nps trust", "cams", "kfintech", "bse star mf", "nse clearing", "indian clearing corporation", "indian clearing corp")
        put("Fees and charges", "nsdl", "income tax", "gst payment", "passport seva", "parivahan", "mca21")
    }.sortedByDescending { it.first.size }

    private val company = setOf("india", "cabs", "mobility", "money", "electric", "limited", "ltd", "store", "stores", "technologies", "corporation", "payments", "bill", "recharge", "premium", "insurance", "retail", "online")

    internal fun fromChains(key: String, outgoing: Boolean, alone: Boolean = true): String? {
        if (!outgoing) return null
        val w = key.split(' ')
        // A short single word ("ola", "lic") is also a first name or a set of initials, so it counts only alone or before a company word.
        // [alone] false: not alone either. Money paid to "Dhan" is most likely paid to the broker; money that comes from "Dhan" may
        // as well come from a person, and the caller that asks about money coming in wants more than the bare word.
        return chains.firstOrNull { (phrase, _) -> phrase.size <= w.size && phrase.indices.all { phrase[it] == w[it] } &&
            (phrase.size > 1 || phrase[0].length > 4 || (if (w.size == 1) alone else w[1] in company)) }?.second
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

    /** First words too common to say two payees are related: honorifics, place words, banks and payment apps. */
    private val commonFirst = setOf("paytm", "phonepe", "the", "new", "sri", "shri", "shree", "om", "jai", "maa", "sai", "my", "india", "indian", "bharat",
        "national", "state", "city", "royal", "super", "star", "global", "best", "first", "bank", "sbi", "hdfc", "icici", "axis", "kotak", "canara", "gpay", "bharatpe")

    /** Two keys are one payee written two ways when one is the other with more letters run on ("swiggy", "swiggyinstamart"). */
    internal fun samePayee(a: String, b: String): Boolean {
        val (short, long) = if (a.length <= b.length) a to b else b to a
        return short == long || (long.startsWith(short) && long[short.length] != ' ')
    }

    /**
     * The category the owner's own choices point to for [key]: at least two other payees they filed whose names begin with the same
     * telling first word (four letters or more, no digits, not a common word), every one of them under the same category. Never a
     * category the money decides ([moneyDecides]). Null when they disagree or there are not two.
     */
    internal fun learned(key: String, outgoing: Boolean, owner: Map<String, String>): String? {
        val first = key.substringBefore(' ')
        if (first.length < 4 || first.any(Char::isDigit) || first in commonFirst) return null
        val dir = if (outgoing) "out|" else "in|"
        val near = owner.filterKeys { k -> k.startsWith(dir) && k.removePrefix(dir).let { it.substringBefore(' ') == first && !samePayee(it, key) } }
        // A payee filed under two spellings counts once: the shorter is dropped when a longer one runs on from it.
        val names = near.keys.map { it.removePrefix(dir) }
        val distinct = names.filter { n -> names.none { o -> o != n && o.length > n.length && samePayee(o, n) } }
        if (distinct.size < 2) return null
        return near.values.toSet().singleOrNull()?.takeIf { it !in moneyDecides && it !in judgeBarred }
    }

    /**
     * [guesses]: stored answers from the payee judge, by `out|key` or `in|key`; a null value means the judge was asked and could
     * not say. [allowedOut] and [allowedIn] are the category names a reader may give for each direction. [owner]: the owner's
     * own choices, by the same `out|key` form, as category names; any category is allowed there.
     */
    fun decide(items: List<Item>, guesses: Map<String, String?>, allowedOut: List<String>, allowedIn: List<String>, owner: Map<String, String> = emptyMap()): List<Decision> {
        val firstKeys = items.map { PayeeKey.of(it.payeeRaw ?: it.payee) }
        val final = PayeeKey.merge(firstKeys.filterNotNull().toSet())
        val keys = firstKeys.map { it?.let(final::getValue) }
        val out = arrayOfNulls<Decision>(items.size)
        items.indices.groupBy { i -> keys[i]?.let { (if (items[i].outgoing) "out|" else "in|") + it } }.forEach { (group, at) ->
            val members = at.map { items[it] }
            if (group == null) {
                // No payee at all: nothing to pool, so each keeps what its reader said.
                at.forEach { i -> val said = if (items[i].locked) items[i].category else items[i].category?.let { if (it == FRIENDS) PEOPLE else it }?.takeIf { it !in moneyDecides }; out[i] = Decision(said, said?.let { _ -> items[i].readBy }, items[i].payee, null, said == null && !items[i].locked) }
                return@forEach
            }
            val outgoing = members.first().outgoing
            val key = group.substringAfter('|')
            val allowed = if (outgoing) allowedOut else allowedIn
            val name = display(members)
            val free = members.filter { !it.locked }
            val votes = free.mapNotNull { (if (it.category == FRIENDS) PEOPLE else it.category)?.takeIf { c -> c in allowed && c !in moneyDecides } }.groupingBy { it }.eachCount()
            val top = votes.maxWithOrNull(compareBy<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            val agreed = top != null && top.value >= 2 && top.value * 10 >= votes.values.sum() * 6
            val merchant = (members.firstNotNullOfOrNull { it.payeeRaw?.let { r -> fromMerchant(r, outgoing) } } ?: fromChains(key, outgoing))?.takeIf { it in allowed }
            // What the owner said about this payee, under any spelling of it, comes before everything.
            val yours = owner[group]
            val word = fromWords(key, outgoing)?.takeIf { it in allowed }
            // Other payees the owner filed that share this one's first word, all under one category ("Sharma Dairy" and "Sharma
            // Sweets" both under Groceries) say where a new "Sharma Stores" goes. Only for a payee the owner has not filed.
            val learned = if (yours != null) null else learned(key, outgoing, owner)?.takeIf { it in allowed }
            // The judge works from a name alone, so it is trusted only where being wrong is cheap: payees usually paid under
            // ₹10,000, and never for categories the money itself decides (a card bill, an investment) or that a name cannot show (a fee).
            val usual = members.map { kotlin.math.abs(it.amountMinor) }.sorted().let { it[it.size / 2] }
            val guess = guesses[group]?.takeIf { it in allowed && it !in judgeBarred && usual < JUDGE_CAP_MINOR }
            val (category, source, unsettled) = when {
                yours != null -> Triple(yours, "you", false)
                merchant != null -> Triple(merchant, "merchant", false)
                agreed && !(top.key == PEOPLE && word != null) -> Triple(top.key, null, false)
                learned != null -> Triple(learned, "learned", false)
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
        // A payee nothing placed, whose name is the beginning of exactly one fuller name that was placed ("Kots", and "Kots Renting"
        // filed under Rent), is the same payee written short, and takes that category. Only an empty decision is filled this way.
        val placed = HashMap<String, String>()
        items.indices.forEach { i -> val d = out[i]!!; if (d.key != null && d.category != null && !d.unsettled) placed.putIfAbsent((if (items[i].outgoing) "out|" else "in|") + d.key, d.category) }
        val fuller = longerForms(out.mapNotNull { it!!.key }.toSet())
        items.indices.forEach { i ->
            val d = out[i]!!
            if (d.category == null && d.key != null && !items[i].locked) {
                val dir = if (items[i].outgoing) "out|" else "in|"
                val from = fuller[d.key]?.let { placed[dir + it] }?.takeIf { it in (if (items[i].outgoing) allowedOut else allowedIn) }
                if (from != null) out[i] = d.copy(category = from, source = "payee", unsettled = false)
            }
        }
        return out.map { it!! }
    }
}
