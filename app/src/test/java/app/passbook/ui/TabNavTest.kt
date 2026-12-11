package app.passbook.ui

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Moving between the tabs and the pages opened over them, on a real back stack with the app's own routes and stand-in pages.
 * A link on a page that leads to a tab (Profile's Investments, Settings' Gmail and Email reader) used to swap tabs as the bar
 * does: the page it was tapped on was thrown away, and Back went Home.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi", application = android.app.Application::class)
class TabNavTest {
    @get:Rule val page = createComposeRule()
    private lateinit var nav: NavHostController
    private lateinit var tabs: TabNav

    private fun open(at: String = Tab.Home.route) {
        page.setContent {
            nav = rememberNavController()
            tabs = remember(nav) { TabNav(nav) }
            NavHost(nav, startDestination = Tab.of(at)?.page ?: at) {
                for (t in Tab.entries) composable(t.page, arguments = if (t == Tab.Sources) listOf(navArgument(Tab.SHOW) { defaultValue = "" }) else emptyList()) { BasicText(t.label) }
                for (p in listOf("profile", "settings", "review")) composable(p) { BasicText(p) }
            }
        }
        page.waitForIdle()
    }

    /** One tap, then the page change left to finish, as a person waits for it. */
    private fun tap(action: TabNav.() -> Unit) { page.runOnIdle { tabs.action() }; page.waitForIdle() }
    private fun back() { page.runOnIdle { nav.popBackStack() }; page.waitForIdle() }
    /** The stack, oldest first, each tab by its plain route. */
    private fun stack(): List<String> = page.runOnIdle { nav.currentBackStack.value.mapNotNull { it.destination.route }.map { Tab.of(it)?.route ?: it } }
    private fun show(): String? = page.runOnIdle { nav.currentBackStackEntry?.arguments?.getString(Tab.SHOW) }

    @Test fun `Profile's Investments link opens the tab over Profile, and Back returns to Profile`() {
        open()
        tap { go("profile") }; tap { jump(Tab.Invest) }
        assertEquals(listOf("home", "profile", "invest"), stack())
        back()
        assertEquals(listOf("home", "profile"), stack())
    }

    @Test fun `Settings' Gmail link opens Sources over Settings, and Back returns to Settings`() {
        open()
        tap { select(Tab.Ledger) }; tap { go("profile") }; tap { go("settings") }; tap { jump(Tab.Sources) }
        assertEquals(listOf("home", "ledger", "profile", "settings", "sources"), stack())
        assertEquals("nothing asked for: the page opens at its top", "", show())
        back()
        assertEquals(listOf("home", "ledger", "profile", "settings"), stack())
    }

    @Test fun `Settings' Email reader link asks Sources for the reader's part, and Back returns to Settings`() {
        open()
        tap { go("settings") }; tap { jump(Tab.Sources, show = "reader") }
        assertEquals(listOf("home", "settings", "sources"), stack())
        assertEquals("reader", show())
        back()
        assertEquals(listOf("home", "settings"), stack())
    }

    // Settings opened from the Sources tab itself: the link still opens a page that reads the request, and Back still returns.
    @Test fun `the link works when Sources is the tab underneath`() {
        open()
        tap { select(Tab.Sources) }; tap { go("settings") }; tap { jump(Tab.Sources, show = "reader") }
        assertEquals(listOf("home", "sources", "settings", "sources"), stack())
        assertEquals("reader", show())
        back(); back()
        assertEquals(listOf("home", "sources"), stack())
        assertEquals("the tab itself was not asked for a part", "", show())
    }

    @Test fun `on a tab chosen by the bar, a link to a tab is the bar's own move`() {
        open()
        tap { jump(Tab.Invest) }
        assertEquals(listOf("home", "invest"), stack())
        tap { jump(Tab.Sources) }
        assertEquals("tabs swap over Home; they do not pile up", listOf("home", "sources"), stack())
        back()
        assertEquals(listOf("home"), stack())
    }

    // Kept, the pages under a link's tab became the state of the bar's tab, and came back (a Profile with no bar) when it was chosen again.
    @Test fun `the bar, used on a tab a link opened, closes what was under it and does not bring it back`() {
        open()
        tap { go("profile") }; tap { jump(Tab.Invest) }
        tap { select(Tab.Invest) }
        assertEquals("the tab on screen, chosen again, changes nothing", listOf("home", "profile", "invest"), stack())
        tap { select(Tab.Ledger) }
        assertEquals(listOf("home", "ledger"), stack())
        tap { select(Tab.Home) }
        assertEquals(listOf("home"), stack())
        tap { select(Tab.Invest) }
        assertEquals(listOf("home", "invest"), stack())
    }

    @Test fun `a second tap while the first page is still opening is dropped`() {
        open()
        page.runOnIdle { tabs.go("profile"); tabs.go("profile") }
        page.waitForIdle()
        assertEquals(listOf("home", "profile"), stack())
        page.runOnIdle { tabs.jump(Tab.Invest); tabs.jump(Tab.Invest) }
        page.waitForIdle()
        assertEquals(listOf("home", "profile", "invest"), stack())
    }

    // `--es open sources` starts the app on that tab; its page is registered under a route with an argument.
    // Regression: the bar swapped tabs over Home by name. Started anywhere else, Home is not on the stack, so nothing was swapped:
    // each tab chosen was put on top of the last, and Back walked through them all before leaving.
    @Test fun `the app can start on Sources`() {
        open("sources")
        assertEquals(listOf("sources"), stack())
        assertEquals("", show())
        tap { select(Tab.Ledger) }
        assertEquals(listOf("sources", "ledger"), stack())
        tap { select(Tab.Invest) }
        assertEquals("tabs swap over the tab the app started on; they do not pile up", listOf("sources", "invest"), stack())
        tap { select(Tab.Home) }
        assertEquals(listOf("sources", "home"), stack())
        back()
        assertEquals("Back from a tab goes to the tab the app started on, and from there it leaves", listOf("sources"), stack())
        tap { select(Tab.Ledger) }; tap { select(Tab.Sources) }
        assertEquals("the tab the app started on, chosen again, is the start itself", listOf("sources"), stack())
    }

    @Test fun `started on another tab, a link to a part of Sources swaps like the bar`() {
        open("ledger")
        tap { jump(Tab.Sources, show = "reader") }
        assertEquals(listOf("ledger", "sources"), stack())
        assertEquals("reader", show())
        tap { jump(Tab.Sources, show = "reader") }
        assertEquals("asked for again, it is opened afresh in place", listOf("ledger", "sources"), stack())
        tap { select(Tab.Invest) }
        assertEquals(listOf("ledger", "invest"), stack())
        back()
        assertEquals(listOf("ledger"), stack())
    }

    // A debug launch can start on a page that is not a tab (`--es open review`): the bar's tabs swap over that page.
    @Test fun `started on a page that is not a tab, the bar's tabs swap over it`() {
        open("review")
        tap { select(Tab.Ledger) }; tap { select(Tab.Invest) }
        assertEquals(listOf("review", "invest"), stack())
        back()
        assertEquals(listOf("review"), stack())
    }

    @Test fun `a tab is known by either form of its route`() {
        assertEquals(Tab.Sources, Tab.of("sources")); assertEquals(Tab.Sources, Tab.of(Tab.Sources.page))
        assertEquals(Tab.Home, Tab.of("home")); assertEquals("home", Tab.Home.page)
        assertNull(Tab.of("settings")); assertNull(Tab.of(null))
        assertEquals("a page opened over a link's tab is over that tab", Tab.Sources, tabUnder(listOf(null, "home", "settings", Tab.Sources.page, "reader")))
    }

    @Test fun `what is open over the bar's tab is counted from the routes`() {
        assertEquals(0, TabStack.over(listOf(null, "home")))
        assertEquals(0, TabStack.over(listOf(null, "home", "ledger")))
        assertEquals(1, TabStack.over(listOf(null, "home", "profile")))
        assertEquals("a link's tab is a page over the bar's tab", 2, TabStack.over(listOf(null, "home", "profile", "invest")))
        assertEquals(3, TabStack.over(listOf(null, "home", "ledger", "profile", "settings", Tab.Sources.page)))
        assertEquals("started on a page that is not a tab", 0, TabStack.over(listOf(null, "review")))
        assertEquals(1, TabStack.over(listOf(null, "review", "txn/{id}")))
        assertEquals(0, TabStack.over(emptyList()))
    }
}
