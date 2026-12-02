package app.passbook.ask

import android.content.Context
import app.passbook.ai.GeminiCloud
import app.passbook.ai.OnDevice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The owner's choice to let Gemini cloud read questions Passbook cannot read on the phone. Off unless turned on; needs a saved key.
 * Kept on this phone with the other AI choices, never in a backup. The Settings page can place [AskCloudRow] as it is.
 */
object AskSettings {
    private const val PREFS = "passbook-ask"
    private const val CLOUD = "cloudQuestions"
    const val TITLE = "Use Gemini cloud for questions"
    const val CONSENT = "Only the words of your question and today's date are sent to Google. Your transactions, balances, payee names and routines are not."
    val cloud = MutableStateFlow(false)
    @Volatile private var loaded = false

    fun load(context: Context) {
        if (loaded) return
        cloud.value = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(CLOUD, false)
        loaded = true
    }

    fun set(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(CLOUD, on).apply()
        cloud.value = on; loaded = true
    }
}

/** Gemini Nano on the phone, through the app's one door to it ([OnDevice]): foreground only, one small prompt, a short answer. */
class NanoQueryModel : QueryModel {
    override val source = Source.Nano
    override val timeoutMs = 25_000L

    override suspend fun unavailable(): String? {
        if (!OnDevice.foreground) return "On-device Gemini answers only while Passbook is open."
        return when (OnDevice.state()) {
            OnDevice.State.Ready -> null
            OnDevice.State.Downloading -> "On-device Gemini is still downloading."
            OnDevice.State.Downloadable -> "On-device Gemini is not downloaded on this phone."
            OnDevice.State.Unavailable -> "On-device model is not available on this phone."
        }
    }

    override suspend fun complete(prompt: String): String = when (val a = OnDevice.ask(null, prompt, maxOutputTokens = 300, timeoutMs = timeoutMs - 1_000, temperature = 0f)) {
        is OnDevice.Text -> a.text
        is OnDevice.Refused -> throw ModelFailed(when (a.why) {
            OnDevice.Why.Unavailable -> "On-device model is not available on this phone."
            OnDevice.Why.Background -> "On-device Gemini answers only while Passbook is open."
            OnDevice.Why.Quota -> "On-device Gemini has reached the phone's limit for now."
            OnDevice.Why.Busy -> "On-device Gemini is busy with something else."
            OnDevice.Why.TooLarge -> "The question was too long for on-device Gemini."
            OnDevice.Why.TimedOut -> "On-device Gemini took too long to answer."
            OnDevice.Why.Failed -> "On-device Gemini could not answer."
        })
    }
}

/**
 * Gemini over the network with the owner's own key, used only when [AskSettings.cloud] is on. Sent: the prompt [Prompt] builds, which
 * holds the question's words, today's date and the fixed schema, and nothing from the ledger.
 */
class CloudQueryModel(private val key: () -> String?, private val model: () -> String, private val enabled: () -> Boolean) : QueryModel {
    override val source = Source.Cloud
    override val timeoutMs = 30_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override suspend fun unavailable(): String? = when {
        !enabled() -> "Gemini cloud for questions is off."
        key() == null -> "Gemini cloud needs your API key, saved under Reader."
        else -> null
    }

    override suspend fun complete(prompt: String): String {
        val k = key() ?: throw ModelFailed("Gemini cloud needs your API key, saved under Reader.")
        // The request blocks on the network, so it runs apart: a cancel or a time-out returns at once and its late answer is dropped.
        val call = scope.async { GeminiCloud.ask(k, model(), prompt) }
        return try { call.await() } catch (e: GeminiCloud.Failed) {
            throw ModelFailed(if (e.quota) "Gemini cloud is over its limit for now." else "Gemini cloud could not answer (${e.code}).")
        } catch (e: java.io.IOException) {
            throw ModelFailed("Gemini cloud could not be reached. Check the connection.")
        } finally { call.cancel() }
    }
}
