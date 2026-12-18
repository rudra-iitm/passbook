package app.passbook.ai

import app.passbook.data.Email
import app.passbook.data.EmailReading
import app.passbook.data.PassbookDao
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * Reads stored emails. Order of readers, per email: Gemini in the cloud, then Gemini on the phone,
 * then the exact rules. A reader's answer is used only if it passes [Verify].
 *
 * One bad moment must not decide a whole run: an overloaded or rate-limited cloud is retried with
 * a pause and then with another model, and a single on-device error does not switch that reader off.
 * Emails that a lower reader handled are read again by the cloud the next time it is reachable.
 */
object Pipeline {
    sealed interface Status {
        data object Idle : Status
        data class Working(val done: Int, val total: Int, val using: String) : Status
        data class Finished(val read: Int, val note: String?) : Status
    }

    private class CloudDown(val why: String) : Exception(why)
    private val RETRY = setOf(429, 500, 502, 503, 504)

    /** One chunk through the cloud, riding out overload and per-minute limits. Throws [CloudDown] when it should be given up for this run. */
    private suspend fun cloudChunk(key: String, models: MutableList<String>, chunk: List<Email>, onWait: (String) -> Unit): List<Extracted?> {
        var last = ""
        while (models.isNotEmpty()) {
            val model = models.first()
            for (pause in listOf(0L, 4_000L, 12_000L, 30_000L)) {
                if (pause > 0) { onWait("Gemini cloud is busy; trying again in ${pause / 1000}s"); delay(pause) }
                try { return GeminiCloud.extract(key, model, chunk) }
                catch (e: GeminiCloud.Failed) {
                    last = "$model: ${e.code} ${e.message}"
                    when {
                        e.badKey -> throw CloudDown("Gemini cloud rejected the key (${e.code}: ${e.message}).")
                        e.code == 400 || e.code == 404 -> break   // unknown model, or one that cannot take this request: move to the next one
                        e.code in RETRY -> continue     // busy or rate-limited: pause and retry
                        else -> throw CloudDown("Gemini cloud failed (${e.code}: ${e.message}).")
                    }
                } catch (e: java.io.IOException) {
                    last = "no connection"; continue
                }
            }
            models.removeAt(0)   // this model stayed unavailable through every retry
        }
        throw CloudDown("Gemini cloud stayed unavailable ($last).")
    }

    /**
     * Whether an email a fallback reader handled should go to the cloud again. Not when the cloud has already been asked and its
     * answer was unusable: such a rules reading is stored with `agreesWithRules = false`, and asking again every half hour
     * would spend the key on the same email forever. "Read again" clears every reading and so asks afresh.
     */
    internal fun cloudDue(r: EmailReading): Boolean = r.readBy != "cloud" && !(r.readBy == "rules" && r.agreesWithRules == false)

    /** The exact rules must never stop a run: a date or number they cannot parse means "not a wording the rules know". */
    private fun rulesReading(email: Email): EmailReading? = try { Verify.fromRules(email) } catch (e: RuntimeException) { null }

    /**
     * What is kept of a reading: exactly what the reader said. A stored reading is source data, like the email itself; where it
     * and the exact rules differ, [Verify.settle] combines them in memory each time the ledger is built, and never writes back.
     * Only two marks are added: whether a model agreed with the rules, and that the cloud was asked and gave nothing usable.
     */
    internal fun stored(reading: EmailReading, rules: EmailReading?, cloudUnusable: Boolean): EmailReading =
        if (reading.readBy == "rules") (if (cloudUnusable) reading.copy(agreesWithRules = false) else reading)
        else reading.copy(agreesWithRules = reading.agreesWithRules ?: Verify.agree(reading, rules))

    /**
     * After the rules change ([app.passbook.gmail.Readers.VERSION]), each stored reading the rules made is replaced by what the
     * rules make of that email now, keeping the mark that the cloud was asked and gave nothing usable. A model's reading is left as it
     * was, but where the rules read nothing before and read a payment now, it is marked so the ledger settles it against them.
     * Only readings change: the transaction made from an email keeps its id, which stays with the email ([app.passbook.gmail.Ingest]).
     */
    suspend fun readAgainByRules(dao: PassbookDao) {
        val byId = dao.allEmails().associateBy { it.id }
        val changed = dao.allReadings().mapNotNull { old ->
            val e = byId[old.emailId] ?: return@mapNotNull null
            val rules = rulesReading(e)
            val now = if (old.readBy == "rules") (rules ?: EmailReading(e.id, "rules", "none")).let { if (old.agreesWithRules == false) it.copy(agreesWithRules = false) else it }
                else if (old.agreesWithRules == null && rules != null) old.copy(agreesWithRules = Verify.agree(old, rules)) else old
            now.takeIf { it != old }
        }
        if (changed.isNotEmpty()) dao.insertReadings(changed)
    }

    suspend fun run(dao: PassbookDao, apiKey: String?, model: String, onProgress: (Status) -> Unit): Status {
        val hasKey = !apiKey.isNullOrBlank()
        val existing = dao.allReadings().associateBy { it.emailId }
        // With a key, anything the cloud has not read yet is due, including emails a fallback reader handled earlier.
        val todo = dao.allEmails().sortedByDescending { it.receivedAt }.filter { e -> existing[e.id].let { it == null || (hasKey && cloudDue(it)) } }
        if (todo.isEmpty()) return Status.Finished(0, null)

        var cloud = hasKey
        val models = (listOf(model) + GeminiCloud.FALLBACK_MODELS).distinct().toMutableList()
        var device = GeminiNano.ready()
        var deviceErrors = 0
        val notes = LinkedHashSet<String>()
        if (!hasKey) notes += "No Gemini key saved, so the cloud reader was skipped."
        var done = 0

        for (chunk in todo.chunked(8)) {
            val using = if (cloud) "Gemini cloud" else if (device) "on-device Gemini" else "rules"
            onProgress(Status.Working(done, todo.size, using))
            val fromCloud = if (cloud) try {
                cloudChunk(apiKey!!, models, chunk) { onProgress(Status.Working(done, todo.size, it)) }
            } catch (e: CloudDown) { cloud = false; notes += e.why + " The remaining emails were read on the phone and will go to the cloud on the next run."; null } else null

            val readings = ArrayList<EmailReading>(chunk.size)
            chunk.forEachIndexed { i, email ->
                val rules = rulesReading(email)
                val said = fromCloud?.getOrNull(i)
                var reading = said?.let { Verify.toReading(it, email, "cloud") }
                // The cloud sees only the head of a long email. If it finds nothing where the exact rules, which read all of it,
                // found a transaction, the rules are right.
                if (reading?.kind == "none" && rules != null) reading = null
                // The cloud was asked about this email and gave nothing usable: an answer that failed the checks, or no answer for it at
                // all (left out of the batch, or the batch could not be parsed). Either way it is marked as asked, so the same email is
                // not sent again on every sync; "Read again" clears the mark.
                val cloudUnusable = fromCloud != null && reading == null
                // An earlier fallback reading is kept as it is while the cloud is away; there is no point redoing it on the phone.
                if (reading == null) reading = existing[email.id]
                if (reading == null && device) {
                    reading = try { GeminiNano.extract(email)?.let { Verify.toReading(it, email, "device") }.also { deviceErrors = 0 } }
                    catch (e: CancellationException) { throw e }
                    catch (e: GeminiNano.Refused) {
                        // The system has said no for a reason that will not change during this run: stop asking, and say which reason.
                        if (!OnDevice.worthRetrying(e.why)) {
                            device = false
                            if (e.why != OnDevice.Why.Background) notes += when (e.why) {
                                OnDevice.Why.Quota -> "On-device Gemini has used its battery allowance for now; the exact rules read the rest."
                                OnDevice.Why.TooLarge -> "An email was too long for on-device Gemini; the exact rules read the rest."
                                else -> "On-device Gemini is not available on this phone right now; the exact rules read the rest."
                            }
                        } else if (++deviceErrors >= 3) { device = false; notes += "On-device Gemini stopped answering (${e.message?.take(90)}); the exact rules read the rest." }
                        else delay(if (e.why == OnDevice.Why.Busy) 1500L * (1 shl (deviceErrors - 1)) else 1500L)
                        null
                    }
                    catch (e: Exception) {
                        if (++deviceErrors >= 3) { device = false; notes += "On-device Gemini stopped answering (${e.message?.take(90) ?: e.javaClass.simpleName}); the exact rules read the rest." }
                        delay(1500); null
                    }
                }
                if (reading == null) reading = rules ?: EmailReading(email.id, "rules", "none")
                readings += stored(reading, rules, cloudUnusable)
            }
            dao.insertReadings(readings)
            done += chunk.size
        }
        return Status.Finished(done, notes.joinToString(" ").ifEmpty { null })
    }
}
