package app.passbook.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DocumentFilesTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun aPlainFileNameIsFoundInTheDocumentsFolder() {
        val dir = tmp.newFolder("documents")
        assertEquals(File(dir, "12.pdf").canonicalFile, DocumentFiles.inside(dir, "12.pdf"))
    }

    @Test fun aNameThatPointsAnywhereElseIsTreatedAsMissing() {
        val dir = tmp.newFolder("documents")
        File(tmp.root, "ledger.db").writeText("secret")
        listOf("../ledger.db", "..", ".", "", "a/b.pdf", "/data/data/app.passbook/databases/passbook.db", "a\\b.pdf", "..\\ledger.db", "x\u0000.pdf").forEach {
            assertNull("\"$it\" must not resolve", DocumentFiles.inside(dir, it))
        }
    }

    @Test fun aLinkLeadingOutOfTheFolderIsTreatedAsMissing() {
        val dir = tmp.newFolder("documents")
        val outside = File(tmp.root, "ledger.db").apply { writeText("secret") }
        val link = File(dir, "7.pdf")
        try { java.nio.file.Files.createSymbolicLink(link.toPath(), outside.toPath()) } catch (e: Exception) { return }   // a file system without links has nothing to test
        assertNull(DocumentFiles.inside(dir, "7.pdf"))
    }

    @Test fun onlyPlainNamesAreAcceptedFromABackup() {
        assertTrue(DocumentFiles.plainName("12.pdf"))
        assertTrue(DocumentFiles.plainName("3.heic"))
        assertFalse(DocumentFiles.plainName("../12.pdf"))
        assertFalse(DocumentFiles.plainName("sub/12.pdf"))
        assertFalse(DocumentFiles.plainName(".."))
    }
}
