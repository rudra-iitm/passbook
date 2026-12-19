package app.passbook.ui

import app.passbook.data.MoneyTime
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.passbook.backup.BackupFormat
import app.passbook.data.PassbookDao
import app.passbook.bills.RegularPayments
import app.passbook.data.Recurring
import app.passbook.data.TaxYear
import app.passbook.data.TxnRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val dayMonthYear: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

/**
 * What the owner adds to a transaction: a note, tags, and a share of it someone else owes. Kept by the transaction's lasting id,
 * so it stays with the transaction when the ledger is rebuilt. Stored on the phone and carried in backups with the profile.
 */
object TxnExtras {
    private const val PREFS = "passbook-extras"
    /** [title]: what the payment was for, in the owner's words ("Cab", "Hair oil"); shown as the row's name when the list is by purpose. */
    data class Extra(val note: String = "", val tags: List<String> = emptyList(), val owedBy: String = "", val owedMinor: Long = 0, val settled: Boolean = false, val title: String = "") {
        val owing: Boolean get() = owedMinor > 0 && !settled
        val empty: Boolean get() = note.isEmpty() && tags.isEmpty() && owedMinor <= 0 && owedBy.isEmpty() && title.isEmpty()   // a name typed before its amount is kept
    }
    val all = MutableStateFlow<Map<Long, Extra>>(emptyMap())

    // Fields are separated by a tab, which every XML reader accepts. Entries written earlier used the unit-separator character,
    // which is not strictly legal in the settings file's format; those are still read.
    // A title is a sixth field, written only when there is one, so an entry without a title reads exactly as before and an older
    // copy of the app still reads every entry that has none.
    internal fun encode(e: Extra): String = (listOf(e.note, e.tags.joinToString(","), e.owedBy, e.owedMinor.toString(), if (e.settled) "1" else "0") + listOfNotNull(e.title.takeIf { it.isNotEmpty() }))
        .joinToString("\t") { it.replace("\t", " ").replace("\u001F", " ") }
    internal fun decode(text: String): Extra? = text.split(if ('\u001F' in text) "\u001F" else "\t").takeIf { it.size == 5 || it.size == 6 }?.let { p -> Extra(p[0], p[1].split(",").filter { it.isNotBlank() }, p[2], p[3].toLongOrNull() ?: 0, p[4] == "1", p.getOrNull(5).orEmpty()) }
    /** A title as it is kept: spaces tidied, at most 32 letters. */
    fun title(text: String): String = text.trim().replace(Regex("\\s+"), " ").take(32)

    /** What changes when [ids] are all given [title] (an empty one clears it). Only the entries that change. Pure. */
    internal fun titled(current: Map<Long, Extra>, ids: Collection<Long>, title: String): Map<Long, Extra> {
        val t = title(title)
        return ids.distinct().mapNotNull { id -> val x = current[id] ?: Extra(); if (x.title == t) null else id to x.copy(title = t) }.toMap()
    }
    fun setTitle(context: Context, ids: Collection<Long>, title: String): Int = titled(all.value, ids, title).also { write(context, it) }.size

    /**
     * Titles to offer for a transaction: first the ones its own payee has had (newest first), then every title used, the most used first.
     * [payeeOf] gives a transaction id's payee. Pure.
     */
    fun titleSuggestions(current: Map<Long, Extra>, payee: String?, payeeOf: (Long) -> String?, typed: String = ""): List<String> {
        val used = current.filter { it.value.title.isNotEmpty() }
        val mine = if (payee == null) emptyList() else used.filter { (id, _) -> payeeOf(id)?.equals(payee, true) == true }.entries.sortedByDescending { it.key }.map { it.value.title }
        val byUse = used.values.groupingBy { it.title.lowercase() }.eachCount().entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { e -> used.values.first { it.title.lowercase() == e.key }.title }
        val q = typed.trim().lowercase()
        return (mine + byUse).distinctBy { it.lowercase() }.filter { q.isEmpty() || (it.lowercase().contains(q) && !it.equals(typed.trim(), true)) }
    }
    /** One tag as it is kept: a leading # dropped, spaces tidied, at most 24 letters. A tag may be several words ("Goa trip"). */
    fun tag(text: String): String = text.trim().removePrefix("#").replace(Regex("\\s+"), " ").replace(",", " ").trim().take(24)
    /** Tags as typed in one line, separated by commas. The same tag in another case is the same tag; the first spelling is kept. */
    fun tags(text: String): List<String> = text.split(',', '\n').map(::tag).filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.take(8)
    /** The tag a bookmark is kept under, so bookmarked transactions are one more group and need nothing of their own. */
    const val BOOKMARK = "Bookmarked"

    /** Adds or removes [name] on one transaction, leaving its note and anything owed as they are. */
    fun toggle(context: Context, id: Long, name: String) {
        val t = tag(name); if (t.isEmpty()) return
        val x = all.value[id] ?: Extra()
        set(context, id, x.copy(tags = if (x.tags.any { it.equals(t, true) }) x.tags.filterNot { it.equals(t, true) } else (x.tags + t).take(8)))
    }

    /**
     * What changes when [name] is put on ([add]) or taken off every one of [ids]: only the entries that change. A transaction that has it
     * already keeps its spelling; one with eight tags already is left as it is. Pure, so it is tested.
     */
    internal fun tagged(current: Map<Long, Extra>, ids: Collection<Long>, name: String, add: Boolean): Map<Long, Extra> {
        val t = tag(name); if (t.isEmpty()) return emptyMap()
        return ids.distinct().mapNotNull { id ->
            val x = current[id] ?: Extra()
            val has = x.tags.any { it.equals(t, true) }
            when {
                add && !has && x.tags.size < 8 -> id to x.copy(tags = x.tags + t)
                !add && has -> id to x.copy(tags = x.tags.filterNot { it.equals(t, true) })
                else -> null
            }
        }.toMap()
    }

    /** Puts [name] on, or takes it off, many transactions at once, in one write. Returns how many changed. */
    fun tagAll(context: Context, ids: Collection<Long>, name: String, add: Boolean): Int = tagged(all.value, ids, name, add).also { write(context, it) }.size

    /**
     * Every transaction tagged [old] given [new] instead; an empty [new] takes the tag off. When [new] is a tag already in use this is a
     * merge: a transaction carrying both keeps one. Only the entries that change. Pure.
     */
    internal fun renamed(current: Map<Long, Extra>, old: String, new: String): Map<Long, Extra> {
        val to = tag(new)
        return current.filter { (_, x) -> x.tags.any { it.equals(old, true) } }.mapValues { (_, x) ->
            val rest = x.tags.filterNot { it.equals(old, true) }
            x.copy(tags = if (to.isEmpty()) rest else (rest + to).distinctBy { it.lowercase() })
        }
    }

    /** Gives every transaction tagged [old] the tag [new] instead; an empty [new] removes the tag everywhere. One write, however many. */
    fun rename(context: Context, old: String, new: String) = write(context, renamed(all.value, old, new))

    private fun write(context: Context, changes: Map<Long, Extra>) {
        if (changes.isEmpty()) return
        val e = app.passbook.data.OwnerPrefs.of(context, PREFS).edit()
        changes.forEach { (id, x) -> if (x.empty) e.remove(id.toString()) else e.putString(id.toString(), encode(x)) }
        e.apply(); all.value = all.value.toMutableMap().apply { changes.forEach { (id, x) -> if (x.empty) remove(id) else put(id, x) } }
    }

    fun load(context: Context) {
        all.value = app.passbook.data.OwnerPrefs.of(context, PREFS).all.mapNotNull { (k, v) -> val id = k.toLongOrNull(); val e = (v as? String)?.let(::decode); if (id != null && e != null) id to e else null }.toMap()
    }
    fun set(context: Context, id: Long, extra: Extra) {
        val e = app.passbook.data.OwnerPrefs.of(context, PREFS).edit()
        if (extra.empty) e.remove(id.toString()) else e.putString(id.toString(), encode(extra))
        e.apply(); load(context)
    }
}

/** Savings targets. Each is measured against the balance of the accounts it names, so nothing has to be typed in as it grows. */
object GoalStore {
    private const val PREFS = "passbook-goals"
    /**
     * [accountId] 0 means every bank account together. [savedMinor] is what the owner says is already put by for this goal;
     * null leaves it to be worked out from the balance (see [allocate]).
     */
    data class Goal(
        val id: Long, val name: String, val targetMinor: Long, val by: LocalDate, val accountId: Long, val savedMinor: Long? = null,
        /** Funds and shares set aside for it, by [HoldingKey]; and the SIPs, by scheme, that pay into it ([GoalMoney]). */
        val holdings: Set<String> = emptySet(), val sips: Set<String> = emptySet(),
    ) {
        /** Draws on a bank balance: [accountId] 0 for every bank account together, or one account's id. [NO_BANK] draws on none. */
        val usesBank: Boolean get() = accountId != NO_BANK
    }
    /** A goal paid for by funds, SIPs or money kept elsewhere only, with no bank balance shared into it. */
    const val NO_BANK = -1L
    data class Progress(val haveMinor: Long, val leftMinor: Long, val share: Float, val monthsLeft: Int, val perMonthMinor: Long, val reached: Boolean)
    val goals = MutableStateFlow<List<Goal>>(emptyList())

    fun load(context: Context) {
        goals.value = app.passbook.data.OwnerPrefs.of(context, PREFS).all.mapNotNull { (k, v) ->
            val p = (v as? String)?.split("\t") ?: return@mapNotNull null
            runCatching { Goal(k.toLong(), p[0], p[1].toLong(), LocalDate.ofEpochDay(p[2].toLong()), p[3].toLong(), p.getOrNull(4)?.toLongOrNull(), keys(p, 5), keys(p, 6)) }.getOrNull()
        }.sortedBy { it.by }
    }
    fun save(context: Context, g: Goal) { app.passbook.data.OwnerPrefs.of(context, PREFS).edit().putString(g.id.toString(), encode(g)).apply(); load(context) }

    /**
     * One goal as it is kept: name, target, date, account and the amount kept elsewhere, by tabs; then, only when there are any, the
     * funds and the SIPs set aside for it, each a comma list of URL-encoded keys. A goal with neither reads as it always did.
     */
    internal fun encode(g: Goal): String {
        val head = listOf(g.name.replace("\t", " "), g.targetMinor, g.by.toEpochDay(), g.accountId, g.savedMinor ?: "").joinToString("\t")
        if (g.holdings.isEmpty() && g.sips.isEmpty()) return head
        fun list(s: Set<String>) = s.sorted().joinToString(",") { java.net.URLEncoder.encode(it, "UTF-8") }
        return head + "\t" + list(g.holdings) + "\t" + list(g.sips)
    }
    private fun keys(p: List<String>, i: Int): Set<String> =
        p.getOrNull(i).orEmpty().split(",").filter { it.isNotBlank() }.map { java.net.URLDecoder.decode(it, "UTF-8") }.toSet()
    fun remove(context: Context, id: Long) { app.passbook.data.OwnerPrefs.of(context, PREFS).edit().remove(id.toString()).apply(); load(context) }

    /**
     * How much of the money in the bank counts towards each goal. The same rupee is never counted twice: goals are filled in
     * the order they fall due, each taking what it needs from what the earlier ones left. A goal with an amount the owner
     * typed in uses that amount, and it too comes out of what is left for the others.
     * [balance] gives the balance of an account id, with 0 for all bank accounts together. Goals tied to one account draw on
     * that account; the rest draw on the total, less what the tied goals took.
     * Returns each goal's id with what is set against it.
     */
    fun allocate(goals: List<Goal>, balance: (Long) -> Long): Map<Long, Long> {
        val out = HashMap<Long, Long>()
        val pools = HashMap<Long, Long>()
        var total = balance(0L).coerceAtLeast(0)
        for (g in goals.sortedWith(compareBy<Goal> { it.by }.thenBy { it.id })) {
            val pool = if (g.accountId == 0L) total else minOf(pools.getOrPut(g.accountId) { balance(g.accountId).coerceAtLeast(0) }, total)
            val have = g.savedMinor?.coerceAtLeast(0) ?: minOf(g.targetMinor, pool)
            val taken = minOf(have, pool)
            if (g.accountId != 0L) pools[g.accountId] = pool - taken
            total -= minOf(taken, total)
            out[g.id] = have
        }
        return out
    }

    /** How a goal stands with [haveMinor] in its accounts today. What is needed each month spreads the rest over the months left, this one included. */
    fun progress(g: Goal, haveMinor: Long, today: LocalDate): Progress {
        val left = (g.targetMinor - haveMinor).coerceAtLeast(0)
        val months = (java.time.temporal.ChronoUnit.MONTHS.between(today.withDayOfMonth(1), g.by.withDayOfMonth(1)).toInt() + 1).coerceAtLeast(1)
        return Progress(haveMinor, left, if (g.targetMinor <= 0) 0f else (haveMinor.toFloat() / g.targetMinor).coerceIn(0f, 1f), months, left / months, left == 0L)
    }

    /**
     * What a goal's card says about where it stands: the [figure] beside the amounts, the [line] under them, whether the goal is
     * [done] (drawn as a gain) and whether its date has passed with money still to find ([late]).
     */
    data class Words(val figure: String, val line: String, val done: Boolean, val late: Boolean)

    /**
     * A goal's words. Pure. A goal the bank balance covers is not called done: the balance is shared out across goals, not set
     * aside for them, so a goal made today can be covered at once without a rupee saved for it, and stops being covered when the
     * balance falls. Only an amount the owner entered as saved is counted as saved.
     */
    fun words(g: Goal, p: Progress, today: LocalDate): Words {
        // Half up like every share in the app, and never 100 before the goal is reached ([percentReached]).
        val percent = "${percentReached(p.haveMinor, g.targetMinor)}%"
        val covered = p.reached
        return when {
            covered && g.savedMinor == null -> Words("Covered", "Your bank balance covers this today. The money is not set aside, so this can change when you spend.", done = false, late = false)
            covered -> Words(percent, "Saved in full, by the amount you entered.", done = true, late = false)
            g.by.isBefore(today) -> Words(percent, "The date has passed with ${Money.plain(p.leftMinor)} to go.", done = false, late = true)
            else -> Words(percent, "${Money.plain(p.leftMinor)} to go: ${Money.plain(p.perMonthMinor)} a month for ${p.monthsLeft} month${if (p.monthsLeft == 1) "" else "s"}.", done = false, late = false)
        }
    }

    /** An account as a goal names it, "Kaveri Bank ··4821": the bank, then the last digits masked the one way every page masks them. */
    fun accountWords(bank: String, masked: String): String = listOf(bank.trim(), Masked.digits(masked)).filter { it.isNotEmpty() }.joinToString(" ")
}

/** Transactions as a spreadsheet anyone can open: one row each, amounts in rupees with a sign. */
object TxnCsv {
    fun of(rows: List<TxnRow>, extras: Map<Long, TxnExtras.Extra> = emptyMap()): String = BackupFormat.csv(
        listOf("date", "account", "payee", "amount_rupees", "category", "in_statement", "note", "tags", "counted"),
        rows.map { r -> val x = extras[r.id]; listOf(Dates.shortDateTime(r.postedAt), r.accountLabel, r.payee.orEmpty(), java.math.BigDecimal(r.amountMinor).movePointLeft(2).toPlainString(), r.categoryName.orEmpty(), if (r.inStatement) "yes" else "no", x?.note.orEmpty(), x?.tags?.joinToString(" ").orEmpty(), if (r.excluded) "no" else "yes") })
}

@Composable
private fun Bar(share: Float, over: Boolean = false) {
    val c = LocalPb.current
    Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(c.surfaceRaised)) { Box(Modifier.fillMaxWidth(share.coerceIn(0f, 1f)).fillMaxHeight().clip(CircleShape).background(if (over) c.stale else c.accent)) }
}

/**
 * Subscriptions and other regular payments with what each costs a year, and regular income with when the next is expected. The
 * payments going out are the bills the owner tracks and the rhythms found in past payments, each once ([RegularPayments.of]).
 * With [openBill] a tracked bill's line opens that bill.
 */
@Composable
fun RecurringScreen(dao: PassbookDao, onBack: () -> Unit, openBill: ((Long) -> Unit)? = null) {
    val c = LocalPb.current
    val rows by remember(dao) { dao.allTxns() }.collectAsStateWithLifecycle(null as List<TxnRow>?)
    val today = remember { MoneyTime.today() }
    val bills = rememberTrackedBills(today)
    Screen(c.toneHome, "Regular money", root = false, onBack = onBack) {
        val all = rows
        if (all == null || bills == null) { pageSkeleton(); return@Screen }
        val out = RegularPayments.goingOut(all, bills, today)
        val inn = Recurring.find(all, outgoing = false, today = today, amountSlack = 0.25)
        if (out.isEmpty() && inn.isEmpty()) { item(key = "none") { EmptyState(Glyph.Clock, "Nothing regular found yet", "A bill you track appears here, and so does a payee paid or paying at least three times, at a steady gap and amount.", PbData.hues(c)[0]) }; return@Screen }
        if (inn.isNotEmpty()) {
            section("Regular income")
            item(key = "in") { Card(padded = false) { inn.forEachIndexed { i, s -> if (i > 0) Rule(); SeriesRow(s, income = true) } } }
        }
        if (out.isNotEmpty()) {
            section("Subscriptions and regular payments")
            // Only payments with a named rhythm are annualised; an irregular one is left out of the total rather than guessed at.
            if (out.any { it.yearlyMinor != null }) item(key = "year") { T("Together these come to about ${Money.plain(RegularPayments.yearlyTotal(out))} a year at their usual amounts" + (if (out.any { it.yearlyMinor == null && it.series?.rhythmKnown == true }) ", leaving out the irregular ones." else "."), PbType.caption, c.inkMuted) }
            item(key = "out") {
                Card(padded = false) {
                    out.forEachIndexed { i, r ->
                        if (i > 0) Rule()
                        val bill = r.bill
                        if (bill != null) TrackedRow(bill, r.yearlyMinor, today, openBill) else r.series?.let { SeriesRow(it, income = false) }
                    }
                }
            }
        }
        item(key = "note") { T("A bill you track is listed as you set it up, once. The rest are found from the dates and amounts of past payments, and from the bank's own word that a payment was an autopay. Otherwise a payee seen fewer than three times, or at an uneven gap, is not listed.", PbType.caption, c.inkMuted) }
    }
}

/** A bill the owner tracks, among the regular payments: what it costs a year at the amount expected, and where it stands. */
@Composable
private fun TrackedRow(s: app.passbook.bills.BillState, yearlyMinor: Long?, today: LocalDate, openBill: ((Long) -> Unit)?) {
    val c = LocalPb.current
    val open: (() -> Unit)? = if (openBill == null) null else ({ openBill(s.bill.id) })
    ValueRow(brandAlias(s.bill.name) ?: s.bill.name, RegularPayments.trackedWords(s, today), onClick = open,
        subtitleColor = if (s.status == app.passbook.bills.BillStatus.Overdue) c.stale else null, leading = { Logo(Brands.merchant(s.bill.name), fallback = s.bill.name) },
        trailing = { if (yearlyMinor != null) Column(horizontalAlignment = androidx.compose.ui.Alignment.End) { Amount(yearlyMinor, PbType.rowAmount, showPaise = false); T("a year", PbType.caption, c.inkMuted) } })
}

@Composable
private fun SeriesRow(s: Recurring.Series, income: Boolean) {
    val c = LocalPb.current
    // An autopay seen only once or twice is listed for what it is, with no rhythm or yearly cost claimed for it.
    if (!s.rhythmKnown) {
        ValueRow(brandAlias(s.name) ?: s.name, "Autopay · ${s.count} payments read · last on ${Dates.dayMonth(s.lastAt)}", leading = { Logo(Brands.merchant(s.name), fallback = s.name) },
            trailing = { Column(horizontalAlignment = androidx.compose.ui.Alignment.End) { Amount(s.typicalMinor, PbType.rowAmount, showPaise = false); T("last time", PbType.caption, c.inkMuted) } })
        return
    }
    val yearly = s.yearlyMinor
    // A steady gap that fits no named rhythm is shown as irregular, at its usual amount, with no yearly figure and no due date.
    if (yearly == null) {
        ValueRow(brandAlias(s.name) ?: s.name, (if (s.autopay) "Autopay · " else "") + "${Money.plain(s.typicalMinor)} · irregular · last ${if (income) "received" else "paid"} ${Dates.dayMonth(s.lastAt)}", leading = { Logo(Brands.merchant(s.name), fallback = s.name) },
            trailing = { Column(horizontalAlignment = androidx.compose.ui.Alignment.End) { Amount(s.typicalMinor, PbType.rowAmount, showPaise = false); T("each time", PbType.caption, c.inkMuted) } })
        return
    }
    ValueRow(brandAlias(s.name) ?: s.name,
        (if (s.autopay) "Autopay · " else "") + "${Money.plain(s.typicalMinor)} ${Recurring.rhythm(s.everyDays)} · " + (if (s.late) (if (income) "expected ${s.nextDue.format(dayMonthYear)}, not seen" else "last paid ${Dates.dayMonth(s.lastAt)}, none since") else "next about ${(if (income) s.nextDue else RegularPayments.nextDue(s)).format(dayMonthYear)}"),
        subtitleColor = if (s.late) c.stale else null, leading = { Logo(Brands.merchant(s.name), fallback = s.name) },
        trailing = { Column(horizontalAlignment = androidx.compose.ui.Alignment.End) { Amount(yearly, PbType.rowAmount, showPaise = false); T("a year", PbType.caption, c.inkMuted) } })
}

/**
 * Savings targets, each paid for by what the owner sets aside for it: funds and shares at their latest price, the SIPs that pay
 * into it, a bank balance shared with goals due earlier, and money kept where Passbook cannot see it ([GoalMoney]).
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun GoalsScreen(dao: PassbookDao, onBack: () -> Unit) {
    val c = LocalPb.current
    val context = LocalContext.current
    val accounts by remember(dao) { dao.accounts() }.collectAsStateWithLifecycle(emptyList())
    val goals by GoalStore.goals.collectAsStateWithLifecycle()
    val today = remember { MoneyTime.today() }
    var editing by remember { mutableStateOf<GoalStore.Goal?>(null) }
    val banks = accounts.filter { it.kind == "bank" }
    val money = rememberGoalMoney(dao, goals)
    fun bankWords(g: GoalStore.Goal) = if (g.accountId == 0L) "your bank balance" else banks.firstOrNull { it.id == g.accountId }?.let { GoalStore.accountWords(bankOf(it), it.masked) } ?: "an account no longer listed"

    Screen(c.toneHome, "Goals", root = false, onBack = onBack, trailing = {
        IconAction(Glyph.Plus, "Add a goal", { editing = GoalStore.Goal(System.currentTimeMillis(), "", 0, today.plusMonths(12), 0) })
    }) {
        if (goals.isEmpty()) { item(key = "none") { EmptyState(Glyph.Target, "No goals yet", GoalMoney.EMPTY, PbData.hues(c)[0]) }; return@Screen }
        if (money == null) { pageSkeleton(); return@Screen }
        val good = goals.count { money.courses[it.id]?.state.let { s -> s == GoalMoney.State.Reached || s == GoalMoney.State.OnCourse } }
        item(key = "sum") { T(if (goals.size == 1) (if (good == 1) "On course or reached" else "1 goal") else "$good of ${goals.size} on course or reached", PbType.body, c.inkMuted, Modifier.padding(start = PbSpace.s1, bottom = PbSpace.s1)) }
        goals.forEach { g ->
            item(key = "goal-${g.id}") {
                val f = money.funding.getValue(g.id); val course = money.courses.getValue(g.id)
                val look = course.state == GoalMoney.State.Late || course.state == GoalMoney.State.Look
                Card(onClick = { editing = g }) {
                    Row { T(g.name, PbType.heading, modifier = Modifier.weight(1f)); T("by " + g.by.format(dayMonthYear), PbType.caption, c.inkMuted) }
                    Gap(PbSpace.s2)
                    Bar(if (g.targetMinor <= 0) 0f else (f.totalMinor.toFloat() / g.targetMinor).coerceIn(0f, 1f))
                    Gap(PbSpace.s2)
                    Row {
                        T("${Money.plain(f.totalMinor)} of ${Money.plain(g.targetMinor)}", PbType.body, modifier = Modifier.weight(1f))
                        T(GoalMoney.figure(g, f, course), PbType.bodyStrong, if (course.state == GoalMoney.State.Reached && f.fromBankMinor == 0L) c.gain else c.ink)
                    }
                    T(GoalMoney.line(g, f, course, today), PbType.caption, if (look) c.stale else c.inkMuted)
                    GoalMoney.from(g, course.sipMonthlyMinor, bankWords(g))?.let { T(it, PbType.caption, c.inkFaint) }
                }
            }
        }
        item(key = "note") { T(GoalMoney.ABOUT, PbType.caption, c.inkMuted) }
    }

    editing?.let { g ->
        var name by remember(g.id) { mutableStateOf(g.name) }
        var amount by remember(g.id) { mutableStateOf(if (g.targetMinor > 0) (g.targetMinor / 100).toString() else "") }
        var months by remember(g.id) { mutableStateOf(java.time.temporal.ChronoUnit.MONTHS.between(today, g.by).toInt().coerceIn(1, 120).toString()) }
        var account by remember(g.id) { mutableStateOf(if (g.usesBank) g.accountId else 0L) }
        var bank by remember(g.id) { mutableStateOf(g.usesBank) }
        var saved by remember(g.id) { mutableStateOf(g.savedMinor?.let { (it / 100).toString() }.orEmpty()) }
        var holdings by remember(g.id) { mutableStateOf(g.holdings) }
        var sips by remember(g.id) { mutableStateOf(g.sips) }
        // Opens all the way, so Save is on screen from the start rather than below a half-open sheet.
        PbSheet(onDismissRequest = { editing = null }, containerColor = c.surface, contentColor = c.ink,
            sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            val ok = name.isNotBlank() && (amount.toLongOrNull() ?: 0) > 0 && (months.toIntOrNull() ?: 0) > 0
            // Save stays above the keyboard while the fields are typed in.
            SheetForm(actions = {
                PrimaryButton("Save", {
                    GoalStore.save(context, g.copy(name = name.trim(), targetMinor = amount.toLong() * 100, by = today.plusMonths(months.toLong()),
                        accountId = if (bank) account else GoalStore.NO_BANK, savedMinor = saved.toLongOrNull()?.times(100), holdings = holdings, sips = sips))
                    editing = null
                }, enabled = ok)
                if (goals.any { it.id == g.id }) QuietButton("Remove this goal", { GoalStore.remove(context, g.id); editing = null }, danger = true)
            }) {
                Heading("Goal")
                EntryField(name, { name = it.take(40) }, "What it is for")
                EntryField(amount, { amount = it.filter(Char::isDigit).take(10) }, "Amount in rupees", number = true)
                EntryField(months, { months = it.filter(Char::isDigit).take(3) }, "Months from now", number = true)
                Gap(PbSpace.s2)
                T("Money for this goal", PbType.section)
                // Funds and SIPs already named but no longer found are kept in the list, so they can be taken off.
                val held = money?.held.orEmpty()
                val heldShown = held.map { it.key to (it.name to Money.plain(it.valueMinor)) } + (holdings - held.map { it.key }.toSet()).map { it to ((HoldingKey.scheme(it) ?: "A holding no longer listed") to "Not in your latest statement") }
                if (heldShown.isNotEmpty()) { T("Funds and shares", PbType.bodyStrong); PickList(heldShown, holdings) { k, on -> holdings = if (on) holdings + k else holdings - k } }
                val found = money?.sips.orEmpty()
                val sipShown = found.map { it.scheme to (it.scheme to (Money.plain(it.monthlyMinor) + " a month" + if (it.stopped) " · looks stopped" else "")) } + (sips - found.map { it.scheme }.toSet()).map { it to (it to "No longer found in your purchases") }
                if (sipShown.isNotEmpty()) { T("SIPs that pay into it", PbType.bodyStrong); PickList(sipShown, sips) { k, on -> sips = if (on) sips + k else sips - k } }
                ToggleRow("Bank balance, shared with goals due earlier", bank, { bank = it })
                // Wraps rather than running off the sheet's edge with no sign there is more.
                @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                if (bank && banks.size > 1) androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                    ChoiceChip("All accounts", account == 0L, { account = 0 })
                    banks.take(3).forEach { a -> ChoiceChip(GoalStore.accountWords(bankOf(a), a.masked), account == a.id, { account = a.id }) }
                }
                EntryField(saved, { saved = it.filter(Char::isDigit).take(10) }, "Kept elsewhere, in rupees (optional)", number = true)
                T("For money Passbook cannot see, like cash or an FD. It is added to the rest.", PbType.caption, c.inkMuted)
            }
        }
    }
}

/**
 * Things to tick, one row each: a name that may be long (a fund's full name) over a short caption (its value). Each row is a
 * checkbox to a screen reader. [items] is key to (name, caption).
 */
@Composable
private fun PickList(items: List<Pair<String, Pair<String, String>>>, picked: Set<String>, onToggle: (String, Boolean) -> Unit) {
    val c = LocalPb.current
    Column(Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(PbRadius.lg)).background(c.surfaceRaised)) {
        items.forEachIndexed { i, (key, words) ->
            val on = key in picked
            if (i > 0) Rule()
            Row(Modifier.fillMaxWidth().toggleable(on, role = androidx.compose.ui.semantics.Role.Checkbox) { onToggle(key, it) }.heightIn(min = 56.dp).padding(horizontal = PbSpace.s4, vertical = PbSpace.s2),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
                Column(Modifier.weight(1f)) { T(words.first, PbType.body, maxLines = 2); T(words.second, PbType.caption, c.inkMuted, maxLines = 1) }
                Box(Modifier.size(24.dp).clip(androidx.compose.foundation.shape.CircleShape).background(if (on) c.accent else Color.Transparent)
                    .border(1.5.dp, if (on) Color.Transparent else c.borderControl, androidx.compose.foundation.shape.CircleShape), contentAlignment = androidx.compose.ui.Alignment.Center) {
                    if (on) LineIcon(Glyph.Check, c.bg, 16.dp, Modifier.unspoken())
                }
            }
        }
    }
}

/**
 * This financial year and the one before, to choose between. A chip reads "2025-26": two of the long label did not fit side by
 * side, and the second was cut at the screen's edge. The chip still says the months, and they are written out underneath for the
 * year chosen. The chips wrap, so neither is cut at any text size.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun TaxYearChoice(thisYear: Int, year: Int, onPick: (Int) -> Unit) {
    val c = LocalPb.current
    Column(verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
        androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
            listOf(thisYear, thisYear - 1).forEach { y -> ChoiceChip(TaxYear.short(y), y == year, { onPick(y) }, says = TaxYear.label(y)) }
        }
        // Drawn only: the chip chosen has just said the same words.
        T(TaxYear.label(year), PbType.caption, c.inkMuted, Modifier.unspoken())
    }
}

/** Totals for a financial year that are often needed at tax time, with the rows behind them as a spreadsheet. Sums only. */
@Composable
fun TaxScreen(dao: PassbookDao, onBack: () -> Unit) {
    val c = LocalPb.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val rows by remember(dao) { dao.allTxns() }.collectAsStateWithLifecycle(null as List<TxnRow>?)
    val buys by remember(dao) { dao.fundBuys() }.collectAsStateWithLifecycle(emptyList())
    val thisYear = remember { TaxYear.of(MoneyTime.today()) }
    var year by rememberSaveable { mutableStateOf(thisYear) }
    var said by remember { mutableStateOf<String?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val mine = rows.orEmpty().filter { TaxYear.of(java.time.Instant.ofEpochMilli(it.postedAt).atZone(MoneyTime.zone).toLocalDate()) == year }
        scope.launch {
            said = try { withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(TxnCsv.of(mine, TxnExtras.all.value).toByteArray()) } }; "Saved ${mine.size} transactions." }
            catch (e: Exception) { "The file could not be written." }
        }
    }
    Screen(c.toneNeutral, "Tax year", root = false, onBack = onBack) {
        val all = rows
        if (all == null) { pageSkeleton(); return@Screen }
        item(key = "year") { TaxYearChoice(thisYear, year) { year = it } }
        val lines = TaxYear.lines(all, buys, year)
        item(key = "lines") {
            Card(padded = false) {
                lines.forEachIndexed { i, l ->
                    if (i > 0) Rule()
                    // The caption goes below the title at its full length: as the row's second line it is cut at two lines, which at
                    // large text lost the end of the sentence and the count.
                    ValueRow(l.title, null, below = { T(TaxYear.found(l), PbType.caption, c.inkMuted) }, trailing = { if (l.count > 0) Amount(l.totalMinor, PbType.rowAmount, showPaise = false) else T("—", PbType.rowAmount, c.inkFaint, Modifier.unspoken()) })
                }
            }
        }
        item(key = "export") {
            Card {
                T("Every transaction of this year as a spreadsheet, with your categories, notes and tags.", PbType.body, c.inkMuted)
                Gap(PbSpace.s3)
                PrimaryButton("Save as a spreadsheet", { save.launch("passbook-${year}-${year + 1}.csv") })
                // Whether the file was saved is said when it is known, not left to be found.
                said?.let { Gap(PbSpace.s2); T(it, PbType.caption, c.inkMuted, Modifier.announced()) }
            }
        }
        item(key = "note") { T("These are sums of what Passbook has read, found by name and category. They can miss things and are not tax advice; check them against your own records.", PbType.caption, c.inkMuted) }
    }
}

/** Shares of payments that someone else owes the owner, until each is marked as paid back. */
@Composable
fun OwedScreen(dao: PassbookDao, onBack: () -> Unit, openTxn: (Long) -> Unit) {
    val c = LocalPb.current
    val context = LocalContext.current
    val rows by remember(dao) { dao.allTxns() }.collectAsStateWithLifecycle(null as List<TxnRow>?)
    val extras by TxnExtras.all.collectAsStateWithLifecycle()
    Screen(c.toneTxn, "Owed to you", root = false, onBack = onBack) {
        val all = rows
        if (all == null) { pageSkeleton(); return@Screen }
        val open = all.filter { extras[it.id]?.owing == true }
        if (open.isEmpty()) { item(key = "none") { EmptyState(Glyph.Person, "Nobody owes you anything", "On a payment you made partly for someone else, add their share under Notes. It is listed here until you mark it paid back.", PbData.hues(c)[0]) }; return@Screen }
        item(key = "hero") { PageHero("Owed to you in all") { Amount(open.sumOf { extras.getValue(it.id).owedMinor }, PbType.amountHero, showPaise = false) } }
        open.groupBy { extras.getValue(it.id).owedBy.trim().ifEmpty { "Someone" } }.forEach { (who, list) ->
            section("$who · ${Money.plain(list.sumOf { extras.getValue(it.id).owedMinor })}")
            item(key = "who-$who") {
                Card(padded = false) {
                    list.forEachIndexed { i, t ->
                        if (i > 0) Rule()
                        val x = extras.getValue(t.id)
                        ValueRow(t.payee ?: "Unknown payee", "${Money.plain(x.owedMinor)} of ${Money.plain(-t.amountMinor)} · ${Dates.dayMonth(t.postedAt)}", onClick = { openTxn(t.id) },
                            trailing = { QuietButton("Paid back", { TxnExtras.set(context, t.id, x.copy(settled = true)) }, Modifier.named("Mark ${t.payee ?: "this payment"} as paid back")) })
                    }
                }
            }
        }
    }
}
