package app.passbook.ai

import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.SystemInstruction
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The one door to Gemini Nano (Android AICore, through ML Kit's Prompt API). Everything on-device goes through [ask], so the rules
 * the system imposes are handled in one place:
 *  - the model answers only while the app is the foreground app, so background work never tries;
 *  - one request at a time, since a second concurrent one is refused as busy;
 *  - every request has a time limit and can be cancelled;
 *  - a spent battery quota switches the model off for the rest of the process instead of being hit again and again.
 * Callers always get an [Answer]; they never see an exception, and they must have a non-model path for every [Refused].
 */
object OnDevice {
    enum class State { Ready, Downloadable, Downloading, Unavailable }
    enum class Why { Unavailable, Background, Quota, Busy, TooLarge, TimedOut, Failed }

    sealed interface Answer
    data class Text(val text: String) : Answer
    data class Refused(val why: Why, val detail: String = "") : Answer

    /** Kept current by the application: true while one of its screens is in front. */
    @Volatile var foreground: Boolean = false
    @Volatile private var quotaSpent = false
    private val gate = Mutex()
    private val model: GenerativeModel by lazy { Generation.getClient() }

    suspend fun state(): State = try {
        when (model.checkStatus()) {
            FeatureStatus.AVAILABLE -> State.Ready
            FeatureStatus.DOWNLOADABLE -> State.Downloadable
            FeatureStatus.DOWNLOADING -> State.Downloading
            else -> State.Unavailable
        }
    } catch (e: CancellationException) { throw e } catch (e: Exception) { State.Unavailable }   // no AICore on this phone, or it is too old

    /** Asks the system to fetch the model. Only ever called from something the owner tapped: the download is large. */
    fun download(): Flow<DownloadStatus> = model.download()

    /** Whether a request made now could be answered. Cheap enough to call before building a prompt. */
    suspend fun usable(): Boolean = foreground && !quotaSpent && state() == State.Ready

    suspend fun ask(system: String?, prompt: String, maxOutputTokens: Int, timeoutMs: Long, temperature: Float = 0.2f): Answer {
        if (!foreground) return Refused(Why.Background)
        if (quotaSpent) return Refused(Why.Quota)
        if (state() != State.Ready) return Refused(Why.Unavailable)
        // The time limit covers the wait for another request to finish as well as the answer itself.
        return withTimeoutOrNull(timeoutMs) { gate.withLock {
            try {
                val canInstruct = system != null && runCatching { model.isSystemPromptAvailable() }.getOrDefault(false)
                // Older Nano versions take no system instruction; there the instruction leads the prompt instead.
                val text = TextPart(if (system != null && !canInstruct) "$system\n\n$prompt" else prompt)
                val configure: com.google.mlkit.genai.prompt.GenerateContentRequest.Builder.() -> Unit = {
                    this.temperature = temperature; topK = 10; candidateCount = 1; this.maxOutputTokens = maxOutputTokens
                }
                val request = if (canInstruct) generateContentRequest(SystemInstruction(system!!), text, configure) else generateContentRequest(text, configure)
                val response = model.generateContent(request)
                val out = response.candidates.firstOrNull()?.text?.trim().orEmpty()
                if (out.isEmpty()) Refused(Why.Failed, "empty answer") else Text(out)
            } catch (e: CancellationException) { throw e }
            catch (e: GenAiException) { Refused(why(e.errorCode), "code ${e.errorCode}").also { if (it.why == Why.Quota) quotaSpent = true } }
            catch (e: Exception) { Refused(Why.Failed, e.javaClass.simpleName) }
        } } ?: Refused(Why.TimedOut)
    }

    /** What an AICore error code means for the caller. */
    internal fun why(code: Int): Why = when (code) {
        GenAiException.ErrorCode.BACKGROUND_USE_BLOCKED -> Why.Background
        GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED -> Why.Quota
        GenAiException.ErrorCode.BUSY -> Why.Busy
        GenAiException.ErrorCode.REQUEST_TOO_LARGE -> Why.TooLarge
        GenAiException.ErrorCode.NOT_AVAILABLE, GenAiException.ErrorCode.NOT_SUPPORTED, GenAiException.ErrorCode.AICORE_INCOMPATIBLE,
        GenAiException.ErrorCode.NEEDS_SYSTEM_UPDATE, GenAiException.ErrorCode.NOT_ENOUGH_DISK_SPACE -> Why.Unavailable
        else -> Why.Failed
    }

    /** Whether trying the same request again in this run can help. */
    internal fun worthRetrying(why: Why): Boolean = why == Why.Busy || why == Why.TimedOut || why == Why.Failed
}
