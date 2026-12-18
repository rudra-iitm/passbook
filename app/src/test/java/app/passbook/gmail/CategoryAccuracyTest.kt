package app.passbook.gmail

import app.passbook.ai.Categories
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Measures the categoriser without AI on a labelled set of invented payees (src/test/resources/categoriser-eval.tsv) and holds
 * the measured numbers as floors, so a change to the brand list, the chains or the telling words cannot quietly make it worse.
 *
 * Three numbers, because one accuracy figure would hide the mistake that matters most here:
 *  - precision: of the payees it put somewhere, how many it put in the right place;
 *  - coverage: of the payees with a right answer, how many it answered at all (the rest wait for the AI or the owner);
 *  - restraint: of the payees only the owner can place (a person, a wallet top-up, cash), how many it left alone.
 * A wrong guess is worse than no guess: the owner sees an empty category and fills it; a wrong one looks settled.
 *
 * When this test fails because the numbers went UP, raise the floors to the new figures (they are a ratchet).
 */
class CategoryAccuracyTest {
    private data class Case(val outgoing: Boolean, val raw: String, val payee: String, val expected: String?)

    private val cases: List<Case> = javaClass.classLoader!!.getResourceAsStream("categoriser-eval.tsv")!!.bufferedReader().readLines()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .map { line -> line.split('\t').let { Case(it[0] == "out", it[1], it[2], it[3].takeUnless { c -> c == "-" }) } }

    private fun run(): List<Pair<Case, String?>> {
        val items = cases.map { Categoriser.Item(it.raw, it.payee, it.outgoing, null, "rules") }
        val decided = Categoriser.decide(items, emptyMap(), Categories.outgoing, Categories.incoming)
        return cases.zip(decided.map { it.category })
    }

    @Test fun theLabelsUseOnlyRealCategories() {
        val known = (Categories.outgoing + Categories.incoming).toSet()
        val strays = cases.mapNotNull { it.expected }.filter { it !in known }
        assertTrue("labels that are not categories: $strays", strays.isEmpty())
        assertTrue("the set should be big enough to mean something", cases.size >= 140)
    }

    @Test fun accuracyHoldsItsFloor() {
        val results = run()
        val labelled = results.filter { it.first.expected != null }
        val answered = labelled.filter { it.second != null }
        val right = answered.count { it.second == it.first.expected }
        val ownerOnly = results.filter { it.first.expected == null }
        val leftAlone = ownerOnly.count { it.second == null }

        val precision = right.toDouble() / answered.size.coerceAtLeast(1)
        val coverage = answered.size.toDouble() / labelled.size
        val restraint = leftAlone.toDouble() / ownerOnly.size.coerceAtLeast(1)
        val wrong = answered.filter { it.second != it.first.expected }
        val missed = labelled.filter { it.second == null }
        val guessed = ownerOnly.filter { it.second != null }

        println("CATEGORY EVAL cases=${results.size} labelled=${labelled.size} answered=${answered.size} right=$right")
        println("CATEGORY EVAL precision=%.3f coverage=%.3f restraint=%.3f (%d/%d left alone)".format(precision, coverage, restraint, leftAlone, ownerOnly.size))
        wrong.forEach { println("CATEGORY EVAL wrong: ${it.first.payee} -> ${it.second} (should be ${it.first.expected})") }
        missed.forEach { println("CATEGORY EVAL missed: ${it.first.payee} (${it.first.expected})") }
        guessed.forEach { println("CATEGORY EVAL guessed for the owner: ${it.first.payee} -> ${it.second}") }

        assertTrue("precision fell to %.3f".format(precision), precision >= PRECISION_FLOOR)
        assertTrue("coverage fell to %.3f".format(coverage), coverage >= COVERAGE_FLOOR)
        assertTrue("restraint fell to %.3f".format(restraint), restraint >= RESTRAINT_FLOOR)
    }

    private companion object {
        // Measured on 2026-12-18 (149 cases): precision 126/126, coverage 126/130, restraint 19/19. Before the fixes made the same
        // day the figures were 117/117, 117/129 and 19/20. See docs/AI_ARCHITECTURE.md, "Measuring the categoriser".
        const val PRECISION_FLOOR = 1.0
        const val COVERAGE_FLOOR = 0.965
        const val RESTRAINT_FLOOR = 1.0
    }
}
