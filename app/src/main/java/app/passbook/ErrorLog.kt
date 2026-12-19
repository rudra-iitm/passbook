package app.passbook

import android.content.Context
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * A record, kept on the phone, of what went wrong: crashes, and failures the app caught and carried on from. Nothing is sent
 * anywhere; the owner can read it on the Activity log page and share it if they choose to. Entries hold where the failure was
 * and its kind and stack, never the contents of an email or a statement. The file is trimmed so it cannot grow without end.
 */
object ErrorLog {
    private const val MAX_BYTES = 120_000L
    private val stamp = DateTimeFormatter.ofPattern("d MMM HH:mm:ss").withZone(ZoneId.systemDefault())
    @Volatile private var file: File? = null

    /** One entry as text. Only the app's own frames and the first few lines of the stack are kept. */
    internal fun entry(at: Long, where: String, e: Throwable?, note: String? = null): String = buildString {
        append(stamp.format(Instant.ofEpochMilli(at))).append("  ").append(where)
        if (note != null) append("  ").append(note.take(160).replace('\n', ' '))
        if (e != null) {
            append("  ").append(e.javaClass.simpleName)
            e.stackTrace.filter { it.className.startsWith("app.passbook") }.take(5).forEach { append("\n    at ").append(it.className.removePrefix("app.passbook.")).append('.').append(it.methodName).append(':').append(it.lineNumber) }
            e.cause?.let { append("\n    caused by ").append(it.javaClass.simpleName) }
        }
        append('\n')
    }

    /**
     * Starts the log and records any crash before handing it on to the system as usual. A crash also leaves a mark, so the next
     * start can say once that the app closed ([crashedLastTime]); the log itself is never shown unasked.
     */
    fun install(context: Context) {
        file = File(context.filesDir, "activity-log.txt")
        mark = File(context.filesDir, CRASH_MARK)
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching { write(entry(System.currentTimeMillis(), "Crash", e)) }
            runCatching { mark?.writeText(System.currentTimeMillis().toString()) }
            before?.uncaughtException(thread, e)
        }
    }

    /** The file a crash leaves, the name the phone build has always used. */
    const val CRASH_MARK = "crashed.mark"
    @Volatile private var mark: File? = null

    /** True once after a crash: the mark is taken away as it is read, so the notice is given at one start only. */
    fun crashedLastTime(): Boolean = runCatching { mark?.takeIf { it.exists() }?.delete() == true }.getOrDefault(false)

    const val CRASH_NOTICE = "Passbook closed unexpectedly last time. If anything looks wrong, the Activity log under Profile, More, has the details."

    fun note(where: String, e: Throwable? = null, note: String? = null) { runCatching { write(entry(System.currentTimeMillis(), where, e, note)) } }

    @Synchronized private fun write(text: String) {
        val f = file ?: return
        f.appendText(text)
        if (f.length() > MAX_BYTES) f.writeText(f.readText().takeLast((MAX_BYTES / 2).toInt()).substringAfter('\n'))
    }

    fun read(): String = runCatching { file?.takeIf { it.exists() }?.readText() }.getOrNull().orEmpty()
    fun clear() { runCatching { file?.delete() } }
}
