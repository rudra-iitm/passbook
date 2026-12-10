package app.passbook.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Writes the app's baseline profile: the classes and methods used from a cold start to Home, scrolling Home, the Transactions
 * list and one transaction's page. ART compiles these ahead of time, so they do not start out interpreted on the first launches.
 * Needs Android 13+ (or a rooted device). See docs/performance/STARTUP.md.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule val rule = BaselineProfileRule()

    @Test
    fun generate() = rule.collect(packageName = PACKAGE, includeInStartupProfile = true) {
        pressHome()
        startActivityAndWait()
        enterSampleDataIfWelcome()
        awaitHome()
        scrollHome()
        openTransactionsAndScroll()
        openOneTransaction()
    }
}
