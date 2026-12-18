package app.passbook.ai

import app.passbook.ask.functionAnswer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** How an error answer from the Gemini API is read: a refused key stops the cloud; a request one model cannot take moves on. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34], application = android.app.Application::class)
class GeminiFailureTest {
    private fun body(status: String, message: String, reason: String? = null) = JSONObject().put("error", JSONObject().put("code", 400).put("status", status).put("message", message)
        .also { e -> reason?.let { e.put("details", org.json.JSONArray().put(JSONObject().put("@type", "type.googleapis.com/google.rpc.ErrorInfo").put("reason", it))) } }).toString()

    @Test fun aWrongKeyIsAKeyProblemThoughItComesAs400() {
        val f = GeminiCloud.failure(400, body("INVALID_ARGUMENT", "API key not valid. Please pass a valid API key.", "API_KEY_INVALID"))
        assertTrue(f.badKey); assertFalse(f.quota); assertEquals(400, f.code)
        assertTrue(GeminiCloud.failure(400, body("INVALID_ARGUMENT", "API key expired. Please renew the API key.", "API_KEY_EXPIRED")).badKey)
    }

    @Test fun aRequestOneModelCannotTakeIsNotAKeyProblem() {
        val f = GeminiCloud.failure(400, body("INVALID_ARGUMENT", "Thinking level minimal is not supported for this model."))
        assertFalse(f.badKey)
        assertEquals("Thinking level minimal is not supported for this model.", f.message)
    }

    @Test fun refusedAccessAndLimits() {
        assertTrue(GeminiCloud.failure(403, body("PERMISSION_DENIED", "Method doesn't allow unregistered callers.")).badKey)
        val busy = GeminiCloud.failure(429, body("RESOURCE_EXHAUSTED", "Quota exceeded"))
        assertTrue(busy.quota); assertFalse(busy.badKey)
        assertEquals("Gemini answered 503", GeminiCloud.failure(503, "<html>Service Unavailable</html>").message)
    }

    @Test fun theDeprecatedFallbackIsGone() {
        assertFalse("gemini-3.1-flash-lite" in GeminiCloud.FALLBACK_MODELS)
        assertFalse(GeminiCloud.DEFAULT_MODEL in GeminiCloud.FALLBACK_MODELS)
    }

    @Test fun aFunctionAnswerCarriesTheCallsId() {
        val r = JSONObject().put("ok", true)
        val withId = functionAnswer(JSONObject().put("name", "sum").put("id", "c-7").put("args", JSONObject()), r)
        assertEquals("c-7", withId.getString("id")); assertEquals("sum", withId.getString("name"))
        assertFalse(functionAnswer(JSONObject().put("name", "sum"), r).has("id"))
    }
}
