package app.passbook.ui

/**
 * Recognisable merchants and the domain their logo comes from.
 *
 * A wrong logo is worse than none, so matching is strict and anything uncertain returns null
 * (the caller then shows the monogram tile). The rules:
 *
 *  - The payee is split into whole words; "Uberoi" never matches "uber".
 *  - The brand must be the first thing in the payee, after any payment-gateway prefix
 *    ("PAYU*SWIGGY", "WWW ZOMATO COM"). A brand word later in a name ("Rahul Zomato") is not a match.
 *  - Longer phrases win: "Amazon Pay" is tried before "Amazon".
 *  - "Open" brands are coined words (Swiggy, Flipkart); anything may follow them ("Swiggy Bangalore").
 *  - "Strict" brands are ordinary words or names (Apple, Swish, Jio). They match only when nothing
 *    follows, or when what follows is company boilerplate or a word listed for that brand
 *    ("Apple Media Services"). "Apple Mathew" is a person.
 *  - Bank strings are cut short ("MUNCHMART TECHNOLOG"), so the last word of the payee may be the
 *    beginning of the expected word.
 *  - A UPI handle ("swiggy.stores@axb") matches only on the first word before the @, and only for open brands.
 *
 * Every domain below was checked to serve an icon of at least 24px from the favicon service.
 */
object MerchantBrands {
    internal class Entry(val phrase: List<String>, val brand: Brand, val strict: Boolean, val extras: Set<String>)

    private val entries = ArrayList<Entry>()
    /** Every phrase, longest first, for [BrandFromLabel], which finds a brand anywhere in a tag or title rather than at the start of a payee. */
    internal val phrases: List<Entry> get() = entries

    internal fun words(s: String) = s.lowercase().replace("'", "").replace("’", "").split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
    private fun open(name: String, domain: String, vararg phrases: String) =
        phrases.forEach { entries += Entry(words(it), Brand(name, domain), false, emptySet()) }
    private fun strict(name: String, domain: String, phrases: List<String>, extras: String = "") =
        phrases.forEach { entries += Entry(words(it), Brand(name, domain), true, words(extras).toSet()) }

    /** Words that sit in front of the merchant in card and gateway strings. */
    private val gateway = setOf("www", "http", "https", "payu", "pay", "razorpay", "rzp", "ccavenue", "cca", "billdesk", "cashfree", "pos", "ecom", "upi", "the", "m", "s", "ms")

    /** Company boilerplate that may follow a strict brand without making it someone else. */
    internal val corporate = setOf(
        "india", "indian", "pvt", "private", "ltd", "limited", "llp", "inc", "llc", "co", "com", "in", "www",
        "technologies", "technology", "tech", "services", "service", "retail", "internet", "digital", "online",
        "payments", "payment", "stores", "store", "app", "order", "orders", "marketplace", "ecommerce", "commerce",
        "solutions", "systems", "software", "international", "bill", "subscription", "recharge",
    )

    init {
        // Food delivery and restaurants
        open("Swiggy", "swiggy.com", "swiggy", "bundl technologies")
        open("Swiggy Instamart", "instamart.in", "swiggy instamart", "swiggyinstamart", "instamart")
        open("Zomato", "zomato.com", "zomato")
        strict("Swish", "justswish.in", listOf("swish"), extras = "food foods club")
        open("Swish", "justswish.in", "munchmart technologies", "munchmart", "justswish")
        open("EatSure", "eatsure.com", "eatsure")
        open("EatClub", "eatclub.in", "eatclub")
        open("Box8", "box8.in", "box8")
        open("Behrouz Biryani", "behrouzbiryani.com", "behrouz biryani")
        open("Wow! Momo", "wowmomo.com", "wow momo", "wowmomo")
        open("Domino's", "dominos.co.in", "dominos", "jubilant foodworks")
        open("McDonald's", "mcdelivery.co.in", "mcdonalds", "mcdonald", "mcdelivery")
        open("KFC", "online.kfc.co.in", "kfc")
        open("Pizza Hut", "pizzahut.co.in", "pizza hut", "pizzahut")
        open("Burger King", "burgerking.in", "burger king", "burgerking")
        open("Starbucks", "starbucks.in", "starbucks", "tata starbucks")
        open("Third Wave Coffee", "thirdwavecoffee.in", "third wave coffee")
        open("Blue Tokai", "bluetokaicoffee.com", "blue tokai", "bluetokai")
        open("Theobroma", "theobroma.in", "theobroma")
        strict("Haldiram's", "haldirams.com", listOf("haldirams", "haldiram"), extras = "snacks food foods sweets products restaurant")
        open("magicpin", "magicpin.in", "magicpin")

        // Groceries and quick commerce
        open("Blinkit", "blinkit.com", "blinkit", "grofers", "blink commerce")
        open("Zepto", "zeptonow.com", "zepto", "zeptonow", "kiranakart technologies", "kiranakart")
        open("JioMart", "jiomart.com", "jiomart", "jio mart")
        open("DMart", "www.dmart.in", "dmart", "d mart", "avenue supermarts", "avenue e commerce")
        open("Country Delight", "countrydelight.in", "country delight", "countrydelight")
        open("Nature's Basket", "naturesbasket.co.in", "natures basket", "naturesbasket")
        open("BigBasket", "bigbasket.com", "bigbasket", "big basket", "supermarket grocery supplies")

        // Shopping
        open("Amazon Pay", "amazonpay.in", "amazon pay", "amazonpay")
        open("Amazon", "amazon.in", "amazon", "amzn")
        open("Flipkart", "flipkart.com", "flipkart")
        open("Myntra", "myntra.com", "myntra")
        open("Meesho", "meesho.com", "meesho", "fashnear technologies")
        open("Ajio", "ajio.com", "ajio")
        open("Nykaa", "nykaa.com", "nykaa", "fsn e commerce")
        open("Tata CLiQ", "tatacliq.com", "tata cliq", "tatacliq")
        open("Tata Neu", "tataneu.com", "tata neu", "tataneu")
        open("Snapdeal", "snapdeal.com", "snapdeal")
        open("FirstCry", "firstcry.com", "firstcry")
        open("Croma", "croma.com", "croma")
        open("Reliance Digital", "reliancedigital.in", "reliance digital", "reliancedigital")
        open("Vijay Sales", "vijaysales.com", "vijay sales")
        open("Decathlon", "decathlon.in", "decathlon")
        open("IKEA", "ikea.com", "ikea")
        open("Lenskart", "lenskart.com", "lenskart")
        open("Samsung", "samsung.com", "samsung")
        open("OnePlus", "oneplus.in", "oneplus")

        // Rides
        open("Uber", "uber.com", "uber")
        open("Rapido", "rapido.bike", "rapido", "roppen transportation")
        open("Namma Yatri", "nammayatri.in", "namma yatri", "nammayatri")
        // Ola is also a first name, so alone or before a word about rides only. The categoriser places Ola from its own chain list.
        // olacabs.com itself serves a 16px icon; its booking site serves the mark at 128px.
        open("Ola", "book.olacabs.com", "olacabs", "ola cabs", "ani technologies")
        strict("Ola", "book.olacabs.com", listOf("ola"), extras = "cab cabs ride rides auto autos bike bikes mobility money")

        // Travel
        open("MakeMyTrip", "makemytrip.com", "makemytrip", "make my trip")
        open("Goibibo", "goibibo.com", "goibibo")
        open("Cleartrip", "cleartrip.com", "cleartrip")
        open("ixigo", "ixigo.com", "ixigo")
        open("EaseMyTrip", "easemytrip.com", "easemytrip", "ease my trip")
        open("AbhiBus", "abhibus.com", "abhibus")
        open("ConfirmTkt", "confirmtkt.com", "confirmtkt")
        open("IndiGo", "goindigo.in", "indigo airlines", "interglobe aviation", "goindigo")
        strict("IndiGo", "goindigo.in", listOf("indigo"), extras = "airline airlines flight flights interglobe aviation")
        open("Air India", "airindia.com", "air india", "airindia")
        open("Akasa Air", "www.akasaair.com", "akasa air", "akasaair")
        open("SpiceJet", "spicejet.com", "spicejet")
        open("OYO", "oyorooms.com", "oyo rooms", "oyorooms", "oyo")
        open("Airbnb", "airbnb.co.in", "airbnb")
        open("Agoda", "agoda.com", "agoda")
        strict("Booking.com", "booking.com", listOf("booking com", "bookingcom"))
        // irctc.co.in serves a 16px icon; IRCTC's tourism site serves the same mark at 128px.
        open("IRCTC", "irctctourism.com", "irctc")

        // Telecom and broadband
        open("Airtel", "airtel.in", "airtel", "bharti airtel")
        open("Jio", "jio.com", "reliance jio", "jio platforms", "jio infocomm")
        strict("Jio", "jio.com", listOf("jio"), extras = "prepaid postpaid fiber fibre mobility mobile")
        open("Vi", "myvi.in", "vodafone idea", "vodafone")
        open("ACT Fibernet", "actcorp.in", "act fibernet", "atria convergence")

        // Streaming and entertainment
        open("Netflix", "netflix.com", "netflix")
        open("Spotify", "spotify.com", "spotify")
        open("Prime Video", "primevideo.com", "prime video", "primevideo", "amazon prime video")
        open("JioHotstar", "jiohotstar.com", "jiohotstar", "jio hotstar", "hotstar", "disney hotstar")
        open("Sony LIV", "sonyliv.com", "sonyliv", "sony liv")
        open("ZEE5", "zee5.com", "zee5")
        open("YouTube", "youtube.com", "youtube", "google youtube")
        open("JioSaavn", "jiosaavn.com", "jiosaavn")
        open("Audible", "audible.in", "audible")
        open("BookMyShow", "bookmyshow.com", "bookmyshow", "book my show", "bigtree entertainment")
        open("PVR INOX", "pvrinox.com", "pvr inox", "pvrinox", "pvr cinemas")
        strict("PVR INOX", "pvrinox.com", listOf("pvr"))
        open("PlayStation", "playstation.com", "playstation")
        strict("Steam", "steampowered.com", listOf("steam games", "steampowered", "steam purchase"))

        // App stores, software and AI
        open("Google Play", "play.google.com", "google play", "googleplay")
        open("Google One", "one.google.com", "google one")
        open("Google", "google.com", "google")
        strict("Apple", "apple.com", listOf("apple"), extras = "media music icloud itunes tv one")
        open("Apple", "apple.com", "itunes", "icloud")
        open("Microsoft", "microsoft.com", "microsoft")
        open("OpenAI", "openai.com", "openai")
        open("ChatGPT", "chatgpt.com", "chatgpt")
        open("Anthropic", "anthropic.com", "anthropic")
        strict("Claude", "claude.ai", listOf("claude ai", "claudeai"))
        open("GitHub", "github.com", "github")
        open("LinkedIn", "linkedin.com", "linkedin")
        open("Adobe", "adobe.com", "adobe")
        open("Canva", "canva.com", "canva")

        // Fuel
        open("IndianOil", "iocl.com", "indian oil", "indianoil", "iocl")
        open("Bharat Petroleum", "bharatpetroleum.in", "bharat petroleum", "bpcl")
        strict("Shell", "shell.in", listOf("shell"), extras = "petrol fuel fuels energy station")
        open("Nayara Energy", "nayaraenergy.com", "nayara energy")

        // Health and home
        open("PharmEasy", "pharmeasy.in", "pharmeasy")
        open("Tata 1mg", "1mg.com", "tata 1mg", "1mg")
        open("Apollo Pharmacy", "apollopharmacy.in", "apollo pharmacy", "apollo 24 7", "apollo247")
        open("Netmeds", "netmeds.com", "netmeds")
        open("Practo", "practo.com", "practo")
        open("cult.fit", "cult.fit", "cultfit", "cult fit", "curefit")
        open("Urban Company", "urbancompany.com", "urban company", "urbancompany", "urbanclap")
        open("NoBroker", "nobroker.in", "nobroker")

        // Money
        open("Groww", "groww.in", "groww")
        open("Zerodha", "zerodha.com", "zerodha")
        open("Upstox", "upstox.com", "upstox")
        open("Paytm", "paytm.com", "paytm", "one97 communications")
        open("PhonePe", "phonepe.com", "phonepe")
        open("CRED", "cred.club", "cred club", "dreamplug technologies")
        strict("CRED", "cred.club", listOf("cred"))
        open("ACKO", "acko.com", "acko")
        open("Policybazaar", "policybazaar.com", "policybazaar")
        open("Tata Power", "tatapower.com", "tata power")
        open("BSES", "bsesdelhi.com", "bses")

        entries.sortByDescending { it.phrase.size }   // stable: longer phrases are tried first
    }

    /** Every brand once, by name, for choosing a tag's logo by hand. */
    val all: List<Brand> by lazy { (entries.map { it.brand } + BrandFromLabel.labelOnly.map { it.brand }).distinctBy { it.name }.sortedBy { it.name.lowercase() } }
    private val named: Map<String, Brand> by lazy { all.associateBy { it.name.lowercase() } }
    fun byName(name: String?): Brand? = name?.let { named[it.trim().lowercase()] }

    /** Brands with a word that begins with what was typed ("rapi" is Rapido): those whose name begins with it first. */
    fun search(typed: String): List<Brand> {
        val q = words(typed)
        if (q.isEmpty()) return all
        val joined = q.joinToString("")
        val hits = all.filter { b -> val w = words(b.name); w.joinToString("").startsWith(joined) || (q.size == 1 && w.any { it.startsWith(joined) }) }
        return hits.sortedBy { if (words(it.name).joinToString("").startsWith(joined)) 0 else 1 }
    }

    private val openSingles: Map<String, Brand> by lazy { entries.filter { !it.strict && it.phrase.size == 1 }.associate { it.phrase[0] to it.brand } }

    fun match(payee: String?): Brand? {
        val text = payee?.trim().orEmpty()
        if (text.isEmpty()) return null
        val at = text.indexOf('@')
        // A handle: its first word that is not a gateway's ("UPI/UBER/uber.payu@hdfc" is Uber's handle, written out by a statement).
        if (at >= 0) return words(text.substring(0, at)).firstOrNull { it !in gateway }?.let { openSingles[it] }

        val tokens = words(text)
        var start = 0
        while (start < tokens.size) {
            entries.firstOrNull { fits(it, tokens, start) }?.let { return it.brand }
            if (tokens[start] !in gateway && !masked(tokens[start])) return cutShort(tokens.drop(start))
            start++
        }
        return null
    }

    /**
     * A bank that cuts payees to a dozen characters can cut inside a brand's only word ("MAKEMYTR"). A payee that is that one word,
     * of eight letters or more, and the beginning of exactly one open brand's single-word name, is that brand. Anything shorter,
     * followed by more words, or the start of more than one brand is left alone.
     */
    private fun cutShort(rest: List<String>): Brand? {
        val t = rest.singleOrNull()?.takeIf { it.length >= 8 && it.all(Char::isLetter) } ?: return null
        return entries.filter { !it.strict && it.phrase.size == 1 && it.phrase[0].length > t.length && it.phrase[0].startsWith(t) }.map { it.brand }.distinct().singleOrNull()
    }

    /** A card number as banks print it, partly hidden ("4521xxxxxxxx1234", "xx1234"): it stands in front of the merchant in card strings. */
    private fun masked(t: String) = t.length >= 4 && 'x' in t && t.all { it == 'x' || it.isDigit() } && t.any(Char::isDigit)

    private fun fits(e: Entry, tokens: List<String>, start: Int): Boolean {
        val rest = tokens.size - start
        if (rest < 1) return false
        for (i in e.phrase.indices) {
            val t = tokens.getOrNull(start + i) ?: return false
            if (t == e.phrase[i]) continue
            // The payee may end mid-word, but never inside the first word of the phrase.
            val cut = i > 0 && start + i == tokens.lastIndex && t.length >= 4 && e.phrase[i].startsWith(t)
            return cut
        }
        if (!e.strict) return true
        val tail = tokens.subList(start + e.phrase.size, tokens.size)
        return tail.withIndex().all { (i, t) ->
            t in corporate || t in e.extras || t.all(Char::isDigit) ||
                (i == tail.lastIndex && t.length >= 4 && (corporate.any { it.startsWith(t) } || e.extras.any { it.startsWith(t) }))
        }
    }
}
