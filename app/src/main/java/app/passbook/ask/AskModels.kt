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
    /**
     * Full context's consent for the sample ledger, kept apart as routines, categories and payee aliases are: a "yes" given while trying
     * invented data never sends the real ledger anywhere.
     */
    const val SAMPLE_PREFS = "passbook-ask-sample"
    private const val CLOUD = "cloudQuestions"
    const val TITLE = "Use Gemini cloud for questions"
    const val CONSENT = "Only the words of your question and today's date are sent to Google. Your transactions, balances, payee names and routines are not."
    val cloud = MutableStateFlow(false)
    @Volatile private var loaded = false

    /**
     * One rule, with no switches: with a Gemini key saved, questions go to Gemini with the records needed to answer them (full
     * context); without one they are read on this phone by on-device Gemini. Read from the key whenever a page asks.
     */
    fun load(context: Context) = refresh(context)
    fun refresh(context: Context) {
        val key = runCatching { app.passbook.ai.Secrets(context).geminiKey != null }.getOrDefault(false)
        cloud.value = key; fullContext.value = key; loaded = true
    }

    fun set(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(CLOUD, on).apply()
        cloud.value = on; loaded = true
    }

    // ---- Full context ----

    private const val FULL = "fullContext"
    private const val FULL_AT = "fullContextConsentAt"
    const val FULL_TITLE = "Full context"
    const val FULL_LABEL = "Full context · Gemini"
    /** Exactly what is sent and to whom, as the consent screen says it. */
    const val FULL_SENT = "Your questions, and the parts of your records needed to answer them, are sent to Google's Gemini API using your own key: payees, amounts, dates, categories, tags, titles, notes, account names (last digits only), balances and holdings. Nothing is sent until you ask a question."
    /** The same words as the statement-reading consent ([app.passbook.ui.SourcesScreen]). */
    const val FULL_TIER = "With a free-tier key, Google may use that text to improve its products, and people at Google may read it. Google's own terms ask that personal information not be sent on the free tier, so use a key from a Google Cloud project with billing switched on. With a paid key, the text is not used that way."
    const val FULL_NEVER = "Never sent: full account or card numbers, statement or email text, your Gmail sign-in, your Gemini key or statement passwords. Figures are still worked out on this phone, and every figure in an answer is checked against your records."
    const val FULL_OFF = "Turning it off stops sending at once; questions are then read on this phone again."
    /** Off unless the owner agreed on the consent screen. A missing key also keeps it from sending ([fullContextReady]). */
    val fullContext = MutableStateFlow(false)
    /** When the owner agreed, in milliseconds; null if never or since turned off. */
    val fullContextAt = MutableStateFlow<Long?>(null)

    /** Whether this run is on the sample ledger ([app.passbook.PassbookApp.demo]), which lasts for the life of the process. */
    private fun onSample(context: Context): Boolean = (context.applicationContext as? app.passbook.PassbookApp)?.demo == true
    /** Where full context's consent is kept, for the sample ledger or the real one. */
    fun fullPrefsName(sample: Boolean): String = if (sample) SAMPLE_PREFS else PREFS

    fun loadFull(context: Context) = refresh(context)

    /** Only the consent screen turns it on, with [now] recorded as the moment of consent. Off clears the time. */
    fun setFullContext(context: Context, on: Boolean, now: Long = System.currentTimeMillis(), sample: Boolean = onSample(context)) {
        // Written at once: a question asked a moment later reads the flow, and a background process the disk.
        context.getSharedPreferences(fullPrefsName(sample), Context.MODE_PRIVATE).edit().putBoolean(FULL, on).also { e -> if (on) e.putLong(FULL_AT, now) else e.remove(FULL_AT) }.commit()
        fullContext.value = on; fullContextAt.value = if (on) now else null
    }

    /** Debug builds only ([askDebugModel]): full context answered by a scripted stand-in on the phone, with no key and nothing sent. Never saved. */
    val debugModel = MutableStateFlow(false)
    /** The scripted stand-in, when this build has one. */
    val debugStandIn: AgentModel? get() = askDebugModel

    /** Whether a question may go to Gemini with context now: the owner agreed and a key is saved. Pure. */
    fun fullContextReady(consented: Boolean, hasKey: Boolean): Boolean = consented && hasKey
}

/**
 * Gemini over the network with tools, for full context ([AskAgent]): the owner's own key and model, the reader's fallbacks when a model
 * is busy or gone. A cancel returns at once and the late answer is dropped, as [CloudQueryModel] does.
 */
class CloudAgentModel(private val key: () -> String?, private val model: () -> String) : AgentModel {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override suspend fun generate(system: String, contents: org.json.JSONArray, tools: org.json.JSONArray): org.json.JSONObject {
        val k = key() ?: throw AgentFailed("Gemini needs your API key, saved under Settings, Gemini.")
        var last: GeminiCloud.Failed? = null
        for (m in (listOf(model()) + GeminiCloud.FALLBACK_MODELS).distinct()) {
            val call = scope.async { GeminiCloud.generate(k, m, system, contents, tools) }
            try { return call.await() }
            catch (e: GeminiCloud.Failed) {
                last = e
                // A busy or unknown model, or one that cannot take this request, is worth another; a refused key or a spent
                // quota is the same on every model.
                if (e.badKey || e.code !in setOf(400, 404, 500, 502, 503, 504)) break
            } catch (e: java.io.IOException) { throw AgentFailed("Gemini could not be reached. Check the connection.") }
            finally { call.cancel() }
        }
        throw AgentFailed(when { last == null -> "Gemini could not answer."; last.quota -> "Gemini is over its limit for now."; last.badKey -> "Gemini refused the key (${last.code})."; else -> "Gemini could not answer (${last.code})." })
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
        key() == null -> "Gemini needs your API key, saved under Settings, Gemini."
        else -> null
    }

    override suspend fun complete(prompt: String): String {
        val k = key() ?: throw ModelFailed("Gemini needs your API key, saved under Settings, Gemini.")
        // The request blocks on the network, so it runs apart: a cancel or a time-out returns at once and its late answer is dropped.
        val call = scope.async { GeminiCloud.ask(k, model(), prompt) }
        return try { call.await() } catch (e: GeminiCloud.Failed) {
            throw ModelFailed(if (e.quota) "Gemini cloud is over its limit for now." else "Gemini cloud could not answer (${e.code}).")
        } catch (e: java.io.IOException) {
            throw ModelFailed("Gemini cloud could not be reached. Check the connection.")
        } finally { call.cancel() }
    }
}
