package app.passbook.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Home's avatar is drawn 44dp across and takes the touch over 48dp, as the search disc opposite it does. Drawn on the JVM. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi", application = android.app.Application::class)
class AvatarTouchTest {
    @get:Rule val page = createComposeRule()

    @Test fun `an avatar given a touch area takes the touch over all of it`() {
        var opened = 0
        page.setContent { PassbookTheme(dark = true) { Column(Modifier.width(360.dp)) { Avatar(onClick = { opened++ }, size = 44.dp, touch = PbSpace.s8) } } }
        val button = page.onNodeWithContentDescription("Profile")
        button.assertHasClickAction().assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp)
        button.performClick()
        assertEquals(1, opened)
    }

    @Test fun `an avatar given no touch area of its own is as it was`() {
        page.setContent { PassbookTheme(dark = true) { Column(Modifier.width(360.dp)) { Avatar(onClick = {}, size = 44.dp) } } }
        page.onNodeWithContentDescription("Profile").assertHasClickAction().assertWidthIsEqualTo(44.dp).assertHeightIsEqualTo(44.dp)
    }

    /** Home asks for the larger touch area on both forms of its avatar, and moves it so the disc and the greeting stay where they were. */
    @Test fun `home gives both forms of its avatar the 48dp touch area`() {
        val home = File("src/main/java/app/passbook/ui/HomeScreen.kt").readText()
        assertTrue(home.contains("ProfileButton(touch = PbSpace.s8, modifier = Modifier.offset(x = (-2).dp))"))
        assertTrue(home.contains("Avatar(onClick = openProfile, size = 44.dp, touch = PbSpace.s8, modifier = Modifier.offset(x = (-2).dp))"))
    }
}
