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

/**
 * Everything paid to and received from one payee, under whichever spellings its records used. One payee is one row in the list:
 * a shop that was paid five times and sent one refund used to be listed twice, so "All" counted more rows than there were names.
 */
class PayeeGroup(val key: String, val name: String, val rows: List<TxnRow>) {
    /**
     * One direction of a payee's money. A category is chosen for each on its own (the stored rule is for one direction, and what
     * comes back from a shop is not spending), so each has its own category and its own need for sorting.
     */
    class Side(val outgoing: Boolean, val rows: List<TxnRow>) {
        val totalMinor: Long get() = rows.sumOf { kotlin.math.abs(it.amountMinor) }
        val categoryName: String? get() = rows.groupingBy { it.categoryName }.eachCount().maxByOrNull { it.value }?.key
        val categoryId: Long? get() = rows.groupingBy { it.categoryId }.eachCount().maxByOrNull { it.value }?.key
        /** No category yet, or only the "some person" one that says nothing about what the money was for. */
        val toSort: Boolean get() = rows.any { it.categoryId == null || (it.categoryId == Seed.PEOPLE && it.categorySource != "you") }
    }
    val paid: Side? = rows.filter { it.amountMinor < 0 }.takeIf { it.isNotEmpty() }?.let { Side(true, it) }
    val received: Side? = rows.filter { it.amountMinor >= 0 }.takeIf { it.isNotEmpty() }?.let { Side(false, it) }
    val sides: List<Side> = listOfNotNull(paid, received)
    /** The side the row's chip shows and the sheet opens on: one that still needs sorting, else the one with more payments, else what was paid. */
    val main: Side = sides.firstOrNull { it.toSort } ?: sides.maxBy { it.rows.size }
    /** Money moved either way. It orders the list; the row itself gives each direction's own figure ([Payees.caption]). */
    val totalMinor: Long get() = rows.sumOf { kotlin.math.abs(it.amountMinor) }
    val categoryName: String? get() = main.categoryName
    val categoryId: Long? get() = main.categoryId
    val toSort: Boolean get() = sides.any { it.toSort }
}

/** The rules of the payee list, apart from the screen so they are tested. */
object Payees {
    /** Payees with their payments, the ones paid most often first. Own transfers and payments naming nobody are left out. */
    fun groups(rows: List<TxnRow>): List<PayeeGroup> =
        rows.filter { !it.isOwnTransfer && (it.payeeRaw ?: it.payee) != null }
            .groupBy { PayeeKey.of(it.payeeRaw ?: it.payee) }
            .mapNotNull { (key, list) -> if (key == null) null else PayeeGroup(key, list.groupingBy { it.payee ?: it.payeeRaw!! }.eachCount().maxBy { it.value }.key, list.sortedByDescending { it.postedAt }) }
            .sortedWith(compareByDescending<PayeeGroup> { it.rows.size }.thenByDescending { it.totalMinor })

    private fun count(n: Int) = if (n == 1) "1 payment" else "$n payments"

    /**
     * What a payee's row says under the name: how many payments and how much. Money received is always marked as such, and a
     * payee with both gets both figures on the one row: "5 paid · ₹12,135, 1 received · ₹1,150".
     */
    fun caption(g: PayeeGroup): String {
        val paid = g.paid; val received = g.received
        return when {
            paid != null && received != null -> "${paid.rows.size} paid · ${Money.plain(paid.totalMinor)}, ${received.rows.size} received · ${Money.plain(received.totalMinor)}"
            received != null -> count(received.rows.size) + " · " + Money.plain(received.totalMinor) + " received"
            else -> count(g.rows.size) + " · " + Money.plain(g.totalMinor)
        }
    }

    /** One row to decide on for each spelling on that side, so the rule that is stored covers all of them. */
    fun representatives(side: PayeeGroup.Side): List<TxnRow> = side.rows.filter { it.payeeRaw != null }.distinctBy { it.payeeRaw!!.lowercase() }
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
                    ValueRow(brandAlias(g.name) ?: g.name, Payees.caption(g),
                        onClick = { open = g }, leading = { Logo(Brands.merchant(g.name), fallback = g.name, size = 40.dp) },
                        trailing = { if (g.categoryName != null && !(g.toSort && g.categoryId == Seed.PEOPLE)) Chip(g.categoryName!!) else PromptChip(if (g.categoryId == Seed.PEOPLE) "Who is this?" else "Category") })
                }
            }
        }
    }

    open?.let { g ->
        // A payee with money both ways has a category for each: the sheet says which one is being chosen and lets the other be picked.
        var outgoing by remember(g) { mutableStateOf(g.main.outgoing) }
        val side = g.sides.firstOrNull { it.outgoing == outgoing } ?: g.main
        androidx.compose.material3.ModalBottomSheet(onDismissRequest = { open = null }, containerColor = c.surface, contentColor = c.ink) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(start = PbSpace.s5, end = PbSpace.s5, bottom = PbSpace.s6)) {
                Heading(brandAlias(g.name) ?: g.name, PbType.section)
                if (g.sides.size > 1) {
                    Gap(PbSpace.s3)
                    Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                        g.sides.forEach { s -> ChoiceChip((if (s.outgoing) "Paid" else "Received") + " · ${s.rows.size}", s.outgoing == outgoing, { outgoing = s.outgoing }) }
                    }
                }
                Gap(PbSpace.s1)
                T("Your choice is used for every payment ${if (side.outgoing) "to" else "from"} this payee, including later ones.", PbType.caption, c.inkMuted)
                Gap(PbSpace.s4)
                CategoryPicker(side.categoryId.takeIf { !side.toSort }, { id ->
                    Payees.representatives(side).forEach { onDecide(it, id, true, null) }
                    open = null
                }, allow = { if (side.outgoing) it.kind != "income" else it.kind != "expense" })
            }
        }
    }
}
