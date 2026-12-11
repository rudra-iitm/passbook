package app.passbook.backup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * A locked backup is made and opened a chunk at a time ("PBKENC3").
 * Regression: the whole zip was one AES-GCM message. Opening it, the phone held all of the locked file and then all of what was
 * inside it before the first byte could be used, so a backup with a few hundred MB of PDFs and documents ran the app out of memory.
 * Every way of cutting, dropping, repeating or reordering chunks must still fail to open, as a changed one-message file did.
 */
class LockedChunksTest {
    @get:Rule val tmp = TemporaryFolder()
    private val rounds = 1000   // the real count is deliberately slow; the arithmetic is the same
    private val password = "correct horse"
    private val chunk = BackupCrypto.CHUNK
    private val head = 8 + 4 + 16 + 7   // magic, round count, salt, nonce prefix
    private val tag = 16
    private val sealed = chunk + tag     // a full chunk as it sits in the file

    /** Invented bytes that differ from place to place, so a chunk read in the wrong place also reads wrong. */
    private fun plain(n: Int) = ByteArray(n) { (it * 31 + (it ushr 12) * 7).toByte() }
    private fun locked(plain: ByteArray, password: String = this.password): ByteArray =
        ByteArrayOutputStream(plain.size + 4096).also { out -> BackupCrypto.lock(out, password, rounds).use { it.write(plain) } }.toByteArray()
    private fun opened(file: ByteArray, password: String = this.password): ByteArray = BackupCrypto.open(ByteArrayInputStream(file), password, rounds).use { it.readBytes() }

    /** Everything a reader was handed before the file failed to open further, and what it failed with (null when it opened to the end). */
    private fun readUntilRefused(file: ByteArray): Pair<ByteArray, IOException?> {
        val got = ByteArrayOutputStream(); val buffer = ByteArray(64 * 1024)
        return try {
            BackupCrypto.open(ByteArrayInputStream(file), password, rounds).use { s -> while (true) { val n = s.read(buffer); if (n < 0) break; got.write(buffer, 0, n) } }
            got.toByteArray() to null
        } catch (e: IOException) { got.toByteArray() to e }
    }

    /** Refused, and whatever was handed over first is a true beginning of what was locked, [chunksFirst] whole chunks of it. */
    private fun assertRefused(what: String, file: ByteArray, plain: ByteArray, chunksFirst: Int) {
        val (got, e) = readUntilRefused(file)
        assertTrue("$what: opened", e != null)
        assertEquals("$what: how much was handed over first", chunksFirst * chunk, got.size)
        assertArrayEquals("$what: what was handed over first", plain.copyOf(got.size), got)
        // The first chunk not opening is all a wrong password shows, so that is what is said. Once a chunk has opened the
        // password is known to be right, and the file is named as damaged.
        if (chunksFirst == 0) assertTrue("$what: $e", BackupCrypto.wrong(e!!) || e is BackupFormat.BadBackup)
        else assertTrue("$what: $e", e is BackupCrypto.Damaged && !BackupCrypto.wrong(e))
    }

    private fun ByteArray.cut(from: Int, to: Int) = copyOfRange(0, from) + copyOfRange(to, size)
    private fun ByteArray.piece(i: Int) = copyOfRange(head + i * sealed, minOf(size, head + (i + 1) * sealed))

    @Test fun newBackupsAreLockedInChunks() {
        val file = locked(plain(70_000))
        assertArrayEquals("PBKENC3\n".toByteArray(), file.copyOf(8))
        assertEquals(rounds, java.nio.ByteBuffer.wrap(file, 8, 4).int)
        assertTrue(BackupCrypto.isLocked(ByteArrayInputStream(file)))
        assertFalse("a fresh salt and prefix every time", locked(plain(70_000)).contentEquals(file))
    }

    @Test fun whatIsLockedComesBackAtEverySizeAroundAChunk() {
        for (n in listOf(0, 1, chunk - 1, chunk, chunk + 1, 2 * chunk, 3 * chunk + 5)) {
            val p = plain(n)
            val file = locked(p)
            // Each chunk carries its own 16-byte tag; a full last chunk is the last one, with no empty chunk after it.
            val chunks = maxOf(1, (n + chunk - 1) / chunk)
            assertEquals("$n bytes", head + n + tag * chunks, file.size)
            assertEquals("$n bytes", file.size.toLong(), BackupCrypto.lockedBytes(n.toLong()))
            assertArrayEquals("$n bytes", p, opened(file))
        }
    }

    /** How the bytes arrive and leave must not matter: a zip writer hands over odd amounts, a zip reader asks for odd amounts. */
    @Test fun theSameFileWhateverSizesItIsWrittenAndReadIn() {
        val p = plain(2 * chunk + 4321)
        val out = ByteArrayOutputStream()
        BackupCrypto.lock(out, password, rounds).use { lock ->
            var at = 0; var step = 1
            while (at < p.size) { val n = minOf(step, p.size - at); if (n == 1) lock.write(p[at].toInt()) else lock.write(p, at, n); at += n; step = step * 7 % 200_003 + 1 }
        }
        val input = BackupCrypto.open(ByteArrayInputStream(out.toByteArray()), password, rounds)
        val got = ByteArrayOutputStream(); val buffer = ByteArray(70_001); var step = 3
        while (true) {
            if (step % 5 == 0) { val b = input.read(); if (b < 0) break; got.write(b) }
            else { val n = input.read(buffer, 0, step % buffer.size + 1); if (n < 0) break; got.write(buffer, 0, n) }
            step = step * 11 % 99_991 + 1
        }
        assertArrayEquals(p, got.toByteArray())
        assertEquals("the end is the end however often it is asked for", -1, input.read())
    }

    @Test fun aWrongPasswordOpensNothingAtAnySize() {
        for (n in listOf(0, 100, chunk + 1, 3 * chunk)) {
            val (got, e) = readUntilRefused(locked(plain(n), "another horse"))
            assertEquals("$n bytes", 0, got.size)
            assertTrue("$n bytes: $e", e != null && BackupCrypto.wrong(e))
        }
    }

    @Test fun aFlippedBitInAnyChunkIsCaughtAtThatChunk() {
        val p = plain(2 * chunk + 100)
        val file = locked(p)
        for (i in 0..2) {
            val start = head + i * sealed
            val end = minOf(file.size, start + sealed)
            for (at in listOf(start, (start + end) / 2, end - tag, end - 1)) {   // its first byte, its middle, and both ends of its tag
                val changed = file.copyOf().also { it[at] = (it[at].toInt() xor 0x10).toByte() }
                assertRefused("bit flipped at $at in chunk $i", changed, p, chunksFirst = i)
            }
        }
    }

    @Test fun aChangedHeaderOpensNothing() {
        val p = plain(chunk + 100)
        val file = locked(p)
        for (at in listOf(11, 12, 27, 28, 34)) {   // the round count, the salt's ends, the nonce prefix's ends
            val changed = file.copyOf().also { it[at] = (it[at].toInt() xor 0x01).toByte() }
            assertRefused("header byte $at", changed, p, chunksFirst = 0)
        }
    }

    @Test fun aFileCutShortAtAChunkBoundaryIsRefused() {
        val p = plain(3 * chunk + 100)
        val file = locked(p)
        // What is left ends with a chunk that was not sealed as the last, so it does not open as the last.
        assertRefused("cut after chunk 0", file.copyOf(head + sealed), p, chunksFirst = 0)
        assertRefused("cut after chunk 1", file.copyOf(head + 2 * sealed), p, chunksFirst = 1)
        assertRefused("cut after chunk 2", file.copyOf(head + 3 * sealed), p, chunksFirst = 2)
    }

    @Test fun aFileCutShortInsideAChunkIsRefused() {
        val p = plain(3 * chunk + 100)
        val file = locked(p)
        assertRefused("cut in the middle of chunk 1", file.copyOf(head + sealed + chunk / 2), p, chunksFirst = 1)
        assertRefused("cut inside chunk 2's tag", file.copyOf(head + 3 * sealed - 5), p, chunksFirst = 2)
        assertRefused("one byte into the last chunk", file.copyOf(head + 3 * sealed + 1), p, chunksFirst = 3)
        assertRefused("the very last byte gone", file.copyOf(file.size - 1), p, chunksFirst = 3)
        assertRefused("cut in the middle of chunk 0", file.copyOf(head + chunk / 2), p, chunksFirst = 0)
        // Less than one tag after the header cannot be a chunk at all.
        val (got, e) = readUntilRefused(file.copyOf(head + 10))
        assertEquals(0, got.size); assertTrue("$e", e is BackupFormat.BadBackup && e.message!!.contains("cut short"))
    }

    @Test fun twoChunksSwappedAreRefused() {
        val p = plain(4 * chunk + 100)
        val file = locked(p)
        val h = file.copyOf(head)
        assertRefused("chunks 1 and 2 swapped", h + file.piece(0) + file.piece(2) + file.piece(1) + file.piece(3) + file.piece(4), p, chunksFirst = 1)
        assertRefused("chunks 0 and 1 swapped", h + file.piece(1) + file.piece(0) + file.piece(2) + file.piece(3) + file.piece(4), p, chunksFirst = 0)
        assertRefused("the last two swapped", h + file.piece(0) + file.piece(1) + file.piece(2) + file.piece(4) + file.piece(3), p, chunksFirst = 3)
    }

    @Test fun aChunkRepeatedIsRefused() {
        val p = plain(3 * chunk + 100)
        val file = locked(p)
        val h = file.copyOf(head)
        assertRefused("chunk 1 twice", h + file.piece(0) + file.piece(1) + file.piece(1) + file.piece(2) + file.piece(3), p, chunksFirst = 2)
        assertRefused("chunk 0 twice", h + file.piece(0) + file.piece(0) + file.piece(1) + file.piece(2) + file.piece(3), p, chunksFirst = 1)
        assertRefused("the last chunk twice", file + file.piece(3), p, chunksFirst = 3)
    }

    @Test fun aChunkLeftOutIsRefused() {
        val p = plain(3 * chunk + 100)
        val file = locked(p)
        assertRefused("the last chunk removed", file.copyOf(head + 3 * sealed), p, chunksFirst = 2)
        assertRefused("chunk 1 left out", file.cut(head + sealed, head + 2 * sealed), p, chunksFirst = 1)
        assertRefused("chunk 0 left out", file.cut(head, head + sealed), p, chunksFirst = 0)
        // And when the last chunk is a full one, taking it away still shows.
        val even = plain(2 * chunk); val evenFile = locked(even)
        assertRefused("a full last chunk removed", evenFile.copyOf(head + sealed), even, chunksFirst = 0)
    }

    @Test fun anythingAddedAfterTheEndIsRefused() {
        val p = plain(chunk + 100)
        assertRefused("bytes added after a short last chunk", locked(p) + ByteArray(40) { 9 }, p, chunksFirst = 1)
        val even = plain(2 * chunk)
        assertRefused("bytes added after a full last chunk", locked(even) + ByteArray(40) { 9 }, even, chunksFirst = 1)
    }

    /** Two backups locked with one password have different keys (each its own salt), so no chunk of one fits the other. */
    @Test fun aChunkFromAnotherBackupIsRefused() {
        val p = plain(2 * chunk + 100)
        val file = locked(p); val other = locked(p)
        assertRefused("chunk 1 from another file", file.copyOf(head + sealed) + other.piece(1) + file.piece(2), p, chunksFirst = 1)
    }

    // ---- Older files ----

    /** A small backup exactly as the version before this one wrote it: "PBKENC2", the whole zip as one message. */
    private val pbkenc2 = java.util.Base64.getDecoder().decode(
        "UEJLRU5DMgoAAAPoWeJpW00Bwz+VUrKYFlAIFK+XSQmP9V8rRchjXDDLRYjxleuDdiXlZE6m3PMa9Xe0vsIXwoCj1CKx8+YTodIqLtV75wyq1/EKg7rZVvOFaDsDP3Me6fdzzjBiLER0" +
            "99lFxA49ZRRpBAOUP/pj0K23xOsJB2H4QHK5Ko0l+nC0/YXLArpOS6zQ/5+MTtScAZGDP2Qlk+VNxCCWCOzwsHeBeVY4FBalGwPuL8YrijcVr2wS/ZPx6nD4ghPxQULdYL/RLHNLMfM4" +
            "o+hObFjc415pBx66CqoEqJdFmCO6Ua6+52dBHvaQhfvl6176XQfYhxR8+M+IsyulQP+uL2vnkM187iZjmyHlw5F4WuWJvV8AIcWnz/UWFbhcwqu2JU7xrr1L2Bj654E8bTj904sA8NlU" +
            "lWxHAjNauPE+i18WdZ/cxlu9r7dp35Vzzu7sjX4RroZMSzDP+Akj1k8ezCbkYi3vDFsodC/AVxBYC1qEeuw2/C4T78t01Y7zEIPYivMIEkyNtO4uBVczMrX7H2J/IBC5uFT4XWp+Mkso" +
            "wfyRAJCoWCXMqMT1rnYjujj0iwcJ5Sjcb43q9swZBpdNI2bECu6sPesc/1Xoq2+iJCAoYpQ8P76+AO5Goaky0glLl+J7uD0fHE4TEopKfd8ZestF008=")

    @Test fun aBackupLockedAsOneMessageStillOpens() {
        assertArrayEquals("PBKENC2\n".toByteArray(), pbkenc2.copyOf(8))
        assertTrue(BackupCrypto.isLocked(ByteArrayInputStream(pbkenc2)))
        val m = BackupCrypto.open(ByteArrayInputStream(pbkenc2), password).use { BackupFormat.readManifest(it) }
        assertEquals(BackupFormat.Manifest(BackupFormat.FORMAT, 1_794_000_000_000L, "0.1", 8, 5, false, sortedMapOf("accounts" to 2, "transactions" to 12)), m)
        try { BackupCrypto.open(ByteArrayInputStream(pbkenc2), "wrong horse").readBytes(); fail("opened") }
        catch (e: IOException) { assertTrue(BackupCrypto.wrong(e)) }
    }

    /**
     * The one-message formats cannot be read a chunk at a time: the phone holds the whole locked file and then all of what was in it.
     * One too large for that is refused in words, before the slow key is even made, instead of the app running out of memory.
     */
    @Test fun aOneMessageBackupTooLargeToHoldIsRefusedPlainly() {
        val mb = 1024L * 1024
        try { BackupCrypto.open(ByteArrayInputStream(pbkenc2), password, fileBytes = 300 * mb, room = 400 * mb); fail("opened") }
        catch (e: BackupCrypto.TooLarge) { assertTrue(e.message!!.contains("too large for this phone")) }
        // The same file with room for it opens as before, and so does one whose size is not known.
        assertTrue(BackupCrypto.open(ByteArrayInputStream(pbkenc2), password, fileBytes = 300 * mb, room = 700 * mb).use { it.readBytes() }.isNotEmpty())
        assertTrue(BackupCrypto.open(ByteArrayInputStream(pbkenc2), password, room = 1).use { it.readBytes() }.isNotEmpty())
        // A chunked backup needs one chunk of memory whatever its size, so it is never refused for its size.
        val p = plain(5000)
        assertArrayEquals(p, BackupCrypto.open(ByteArrayInputStream(locked(p)), password, rounds, fileBytes = 2048 * mb, room = 8 * mb).use { it.readBytes() })
    }

    /** The estimate can be wrong on some phone. Running out of memory inside the old reader still ends as a plain refusal, not a crash. */
    @Test fun runningOutOfMemoryInsideTheOldReaderIsARefusalToo() {
        val starved = object : InputStream() {
            override fun read(): Int = throw OutOfMemoryError("invented")
            override fun read(b: ByteArray, off: Int, len: Int): Int = throw OutOfMemoryError("invented")
            override fun close(): Unit = throw OutOfMemoryError("invented")
        }
        val input = BackupCrypto.open(java.io.SequenceInputStream(ByteArrayInputStream(pbkenc2.copyOf(8 + 4 + 16 + 12)), starved), password)
        try { input.read(ByteArray(100)); fail("read") } catch (e: BackupCrypto.TooLarge) { }
        // Closing a reader that never finished makes the cipher finish what it holds, which asks for the memory once more.
        try { input.close(); fail("closed") } catch (e: BackupCrypto.TooLarge) { }
    }

    // ---- Memory ----

    private class CountingIn(private val from: InputStream) : InputStream() {
        var n = 0L
        override fun read(): Int = from.read().also { if (it >= 0) n++ }
        override fun read(b: ByteArray, off: Int, len: Int): Int = from.read(b, off, len).also { if (it > 0) n += it }
    }

    /** The description is the first thing in the zip. Reading it must need the first chunk only, not the file. */
    @Test fun theFirstBytesComeFromTheFirstChunkAlone() {
        val p = plain(4 * chunk + 100)
        val source = CountingIn(ByteArrayInputStream(locked(p)))
        val input = BackupCrypto.open(source, password, rounds)
        assertEquals(p[0].toInt() and 0xFF, input.read())
        assertTrue("read ${source.n} bytes of the file for its first byte", source.n <= head + sealed + 1)
        val some = ByteArray(1000); assertEquals(1000, input.read(some)); assertArrayEquals(p.copyOfRange(1, 1001), some)
        assertTrue(source.n <= head + sealed + 1)
    }

    @Test fun eachChunkIsSentOnAsSoonAsTheNextBegins() {
        val out = ByteArrayOutputStream()
        val lock = BackupCrypto.lock(out, password, rounds)
        assertEquals("the header goes first", head, out.size())
        lock.write(plain(chunk))
        assertEquals("a full chunk waits: it may be the last", head, out.size())
        lock.write(1)
        assertEquals(head + sealed, out.size())
        lock.write(plain(2 * chunk))
        assertEquals(head + 3 * sealed, out.size())
        lock.close()
        assertEquals(head + 3 * sealed + 1 + tag, out.size())
        lock.close()   // closing twice adds nothing
        assertEquals(head + 3 * sealed + 1 + tag, out.size())
    }

    /** Invented bytes for any position in a file of any length, without holding the file. */
    private fun invent(into: ByteArray, position: Long, n: Int) { for (i in 0 until n) { val p = position + i; into[i] = (p * 31 + (p ushr 12) * 7).toByte() } }

    /** The locked form of [total] invented bytes, made as it is read, so the test itself never holds the file. */
    private inner class LockedAsRead(private val total: Long) : InputStream() {
        private val pending = object : ByteArrayOutputStream(chunk + 4096) { fun bytes(): ByteArray = buf }
        private var at = 0
        private val lock: OutputStream = BackupCrypto.lock(pending, password, rounds)
        private var written = 0L
        private var finished = false
        private val block = ByteArray(64 * 1024)
        override fun read(): Int { val one = ByteArray(1); return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            while (at == pending.size()) {
                if (finished) return -1
                pending.reset(); at = 0
                if (written < total) { val n = minOf(block.size.toLong(), total - written).toInt(); invent(block, written, n); lock.write(block, 0, n); written += n }
                else { lock.close(); finished = true }
            }
            val n = minOf(len, pending.size() - at)
            System.arraycopy(pending.bytes(), at, b, off, n); at += n
            return n
        }
    }

    /** What is still held once everything that can be let go has been. */
    private fun held(): Long { repeat(3) { System.gc(); Thread.sleep(50) }; return Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() } }

    /**
     * 128 MB goes through the lock and back out without the memory held growing with it. Measured before the change, opening a
     * one-message file of 64 MB held 65 MB once its first byte was out (and the whole locked file as well just before that).
     */
    @Test fun aLargeBackupIsLockedAndOpenedInTheMemoryOfAChunk() {
        val mb = 1024L * 1024
        val total = 128 * mb
        val input = BackupCrypto.open(LockedAsRead(total), password, rounds)
        val buffer = ByteArray(64 * 1024); val expected = ByteArray(buffer.size)
        var read = 0L
        fun readTo(limit: Long) {
            while (read < limit) {
                val n = input.read(buffer, 0, minOf(buffer.size.toLong(), limit - read).toInt())
                assertTrue("ended at $read", n > 0)
                invent(expected, read, n)
                if (!java.util.Arrays.equals(buffer, 0, n, expected, 0, n)) fail("wrong bytes near $read")
                read += n
            }
        }
        readTo(2 * mb)                // both ends have their buffers by now
        val start = held()
        readTo(total / 2)
        val middle = held()
        readTo(total)
        val end = held()
        assertEquals(-1, input.read())
        input.close()
        val grew = maxOf(middle, end) - start
        assertTrue("held ${grew / mb} MB more while ${total / mb} MB went through", grew < 16 * mb)
    }

    // ---- Reading a file for the app ([BackupCrypto.read]) ----

    @Test fun readingNamesAWrongPasswordAndAMissingOne() {
        val file = locked(plain(5000))
        try { BackupCrypto.read(ByteArrayInputStream(file), "wrong horse") { it.readBytes() }; fail("opened") } catch (e: BackupCrypto.WrongPassword) { }
        try { BackupCrypto.read(ByteArrayInputStream(file), null) { it.readBytes() }; fail("opened") } catch (e: BackupCrypto.NeedsPassword) { }
        assertArrayEquals(plain(5000), BackupCrypto.read(ByteArrayInputStream(file), password) { it.readBytes() })
        // A plain zip passes through as it is.
        assertArrayEquals(plain(5000), BackupCrypto.read(ByteArrayInputStream(plain(5000)), null) { it.readBytes() })
    }

    /**
     * A zip reader stops at the zip's own end and never asks for what follows. A restore reads the locked file to its end all the
     * same, so one cut short after the part the reader wanted is still refused. Looking at the description does not: it stays quick.
     */
    @Test fun aRestoreReadsToTheEndSoACutInTheUnreadPartStillShows() {
        val p = plain(3 * chunk + 100)
        val cut = locked(p).copyOf(head + 2 * sealed + 50)
        assertEquals(p[0].toInt() and 0xFF, BackupCrypto.read(ByteArrayInputStream(cut), password) { s -> s.use { it.read() } })
        try { BackupCrypto.read(ByteArrayInputStream(cut), password, toTheEnd = true) { s -> s.use { it.read() } }; fail("restored") }
        catch (e: BackupCrypto.Damaged) { }
        // A whole file read to the end is simply read.
        assertEquals(p[0].toInt() and 0xFF, BackupCrypto.read(ByteArrayInputStream(locked(p)), password, toTheEnd = true) { s -> s.use { it.read() } })
    }

    /** The whole way a real backup is read: described from its first chunk alone, then unpacked file by file and read to its end. */
    @Test fun aLockedBackupIsDescribedFromItsFirstChunkAndUnpackedWhole() {
        val manifest = BackupFormat.Manifest(BackupFormat.FORMAT, 1_797_000_000_000L, "0.1", 8, 5, false, sortedMapOf("statements" to 1))
        val db = ByteArray(100).also { "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII).copyInto(it); it[63] = 8 }
        val pdf = ByteArray(5 * chunk / 2).also { java.util.Random(7).nextBytes(it) }   // noise does not squeeze, so the zip is several chunks long
        val file = ByteArrayOutputStream().also { out ->
            BackupCrypto.lock(out, password, rounds).use { locked ->
                BackupFormat.write(locked, manifest, listOf(
                    BackupFormat.Entry(BackupFormat.LEDGER) { it.write(db) }, BackupFormat.Entry(BackupFormat.STATEMENTS) { it.write(db) },
                    BackupFormat.Entry(BackupFormat.PDF_DIR + "harbour_0.pdf") { it.write(pdf) },
                ))
            }
        }.toByteArray()
        assertTrue("${file.size} bytes", file.size > head + 2 * sealed)

        val source = CountingIn(ByteArrayInputStream(file))
        assertEquals(manifest, BackupCrypto.read(source, password) { BackupFormat.readManifest(it) })
        assertTrue("read ${source.n} bytes of the file for its description", source.n <= head + sealed + 1)

        val dest = tmp.newFolder("in")
        assertEquals(manifest, BackupCrypto.read(ByteArrayInputStream(file), password, toTheEnd = true) { BackupFormat.extract(it, dest) })
        assertArrayEquals(pdf, File(dest, "statements/harbour_0.pdf").readBytes())

        // The same file with a few bytes missing from its end is not a backup to restore from, wherever the unpacking stops.
        try { BackupCrypto.read(ByteArrayInputStream(file.copyOf(file.size - 5)), password, toTheEnd = true) { BackupFormat.extract(it, tmp.newFolder("cut")) }; fail("unpacked a file cut short") }
        catch (e: BackupCrypto.Damaged) { }
    }

    /**
     * Everything that reads a locked file does it through the one reader: the look at what a file holds, the restore, and with
     * them a file brought down from Google Drive. None opens the cipher itself, and none holds a file in memory to do it.
     */
    @Test fun everyReaderOfALockedFileGoesThroughTheOneReader() {
        val runner = File("src/main/java/app/passbook/backup/BackupRunner.kt").readText()
        assertEquals(1, Regex("BackupCrypto\\.read\\(").findAll(runner).count())
        assertTrue(runner.contains("return BackupCrypto.read(input, password ?: Secrets(app).backupPassword, size, toTheEnd, read)"))
        // The restore reads to the end; the look at the description does not have to.
        assertTrue(runner.contains("unlocked(app, uri, password, toTheEnd = true) { BackupFormat.extract(it, work) }"))
        assertTrue(runner.contains("unlocked(app, uri, password) { BackupFormat.readManifest(it) }"))
        // Whether a file is locked is read from its first eight bytes.
        assertTrue(runner.contains("app.contentResolver.openInputStream(uri)?.use { BackupCrypto.isLocked(it) } ?: false"))
        for (name in listOf("backup/BackupRunner.kt", "backup/DriveBackup.kt", "backup/Drive.kt", "backup/BeforeRestore.kt", "backup/Swap.kt", "ui/BackupScreen.kt")) {
            val text = File("src/main/java/app/passbook/$name").readText()
            assertFalse("$name opens a locked file itself", text.contains("BackupCrypto.open("))
            assertFalse("$name makes a cipher of its own", text.contains("Cipher.getInstance"))
            assertFalse("$name holds a whole file in memory", text.contains(".readBytes()"))
        }
    }

    /** A picked file is copied into the app's storage as it is, never opened on the way, and stopped at the largest a backup can be. */
    @Test fun aPickedFileIsCopiedAsItIsAndStoppedAtTheLargestABackupCanBe() {
        val file = locked(plain(chunk + 9))
        val copy = ByteArrayOutputStream()
        BackupRunner.copyCapped(ByteArrayInputStream(file), copy, max = file.size.toLong())
        assertArrayEquals(file, copy.toByteArray())
        try { BackupRunner.copyCapped(ByteArrayInputStream(file), ByteArrayOutputStream(), max = file.size - 1L); fail("copied") }
        catch (e: BackupFormat.BadBackup) { assertTrue(e.message!!.contains("larger than a Passbook backup can be")) }
        // The largest backup there can be is not refused for what locking adds to it: one tag for each chunk, and the header.
        assertEquals(BackupCrypto.lockedBytes(BackupFormat.MAX_TOTAL_BYTES), BackupRunner.MAX_FILE_BYTES)
        assertEquals(head + BackupFormat.MAX_TOTAL_BYTES + tag * (BackupFormat.MAX_TOTAL_BYTES / chunk), BackupRunner.MAX_FILE_BYTES)
    }
}
