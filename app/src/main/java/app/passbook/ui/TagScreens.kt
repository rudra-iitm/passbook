package app.passbook.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.passbook.data.MoneyTime
import app.passbook.data.PassbookDao
import app.passbook.data.TagAnalysis
import app.passbook.data.TxnRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Groups of transactions the owner has made by tagging them: a trip, a wedding, a claim. Apart from the screens, so it is tested. */
object Tags {
    /** [spentMinor] and [receivedMinor] are both positive. [from] and [to] are the first and last payment's time, or null when none is left. */
    class Group(val name: String, val rows: List<TxnRow>) {
        // A refund of a payment is taken off what was spent under its category, never below nothing, and is not money received.
        val spentMinor: Long get() = byCategory.sumOf { it.second }
        // Money in as the tag's own page and cash flow count it ([TagAnalysis.isReceived]): never money back with no payment matched,
        // and never money moved between the owner's own accounts.
        val receivedMinor: Long get() = rows.filter(TagAnalysis::isReceived).sumOf { it.amountMinor }
        val from: Long? get() = rows.minOfOrNull { it.postedAt }
        val to: Long? get() = rows.maxOfOrNull { it.postedAt }
        /** What was spent under each category, the largest first. */
        val byCategory: List<Pair<String, Long>> get() = app.passbook.data.Spending.net(rows.filter { it.amountMinor < 0 || app.passbook.data.Spending.nets(it) }.map { Triple(null, app.passbook.data.TagAnalysis.categoryOf(it), -it.amountMinor) }).toList().sortedByDescending { it.second }
    }

    /**
     * The line under a tag's figure: how many payments, what matched refunds took off it, and money back that no payment was matched
     * to. That last is in neither "spent" nor "received", so it is said here or it would be on the page nowhere.
     */
    fun heroCaption(f: TagAnalysis.Figures): String =
        plural(f.payments, "payment") + (if (f.refundsMinor > 0) " · ${Money.plain(f.refundsMinor)} refunded and taken off" else "") +
            (if (f.backMinor > 0) " · ${Money.plain(f.backMinor)} back, not matched to a payment" else "")

    /** Whether the hero shows what came in and the net: when money was received, or came back with no payment matched, since the net counts both. */
    fun showsNet(f: TagAnalysis.Figures): Boolean = f.receivedMinor > 0 || f.backMinor > 0

    /** Under the net: why it is not the figure at the top, naming each thing the net takes off that "spent" does not. */
    fun netNote(f: TagAnalysis.Figures): String = when {
        f.backMinor <= 0 -> "Money in with this tag, such as a reimbursement, is not taken off what was spent."
        f.receivedMinor > 0 -> "Money in with this tag, such as a reimbursement, is not taken off what was spent. The net takes off both it and the money back."
        else -> "Money back with no payment matched to it is not taken off what was spent. The net takes it off."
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

    /**
     * Tag names to offer on a transaction, without the bookmark: the tags used most in the last 60 days first (what is being tagged
     * now), then the rest by how recently each was last used.
     */
    fun suggestions(rows: List<TxnRow>, extras: Map<Long, TxnExtras.Extra>, now: Long = System.currentTimeMillis()): List<String> {
        val recent = now - 60L * 86_400_000L
        return groups(rows, extras).filter { it.name != TxnExtras.BOOKMARK }
            .sortedWith(compareByDescending<Group> { g -> g.rows.count { it.postedAt >= recent } }.thenByDescending { it.to ?: 0L }).map { it.name }
    }

    /** Only the tags, by transaction id, as the analysis takes them. */
    fun byId(extras: Map<Long, TxnExtras.Extra>): Map<Long, List<String>> = extras.mapValues { it.value.tags }.filterValues { it.isNotEmpty() }

    /** The accounts left out of spending, as Home leaves them out. */
    fun outOfSpend(accounts: List<app.passbook.data.Account>): Set<Pair<String, String>> = accounts.filter { !it.countInSpend }.map { it.name to it.masked }.toSet()
}

/** A tag's own colour: the one the owner chose, else the hue its name always gets; on its chip, its rows and its bars. */
@Composable
internal fun tagHue(name: String): Color {
    val c = LocalPb.current
    val styles by TagStore.styles.collectAsStateWithLifecycle()
    val i = styles[name.lowercase()]?.hue
    return if (i != null) PbData.hues(c).let { it[Math.floorMod(i, it.size)] } else PbData.hueFor(name, c)
}

/** A tag's own mark: the one the owner chose, else the tag glyph. */
@Composable
internal fun tagGlyph(name: String): Glyph {
    val styles by TagStore.styles.collectAsStateWithLifecycle()
    return styles[name.lowercase()]?.glyph ?: Glyph.Tag
}

private val monthShort = DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH)
private val monthLong = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)
private fun plural(n: Int, one: String, many: String = one + "s") = "$n ${if (n == 1) one else many}"

// ---- The list of tags ----

/** Every tag as a card: this month, last month, the last six months, and how many transactions carry it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TagsScreen(dao: PassbookDao, onBack: () -> Unit, open: (String) -> Unit) {
    val c = LocalPb.current
    val rows by remember(dao) { dao.allTxns() }.collectAsStateWithLifecycle(null as List<TxnRow>?)
    val accounts by remember(dao) { dao.accounts() }.collectAsStateWithLifecycle(emptyList())
    val extras by TxnExtras.all.collectAsStateWithLifecycle()
    val today = remember { MoneyTime.today() }
    var orderKey by rememberSaveable { mutableStateOf(TagAnalysis.Order.ThisMonth.name) }
    val order = TagAnalysis.Order.valueOf(orderKey)
    val summaries by produceState<List<TagAnalysis.Summary>?>(null, rows, accounts, extras) {
        val all = rows ?: return@produceState
        value = withContext(Dispatchers.Default) {
            val out = Tags.outOfSpend(accounts)
            TagAnalysis.summaries(all.filter { (it.accountName to it.masked) !in out }, Tags.byId(extras), today, skip = setOf(TxnExtras.BOOKMARK))
        }
    }
    val bookmarks = remember(extras) { extras.values.count { x -> x.tags.any { it == TxnExtras.BOOKMARK } } }
    Screen(c.toneTxn, "Tags", root = false, onBack = onBack) {
        val list = summaries
        if (list == null) { pageSkeleton(); return@Screen }
        if (list.isEmpty() && bookmarks == 0) { item(key = "none") { EmptyState(Glyph.Tag, "No tags yet", "Open a transaction and add a tag such as \"Office travel\", or long-press rows in Transactions to tag many at once. Each tag then has its own page: what it costs a month, when and to whom.", PbData.hues(c)[0]) }; return@Screen }
        if (list.size > 1) item(key = "order") {
            FlowRow(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                TagAnalysis.Order.entries.forEach { o -> ChoiceChip(o.label, o == order, { orderKey = o.name }) }
            }
        }
        TagAnalysis.sort(list, order).forEach { s -> item(key = "tag-${s.name.lowercase()}") { TagCard(s, today) { open("tag/" + android.net.Uri.encode(s.name)) } } }
        if (bookmarks > 0) item(key = "bookmarks") {
            Card(padded = false) {
                ValueRow(TxnExtras.BOOKMARK, plural(bookmarks, "transaction"), onClick = { open("tag/" + android.net.Uri.encode(TxnExtras.BOOKMARK)) },
                    leading = { IconTile(Glyph.Info, c.accent) }, trailing = { LineIcon(Glyph.Chevron, c.inkFaint) })
            }
        }
        item(key = "note") { T("Spent is what was paid less refunds of those payments; money received with a tag is shown on its page, apart. A transaction can carry several tags. Tags stay with a transaction when the ledger is rebuilt and are part of every backup.", PbType.caption, c.inkMuted) }
    }
}

@Composable
private fun TagCard(s: TagAnalysis.Summary, today: LocalDate, onClick: () -> Unit) {
    val c = LocalPb.current
    val hue = tagHue(s.name)
    Card(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            TagBadge(s.name, 32.dp)
            T(s.name, PbType.heading, modifier = Modifier.weight(1f), maxLines = 2)
            LineIcon(Glyph.Chevron, c.inkFaint, 20.dp)
        }
        Gap(PbSpace.s3)
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            Column(Modifier.weight(1f)) {
                T("This month", PbType.caption, c.inkMuted, maxLines = 1)
                Amount(s.thisMonth, PbType.amountLg, showPaise = false)
                T("Last month " + Money.plain(s.lastMonth) + " · " + plural(s.count, "transaction"), PbType.caption, c.inkMuted, maxLines = 2)
            }
            Sparkline(s.spark, hue, Modifier.width(96.dp).height(44.dp), today)
        }
    }
}

/**
 * The small bars of a tag's card in one sentence, from the figures they are drawn from: each month by name, oldest first, the last
 * being the month still going. "Spent by month: Jul 1,200 rupees, Aug 0 rupees, Sep 900 rupees, and Dec so far 400 rupees."
 */
internal fun monthBarsSpoken(values: List<Long>, today: LocalDate): String {
    if (values.isEmpty()) return "No months to show yet"
    val now = YearMonth.from(today)
    val said = values.mapIndexed { i, v -> now.minusMonths((values.lastIndex - i).toLong()).format(monthShort) + (if (i == values.lastIndex) " so far " else " ") + Spoken.amount(v) }
    return "Spent by month: " + (if (said.size == 1) said[0] else said.dropLast(1).joinToString(", ") + ", and " + said.last()) + "."
}

/**
 * The last few months as small bars, the month still going drawn lighter. The figures beside it give only this month and last, so
 * the bars are told in a sentence of their own ([monthBarsSpoken]) and not passed over in silence.
 */
@Composable
private fun Sparkline(values: List<Long>, hue: Color, modifier: Modifier = Modifier, today: LocalDate = MoneyTime.today()) {
    val c = LocalPb.current
    val peak = (values.maxOrNull() ?: 0L).coerceAtLeast(1L).toFloat()
    val said = remember(values, today) { monthBarsSpoken(values, today) }
    Row(modifier.says(said), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Bottom) {
        values.forEachIndexed { i, v ->
            val share = (v / peak).coerceIn(0f, 1f)
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.BottomCenter) {
                Box(Modifier.fillMaxWidth().fillMaxHeight(if (v > 0) share.coerceAtLeast(0.08f) else 0.04f).clip(RoundedCornerShape(3.dp))
                    .background(if (v == 0L) c.surfaceRaised else hue.copy(alpha = if (i == values.lastIndex) 0.5f else 0.9f)))
            }
        }
    }
}

// ---- One tag's page ----

/** Everything a tag's page shows for one choice of period, worked out away from the main thread. */
private class TagPage(
    val range: TagAnalysis.Range, val figures: TagAnalysis.Figures, val comparison: TagAnalysis.Comparison?, val months: List<TagAnalysis.MonthLine>,
    val table: List<TagAnalysis.MonthLine>, val averages: TagAnalysis.Averages, val stats: TagAnalysis.Stats, val pattern: TagAnalysis.Pattern?,
    val payees: Pair<List<TagAnalysis.Share>, TagAnalysis.Share?>, val categories: List<TagAnalysis.Share>, val accounts: List<TagAnalysis.Share>,
    val modes: List<TagAnalysis.Share>, val groups: List<TagAnalysis.MonthGroup>, val thisMonthSpent: Long,
) {
    companion object {
        fun of(rows: List<TxnRow>, p: TagAnalysis.Period, month: YearMonth?, today: LocalDate): TagPage {
            val range = TagAnalysis.range(p, today, month)
            val months = TagAnalysis.months(rows, today)
            return TagPage(range, TagAnalysis.figures(rows, range), TagAnalysis.comparison(rows, p, today, month), months, TagAnalysis.table(months, rows),
                TagAnalysis.averages(rows, today), TagAnalysis.stats(rows, range, today), TagAnalysis.pattern(rows, range),
                TagAnalysis.top(TagAnalysis.breakdown(rows, range, TagAnalysis::payeeOf)), TagAnalysis.breakdown(rows, range, TagAnalysis::categoryOf),
                TagAnalysis.breakdown(rows, range, TagAnalysis::accountOf), TagAnalysis.breakdown(rows, range, TagAnalysis::modeOf),
                TagAnalysis.groups(rows, range), months.last().spentMinor)
        }
    }
}

/**
 * One tag, built for analysis: the figure for a period and how it compares, month by month, the averages, when in the week the money
 * goes, to whom and from where, and every payment. Every figure comes from [TagAnalysis].
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TagScreen(dao: PassbookDao, name: String, onBack: () -> Unit, openTxn: (Long) -> Unit, open: (String) -> Unit = {}) {
    val c = LocalPb.current
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val every by remember(dao) { dao.everyTxn() }.collectAsStateWithLifecycle(null as List<TxnRow>?)
    val accounts by remember(dao) { dao.accounts() }.collectAsStateWithLifecycle(null as List<app.passbook.data.Account>?)
    val extras by TxnExtras.all.collectAsStateWithLifecycle()
    val limits by TagStore.limits.collectAsStateWithLifecycle()
    val pinned by TagStore.pinned.collectAsStateWithLifecycle()
    val today = remember { MoneyTime.today() }
    var shown by rememberSaveable { mutableStateOf(name) }             // follows a rename
    var periodKey by rememberSaveable { mutableStateOf(TagAnalysis.Period.ThisMonth.key) }
    var monthKey by rememberSaveable { mutableStateOf("") }              // a month picked on the chart
    val period = TagAnalysis.Period.of(periodKey)
    val month = monthKey.takeIf { it.isNotEmpty() }?.let(YearMonth::parse)
    var sheet by remember { mutableStateOf<String?>(null) }              // "add", "rename", "limit", "remove", "style"
    var catSel by rememberSaveable { mutableStateOf("") }               // a category chosen on the donut: the payments below are only its

    val input by produceState<TagAnalysis.Input?>(null, every, accounts, extras, shown) {
        val all = every ?: return@produceState; val acc = accounts ?: return@produceState
        value = withContext(Dispatchers.Default) { TagAnalysis.input(all, Tags.byId(extras), shown, Tags.outOfSpend(acc)) }
    }
    val page by produceState<TagPage?>(null, input, periodKey, monthKey) {
        val i = input ?: return@produceState
        value = withContext(Dispatchers.Default) { TagPage.of(i.rows, period, month, today) }
    }
    val hue = tagHue(shown)
    val tone = lerp(c.toneTxn, hue, if (c === InkColors) 0.30f else 0.22f)
    val isBookmark = shown == TxnExtras.BOOKMARK

    Screen(tone, shown, root = false, onBack = onBack, trailing = { QuietButton("Add", { sheet = "add" }) }) {
        val i = input; val p = page
        if (i == null || p == null) { pageSkeleton(); return@Screen }
        if (i.rows.isEmpty()) {
            item(key = "none") { EmptyState(Glyph.Tag, "Nothing counted carries this tag", if (i.leftOut > 0) "${plural(i.leftOut, "transaction")} with this tag ${if (i.leftOut == 1) "is" else "are"} not counted, so ${if (i.leftOut == 1) "it is" else "they are"} in no figure." else "Tap Add to pick transactions for this tag, or long-press rows in Transactions to tag many at once.", hue) }
            if (!isBookmark) item(key = "manage") { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { QuietButton("Rename or merge", { sheet = "rename" }); QuietButton("Remove tag", { sheet = "remove" }, danger = true) } }
            return@Screen
        }
        item(key = "periods") {
            FlowRow(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                TagAnalysis.Period.entries.forEach { q -> ChoiceChip(q.label, month == null && q == period, { periodKey = q.key; monthKey = "" }) }
                if (month != null) ChoiceChip(month.format(monthLong), true, { monthKey = "" })
            }
        }
        item(key = "hero") {
            // A tag that names a brand ("Rapido") wears its logo above what it came to.
            val brand = if (isBookmark) null else tagBrand(shown)
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                if (brand != null) LentLogo(brand, 48.dp, Modifier.padding(top = PbSpace.s2))
                TagHero(p, i, month, hue, limits[shown.lowercase()], today) { sheet = "limit" }
            }
        }
        item(key = "actions") {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(ChipRowGap)) {
                if (!isBookmark) Chip("Find more like these", onClick = { open("tagmore/" + android.net.Uri.encode(shown)) })
                Chip("Share as CSV", onClick = { scope.launch { shareCsv(context, shown, i.rows.filter(p.range::holds)) } })
                if (!isBookmark) Chip(if (pinned?.equals(shown, true) == true) "Pinned to Home" else "Pin to Home", selected = pinned?.equals(shown, true) == true,
                    onClick = { TagStore.pin(context, if (pinned?.equals(shown, true) == true) null else shown) })
                if (!isBookmark && limits[shown.lowercase()] == null) Chip("Set a monthly limit", onClick = { sheet = "limit" })
                if (!isBookmark) Chip("Colour, mark and logo", onClick = { sheet = "style" })
            }
        }
        if (i.leftOut > 0) item(key = "left-out") {
            T("${plural(i.leftOut, "transaction")} with this tag ${if (i.leftOut == 1) "is" else "are"} not counted (or on an account left out of spending), so ${if (i.leftOut == 1) "it is" else "they are"} in none of these figures.", PbType.caption, c.inkMuted)
        }
        section("Month by month")
        item(key = "bars") {
            Card {
                MonthBars(p.months, month ?: p.range.months?.singleOrNull(), hue) { ym -> monthKey = if (ym.toString() == monthKey) "" else ym.toString() }
                Gap(PbSpace.s2)
                T("Tap a month to see it alone. ${YearMonth.from(today).format(monthShort)} is not over yet, so its bar is what was spent so far.", PbType.caption, c.inkMuted)
                if (p.table.isNotEmpty()) { Gap(PbSpace.s3); Rule(); Gap(PbSpace.s2); MonthTable(p.table, month) { ym -> monthKey = ym.toString() } }
            }
        }
        item(key = "stats") { TagStats(p, hue) }
        if (p.pattern != null) item(key = "pattern") { PatternCard(p.pattern, p.range.words, hue) }
        if (p.payees.first.isNotEmpty()) {
            section("Who you paid")
            item(key = "payees") {
                Card(padded = false) {
                    p.payees.first.forEachIndexed { n, s ->
                        if (n > 0) Rule()
                        ValueRow(brandAlias(s.name) ?: s.name, plural(s.count, "payment"), leading = { Logo(Brands.merchant(s.name), fallback = s.name) },
                            trailing = { Amount(s.minor, PbType.rowAmount, showPaise = false) })
                    }
                    p.payees.second?.let { rest -> Rule(); ValueRow("And ${rest.name}", plural(rest.count, "payment"), trailing = { Amount(rest.minor, PbType.rowAmount, showPaise = false) }) }
                }
            }
        }
        if (p.categories.isNotEmpty()) item(key = "splits") {
            Card {
                if (p.categories.size > 1) {
                    val shown = p.categories.take(6)
                    val shades = PbData.hues(c)
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Donut(shown.mapIndexed { n, sh -> Slice(sh.name, sh.minor, splitColor(n, hue, shades)) }, shown.indexOfFirst { it.name == catSel }.takeIf { it >= 0 },
                            { n -> catSel = n?.let { shown[it].name }.orEmpty() }, centreLabel = "Spent " + p.range.words)
                    }
                    Gap(PbSpace.s2)
                    T("Tap a slice or a category to see only its payments below.", PbType.caption, c.inkMuted)
                    Gap(PbSpace.s3)
                }
                Split("By category", p.categories, hue, catSel.takeIf { p.categories.size > 1 }) { name -> catSel = if (catSel == name) "" else name }
                if (p.accounts.isNotEmpty()) { Gap(PbSpace.s3); Rule(); Gap(PbSpace.s3); Split("By account", p.accounts, hue) }
                if (p.modes.isNotEmpty()) { Gap(PbSpace.s3); Rule(); Gap(PbSpace.s3); Split("By how you paid", p.modes, hue) }
            }
        }
        val groups = if (catSel.isEmpty() || p.categories.none { it.name == catSel }) p.groups else TagAnalysis.groups(i.rows.filter { TagAnalysis.categoryOf(it) == catSel }, p.range)
        item(key = "list-head") {
            Row(Modifier.fillMaxWidth().padding(top = PbSpace.s3), verticalAlignment = Alignment.CenterVertically) {
                T("Payments, ${p.range.words}" + if (groups !== p.groups) ", $catSel" else "", PbType.section, modifier = Modifier.weight(1f).semantics { heading() })
                if (groups !== p.groups) QuietButton("Show all", { catSel = "" })
            }
        }
        if (groups.isEmpty()) item(key = "no-rows") { T("Nothing with this tag ${p.range.words}.", PbType.body, c.inkMuted) }
        groups.forEach { g ->
            item(key = "gh-${g.month}") {
                Row(Modifier.fillMaxWidth().padding(start = PbSpace.s1, end = PbSpace.s1, top = PbSpace.s2), verticalAlignment = Alignment.CenterVertically) {
                    T(g.month.format(monthLong), PbType.bodyStrong, modifier = Modifier.weight(1f), maxLines = 1)
                    Amount(g.spentMinor, PbType.figure, showPaise = false)
                }
            }
            item(key = "g-${g.month}") {
                Card(padded = false) { g.rows.forEachIndexed { n, t -> if (n > 0) Rule(); androidx.compose.runtime.key(t.id) { TxnRowItem(t, onClick = { openTxn(t.id) }) } } }
            }
        }
        if (!isBookmark) item(key = "manage") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                QuietButton("Rename or merge", { sheet = "rename" })
                QuietButton("Remove tag", { sheet = "remove" }, danger = true)
            }
        }
    }

    when (sheet) {
        "add" -> AddToTagSheet(every.orEmpty().filter { !it.excluded }, extras, shown) { sheet = null }
        "rename" -> RenameSheet(shown, extras, onDone = { to -> if (to != null) { TagActions.rename(context, shown, to); shown = TxnExtras.tag(to); monthKey = "" }; sheet = null })
        "limit" -> LimitSheet(shown, limits[shown.lowercase()]) { sheet = null }
        "style" -> StyleSheet(shown) { sheet = null }
        "remove" -> androidx.compose.material3.AlertDialog(
            onDismissRequest = { sheet = null }, containerColor = c.surface,
            title = { Heading("Remove the tag $shown?") },
            text = { androidx.compose.material3.Text("It is taken off ${plural(input?.rows?.size?.plus(input?.leftOut ?: 0) ?: 0, "transaction")}. The transactions themselves are not changed, and stay in every total. Its monthly limit goes too.", style = PbType.body) },
            confirmButton = { QuietButton("Remove", { TagActions.remove(context, shown); sheet = null; onBack() }, danger = true) },
            dismissButton = { QuietButton("Keep it", { sheet = null }) },
        )
    }
}

@Composable
private fun TagHero(p: TagPage, i: TagAnalysis.Input, month: YearMonth?, hue: Color, limit: Long?, today: LocalDate, setLimit: () -> Unit) {
    val c = LocalPb.current
    val f = p.figures
    Column(Modifier.fillMaxWidth()) {
    PageHero("Spent " + p.range.words) {
        Amount(f.spentMinor, PbType.amountDisplay, showPaise = false)
    }
    Column(Modifier.fillMaxWidth().padding(bottom = PbSpace.s2), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(PbSpace.s1)) {
        p.comparison?.let { T(TagAnalysis.against(f.spentMinor, it), PbType.body.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center), c.ink, maxLines = 3) }
        T(Tags.heroCaption(f), PbType.caption, c.inkMuted, maxLines = 3)
        if (Tags.showsNet(f)) {
            Gap(PbSpace.s2)
            Row(Modifier.clip(RoundedCornerShape(PbRadius.md)).background(c.surfaceRaised).padding(horizontal = PbSpace.s4, vertical = PbSpace.s2), horizontalArrangement = Arrangement.spacedBy(PbSpace.s5)) {
                Stat(f.receivedMinor, "Received", tint = c.gain)
                Column {
                    T(if (f.netMinor >= 0) "Net spent" else "Net received", PbType.caption, c.inkMuted, maxLines = 1)
                    Amount(kotlin.math.abs(f.netMinor), PbType.heading.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), Modifier.padding(top = 2.dp), showPaise = false)
                }
            }
            T(Tags.netNote(f), PbType.caption, c.inkMuted, maxLines = 3)
        }
    }
    // The limit is a month's, so it is measured against this month only.
    val thisMonth = month == null && p.range.months?.singleOrNull() == YearMonth.from(today)
    if (limit != null && thisMonth) {
        val pace = Budgets.pace(f.spentMinor, limit, today)
        Card(onClick = setLimit) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label("Limit ${Money.plain(limit)} a month", Modifier.weight(1f))
                T(if (pace.left >= 0) Money.plain(pace.left) + " left" else "Over by " + Money.plain(-pace.left), PbType.bodyStrong, if (pace.left < 0) c.stale else c.ink, maxLines = 1)
            }
            Gap(PbSpace.s2)
            val share = (f.spentMinor.toFloat() / limit).coerceIn(0f, 1f)
            Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(c.surfaceRaised).semantics { contentDescription = Budgets.usedWords(f.spentMinor, limit) }) {
                Box(Modifier.fillMaxWidth(share).fillMaxHeight().clip(CircleShape).background(if (pace.left < 0) c.stale else hue))
            }
            Gap(PbSpace.s2)
            T(if (pace.left >= 0) "${Money.plain(pace.perDay)} a day for the ${if (pace.daysLeft == 1) "last day" else "${pace.daysLeft} days left"}" else "Spent ${Money.plain(f.spentMinor)} of ${Money.plain(limit)}", PbType.caption, c.inkMuted)
            // No "at this month's pace it would end at": a tag is put on payments one at a time, so nothing says what is still to
            // come under it, and the month so far scaled up made thirty rents of a rent tagged and paid on the 1st.
        }
    }
    }
}

/** Twelve months as bars, the selected one in the tag's colour and the month still going hatched lighter. Each bar is a button. */
@Composable
private fun MonthBars(months: List<TagAnalysis.MonthLine>, selected: YearMonth?, hue: Color, onPick: (YearMonth) -> Unit) {
    val c = LocalPb.current
    val peak = (months.maxOfOrNull { it.spentMinor } ?: 0L).coerceAtLeast(1L).toFloat()
    T("Peak " + Money.plain(peak.toLong()), PbType.caption.copy(fontFeatureSettings = "tnum"), c.inkFaint, maxLines = 1)
    Gap(PbSpace.s1)
    Row(Modifier.fillMaxWidth().height(132.dp).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
        months.forEach { m ->
            val on = m.month == selected
            val share = (m.spentMinor / peak).coerceIn(0f, 1f)
            Column(
                Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(PbRadius.sm)).clickable(role = Role.Tab, onClick = { onPick(m.month) })
                    .semantics(mergeDescendants = true) {
                        this.selected = on
                        contentDescription = m.month.format(monthLong) + (if (m.partial) " so far" else "") + ", " + Money.spoken(m.spentMinor) + ", " + plural(m.payments, "payment")
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 2.dp), contentAlignment = Alignment.BottomCenter) {
                    val fill = when { m.spentMinor == 0L -> c.surfaceRaised; on -> hue; selected != null -> hue.copy(alpha = 0.42f); else -> hue.copy(alpha = if (m.partial) 0.45f else 0.8f) }
                    Box(Modifier.fillMaxWidth().fillMaxHeight(if (m.spentMinor > 0) share.coerceAtLeast(0.03f) else 0.02f).clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)).background(fill))
                }
                T(m.month.format(monthShort).take(1), PbType.label, if (on) c.ink else c.inkFaint, Modifier.padding(top = 4.dp), maxLines = 1)
            }
        }
    }
}

/** Months, newest first: what was spent, how many payments, and the average payment. Tabular figures, so the columns line up. */
@Composable
private fun MonthTable(lines: List<TagAnalysis.MonthLine>, selected: YearMonth?, onPick: (YearMonth) -> Unit) {
    val c = LocalPb.current
    val num = PbType.caption.copy(fontFeatureSettings = "tnum", textAlign = androidx.compose.ui.text.style.TextAlign.End)
    Row(Modifier.fillMaxWidth().padding(vertical = PbSpace.s1)) {
        T("Month", PbType.caption, c.inkMuted, Modifier.weight(1.3f), maxLines = 1)
        T("Spent", num, c.inkMuted, Modifier.weight(1f), maxLines = 1)
        T("Count", num, c.inkMuted, Modifier.weight(1f), maxLines = 1)
        T("Average", num, c.inkMuted, Modifier.weight(1f), maxLines = 1)
    }
    lines.forEach { m ->
        val on = m.month == selected
        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).clip(RoundedCornerShape(PbRadius.sm)).background(if (on) c.surfaceRaised else Color.Transparent)
            .clickable(role = Role.Button, onClick = { onPick(m.month) }).padding(vertical = PbSpace.s1), verticalAlignment = Alignment.CenterVertically) {
            T(m.month.format(monthShort) + (if (m.month.year != MoneyTime.today().year) " " + (m.month.year % 100).toString().padStart(2, '0') else "") + if (m.partial) " so far" else "", PbType.body, modifier = Modifier.weight(1.3f), maxLines = 1)
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { Amount(m.spentMinor, PbType.figure, showPaise = false) }
            T(m.payments.toString(), num.copy(fontSize = PbType.body.fontSize), c.ink, Modifier.weight(1f), maxLines = 1)
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { m.perPaymentMinor?.let { Amount(it, PbType.figure, showPaise = false) } ?: T("—", num, c.inkFaint) }
        }
    }
}

/** The averages and the period's own figures, as tiles. The first says what the tag costs a month and is the one to budget against. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagStats(p: TagPage, hue: Color) {
    val c = LocalPb.current
    val a = p.averages; val s = p.stats
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Label("Averages", Modifier.weight(1f))
            InfoButton("How these are worked out", listOf(
                "A month: everything spent with this tag over every whole month since its first payment, divided by the number of those months. A month with nothing counts as nothing, so this is what the tag costs you a month, and the figure to set a limit against. This month is left out until it is over.",
                "A month when used: the same, over only the months that had any spending.",
                "Per payment: what was spent in the period, refunds taken off, over the number of payments.",
                "Working days are Monday to Friday; holidays are not known. The days run from the period's first day, or the tag's first payment if later, to today. Payments a working day counts payments made on those days. When fewer than four in five payments fall on working days, payments a week is shown instead.",
                "Received money, such as a reimbursement, is never taken off any of these.",
            ))
        }
        Gap(PbSpace.s2)
        val tileMin = 132.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtMost(1.6f)
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s3), verticalArrangement = Arrangement.spacedBy(PbSpace.s3), maxItemsInEachRow = 2) {
            val since = a.since?.format(monthLong)
            Tile("A month", a.perMonth, if (a.perMonth == null) "After a whole month" else "over ${plural(a.months, "whole month")} since $since", Modifier.weight(1f).widthIn(min = tileMin), lead = true, hue = hue)
            Tile("A month when used", a.perActiveMonth, if (a.perActiveMonth == null) "After a whole month" else "over the ${plural(a.activeMonths, "month")} with spending", Modifier.weight(1f).widthIn(min = tileMin))
            Tile("Per payment", s.perPaymentMinor, "over ${plural(s.payments, "payment")}, ${p.range.words}", Modifier.weight(1f).widthIn(min = tileMin))
            val working = s.mostlyWorkingDays
            Column(Modifier.weight(1f).widthIn(min = tileMin)) {
                T(if (working) "Payments a working day" else "Payments a week", PbType.caption, c.inkMuted, maxLines = 2)
                val v = if (working) s.perWorkingDay else s.perWeek
                T(v?.let(TagAnalysis::oneDecimal) ?: "—", PbType.heading.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, fontFeatureSettings = "tnum"), if (v == null) c.inkMuted else c.ink, Modifier.padding(top = 2.dp))
                T(if (working) "${s.weekdayPayments} on ${plural(s.workingDays, "working day")}, Mon–Fri" else "${plural(s.payments, "payment")} over ${plural(s.days, "day")}", PbType.caption, c.inkFaint, maxLines = 2)
            }
            Tile("Largest payment", s.largest?.let { -it.amountMinor }, s.largest?.let { (TagAnalysis.payeeOf(it)) + " · " + Dates.dayMonth(it.postedAt) } ?: "None", Modifier.weight(1f).widthIn(min = tileMin))
        }
    }
}

@Composable
private fun Tile(label: String, value: Long?, sub: String, modifier: Modifier = Modifier, lead: Boolean = false, hue: Color? = null) {
    val c = LocalPb.current
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (hue != null) Box(Modifier.padding(end = 6.dp).size(8.dp).clip(CircleShape).background(hue))
            T(label, PbType.caption, c.inkMuted, maxLines = 2)
        }
        if (value == null) T("—", PbType.heading, c.inkMuted, Modifier.padding(top = 2.dp).semantics { contentDescription = "Not known yet" })
        else Amount(value, if (lead) PbType.amountLg else PbType.heading.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), Modifier.padding(top = 2.dp), showPaise = false)
        T(sub, PbType.caption, c.inkFaint, maxLines = 3)
    }
}

/** Seven columns (Monday first) by four parts of the day, darker for more spent. Read out as words, since the grid says nothing aloud. */
@Composable
private fun PatternCard(pattern: TagAnalysis.Pattern, words: String, hue: Color) {
    val c = LocalPb.current
    val peak = pattern.peakMinor.coerceAtLeast(1L).toFloat()
    Card {
        Label("When you pay, $words")
        Gap(PbSpace.s3)
        Column(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = pattern.words() }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.width(76.dp))
                java.time.DayOfWeek.entries.forEach { d -> T(d.getDisplayName(java.time.format.TextStyle.SHORT, Locale.ENGLISH).take(2), PbType.label, c.inkFaint, Modifier.weight(1f).padding(start = 2.dp), maxLines = 1) }
            }
            TagAnalysis.DayPart.entries.forEach { part ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    T(part.label, PbType.caption, c.inkMuted, Modifier.width(76.dp), maxLines = 1)
                    java.time.DayOfWeek.entries.forEach { d ->
                        val cell = pattern.cell(d, part)
                        val a = if (cell.count == 0) 0f else 0.18f + 0.82f * kotlin.math.sqrt(cell.minor / peak)
                        Box(Modifier.weight(1f).height(30.dp).clip(RoundedCornerShape(6.dp)).background(if (cell.count == 0) c.surfaceRaised else hue.copy(alpha = a)), contentAlignment = Alignment.Center) {
                            if (cell.count > 0) T(cell.count.toString(), PbType.label.copy(fontFeatureSettings = "tnum"), if (a > 0.6f) c.bg else c.ink, maxLines = 1)
                        }
                    }
                }
            }
        }
        Gap(PbSpace.s2)
        T("Numbers are payments; the stronger the colour, the more spent. Morning is 4 am to noon, afternoon to 5 pm, evening to 9 pm, night after that." +
            if (pattern.unknownTime > 0) " ${plural(pattern.unknownTime, "payment")} with no known time of day ${if (pattern.unknownTime == 1) "is" else "are"} left out." else "", PbType.caption, c.inkMuted)
    }
}

/** A breakdown in a few lines: a bar of shares and each one's total. One share alone is said in a sentence. */
@Composable
private fun splitColor(n: Int, hue: Color, shades: List<Color>): Color = if (n == 0) hue else shades[(n + 1) % shades.size]

@Composable
private fun Split(title: String, shares: List<TagAnalysis.Share>, hue: Color, chosen: String? = null, pick: ((String) -> Unit)? = null) {
    val c = LocalPb.current
    Label(title)
    Gap(PbSpace.s2)
    if (shares.size == 1) { val s = shares[0]; Row(verticalAlignment = Alignment.CenterVertically) { T("All of it: ${s.name}", PbType.body, modifier = Modifier.weight(1f), maxLines = 2); Amount(s.minor, PbType.figure, showPaise = false) }; return }
    val total = shares.sumOf { it.minor }.coerceAtLeast(1L)
    val shades = PbData.hues(c)
    val (top, rest) = TagAnalysis.top(shares, 4)
    Row(Modifier.fillMaxWidth().height(10.dp).clearAndSetSemantics { }, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        top.forEachIndexed { n, s -> Box(Modifier.weight((s.minor.toFloat() / total).coerceAtLeast(0.02f)).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(if (n == 0) hue else shades[(n + 1) % shades.size])) }
        rest?.let { Box(Modifier.weight((it.minor.toFloat() / total).coerceAtLeast(0.02f)).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(c.surfaceRaised)) }
    }
    Gap(PbSpace.s2)
    (top + listOfNotNull(rest)).forEachIndexed { n, s ->
        val choosable = pick != null && n < top.size
        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).clip(RoundedCornerShape(PbRadius.sm)).background(if (choosable && chosen == s.name) c.surfaceRaised else Color.Transparent)
            .then(if (choosable) Modifier.clickable(role = Role.Button, onClick = { pick!!(s.name) }) else Modifier), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(RoundedCornerShape(2.dp)).background(if (n >= top.size) c.surfaceRaised else if (n == 0) hue else shades[(n + 1) % shades.size]))
            T(s.name, PbType.body, modifier = Modifier.weight(1f).padding(horizontal = PbSpace.s2), maxLines = 2)
            T(s.count.toString(), PbType.caption.copy(fontFeatureSettings = "tnum"), c.inkMuted, Modifier.padding(end = PbSpace.s3), maxLines = 1)
            Amount(s.minor, PbType.figure, showPaise = false)
        }
    }
}

/** Hands the tag's rows for the period to the system's share sheet as a spreadsheet; the owner picks where it goes. Written in the app's cache. */
private suspend fun shareCsv(context: Context, tag: String, rows: List<TxnRow>) {
    val uri = runCatching {
        withContext(Dispatchers.IO) {
            val dir = java.io.File(context.cacheDir, "shared").apply { mkdirs() }
            dir.listFiles().orEmpty().forEach { it.delete() }    // only the latest is ever kept
            val f = java.io.File(dir, "passbook-" + tag.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "tag" } + ".csv")
            f.writeText(TagAnalysis.csv(rows))
            androidx.core.content.FileProvider.getUriForFile(context, app.passbook.data.DocumentFiles.AUTHORITY, f)
        }
    }.getOrNull()
    if (uri == null) { android.widget.Toast.makeText(context, "The spreadsheet could not be made.", android.widget.Toast.LENGTH_LONG).show(); return }
    val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/csv").putExtra(android.content.Intent.EXTRA_STREAM, uri)
        .putExtra(android.content.Intent.EXTRA_SUBJECT, "$tag, from Passbook").addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(android.content.Intent.createChooser(send, "Share $tag as a spreadsheet"))
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun AddToTagSheet(all: List<TxnRow>, extras: Map<Long, TxnExtras.Extra>, tag: String, onDone: () -> Unit) {
    val c = LocalPb.current
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }
    val q = LedgerQuery(text)
    // Without a search the newest transactions are offered; near the tag's own dates is where the rest of a trip usually is.
    val offered = remember(text, all, extras) { all.filter { q.matches(it, extras[it.id]?.note.orEmpty()) }.take(60) }
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onDone, containerColor = c.surface, contentColor = c.ink) {
        Column(Modifier.imePadding().padding(horizontal = PbSpace.s5).padding(bottom = PbSpace.s6).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            Heading("Add to $tag")
            SearchField(text, { text = it }, Modifier.keepInViewWhileTyping())
            T("Tap a transaction to add it, or again to take it out. To tag many at once, long-press a row in Transactions.", PbType.caption, c.inkMuted)
            Card(padded = false) {
                offered.forEachIndexed { i, t ->
                    if (i > 0) Rule()
                    val inTag = extras[t.id]?.tags?.any { it.equals(tag, true) } == true
                    ValueRow(t.payee ?: "Unknown payee", Dates.shortDateTime(t.postedAt) + " · " + Money.plain(kotlin.math.abs(t.amountMinor)), onClick = { TxnExtras.toggle(context, t.id, tag) },
                        trailing = { if (inTag) Pill("Added", PillTone.Ok) })
                }
            }
            PrimaryButton("Done", onDone)
        }
    }
}

/** Renames the tag, or merges it into another: typing the name of a tag in use, or tapping one, merges. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun RenameSheet(tag: String, extras: Map<Long, TxnExtras.Extra>, onDone: (String?) -> Unit) {
    val c = LocalPb.current
    var draft by remember { mutableStateOf(tag) }
    val others = remember(extras) { extras.values.flatMap { it.tags }.distinctBy { it.lowercase() }.filter { !it.equals(tag, true) && it != TxnExtras.BOOKMARK }.sortedBy { it.lowercase() } }
    val to = TxnExtras.tag(draft)
    val existing = others.firstOrNull { it.equals(to, true) }
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = { onDone(null) }, containerColor = c.surface, contentColor = c.ink) {
        SheetForm(actions = {
            PrimaryButton(if (existing != null) "Merge into $existing" else "Rename", { onDone(existing ?: to) }, enabled = to.isNotEmpty() && !to.equals(tag, true))
            T(if (existing != null) "Every transaction tagged $tag will be tagged $existing instead; one carrying both keeps one. The transactions themselves are not changed." else "The transactions themselves are not changed.", PbType.caption, c.inkMuted)
        }) {
            Heading("Rename or merge")
            EntryField(draft, { draft = it.take(24) }, "Name")
            if (others.isNotEmpty()) {
                T("Or merge into a tag you already use", PbType.caption, c.inkMuted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(ChipRowGap)) {
                    others.take(12).forEach { o -> Chip(o, selected = o.equals(to, true), onClick = { draft = o }) }
                }
            }
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun LimitSheet(tag: String, limit: Long?, onDone: () -> Unit) {
    val c = LocalPb.current
    val context = LocalContext.current
    var draft by remember { mutableStateOf(limit?.let { (it / 100).toString() }.orEmpty()) }
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onDone, containerColor = c.surface, contentColor = c.ink) {
        SheetForm(actions = {
            PrimaryButton("Save", { TagStore.setLimit(context, tag, draft.toLongOrNull()?.times(100)); onDone() }, enabled = (draft.toLongOrNull() ?: 0) > 0)
            if (limit != null) QuietButton("Remove this limit", { TagStore.setLimit(context, tag, null); onDone() }, danger = true)
        }) {
            Heading("Monthly limit for $tag")
            T("In rupees, for each calendar month. It is only a line to measure against: the tag's page shows what is left and what that allows a day. Nothing is blocked and nothing is sent.", PbType.caption, c.inkMuted)
            EntryField(draft, { draft = it.filter(Char::isDigit).take(9) }, "Rupees a month", number = true)
        }
    }
}

// ---- Find more like these ----

/**
 * Payments not yet tagged that fit the pattern of the tagged ones, each with why, ticked to start with. Suggestions only: nothing is
 * tagged until "Tag N selected" is pressed. [fromId]: a payment just tagged by hand, whose own narrower pattern is used while the tag
 * has too few payments to have one.
 */
@Composable
fun TagSuggestScreen(dao: PassbookDao, name: String, fromId: Long?, onBack: () -> Unit, openTxn: (Long) -> Unit) {
    val c = LocalPb.current
    val context = LocalContext.current
    val extras by TxnExtras.all.collectAsStateWithLifecycle()
    // The ledger as the routines see it, read once: the pattern is matched exactly as a routine would match it.
    val facts by produceState<List<app.passbook.data.Routines.Facts>?>(null, dao) {
        value = withContext(Dispatchers.IO) { app.passbook.data.RoutineBook.ledger(dao, app.passbook.data.RoutineBook.load(context).filed).facts }
    }
    val taggedIds = remember(extras, name) { extras.filter { (_, x) -> x.tags.any { it.equals(name, true) } }.keys }
    val derived = remember(facts, taggedIds, fromId) {
        facts?.let { all -> app.passbook.data.TagSuggest.derive(all.filter { it.id in taggedIds }) ?: fromId?.let { id -> all.firstOrNull { it.id == id }?.let(app.passbook.data.TagSuggest::single) } }
    }
    // Worked out once for the pattern, so ticking a box or tagging does not move the list under the finger.
    val found = remember(derived, facts) { derived?.let { d -> app.passbook.data.TagSuggest.find(d, facts.orEmpty(), taggedIds) } }
    var ticked by remember(found) { mutableStateOf(found?.fits?.map { it.f.id }?.toSet().orEmpty()) }
    val hue = tagHue(name)

    Screen(lerp(c.toneTxn, hue, if (c === InkColors) 0.30f else 0.22f), "More like $name", root = false, onBack = onBack) {
        val all = facts
        if (all == null) { pageSkeleton(); return@Screen }
        val d = derived
        if (d == null || found == null) {
            val have = all.count { it.id in taggedIds && it.amountMinor < 0 }
            item(key = "few") { EmptyState(Glyph.Tag, "Tag a few more first", "Suggestions come from the pattern of the payments already tagged $name: their amounts, times, days and how they were paid. ${app.passbook.data.TagSuggest.MIN_TAGGED} are needed; there ${if (have == 1) "is" else "are"} $have so far.", hue) }
            return@Screen
        }
        item(key = "pattern") {
            Card {
                Label(if (d.from == 1) "Like the payment you just tagged" else "The pattern of ${plural(d.from, "tagged payment")}")
                Gap(PbSpace.s2)
                T(d.words, PbType.body)
                Gap(PbSpace.s2)
                T("Amounts are widened by 15% each way to the nearest ₹10; times run half an hour beyond the earliest and latest of each group of tagged payments. Nothing is tagged until you say so.", PbType.caption, c.inkMuted)
            }
        }
        if (found.fits.isEmpty() && found.timeUnknown.isEmpty()) { item(key = "none") { Card { T("Nothing untagged fits this pattern. Every payment like these already carries the tag.", PbType.body, c.inkMuted) } }; return@Screen }
        item(key = "go") {
            PrimaryButton(if (ticked.isEmpty()) "Tick payments to tag them" else "Tag ${ticked.size} selected", {
                val n = TxnExtras.tagAll(context, ticked, name, add = true)
                android.widget.Toast.makeText(context, "Tagged ${plural(n, "payment")} $name.", android.widget.Toast.LENGTH_SHORT).show()
                onBack()
            }, enabled = ticked.isNotEmpty())
        }
        if (found.fits.isNotEmpty()) {
            section("${plural(found.fits.size, "payment")} that fit")
            item(key = "fits") { Card(padded = false) { found.fits.forEachIndexed { i, s -> if (i > 0) Rule(); SuggestRow(s, s.f.id in ticked, { ticked = if (s.f.id in ticked) ticked - s.f.id else ticked + s.f.id }) { openTxn(s.f.id) } } } }
        }
        if (found.timeUnknown.isNotEmpty()) {
            section("Time of day not known")
            item(key = "unknown-note") { T("These fit in every other way, but no alert gave their time, so they are not ticked.", PbType.caption, c.inkMuted) }
            item(key = "unknown") { Card(padded = false) { found.timeUnknown.forEachIndexed { i, s -> if (i > 0) Rule(); SuggestRow(s, s.f.id in ticked, { ticked = if (s.f.id in ticked) ticked - s.f.id else ticked + s.f.id }) { openTxn(s.f.id) } } } }
        }
    }
}

@Composable
private fun SuggestRow(s: app.passbook.data.TagSuggest.Suggestion, on: Boolean, toggle: () -> Unit, open: () -> Unit) {
    val c = LocalPb.current
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = PbSpace.s1, end = PbSpace.s2), verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.material3.Checkbox(checked = on, onCheckedChange = { toggle() }, modifier = Modifier.semantics { contentDescription = "Tag " + (s.f.payee ?: "this payment") },
            colors = androidx.compose.material3.CheckboxDefaults.colors(checkedColor = c.accent, checkmarkColor = c.onAccent, uncheckedColor = c.borderControl))
        Column(Modifier.weight(1f).clickable(role = Role.Button, onClick = open).padding(vertical = PbSpace.s2)) {
            T(s.f.payee ?: "Unknown payee", PbType.bodyStrong, maxLines = 1)
            T(s.reason, PbType.caption, c.inkMuted, maxLines = 2)
        }
    }
}

/** Tags on one transaction: the ones it has, the ones in use elsewhere to add with a tap, and a new one. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TagChips(t: TxnRow, suggestions: List<String>, dao: PassbookDao? = null, open: (String) -> Unit = {}) {
    val c = LocalPb.current
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val extras by TxnExtras.all.collectAsStateWithLifecycle()
    val mine = extras[t.id]?.tags.orEmpty()
    var draft by remember(t.id) { mutableStateOf("") }
    var typing by remember(t.id) { mutableStateOf(false) }
    // After a tag is put on by hand: how many untagged payments look like this one, for a quiet offer to review them. Never applied.
    var more by remember(t.id) { mutableStateOf<Pair<String, Int>?>(null) }
    fun added(tag: String) {
        if (dao == null || t.amountMinor >= 0) return
        scope.launch {
            val n = withContext(Dispatchers.IO) {
                val facts = app.passbook.data.RoutineBook.ledger(dao, app.passbook.data.RoutineBook.load(context).filed).facts
                val ids = TxnExtras.all.value.filter { (_, x) -> x.tags.any { it.equals(tag, true) } }.keys
                val d = app.passbook.data.TagSuggest.derive(facts.filter { it.id in ids }) ?: facts.firstOrNull { it.id == t.id }?.let(app.passbook.data.TagSuggest::single)
                d?.let { app.passbook.data.TagSuggest.find(it, facts, ids).fits.size } ?: 0
            }
            more = if (n >= app.passbook.data.TagSuggest.PROMPT_MIN) tag to n else null
        }
    }
    fun toggle(tag: String) { val on = mine.none { it.equals(tag, true) }; TxnExtras.toggle(context, t.id, tag); if (on) added(TxnExtras.tag(tag)) else if (more?.first.equals(tag, true)) more = null }
    Column(verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            T("Tags", PbType.bodyStrong, modifier = Modifier.weight(1f))
            val starred = mine.any { it == TxnExtras.BOOKMARK }
            QuietButton(if (starred) "Bookmarked" else "Bookmark", { TxnExtras.toggle(context, t.id, TxnExtras.BOOKMARK) })
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(ChipRowGap), itemVerticalAlignment = Alignment.CenterVertically) {
            // All three kinds are the app's own chip, the same height and on the same line. Material's chip reserves extra room
            // around itself for touch, which set a tag lower than the "New tag" outline beside it.
            mine.filter { it != TxnExtras.BOOKMARK }.forEach { tag -> Chip(tag, selected = true, onClick = { toggle(tag) }) }
            suggestions.filter { s -> mine.none { it.equals(s, true) } }.take(6).forEach { tag -> Chip(tag, selected = false, onClick = { toggle(tag) }) }
            if (!typing) PromptChip("New tag", onClick = { typing = true })
        }
        if (typing) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
            EntryField(draft, { draft = it.take(24) }, "Tag, such as Goa trip", Modifier.weight(1f))
            QuietButton("Add", { toggle(draft); draft = ""; typing = false }, enabled = TxnExtras.tag(draft).isNotEmpty())
        }
        more?.let { (tag, n) ->
            val review = { more = null; open("tagmore/" + android.net.Uri.encode(tag) + "?from=" + t.id) }
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(PbRadius.md)).background(c.surfaceRaised).clickable(role = Role.Button, onClick = review)
                .padding(horizontal = PbSpace.s3, vertical = PbSpace.s3), verticalAlignment = Alignment.CenterVertically) {
                T("$n more like this · review", PbType.control, c.accent, Modifier.weight(1f), maxLines = 2)
                LineIcon(Glyph.Chevron, c.accent, 18.dp)
            }
        }
        if (mine.isEmpty() && suggestions.isEmpty() && !typing) T("Tag a transaction to group it with others: a trip, an event, a claim.", PbType.caption, c.inkMuted)
    }
}

/** A tag's mark on its colour, in a circle, or the logo of the brand it shows: on its card, Home's pinned line and a budget's tag line. */
@Composable
internal fun TagBadge(name: String, size: androidx.compose.ui.unit.Dp = 32.dp) = TagMarkTile(name, size)

/** Chooses a tag's mark from the app's own glyphs and its colour from the data hues; "From its name" goes back to the default. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun StyleSheet(tag: String, onDone: () -> Unit) {
    val c = LocalPb.current
    val context = LocalContext.current
    val styles by TagStore.styles.collectAsStateWithLifecycle()
    val now = styles[tag.lowercase()] ?: TagStore.Style()
    var glyph by remember { mutableStateOf(now.glyph) }
    var hue by remember { mutableStateOf(now.hue) }
    // The logo: null is the one the name gives (if any), NO_LOGO the glyph, otherwise a brand chosen by hand.
    var logo by remember { mutableStateOf(now.logo) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val auto = remember(tag) { BrandFromLabel.of(tag) }
    val chosen = when (val l = logo) { null -> auto; TagStore.Style.NO_LOGO -> null; else -> MerchantBrands.byName(l) }
    val hues = PbData.hues(c)
    val shown = hue?.let { hues[Math.floorMod(it, hues.size)] } ?: PbData.hueFor(tag, c)
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onDone, containerColor = c.surface, contentColor = c.ink,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        SheetForm(actions = {
            PrimaryButton("Save", { TagStore.setStyle(context, tag, TagStore.saved(tag, glyph, hue, logo)); onDone() })
        }) {
            Heading("Colour, mark and logo for $tag")
            T("Shown on its chips, its rows, its page and its charts. A brand's logo also stands in for a stranger's initials on the payments it tags.", PbType.caption, c.inkMuted)
            Heading("Logo", PbType.bodyStrong)
            FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(ChipRowGap), itemVerticalAlignment = Alignment.CenterVertically) {
                if (auto != null) ChoiceChip("Logo: ${auto.name} (from the tag's name)", logo == null || logo.equals(auto.name, true), { logo = null; searching = false },
                    leading = { LentLogo(auto, 20.dp) })
                ChoiceChip(if (auto != null) "Glyph instead" else "No logo, the glyph", chosen == null, { logo = TagStore.Style.NO_LOGO; searching = false })
                val handPicked = chosen != null && !chosen.name.equals(auto?.name, true)
                if (handPicked) ChoiceChip("Logo: ${chosen!!.name}", true, { searching = true }, leading = { LentLogo(chosen, 20.dp) })
                if (!searching) PromptChip("Use a logo…", onClick = { searching = true })
            }
            if (searching) {
                EntryField(query, { query = it.take(24) }, "Search brands, such as Uber", Modifier.fillMaxWidth())
                val found = remember(query) { MerchantBrands.search(query).take(12) }
                FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2), itemVerticalAlignment = Alignment.CenterVertically) {
                    found.forEach { b -> ChoiceChip(b.name, chosen?.name == b.name, { logo = b.name; searching = false; query = "" }, leading = { LentLogo(b, 20.dp) }) }
                }
                if (found.isEmpty()) T("No brand by that name. Logos come from the app's own list of well-known brands.", PbType.caption, c.inkMuted)
            }
            Heading("Mark", PbType.bodyStrong)
            if (chosen != null) T("Used in place of the logo once you choose the glyph.", PbType.caption, c.inkMuted)
            FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                TagStore.Style.glyphs.forEach { g ->
                    val on = g == glyph
                    Box(Modifier.size(48.dp).clip(CircleShape).background(if (on) shown.copy(alpha = 0.28f) else c.surfaceRaised)
                        .clickable(role = Role.RadioButton, onClick = { glyph = g }).semantics { selected = on; contentDescription = LookWords.glyph(g) }, contentAlignment = Alignment.Center) {
                        LineIcon(g, if (on) shown else c.inkMuted, 24.dp)
                    }
                }
            }
            Heading("Colour", PbType.bodyStrong)
            FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2), itemVerticalAlignment = Alignment.CenterVertically) {
                ChoiceChip("From its name", hue == null, { hue = null })
                hues.forEachIndexed { i, h ->
                    val on = hue == i
                    // Drawn 44dp across with its ring; the cell that takes the touch is 48dp.
                    Box(Modifier.size(PbSpace.s8).clip(CircleShape).clickable(role = Role.RadioButton, onClick = { hue = i }).semantics { selected = on; contentDescription = LookWords.hue(i) }, contentAlignment = Alignment.Center) {
                        Box(Modifier.size(44.dp).clip(CircleShape).background(if (on) c.ink else Color.Transparent).padding(4.dp).clip(CircleShape).background(h))
                    }
                }
            }
        }
    }
}
