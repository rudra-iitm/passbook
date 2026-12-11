package app.passbook.ui

import android.content.res.Configuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Ask keeps the tallest height its conversation has had, so the newest answer can be padded to a screen and its question sit at the
 * top. Regression: the activity now stays through a rotation, so the portrait height was kept in landscape and the newest answer
 * was padded with about two screens of blank scroll.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class)
class AskViewportTest {
    @get:Rule val page = createComposeRule()

    private fun screen(width: Int, height: Int) = Configuration().apply {
        screenWidthDp = width; screenHeightDp = height
        orientation = if (width > height) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
    }

    @Test fun theTallestHeightStartsAgainWhenThePhoneIsTurnedAndIsKeptOtherwise() {
        var config by mutableStateOf(screen(360, 760))
        var redraw by mutableStateOf(0)
        lateinit var tallest: MutableIntState
        page.setContent { CompositionLocalProvider(LocalConfiguration provides config) { redraw.let { tallest = rememberTallest() } } }
        page.runOnIdle { tallest.intValue = maxOf(tallest.intValue, 1900) }
        // The page drawn again for any other reason (the keyboard, a new answer) keeps it.
        redraw++
        page.runOnIdle { assertEquals(1900, tallest.intValue) }
        // The same screen reported again, as on a change of layout only, keeps it too.
        config = screen(360, 760)
        page.runOnIdle { assertEquals(1900, tallest.intValue) }
        // Turned to landscape: it starts again, for the list to report its new height.
        config = screen(760, 360)
        page.runOnIdle { assertEquals(0, tallest.intValue) }
    }
}
