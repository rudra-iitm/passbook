package app.passbook.backup

import android.app.PendingIntent
import android.content.Context
import android.net.Uri
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.passbook.PassbookApp
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/**
 * Backups kept in the owner's own Google Drive, in a folder called "Passbook backups".
 * The file is the same zip "Save a backup file" writes. The app asks only for permission to the files it creates there.
 */
object DriveBackup {
    const val SCOPE = "https://www.googleapis.com/auth/drive.file"
    private const val WORK = "passbook-drive-backup"

    /** Either a token to work with, or the screen Google wants shown before it will give one. */
    sealed interface Access {
        data class Granted(val token: String) : Access
        data class NeedsApproval(val prompt: PendingIntent) : Access
    }

    private fun prefs(context: Context) = context.getSharedPreferences(BackupRunner.PREFS, Context.MODE_PRIVATE)
    fun lastAt(context: Context): Long? = prefs(context).getLong("driveLastAt", 0L).takeIf { it > 0 }
    fun lastError(context: Context): String? = prefs(context).getString("driveLastError", null)
    fun auto(context: Context): Boolean = prefs(context).getBoolean("driveAuto", false)

    /** Asks Google for Drive access. Permission granted earlier is reused without any screen. */
    suspend fun access(context: Context): Access {
        val request = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(SCOPE))).build()
        val r = Identity.getAuthorizationClient(context).authorize(request).await()
        val prompt = r.pendingIntent
        val token = r.accessToken
        return when {
            r.hasResolution() && prompt != null -> Access.NeedsApproval(prompt)
            token != null -> Access.Granted(token)
            else -> throw java.io.IOException("Google gave no access token.")
        }
    }

    /** Makes a backup, sends it to Drive, then removes the app's own backups beyond the newest [DrivePolicy.KEEP]. */
    suspend fun backupNow(app: PassbookApp, token: String): DriveApi.Remote = withContext(Dispatchers.IO) {
        val file = File(app.cacheDir, "drive-out.zip")
        try {
            BackupRunner.exportTo(app, file)
            val api = DriveApi(token)
            val folder = api.folder()
            val sent = api.upload(folder, DrivePolicy.name(System.currentTimeMillis(), ZoneId.systemDefault(), app.demo), file)
            // Only after the new one is safely there. A failure to tidy up is not a failed backup.
            try { DrivePolicy.toDelete(api.list(folder), demo = app.demo).forEach { api.delete(it.id) } } catch (e: java.io.IOException) { }
            prefs(app).edit().putLong("driveLastAt", System.currentTimeMillis()).remove("driveLastError").apply()
            sent
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            prefs(app).edit().putString("driveLastError", DrivePolicy.explain(e)).apply()
            throw e
        } finally { file.delete() }
    }

    suspend fun list(token: String): List<DriveApi.Remote> = withContext(Dispatchers.IO) { DriveApi(token).let { it.list(it.folder()) } }

    private fun downloaded(context: Context) = File(context.cacheDir, "drive-in.zip")

    /**
     * Brings one backup down into the app's own storage, where the ordinary restore reads it. The copy is removed as soon as it has been
     * used: after a restore, when the owner backs out, and in any case the next time the app starts.
     */
    suspend fun fetch(app: PassbookApp, token: String, remote: DriveApi.Remote): Uri = withContext(Dispatchers.IO) {
        val file = downloaded(app)
        DriveApi(token).download(remote.id, file)
        Uri.fromFile(file)
    }

    /**
     * Removes the downloaded copy, if there is one, and the copy made of a file the owner picked ([BackupRunner.take]).
     * [uri] limits it to when that copy is the file in hand. Without one, everything backups leave behind is tidied.
     */
    fun discardDownload(context: Context, uri: Uri? = null) {
        val file = downloaded(context)
        if (uri == null || uri == Uri.fromFile(file)) file.delete()
        BackupRunner.discardPicked(context, uri)
        // With no file named this is the tidying done when the app starts, and that is also when the data kept from before a
        // restore is let go once its time is up: it must not wait for the owner to open the Backup page. Off the thread the app
        // starts on, since a copy can hold hundreds of PDFs to delete.
        if (uri == null) Thread({ BeforeRestore.tidy(context) }, "tidy-kept-copy").start()
    }

    /** Turns the daily backup on or off. It runs about once a day while there is a network and the battery is not low. */
    fun setAuto(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("driveAuto", on).apply()
        schedule(context)
    }

    /** Called when the app starts and when the setting changes: the system's schedule is made to match the setting. */
    fun schedule(context: Context) {
        val wm = WorkManager.getInstance(context)
        if (!auto(context)) { wm.cancelUniqueWork(WORK); return }
        val request = PeriodicWorkRequestBuilder<DriveBackupWorker>(24, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).setRequiresBatteryNotLow(true).build())
            .setInitialDelay(1, TimeUnit.HOURS)   // the owner has usually just made one by hand
            .build()
        wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }
}

/** The daily backup. It never shows a screen: if Google wants approval again, it records that and waits for the owner to open Backup. */
class DriveBackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as PassbookApp
        if (app.demo || !DriveBackup.auto(app)) return Result.success()
        val prefs = app.getSharedPreferences(BackupRunner.PREFS, Context.MODE_PRIVATE)
        return try {
            when (val a = DriveBackup.access(app)) {
                is DriveBackup.Access.NeedsApproval -> { prefs.edit().putString("driveLastError", "Google needs you to approve Drive access again. Open Backup and tap Back up now.").apply(); Result.success() }
                is DriveBackup.Access.Granted -> { DriveBackup.backupNow(app, a.token); Result.success() }
            }
        } catch (e: CancellationException) { throw e }
        catch (e: BackupRunner.Busy) { Result.retry() }   // a sync is running; the system tries again shortly
        catch (e: Exception) {
            android.util.Log.w("Passbook", "Drive backup stopped: ${e.javaClass.simpleName}")
            if (prefs.getString("driveLastError", null) == null) prefs.edit().putString("driveLastError", DrivePolicy.explain(e)).apply()
            if (e is java.io.IOException && !(e is DriveApi.Failed && e.code in 400..499)) Result.retry() else Result.success()
        }
    }
}
