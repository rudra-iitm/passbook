package app.passbook.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.passbook.data.PassbookDao
import app.passbook.data.TxnRow

/** Groups of transactions the owner has made by tagging them: a trip, a wedding, a claim. Apart from the screens, so it is tested. */
object Tags {
    /** [spentMinor] and [receivedMinor] are both positive. [from] and [to] are the first and last payment's time, or null when none is left. */
    class Group(val name: String, val rows: List<TxnRow>) {
        // A refund of a payment is taken off what was spent under its category, never below nothing, and is not money received.
        val spentMinor: Long get() = byCategory.sumOf { it.second }
        val receivedMinor: Long get() = rows.filter { it.amountMinor > 0 && !app.passbook.data.Spending.nets(it) }.sumOf { it.amountMinor }
        val from: Long? get() = rows.minOfOrNull { it.postedAt }
        val to: Long? get() = rows.maxOfOrNull { it.postedAt }
        /** What was spent under each category, the largest first. */
        val byCategory: List<Pair<String, Long>> get() = app.passbook.data.Spending.net(rows.filter { it.amountMinor < 0 || app.passbook.data.Spending.nets(it) }.map { Triple(null, it.categoryName ?: "Not categorised", -it.amountMinor) }).toList().sortedByDescending { it.second }
    }

    /** Every tag in use with its transactions, newest first within a tag; the tag used most recently comes first. Bookmarks lead. */
    fun groups(rows: List<TxnRow>, extras: Map<Long, TxnExtras.Extra>): List<Group> {
        val byId = rows.associateBy { it.id }
        val names = LinkedHashMap<String, String>()   // lower case to the spelling first seen
        extras.values.forEach { x -> x.tags.forEach { names.putIfAbsent(it.lowercase(), it) } }
        return names.map { (key, name) -> Group(name, extras.filter { (_, x) -> x.tags.any { it.lowercase() == key } }.keys.mapNotNull(byId::get).sortedByDescending { it.postedAt }) }
            .sortedWith(compareByDescending<Group> { it.name == TxnExtras.BOOKMARK }.thenByDescending { it.to ?: 0L })
    }

    fun group(name: String, rows: List<TxnRow>, extras: Map<Long, TxnExtras.Extra>): Group = groups(rows, extras).firstOrNull { it.name.equals(name, true) } ?: Group(name, emptyList())

    /** Tag names to offer on a transaction: those already in use, the most recently used first, without the bookmark. */
    fun suggestions(rows: List<TxnRow>, extras: Map<Long, TxnExtras.Extra>): List<String> = groups(rows, extras).map { it.name }.filter { it != TxnExtras.BOOKMARK }
}

/** Every tag with how many transactions it holds and what they come to. */
@Composable
fun TagsScreen(dao: PassbookDao, onBack: () -> Unit, open: (String) -> Unit) {
    val c = LocalPb.current
    val rows by remember(dao) { dao.allTxns() }.collectAsStateWithLifecycle(null as List<TxnRow>?)
    val extras by TxnExtras.all.collectAsStateWithLifecycle()
    Screen(c.toneTxn, "Tags", root = false, onBack = onBack) {
        val all = rows
        if (all == null) { pageSkeleton(); return@Screen }
        val groups = Tags.groups(all, extras)
        if (groups.isEmpty()) { item(key = "none") { EmptyState(Glyph.List, "No tags yet", "Open a transaction and add a tag such as \"Goa trip\". Everything with that tag is then one tap away, with its total.", PbData.hues(c)[0]) }; return@Screen }
        item(key = "list") {
            Card(padded = false) {
                groups.forEachIndexed { i, g ->
                    if (i > 0) Rule()
                    ValueRow(g.name, (if (g.rows.size == 1) "1 transaction" else "${g.rows.size} transactions") + (g.from?.let { " · " + Dates.dayMonth(it) + if (Dates.dayMonth(g.to!!) != Dates.dayMonth(it)) " to " + Dates.dayMonth(g.to!!) else "" } ?: ""),
                        onClick = { open("tag/" + android.net.Uri.encode(g.name)) }, leading = { IconTile(if (g.name == TxnExtras.BOOKMARK) Glyph.Info else Glyph.List, PbData.hueFor(g.name, c)) },
                        trailing = { Amount(g.spentMinor, PbType.rowAmount, showPaise = false); LineIcon(Glyph.Chevron, c.inkFaint) })
                }
            }
        }
        item(key = "note") { T("A transaction can carry several tags. Tags stay with a transaction when the ledger is rebuilt and are part of every backup.", PbType.caption, c.inkMuted) }
    }
}

/** Everything under one tag: what it came to, what it went on, and each transaction. Transactions can be added and taken out here. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TagScreen(dao: PassbookDao, name: String, onBack: () -> Unit, openTxn: (Long) -> Unit) {
    val c = LocalPb.current
    val context = LocalContext.current
    val rows by remember(dao) { dao.allTxns() }.collectAsStateWithLifecycle(null as List<TxnRow>?)
    val extras by TxnExtras.all.collectAsStateWithLifecycle()
    var shown by remember { mutableStateOf(name) }             // follows a rename
    var adding by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    val group = remember(rows, extras, shown) { Tags.group(shown, rows.orEmpty(), extras) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) runCatching { context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(TxnCsv.of(group.rows, extras).toByteArray()) } }
    }

    Screen(c.toneTxn, shown, root = false, onBack = onBack, trailing = { QuietButton("Add", { adding = true }) }) {
        if (rows == null) { pageSkeleton(); return@Screen }
        item(key = "hero") {
            PageHero(if (group.rows.isEmpty()) "Nothing tagged yet" else "Spent, ${group.rows.size} transaction${if (group.rows.size == 1) "" else "s"}", below = {
                group.from?.let { T(Dates.dayMonth(it) + if (Dates.dayMonth(group.to!!) != Dates.dayMonth(it)) " to " + Dates.dayMonth(group.to!!) else "", PbType.body, c.inkMuted) }
                if (group.receivedMinor > 0) T("${Money.plain(group.receivedMinor)} came back or was received; net ${Money.plain(group.spentMinor - group.receivedMinor)}.", PbType.caption, c.inkMuted)
            }) { Amount(group.spentMinor, PbType.amountDisplay, showPaise = false) }
        }
        if (group.rows.isEmpty()) { item(key = "none") { Card { T("Tap Add to pick transactions for this tag, or open any transaction and add the tag there.", PbType.body, c.inkMuted) } }; return@Screen }
        if (group.byCategory.size > 1) {
            section("What it went on")
            item(key = "cats") { Card { group.byCategory.forEach { (cat, total) -> Row { T(cat, PbType.body, c.inkMuted, Modifier.weight(1f)); Amount(total, PbType.figure, showPaise = false) } } } }
        }
        section("Transactions")
        item(key = "rows") { Card(padded = false) { group.rows.forEachIndexed { i, t -> if (i > 0) Rule(); TxnLine(t) { openTxn(t.id) } } } }
        item(key = "actions") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                QuietButton("Save as a spreadsheet", { save.launch("passbook-" + shown.lowercase().replace(Regex("[^a-z0-9]+"), "-") + ".csv") })
                if (shown != TxnExtras.BOOKMARK) QuietButton("Rename or remove", { renaming = true })
            }
        }
    }

    if (adding) {
        var text by remember { mutableStateOf("") }
        val all = rows.orEmpty()
        val q = LedgerQuery(text)
        // Without a search the newest transactions are offered; near the tag's own dates is where the rest of a trip usually is.
        val offered = remember(text, all, extras) { all.filter { q.matches(it, extras[it.id]?.note.orEmpty()) }.take(60) }
        androidx.compose.material3.ModalBottomSheet(onDismissRequest = { adding = false }, containerColor = c.surface, contentColor = c.ink) {
            Column(Modifier.imePadding().padding(horizontal = PbSpace.s5).padding(bottom = PbSpace.s6).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
                T("Add to $shown", PbType.section)
                SearchField(text, { text = it }, Modifier.keepInViewWhileTyping())
                T("Tap a transaction to add it, or again to take it out.", PbType.caption, c.inkMuted)
                Card(padded = false) {
                    offered.forEachIndexed { i, t ->
                        if (i > 0) Rule()
                        val inTag = extras[t.id]?.tags?.any { it.equals(shown, true) } == true
                        ValueRow(t.payee ?: "Unknown payee", Dates.shortDateTime(t.postedAt) + " · " + Money.plain(kotlin.math.abs(t.amountMinor)), onClick = { TxnExtras.toggle(context, t.id, shown) },
                            trailing = { if (inTag) Pill("Added", PillTone.Ok) })
                    }
                }
                PrimaryButton("Done", { adding = false })
            }
        }
    }
    if (renaming) {
        var draft by remember { mutableStateOf(shown) }
        androidx.compose.material3.ModalBottomSheet(onDismissRequest = { renaming = false }, containerColor = c.surface, contentColor = c.ink) {
            SheetForm(actions = {
                PrimaryButton("Rename", { val to = TxnExtras.tag(draft); TxnExtras.rename(context, shown, to); shown = to; renaming = false }, enabled = TxnExtras.tag(draft).isNotEmpty() && !TxnExtras.tag(draft).equals(shown, true))
                QuietButton("Remove this tag from all ${group.rows.size} transactions", { TxnExtras.rename(context, shown, ""); renaming = false; onBack() }, danger = true)
                T("The transactions themselves are not touched.", PbType.caption, c.inkMuted)
            }) {
                T("Tag", PbType.section)
                EntryField(draft, { draft = it.take(24) }, "Name")
            }
        }
    }
}

/** Tags on one transaction: the ones it has, the ones in use elsewhere to add with a tap, and a new one. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TagChips(t: TxnRow, suggestions: List<String>) {
    val c = LocalPb.current
    val context = LocalContext.current
    val extras by TxnExtras.all.collectAsStateWithLifecycle()
    val mine = extras[t.id]?.tags.orEmpty()
    var draft by remember(t.id) { mutableStateOf("") }
    var typing by remember(t.id) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            T("Tags", PbType.bodyStrong, modifier = Modifier.weight(1f))
            val starred = mine.any { it == TxnExtras.BOOKMARK }
            QuietButton(if (starred) "Bookmarked" else "Bookmark", { TxnExtras.toggle(context, t.id, TxnExtras.BOOKMARK) })
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2), itemVerticalAlignment = Alignment.CenterVertically) {
            // All three kinds are the app's own chip, the same height and on the same line. Material's chip reserves extra room
            // around itself for touch, which set a tag lower than the "New tag" outline beside it.
            mine.filter { it != TxnExtras.BOOKMARK }.forEach { tag -> Chip(tag, selected = true, onClick = { TxnExtras.toggle(context, t.id, tag) }) }
            suggestions.filter { s -> mine.none { it.equals(s, true) } }.take(6).forEach { tag -> Chip(tag, selected = false, onClick = { TxnExtras.toggle(context, t.id, tag) }) }
            if (!typing) PromptChip("New tag", onClick = { typing = true })
        }
        if (typing) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
            EntryField(draft, { draft = it.take(24) }, "Tag, such as Goa trip", Modifier.weight(1f))
            QuietButton("Add", { TxnExtras.toggle(context, t.id, draft); draft = ""; typing = false }, enabled = TxnExtras.tag(draft).isNotEmpty())
        }
        if (mine.isEmpty() && suggestions.isEmpty() && !typing) T("Tag a transaction to group it with others: a trip, an event, a claim.", PbType.caption, c.inkMuted)
    }
}
