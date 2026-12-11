package app.passbook.ui

import android.content.Context
import android.content.Intent
import app.passbook.PassbookApp
import app.passbook.sync.SyncState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * "Delete all my data": everything Passbook holds on this phone goes, and the app starts again as on the day it was installed.
 * Google is also asked to forget the access it gave (best effort: without a connection the phone's own copy is still deleted).
 */
object Wipe {
    /**
     * Not on sample data. Deleting everything deletes the real data kept beside the sample, which is not on screen there, so the row
     * stays where it is looked for but deletes nothing and says why ([SAMPLE_NOTE]). Left out without a word, it looked missing.
     */
    fun offered(sample: Boolean): Boolean = !sample
    const val SAMPLE_CAPTION = "Not offered on sample data"
    const val SAMPLE_NOTE = "This is sample data, so nothing of yours is on screen to delete. Your own records are kept apart and are untouched. To delete them, leave sample data from the banner on Home, then come back to this row."
    /** Deletes everything inside each folder. Returns the folders something could not be deleted from. Plain Kotlin, so it is tested. */
    fun emptyFolders(dirs: List<File>): List<File> = dirs.filter { d ->
        d.listFiles().orEmpty().forEach { it.deleteRecursively() }
        d.listFiles().orEmpty().isNotEmpty()
    }

    /** Asks Google to withdraw the Gmail and Drive access this app was given, for every account. Never throws. */
    private suspend fun revokeGoogle(context: Context) {
        val scopes = listOf(app.passbook.gmail.Gmail.SCOPE, app.passbook.backup.DriveBackup.SCOPE)
        val accounts = listOf<String?>(null) + app.passbook.sync.GmailAccounts.list(context)
        for (email in accounts) for (scope in scopes) runCatching {
            val request = com.google.android.gms.auth.api.identity.AuthorizationRequest.builder().setRequestedScopes(listOf(com.google.android.gms.common.api.Scope(scope)))
                .apply { if (email != null) setAccount(android.accounts.Account(email, "com.google")) }.build()
            // Only access already granted is looked up; nothing is shown and nothing new is asked for.
            val token = com.google.android.gms.auth.api.identity.Identity.getAuthorizationClient(context).authorize(request).await().takeUnless { it.hasResolution() }?.accessToken ?: return@runCatching
            withContext(Dispatchers.IO) {
                // Revoking one token withdraws the whole grant. The token goes in the body, never in the address.
                val c = java.net.URL("https://oauth2.googleapis.com/revoke").openConnection() as java.net.HttpURLConnection
                try {
                    c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 10_000; c.readTimeout = 10_000
                    c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                    c.outputStream.use { it.write(("token=" + java.net.URLEncoder.encode(token, "UTF-8")).toByteArray()) }
                    c.responseCode
                } finally { c.disconnect() }
                com.google.android.gms.auth.GoogleAuthUtil.clearToken(context, token)
            }
        }
        runCatching { com.google.android.gms.auth.api.identity.Identity.getSignInClient(context).signOut().await() }
    }

    /** Deletes everything and restarts the app at its first page. Does not return. */
    suspend fun everything(app: PassbookApp) {
        withTimeoutOrNull(20_000) { revokeGoogle(app) }
        withContext(Dispatchers.IO) {
            // Nothing may start again or still be writing: background work is cancelled and a running sync is waited for (not forever).
            runCatching { androidx.work.WorkManager.getInstance(app).cancelAllWork().result.get() }
            withTimeoutOrNull(30_000) { SyncState.lock.lock() }
            runCatching { app.db.close() }; runCatching { app.statements.close() }
            runCatching { java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry("passbook") }
            val prefsDir = File(app.applicationInfo.dataDir, "shared_prefs")
            prefsDir.listFiles().orEmpty().map { it.name.removeSuffix(".xml") }.forEach { name ->
                runCatching { app.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit(); app.deleteSharedPreferences(name) }
            }
            // The databases (with the copies kept before restores and upgrades, under files/backups), statements, documents and caches.
            emptyFolders(listOf(app.getDatabasePath("passbook.db").parentFile!!, app.filesDir, app.cacheDir, app.noBackupFilesDir, prefsDir))
        }
        // The home screen keeps the last figures drawn until told otherwise, and the app is about to end.
        runCatching { PassbookWidget.blank(app) }
        val restart = app.packageManager.getLaunchIntentForPackage(app.packageName)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        app.startActivity(restart)
        Runtime.getRuntime().exit(0)
    }
}
