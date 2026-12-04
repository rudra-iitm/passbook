package app.passbook.backup

import java.io.InputStream
import java.io.OutputStream
import java.io.PushbackInputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * A backup locked with a password. The file is the ordinary backup zip, encrypted whole with AES-256-GCM under a key made from
 * the password (PBKDF2, HMAC-SHA-256). GCM also proves the file has not been altered: a wrong password and a damaged file both
 * fail to open, and nothing is read from either.
 *
 * Layout: the eight bytes [MAGIC], a 16-byte salt, a 12-byte nonce, then the encrypted zip with its 16-byte tag.
 * A backup with no password is a plain zip, exactly as before, and is told apart by the first eight bytes.
 */
object BackupCrypto {
    private val MAGIC = "PBKENC1\n".toByteArray(Charsets.US_ASCII)
    /** Slow on purpose, so guessing passwords against a stolen file is slow too. About half a second on a recent phone. */
    private const val ROUNDS = 210_000

    class NeedsPassword : BackupFormat.BadBackup("This backup is locked with a password.")
    class WrongPassword : BackupFormat.BadBackup("That password does not open this backup.")

    private fun key(password: String, salt: ByteArray, rounds: Int) =
        SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(password.toCharArray(), salt, rounds, 256)).encoded, "AES")

    /** Everything written to the result goes into [out] encrypted. Closing it finishes the file. */
    fun lock(out: OutputStream, password: String, rounds: Int = ROUNDS): OutputStream {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
        out.write(MAGIC); out.write(salt); out.write(nonce)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key(password, salt, rounds), GCMParameterSpec(128, nonce)); updateAAD(MAGIC) }
        return CipherOutputStream(out, cipher)
    }

    /**
     * The plain zip inside [input]: [input] itself when it was never locked, otherwise its decryption with [password].
     * Throws [NeedsPassword] when it is locked and no password was given. A wrong password shows when the result is first read,
     * as an IOException that [wrong] recognises.
     */
    fun open(input: InputStream, password: String?, rounds: Int = ROUNDS): InputStream {
        val head = ByteArray(MAGIC.size)
        val peek = PushbackInputStream(input, MAGIC.size)
        var n = 0
        while (n < head.size) { val r = peek.read(head, n, head.size - n); if (r < 0) break; n += r }
        if (n < head.size || !head.contentEquals(MAGIC)) { peek.unread(head, 0, n); return peek }
        if (password.isNullOrEmpty()) { peek.close(); throw NeedsPassword() }
        val salt = ByteArray(16); val nonce = ByteArray(12)
        if (fill(peek, salt) != 16 || fill(peek, nonce) != 12) { peek.close(); throw BackupFormat.BadBackup("The backup file is cut short.") }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(password, salt, rounds), GCMParameterSpec(128, nonce)); updateAAD(MAGIC) }
        return CipherInputStream(peek, cipher)
    }

    /**
     * Reads until [into] is full or the stream ends; returns how many bytes were read. InputStream.readNBytes does the same but exists
     * only from Android 13, and calling it on Android 10–12 ends a restore with NoSuchMethodError.
     */
    internal fun fill(input: InputStream, into: ByteArray): Int {
        var n = 0
        while (n < into.size) { val r = input.read(into, n, into.size - n); if (r < 0) break; n += r }
        return n
    }

    /** True when [e], thrown while reading what [open] returned, means the password was wrong or the file was altered. */
    fun wrong(e: Throwable): Boolean = generateSequence(e) { it.cause }.any { it is javax.crypto.AEADBadTagException || it is javax.crypto.BadPaddingException }
}
