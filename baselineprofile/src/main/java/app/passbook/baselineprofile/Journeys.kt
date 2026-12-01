package app.passbook.baselineprofile

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.StaleObjectException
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

/**
 * Flings the page's list. The list is looked up afresh each time: pages swap their loading placeholder for the real list, and
 * a page fading out can still be on screen, so a list found once can be gone by the next fling. (UiObject2.fling waits up to
 * 5 s for a scroll event Compose lists do not send it, so a generation run takes about 10 minutes; the profile is unaffected.)
 */
private fun MacrobenchmarkScope.fling(direction: Direction) {
    repeat(3) {
        val list = device.wait(Until.findObject(By.scrollable(true)), WAIT) ?: return
        try {
            list.setGestureMargin(device.displayWidth / 5)
            list.fling(direction); device.waitForIdle(); return
        } catch (e: StaleObjectException) { device.waitForIdle() }
    }
}

fun MacrobenchmarkScope.scrollHome() {
    repeat(2) { fling(Direction.DOWN) }
    fling(Direction.UP)
}

fun MacrobenchmarkScope.openTransactionsAndScroll() {
    device.findObject(By.desc("Transactions"))?.click()
    // The bar names only the tab that is open; then wait for rows, whose second line reads "<category> · <account>".
    device.wait(Until.hasObject(By.text("Transactions")), WAIT)
    device.wait(Until.hasObject(By.textContains(" · ")), WAIT)
    device.waitForIdle()
    repeat(3) { fling(Direction.DOWN) }
    repeat(2) { fling(Direction.UP) }
}

/** Opens one transaction from the list on screen, then comes back. */
fun MacrobenchmarkScope.openOneTransaction() {
    val top = device.displayHeight / 4; val bottom = device.displayHeight * 3 / 4
    try {
        val row = device.wait(Until.findObjects(By.textContains(" · ")), WAIT)
            ?.firstOrNull { it.visibleBounds.centerY() in top..bottom } ?: return
        row.click()
    } catch (e: StaleObjectException) { return }
    device.wait(Until.gone(By.desc("Transactions")), WAIT)
    device.waitForIdle()
    device.pressBack()
    device.wait(Until.hasObject(By.desc("Transactions")), WAIT)
}
