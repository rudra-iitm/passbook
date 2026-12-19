package app.passbook.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.passbook.data.Categories
import app.passbook.data.Category
import app.passbook.data.CategoryActions
import app.passbook.data.CategoryBook
import app.passbook.data.HomeDao
import app.passbook.data.PassbookDao
import app.passbook.data.Seed
import app.passbook.data.rolledUp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the Categories row on Profile says: "20 built in · 3 of your own". Pure. */
object CategoriesSummary {
    fun of(book: CategoryBook): String = "${Seed.categories.size} built in" + if (book.own.isEmpty()) "" else " · ${book.own.size} of your own"

    /**
     * A category row's second line: whose it is, then how many payments the amount beside it is made of. The count says "this
     * month" because the amount is this month's, and both come from the one [Categories.Figure]. Built-in is what most rows are,
     * so it goes unsaid (it was "Built in" twenty times down the page); only the owner's own are marked. Empty when a built-in
     * category has nothing this month: the row is then its name alone.
     */
    fun row(builtIn: Boolean, sub: Boolean, figure: Categories.Figure?): String = listOfNotNull(
        if (builtIn) null else if (sub) "Subcategory" else "Yours",
        figure?.takeIf { it.count > 0 }?.let { "${it.count} payment${if (it.count == 1) "" else "s"} this month" },
    ).joinToString(" · ")

    /** The line under the list that says what the figures are. */
    const val NOTE = "Amounts and payment counts are this month's spending. A category's take in its subcategories'. Built-in categories keep their names; you can change their mark and colour."
}

/**
 * Every category: the built-in ones and the owner's, each with its mark on its colour and this month's spending, its subcategories
 * indented beneath. A tap opens it to rename (the owner's only), change its mark and colour, add a subcategory or delete it. Deleting
 * says exactly where its payments go, and asks first.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CategoriesScreen(dao: PassbookDao, homeDao: HomeDao, onBack: () -> Unit, openCategory: (Long) -> Unit = {}) {
    val c = LocalPb.current
    val context = LocalContext.current
    val db = remember(context) { (context.applicationContext as app.passbook.PassbookApp).db }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { CategoryActions.ensure(context, db) } }
    val book by Categories.book.collectAsStateWithLifecycle()
    val month = remember { listOf(Dates.monthKey(Dates.currentMonth())) }
    val lines by remember(homeDao) { homeDao.rolledUp(month) }.collectAsStateWithLifecycle(emptyList())
    val rows by remember(dao) { dao.allTxns() }.collectAsStateWithLifecycle(emptyList())
    // Counts of every payment ever filed, for the delete dialog only: deleting moves them all, not this month's alone.
    val used = remember(rows) { rows.groupingBy { it.categoryId }.eachCount() }
    var editing by remember { mutableStateOf<Long?>(null) }
    var adding by remember { mutableStateOf<Pair<Boolean, Long?>?>(null) }   // (top-level?, parent)

    // A row's count and amount both come from this month's roll-up, so they are of the same payments. Only spending is rolled up.
    fun figure(id: Long, kind: String): Categories.Figure? = if (kind == "expense") Categories.figure(lines, book, id) else null

    Screen(c.toneHome, "Categories", root = false, onBack = onBack) {
        item(key = "intro") {
            Column(verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                T("Make categories of your own, or subcategories inside any category, such as Office travel inside Transport. A subcategory is counted in its category everywhere and can be opened on its own. Only you file payments under the ones you make.", PbType.body, c.inkMuted)
                // On two lines at large text rather than cut short.
                FlowRow(Modifier.offset((-12).dp), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                    QuietButton("New category", { adding = true to null })
                    QuietButton("New subcategory", { adding = false to null })
                }
            }
        }
        if (book.orphans.isNotEmpty()) item(key = "orphans") {
            Banner("${book.orphans.joinToString { it.name }}:", "the category ${if (book.orphans.size == 1) "it was" else "they were"} inside is gone, so ${if (book.orphans.size == 1) "it is" else "they are"} shown as a category of its own.", PillTone.Neutral)
        }
        val tops = book.topLevel()
        for ((title, kind) in listOf("Money out" to "expense", "Money in" to "income", "Moved, not spent" to "transfer")) {
            val list = tops.filter { it.kind == kind }
            if (list.isEmpty()) continue
            section(title)
            item(key = "cats-$kind") {
                Card(padded = false) {
                    list.forEachIndexed { i, cat ->
                        if (i > 0) Rule()
                        CategoryLine(cat.id, cat.name, figure(cat.id, kind), indent = false, builtIn = !book.isOwn(cat.id)) { editing = cat.id }
                        book.children(cat.id).forEach { s ->
                            CategoryLine(s.id, s.name, figure(s.id, kind), indent = true, builtIn = false) { editing = s.id }
                        }
                    }
                }
            }
        }
        item(key = "note") { T(CategoriesSummary.NOTE, PbType.caption, c.inkMuted) }
    }

    editing?.let { id -> if (book.category(id) == null) editing = null else EditCategorySheet(id, book, used, onDone = { editing = null }, onAddSub = { editing = null; adding = false to id }, onOpen = { editing = null; openCategory(id) }) }
    adding?.let { (top, parent) ->
        NewCategorySheet(parents = book.topLevel().filter { book.canHoldChildren(it.id) && it.kind != "transfer" }, initialParent = parent, topLevel = top, onDone = { adding = null })
    }
}

@Composable
private fun CategoryLine(id: Long, name: String, figure: Categories.Figure?, indent: Boolean, builtIn: Boolean, onClick: () -> Unit) {
    val c = LocalPb.current
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClickLabel = "Change", onClick = onClick)
        .padding(start = if (indent) PbSpace.s4 + PbSpace.s6 else PbSpace.s4, end = PbSpace.s4, top = PbSpace.s2, bottom = PbSpace.s2),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
        CategoryMark(id, name, if (indent) 28.dp else 36.dp)
        Column(Modifier.weight(1f)) {
            T(name, if (indent) PbType.body else PbType.bodyStrong, maxLines = 2)
            CategoriesSummary.row(builtIn, indent, figure).takeIf { it.isNotEmpty() }?.let { T(it, PbType.caption, c.inkMuted, maxLines = 2) }
        }
        if (figure != null && figure.totalMinor > 0) Amount(figure.totalMinor, PbType.rowAmount, showPaise = false)
    }
}

/** One category opened: its name (the owner's only), its mark and colour, a subcategory, and deleting it. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun EditCategorySheet(id: Long, book: CategoryBook, used: Map<Long?, Int>, onDone: () -> Unit, onAddSub: () -> Unit, onOpen: () -> Unit) {
    val c = LocalPb.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val db = remember(context) { (context.applicationContext as app.passbook.PassbookApp).db }
    val own = book.own(id)
    val look = if (own != null) CategoryBook.Look(own.glyph, own.hue) else book.looks[id] ?: CategoryBook.Look()
    var name by remember(id) { mutableStateOf(book.name(id).orEmpty()) }
    var glyph by remember(id) { mutableStateOf(look.glyph?.let { g -> runCatching { Glyph.valueOf(g) }.getOrNull() }) }
    var hue by remember(id) { mutableStateOf(look.hue) }
    var problem by remember(id) { mutableStateOf<String?>(null) }
    var deleting by remember(id) { mutableStateOf(false) }
    val renamed = own != null && name.trim() != own.name
    val check = remember(book, name) { if (!renamed) null else (book.rename(id, name) as? CategoryBook.Edit.Refused)?.reason }
    // The default mark: a subcategory's parent's, else the one the built-in name has.
    val fallback = CategoryLook.glyph(book.rootName(id, book.name(id)))
    PbSheet(onDismissRequest = onDone, containerColor = c.surface, contentColor = c.ink,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.imePadding().padding(horizontal = PbSpace.s5).padding(bottom = PbSpace.s6).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            Heading(book.label(id).orEmpty())
            T(when { own == null -> "A built-in category: its name stays, so the app's own rules keep finding it. Its mark and colour are yours to choose."
                book.parentOf(id) != null -> "A subcategory of ${book.name(book.parentOf(id))}: counted inside it everywhere."
                else -> "One of your own categories, ${if (book.kindOf(id) == "income") "money in" else "money out"}." }, PbType.caption, c.inkMuted)
            if (own != null) {
                EntryField(name, { name = it.take(CategoryBook.MAX_NAME); problem = null }, "Name")
                (problem ?: check)?.let { T(it, PbType.caption, c.stale) }
            }
            LookChooser(glyph, hue, { glyph = it }, { hue = it }, fallbackGlyph = fallback, fallbackName = book.name(id).orEmpty())
            PrimaryButton("Save", {
                scope.launch {
                    withContext(Dispatchers.IO) {
                        if (renamed) (CategoryActions.rename(context, db, id, name) as? CategoryBook.Edit.Refused)?.let { problem = it.reason; return@withContext }
                        CategoryActions.restyle(context, db, id, glyph?.name, hue)
                    }
                    if (problem == null) onDone()
                }
            }, enabled = check == null && name.isNotBlank())
            FlowRow(Modifier.offset((-12).dp), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                if (book.canHoldChildren(id)) QuietButton("Add a subcategory", onAddSub)
                if (book.kindOf(id) == "expense") QuietButton("This month's payments", onOpen)
            }
            if (own != null) QuietButton("Delete ${own.name}", { deleting = true }, Modifier.offset((-12).dp), danger = true)
        }
    }
    if (deleting && own != null) DeleteCategoryDialog(id, book, used, onCancel = { deleting = false }, onDeleted = { deleting = false; onDone() })
}

/**
 * Deleting one of the owner's categories, said plainly before it is done. A subcategory's payments go back to its parent. A top-level
 * one asks where its payments go; its subcategories go with them, or are merged in, as the dialog says for the destination chosen.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DeleteCategoryDialog(id: Long, book: CategoryBook, used: Map<Long?, Int>, onCancel: () -> Unit, onDeleted: () -> Unit) {
    val c = LocalPb.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val db = remember(context) { (context.applicationContext as app.passbook.PassbookApp).db }
    val name = book.name(id).orEmpty()
    val parent = book.parentOf(id)
    val subs = book.children(id)
    val kind = book.kindOf(id)
    // Where a top-level category's payments may go: any other category of the same kind, its own subcategories excepted.
    val destinations: List<Category> = remember(book, id) {
        book.topLevel().filter { it.id != id && it.kind == kind && (kind != "income" || it.id != Seed.REFUND) }.flatMap { t -> listOf(t) + book.children(t.id).map { s -> Category(s.id, "${t.name} › ${s.name}", kind!!) } }
    }
    var to by remember(id) { mutableStateOf<Long?>(parent) }
    var working by remember(id) { mutableStateOf(false) }
    val n = (listOf(id) + subs.map { it.id }).sumOf { used[it] ?: 0 }
    val payments = "${if (n == 0) "No" else n} payment${if (n == 1) "" else "s"}"
    val plan = to?.let { book.removal(id, it) }
    val what = when {
        parent != null -> "$payments filed under $name ${if (n == 1) "goes" else "go"} back to ${book.name(parent)}, and your rules and choices that named it now name ${book.name(parent)}. Totals do not change."
        to == null -> "Choose where its $n payment${if (n == 1) "" else "s"} and your rules for it go."
        else -> buildString {
            append("$payments filed under $name ${if (n == 1) "moves" else "move"} to ${book.label(to)}, and your rules, choices and routines that named it now name ${book.label(to)}.")
            if (subs.isNotEmpty()) {
                val kept = subs.filter { plan?.book?.own(it.id) != null }; val merged = subs - kept.toSet()
                if (kept.isNotEmpty()) append(" ${kept.joinToString { it.name }} ${if (kept.size == 1) "becomes a subcategory" else "become subcategories"} of ${book.name(to)}.")
                val names = merged.joinToString { it.name }; val verb = if (merged.size == 1) "is" else "are"
                if (merged.isNotEmpty()) append(if (book.parentOf(to) != null) " $names $verb merged into ${book.label(to)} too, since a subcategory cannot hold subcategories." else " $names $verb merged into ${book.name(to)}'s subcategory of the same name.")
            }
            append(" A limit set on $name goes.")
        }
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { if (!working) onCancel() }, containerColor = c.surface, titleContentColor = c.ink, textContentColor = c.inkMuted,
        title = { androidx.compose.material3.Text("Delete $name?", style = PbType.heading) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
                if (parent == null) androidx.compose.material3.Text("Move its payments to", style = PbType.bodyStrong)
                if (parent == null) FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                    destinations.forEach { d -> ChoiceChip(d.name, d.id == to, { to = d.id }) }
                }
                androidx.compose.material3.Text(what + " This cannot be undone.", style = PbType.body)
            }
        },
        confirmButton = {
            QuietButton(if (working) "Deleting…" else "Delete", enabled = !working && (parent != null || plan != null), danger = true, onClick = {
                working = true
                scope.launch {
                    withContext(Dispatchers.IO) { CategoryActions.delete(context, db, id, to) }
                    onDeleted()
                }
            })
        },
        dismissButton = { QuietButton("Keep it", { onCancel() }, enabled = !working) },
    )
}
