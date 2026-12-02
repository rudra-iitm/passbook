package app.passbook.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.passbook.data.Categories
import app.passbook.data.Category
import app.passbook.data.CategoryActions
import app.passbook.data.CategoryBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A category's colour on a chart or a mark: the one the owner chose, else [fallback] (a built-in category keeps the colour it always had). */
object CategoryColour {
    fun of(c: PbColors, book: CategoryBook, id: Long?, fallback: Color): Color =
        book.look(id).hue?.let { i -> PbData.hues(c).let { it[Math.floorMod(i, it.size)] } } ?: fallback

    /** A category's colour where there is no rank to fall back on (a mark, a row by purpose): its name's hue, as everywhere. */
    fun named(c: PbColors, book: CategoryBook, id: Long?, name: String?): Color = if (name == null) c.inkFaint else of(c, book, id, PbData.hueFor(name, c))

    /** A category's mark: the owner's choice, else a subcategory's parent's, else the built-in mark its (parent's) name has. */
    fun glyph(book: CategoryBook, id: Long?, name: String?): Glyph =
        book.look(id).glyph?.let { g -> runCatching { Glyph.valueOf(g) }.getOrNull() } ?: CategoryLook.glyph(book.name(book.rootOf(id)) ?: name)

    /** The marks offered for a category: the tag marks, the app's own glyphs that read as a purpose. */
    val glyphs: List<Glyph> get() = TagStore.Style.glyphs
}

/** A category's mark on its colour, in a circle. */
@Composable
fun CategoryMark(id: Long?, name: String?, size: Dp = 32.dp) {
    val c = LocalPb.current
    val book by Categories.book.collectAsStateWithLifecycle()
    val hue = CategoryColour.named(c, book, id, book.name(id) ?: name)
    Box(Modifier.size(size).clip(CircleShape).background(hue.copy(alpha = 0.22f)), contentAlignment = Alignment.Center) { LineIcon(CategoryColour.glyph(book, id, name), hue, size * 0.56f) }
}

/**
 * The one category picker, used wherever a payment, a payee, a routine or a typed-in entry is filed: the top-level categories that
 * [allow] lets through, each with its subcategories indented under it, and "New subcategory" to make one and pick it at once.
 * [usage] puts the most used first (a category counts its subcategories' use); without it the built-in order stands.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CategoryPicker(picked: Long?, onPick: (Long) -> Unit, allow: (Category) -> Boolean, modifier: Modifier = Modifier, usage: Map<Long, Int> = emptyMap(), canAdd: Boolean = true) {
    val c = LocalPb.current
    val context = LocalContext.current
    val book by Categories.book.collectAsStateWithLifecycle()
    androidx.compose.runtime.LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Categories.load(context) } }
    var adding by remember { mutableStateOf(false) }
    val tops = remember(book, usage) {
        book.topLevel().filter(allow).sortedByDescending { t -> (usage[t.id] ?: 0) + book.children(t.id).sumOf { usage[it.id] ?: 0 } }
    }
    Column(modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
        // Runs of categories with no subcategories flow together; one with subcategories stands on its own line, its children beneath.
        val runs = ArrayList<List<Category>>()
        for (t in tops) if (book.hasChildren(t.id) || runs.lastOrNull()?.let { r -> book.hasChildren(r.first().id) } != false) runs += listOf(t) else runs[runs.size - 1] = runs.last() + t
        runs.forEach { run ->
            val parent = run.first()
            if (book.hasChildren(parent.id)) {
                ChoiceChip(parent.name, parent.id == picked, { onPick(parent.id) })
                FlowRow(Modifier.padding(start = PbSpace.s5), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                    book.children(parent.id).forEach { s -> ChoiceChip(s.name, s.id == picked, { onPick(s.id) }, Modifier.semantics { contentDescription = "${parent.name}, ${s.name}" }) }
                }
            } else FlowRow(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                run.forEach { t -> ChoiceChip(t.name, t.id == picked, { onPick(t.id) }) }
            }
        }
        if (canAdd) PromptChip("+ New subcategory", onClick = { adding = true })
    }
    if (adding) NewCategorySheet(
        parents = tops.filter { book.canHoldChildren(it.id) }, initialParent = book.rootOf(picked)?.takeIf { p -> tops.any { it.id == p } && book.canHoldChildren(p) },
        onDone = { id -> adding = false; if (id != null) onPick(id) },
    )
}

/**
 * Makes a category: a subcategory under one of [parents], or (with [topLevel]) a category of its own, money out or money in. Calls
 * [onDone] with the new id, or null when let go. The name is checked as it is typed, and a refusal says why.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun NewCategorySheet(parents: List<Category>, initialParent: Long?, onDone: (Long?) -> Unit, topLevel: Boolean = false) {
    val c = LocalPb.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val book by Categories.book.collectAsStateWithLifecycle()
    var name by remember { mutableStateOf("") }
    var parent by remember { mutableStateOf(if (topLevel) null else initialParent ?: parents.firstOrNull()?.id) }
    var kind by remember { mutableStateOf("expense") }
    var glyph by remember { mutableStateOf<Glyph?>(null) }
    var hue by remember { mutableStateOf<Int?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    val check = remember(book, name, parent, kind) { if (name.isBlank()) null else (book.add(name, parent, kind) as? CategoryBook.Edit.Refused)?.reason }
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = { onDone(null) }, containerColor = c.surface, contentColor = c.ink,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.imePadding().padding(horizontal = PbSpace.s5).padding(bottom = PbSpace.s6).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            T(if (topLevel) "New category" else "New subcategory", PbType.section)
            T(if (topLevel) "A category of your own. Only you file payments under it; the app never does." else "Counted inside its parent everywhere, and shown on its own one tap in. Only you file payments under it.", PbType.caption, c.inkMuted)
            EntryField(name, { name = it.take(CategoryBook.MAX_NAME); problem = null }, if (topLevel) "Name, such as Home office" else "Name, such as Office travel")
            (problem ?: check)?.let { T(it, PbType.caption, c.stale) }
            if (topLevel) {
                T("Money", PbType.bodyStrong)
                Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                    ChoiceChip("Money out", kind == "expense", { kind = "expense" }); ChoiceChip("Money in", kind == "income", { kind = "income" })
                }
            } else {
                T("Under", PbType.bodyStrong)
                FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                    parents.forEach { p -> ChoiceChip(p.name, p.id == parent, { parent = p.id }) }
                }
            }
            LookChooser(glyph, hue, { glyph = it }, { hue = it }, fallbackGlyph = CategoryColour.glyph(book, parent, null), fallbackName = if (name.isBlank()) "New" else name)
            PrimaryButton("Add", {
                scope.launch {
                    val e = withContext(Dispatchers.IO) { CategoryActions.add(context, (context.applicationContext as app.passbook.PassbookApp).db, name, parent, kind, glyph?.name, hue) }
                    when (e) { is CategoryBook.Edit.Done -> onDone(e.id); is CategoryBook.Edit.Refused -> problem = e.reason }
                }
            }, enabled = name.isNotBlank() && check == null && (topLevel || parent != null))
        }
    }
}

/** A category's mark and colour: the app's own glyphs and the chart hues. Null for either keeps the default ([fallbackGlyph], the name's hue). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LookChooser(glyph: Glyph?, hue: Int?, onGlyph: (Glyph?) -> Unit, onHue: (Int?) -> Unit, fallbackGlyph: Glyph, fallbackName: String) {
    val c = LocalPb.current
    val hues = PbData.hues(c)
    val shown = hue?.let { hues[Math.floorMod(it, hues.size)] } ?: PbData.hueFor(fallbackName, c)
    T("Mark", PbType.bodyStrong)
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
        (listOf(fallbackGlyph) + CategoryColour.glyphs.filter { it != fallbackGlyph }).forEach { g ->
            val on = (glyph ?: fallbackGlyph) == g
            Box(Modifier.size(48.dp).clip(CircleShape).background(if (on) shown.copy(alpha = 0.28f) else c.surfaceRaised)
                .clickable(role = Role.RadioButton, onClick = { onGlyph(if (g == fallbackGlyph) null else g) }).semantics { selected = on; contentDescription = g.name }, contentAlignment = Alignment.Center) {
                LineIcon(g, if (on) shown else c.inkMuted, 24.dp)
            }
        }
    }
    T("Colour", PbType.bodyStrong)
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2), itemVerticalAlignment = Alignment.CenterVertically) {
        ChoiceChip("Default", hue == null, { onHue(null) })
        hues.forEachIndexed { i, h ->
            val on = hue == i
            Box(Modifier.size(44.dp).clip(CircleShape).background(if (on) c.ink else Color.Transparent).padding(4.dp).clip(CircleShape).background(h)
                .clickable(role = Role.RadioButton, onClick = { onHue(i) }).semantics { selected = on; contentDescription = "Colour ${i + 1}" })
        }
    }
}
