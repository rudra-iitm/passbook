package app.passbook.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WipeTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun deletingEverythingEmptiesEachFolderAndLeavesNothingBehind() {
        val root = tmp.newFolder("app")
        val dirs = listOf("databases", "files", "cache", "shared_prefs").map { File(root, it) }
        File(root, "databases/passbook.db").apply { parentFile!!.mkdirs(); writeText("x") }
        File(root, "files/backups/before-restore/passbook.db").apply { parentFile!!.mkdirs(); writeText("x") }
        File(root, "files/backups/before-upgrade/passbook.db.v6").apply { parentFile!!.mkdirs(); writeText("x") }
        File(root, "cache/drive-in.zip").apply { parentFile!!.mkdirs(); writeText("x") }
        File(root, "shared_prefs/passbook-secrets.xml").apply { parentFile!!.mkdirs(); writeText("x") }
        val keptAside = File(root, "lib").apply { mkdirs() }
        assertEquals(emptyList<File>(), Wipe.emptyFolders(dirs))
        dirs.forEach { assertTrue("$it is emptied", !it.exists() || it.list()!!.isEmpty()) }
        assertTrue(keptAside.exists())
    }
}
