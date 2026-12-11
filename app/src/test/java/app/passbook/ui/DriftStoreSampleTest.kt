package app.passbook.ui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.passbook.PassbookApp
import app.passbook.gmail.Reconcile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/**
 * "Balances that do not add up" on the Ledger health page is the open ledger's own. Regression: what the last build of the owner's
 * ledger found was kept in one file whichever data was open, so with sample data open the page listed the owner's bank, the
 * account's last digits and the amounts, and a build of the sample ledger wrote over them. Every name and amount is invented.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class DriftStoreSampleTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    /** The app object as Android builds it, on this test's own files; its onCreate is not run (see [SampleModeTest]). */
    private fun app() = PassbookApp().also {
        ReflectionHelpers.callInstanceMethod<Any?>(it, "attachBaseContext", ReflectionHelpers.ClassParameter.from(Context::class.java, context))
    }
    /** A context as a screen or the sync has it: its application is the app object, which is how a store learns which data is open. */
    private fun within(app: PassbookApp): Context = object : android.content.ContextWrapper(context) { override fun getApplicationContext(): Context = app }

    private val own = mapOf("Kaveri Bank Savings|4821" to listOf(Reconcile.Drift(1_780_000_000_000L, 1_780_086_400_000L, -1_200_00L, -1_500_00L)))
    private val sample = mapOf("Sahyadri Bank Salary|7730" to listOf(Reconcile.Drift(1_780_000_000_000L, 1_780_172_800_000L, 40_000_00L, 41_000_00L)))
    private fun shown() = DriftStore.found.value.map { it.account }

    @After fun asNew() {
        listOf("passbook-health", "passbook-health-sample").forEach { context.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit() }
        DriftStore.load(context)
    }

    @Test fun theOwnersEntriesAreNotShownOnSampleDataAndAreBackAfterIt() {
        val app = app(); val c = within(app)
        DriftStore.save(c, own)
        assertEquals(listOf("Kaveri Bank Savings|4821"), shown())
        app.useDemo(); DriftStore.load(c)
        assertEquals("the owner's bank and amounts are listed on sample data", emptyList<String>(), shown())
        app.useDemo(false); DriftStore.load(c)
        assertEquals(listOf("Kaveri Bank Savings|4821"), shown())
        assertEquals(-300_00L, DriftStore.found.value.single().drift.gapMinor)
    }

    @Test fun whatABuildOfTheSampleLedgerFindsIsKeptApartFromTheOwners() {
        val app = app(); val c = within(app)
        DriftStore.save(c, own)
        app.useDemo()
        DriftStore.save(c, sample)
        assertEquals(listOf("Sahyadri Bank Salary|7730"), shown())
        assertFalse("the owner's file was written while sample data was open",
            context.getSharedPreferences("passbook-health", Context.MODE_PRIVATE).getString("drift", "").orEmpty().contains("Sahyadri"))
        app.useDemo(false); DriftStore.load(c)
        assertEquals(listOf("Kaveri Bank Savings|4821"), shown())
    }
}
