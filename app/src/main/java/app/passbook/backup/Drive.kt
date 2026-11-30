package app.passbook.backup

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * The few Google Drive calls a backup needs, over plain HTTPS with the owner's own access token.
 * The token carries the `drive.file` permission only: the app can see and change the files it created itself and nothing else in the Drive.
 * Every call blocks; callers run them off the main thread.
 */
class DriveApi(private val token: String, private val base: String = "https://www.googleapis.com") {
    /** [reason] is Google's own short code for the failure ("accessNotConfigured", "insufficientPermissions", "storageQuotaExceeded"…), when it gave one. */
    class Failed(val code: Int, val reason: String, message: String) : IOException(message)

    data class Remote(val id: String, val name: String, val sizeBytes: Long, val createdAt: Long)

    private fun open(method: String, url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = method
        connectTimeout = 20_000; readTimeout = 60_000
        setRequestProperty("Authorization", "Bearer $token")
    }

    private fun fail(c: HttpURLConnection): Nothing {
        val code = c.responseCode
        val text = c.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
        val error = runCatching { JSONObject(text).getJSONObject("error") }.getOrNull()
        val reason = error?.optJSONArray("errors")?.optJSONObject(0)?.optString("reason").orEmpty().ifEmpty { error?.optString("status").orEmpty() }
        throw Failed(code, reason, error?.optString("message").orEmpty().take(160).ifEmpty { "Google Drive answered $code" })
    }

    private fun json(method: String, url: String, body: JSONObject? = null): JSONObject {
        val c = open(method, url)
        try {
            if (body != null) {
                c.doOutput = true; c.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            if (c.responseCode !in 200..299) fail(c)
            val text = c.inputStream.bufferedReader().use { it.readText() }
            return try { if (text.isBlank()) JSONObject() else JSONObject(text) } catch (e: org.json.JSONException) { throw Failed(502, "", "Google Drive sent an unreadable answer") }
        } finally { c.disconnect() }
    }

    private fun q(text: String) = URLEncoder.encode(text, "UTF-8")
    private fun remote(o: JSONObject) = Remote(o.getString("id"), o.optString("name"), o.optString("size").toLongOrNull() ?: 0L,
        runCatching { Instant.parse(o.optString("createdTime")).toEpochMilli() }.getOrDefault(0L))

    /** The folder backups go into, made on first use. Its id is stable, so callers may remember it. */
    fun folder(name: String = FOLDER): String {
        val query = "name = '${name.replace("'", "\\'")}' and mimeType = '$FOLDER_TYPE' and trashed = false"
        val found = json("GET", "$base/drive/v3/files?spaces=drive&fields=${q("files(id,name)")}&q=${q(query)}").optJSONArray("files")
        found?.optJSONObject(0)?.optString("id")?.takeIf { it.isNotEmpty() }?.let { return it }
        return json("POST", "$base/drive/v3/files?fields=id", JSONObject().put("name", name).put("mimeType", FOLDER_TYPE)).getString("id")
    }

    /** Backups in [folderId], newest first. */
    fun list(folderId: String): List<Remote> {
        val query = "'$folderId' in parents and trashed = false"
        val files = json("GET", "$base/drive/v3/files?spaces=drive&pageSize=100&orderBy=${q("createdTime desc")}&fields=${q("files(id,name,size,createdTime)")}&q=${q(query)}").optJSONArray("files") ?: JSONArray()
        return (0 until files.length()).mapNotNull { files.optJSONObject(it) }.map(::remote).sortedByDescending { it.createdAt }
    }

    /** Sends [file] in one streamed request after agreeing the upload with Drive, so a large backup is never held in memory. */
    fun upload(folderId: String, name: String, file: File): Remote {
        val start = open("POST", "$base/upload/drive/v3/files?uploadType=resumable&fields=${q("id,name,size,createdTime")}")
        val session = try {
            start.doOutput = true
            start.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            start.setRequestProperty("X-Upload-Content-Type", "application/zip")
            start.setRequestProperty("X-Upload-Content-Length", file.length().toString())
            start.outputStream.use { it.write(JSONObject().put("name", name).put("parents", JSONArray().put(folderId)).toString().toByteArray()) }
            if (start.responseCode !in 200..299) fail(start)
            start.getHeaderField("Location") ?: throw Failed(502, "", "Google Drive did not say where to send the file")
        } finally { start.disconnect() }

        val put = open("PUT", session)
        try {
            put.doOutput = true; put.readTimeout = 180_000
            put.setRequestProperty("Content-Type", "application/zip")
            put.setFixedLengthStreamingMode(file.length())
            put.outputStream.use { out -> file.inputStream().use { it.copyTo(out, 256 * 1024) } }
            if (put.responseCode !in 200..299) fail(put)
            return remote(JSONObject(put.inputStream.bufferedReader().use { it.readText() }))
        } finally { put.disconnect() }
    }

    fun download(id: String, to: File) {
        val c = open("GET", "$base/drive/v3/files/$id?alt=media")
        try {
            c.readTimeout = 180_000
            if (c.responseCode !in 200..299) fail(c)
            to.parentFile?.mkdirs()
            c.inputStream.use { input -> to.outputStream().use { input.copyTo(it, 256 * 1024) } }
        } finally { c.disconnect() }
    }

    fun delete(id: String) {
        val c = open("DELETE", "$base/drive/v3/files/$id")
        try { if (c.responseCode !in 200..299 && c.responseCode != 404) fail(c) } finally { c.disconnect() }
    }

    companion object {
        const val FOLDER = "Passbook backups"
        private const val FOLDER_TYPE = "application/vnd.google-apps.folder"
    }
}

/** The decisions around Drive backups that need no network, kept apart so they can be tested. */
object DrivePolicy {
    /** How many backups are kept in Drive. Older ones the app made are removed after a new one is safely there. */
    const val KEEP = 7
    private val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm")

    /** "passbook-backup-2026-11-14-1442.zip": the minute is in the name so two backups on one day do not look like one. */
    fun name(now: Long, zone: ZoneId, demo: Boolean): String =
        (if (demo) "passbook-demo-backup-" else "passbook-backup-") + Instant.ofEpochMilli(now).atZone(zone).format(stamp) + ".zip"

    /** What to remove once [files] includes the newest upload: everything of ours beyond the newest [keep]. Files with other names are left alone. */
    fun toDelete(files: List<DriveApi.Remote>, keep: Int = KEEP, demo: Boolean = false): List<DriveApi.Remote> {
        val prefix = if (demo) "passbook-demo-backup-" else "passbook-backup-"
        return files.filter { it.name.startsWith(prefix) && it.name.endsWith(".zip") }.sortedByDescending { it.createdAt }.drop(keep)
    }

    /** True when the answer means the saved permission is no longer good and the owner must approve again. */
    fun needsApproval(e: DriveApi.Failed): Boolean = e.code == 401 || (e.code == 403 && e.reason in setOf("insufficientPermissions", "insufficientFilePermissions", "PERMISSION_DENIED"))

    /** What went wrong, in words for the owner, with what to do about it where there is something to do. */
    fun explain(e: Exception): String = when {
        e is DriveApi.Failed && (e.reason == "accessNotConfigured" || e.reason == "SERVICE_DISABLED" || e.message.orEmpty().contains("has not been used in project")) ->
            "Google Drive is not switched on for this app's Google Cloud project. Enable the Google Drive API there, then try again."
        e is DriveApi.Failed && e.reason in setOf("storageQuotaExceeded", "quotaExceeded") -> "Your Google Drive is full. Free some space, then try again."
        e is DriveApi.Failed && needsApproval(e) -> "Google needs you to approve Drive access again."
        e is DriveApi.Failed && (e.code == 429 || e.code >= 500) -> "Google Drive is busy (${e.code}). Try again in a few minutes."
        e is DriveApi.Failed -> "Google Drive refused the request (${e.code})."
        e is BackupRunner.NoPassword -> "Nothing was sent. Set a backup password first: backups go to Google Drive only locked with it."
        e is BackupRunner.Busy -> e.message.orEmpty()
        e is BackupFormat.BadBackup -> e.message.orEmpty()
        e is java.net.UnknownHostException || e is java.net.SocketTimeoutException || e is java.net.ConnectException -> "No connection to Google Drive. Check the internet connection and try again."
        e is IOException -> "The connection to Google Drive dropped. Try again."
        else -> "Something unexpected stopped it (${e.javaClass.simpleName})."
    }

    fun size(bytes: Long): String = when {
        bytes >= 1024 * 1024 -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
        bytes >= 1024 -> "${bytes / 1024} KB"
        else -> "$bytes bytes"
    }
}
