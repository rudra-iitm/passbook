package app.passbook.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.passbook.data.Account
import app.passbook.statements.CardFacts
import app.passbook.statements.StatementDoc
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.ZoneId

/**
 * The statement card on a card's page, drawn as wide as it is on a 360 dp phone: what a screen reader hears of it, and how its
 * rows sit when the phone's text is set half as large again. The card and its amounts are invented; today is 10 December 2026.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h2000dp-xhdpi", application = android.app.Application::class)
class CardStatementLayoutTest {
    @get:Rule val page = createComposeRule()

    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 12, 10)
    private fun doc(id: String) = StatementDoc(id, "e-$id", "cards@malabar.example", "Statement", "", 0L, null, StatementDoc.READ)
    private val november = doc("nov") to CardFacts("Malabar Card", 23_110_00, 1_200_00, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), LocalDate.of(2026, 12, 20), LocalDate.of(2026, 11, 30), 150_000_00, null)
    private val october = doc("oct") to CardFacts("Malabar Card", 21_480_00, 1_100_00, LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31), LocalDate.of(2026, 11, 20), LocalDate.of(2026, 10, 31), 150_000_00, null)
    private val september = doc("sep") to CardFacts("Malabar Card", 19_000_00, 1_000_00, LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 30), LocalDate.of(2026, 10, 20), LocalDate.of(2026, 9, 30), 150_000_00, null)
    private fun card(vararg statements: Pair<StatementDoc, CardFacts>) =
        CardView(Account(3, "Malabar Card", "card", "7716", -23_641_00, null, "statement plus alerts since", null), emptyList(), statements.toList(), today, zone)

    private fun show(v: CardView, fontScale: Float = 1f) = page.setContent {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale)) {
            // The page keeps 16 dp either side of a card.
            PassbookTheme(dark = true) { Box(Modifier.width(328.dp).testTag("page")) { CardStatement(v, today) } }
        }
    }
    private fun root(): SemanticsNode = page.onNodeWithTag("page", useUnmergedTree = true).fetchSemanticsNode()

    /** One run of text as it was laid out: where it sits, how many lines it took, and whether any of it was cut off. */
    private data class Drawn(val text: String, val top: Float, val bottom: Float, val lines: Int, val cut: Boolean)
    private fun drawn(n: SemanticsNode): List<Drawn> {
        val out = ArrayList<Drawn>()
        fun walk(x: SemanticsNode) {
            x.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.let { t ->
                val laid = ArrayList<TextLayoutResult>()
                x.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(laid)
                val l = laid.first()
                // Cut off: it needed more lines than it was allowed, or its last line ends in an ellipsis. (Not hasVisualOverflow: a
                // one-line text that fits is laid out as wide as it may be and reported at its own width, which that reads as overflow.)
                out += Drawn(t.text, x.boundsInRoot.top, x.boundsInRoot.bottom, l.lineCount, l.multiParagraph.didExceedMaxLines || l.isLineEllipsized(l.lineCount - 1))
            }
            x.children.forEach(::walk)
        }
        walk(n)
        return out
    }

    @Test fun `the bars are said as the statements' totals and each fact is one stop`() {
        show(card(november, october, september))
        val heard = Heard.all(root())
        assertEquals(heard.toString(), "Totals of the last 3 statements, oldest first: 19,000 rupees, 21,480 rupees, 23,110 rupees.", heard.first())
        assertTrue(heard.toString(), heard.containsAll(listOf(
            "23,110 rupees due by 20 Dec", "Total due, 23,110 rupees", "Minimum due, 1,200 rupees", "Due date, 20 Dec",
            "Next statement, about, 30 Dec", "Bought today, due about, 20 Jan, in 41 days",
        )))
        // The caption over the bars is for the eye: the bars' own sentence already says what they are, so it is not said twice.
        assertFalse(heard.toString(), heard.any { it.contains(statementBarsCaption(3)) })
    }

    // Regression: two bars, the newest dark and the other pale, read as a pause sign even under their caption.
    @Test fun `two statements are compared in words and draw no bars`() {
        show(card(november, october))
        val heard = Heard.all(root())
        assertFalse(heard.toString(), heard.any { it.contains("Totals of") })
        assertEquals("The statement before asked for ₹21,480, ₹1,630 less than this one", previousStatementLine(21_480_00, 23_110_00))
        assertEquals("The statement before asked for ₹25,000, ₹1,890 more than this one", previousStatementLine(25_000_00, 23_110_00))
        assertEquals("The statement before asked for ₹23,110, the same as this one", previousStatementLine(23_110_00, 23_110_50))
    }

    @Test fun `one statement draws no bars, since one bar compares nothing`() {
        show(card(november))
        val heard = Heard.all(root())
        assertEquals(heard.toString(), "23,110 rupees due by 20 Dec", heard.first())
        assertFalse(heard.toString(), heard.any { it.contains("statement's total") || it.contains("Totals of") })
    }

    @Test fun `at half as large again no label runs past two lines and no row touches the next`() {
        show(card(november, october), fontScale = 1.5f)
        val rows = Heard.stops(root()).filter { it.config.isMergingSemanticsOfDescendants }.map(::drawn).filter { it.isNotEmpty() }
        assertTrue("the rows were found", rows.size >= 6)
        val all = rows.flatten()
        // Nothing is cut off, and a label takes two lines at most.
        assertEquals(emptyList<String>(), all.filter { it.cut }.map { it.text })
        assertEquals(emptyList<String>(), all.filter { it.lines > 2 }.map { "${it.text}: ${it.lines} lines" })
        // From the foot of one row's words to the head of the next row's there is clear space: 8 dp at least.
        val density = 2f   // xhdpi
        val tight = rows.zipWithNext().mapNotNull { (a, b) ->
            val gap = (b.minOf { it.top } - a.maxOf { it.bottom }) / density
            if (gap < 8f) "${a.first().text} → ${b.first().text}: $gap dp" else null
        }
        assertEquals(emptyList<String>(), tight)
    }
}
