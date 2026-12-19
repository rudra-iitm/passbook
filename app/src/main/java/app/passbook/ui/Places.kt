package app.passbook.ui

/**
 * Every row on the Profile and Settings pages. Profile is "your money, organised": the places your money is kept and read.
 * Settings is "how the app behaves". Each has one glyph of its own, so no page shows the same icon twice.
 */
enum class Place(val title: String, val glyph: Glyph, val route: String? = null) {
    // Profile
    Accounts("Accounts", Glyph.Bank), Cards("Cards", Glyph.CardIcon), Investments("Investments", Glyph.Chart), Bills("Bills", Glyph.Receipt),
    Budget("Budget", Glyph.Wallet), Goals("Goals", Glyph.Target),
    Recurring("Regular money", Glyph.History), Owed("Owed to you", Glyph.Hourglass), Tax("Tax year", Glyph.Calendar), Tags("Tags", Glyph.Tag),
    Categories("Categories", Glyph.Filter, "categories"),
    Payees("Payees", Glyph.Store), Ask("Ask Passbook", Glyph.Ask, "ask"), Routines("Routines", Glyph.Clock, "routines"),
    Statements("Statements", Glyph.Doc), Documents("Documents", Glyph.Copy),
    // The rest of what organises the money, one tap down, so Profile itself stays short.
    More("More", Glyph.Grid, "profile/more"),
    Settings("Settings", Glyph.Gear),
    // Settings
    Appearance("Appearance", Glyph.Contrast),
    Lock("App lock", Glyph.Lock), Notices("Notifications", Glyph.Bell),
    Gmail(PlaceWords.GMAIL, Glyph.Mail), Reader("Gemini", Glyph.Ask),
    Backup("Backup", Glyph.Archive), Wipe("Delete all my data", Glyph.Trash),
    Version("Version", Glyph.Info),
    Policy("Privacy policy", Glyph.Doc), Stages("Sync stages (developer preview)", Glyph.Clock),
}

/** A short heading and the rows under it, drawn as one card. A blank heading draws the card alone. */
data class PlaceGroup(val title: String, val places: List<Place>)

/** Which rows each page lists, and in what order. Plain Kotlin, so the split is tested. */
object Places {
    // Investments and Bills have tabs of their own and Ask has the orb, so Profile keeps what has no other way in.
    fun profile(): List<PlaceGroup> = listOf(
        PlaceGroup("Money", listOf(Place.Accounts, Place.Cards, Place.Budget, Place.Goals)),
        PlaceGroup("", listOf(Place.More, Place.Settings)),
    )

    /**
     * Where a page opens from search ("Backup", "tax"): every word typed begins a word of its title. A row that is a switch or a
     * sheet in Settings opens Settings. The developer's preview is never offered. Pure.
     */
    fun search(text: String): List<Pair<Place, String>> {
        val words = text.lowercase().split(' ').filter { it.isNotBlank() }
        if (words.isEmpty() || words.sumOf { it.length } < 3) return emptyList()
        return Place.entries.filter { p -> p != Place.Stages && words.all { w -> p.title.lowercase().split(' ', '(', ')').any { it.startsWith(w) } } }
            .map { it to openAt(it) }
    }

    /** The route a place opens at. */
    fun openAt(p: Place): String = p.route ?: when (p) {
        Place.Investments -> Tab.Invest.route; Place.Bills -> Tab.Bills.route; Place.Recurring -> "recurring"
        Place.Gmail -> SourcesRoute.ROUTE; Place.Reader -> "reader"; Place.Backup -> "backup"; Place.Settings -> "settings"
        Place.Accounts, Place.Cards, Place.Budget, Place.Goals, Place.Owed, Place.Tax, Place.Tags, Place.Payees, Place.Statements, Place.Documents -> p.name.lowercase()
        else -> "settings"
    }

    /** The More page: planning, sorting and checking, each a group of its own. */
    fun more(): List<PlaceGroup> = listOf(
        PlaceGroup("Plan ahead", listOf(Place.Recurring, Place.Owed, Place.Tax)),
        PlaceGroup("Sort it", listOf(Place.Categories, Place.Tags, Place.Payees, Place.Routines)),
        PlaceGroup("Check it", listOf(Place.Statements, Place.Documents)),
    )

    /**
     * [demo]: sample data is open. The rows are the same there, so nothing looks missing: "Delete all my data" stays last in its group
     * and on sample data explains itself instead of deleting ([Wipe.offered]).
     * [debuggable]: the stage-by-stage preview is a developer's tool with test chips, listed only in a debuggable build.
     * [policy]: the privacy policy has a web address to open ([Support.POLICY_URL]); until it is hosted the row is not listed.
     */
    fun settings(debuggable: Boolean, demo: Boolean, policy: Boolean = Support.POLICY_URL.isNotEmpty()): List<PlaceGroup> = listOf(
        PlaceGroup("Look", listOf(Place.Appearance)),
        PlaceGroup("Security and alerts", listOf(Place.Lock, Place.Notices)),
        // Gemini is one setting, its key: with a key Gemini reads mail and statements and answers questions; without one the phone does.
        PlaceGroup("Connected accounts", listOf(Place.Gmail, Place.Reader)),
        PlaceGroup("Your data", listOf(Place.Backup, Place.Wipe)),
        PlaceGroup("About", listOfNotNull(Place.Version, Place.Policy.takeIf { policy }, Place.Stages.takeIf { debuggable })),
    )
}

/** Names said in more than one place. */
object PlaceWords {
    /** The page that was the Sources tab: where Gmail is connected and statements are read. */
    const val GMAIL = "Gmail and statements"
    /** What the More row holds, under its name on Profile. */
    const val MORE = "Regular money, tax year, categories and statements"
}
