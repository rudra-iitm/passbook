package app.passbook.backup

import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PushbackInputStream
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * A backup locked with a password. The file is the ordinary backup zip, encrypted with AES-256-GCM under a key made from the
 * password (PBKDF2, HMAC-SHA-256). GCM also proves the file has not been altered: a wrong password and a damaged file both fail
 * to open.
 *
 * The zip is locked a chunk at a time ([CHUNK] bytes), each chunk a GCM message of its own, so making and opening a backup holds
 * one chunk in memory whatever its size. Locked as one message, as it was before, Android's AES-GCM holds the whole file until
 * its last byte (it gives nothing out before the tag is checked), and a backup with a few hundred MB of PDFs could run the app
 * out of memory. The chunks are tied together the standard way (the STREAM construction of Hoang, Reyhanitabar, Rogaway and
 * Vizár): each chunk's nonce is the file's random prefix, then the chunk's number, then a mark on the last chunk. A file cut
 * short, or with chunks dropped, repeated or put in another order, fails to open at the first chunk that is not where and what
 * it was. What has been read out is always a true beginning of what was locked; whether the file is whole is known once it has
 * been read to its end, which a restore does ([read]).
 *
 * Layout: the eight bytes "PBKENC3\n", the PBKDF2 round count (4 bytes, big-endian), a 16-byte salt and a 7-byte nonce prefix;
 * then the chunks, each [CHUNK] bytes of the zip (the last one whatever is left, which is nothing only for an empty zip) followed
 * by its 16-byte tag. Chunk number n is sealed with the nonce prefix ‖ n (4 bytes, big-endian) ‖ 1 for the last chunk, else 0;
 * the header and those same five bytes are bound to its tag as well, so nothing in the header can be changed unnoticed. No length
 * is written anywhere: nothing a file says decides how much memory is asked for.
 *
 * Older files still open. "PBKENC2\n": the count, the salt, a 12-byte nonce, then the whole zip as one message with its tag,
 * the magic and count bound to it. "PBKENC1\n": the same with no count, made with [LEGACY_ROUNDS]. Both are held whole in memory
 * while they are read, and one too large for that is refused in words ([TooLarge]).
 * A backup with no password is a plain zip, exactly as before, and is told apart by the first eight bytes.
 */
object BackupCrypto {
    private val MAGIC = "PBKENC3\n".toByteArray(Charsets.US_ASCII)
    private val MAGIC_V2 = "PBKENC2\n".toByteArray(Charsets.US_ASCII)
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
    /**
     * How much of the zip is locked at a time. Large enough that the 16-byte tag on each chunk adds almost nothing to the file
     * (16 KB to a 1 GB backup) and that a slow phone is not kept busy starting chunks; small enough that the few buffers of this
     * size held while locking or opening are nothing beside the memory a phone gives an app.
     */
    const val CHUNK = 1024 * 1024
    private const val TAG = 16
    private const val PREFIX = 7
    private const val HEAD = 8 + 4 + 16 + PREFIX

    class NeedsPassword : BackupFormat.BadBackup("This backup is locked with a password.")
    class WrongPassword : BackupFormat.BadBackup("That password does not open this backup.")
    /** The password opened the start of the file and a later part did not open: that cannot be the password. */
    class Damaged : BackupFormat.BadBackup("The backup file is damaged or cut short.")
    /** A backup locked as one message that this phone has too little memory to hold. Nothing was read from it. */
    class TooLarge : BackupFormat.BadBackup("This backup is too large for this phone to open. It was locked by an older version of Passbook, which has to hold the whole file in memory. Restore it on a phone with more memory and save a new backup there. New backups do not have this limit.")

    private fun key(password: String, salt: ByteArray, rounds: Int) =
        SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(password.toCharArray(), salt, rounds, 256)).encoded, "AES")

    /** How long the locked file is for a zip of [plain] bytes: the header, the zip, and one tag for each chunk. */
    fun lockedBytes(plain: Long): Long = HEAD + plain + TAG * maxOf(1L, (plain + CHUNK - 1) / CHUNK)

    /** Everything written to the result goes into [out] encrypted, a chunk at a time. Closing it finishes the file. */
    fun lock(out: OutputStream, password: String, rounds: Int = ROUNDS): OutputStream {
        val random = SecureRandom()
        val salt = ByteArray(16).also { random.nextBytes(it) }
        val prefix = ByteArray(PREFIX).also { random.nextBytes(it) }
        val head = MAGIC + java.nio.ByteBuffer.allocate(4).putInt(rounds).array() + salt + prefix
        out.write(head)
        return Sealing(out, Chunks(key(password, salt, rounds), head, Cipher.ENCRYPT_MODE))
    }

    /** Which way [magic] says a file is locked: 3 in chunks, 2 or 1 as one message, null when it is not locked at all. */
    private fun version(magic: ByteArray): Int? = when {
        magic.contentEquals(MAGIC) -> 3
        magic.contentEquals(MAGIC_V2) -> 2
        magic.contentEquals(MAGIC_V1) -> 1
        else -> null
    }

    /** Whether [input] starts like a locked backup (any of the three headers). Reads at most eight bytes; the caller closes [input]. */
    fun isLocked(input: InputStream): Boolean {
        val magic = ByteArray(MAGIC.size)
        return fill(input, magic) == magic.size && version(magic) != null
    }

    /** The memory this app can still ask for. */
    private fun room(): Long = Runtime.getRuntime().let { it.maxMemory() - (it.totalMemory() - it.freeMemory()) }

    /**
     * The plain zip inside [input]: [input] itself when it was never locked, otherwise its decryption with [password].
     * Throws [NeedsPassword] when it is locked and no password was given. A wrong password shows when the result is first read,
     * as an IOException that [wrong] recognises. [legacyRounds] is the count for a file from before counts were written in it.
     *
     * [fileBytes] is the size of the file when it is known. It matters only for a file locked as one message: reading one takes
     * at least the whole locked file and then all of what was in it at once, so one that cannot fit in [room] is refused here,
     * before the slow key is made.
     */
    fun open(input: InputStream, password: String?, legacyRounds: Int = LEGACY_ROUNDS, fileBytes: Long? = null, room: Long = room()): InputStream {
        val magic = ByteArray(MAGIC.size)
        val peek = PushbackInputStream(input, MAGIC.size)
        val n = fill(peek, magic)
        val version = if (n == magic.size) version(magic) else null
        if (version == null) { peek.unread(magic, 0, n); return peek }
        try {
            if (password.isNullOrEmpty()) throw NeedsPassword()
            if (version < 3 && fileBytes != null && fileBytes > room / 2) throw TooLarge()
            val count = ByteArray(if (version == 1) 0 else 4); val salt = ByteArray(16); val nonce = ByteArray(if (version == 3) PREFIX else 12)
            if (fill(peek, count) != count.size || fill(peek, salt) != salt.size || fill(peek, nonce) != nonce.size) throw BackupFormat.BadBackup("The backup file is cut short.")
            val rounds = if (version == 1) legacyRounds else java.nio.ByteBuffer.wrap(count).int
            if (rounds !in 1..MAX_ROUNDS) throw BackupFormat.BadBackup("The backup file's header is not valid.")
            val key = key(password, salt, rounds)
            if (version == 3) return Opening(peek, Chunks(key, magic + count + salt + nonce, Cipher.DECRYPT_MODE))
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, nonce)); updateAAD(magic + count) }
            return Whole(CipherInputStream(peek, cipher))
        } catch (e: Throwable) {
            try { peek.close() } catch (ignored: IOException) { }
            throw e
        }
    }

    /**
     * Runs [block] over the plain zip in [input] and closes it, with a wrong password named as one. [block] may close what it is
     * given, as a zip reader does. With [toTheEnd] the rest of the file is then read as well: a zip reader stops at the zip's own
     * end, and a locked file is known to be whole only when its last chunk has opened. A restore asks for that; a look at the
     * description does not, and stays as quick as its first chunk.
     */
    fun <T> read(input: InputStream, password: String?, fileBytes: Long? = null, toTheEnd: Boolean = false, block: (InputStream) -> T): T =
        try {
            open(input, password, fileBytes = fileBytes).use { plain ->
                val result = block(object : FilterInputStream(plain) { override fun close() { } })
                if (toTheEnd) { val rest = ByteArray(64 * 1024); while (plain.read(rest) >= 0) { } }
                result
            }
        } catch (e: IOException) { if (wrong(e)) throw WrongPassword() else throw e }

    /**
     * Reads until [into] is full or the stream ends, starting at [from]; returns how many bytes were read. InputStream.readNBytes
     * does the same but exists only from Android 13, and calling it on Android 10–12 ends a restore with NoSuchMethodError.
     */
    internal fun fill(input: InputStream, into: ByteArray, from: Int = 0): Int {
        var n = from
        while (n < into.size) { val r = input.read(into, n, into.size - n); if (r < 0) break; n += r }
        return n - from
    }

    /** True when [e], thrown while reading what [open] returned, means the password was wrong or the file was altered. */
    fun wrong(e: Throwable): Boolean = generateSequence(e) { it.cause }.any { it is javax.crypto.AEADBadTagException || it is BadPaddingException }

    /** The cipher for each chunk in turn, set up with that chunk's nonce and bound data. */
    private class Chunks(private val key: SecretKeySpec, head: ByteArray, private val mode: Int) {
        private val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        private val nonce = ByteArray(12).also { head.copyInto(it, 0, head.size - PREFIX, head.size) }
        private val bound = head + ByteArray(5)
        /** How many chunks have been started. */
        var started = 0
            private set

        fun next(last: Boolean): Cipher {
            // Four bytes count more chunks than any backup has by a factor of a million; running out is still refused, never wrapped round.
            if (started < 0) throw IOException("The backup is larger than a Passbook backup can be.")
            val n = started++
            val tail = byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte(), if (last) 1 else 0)
            tail.copyInto(nonce, PREFIX); tail.copyInto(bound, bound.size - tail.size)
            cipher.init(mode, key, GCMParameterSpec(8 * TAG, nonce))
            cipher.updateAAD(bound)
            return cipher
        }
    }

    /** Locks what is written to it a chunk at a time. */
    private class Sealing(private val out: OutputStream, private val chunks: Chunks) : OutputStream() {
        private val plain = ByteArray(CHUNK)
        private var held = 0
        private val sealed = ByteArray(CHUNK + TAG)
        private val one = ByteArray(1)
        private var closed = false

        override fun write(b: Int) { one[0] = b.toByte(); write(one, 0, 1) }

        override fun write(b: ByteArray, off: Int, len: Int) {
            if (closed) throw IOException("The backup file is already finished.")
            var at = off; var left = len
            while (left > 0) {
                // A full chunk is sent on only when more follows it, so the chunk marked last is always the true last one.
                if (held == CHUNK) send(last = false)
                val n = minOf(left, CHUNK - held)
                System.arraycopy(b, at, plain, held, n)
                held += n; at += n; left -= n
            }
        }

        private fun send(last: Boolean) {
            val n = try { chunks.next(last).doFinal(plain, 0, held, sealed, 0) } catch (e: GeneralSecurityException) { throw IOException("The backup could not be locked.", e) }
            out.write(sealed, 0, n)
            held = 0
        }

        /** What is held waits for its chunk to fill; only what has been sealed can be passed on. */
        override fun flush() = out.flush()

        override fun close() {
            if (closed) return
            closed = true
            try { send(last = true) } finally { out.close() }
        }
    }

    /** Opens a chunked file a chunk at a time. Each chunk is checked before a byte of it is given out. */
    private class Opening(private val input: InputStream, private val chunks: Chunks) : InputStream() {
        // One byte more than a chunk: whether anything follows a chunk is what says whether it is the last.
        private val sealed = ByteArray(CHUNK + TAG + 1)
        private var waiting = 0
        // Room for the tag as well: Android's AES-GCM asks for as much space as it is given to open, though it fills less.
        private val plain = ByteArray(CHUNK + TAG)
        private var at = 0
        private var end = 0
        private var done = false
        private var failure: IOException? = null
        private val one = ByteArray(1)

        /** Opens the next chunk into [plain]. False when the last one has already been opened. */
        private fun next(): Boolean {
            failure?.let { throw it }
            if (done) return false
            try {
                waiting += fill(input, sealed, waiting)
                val last = waiting <= CHUNK + TAG
                val n = if (last) waiting else CHUNK + TAG
                val first = chunks.started == 0
                // The first chunk not opening is all a wrong password shows. A later one cannot be the password, which has
                // already opened a chunk: the file was cut short or changed.
                if (n < TAG) throw if (first) BackupFormat.BadBackup("The backup file is cut short.") else Damaged()
                end = try { chunks.next(last).doFinal(sealed, 0, n, plain, 0) }
                    catch (e: BadPaddingException) { throw if (first) IOException("The backup did not open.", e) else Damaged() }
                    catch (e: GeneralSecurityException) { throw IOException("The backup could not be opened.", e) }
                at = 0
                if (last) done = true else { sealed[0] = sealed[n]; waiting = 1 }
                return true
            } catch (e: IOException) { failure = e; throw e }
        }

        override fun read(): Int = if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            while (at == end) if (!next()) return -1
            val n = minOf(len, end - at)
            System.arraycopy(plain, at, b, off, n)
            at += n
            return n
        }

        override fun available(): Int = end - at
        override fun close() = input.close()
    }

    /**
     * A file locked as one message, being read. The size is checked before this is made, but that is an estimate: if the phone
     * runs out of memory all the same, the owner is told the same thing in words, and the app carries on.
     */
    private class Whole(input: InputStream) : FilterInputStream(input) {
        override fun read(): Int = try { super.read() } catch (e: OutOfMemoryError) { throw TooLarge() }
        override fun read(b: ByteArray, off: Int, len: Int): Int = try { super.read(b, off, len) } catch (e: OutOfMemoryError) { throw TooLarge() }
        // Closing one that was not read to its end makes the cipher finish what it holds, which asks for that memory once more.
        override fun close() { try { super.close() } catch (e: OutOfMemoryError) { throw TooLarge() } }
    }
}
