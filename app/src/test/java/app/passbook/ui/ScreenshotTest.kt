package app.passbook.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Pictures of the app's building blocks, drawn on the JVM and compared with the ones kept in `src/test/snapshots`. A change to a
 * colour, a size or a layout shows up as a failing test with the two pictures side by side, with no phone or emulator involved.
 * To accept a deliberate change: `./gradlew :app:testDebugUnitTest -PrecordShots --tests "*ScreenshotTest*"`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi", application = android.app.Application::class)
class ScreenshotTest {
    private fun shot(name: String, dark: Boolean = true, content: @Composable () -> Unit) =
        captureRoboImage("src/test/snapshots/$name.png") { PassbookTheme(dark = dark) { Column(Modifier.width(360.dp).background(LocalPb.current.bg).padding(16.dp)) { content() } } }

    @Composable private fun Blocks() {
        Card { Label("Spent in March"); Amount(3_760_600, PbType.amountLg, showPaise = false); T("1 to 21 March", PbType.caption, LocalPb.current.inkMuted) }
        Gap(PbSpace.s3)
        Card(padded = false) {
            ValueRow("Corner Depot", "3 payments · ₹1,240", leading = { Logo(null, fallback = "Corner Depot") }, trailing = { Chip("Groceries") })
            Rule()
            ValueRow("Vikram Nair", "1 payment · ₹2,000", leading = { Logo(null, fallback = "Vikram Nair") }, trailing = { PromptChip("Who is this?") })
        }
        Gap(PbSpace.s3)
        PrimaryButton("Connect Gmail", {})
        Gap(PbSpace.s2)
        Banner("Backup saved.", "It holds 142 transactions.", PillTone.Ok)
    }

    @Test fun buildingBlocksDark() = shot("blocks-dark") { Blocks() }
    @Test fun buildingBlocksLight() = shot("blocks-light", dark = false) { Blocks() }
    // The sync coins are left out: they never stop moving, and a picture can only be taken of a screen at rest.
}
