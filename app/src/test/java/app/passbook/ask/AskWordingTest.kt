package app.passbook.ask

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Words Ask shows the owner: how a question was read, where the key is saved, and what full context sends. */
class AskWordingTest {
    private val dash = '\u2014'

    @Test fun howAQuestionWasReadIsSaidWithoutADash() {
        for (s in Source.entries) {
            assertFalse(s.footer, dash in s.footer)
            // The short form at the end of an answer's row of buttons is the start of the full line, and stands alone.
            assertTrue(s.footer, s.footer.startsWith(s.short))
            assertFalse(s.short, ':' in s.short || dash in s.short)
        }
        assertEquals("Understood on this phone", Source.Rules.footer)
        assertEquals("Understood by on-device Gemini", Source.Nano.footer)
        assertEquals("Understood by Gemini cloud: only your question was sent", Source.Cloud.footer)
        assertEquals("Understood by Gemini cloud", Source.Cloud.short)
        assertEquals("Answered by Gemini with full context: figures worked out on this phone", Source.Agent.footer)
        assertEquals("Answered by Gemini with full context", Source.Agent.short)
        // A shared answer ends with the full line.
        val shared = AnswerText.of("what do I owe", Outcome.Said("Nothing.", emptyList()), Source.Cloud)
        assertEquals("Understood by Gemini cloud: only your question was sent, worked out by Passbook from my own records.", shared.lines().last())
    }

    /** The key is saved on the Settings row called "Email reader"; there is no page called "Reader". */
    @Test fun aMissingKeyPointsAtTheRowAsItIsNamed() = runBlocking {
        val cloud = CloudQueryModel({ null }, { "any-model" }, { true })
        assertEquals("Gemini cloud needs your API key, saved under Email reader.", cloud.unavailable())
        assertEquals("Gemini cloud needs your API key, saved under Email reader.", runCatching { cloud.complete("a question") }.exceptionOrNull()?.message)
        val agent = CloudAgentModel({ null }, { "any-model" })
        assertEquals("Full context needs your Gemini key, saved under Email reader.", runCatching { agent.generate("", JSONArray(), JSONArray()) }.exceptionOrNull()?.message)
    }

    @Test fun theConsentWordsNameEverythingSentAndHaveNoDash() {
        for (words in listOf(AskSettings.CONSENT, AskSettings.FULL_SENT, AskSettings.FULL_TIER, AskSettings.FULL_NEVER, AskSettings.FULL_OFF)) assertFalse(words, dash in words)
        // Rewording it took nothing off the list of what is sent.
        for (thing in listOf("Your questions", "payees", "amounts", "dates", "categories", "tags", "titles", "notes", "account names (last digits only)", "balances", "holdings",
            "Google's Gemini API using your own key", "Nothing is sent until you ask a question."))
            assertTrue("the consent no longer says: $thing", AskSettings.FULL_SENT.contains(thing))
    }

    /**
     * No other line of Ask's own code carries a dash that could reach the screen. The one line allowed is the schema inside the prompt a
     * model is given ([Prompt]), which the owner never sees.
     */
    @Test fun noWordsShownToTheOwnerCarryADash() {
        val found = File("src/main/java/app/passbook/ask").walkTopDown().filter { it.isFile }.flatMap { f ->
            f.readLines().filter { dash in it && !it.trimStart().startsWith("\"exclude\":") }.map { "${f.name}: ${it.trim().take(80)}" }
        }.toList()
        assertEquals(emptyList<String>(), found)
    }
}
