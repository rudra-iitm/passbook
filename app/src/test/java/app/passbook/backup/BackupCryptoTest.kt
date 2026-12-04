package app.passbook.backup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class BackupCryptoTest {
    private val rounds = 1000   // the real count is deliberately slow; the arithmetic is the same
    private val plain = ByteArray(70_000) { (it * 31).toByte() }
    private fun locked(password: String): ByteArray = ByteArrayOutputStream().also { out -> BackupCrypto.lock(out, password, rounds).use { it.write(plain) } }.toByteArray()

    @Test fun whatIsLockedOpensWithTheSamePassword() {
        val file = locked("correct horse")
        assertArrayEquals(plain, BackupCrypto.open(ByteArrayInputStream(file), "correct horse", rounds).readBytes())
    }

    @Test fun theLockedFileShowsNothingOfWhatIsInside() {
        val file = locked("correct horse")
        assertTrue(file.size > plain.size)
        assertFalse(file.toList().windowed(16).any { it == plain.toList().subList(100, 116) })
        assertFalse(locked("correct horse").contentEquals(file))   // a fresh salt and nonce every time
    }

    @Test fun aWrongPasswordOpensNothing() {
        try { BackupCrypto.open(ByteArrayInputStream(locked("correct horse")), "wrong horse", rounds).readBytes(); fail("opened") }
        catch (e: java.io.IOException) { assertTrue(BackupCrypto.wrong(e)) }
    }

    @Test fun anAlteredFileOpensNothing() {
        val file = locked("correct horse"); file[file.size / 2] = (file[file.size / 2] + 1).toByte()
        try { BackupCrypto.open(ByteArrayInputStream(file), "correct horse", rounds).readBytes(); fail("opened") }
        catch (e: java.io.IOException) { assertTrue(BackupCrypto.wrong(e)) }
    }

    @Test(expected = BackupCrypto.NeedsPassword::class) fun aLockedFileWithoutAPasswordSaysSo() {
        BackupCrypto.open(ByteArrayInputStream(locked("correct horse")), null, rounds)
    }

    /** A download hands bytes over a few at a time. The salt and nonce must still be read whole (no Android 13-only readNBytes). */
    @Test fun aLockedFileArrivingAFewBytesAtATimeStillOpens() {
        val file = locked("correct horse")
        val trickle = object : java.io.InputStream() {
            var i = 0
            override fun read(): Int = if (i < file.size) file[i++].toInt() and 0xFF else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (i >= file.size) return -1
                val n = minOf(len, 5, file.size - i); System.arraycopy(file, i, b, off, n); i += n; return n
            }
        }
        assertArrayEquals(plain, BackupCrypto.open(trickle, "correct horse", rounds).readBytes())
    }

    @Test fun aLockedFileCutShortInsideItsHeaderIsRefusedPlainly() {
        val head = locked("correct horse").copyOf(10)   // the magic, then a few bytes of salt
        try { BackupCrypto.open(ByteArrayInputStream(head), "correct horse", rounds); fail("opened") }
        catch (e: BackupFormat.BadBackup) { assertTrue(e.message!!.contains("cut short")) }
    }

    @Test fun aPlainBackupPassesThroughUntouchedWhateverPasswordIsOffered() {
        assertArrayEquals(plain, BackupCrypto.open(ByteArrayInputStream(plain), null, rounds).readBytes())
        assertArrayEquals(plain, BackupCrypto.open(ByteArrayInputStream(plain), "anything", rounds).readBytes())
        assertArrayEquals(byteArrayOf(1, 2, 3), BackupCrypto.open(ByteArrayInputStream(byteArrayOf(1, 2, 3)), null, rounds).readBytes())
    }
}
