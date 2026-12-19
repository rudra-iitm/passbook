package app.passbook.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.passbook.PassbookApp
import app.passbook.bills.Bill
import app.passbook.data.Document
import app.passbook.data.PassbookDao
import app.passbook.data.TxnRow
import app.passbook.data.counted

/** One search over everything the app holds, apart from the screen so it is tested. Every word typed must be found. */
object Finder {
    class Found(val payees: List<PayeeGroup>, val txns: List<TxnRow>, val bills: List<Bill>, val documents: List<Document>, val tags: List<Tags.Group> = emptyList()) {
        val empty: Boolean get() = payees.isEmpty() && txns.isEmpty() && bills.isEmpty() && documents.isEmpty() && tags.isEmpty()
    }

    private fun words(text: String) = text.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    private fun has(hay: String, words: List<String>) = hay.lowercase().let { h -> words.all { h.contains(it) } }

    /** [rows]: every transaction kept, counted or not. Each is found; only counted ones go into a payee's or a tag's total. */
    fun search(text: String, rows: List<TxnRow>, extras: Map<Long, TxnExtras.Extra>, bills: List<Bill>, documents: List<Document>): Found {
        val w = words(text)
        if (w.isEmpty()) return Found(emptyList(), emptyList(), emptyList(), emptyList())
        val q = LedgerQuery(text)
        val counted = rows.counted()
        return Found(
            Payees.groups(counted).filter { has(it.name + " " + it.key, w) }.take(6),
            rows.filter { r -> q.matches(r, extras[r.id]?.let { it.title + " " + it.note + " " + it.tags.joinToString(" ") }.orEmpty()) }.take(30),
            bills.filter { has(it.name, w) }.take(6),
            documents.filter { has(it.title + " " + it.kind + " " + (it.note ?: ""), w) }.take(6),
            Tags.groups(counted, extras).filter { has(it.name, w) }.take(6),
        )
    }
}

/** Search across payees, transactions (including your notes and tags), bills and documents. */
@Composable
fun SearchScreen(dao: PassbookDao, onBack: () -> Unit, open: (String) -> Unit) {
    val c = LocalPb.current
    val host = LocalContext.current.applicationContext as PassbookApp
    // Every transaction kept: one the ledger does not count is still found, and marked so.
    val rows by remember(dao) { dao.everyTxn() }.collectAsStateWithLifecycle(emptyList())
    val bills by remember(host) { host.db.billsDao().bills() }.collectAsStateWithLifecycle(emptyList())
    val documents by remember(host) { host.db.documentDao().all() }.collectAsStateWithLifecycle(emptyList())
    val extras by TxnExtras.all.collectAsStateWithLifecycle()
    var text by rememberSaveable { mutableStateOf("") }
    // The search runs off the main thread, a moment after typing pauses, so each key press stays instant however large the
    // ledger. Until the new results arrive the last ones stay on screen rather than the page going blank.
    var results by remember { mutableStateOf<Pair<String, Finder.Found>?>(null) }
    androidx.compose.runtime.LaunchedEffect(text, rows, bills, documents, extras) {
        if (text.isBlank()) { results = null; return@LaunchedEffect }
        if (results != null) kotlinx.coroutines.delay(150)
        val f = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { Finder.search(text, rows, extras, bills, documents) }
        results = text to f
    }
    val found = results?.second

    // One field for both: typing searches as before, and once it reads like a question the first row offers to ask it. The keyboard's
    // search key asks only what reads as a question; anything else stays a search.
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    androidx.compose.runtime.LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Screen(c.toneTxn, "Ask or search", root = false, onBack = onBack) {
        item(key = "field") { SearchField(text, { text = it }, placeholder = "Ask a question or search", description = "Ask or search", focus = focus,
            onSearch = { if (app.passbook.ask.AskEntry.looksLikeQuestion(text, app.passbook.data.MoneyTime.today())) open(askRoute(text)) }) }
        if (text.isBlank()) { item(key = "hint") { T("Ask about your money in your own words, or search payees, amounts, categories, your titles, notes and tags, bills, documents and pages like Backup or Tax.", PbType.caption, c.inkMuted) }; return@Screen }
        if (app.passbook.ask.AskEntry.offerAsk(text)) item(key = "ask") { AskThisRow(text) { open(askRoute(text)) } }
        // Pages of the app by name, so "backup" finds Backup without knowing it sits under Settings.
        val pages = Places.search(text)
        if (pages.isNotEmpty()) {
            section("Pages")
            item(key = "pages") { Card(padded = false) { pages.forEachIndexed { i, (p, route) -> if (i > 0) Rule()
                ValueRow(p.title, null, onClick = { open(route) }, leading = { LineIcon(p.glyph, c.ink, androidx.compose.ui.unit.Dp(22f), androidx.compose.ui.Modifier.unspoken()) }, trailing = { LineIcon(Glyph.Chevron, c.inkFaint, androidx.compose.ui.unit.Dp(18f), androidx.compose.ui.Modifier.unspoken()) }) } } }
        }
        if (found == null) return@Screen
        if (found.empty && pages.isEmpty()) { item(key = "none") { EmptyState(Glyph.Search, "Nothing found", "No payee, transaction, bill or document matches every word.", PbData.hues(c)[0]) }; return@Screen }
        if (found.tags.isNotEmpty()) {
            section("Tags")
            item(key = "tags") { Card(padded = false) { found.tags.forEachIndexed { i, g -> if (i > 0) Rule()
                ValueRow(g.name, if (g.rows.size == 1) "1 transaction" else "${g.rows.size} transactions", onClick = { open("tag/" + android.net.Uri.encode(g.name)) }, leading = { IconTile(Glyph.List, PbData.hueFor(g.name, c)) },
                    trailing = { Amount(g.spentMinor, PbType.rowAmount, showPaise = false) }) } } }
        }
        if (found.payees.isNotEmpty()) {
            section("Payees")
            item(key = "payees") { Card(padded = false) { found.payees.forEachIndexed { i, g -> if (i > 0) Rule()
                ValueRow(brandAlias(g.name) ?: g.name, Payees.caption(g), onClick = { open("txn/${g.rows.first().id}") },
                    leading = { Logo(Brands.merchant(g.name), fallback = g.name) }, trailing = { g.categoryName?.let { Chip(it) } }) } } }
        }
        if (found.bills.isNotEmpty()) {
            section("Bills")
            item(key = "bills") { Card(padded = false) { found.bills.forEachIndexed { i, b -> if (i > 0) Rule(); ValueRow(b.name, Money.plain(b.expectedAmountMinor) + " · " + b.cadence, onClick = { open("bill/${b.id}") }, trailing = { LineIcon(Glyph.Chevron, c.inkFaint) }) } } }
        }
        if (found.documents.isNotEmpty()) {
            section("Documents")
            item(key = "docs") { Card(padded = false) { found.documents.forEachIndexed { i, d -> if (i > 0) Rule(); ValueRow(d.title, d.kind, onClick = { open("documents") }, leading = { IconTile(Glyph.Doc, PbData.hues(c)[1]) }) } } }
        }
        if (found.txns.isNotEmpty()) {
            section(if (found.txns.size == 30) "Transactions, newest 30" else "Transactions")
            item(key = "txns") { Card(padded = false) { found.txns.forEachIndexed { i, t -> if (i > 0) Rule(); TxnLine(t) { open("txn/${t.id}") } } } }
        }
    }
}
