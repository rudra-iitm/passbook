package app.passbook.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Holds the Gemini API key, encrypted with a key that never leaves the phone's secure hardware. */
class Secrets(context: Context) {
    private val prefs = context.getSharedPreferences("passbook-secrets", Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey("passbook", null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("passbook", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    private fun read(name: String): String? = runCatching {
        val raw = Base64.decode(prefs.getString(name, null) ?: return null, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, 12)) }
        String(cipher.doFinal(raw, 12, raw.size - 12))
    }.getOrNull()

    private fun write(name: String, value: String?) {
        if (value.isNullOrBlank()) { prefs.edit().remove(name).apply(); return }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        prefs.edit().putString(name, Base64.encodeToString(cipher.iv + cipher.doFinal(value.trim().toByteArray()), Base64.NO_WRAP)).apply()
    }

    var geminiKey: String?
        get() = read("gemini")
        set(value) = write("gemini", value)

    /** The password that opens statement PDFs from one sender. Stored the same way as the Gemini key; used only on this phone. */
    fun statementPasswords(sender: String): List<String> = passwordsAt("pdf:$sender")
    private fun passwordsAt(name: String): List<String> = read(name)?.split('\n')?.filter { it.isNotBlank() }.orEmpty()
    /** Adds to the passwords known for this sender; the newest is tried first. */
    fun addStatementPassword(sender: String, value: String) {
        val v = value.trim()
        if (v.isNotEmpty()) write("pdf:$sender", (listOf(v) + statementPasswords(sender).filter { it != v }).take(6).joinToString("\n"))
    }

    /** When set, every backup the app writes is locked with it ([app.passbook.backup.BackupCrypto]). Kept here so daily Drive backups need no typing. */
    var backupPassword: String?
        get() = read("backup")
        set(value) = write("backup", value?.takeIf { it.isNotEmpty() })

    /**
     * Every secret held here: the Gemini key, the statement passwords of every sender and the backup password. For Ask's full context to
     * remove wherever it appears in what it sends ([app.passbook.ask.AskPrivacy.redact]); read afresh each time, so one saved since counts.
     */
    fun all(): List<String> = listOfNotNull(geminiKey, backupPassword) + prefs.all.keys.filter { it.startsWith("pdf:") }.sorted().flatMap(::passwordsAt)

    var model: String
        get() = prefs.getString("model", null) ?: GeminiCloud.DEFAULT_MODEL
        set(value) { prefs.edit().putString("model", value.trim().ifEmpty { GeminiCloud.DEFAULT_MODEL }).apply() }
}
