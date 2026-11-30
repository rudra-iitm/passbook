package app.passbook.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.passbook.data.PassbookDao
import app.passbook.data.Seed
import app.passbook.data.TxnRow
import app.passbook.gmail.PayeeKey

/** Everything paid to, or received from, one payee, under whichever spellings its records used. */
class PayeeGroup(val key: String, val outgoing: Boolean, val name: String, val rows: List<TxnRow>) {
    val totalMinor: Long get() = rows.sumOf { kotlin.math.abs(it.amountMinor) }
    val categoryName: String? get() = rows.groupingBy { it.categoryName }.eachCount().maxByOrNull { it.value }?.key
    val categoryId: Long? get() = rows.groupingBy { it.categoryId }.eachCount().maxByOrNull { it.value }?.key
    /** No category yet, or only the "some person" one that says nothing about what the money was for. */
    val toSort: Boolean get() = rows.any { it.categoryId == null || (it.categoryId == Seed.PEOPLE && it.categorySource != "you") }
}

/** The rules of the payee list, apart from the screen so they are tested. */
object Payees {
    /** Payees with their payments, the ones paid most often first. Own transfers and payments naming nobody are left out. */
    fun groups(rows: List<TxnRow>): List<PayeeGroup> =
        rows.filter { !it.isOwnTransfer && (it.payeeRaw ?: it.payee) != null }
            .groupBy { (it.amountMinor < 0) to PayeeKey.of(it.payeeRaw ?: it.payee) }.filter { it.key.second != null }
            .map { (k, list) -> PayeeGroup(k.second!!, k.first, list.groupingBy { it.payee ?: it.payeeRaw!! }.eachCount().maxBy { it.value }.key, list.sortedByDescending { it.postedAt }) }
            .sortedWith(compareByDescending<PayeeGroup> { it.rows.size }.thenByDescending { it.totalMinor })

    /** One row to decide on for each spelling in the group, so the rule that is stored covers all of them. */
    fun representatives(g: PayeeGroup): List<TxnRow> = g.rows.filter { it.payeeRaw != null }.distinctBy { it.payeeRaw!!.lowercase() }
}

/**
 * Payees, most-paid first, each with the category its payments carry. Tapping one sets the category for every payment to it,
 * past and future. The page opens on the payees that still need sorting, so a few minutes here files most of the ledger.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PayeesScreen(dao: PassbookDao, onBack: () -> Unit, onDecide: (TxnRow, Long, Boolean, String?) -> Unit) {
    val c = LocalPb.current
    val loaded by remember(dao) { dao.allTxns() }.collectAsStateWithLifecycle(null as List<TxnRow>?)
    var all by rememberSaveable { mutableStateOf(false) }
    var open by remember { mutableStateOf<PayeeGroup?>(null) }
    val groups = remember(loaded) { Payees.groups(loaded.orEmpty()) }
    val shown = if (all) groups else groups.filter { it.toSort }

    Screen(c.toneTxn, "Payees", root = false, onBack = onBack) {
        if (loaded == null) { items(4, key = { "loading-$it" }) { TxnCardSkeleton() }; return@Screen }
        item(key = "filter") {
            Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                ChoiceChip("To sort · ${groups.count { it.toSort }}", !all, { all = false })
                ChoiceChip("All · ${groups.size}", all, { all = true })
            }
        }
        if (shown.isEmpty()) {
            item(key = "none") { EmptyState(Glyph.Person, if (all) "No payees yet" else "Every payee is sorted", if (all) "Payees appear here once a payment that names one has been read." else "New payees that need a category will appear here.", PbData.hues(c)[0]) }
            return@Screen
        }
        item(key = "list") {
            Card(padded = false) {
                shown.forEachIndexed { i, g ->
                    if (i > 0) Rule()
                    ValueRow(brandAlias(g.name) ?: g.name, (if (g.rows.size == 1) "1 payment" else "${g.rows.size} payments") + " · " + Money.plain(g.totalMinor) + (if (g.outgoing) "" else " received"),
                        onClick = { open = g }, leading = { Logo(Brands.merchant(g.name), fallback = g.name, size = 40.dp) },
                        trailing = { if (g.categoryName != null && !(g.toSort && g.categoryId == Seed.PEOPLE)) Chip(g.categoryName!!) else PromptChip(if (g.categoryId == Seed.PEOPLE) "Who is this?" else "Category") })
                }
            }
        }
    }

    open?.let { g ->
        androidx.compose.material3.ModalBottomSheet(onDismissRequest = { open = null }, containerColor = c.surface, contentColor = c.ink) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(start = PbSpace.s5, end = PbSpace.s5, bottom = PbSpace.s6)) {
                T(brandAlias(g.name) ?: g.name, PbType.section)
                Gap(PbSpace.s1)
                T("Your choice is used for every payment ${if (g.outgoing) "to" else "from"} this payee, including later ones.", PbType.caption, c.inkMuted)
                Gap(PbSpace.s4)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                    Seed.categories.filter { if (g.outgoing) it.kind != "income" else it.kind != "expense" }.forEach { cat ->
                        ChoiceChip(cat.name, selected = cat.id == g.categoryId && !g.toSort, onClick = {
                            Payees.representatives(g).forEach { onDecide(it, cat.id, true, null) }
                            open = null
                        })
                    }
                }
            }
        }
    }
}
