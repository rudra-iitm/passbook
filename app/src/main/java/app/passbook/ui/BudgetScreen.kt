package app.passbook.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.passbook.ai.Spend
import app.passbook.bills.RegularPayment
import app.passbook.bills.RegularPayments
import app.passbook.data.HomeDao
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** The owner's limits: one for the whole month under [TOTAL], and one per category under its name. Rupees are kept as paise. */
object BudgetStore {
    const val TOTAL = ""
    private const val PREFS = "passbook-budget"
    val limits = MutableStateFlow<Map<String, Long>>(emptyMap())

    fun load(context: Context) {
        val all = app.passbook.data.OwnerPrefs.of(context, PREFS).all
        TagStore.load(all)   // a tag's limit and Home's pinned tag are kept in the same file; never a category's limit
        TakeHomePay.load(all)   // and the take-home pay, under its own key
        limits.value = all.filterKeys { !TagStore.ours(it) && it != TakeHomePay.KEY }.mapNotNull { (k, v) -> ((v as? Long) ?: (v as? String)?.toLongOrNull())?.takeIf { it > 0 }?.let { k.removePrefix("limit.") to it } }.toMap()
    }
    /** A category's limit follows it to its new name ([app.passbook.data.CategoryActions.rename]); one already set on the new name stands. */
    fun rename(context: Context, old: String, new: String) {
        if (old == new) return
        val p = app.passbook.data.OwnerPrefs.of(context, PREFS)
        val was = p.all["limit.$old"]?.toString() ?: return
        val e = p.edit().remove("limit.$old")
        if (!p.contains("limit.$new")) e.putString("limit.$new", was)
        e.commit(); load(context)
    }

    /** A null or zero [minor] removes the limit. */
    fun set(context: Context, key: String, minor: Long?) {
        val e = app.passbook.data.OwnerPrefs.of(context, PREFS).edit()
        if (minor == null || minor <= 0) e.remove("limit.$key") else e.putString("limit.$key", minor.toString())   // kept as text, so it travels in a backup with the other settings
        e.commit(); load(context)
        PassbookWidget.refresh(context)
    }
}

/**
 * How much of [whole] is reached, as a whole percent for words: half up, as every share in the app is, so 15.76 percent is 16.
 * But never 100 before [whole] is reached. ₹99.60 of a ₹100 limit is "99 percent used": said as 100 it is the limit reached,
 * with money still left. Nothing of nothing is 0, and so is less than nothing.
 */
internal fun percentReached(part: Long, whole: Long): Int = when {
    whole <= 0L -> 0
    part >= whole -> 100
    else -> percentHalfUp(part.coerceAtLeast(0), whole).coerceAtMost(99)
}

/** The arithmetic of a budget and of this month against last, apart from the screen so it is tested. Nothing here guesses a figure. */
object Budgets {
    /** What a limit's bar says aloud, since the bar itself says nothing to a screen reader. */
    fun usedWords(spent: Long, limit: Long): String = "${percentReached(spent, limit)} percent of the limit used"

    /**
     * [left] is negative once the limit is passed. [perDay] is what may be spent each remaining day, today included, to finish on
     * the limit. There is no "the month would end at" here: the month so far scaled to the whole month turned rent paid on the
     * 1st into thirty rents. Where the month is heading is [projection], which knows the regular payments.
     */
    data class Pace(val spent: Long, val limit: Long, val left: Long, val daysLeft: Int, val perDay: Long)

    fun pace(spent: Long, limit: Long, today: LocalDate): Pace {
        val daysLeft = YearMonth.from(today).lengthOfMonth() - today.dayOfMonth + 1
        val left = limit - spent
        return Pace(spent, limit, left, daysLeft, if (left > 0) left / daysLeft else 0)
    }

    /**
     * Where the month is heading. Rent paid on the 1st says nothing about the days after it, so regular payments are kept out of the
     * daily pace. [total] is what is [spent], plus [daysToCome] days at [perDay] (the pace so far of everything that is not a
     * regular payment), plus [dueMinor], the regular payments still expected this month. [regularPaid] is what has gone on regular
     * payments so far this month.
     */
    data class Projection(val spent: Long, val regularPaid: Long, val perDay: Long, val daysToCome: Int, val dueMinor: Long) {
        val total: Long get() = spent + perDay * daysToCome + dueMinor
    }

    fun projection(spent: Long, regularPaid: Long, regularDue: Long, today: LocalDate): Projection =
        Projection(spent, regularPaid, (spent - regularPaid).coerceAtLeast(0) / today.dayOfMonth, YearMonth.from(today).lengthOfMonth() - today.dayOfMonth, regularDue)

    /** The same, from the month's spending [rows] and the regular payments going out ([RegularPayments.of]). */
    fun projection(rows: List<Spend>, regular: List<RegularPayment>, today: LocalDate): Projection {
        val month = RegularPayments.month(regular, rows.filter { it.amountMinor > 0 }.map { it.postedAt to it.amountMinor }, YearMonth.from(today),
            back = rows.filter { it.amountMinor < 0 }.map { it.payee to -it.amountMinor })
        return projection(spent(rows), month.paidMinor, month.dueMinor, today)
    }

    /**
     * The projection in words: the figure, then one line on how it is worked out. Nothing when no day and no regular payment is
     * still to come, and nothing when it comes to nothing: with no spending yet there is no course to be on.
     */
    fun projectionWords(p: Projection): List<String> {
        if (p.total == 0L || (p.daysToCome == 0 && p.dueMinor == 0L)) return emptyList()
        val pace = "${if (p.daysToCome == 1) "1 day" else "${p.daysToCome} days"} at ${Money.plain(p.perDay)} a day"
        val due = "${Money.plain(p.dueMinor)} in regular payments still due"
        return listOf("On course for about ${Money.plain(p.total)} this month.", when {
            p.daysToCome == 0 -> "Spent so far, plus $due."
            p.dueMinor > 0 -> "Spent so far, plus $pace of day-to-day spending, plus $due."
            p.regularPaid > 0 -> "Spent so far, plus $pace of day-to-day spending. Regular payments already made are left out of that rate."
            else -> "Spent so far, plus $pace."
        })
    }

    /** One category: this month so far, last month by the same day of the month, and last month in full. */
    data class Line(val name: String, val now: Long, val byThisDayLast: Long, val lastWhole: Long, val limit: Long?)

    /** Categories with any spending in either month, the largest this month first. Uncategorised spending is one line of its own. */
    fun lines(thisMonth: List<Spend>, lastMonth: List<Spend>, today: LocalDate, limits: Map<String, Long>, zone: ZoneId = app.passbook.data.MoneyTime.zone): List<Line> {
        fun name(s: Spend) = s.category ?: UNSORTED
        // The last day of a short month stands in for later days: 31 March is compared with all of February.
        val lastLength = YearMonth.from(today).minusMonths(1).lengthOfMonth()
        val upTo = minOf(today.dayOfMonth, lastLength).let { if (today.dayOfMonth == YearMonth.from(today).lengthOfMonth()) lastLength else it }
        // Refunds are taken off their payment's category in its month (app.passbook.data.Spending). Last month by this day counts only
        // what had happened by then: a refund received this month for a payment last month is not in it.
        fun net(rows: List<Spend>) = app.passbook.data.Spending.byCategory(rows.map { it.copy(category = name(it)) }).mapKeys { it.key ?: UNSORTED }
        val now = net(thisMonth)
        val whole = net(lastMonth)
        val part = net(lastMonth.filter { Instant.ofEpochMilli(it.postedAt).atZone(zone).let { d -> d.dayOfMonth <= upTo && (it.month == null || YearMonth.from(d).toString() == it.month) } })
        return (now.keys + whole.keys).map { Line(it, now[it] ?: 0, part[it] ?: 0, whole[it] ?: 0, limits[it]) }.sortedWith(compareByDescending<Line> { it.now }.thenByDescending { it.lastWhole })
    }

    const val UNSORTED = "Not categorised"

    /**
     * A limit for each category from the last three whole months: its average, rounded up to the next ₹500 (₹100 under ₹1,000), so
     * a usual month sits inside it. Categories with nothing in those months, and uncategorised spending, get none. Largest first.
     */
    fun usualMonth(months: List<List<Spend>>): List<Pair<String, Long>> {
        if (months.isEmpty()) return emptyList()
        val sums = HashMap<String, Long>()
        months.forEach { rows -> app.passbook.data.Spending.byCategory(rows).forEach { (k, v) -> if (k != null && v > 0) sums[k] = (sums[k] ?: 0) + v } }
        fun up(minor: Long): Long { val step = if (minor < 100_000) 10_000L else 50_000L; return (minor + step - 1) / step * step }
        return sums.map { (k, v) -> k to up(v / months.size) }.filter { it.second > 0 }.sortedByDescending { it.second }
    }

    /** This month's spending, refunds taken off the payments they return. */
    fun spent(rows: List<Spend>): Long = app.passbook.data.Spending.total(rows)

    /** "₹1,200 more than by this day last month", in words, since spending is never shown in red or green. */
    fun against(now: Long, before: Long): String = when {
        // Only up to this day of the month: last month in full, said beneath, may well have something.
        before == 0L && now == 0L -> "Nothing yet, nor by this day last month"
        before == 0L -> "Nothing by this day last month"
        now == before -> "The same as by this day last month"
        now > before -> Money.plain(now - before) + " more than by this day last month"
        else -> Money.plain(before - now) + " less than by this day last month"
    }
}

/**
 * This month against a limit the owner sets, and against last month. The limit is optional: without one the page is still the
 * month-on-month comparison. Every figure is a sum of spending rows; the only projection is labelled as one.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun BudgetScreen(homeDao: HomeDao, onBack: () -> Unit, dao: app.passbook.data.PassbookDao? = null, open: (String) -> Unit = {}) {
    val c = LocalPb.current
    val context = LocalContext.current
    val today = remember { app.passbook.data.MoneyTime.today() }
    val thisKey = remember { Dates.monthKey(Dates.currentMonth()) }
    val lastKey = remember { YearMonth.from(today).minusMonths(1).toString() }
    val nowRows by remember(homeDao) { homeDao.spendRows(listOf(thisKey)) }.collectAsStateWithLifecycle(null as List<Spend>?)
    val lastRows by remember(homeDao) { homeDao.spendRows(listOf(lastKey)) }.collectAsStateWithLifecycle(null as List<Spend>?)
    val limits by BudgetStore.limits.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<String?>(null) }   // a limit key being set; BudgetStore.TOTAL for the month
    // A tag with a limit is a budget made of chosen payments: only what carries the tag counts.
    val tagLimits by TagStore.limits.collectAsStateWithLifecycle()
    val extras by TxnExtras.all.collectAsStateWithLifecycle()
    val txns by androidx.compose.runtime.produceState<List<app.passbook.data.TxnRow>?>(null, dao) { if (dao != null) dao.allTxns().collect { value = it } }
    val accounts by androidx.compose.runtime.produceState<List<app.passbook.data.Account>>(emptyList(), dao) { if (dao != null) dao.accounts().collect { value = it } }
    // The regular payments going out, as the Regular money page lists them: tracked bills and found rhythms, each once.
    val bills = rememberTrackedBills(today)
    val regular = remember(txns, bills) { val all = txns; if (all == null || bills == null) null else RegularPayments.goingOut(all, bills, today) }
    val tagBudgets = remember(tagLimits, extras, txns, accounts) {
        val all = txns ?: return@remember emptyList()
        val names = extras.values.flatMap { it.tags }.distinctBy { it.lowercase() }
        tagLimits.mapNotNull { (key, limit) ->
            val name = names.firstOrNull { it.lowercase() == key } ?: return@mapNotNull null
            val rows = app.passbook.data.TagAnalysis.input(all, Tags.byId(extras), name, Tags.outOfSpend(accounts)).rows
            Triple(name, limit, app.passbook.data.TagAnalysis.limitHistory(rows, limit, today))
        }.sortedBy { it.first.lowercase() }
    }

    // Safe to spend needs the ledger's own rows; a Budget opened without the ledger (a preview) leaves it out.
    val safe = if (dao != null) rememberSafeToSpend(dao, homeDao) else null
    var pay by remember { mutableStateOf(false) }
    // The three whole months before this one, for "Plan ahead".
    val planKeys = remember { (1..3).map { YearMonth.from(today).minusMonths(it.toLong()).toString() } }
    val planRows by remember(homeDao) { homeDao.spendRows(planKeys) }.collectAsStateWithLifecycle(null as List<Spend>?)
    val usual = remember(planRows) {
        val rows = planRows ?: return@remember emptyList()
        val zone = app.passbook.data.MoneyTime.zone
        val byMonth = planKeys.map { k -> rows.filter { (it.month ?: YearMonth.from(Instant.ofEpochMilli(it.postedAt).atZone(zone)).toString()) == k } }
        // Only months with spending read count: a month before the first email would pull every average down.
        Budgets.usualMonth(byMonth.filter { it.isNotEmpty() })
    }

    Screen(c.toneHome, "Budget", root = false, onBack = onBack) {
        val now = nowRows; val last = lastRows
        if (now == null || last == null) { pageSkeleton(); return@Screen }
        safe?.let { s -> item(key = "safe") { SafeToSpendCard(s, onChangePay = { pay = true }) } }
        // With no limit set yet, a start: last three months' usual spending as limits, each one changeable afterwards.
        if (limits.isEmpty() && usual.isNotEmpty()) item(key = "plan") {
            Card {
                T("Start from your last three months", PbType.heading)
                Gap(PbSpace.s1)
                val shown = usual.take(4)
                T("A usual month, rounded up: ${Money.plain(usual.sumOf { it.second })} in all.", PbType.body, c.inkMuted)
                Gap(PbSpace.s2)
                Column(Modifier.fillMaxWidth().readAsOne(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    shown.forEach { (name, minor) -> androidx.compose.foundation.layout.Row { T(name, PbType.body, modifier = Modifier.weight(1f), maxLines = 1); T(Money.plain(minor), PbType.bodyStrong) } }
                    if (usual.size > shown.size) T("and ${usual.size - shown.size} more", PbType.caption, c.inkMuted)
                }
                Gap(PbSpace.s3)
                PrimaryButton("Use these limits", { usual.forEach { (k, v) -> BudgetStore.set(context, k, v) }; BudgetStore.set(context, BudgetStore.TOTAL, usual.sumOf { it.second }) })
                T("Each one can be changed or removed afterwards. Nothing is ever blocked.", PbType.caption, c.inkMuted, Modifier.padding(top = PbSpace.s2))
            }
        }
        val spent = Budgets.spent(now)
        val total = limits[BudgetStore.TOTAL]
        val lines = Budgets.lines(now, last, today, limits)
        if (lines.isEmpty() && total == null) {
            item(key = "none") { EmptyState(Glyph.Chart, "Nothing spent yet", "Spending read this month and last appears here, category by category.", PbData.hues(c)[0]) { QuietButton("Set a monthly limit", { editing = BudgetStore.TOTAL }) } }
            return@Screen
        }
        // Nothing spent this month and no limit: a sentence, never a hero-sized ₹0.
        if (spent == 0L && total == null) item(key = "hero") {
            androidx.compose.foundation.layout.Column(Modifier.fillMaxWidth().readAsOne().padding(top = PbSpace.s3, bottom = PbSpace.s4), horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                Heading("Nothing spent in ${Dates.monthName(Dates.currentMonth())} yet")
                Gap(PbSpace.s1)
                T("Each category below shows last month beside it.", PbType.body, c.inkMuted)
                Gap(PbSpace.s2)
                QuietButton("Set a monthly limit", { editing = BudgetStore.TOTAL })
            }
        } else item(key = "hero") {
            PageHero(if (total == null) "Spent so far this month" else "Left this month", below = {
                if (total != null) {
                    val p = Budgets.pace(spent, total, today)
                    Gap(PbSpace.s3)
                    Meter(spent, total)
                    Gap(PbSpace.s3)
                    // Everything under the figure starts on its edge, on however many lines the text size gives it.
                    T("${Money.plain(spent)} of ${Money.plain(total)} spent", PbType.body, c.inkMuted)
                    T(if (p.left >= 0) "${Money.plain(p.perDay)} a day for the ${if (p.daysLeft == 1) "last day" else "${p.daysLeft} days left"}" else "Over the limit by ${Money.plain(-p.left)}", PbType.bodyStrong, if (p.left < 0) c.stale else c.ink)
                    // Early in the month a pace is noise. And it waits for the regular payments to be known: without them it would
                    // stretch rent paid on the 1st across every day to come.
                    if (today.dayOfMonth >= 5 && regular != null) Budgets.projectionWords(Budgets.projection(now, regular, today)).forEach {
                        T(it, PbType.caption, c.inkMuted, Modifier.fillMaxWidth().padding(top = PbSpace.s1))
                    }
                }
                Gap(PbSpace.s2)
                // Pulled out by the button's own inner padding, so its words start on the figure's edge.
                QuietButton(if (total == null) "Set a monthly limit" else "Change the limit", { editing = BudgetStore.TOTAL }, Modifier.offset(x = -PbSpace.s3))
            }) { Amount(if (total == null) spent else maxOf(total - spent, 0), PbType.amountHero, showPaise = false) }
        }
        if (lines.isEmpty()) { item(key = "none") { EmptyState(Glyph.Chart, "Nothing spent yet", "Spending read this month and last appears here, category by category.", PbData.hues(c)[0]) }; return@Screen }
        section("This month against last")
        item(key = "lines") {
            Card(padded = false) {
                lines.forEachIndexed { i, l ->
                    if (i > 0) Rule()
                    Column(Modifier.fillMaxWidth().padding(bottom = PbSpace.s3)) {
                        ValueRow(l.name, Budgets.against(l.now, l.byThisDayLast), Modifier.padding(0.dp), onClick = { editing = l.name },
                            trailing = { Amount(l.now, PbType.rowAmount, showPaise = false) })
                        // What sits under the row (the meter, what is left, last month) is read together, as the second half of the line.
                        Column(Modifier.fillMaxWidth().readAsOne()) {
                            if (l.limit != null) {
                                Box(Modifier.padding(horizontal = PbSpace.s4)) { Meter(l.now, l.limit) }
                                T(if (l.now <= l.limit) "${Money.plain(l.limit - l.now)} left of ${Money.plain(l.limit)}" else "Over ${Money.plain(l.limit)} by ${Money.plain(l.now - l.limit)}", PbType.caption, if (l.now > l.limit) c.stale else c.inkMuted, Modifier.padding(start = PbSpace.s4, end = PbSpace.s4, top = PbSpace.s1))
                            }
                            T("Last month in full: ${Money.plain(l.lastWhole)}", PbType.caption, c.inkFaint, Modifier.padding(horizontal = PbSpace.s4))
                        }
                    }
                }
            }
        }
        if (tagBudgets.isNotEmpty()) {
            section("Tags with a limit")
            tagBudgets.forEach { (name, limit, history) -> item(key = "tagbudget-${name.lowercase()}") { TagBudgetCard(name, limit, history, today) { open("tag/" + android.net.Uri.encode(name)) } } }
        }
        item(key = "note") { T("Tap a category to give it a limit of its own. Transfers, card payments and investments are not spending and are left out." +
            " A tag's limit counts only the payments you tagged; set one on the tag's page.", PbType.caption, c.inkMuted) }
    }

    if (pay && safe != null) TakeHomePaySheet(safe) { pay = false }

    editing?.let { key ->
        var draft by remember(key) { mutableStateOf(limits[key]?.let { (it / 100).toString() }.orEmpty()) }
        PbSheet(onDismissRequest = { editing = null }, containerColor = c.surface, contentColor = c.ink) {
            SheetForm(actions = {
                PrimaryButton("Save", { BudgetStore.set(context, key, draft.toLongOrNull()?.times(100)); editing = null }, enabled = draft.isNotEmpty())
                if (limits[key] != null) QuietButton("Remove this limit", { BudgetStore.set(context, key, null); editing = null }, danger = true)
            }) {
                Heading(if (key == BudgetStore.TOTAL) "Monthly limit" else "Limit for $key")
                T("In rupees, for each calendar month. It is only a line to measure against; nothing is blocked.", PbType.caption, c.inkMuted)
                EntryField(draft, { draft = it.filter(Char::isDigit).take(9) }, "Rupees a month", number = true)
            }
        }
    }
}

/** How much of a limit is used. It fills to the limit and no further; passing it changes the colour and the words beside it say by how much. */
@Composable
private fun Meter(spent: Long, limit: Long) {
    val c = LocalPb.current
    val share = if (limit <= 0) 0f else (spent.toFloat() / limit).coerceIn(0f, 1f)
    Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(c.surfaceRaised).semantics { contentDescription = Budgets.usedWords(spent, limit) }) {
        Box(Modifier.fillMaxWidth(share).fillMaxHeight().clip(CircleShape).background(if (spent > limit) c.stale else c.accent))
    }
}

/** A tag's limit, treated as the category limits are: this month's meter and what is left, then the months before against the same limit. */
@Composable
private fun TagBudgetCard(name: String, limit: Long, history: List<app.passbook.data.TagAnalysis.LimitMonth>, today: LocalDate, onClick: () -> Unit) {
    val c = LocalPb.current
    val now = history.firstOrNull { it.partial }?.spentMinor ?: 0L
    Card(onClick = onClick) {
        androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            TagBadge(name, 28.dp)
            T(name, PbType.heading, modifier = Modifier.weight(1f), maxLines = 1)
            Amount(now, PbType.rowAmount, showPaise = false)
        }
        Gap(PbSpace.s2)
        Meter(now, limit)
        val p = Budgets.pace(now, limit, today)
        T(if (now <= limit) "${Money.plain(limit - now)} left of ${Money.plain(limit)} · ${Money.plain(p.perDay)} a day" else "Over ${Money.plain(limit)} by ${Money.plain(now - limit)}", PbType.caption, if (now > limit) c.stale else c.inkMuted, Modifier.padding(top = PbSpace.s1))
        val past = history.filter { !it.partial }
        if (past.isNotEmpty()) {
            Gap(PbSpace.s2); Rule(); Gap(PbSpace.s1)
            past.forEach { m ->
                androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    T(m.month.format(java.time.format.DateTimeFormatter.ofPattern("MMM yyyy", java.util.Locale.ENGLISH)), PbType.caption, c.inkMuted, Modifier.weight(1f), maxLines = 1)
                    Amount(m.spentMinor, PbType.caption.copy(fontFeatureSettings = "tnum"), showPaise = false)
                    T(if (m.overMinor > 0) "  over by ${Money.plain(m.overMinor)}" else "  ${Money.plain(-m.overMinor)} under", PbType.caption.copy(fontFeatureSettings = "tnum"), if (m.overMinor > 0) c.stale else c.inkMuted, maxLines = 1)
                }
            }
            T("Earlier months are set against today's limit.", PbType.caption, c.inkFaint)
        }
    }
}
