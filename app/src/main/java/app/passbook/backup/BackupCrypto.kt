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
 * Layout: the eight bytes [MAGIC], the PBKDF2 round count (4 bytes, big-endian), a 16-byte salt, a 12-byte nonce, then the
 * encrypted zip with its 16-byte tag. The magic and the count are bound to the tag, so neither can be changed unnoticed.
 * Backups made before the count was written ([MAGIC_V1]) have no count and were made with [LEGACY_ROUNDS]; they still open.
 * A backup with no password is a plain zip, exactly as before, and is told apart by the first eight bytes.
 */
object BackupCrypto {
    private val MAGIC = "PBKENC2\n".toByteArray(Charsets.US_ASCII)
    private val MAGIC_V1 = "PBKENC1\n".toByteArray(Charsets.US_ASCII)
    /**
     * Slow on purpose, so guessing passwords against a stolen file (one copied off Google Drive, say) is slow too: OWASP's figure for
     * PBKDF2-HMAC-SHA256. Measured at 4.7 s on an arm64 Android 16 emulator on a recent Mac (Android's PBKDF2 is BouncyCastle's, in
     * Java), once per backup and twice per restore (look, then restore); slower phones take longer. Each file records its own count,
     * so this can be changed later without making older backups unreadable.
     */
    const val ROUNDS = 600_000
    /** What every backup locked before the count was written in the file was made with. */
    private const val LEGACY_ROUNDS = 210_000
    /** More than any count this app has written by far; a file asking for more is not one of ours, and would keep the phone busy for hours. */
    private const val MAX_ROUNDS = 10_000_000

    class NeedsPassword : BackupFormat.BadBackup("This backup is locked with a password.")
    class WrongPassword : BackupFormat.BadBackup("That password does not open this backup.")

    private fun key(password: String, salt: ByteArray, rounds: Int) =
        SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(password.toCharArray(), salt, rounds, 256)).encoded, "AES")

    /** Everything written to the result goes into [out] encrypted. Closing it finishes the file. */
    fun lock(out: OutputStream, password: String, rounds: Int = ROUNDS): OutputStream {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val head = MAGIC + java.nio.ByteBuffer.allocate(4).putInt(rounds).array()
        out.write(head); out.write(salt); out.write(nonce)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key(password, salt, rounds), GCMParameterSpec(128, nonce)); updateAAD(head) }
        return CipherOutputStream(out, cipher)
    }

    /**
     * The plain zip inside [input]: [input] itself when it was never locked, otherwise its decryption with [password].
     * Throws [NeedsPassword] when it is locked and no password was given. A wrong password shows when the result is first read,
     * as an IOException that [wrong] recognises. [legacyRounds] is the count for a file from before counts were written in it.
     */
    /** Whether [input] starts like a locked backup (either header). Reads at most eight bytes; the caller closes [input]. */
    fun isLocked(input: InputStream): Boolean {
        val magic = ByteArray(MAGIC.size)
        return fill(input, magic) == magic.size && (magic.contentEquals(MAGIC) || magic.contentEquals(MAGIC_V1))
    }

    fun open(input: InputStream, password: String?, legacyRounds: Int = LEGACY_ROUNDS): InputStream {
        val magic = ByteArray(MAGIC.size)
        val peek = PushbackInputStream(input, MAGIC.size)
        val n = fill(peek, magic)
        val v1 = n == magic.size && magic.contentEquals(MAGIC_V1)
        if (n < magic.size || !(v1 || magic.contentEquals(MAGIC))) { peek.unread(magic, 0, n); return peek }
        if (password.isNullOrEmpty()) { peek.close(); throw NeedsPassword() }
        val count = ByteArray(if (v1) 0 else 4); val salt = ByteArray(16); val nonce = ByteArray(12)
        if (fill(peek, count) != count.size || fill(peek, salt) != 16 || fill(peek, nonce) != 12) { peek.close(); throw BackupFormat.BadBackup("The backup file is cut short.") }
        val rounds = if (v1) legacyRounds else java.nio.ByteBuffer.wrap(count).int
        if (rounds !in 1..MAX_ROUNDS) { peek.close(); throw BackupFormat.BadBackup("The backup file's header is not valid.") }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(password, salt, rounds), GCMParameterSpec(128, nonce)); updateAAD(magic + count) }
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
