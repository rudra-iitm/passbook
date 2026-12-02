package app.passbook.ask

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fails if a prompt built for either model holds anything from the ledger: a payee's name, an amount, a balance or an account
 * number from the fixture. The prompts are caught from the real path, through [Interpreter], for first questions and for
 * follow-ups whose previous query holds exact payees, tags and an account picked from the ledger.
 */
class PromptPrivacyTest {
    private val f = AskFixture

    private suspend fun prompts(question: String, previous: AskQuery?): List<String> {
        // On-device Gemini fails, so the cloud is asked too and both prompts are seen.
        val nano = FakeModel(Source.Nano, mutableListOf(ModelFailed("busy")))
        val cloud = FakeModel(Source.Cloud, mutableListOf("""{"v":1,"unsupported":"test"}"""))
        Interpreter(listOf(nano, cloud)).interpret(question, previous, f.today, Rules.Known())
        return nano.prompts + cloud.prompts
    }

    private fun leaks(prompt: String): List<String> {
        val p = prompt.lowercase()
        val names = f.rows.flatMap { listOfNotNull(it.payee, it.payeeRaw) }.map { it.lowercase() }.distinct().filter { p.contains(it) }
        val digits = f.accounts.map { it.masked }.filter { p.contains(it) }
        val numbers = Regex("\\d+(?:\\.\\d+)?").findAll(p).map { it.value }.toSet()
        val amounts = (f.rows.map { kotlin.math.abs(it.amountMinor) } + f.accounts.mapNotNull { it.balanceMinor?.let { b -> kotlin.math.abs(b) } })
            .flatMap { m -> listOf((m / 100).toString(), "%d.%02d".format(m / 100, m % 100)) }.filter { it.length >= 3 && it in numbers }
        val grouped = (f.rows.map { kotlin.math.abs(it.amountMinor) } + f.accounts.mapNotNull { it.balanceMinor?.let { b -> kotlin.math.abs(b) } })
            .map { app.passbook.ui.Money.groupIndian(it / 100) }.filter { it.contains(',') && p.contains(it) }
        return names + digits + amounts + grouped
    }

    @Test fun noPromptForEitherModelCarriesTheLedger() = runTest {
        val fromChip = AskQuery(Intent.Total, Measure.Spending, Period.Named(NamedPeriod.ThisMonth),
            filters = Filters(payees = listOf("tamarind kitchen", "tamarind kitchen express"), payeeExact = true, tags = listOf("Hill trip"), tagExact = true,
                account = "Teal Bank Savings ··3141", text = "lotus", minMinor = 250_00))
        val asked = listOf(
            "what did my rides to work cost lately in the evenings" to null,
            "and how does that look per week, roughly?" to fromChip,
            "split that by the kind of shop please" to AskQuery(Intent.Balance, balance = BalanceOf.Account, filters = Filters(account = "3141")),
        )
        for ((q, prev) in asked) {
            val ps = prompts(q, prev)
            assertTrue("both models were asked", ps.size == 2)
            for (p in ps) {
                assertTrue("leaked ${leaks(p)} for \"$q\"", leaks(p).isEmpty())
                assertTrue("the question is there", p.contains(q))
                assertTrue("today's date is there", p.contains(f.today.toString()))
                // Gemini Nano has a small window: the prompt stays well under ~2,500 tokens (about 4 characters each).
                assertTrue("prompt is ${p.length} characters", p.length < 9_000)
            }
        }
    }

    @Test fun theLeakCheckItselfCatchesALeak() {
        assertTrue(leaks("payee Tamarind Kitchen").isNotEmpty())
        assertTrue(leaks("account 3141").isNotEmpty())
        assertTrue(leaks("spent 25000 on rent").isNotEmpty())
        assertTrue(leaks("dinner 820.25").isNotEmpty())
        assertTrue(leaks("balance 1,23,456").isNotEmpty())
    }

    @Test fun theOwnersTagsAndTitlesReachAModelOnlyAsPlaceholders() = runTest {
        val known = Rules.Known(tags = listOf("Hill trip"), titles = listOf("Hair oil", "Flat"))
        val cloud = FakeModel(Source.Cloud, mutableListOf("""{"v":1,"unsupported":"test"}"""))
        Interpreter(listOf(cloud)).interpret("was hair oil for the hill trip dearer than usual, honestly", null, f.today, known)
        assertTrue(cloud.prompts.isNotEmpty())
        cloud.prompts.forEach { p -> listOf("hair oil", "hill trip").forEach { w -> assertTrue("\"$w\" in prompt", !p.contains(w, ignoreCase = true)) } }
        assertTrue(cloud.prompts.first().contains("TITLE_1") && cloud.prompts.first().contains("TAG_1"))
    }

    @Test fun theOwnersOwnCategoryNamesReachAModelOnlyAsPlaceholders() = runTest {
        val known = Rules.Known(tags = listOf("Hill trip"), categories = listOf("Office travel", "Pet care"))
        val cloud = FakeModel(Source.Cloud, mutableListOf("""{"v":1,"unsupported":"test"}"""))
        val previous = AskQuery(Intent.Total, Measure.Spending, filters = Filters(categories = listOf("Pet care", "Groceries")))
        Interpreter(listOf(cloud)).interpret("was office travel for the hill trip dearer than pet care, honestly speaking", previous, f.today, known)
        assertTrue(cloud.prompts.isNotEmpty())
        cloud.prompts.forEach { p -> listOf("office travel", "pet care").forEach { w -> assertTrue("\"$w\" in prompt", !p.contains(w, ignoreCase = true)) } }
        // The built-in names are the schema's own words and stay; the owner's are CATEGORY_n.
        assertTrue(cloud.prompts.first().contains("CATEGORY_1") && cloud.prompts.first().contains("Groceries"))
    }
}
