package app.passbook.gmail

import app.passbook.ai.Categories
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Measures the categoriser on a ledger exported to a tab-separated file, printing counts only. It runs when PASSBOOK_EVAL names
 * such a file and is skipped otherwise, so no real payee ever needs to be written into a test.
 * Columns: payeeRaw, payee, amountMinor, category, categorySource.
 */
class CategoriserEvalTest {
    @Test fun measure() {
        val path = System.getenv("PASSBOOK_EVAL"); assumeTrue(path != null && File(path).exists())
        val rows = File(path!!).readLines().map { it.split('\t') }.filter { it.size >= 5 }
        fun s(x: String) = x.ifEmpty { null }
        val items = rows.map { Categoriser.Item(s(it[0]), s(it[1]), it[2].toLong() < 0, s(it[3]), it[4].ifEmpty { "rules" }, locked = it[4] in setOf("transfer", "match", "rule", "you")) }
        val d = Categoriser.decide(items, emptyMap(), Categories.outgoing, Categories.incoming)
        fun mixed(cat: (Int) -> String?) = items.indices.filter { d[it].key != null && !items[it].locked }.groupBy { (if (items[it].outgoing) "o|" else "i|") + d[it].key }.values.filter { g -> g.map(cat).toSet().size > 1 }.sumOf { it.size }
        println("EVAL rows=${rows.size}")
        println("EVAL uncategorised before=${items.count { it.category == null }} after=${d.count { it.category == null }}")
        println("EVAL in payees with mixed categories before=${mixed { items[it].category }} after=${mixed { d[it].category }}")
        println("EVAL changed=${items.indices.count { items[it].category != null && d[it].category != items[it].category }} filled=${items.indices.count { items[it].category == null && d[it].category != null }}")
        println("EVAL sources=" + d.groupingBy { it.source }.eachCount())
        println("EVAL unsettled txns=${d.count { it.unsettled }} payees=${items.indices.filter { d[it].unsettled }.map { d[it].key }.toSet().size}")
        println("EVAL before=" + items.groupingBy { it.category }.eachCount().toSortedMap(compareBy { it ?: "" }))
        println("EVAL after=" + d.groupingBy { it.category }.eachCount().toSortedMap(compareBy { it ?: "" }))
        println("EVAL distinct names before=${items.mapNotNull { it.payee }.toSet().size} after=${d.mapNotNull { it.payee }.toSet().size} keys=${d.mapNotNull { it.key }.toSet().size}")
        println("EVAL merchant groups=" + items.indices.filter { d[it].source == "merchant" }.groupBy { app.passbook.ui.MerchantBrands.match(items[it].payeeRaw)?.name }.map { (b, g) -> "$b:" + g.groupingBy { items[it].category }.eachCount() + "->" + d[g.first()].category })
        println("EVAL name groups=" + items.indices.filter { d[it].source == "name" }.map { "${items[it].category}->${d[it].category}" }.groupingBy { it }.eachCount())
        println("EVAL unsettled shape=" + items.indices.filter { d[it].unsettled }.groupingBy { (if (items[it].outgoing) "out " else "in ") + (if (items[it].category == null) "none" else "split") }.eachCount())
        println("EVAL moves=" + items.indices.filter { items[it].category != null && d[it].category != items[it].category }.groupingBy { items[it].category + ">" + d[it].category + " by " + d[it].source }.eachCount().entries.sortedByDescending { it.value }.take(25))
    }
}
