package app.passbook.baselineprofile

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until

const val PACKAGE = "app.passbook"
private const val SAMPLE_BUTTON = "Look around with sample data"
private const val WAIT = 15_000L

/**
 * Brings the app to Home with the sample ledger in it. The non-debuggable builds ignore the demo launch flag, so on a fresh
 * install this goes the way a person would: the welcome page's sample-data button, which writes the choice down and restarts the
 * app into the sample files. Once entered, later launches open straight on Home with that data.
 */
fun MacrobenchmarkScope.enterSampleDataIfWelcome() {
    val button = device.wait(Until.findObject(By.text(SAMPLE_BUTTON)), 3_000) ?: return
    button.click()
    // The process exits and starts again on the sample database; wait for the old page to go and the new Home to be drawn.
    device.wait(Until.gone(By.text(SAMPLE_BUTTON)), WAIT)
    awaitHome()
}

/** Home is up when the tab bar is drawn; the sample ledger shows no welcome page. */
fun MacrobenchmarkScope.awaitHome() {
    device.wait(Until.hasObject(By.pkg(PACKAGE).depth(0)), WAIT)
    device.wait(Until.hasObject(By.desc("Transactions")), WAIT)
    device.waitForIdle()
}

private fun MacrobenchmarkScope.list(): UiObject2? =
    device.wait(Until.findObject(By.scrollable(true)), WAIT)?.also { it.setGestureMargin(device.displayWidth / 5) }

fun MacrobenchmarkScope.scrollHome() {
    val l = list() ?: return
    repeat(2) { l.fling(Direction.DOWN); device.waitForIdle() }
    l.fling(Direction.UP); device.waitForIdle()
}

fun MacrobenchmarkScope.openTransactionsAndScroll() {
    device.findObject(By.desc("Transactions"))?.click()
    // Each row's second line reads "<category> · <account>".
    device.wait(Until.hasObject(By.textContains(" · ")), WAIT)
    val l = list() ?: return
    repeat(3) { l.fling(Direction.DOWN); device.waitForIdle() }
    repeat(2) { l.fling(Direction.UP); device.waitForIdle() }
}

/** Opens one transaction from the list on screen, then comes back. */
fun MacrobenchmarkScope.openOneTransaction() {
    val top = device.displayHeight / 4; val bottom = device.displayHeight * 3 / 4
    val row = device.wait(Until.findObjects(By.textContains(" · ")), WAIT)
        ?.firstOrNull { it.visibleBounds.centerY() in top..bottom } ?: return
    row.click()
    device.wait(Until.gone(By.desc("Transactions")), WAIT)
    device.waitForIdle()
    device.pressBack()
    device.wait(Until.hasObject(By.desc("Transactions")), WAIT)
}
