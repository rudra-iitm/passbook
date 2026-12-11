package app.passbook

import android.content.Context

/**
 * Starts reading, all at once, the preference files that [PassbookApp.onCreate] reads one after another.
 *
 * Android reads a preferences file on a background thread of its own the first time the file is asked for, and the first value
 * read from it waits for that thread. The startup loads ask for about ten files in turn, so on a slow disk the main thread waited
 * for each read in sequence (10–40 ms apiece on the emulator). Asking for every file first lets the reads overlap; the loads that
 * follow are unchanged, still run on the main thread and still finish before any screen or worker can read their values.
 *
 * A name missing from this list only loses the overlap for that file; a name no longer used costs one empty lookup.
 */
object PrefsPrefetch {
    private val files = listOf(
        "passbook-app", "passbook-sync", "passbook-holding-names", "passbook-profile", "passbook-profile-sample", "passbook-secrets", "passbook-budget",
        "passbook-held", "passbook-health", "passbook-extras", "passbook-goals", "passbook-backup",
    )

    fun start(context: Context) { files.forEach { context.getSharedPreferences(it, Context.MODE_PRIVATE) } }
}
