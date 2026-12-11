package app.passbook.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The split of the old single Profile page into Profile (your money) and Settings (how the app behaves), and the way back to a tab. */
class PlacesTest {
    /** Every row the old Profile page had, by name. "Sync stages" was there only in a debuggable build. */
    private val old = listOf(
        "Accounts", "Cards", "Investments", "Bills", "Gmail", "Email reader", "Statements", "Budget", "Regular money", "Goals", "Owed to you",
        "Tax year", "Tags", "Payees", "Ledger health", "Activity log", "Backup", "Documents", "Delete all my data", "Appearance", "App lock",
        "Notifications", "Merchant logos", "What leaves this phone", "Sync stages (developer preview)",
    )

    private fun titles(debuggable: Boolean, demo: Boolean) =
        (Places.profile() + Places.settings(debuggable, demo)).flatMap { g -> g.places.map { it.title } }

    @Test fun everyOldRowAppearsExactlyOnceAcrossTheTwoPages() {
        val all = titles(debuggable = true, demo = false)
        old.forEach { assertEquals("$it once", 1, all.count { t -> t == it }) }
        // What is new: the way to Settings, the version that used to be a footer, Routines, Ask Passbook and its cloud switch, and what a
        // beta tester sends back (the privacy policy joins them once it has a web address: FeedbackTest).
        assertEquals(setOf("Settings", "Version", "Routines", "Ask Passbook", "Use Gemini cloud for questions", "Categories", "Coverage report", "Send feedback"),
            all.toSet() - old.toSet())
    }

    @Test fun theDeveloperRowOnlyInADebuggableBuild() {
        assertTrue(Place.Stages in Places.settings(debuggable = true, demo = false).flatMap { it.places })
        assertFalse(Place.Stages in Places.settings(debuggable = false, demo = false).flatMap { it.places })
        assertFalse(Place.Stages in Places.profile().flatMap { it.places })
    }

    /**
     * The row is always where it is looked for, last in "Your data". On sample data it deletes nothing and says why. Regression: it was
     * left out without a word while sample data was open, so a tester looking around could not find it and took it to be missing.
     */
    @Test fun deleteAllIsLastInItsGroupAndOnSampleDataIsExplainedNotOffered() {
        listOf(true, false).forEach { demo ->
            val data = Places.settings(debuggable = false, demo = demo).single { Place.Wipe in it.places }
            assertEquals("Your data", data.title); assertEquals(Place.Wipe, data.places.last())
        }
        assertTrue(Wipe.offered(sample = false)); assertFalse(Wipe.offered(sample = true))
        assertTrue(Wipe.SAMPLE_NOTE.contains("sample data")); assertTrue(Wipe.SAMPLE_NOTE.contains("Home"))
    }

    @Test fun profileIsMoneySettingsIsTheApp() {
        assertEquals(listOf("Money", "Understand it", "Trust it", ""), Places.profile().map { it.title })
        assertEquals(listOf("Look", "Privacy and security", "Reading mail", "Your data", "About"), Places.settings(true, false).map { it.title })
        // Settings is the last row on Profile.
        assertEquals(Place.Settings, Places.profile().last().places.last())
    }

    @Test fun noPageShowsTheSameIconTwice() {
        // Profile also shows the avatar's person outline and the gear at its top-right, which is the Settings row's own glyph.
        val profile = Places.profile().flatMap { it.places }.map { it.glyph } + Glyph.Person
        assertEquals(profile.size, profile.toSet().size)
        val settings = Places.settings(debuggable = true, demo = false).flatMap { it.places }.map { it.glyph } + Glyph.Back
        assertEquals(settings.size, settings.toSet().size)
    }

    @Test fun askLeadsUnderstandItAndRoutinesIsInIt() {
        val understand = Places.profile().single { it.title == "Understand it" }.places
        assertEquals(Place.Ask, understand.first())
        assertTrue(Place.Routines in understand)
        assertEquals(Glyph.Clock, Place.Routines.glyph)
        assertEquals("ask", Place.Ask.route); assertEquals("routines", Place.Routines.route)
        assertFalse(Place.Ask in Places.settings(true, false).flatMap { it.places })
    }

    @Test fun theCloudSwitchForQuestionsSitsWithThePrivacyChoices() {
        listOf(true, false).forEach { demo ->
            val privacy = Places.settings(debuggable = false, demo = demo).single { it.title == "Privacy and security" }.places
            assertTrue(Place.AskCloud in privacy)
        }
        assertEquals(app.passbook.ask.AskSettings.TITLE, Place.AskCloud.title)
        assertFalse(Place.AskCloud in Places.profile().flatMap { it.places })
    }

    @Test fun thePageGoesBackToTheTabItWasOpenedFrom() {
        assertEquals(Tab.Home, tabUnder(listOf(null, "home", "profile")))
        assertEquals(Tab.Ledger, tabUnder(listOf(null, "home", "ledger", "profile", "settings")))
        assertEquals(Tab.Sources, tabUnder(listOf(null, "home", "sources", "settings")))
        assertEquals(Tab.Invest, tabUnder(listOf(null, "home", "invest")))
        // Opened straight on a page (a debug start), nothing is under it: Home.
        assertEquals(Tab.Home, tabUnder(listOf(null, "profile")))
        assertEquals(Tab.Home, tabUnder(emptyList()))
    }

    @Test fun categoriesIsInUnderstandItWithAGlyphOfItsOwn() {
        val understand = Places.profile().single { it.title == "Understand it" }.places
        assertTrue(Place.Categories in understand)
        assertEquals("categories", Place.Categories.route)
        assertEquals(1, Places.profile().flatMap { it.places }.count { it.glyph == Place.Categories.glyph })
        assertEquals("20 built in", CategoriesSummary.of(app.passbook.data.CategoryBook()))
        val b = (app.passbook.data.CategoryBook().add("Office travel", 4L) as app.passbook.data.CategoryBook.Edit.Done).book
        assertEquals("20 built in · 1 of your own", CategoriesSummary.of(b))
    }
}
