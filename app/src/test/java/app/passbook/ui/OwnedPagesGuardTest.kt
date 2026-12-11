package app.passbook.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Things on the Settings, Sources and Ask pages that only the drawing code decides, checked in its text: names that point at
 * a row, sheets that open at full height, and how a screen reader meets switches, titles, icon buttons and logos.
 */
class OwnedPagesGuardTest {
    private fun src(path: String) = File("src/main/java/app/passbook/$path").readText()
    private val pages = listOf("ui/SettingsScreen.kt", "ui/ProfileScreen.kt", "ui/Places.kt", "ui/OnDeviceCard.kt", "ui/PretendSync.kt", "ui/Feedback.kt",
        "ui/CoverageReport.kt", "ui/Coverage.kt", "ui/SourcesScreen.kt", "ui/SourcesState.kt", "ui/AskScreen.kt", "ui/AskBlocks.kt", "ui/Wipe.kt") +
        listOf("ui/workflow", "ai", "ask").flatMap { d -> File("src/main/java/app/passbook/$d").walkTopDown().filter { it.isFile }.map { "$d/${it.name}" } }

    /** The key is saved on the row "Email reader", under "Reading mail". Regression: messages sent people to a "Reader" that no page has. */
    @Test fun everyPointerToTheKeyNamesTheRowAsItIsWritten() {
        assertEquals("Email reader", Place.Reader.title)
        val wrong = pages.flatMap { p -> src(p).lines().filter { Regex("\\b(under|in|to|open) Reader\\b").containsMatchIn(it) }.map { "$p: ${it.trim()}" } }
        assertEquals(emptyList<String>(), wrong)
        assertTrue(src("ui/AskScreen.kt").contains("under Email reader"))
    }

    /**
     * Ask's ledger is handed the card bills paid from a bank account ([app.passbook.data.PaidInto]), as the Cards page is: without
     * them Ask dated a card's figure to an earlier day than the card's own page did.
     */
    @Test fun askIsHandedTheCardBillsPaidFromABank() {
        val ask = src("ui/AskScreen.kt")
        assertTrue(ask.contains("dao.paidInto()")); assertTrue(ask.contains("paidInto = paid"))
        assertTrue("a new list of paid bills would not rebuild the ledger", Regex("val ledger = remember\\([^)]*\\bpaid\\b").containsMatchIn(ask))
    }

    /** The short form of how a question was read is the model's own, not the full line cut at a dash it no longer has. */
    @Test fun askShowsTheShortFormOfHowAQuestionWasRead() {
        val ask = src("ui/AskScreen.kt")
        assertFalse(ask.contains("substringBefore(\" \u2014\")")); assertTrue(ask.contains("T(it.short,"))
    }

    /** A day's net on the Transactions list leaves out the accounts the owner left out of spending, as every other net does. */
    @Test fun theTransactionsDayHeaderLeavesOutAccountsLeftOutOfSpending() {
        val ledger = src("ui/LedgerScreen.kt")
        assertTrue(ledger.contains("Tags.outOfSpend(accounts)")); assertTrue(ledger.contains("DayHeader.net(rows, outOfSpend)"))
        assertFalse(ledger.contains("DayHeader.net(rows)"))
    }

    /** Half open, the report's Share button and its last lines sat below the edge of the screen. */
    @Test fun theSettingsSheetOpensAtItsFullHeight() {
        assertTrue(src("ui/SettingsScreen.kt").contains("rememberModalBottomSheetState(skipPartiallyExpanded = true)"))
    }

    /** A row that is a switch is one control that says whether it is on; the drawn switch inside it is not a second one. */
    @Test fun aSwitchRowIsOneControlWithItsState() {
        val ask = src("ui/AskScreen.kt")
        assertEquals(emptyList<String>(), ask.lines().filter { it.contains("clickable(") && it.contains("Role.Switch") }.map { it.trim() })
        assertEquals(emptyList<String>(), ask.lines().filter { it.contains("Switch(") && it.contains("onCheckedChange = {") }.map { it.trim() })
    }

    @Test fun sheetAndDialogTitlesAreHeadings() {
        mapOf(
            "ui/SettingsScreen.kt" to listOf("App lock", "Delete all my data", "Coverage report", "What leaves this phone", "Send feedback"),
            "ui/AskScreen.kt" to listOf("Start a new chat?", "A routine from this question", "How questions are read"),
            "ui/SourcesScreen.kt" to listOf("Gmail accounts", "Start from"),
        ).forEach { (file, titles) ->
            val text = src(file)
            titles.forEach { t ->
                assertTrue("$file: \"$t\" is not a heading", text.contains("Heading(\"$t\""))
                assertFalse("$file: \"$t\" is still plain text", text.contains("T(\"$t\", PbType.section"))
            }
        }
        // The count of transactions over the list a question opened.
        assertTrue(src("ui/AskScreen.kt").contains("Heading(if (all.size == 1) \"1 transaction\""))
    }

    /** One 48dp target each, with a name, from the shared piece. */
    @Test fun askDrawsItsIconButtonsWithTheSharedOne() {
        val ask = src("ui/AskScreen.kt")
        assertFalse(ask.contains("IconButton("))
        listOf("Back", "New chat", "How questions are read", "Copy answer", "Share answer", "Ask again", "Clear question").forEach {
            assertTrue("no icon button named $it", ask.contains("\"$it\""))
        }
    }

    /** A logo beside the name it stands for is not read out as well. */
    @Test fun aLogoBesideItsNameIsNotSpoken() {
        listOf("ui/SourcesScreen.kt", "ui/AskBlocks.kt").forEach { file ->
            val spoken = src(file).lines().filter { Regex("(^|[\\s>])Logo\\(").containsMatchIn(it) && !it.contains("unspoken()") }.map { it.trim() }
            assertEquals(file, emptyList<String>(), spoken)
        }
    }

    /** What the policy promises about the statement layout a tester may share, against what [app.passbook.statements.LayoutExport] does. */
    @Test fun thePolicyCoversSharingAStatementLayout() {
        val policy = File("../docs/launch/PRIVACY_POLICY.md").readText()
        val part = policy.substringAfter("## What you may choose to send to the developer").substringBefore("\n## ")
        assertTrue(part.contains("Share this statement's layout"))
        listOf("every digit", "column headings", "shows you the whole text", "cannot hide").forEach { assertTrue("the policy does not say: $it", part.contains(it)) }
        // The app's own names for things, as the pages write them.
        assertTrue(policy.contains(Place.Wipe.title)); assertTrue(policy.contains(Place.Logos.title))
        assertFalse(policy.contains("Profile → Delete all my data"))
    }
}
