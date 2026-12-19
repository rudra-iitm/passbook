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

/**
 * What a screen reader says for each mark and colour in the chooser. A mark's name in the code ("CardIcon", "Doc") and a colour's
 * place in a list ("Colour 3") tell a listener nothing, so each is named for what it shows. Pure.
 */
object LookWords {
    /** Every glyph is named, not only the ones offered: a built-in category's own mark is first in the chooser and may be any of them. */
    fun glyph(g: Glyph): String = when (g) {
        Glyph.Plus -> "Plus"; Glyph.Home -> "House"; Glyph.List -> "List"; Glyph.Chart -> "Chart"; Glyph.Mail -> "Envelope"
        Glyph.Chevron -> "Arrow"; Glyph.Back -> "Back arrow"; Glyph.Info -> "Information"; Glyph.Search -> "Magnifying glass"
        Glyph.Filter -> "Filter"; Glyph.Hourglass -> "Hourglass"; Glyph.Close -> "Cross"; Glyph.Copy -> "Two pages"; Glyph.Clock -> "Clock"
        Glyph.Person -> "Person"; Glyph.Gear -> "Gear"; Glyph.Bank -> "Bank"; Glyph.CardIcon -> "Card"; Glyph.Doc -> "Document"
        Glyph.Bell -> "Bell"; Glyph.Scan -> "Scanner"; Glyph.Check -> "Tick"; Glyph.Alert -> "Warning sign"; Glyph.Lock -> "Lock"
        Glyph.Target -> "Target"; Glyph.Receipt -> "Receipt"; Glyph.Calendar -> "Calendar"; Glyph.History -> "Clock with an arrow"
        Glyph.Tag -> "Tag"; Glyph.Wallet -> "Wallet"; Glyph.Archive -> "Box"; Glyph.Trash -> "Bin"; Glyph.Image -> "Picture"
        Glyph.Store -> "Shop"; Glyph.Contrast -> "Half circle"; Glyph.Share -> "Share arrow"; Glyph.Ask -> "Speech bubble"; Glyph.Refresh -> "Circular arrow"
        Glyph.Grid -> "Four squares"; Glyph.Cart -> "Trolley"; Glyph.Bag -> "Shopping bag"; Glyph.Food -> "Fork and knife"; Glyph.Car -> "Car"
        Glyph.Plane -> "Plane"; Glyph.Heart -> "Heart"; Glyph.Film -> "Clapperboard"; Glyph.Bolt -> "Lightning bolt"; Glyph.Gift -> "Gift"
        Glyph.Book -> "Book"; Glyph.Refund -> "Arrow coming back"; Glyph.Cash -> "Banknote"; Glyph.Fee -> "Percent sign"
    }

    /** A mark in the chooser. The first one offered is the category's own, and choosing it puts the mark back to that. */
    fun mark(g: Glyph, usual: Boolean): String = glyph(g) + if (usual) ", the usual mark" else ""

    // In the order of the chart hues (PbData.hues): the same place is the same colour family on the light and the dark theme.
    private val names = listOf("Indigo", "Amber", "Pink", "Teal", "Purple", "Green", "Orange", "Blue")

    /** The colour at place [i] among the chart hues. One past the names known still gets a number, never nothing. */
    fun hue(i: Int): String = names.getOrNull(i) ?: "Colour ${i + 1}"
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
 * The picker's rows, top to bottom. The categories with no subcategories come first and flow together as one block; each category
 * with subcategories then stands on its own line, its children beneath it. Both keep the order they were given in. Laid out
 * strictly in that order instead, a category with no subcategories that fell between two with some sat alone on a row. Pure.
 */
object PickerRows {
    /** Each row is the one block of childless categories, or a single category that has subcategories. */
    fun of(tops: List<Category>, hasChildren: (Long) -> Boolean): List<List<Category>> {
        val (parents, alone) = tops.partition { hasChildren(it.id) }
        return listOfNotNull(alone.takeIf { it.isNotEmpty() }) + parents.map { listOf(it) }
    }
}

/**
 * The one category picker, used wherever a payment, a payee, a routine or a typed-in entry is filed: the top-level categories that
 * [allow] lets through, laid out as [PickerRows] says, and "New subcategory" to make one and pick it at once.
 * [usage] puts the most used first within each block (a category counts its subcategories' use); without it the built-in order stands.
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
    // Each category with its own mark in its own colour, as on the Categories page and the rows it files: eighteen names in plain
    // text were read one by one; a mark is found at a glance.
    val mark: @Composable (Category) -> Unit = { cat -> LineIcon(CategoryColour.glyph(book, cat.id, cat.name), CategoryColour.named(c, book, cat.id, cat.name), 18.dp) }
    Column(modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
        PickerRows.of(tops) { book.hasChildren(it) }.forEach { run ->
            val parent = run.first()
            if (book.hasChildren(parent.id)) {
                ChoiceChip(parent.name, parent.id == picked, { onPick(parent.id) }, leading = { mark(parent) })
                FlowRow(Modifier.padding(start = PbSpace.s5), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                    book.children(parent.id).forEach { s -> ChoiceChip(s.name, s.id == picked, { onPick(s.id) }, Modifier.semantics { contentDescription = "${parent.name}, ${s.name}" }) }
                }
            } else FlowRow(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                run.forEach { t -> ChoiceChip(t.name, t.id == picked, { onPick(t.id) }, leading = { mark(t) }) }
            }
        }
        if (canAdd) PromptChip("New subcategory", onClick = { adding = true })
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
    PbSheet(onDismissRequest = { onDone(null) }, containerColor = c.surface, contentColor = c.ink,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.imePadding().padding(horizontal = PbSpace.s5).padding(bottom = PbSpace.s6).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            Heading(if (topLevel) "New category" else "New subcategory")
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
                .clickable(role = Role.RadioButton, onClick = { onGlyph(if (g == fallbackGlyph) null else g) }).semantics { selected = on; contentDescription = LookWords.mark(g, usual = g == fallbackGlyph) }, contentAlignment = Alignment.Center) {
                LineIcon(g, if (on) shown else c.inkMuted, 24.dp)
            }
        }
    }
    T("Colour", PbType.bodyStrong)
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2), itemVerticalAlignment = Alignment.CenterVertically) {
        ChoiceChip("Default", hue == null, { onHue(null) })
        hues.forEachIndexed { i, h ->
            val on = hue == i
            // 48dp across, so it is as easy to hit as the marks above it.
            Box(Modifier.size(48.dp).clip(CircleShape).background(if (on) c.ink else Color.Transparent).padding(4.dp).clip(CircleShape).background(h)
                .clickable(role = Role.RadioButton, onClick = { onHue(i) }).semantics { selected = on; contentDescription = LookWords.hue(i) })
        }
    }
}
