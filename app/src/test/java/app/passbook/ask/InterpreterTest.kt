package app.passbook.ask

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** A fake model that answers from a script and keeps every prompt it was given. */
class FakeModel(override val source: Source, private val answers: MutableList<Any>, private val why: String? = null, override val timeoutMs: Long = 5_000) : QueryModel {
    val prompts = mutableListOf<String>()
    override suspend fun unavailable(): String? = why
    override suspend fun complete(prompt: String): String {
        prompts += prompt
        return when (val a = answers.removeAt(0)) {
            is String -> a
            is Throwable -> throw a
            is Long -> { delay(a); "{}" }
            is CompletableDeferred<*> -> a.await() as String
            else -> error("bad script")
        }
    }
}

/** The model paths with fake models: valid, repaired, failed twice, timed out, unavailable, cancelled, and never asked when the rules can read it. */
class InterpreterTest {
    private val today = LocalDate.of(2026, 11, 20)
    private val odd = "what did my rides to work cost lately in the evenings"   // nothing the rules parser reads
    private val good = """Here you go: ```json
{"v":1,"intent":"total","measure":"spending","period":{"last_days":30},"filters":{"category":["Transport"],"time":["17:00-21:00"]}}
```"""

    @Test fun aValidAnswerIsRunAndSaysWhichModelReadIt() = runTest {
        val nano = FakeModel(Source.Nano, mutableListOf(good))
        val r = Interpreter(listOf(nano)).interpret(odd, null, today)
        assertEquals(Interpreter.Read(AskQuery(Intent.Total, Measure.Spending, Period.LastDays(30), filters = Filters(categories = listOf("Transport"), times = listOf(QueryJson.window("17:00-21:00")!!))), Source.Nano), r)
        assertEquals(1, nano.prompts.size)
        assertTrue(nano.prompts[0].endsWith("Q: $odd\nA:"))
    }

    @Test fun anInvalidAnswerGetsOneRepairWithItsErrors() = runTest {
        val nano = FakeModel(Source.Nano, mutableListOf("""{"v":1,"intent":"total","measure":"expenses"}""", good))
        val r = Interpreter(listOf(nano)).interpret(odd, null, today)
        assertTrue(r is Interpreter.Read)
        assertEquals(2, nano.prompts.size)
        assertTrue(nano.prompts[1].contains("measure: \"expenses\" is not one of"))
    }

    @Test fun invalidTwiceIsAnHonestFailureAndTheCloudIsTriedNext() = runTest {
        val nano = FakeModel(Source.Nano, mutableListOf("I think about ₹4,000", """{"v":1,"intent":"guess"}"""))
        val cloud = FakeModel(Source.Cloud, mutableListOf("""{"v":1,"intent":"total","measure":"spending"}"""))
        val r = Interpreter(listOf(nano, cloud)).interpret(odd, null, today)
        assertEquals(Source.Cloud, (r as Interpreter.Read).source)
        val alone = Interpreter(listOf(FakeModel(Source.Nano, mutableListOf("no", "still no")))).interpret(odd, null, today)
        assertEquals(Interpreter.NotRead(listOf("On-device Gemini could not turn it into a question Passbook can run.")), alone)
    }

    @Test fun aSlowModelTimesOut() = runTest {
        val nano = FakeModel(Source.Nano, mutableListOf(60_000L), timeoutMs = 1_000)
        assertEquals(Interpreter.NotRead(listOf("On-device Gemini took too long to answer.")), Interpreter(listOf(nano)).interpret(odd, null, today))
    }

    @Test fun unavailableModelsAreSaidPlainlyAndNotCalled() = runTest {
        val nano = FakeModel(Source.Nano, mutableListOf(), why = "On-device model is not available on this phone.")
        val cloud = FakeModel(Source.Cloud, mutableListOf(), why = "Gemini cloud for questions is off.")
        val r = Interpreter(listOf(nano, cloud)).interpret(odd, null, today)
        assertEquals(Interpreter.NotRead(listOf("On-device model is not available on this phone.", "Gemini cloud for questions is off.")), r)
        assertTrue(nano.prompts.isEmpty() && cloud.prompts.isEmpty())
    }

    @Test fun aModelErrorIsPassedOnInItsOwnWords() = runTest {
        val nano = FakeModel(Source.Nano, mutableListOf(ModelFailed("On-device Gemini is busy with something else.")))
        assertEquals(Interpreter.NotRead(listOf("On-device Gemini is busy with something else.")), Interpreter(listOf(nano)).interpret(odd, null, today))
    }

    @Test fun theRulesComeFirstAndAdviceNeverReachesAModel() = runTest {
        val nano = FakeModel(Source.Nano, mutableListOf(good))
        assertEquals(Source.Rules, (Interpreter(listOf(nano)).interpret("how much did I spend last month", null, today) as Interpreter.Read).source)
        assertEquals(Interpreter.AdviceAsked(Rules.AdviceTopic.Investing), Interpreter(listOf(nano)).interpret("should I sell my index fund", null, today))
        assertTrue(nano.prompts.isEmpty())
    }

    @Test fun aNameTheQuestionDidNotUseIsRefused() = runTest {
        val made = """{"v":1,"intent":"total","measure":"spending","filters":{"payee":"Zephyr Mart"}}"""
        val nano = FakeModel(Source.Nano, mutableListOf(made, made))
        assertTrue(Interpreter(listOf(nano)).interpret(odd, null, today) is Interpreter.NotRead)
        assertTrue(nano.prompts[1].contains("\"Zephyr Mart\" is not a name in the question"))
    }

    @Test fun theSchemaMaySayNo() = runTest {
        val nano = FakeModel(Source.Nano, mutableListOf("""{"v":1,"unsupported":"needs share prices"}"""))
        assertEquals(Interpreter.Unsupported("needs share prices", Source.Nano), Interpreter(listOf(nano)).interpret(odd, null, today))
    }

    @Test fun aFollowUpSendsPlaceholdersAndGetsTheNamesBack() = runTest {
        val previous = AskQuery(Intent.Total, Measure.Spending, Period.Named(NamedPeriod.ThisMonth), filters = Filters(payees = listOf("tamarind kitchen"), payeeExact = true))
        val nano = FakeModel(Source.Nano, mutableListOf("""{"v":1,"intent":"average","measure":"spending","period":{"named":"this_month"},"per":"week","filters":{"payee":"PAYEE_1","payee_exact":true}}"""))
        val r = Interpreter(listOf(nano)).interpret("and per week on average, roughly speaking?", previous, today) as Interpreter.Read
        assertEquals(Filters(payees = listOf("tamarind kitchen"), payeeExact = true), r.query.filters)
        assertTrue(nano.prompts[0].contains("PAYEE_1")); assertTrue(!nano.prompts[0].contains("tamarind"))
    }

    @Test fun cancellingStopsAThinkingModel() = runTest {
        val never = CompletableDeferred<String>()
        val nano = FakeModel(Source.Nano, mutableListOf(never))
        val job = async { Interpreter(listOf(nano)).interpret(odd, null, today) }
        testScheduler.runCurrent()
        job.cancel()
        testScheduler.runCurrent()
        assertTrue(job.isCancelled)
    }

    @Test fun jsonIsFoundWhereverTheModelPutIt() {
        assertEquals("""{"a":"}"}""", JsonText.extract("""Sure! {"a":"}"} hope that helps"""))
        assertEquals("""{"v":1}""", JsonText.extract("```json\n{\"v\":1}\n```"))
        assertEquals("""{"x":{"y":1}}""", JsonText.extract("""{"x":{"y":1}} {"z":2}"""))
        assertEquals(null, JsonText.extract("no json here"))
        assertEquals(null, JsonText.extract("{\"cut\": "))
    }
}
