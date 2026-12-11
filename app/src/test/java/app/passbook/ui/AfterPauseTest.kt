package app.passbook.ui

import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A line that is read aloud when it changes, under a figure that is saved as it is typed. "Their share in rupees" typed as 1250
 * made the owed line change four times, and a screen reader queued all four: "1 rupee still owed", "12", "125", "1,250".
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class)
class AfterPauseTest {
    @get:Rule val page = createComposeRule()

    private var typed by mutableStateOf(0L)
    /** Every value the line took, in order: each one is an announcement. */
    private val said = mutableListOf<Long>()

    private fun show() {
        page.mainClock.autoAdvance = false
        page.setContent { val shown = afterPause(typed); SideEffect { if (said.lastOrNull() != shown) said += shown } }
        page.mainClock.advanceTimeByFrame()
    }
    // The clock is held, so the change is handed to the page by hand before time moves on.
    private fun type(value: Long, thenWaitMs: Long) { typed = value; androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); page.mainClock.advanceTimeBy(thenWaitMs) }

    @Test fun `a figure typed digit by digit is said once, when typing pauses`() {
        show()
        assertEquals("what was there to begin with is shown at once", listOf(0L), said)
        for (v in listOf(1L, 12L, 125L, 1250L)) type(v, thenWaitMs = 200)
        assertEquals("nothing while the digits are still coming", listOf(0L), said)
        page.mainClock.advanceTimeBy(1_000)
        assertEquals(listOf(0L, 1250L), said)
    }

    @Test fun `a pause in the middle is a figure of its own`() {
        show()
        type(4L, thenWaitMs = 200); type(46L, thenWaitMs = 1_200)
        type(466L, thenWaitMs = 1_200)
        assertEquals(listOf(0L, 46L, 466L), said)
    }

    @Test fun `a figure typed and taken back says nothing`() {
        show()
        type(5L, thenWaitMs = 200); type(0L, thenWaitMs = 1_500)
        assertEquals(listOf(0L), said)
    }
}
