package app.passbook.ai

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Up to eight emails go to Gemini in one request, and each answer says which email it is about.
 * Regression: two answers naming the same email overwrote each other in silence, so one email could be given another's reading
 * (a "nothing here" on a real payment, say), and the email the answer was really about got none.
 */
class BatchAnswersTest {
    private fun numbers(json: String, n: Int) = GeminiCloud.byEmail(JSONArray(json), n).map { it?.optString("tag") }

    @Test fun eachAnswerGoesToTheEmailItNames() {
        assertEquals(listOf("b", "a", "c"), numbers("""[{"i":1,"tag":"a"},{"i":0,"tag":"b"},{"i":2,"tag":"c"}]""", 3))
    }

    @Test fun anAnswerWithoutANumberGoesByItsPlace() {
        assertEquals(listOf("a", "b"), numbers("""[{"tag":"a"},{"tag":"b"}]""", 2))
    }

    @Test fun twoAnswersNamingOneEmailAreBothSetAside() {
        val got = numbers("""[{"i":0,"tag":"a"},{"i":0,"tag":"b"},{"i":2,"tag":"c"}]""", 3)
        assertNull("which of the two is right cannot be told", got[0])
        assertNull("the email nobody answered gets nothing", got[1])
        assertEquals("c", got[2])
    }

    @Test fun anAnswerNamingNoEmailOfTheBatchIsIgnored() {
        assertEquals(listOf("a", null), numbers("""[{"i":0,"tag":"a"},{"i":7,"tag":"x"},{"i":-1,"tag":"y"}]""", 2))
    }
}
