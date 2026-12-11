package app.passbook.ui.workflow

import android.app.Application
import android.content.pm.ApplicationInfo
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import app.passbook.ui.Heard
import app.passbook.ui.PassbookTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The stage-by-stage preview is a developer's page. In a build that is not debuggable it draws nothing and goes back, however it
 * was reached: the launch extra `--es open workflow` is read in every build, so the row being hidden in Settings is not enough.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h2000dp-xhdpi", application = Application::class)
class WorkflowPreviewTest {
    @get:Rule val page = createComposeRule()

    private val info: ApplicationInfo get() = ApplicationProvider.getApplicationContext<Application>().applicationInfo
    private val flagsBefore = info.flags
    @After fun asBefore() { info.flags = flagsBefore }

    private fun show(debuggable: Boolean, onBack: () -> Unit) {
        info.flags = if (debuggable) info.flags or ApplicationInfo.FLAG_DEBUGGABLE else info.flags and ApplicationInfo.FLAG_DEBUGGABLE.inv()
        page.setContent { PassbookTheme(dark = true) { Box(Modifier.testTag("page")) { WorkflowPreviewScreen(onBack) } } }
        page.waitForIdle()
    }
    private fun heard(): List<String> = Heard.all(page.onNodeWithTag("page", useUnmergedTree = true).fetchSemanticsNode())

    @Test fun aReleaseBuildDrawsNothingOfItAndGoesBack() {
        var back = 0
        show(debuggable = false) { back++ }
        assertEquals("the page left by itself", 1, back)
        assertEquals(emptyList<String>(), heard())
    }

    @Test fun aDebuggableBuildShowsItAndSaysItIsPretend() {
        var back = 0
        show(debuggable = true) { back++ }
        assertEquals(0, back)
        assertTrue(heard().any { it.contains("Nothing here reads your mail") })
    }
}
