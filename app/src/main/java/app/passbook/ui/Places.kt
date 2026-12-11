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
    Health("Ledger health", Glyph.Check), Statements("Statements", Glyph.Doc), Log("Activity log", Glyph.List), Documents("Documents", Glyph.Copy),
    Settings("Settings", Glyph.Gear),
    // Settings
    Appearance("Appearance", Glyph.Contrast), Logos("Merchant logos", Glyph.Image),
    Lock("App lock", Glyph.Lock), Leaves("What leaves this phone", Glyph.Share), Notices("Notifications", Glyph.Bell),
    AskCloud(app.passbook.ask.AskSettings.TITLE, Glyph.Ask),
    Gmail("Gmail", Glyph.Mail), Reader("Email reader", Glyph.Scan),
    Backup("Backup", Glyph.Archive), Wipe("Delete all my data", Glyph.Trash),
    Version("Version", Glyph.Info), Coverage("Coverage report", Glyph.Chart), Feedback("Send feedback", Glyph.Alert),
    Policy("Privacy policy", Glyph.Doc), Stages("Sync stages (developer preview)", Glyph.Clock),
}

/** A short heading and the rows under it, drawn as one card. A blank heading draws the card alone. */
data class PlaceGroup(val title: String, val places: List<Place>)

/** Which rows each page lists, and in what order. Plain Kotlin, so the split is tested. */
object Places {
    fun profile(): List<PlaceGroup> = listOf(
        PlaceGroup("Money", listOf(Place.Accounts, Place.Cards, Place.Investments, Place.Bills, Place.Budget, Place.Goals)),
        PlaceGroup("Understand it", listOf(Place.Ask, Place.Recurring, Place.Routines, Place.Owed, Place.Tax, Place.Categories, Place.Tags, Place.Payees)),
        PlaceGroup("Trust it", listOf(Place.Health, Place.Statements, Place.Log, Place.Documents)),
        PlaceGroup("", listOf(Place.Settings)),
    )

    /**
     * [demo]: sample data is open. The rows are the same there, so nothing looks missing: "Delete all my data" stays last in its group
     * and on sample data explains itself instead of deleting ([Wipe.offered]).
     * [debuggable]: the stage-by-stage preview is a developer's tool with test chips, listed only in a debuggable build.
     * [policy]: the privacy policy has a web address to open ([Support.POLICY_URL]); until it is hosted the row is not listed.
     */
    fun settings(debuggable: Boolean, demo: Boolean, policy: Boolean = Support.POLICY_URL.isNotEmpty()): List<PlaceGroup> = listOf(
        PlaceGroup("Look", listOf(Place.Appearance, Place.Logos)),
        // The switch that lets Gemini cloud read questions sits with the other choices about what leaves the phone; Ask has it too.
        PlaceGroup("Privacy and security", listOf(Place.Lock, Place.Leaves, Place.AskCloud, Place.Notices)),
        PlaceGroup("Reading mail", listOf(Place.Gmail, Place.Reader)),
        PlaceGroup("Your data", listOf(Place.Backup, Place.Wipe)),
        // What a beta tester sends back: the report is counts only and shown in full first; feedback is in their own words.
        PlaceGroup("About", listOfNotNull(Place.Version, Place.Coverage, Place.Feedback, Place.Policy.takeIf { policy }, Place.Stages.takeIf { debuggable })),
    )
}
