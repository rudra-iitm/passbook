package app.passbook.data

import app.passbook.backup.BackupFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

class DocGuessTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `the kind is read from the file's name`() {
        assertEquals(DocKind.Payslip, DocGuess.kind("Payslip_Oct_2026.pdf"))
        assertEquals(DocKind.Payslip, DocGuess.kind("Salary Slip - November.pdf"))
        assertEquals(DocKind.Statement, DocGuess.kind("AcctStatement_XX4821_31102026.pdf"))
        assertEquals(DocKind.Tax, DocGuess.kind("Form16_FY2025-26.pdf"))
        assertEquals(DocKind.Tax, DocGuess.kind("26AS.pdf"))
        assertEquals(DocKind.Insurance, DocGuess.kind("health-policy-renewal.pdf"))
        assertEquals(DocKind.Receipt, DocGuess.kind("IMG_2041.jpg", "image/jpeg"))
        assertEquals(DocKind.Receipt, DocGuess.kind("invoice-8831.pdf"))
        assertEquals(DocKind.Other, DocGuess.kind("scan0001.pdf", "application/pdf"))
        assertEquals(DocKind.Other, DocKind.of("something-new")); assertEquals(DocKind.Payslip, DocKind.of("payslip"))
    }

    @Test fun `the month is read from the name and never invented`() {
        assertEquals("2026-10", DocGuess.month("Payslip_Oct_2026.pdf"))
        assertEquals("2026-10", DocGuess.month("payslip october 2026.pdf"))
        assertEquals("2026-10", DocGuess.month("2026-10 statement.pdf"))
        assertEquals("2026-10", DocGuess.month("stmt_202610.pdf"))
        assertEquals("2026-10", DocGuess.month("statement 10-2026.pdf"))
        assertEquals("2026-03", DocGuess.month("Payslip-Mar'26.pdf"))
        assertNull(DocGuess.month("scan0001.pdf"))
        assertNull(DocGuess.month("IMG_2041.jpg"))
        assertNull("thirteen is not a month", DocGuess.month("report 2026-13.pdf"))
        assertNull(DocGuess.month("account 482199.pdf"))
    }

    @Test fun `titles and typed months are tidied`() {
        assertEquals("Payslip Oct 2026", DocGuess.title("Payslip_Oct_2026.pdf"))
        assertEquals("Document", DocGuess.title(".pdf"))
        assertEquals("2026-10", DocGuess.typedMonth(" 2026-10 "))
        assertNull(DocGuess.typedMonth("Oct 2026")); assertNull(DocGuess.typedMonth("2026-13")); assertNull(DocGuess.typedMonth(""))
    }

    @Test fun `documents travel in a backup and nothing nested or stray comes out`() {
        val manifest = BackupFormat.Manifest(BackupFormat.FORMAT, 1L, "0.1", 8, 5, false, sortedMapOf("documents" to 2))
        val head = ByteArray(100).also { "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII).copyInto(it); it[63] = 8 }
        val zip = ByteArrayOutputStream().also { out ->
            BackupFormat.write(out, manifest, listOf(
                BackupFormat.Entry(BackupFormat.LEDGER) { it.write(head) }, BackupFormat.Entry(BackupFormat.STATEMENTS) { it.write(head) },
                BackupFormat.Entry(BackupFormat.DOC_DIR + "1.pdf", "%PDF payslip"), BackupFormat.Entry(BackupFormat.DOC_DIR + "2.jpg", "JPEG receipt"),
                BackupFormat.Entry(BackupFormat.DOC_DIR + "nested/3.pdf", "x"), BackupFormat.Entry("other/4.pdf", "x"),
            ))
        }.toByteArray()
        val dest = tmp.newFolder("in")
        assertEquals(manifest, BackupFormat.extract(ByteArrayInputStream(zip), dest))
        assertEquals("%PDF payslip", File(dest, "documents/1.pdf").readText())
        assertEquals(setOf("1.pdf", "2.jpg"), File(dest, "documents").list()!!.toSet())
        assertFalse(File(dest, "other").exists())
        assertTrue(File(dest, BackupFormat.LEDGER).isFile)
    }
}
