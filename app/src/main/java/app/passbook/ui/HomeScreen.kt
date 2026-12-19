package app.passbook.ui

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.RowScope
import app.passbook.data.MoneyTime
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.animation.animateContentSize
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import app.passbook.data.CashFlow
import app.passbook.data.HomeDao
import app.passbook.data.rolledBreakdown
import app.passbook.data.rolledSpend
import app.passbook.data.rolledUp
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.first
import app.passbook.data.Account
import app.passbook.data.PassbookDao
import app.passbook.data.TxnRow


// ---- Period ----

/** The stretch of time Home, the breakdown and the category list all describe. [key] travels in routes. */
enum class Period(val key: String, val chip: String, private val back: Long, private val count: Long) {
    ThisMonth("this", "This month", 0, 1), LastMonth("last", "Last month", 1, 1), ThreeMonths("3m", "3 months", 2, 3);

    /** Calendar months covered, oldest first. Three months means this month and the two before it. */
    fun months(now: YearMonth): List<YearMonth> = (0 until count).map { now.minusMonths(back - it) }
    fun monthKeys(now: YearMonth): List<String> = months(now).map { Dates.monthKey(it) }

    /** "November", or "Sep–Nov" for a run of months. */
    fun title(now: YearMonth): String = months(now).let { m ->
        if (m.size == 1) Dates.monthName(m[0]) else "${m.first().format(shortMonth)}–${m.last().format(shortMonth)}"
    }

    /** "1–14 Nov", "1–31 Oct" or "1 Sep – 14 Nov": the days the figures cover, ending today when the period is open. */
    fun span(now: YearMonth): String = months(now).let { m ->
        if (m.size == 1) Dates.span(m[0]) else "1 ${m.first().format(shortMonth)} – ${Dates.span(m.last()).substringAfter('–')}"
    }

    fun start(now: YearMonth): LocalDate = months(now).first().atDay(1)

    companion object {
        private val shortMonth = DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH)
        fun of(key: String?): Period = entries.firstOrNull { it.key == key } ?: ThisMonth
    }
}

private val dayMonthFmt = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
internal fun LocalDate.short(): String = format(dayMonthFmt)
private fun plural(n: Int, word: String) = "$n $word${if (n == 1) "" else "s"}"

internal object HomeWords {
    /**
     * What a category's page says its figure covers: the days, how many accounts are counted in spending, and the category it sits in.
     * One caption, where three filled pills used to say the same: a filled pill is how a chosen filter is drawn, and these could not be pressed.
     */
    fun covers(span: String, accounts: Int, parent: String?): String = listOfNotNull(span, plural(accounts, "account"), parent?.let { "in $it" }).joinToString(" · ")
}

/** Said wherever a period reaches back past the first transaction on record, so a short history is not read as a quiet month. */
private fun historyNote(earliestMs: Long?, period: Period, now: YearMonth): String? {
    val first = earliestMs?.let { Instant.ofEpochMilli(it).atZone(MoneyTime.zone).toLocalDate() } ?: return null
    return if (first.isAfter(period.start(now))) "Transactions on record start on ${first.short()}. Earlier days in this period are not included." else null
}

@Composable
private fun PeriodChips(selected: Period, onSelect: (Period) -> Unit) {
    // Material 3 single-select: one chip is always selected, and the group is announced as a set of exclusive choices.
    // Wraps to a second line rather than cutting the last chip off when the text is large or the screen narrow.
    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
        Period.entries.forEach { p -> ChoiceChip(p.chip, selected = p == selected, onClick = { onSelect(p) }) }
    }
}

// ---- Home ----

/** What Home last showed, kept for the life of the process (the same idea as the Transactions list). The database replaces it as usual. */
private var lastAccounts: List<Account> = emptyList()
private var lastHomeRows: List<TxnRow> = emptyList()

@Composable
fun HomeScreen(
    dao: PassbookDao, homeDao: HomeDao, openBreakdown: (periodKey: String) -> Unit, openLedger: () -> Unit, openBills: () -> Unit,
    billsDao: app.passbook.bills.BillsDao? = null, openFlow: (periodKey: String) -> Unit = {}, openAccount: (Long) -> Unit = {}, openCards: () -> Unit = {}, openInvest: () -> Unit = {},
    openNetWorth: () -> Unit = {}, openProfile: () -> Unit = {}, openSources: () -> Unit = {}, openCoverage: () -> Unit = openSources, onAdd: () -> Unit = {}, openBudget: () -> Unit = {}, open: (String) -> Unit = {},
    onSync: () -> Unit = {},
) {
    val c = LocalPb.current
    val safe = rememberSafeToSpend(dao, homeDao)
    val context0 = androidx.compose.ui.platform.LocalContext.current
    val guided by Profile.guided.collectAsStateWithLifecycle()
    val enteredValues by HeldValues.all.collectAsStateWithLifecycle()
    val now = remember { Dates.currentMonth() }
    val allRows by androidx.compose.runtime.remember(dao) { dao.allTxns() }.collectAsStateWithLifecycle(lastHomeRows)
    val pinnedTag by TagStore.pinned.collectAsStateWithLifecycle()
    val tagExtras by TxnExtras.all.collectAsStateWithLifecycle()
    lastHomeRows = allRows
    // A month with nothing in it yet (the 1st, before any payment) would fill Home with large zeros, so Home then opens on last
    // month. Once the owner picks a period, their choice stands.
    val thisMonthEmpty = allRows.isNotEmpty() && allRows.none { it.cashflowMonth == Dates.monthKey(now) }
    var chosenKey by rememberSaveable { mutableStateOf<String?>(null) }
    val periodKey = chosenKey ?: if (thisMonthEmpty) Period.LastMonth.key else Period.ThisMonth.key
    val period = Period.of(periodKey)
    val months = remember(period, now) { period.monthKeys(now) }
    val name = period.title(now)

    val spend by remember(months) { homeDao.rolledSpend(months) }.collectAsStateWithLifecycle<Long?>(null)
    val flowRows by remember(months) { homeDao.flowRows(months) }.collectAsStateWithLifecycle(null)
    val flow = remember(flowRows) { flowRows?.let { CashFlow.of(it) } ?: CashFlow.Empty }
    val earliest by androidx.compose.runtime.remember(homeDao) { homeDao.earliestTxnAt() }.collectAsStateWithLifecycle(null)
    val investedMinor by remember(months) { homeDao.invested(months) }.collectAsStateWithLifecycle<Long?>(null)
    // Coming back to Home, the first frame is drawn with what was last shown, so the page is as tall as it was and the saved scroll position still fits.
    val accounts by androidx.compose.runtime.remember(dao) { dao.accounts() }.collectAsStateWithLifecycle(lastAccounts)
    // On a cold start the accounts are not read yet: until they are, the hero's place is held so the page does not jump when it arrives.
    val accountsRead by androidx.compose.runtime.produceState(lastAccounts.isNotEmpty(), dao) { dao.accounts().first(); value = true }
    lastAccounts = accounts
    val attention by androidx.compose.runtime.remember(dao) { dao.attentionCount() }.collectAsStateWithLifecycle(0)
    val drifts by DriftStore.found.collectAsStateWithLifecycle()
    val doubles = androidx.compose.runtime.remember(allRows) { allRows?.let { LedgerHealth.possibleDuplicates(it).size } ?: 0 }
    val toCheck = drifts.size + doubles
    val latest by androidx.compose.runtime.remember(dao) { dao.latestTxnAt() }.collectAsStateWithLifecycle(null)
    val counted by androidx.compose.runtime.remember(dao) { dao.countedAccounts() }.collectAsStateWithLifecycle(0)
    val emails by androidx.compose.runtime.remember(dao) { dao.emailCount() }.collectAsStateWithLifecycle(-1)   // -1: not read yet, so the demo banner does not flash for someone with real mail
    val newestEmail by androidx.compose.runtime.remember(dao) { dao.latestEmailAt() }.collectAsStateWithLifecycle(null)
    val daysQuiet = newestEmail?.let { Dates.daysOld(it) }
    val asOf = "data to ${latest?.let { Dates.shortDateTime(it) } ?: "none yet"}"
    val note = historyNote(earliest, period, now)
    val billsUi: app.passbook.bills.BillsUi? = if (billsDao == null) null else {
        val vm: app.passbook.bills.BillsViewModel = androidx.lifecycle.viewmodel.compose.viewModel(factory = app.passbook.bills.BillsViewModel.factory(billsDao))
        vm.ui.collectAsStateWithLifecycle().value
    }
    val host = androidx.compose.ui.platform.LocalContext.current.applicationContext as app.passbook.PassbookApp
    val sdao = remember(host) { host.statements.dao() }
    val held by remember(sdao) { sdao.latestHoldings() }.collectAsStateWithLifecycle(emptyList())
    val heldDoc by remember(sdao) { sdao.latestHoldingsDoc() }.collectAsStateWithLifecycle(null)
    val buys by remember(dao) { dao.fundBuys() }.collectAsStateWithLifecycle(emptyList())
    val holdingNames by app.passbook.statements.HoldingNames.names.collectAsStateWithLifecycle()
    val fundPrices by remember(host) { host.db.priceDao().prices() }.collectAsStateWithLifecycle(emptyList())
    // The summary always describes the open month against the one before, whatever period the cards below are showing.
    val briefMonths = remember(now) { listOf(Dates.monthKey(now.minusMonths(1)), Dates.monthKey(now)) }
    val spendRows by remember(briefMonths) { homeDao.spendRows(briefMonths) }.collectAsStateWithLifecycle(null)
    val briefFacts = remember(spendRows, earliest) {
        val zone = MoneyTime.zone   // months are Indian, whatever zone the phone is set to
        spendRows?.let { app.passbook.ai.BriefFacts.of(it, LocalDate.now(zone), zone, earliest?.let { e -> Instant.ofEpochMilli(e).atZone(zone).toLocalDate() }) }
    }
    val breakdown by remember(months) { homeDao.rolledBreakdown(months) }.collectAsStateWithLifecycle(emptyList())
    val looks by app.passbook.data.Categories.book.collectAsStateWithLifecycle()
    val syncStep by app.passbook.sync.SyncState.step.collectAsStateWithLifecycle()
    val syncing = syncStep != app.passbook.sync.SyncStep.Idle

    // What the statements prove, for the line under net worth.
    val statementDocs by remember(sdao) { sdao.docs() }.collectAsStateWithLifecycle<List<app.passbook.statements.StatementDoc>?>(null)
    val statementRows by remember(sdao) { sdao.rows() }.collectAsStateWithLifecycle(emptyList())
    // The same coverage the Sources page draws, so "to <date>" is how far it reaches and its gaps are said.
    // Null until the statements are read, so the line never flashes "Not checked" on the way in.
    val proofLine = remember(accounts, statementDocs, statementRows, allRows) {
        val statementDocs = statementDocs ?: return@remember null
        Proof.line(accounts, statementDocs, statementRows.groupBy { it.docId }.mapValues { (_, r) -> r.sumOf { it.amountMinor } }, Coverage.perAccount(accounts, allRows, statementDocs))
    }
    val ownerName by Profile.name.collectAsStateWithLifecycle()
    // One net worth for the page: the hero, the parts under it and the bar that keeps the figure in view once it has scrolled away.
    val nw = rememberNetWorth(dao, accounts, allRows)
    // Scrolled past the hero, the top simply fades into the page's light: no bar repeating the figure (the owner found the band
    // that held it heavy), and the bar at the foot already says Home.
    Screen(c.toneHome, "Home", root = true, compactAfter = "networth", compact = {}, header = {
        // You on the left, search on the right; the page's first words are a greeting, since the bar below already says "Home".
        Row(Modifier.fillMaxWidth().heightIn(min = PbSpace.s8).semantics(mergeDescendants = false) {}, verticalAlignment = Alignment.CenterVertically) {
            // The same avatar every tab has: a tap opens Profile, a long press Settings. Without the app's pages around it, a plain button.
            // Drawn 44dp across; what takes the touch is 48dp, as for the search disc opposite. The 2dp it gains on each side is moved
            // out past the row's start and taken off the gap before the greeting, so the disc and the words sit exactly where they did.
            if (LocalProfileNav.current != null) ProfileButton(touch = PbSpace.s8, modifier = Modifier.offset(x = (-2).dp))
            else Avatar(onClick = openProfile, size = 44.dp, touch = PbSpace.s8, modifier = Modifier.offset(x = (-2).dp))
            // One line: the greeting, and the owner's first name when they have given one. It used to fall back to "Passbook",
            // which read as the app greeting itself.
            val first = ownerName.trim().substringBefore(' ')
            T(greeting(java.time.LocalTime.now().hour) + if (first.isEmpty()) "" else ", $first", PbType.heading, c.ink, Modifier.weight(1f).padding(start = PbSpace.s2, end = PbSpace.s3).semantics { contentDescription = "Home" }, maxLines = 1)
            // Add sits with search as a floating circle, where Transactions keeps its own: the one action Home is opened to do.
            Box(Modifier.size(PbSpace.s8).clip(CircleShape).clickable(role = Role.Button, onClickLabel = "Add a transaction", onClick = onAdd).semantics { contentDescription = "Add a transaction" }, contentAlignment = Alignment.Center) {
                Box(Modifier.size(44.dp).clip(CircleShape).background(c.ink.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) { LineIcon(Glyph.Plus, c.ink, 22.dp) }
            }
            // Drawn 44dp across, as the avatar opposite it is; what takes the touch is 48dp. The 2dp it gains on each side is moved
            // out past the row's end, so the disc sits exactly where it did.
            Box(Modifier.offset(x = 2.dp).size(PbSpace.s8).clip(CircleShape).clickable(role = Role.Button, onClickLabel = "Ask or search", onClick = { open("search") }).semantics { contentDescription = "Ask or search" }, contentAlignment = Alignment.Center) {
                Box(Modifier.size(44.dp).clip(CircleShape).background(c.ink.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) { LineIcon(Glyph.Search, c.ink, 22.dp) }
            }
        }
    }) {
        // A new install has nothing to show yet. It gets one page that says what the app does and offers the two ways in, rather
        // than a dashboard of empty cards.
        // Until the mail count is read, a page with nothing remembered could be either: it waits a moment blank, rather than drawing
        // the dashboard's skeleton and then swapping it for the welcome on a new install.
        if (!host.demo && emails == -1 && accounts.isEmpty() && allRows.isEmpty()) return@Screen
        if (!host.demo && emails == 0 && accounts.isEmpty() && allRows.isEmpty()) {
            item(key = "welcome") { Welcome(onConnect = openSources, onSample = { host.restartWithDemo(true) }, onAdd = onAdd) }
            return@Screen
        }
        if (host.demo) item(key = "demo") { DemoBanner(onLeave = { host.restartWithDemo(false) }) }
        else if (daysQuiet != null && daysQuiet >= 3) item(key = "stale") {
            Banner("No bank email read for $daysQuiet days.", "The newest one arrived on ${Dates.dayMonth(newestEmail!!)}. Tap the sync line at the foot of the page to check again.")
        }
        // Shown once, after the first mail has been read: what was found and the three things most worth doing next.
        if (accounts.isNotEmpty() && !guided && !host.demo) item(key = "guide") {
            val toSort = remember(allRows) { Payees.groups(allRows).count { it.toSort } }
            Card {
                T("Your ledger is ready", PbType.heading)
                Gap(PbSpace.s1)
                T("${allRows.size} transactions were read across ${accounts.size} account${if (accounts.size == 1) "" else "s"}. Three things make it more useful:", PbType.body, c.inkMuted)
                Gap(PbSpace.s2)
                ListRow(if (toSort == 0) "Payees are all sorted" else "Sort $toSort payee${if (toSort == 1) "" else "s"}", caption = "One tap files every payment to a payee", onClick = { open("payees") }, trailing = { LineIcon(Glyph.Chevron, c.inkFaint, 20.dp) })
                Rule()
                ListRow("Set a monthly budget", caption = "See what is left, per day", onClick = { open("budget") }, trailing = { LineIcon(Glyph.Chevron, c.inkFaint, 20.dp) })
                Rule()
                ListRow("Back it up and lock it", caption = "A password-locked backup, and the phone's lock on the app", onClick = { open("backup") }, trailing = { LineIcon(Glyph.Chevron, c.inkFaint, 20.dp) })
                Gap(PbSpace.s2)
                QuietButton("Done", { Profile.setGuided(context0, true) })
            }
        }
        if (accounts.isEmpty() && !accountsRead) item(key = "networth") { Box(Modifier.fillMaxWidth().height(340.dp)) }
        if (accounts.isNotEmpty()) item(key = "networth") { Box(Modifier.animateItem(fadeInSpec = PbMotion.effects(), placementSpec = PbMotion.spatial(), fadeOutSpec = null).scrollAway("networth")) {
            val n = nw
            if (!n.ready) Box(Modifier.fillMaxWidth().height(150.dp)) else HomeHero(n, proofLine, openNetWorth, openProof = { open("proof/-1") }, openStatements = { open("statements") }, openCoverage = openCoverage,
                enterBalance = { n.firstUnknownAccount?.let { BalanceAsk.ask(it); openAccount(it) } ?: openNetWorth() })
        } }
        if (accounts.isNotEmpty()) item(key = "parts") { Box(Modifier.animateItem(fadeInSpec = PbMotion.effects(), placementSpec = PbMotion.spatial(), fadeOutSpec = null)) { val n = nw; if (!n.ready) Box(Modifier.fillMaxWidth().height(84.dp)) else NetWorthParts(n, openNetWorth, openInvest, openCards) } }
        // What is waiting for the owner, said only when something is: a toolbar of four equal buttons sat here before, the same
        // whatever the state, each repeating a way in found elsewhere on the page.
        // What is left for everyday spending this month, once regular payments, SIPs and goals are met. A tap opens Budget, where
        // it is worked out in full and the pay is set.
        safe?.let { st -> if (accounts.isNotEmpty() && !host.demo || st.month != null) item(key = "safe") { Box(Modifier.animateItem(fadeInSpec = PbMotion.effects(), placementSpec = PbMotion.spatial(), fadeOutSpec = null)) { SafeToSpendLine(st, openBudget) } } }
        // Balances that do not add up, or payments that may be counted twice: said only when there are some ([LedgerHealth]).
        if (toCheck > 0 && !host.demo) item(key = "check") { Box(Modifier.animateItem(fadeInSpec = PbMotion.effects(), placementSpec = PbMotion.spatial(), fadeOutSpec = null)) {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(PbRadius.lg)).background(c.glass).clickable(role = Role.Button, onClickLabel = "Check", onClick = { open("health") })
                .padding(start = PbSpace.s4, end = PbSpace.s3, top = PbSpace.s3, bottom = PbSpace.s3),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
                Column(Modifier.weight(1f).readAsOne()) {
                    T(if (toCheck == 1) "1 thing to check" else "$toCheck things to check", PbType.bodyStrong)
                    T("A balance that does not add up, or a payment that may be counted twice", PbType.caption, c.inkMuted)
                }
                Box(Modifier.clip(CircleShape).background(c.accentFill).heightIn(min = 36.dp).padding(horizontal = PbSpace.s4), contentAlignment = Alignment.Center) {
                    T("Check", PbType.control, c.onAccentFill, Modifier.unspoken(), maxLines = 1)
                }
            }
        } }
        if (attention > 0) item(key = "rows") { Box(Modifier.animateItem(fadeInSpec = PbMotion.effects(), placementSpec = PbMotion.spatial(), fadeOutSpec = null)) {
            // What is left to sort, and that each takes one tap: the work is small, so it is said to be.
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(PbRadius.lg)).background(c.glass).clickable(role = Role.Button, onClickLabel = "Sort it", onClick = openLedger)
                .padding(start = PbSpace.s4, end = PbSpace.s3, top = PbSpace.s3, bottom = PbSpace.s3),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
                Column(Modifier.weight(1f).readAsOne()) {
                    T(if (attention == 1) "1 payment to sort" else "$attention payments to sort", PbType.bodyStrong)
                    T("Give each a category or a payee, one tap each", PbType.caption, c.inkMuted)
                }
                Box(Modifier.clip(CircleShape).background(c.accentFill).heightIn(min = 36.dp).padding(horizontal = PbSpace.s4), contentAlignment = Alignment.Center) {
                    T("Sort it", PbType.control, c.onAccentFill, Modifier.unspoken(), maxLines = 1)
                }
            }
        } }
        // An empty month is said once, by the period below, not again by a summary of nothing.
        if (accounts.isNotEmpty() && !thisMonthEmpty) item(key = "brief") { Box(Modifier.animateItem(fadeInSpec = PbMotion.effects(), placementSpec = PbMotion.spatial(), fadeOutSpec = null)) { BriefCard(briefFacts, "${Dates.monthName(now)} so far") } }
        item(key = "period") { Box(Modifier.animateItem(fadeInSpec = PbMotion.effects(), placementSpec = PbMotion.spatial(), fadeOutSpec = null)) {
            Column {
                PeriodChips(period) { chosenKey = it.key }
                if (thisMonthEmpty && chosenKey == null) T("Nothing read for ${Dates.monthName(now)} yet, so this is ${Dates.monthName(now.minusMonths(1))}.", PbType.caption, c.inkMuted, Modifier.padding(start = PbSpace.s1, top = PbSpace.s2))
            }
        } }
        // A period with nothing in it gets one sentence, not a card of large zeros and an empty chart.
        val periodEmpty = flowRows?.isEmpty() == true && (spend ?: 0L) == 0L
        if (periodEmpty) item(key = "empty") { Box(Modifier.animateItem(fadeInSpec = PbMotion.effects(), placementSpec = PbMotion.spatial(), fadeOutSpec = null)) {
            Card {
                T("Nothing spent in $name yet", PbType.heading)
                Gap(PbSpace.s1)
                T("No money in or out has been read " + (if (period == Period.ThisMonth) "this month" else "for ${period.span(now)}") + ". Payments appear here as their alerts arrive.", PbType.body, c.inkMuted)
            }
        } }
        if (!periodEmpty) item(key = "flow") { Box(Modifier.animateItem(fadeInSpec = PbMotion.effects(), placementSpec = PbMotion.spatial(), fadeOutSpec = null)) {
            Card(Modifier.animateContentSize(), onClick = { openFlow(period.key) }) {
                // Every part of the net as it reads, added up ([FlowWords.shownNet]), so it agrees with the figures below to the rupee.
                // Drawn as the figure and said as where the chart ends: one value for both, so what is heard is what is seen.
                val shownNet = FlowWords.shownNet(flow)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Label("Net cash flow · $name")
                        PendingAmount(shownNet.takeIf { flowRows != null }, PbType.amountLg, Modifier.padding(top = PbSpace.s2), showSign = true, showPaise = false)
                        // Money put into investments is not in money out, so the figure is before it; said under the figure, not only in the legend,
                        // and in the same words as the cash flow page ([FlowWords]).
                        FlowWords.investedNote(investedMinor.takeIf { flowRows != null })?.let { T(it, PbType.caption, c.inkMuted, Modifier.padding(top = PbSpace.s1), maxLines = 2) }
                        // Refunds that came to more than the period's payments: the rest is in the net and in no figure below, so it is said.
                        FlowWords.beyondNote(flow.refundedBeyondMinor)?.let { T(it, PbType.caption, c.inkMuted, Modifier.padding(top = PbSpace.s1), maxLines = 2) }
                    }
                    InfoButton("Net cash flow", listOf(
                        "Net cash flow is money in less money out, added up day by day, for ${period.span(now)}.",
                        "Money in: what came into your accounts, such as salary, interest and money from others.",
                        "Money out: what you paid and spent, less refunds matched to the payment they return.",
                        "Refunds with no payment matched to them are not money in, since nothing was earned; they are counted on their own line, and in the net" +
                            (flow.refundsMinor.takeIf { it != 0L }?.let { ": ${Money.plain(it)} this time." } ?: "."),
                        "Put in: what went into funds and other investments in this period. It is not counted in money out, so net cash flow is before it" +
                            (investedMinor?.takeIf { it != 0L }?.let { "; with it, ${Money.plain(flow.netMinor - it)}." } ?: "."),
                        "Transfers between your own accounts and card payments are left out on both sides.",
                        "Covers ${plural(counted, "account")}, with $asOf.",
                    ))
                }
                val days = flow.days
                // A line needs a few days to say anything: with one or two days of transactions (the 1st of a month) the figures stand alone,
                // never over an axis that runs from a day to itself.
                if (flowRows == null || days.isEmpty() || flow.chartable) {
                    Gap(PbSpace.s3)
                    val spanDays = if (days.size > 1) ChronoUnit.DAYS.between(days.first().day, days.last().day).toFloat() else 0f
                    val points = remember(days) {
                        days.map { ChartPoint(if (spanDays > 0f) ChronoUnit.DAYS.between(days.first().day, it.day) / spanDays else 0.5f, it.runningMinor) }
                    }
                    LineChart(
                        points, days.firstOrNull()?.day?.short(), days.lastOrNull()?.day?.short(),
                        description = FlowWords.homeChart(name, days.firstOrNull()?.day?.short(), days.lastOrNull()?.day?.short(), days.size, shownNet),
                        emptyText = if (flowRows != null) "No transactions in this period" else null,
                    )
                }
                if (note != null) { Gap(PbSpace.s2); T(note, PbType.caption, c.stale) }
                Gap(PbSpace.s3); Rule(); Gap(PbSpace.s3)
                // Three figures, one question each: what came in, what went out, what was put away.
                // Three to a line when they fit; at large text sizes they wrap rather than run into each other.
                val statMin = 100.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale
                @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s3), verticalArrangement = Arrangement.spacedBy(PbSpace.s3), maxItemsInEachRow = 3) {
                    Stat(flow.inMinor.takeIf { flowRows != null }, "Money in", Modifier.weight(1f).widthIn(min = statMin), tint = c.gain)
                    Stat(flow.outMinor.takeIf { flowRows != null }, "Money out", Modifier.weight(1f).widthIn(min = statMin), tint = c.loss)
                    // "Put in", not "Invested": this is money that went into investments in the period, never what they are worth.
                    Stat(investedMinor, "Put in", Modifier.weight(1f).widthIn(min = statMin), tint = c.accent)
                }
                if (flowRows != null && flow.refundsMinor != 0L) {
                    Gap(PbSpace.s2)
                    T("Refunds ${Money.plain(flow.refundsMinor)} · not matched to a payment, so not money in", PbType.caption, c.inkMuted, maxLines = 2)
                }
            }
        } }
        if (!periodEmpty) item(key = "figure") { Box(Modifier.animateItem(fadeInSpec = PbMotion.effects(), placementSpec = PbMotion.spatial(), fadeOutSpec = null)) {
            Card(Modifier.animateContentSize(), onClick = { openBreakdown(period.key) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label("Spent in $name", Modifier.weight(1f))
                    // The budget is about this figure, so its way in is here rather than in a toolbar above.
                    QuietButton("Budget", openBudget)
                    LineIcon(Glyph.Chevron, c.inkMuted, 20.dp)
                }
                PendingAmount(spend, PbType.amountLg, Modifier.padding(top = PbSpace.s2), showPaise = false)
                // Where it went: one bar split by category, largest first, and the names of the three largest beneath it.
                val total = spend ?: 0L
                if (total > 0 && breakdown.isNotEmpty()) {
                    val shades = PbData.hues(c)
                    val top = breakdown.take(3)
                    val rest = total - top.sumOf { it.totalMinor }
                    Row(Modifier.fillMaxWidth().padding(top = PbSpace.s4).height(14.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        top.forEachIndexed { i, r -> Box(Modifier.weight((r.totalMinor.toFloat() / total).coerceAtLeast(0.02f)).fillMaxHeight().clip(androidx.compose.foundation.shape.RoundedCornerShape(5.dp)).background(if (r.name == null) c.inkFaint else CategoryColour.of(c, looks, r.categoryId, shades[i]))) }
                        if (rest > 0) Box(Modifier.weight((rest.toFloat() / total).coerceAtLeast(0.02f)).fillMaxHeight().clip(androidx.compose.foundation.shape.RoundedCornerShape(5.dp)).background(c.surfaceRaised))
                    }
                    Column(Modifier.padding(top = PbSpace.s4), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        top.forEachIndexed { i, r ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(10.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(3.dp)).background(if (r.name == null) c.inkFaint else CategoryColour.of(c, looks, r.categoryId, shades[i])))
                                T(r.name ?: "Uncategorised", PbType.body, if (r.name == null) c.inkMuted else c.ink, Modifier.weight(1f).padding(horizontal = PbSpace.s2), maxLines = 1)
                                T("${Math.round(r.totalMinor * 100f / total)}%", PbType.caption.copy(fontFeatureSettings = "tnum"), c.inkMuted, Modifier.padding(end = PbSpace.s3), maxLines = 1)
                                Amount(r.totalMinor, PbType.figure, showPaise = false)
                            }
                        }
                    }
                } else T(period.span(now), PbType.caption, c.inkMuted, Modifier.padding(top = PbSpace.s1))
            }
        } }
        // One tag the owner pinned from its page, under the month's spending: a line, not another chart.
        pinnedTag?.let { tag -> if (accounts.isNotEmpty()) item(key = "pinned-tag") { Box(Modifier.animateItem(fadeInSpec = PbMotion.effects(), placementSpec = PbMotion.spatial(), fadeOutSpec = null)) {
            PinnedTag(tag, allRows, accounts, tagExtras) { open("tag/" + android.net.Uri.encode(tag)) }
        } } }
        // Home answers the standing questions in order: what do I have, what do I owe, what is due, what is invested.
        val banks = accounts.filter { it.kind == "bank" }   // cash entries sit under an account of their own, which has no balance to show
        val cards = accounts.filter { it.kind == "card" }
        if (banks.isNotEmpty()) item(key = "accounts") { Box(Modifier.animateItem(fadeInSpec = PbMotion.effects(), placementSpec = PbMotion.spatial(), fadeOutSpec = null)) { AccountsWidget(banks, openAccount) } }
        if (cards.isNotEmpty()) item(key = "cards") { Box(Modifier.animateItem(fadeInSpec = PbMotion.effects(), placementSpec = PbMotion.spatial(), fadeOutSpec = null)) { CardsWidget(cards, openCards) } }
        item(key = "bills") { Box(Modifier.animateItem(fadeInSpec = PbMotion.effects(), placementSpec = PbMotion.spatial(), fadeOutSpec = null)) { BillsWidget(billsUi, openBills) } }
        if (held.isNotEmpty() || buys.isNotEmpty()) item(key = "invest") { Box(Modifier.animateItem(fadeInSpec = PbMotion.effects(), placementSpec = PbMotion.spatial(), fadeOutSpec = null)) {
            val asOn = heldDoc?.periodTo?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
            if (held.isNotEmpty()) {
                val values = held.map { HoldingValue(it, asOn, enteredValues[it.isin]) }.sortedByDescending { it.valueMinor }
                val stocks = values.filter { HoldingKind.of(it.h, holdingNames) == HoldingKind.Listed }.sumOf { it.valueMinor }
                val since = BoughtSince.of(buys, asOn, fundPrices, MoneyTime.today(), held)
                InvestWidget("Holdings", Rounded.total(values.map { it.valueMinor } + since.valueMinor),
                    (if (stocks > 0) "Mutual funds ${Money.plain(values.sumOf { it.valueMinor } - stocks + since.valueMinor)} · Stocks and ETFs ${Money.plain(stocks)}" else "Per Groww statement" + (asOn?.let { " of ${it.short()}" } ?: "")) +
                        if (since.buys.isNotEmpty()) " · includes ${since.buys.size} bought since" else "",
                    values.map { InvestLine(app.passbook.statements.HoldingNames.of(it.h, holdingNames), it.valueMinor, null, true) }, openInvest)
            } else {
                val p = app.passbook.prices.Valuation.portfolio(buys, fundPrices, MoneyTime.today())
                // Counted as the Investments page counts them, an older price included and dated.
                InvestWidget("Purchases read from email", PortfolioFigures.headlineMinor(p), "${Money.plain(p.investedCountedMinor)} put in" + (PortfolioFigures.olderNote(p, MoneyTime.today())?.let { " · includes $it" } ?: ""),
                    p.holdings.filter { it.counted && it.valueMinor != null }.sortedByDescending { it.valueMinor }.map { InvestLine(it.scheme, it.valueMinor!!, it.gainPct?.let { g -> (if ((it.gainMinor ?: 0) >= 0) "+" else "−") + g.abs().toPlainString() + "%" }, (it.gainMinor ?: 0) >= 0) }, openInvest)
            }
        } }
        // The sync's state, at the foot of the page: when mail was last read and will be next. A tap opens the panel with "Sync now".
        if (!host.demo || app.passbook.ui.PretendSources.sync != null) item(key = "sync") { SyncLine(dao, onSync) }
    }
}

/**
 * The first thing on Home, set alone and centred: net worth, and under it the one line that says whether the ledger behind it has
 * been checked against the banks' own statements. The figure opens net worth; the line opens the proof (or Statements, when there
 * is nothing to prove yet). The bank-only change that used to sit here is gone: under net worth it read as a change in net worth.
 */
@Composable
private fun HomeHero(n: NetWorth, line: Proof.Line?, openNetWorth: () -> Unit, openProof: () -> Unit, openStatements: () -> Unit, enterBalance: () -> Unit = openNetWorth, openCoverage: () -> Unit = openProof) {
    val c = LocalPb.current
    Column(Modifier.fillMaxWidth().padding(top = PbSpace.s4, bottom = PbSpace.s3), horizontalAlignment = Alignment.CenterHorizontally) {
        // No account has a known balance: a net worth of ₹0 would be false. Say so, why, and open the sheet where the balance is entered.
        if (n.balanceUnknown) Column(
            Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(PbRadius.lg))
                .clickable(role = Role.Button, onClickLabel = "Enter the balance", onClick = enterBalance).padding(horizontal = PbSpace.s4, vertical = PbSpace.s2),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            T(NetWorth.UNKNOWN_TITLE, PbType.heading.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center))
            T(NetWorth.UNKNOWN_WHY, PbType.caption.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center), c.inkMuted, Modifier.padding(top = PbSpace.s1), maxLines = 3)
            T("Enter the balance", PbType.control, c.accent, Modifier.padding(top = PbSpace.s2))
        } else Column(
            Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(PbRadius.lg))
                .clickable(role = Role.Button, onClickLabel = "Open net worth", onClick = openNetWorth).padding(horizontal = PbSpace.s4, vertical = PbSpace.s2),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            T("Net worth", PbType.control, c.inkMuted)
            // When a sync moves the figure, only the digits that changed roll, right to left; with animations removed it simply changes.
            app.passbook.ui.motion.RollingAmount(n.totalShownMinor, PbType.amountDisplay, Modifier.padding(top = PbSpace.s1), showPaise = false)
            n.headlineNote()?.let { T(it, PbType.caption, c.inkMuted, maxLines = 2) }
            // A card in credit counts with what you have but is none of the three tiles below, so it is said here: figure and tiles add up.
            n.shown.heldNote()?.let { T(it, PbType.caption, c.inkMuted, maxLines = 2) }
        }
        Gap(PbSpace.s1)
        if (line == null) { Box(Modifier.heightIn(min = PbSpace.s8)); return@Column }
        val (tone, text, open) = when (line) {
            // With gaps, the tap goes where they are drawn: the coverage on Sources.
            is Proof.Line.AddsUp -> Triple(ProofTone.Ok, Proof.words(line), if (line.gaps > 0) openCoverage else openProof)
            is Proof.Line.Off -> Triple(ProofTone.Off, "${line.bank}, ${line.month} is off" + (line.gapMinor?.takeIf { it != 0L }?.let { " by ${Money.plain(it, paise = it % 100 != 0L)}" } ?: ""), openProof)
            is Proof.Line.Locked -> Triple(ProofTone.Off, if (line.count == 1) "1 statement needs its password" else "${line.count} statements need their password", openStatements)
            Proof.Line.NotChecked -> Triple(ProofTone.Unknown, "Not checked against a statement yet", openStatements)
        }
        Row(
            Modifier.heightIn(min = PbSpace.s8).clip(CircleShape).clickable(role = Role.Button, onClickLabel = when { open === openProof -> "See how it adds up"; open === openCoverage -> "See the coverage"; else -> "Open Statements" }, onClick = open)
                .padding(horizontal = PbSpace.s3),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s2),
        ) {
            // The mark grows with the text, so at large text sizes it still reads as part of the line.
            val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceIn(1f, 1.4f)
            ProofMark(tone, 20.dp * scale)
            // Centred like the figure above it, so a line that wraps at large text still sits under the figure.
            T(text, PbType.control.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center), when (tone) { ProofTone.Ok -> c.ink; ProofTone.Off -> c.stale; ProofTone.Unknown -> c.inkMuted }, Modifier.weight(1f, fill = false), maxLines = 2)
            LineIcon(Glyph.Chevron, c.inkFaint, 16.dp)
        }
    }
}

internal fun greeting(hour: Int): String = when (hour) { in 5..11 -> "Good morning"; in 12..16 -> "Good afternoon"; else -> "Good evening" }

/** Says the figures are generated, and offers the way back to your own. */
@Composable
private fun DemoBanner(onLeave: () -> Unit) {
    val c = LocalPb.current
    Row(Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(PbRadius.md)).background(c.staleSoft).padding(start = PbSpace.s4, end = PbSpace.s1), verticalAlignment = Alignment.CenterVertically) {
        T("Sample data. Nothing here is yours.", PbType.caption.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium), c.stale, Modifier.weight(1f).padding(vertical = PbSpace.s3))
        androidx.compose.material3.TextButton(onClick = onLeave, colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = c.stale), modifier = Modifier.heightIn(min = PbSpace.s8)) {
            androidx.compose.material3.Text("Leave", style = PbType.control)
        }
    }
}

/**
 * The first page of a new install: the promise in four words, then the promise kept, once: a sample statement whose closing
 * balance adds up while you watch and is ticked. Then the way in, with what it reads said in one line, and the two ways to look
 * first side by side. Everything longer waits behind the (i). Fits one screen at normal text size; with large text it scrolls.
 */
@Composable
private fun Welcome(onConnect: () -> Unit, onSample: () -> Unit, onAdd: () -> Unit) {
    val c = LocalPb.current
    Column(Modifier.fillMaxWidth().padding(horizontal = PbSpace.s1)) {
        Gap(PbSpace.s5)
        T("Every rupee, checked.", PbType.titleRoot)
        Gap(PbSpace.s3)
        T("Passbook reads the alerts and statements your banks email you, and checks one against the other.", PbType.body, c.inkMuted)
        Gap(PbSpace.s5)
        WelcomeSum()
        Gap(PbSpace.s6)
        PrimaryButton("Connect Gmail", onConnect)
        Gap(PbSpace.s2)
        // Which banks work is said before Gmail access is asked for, so nobody connects a bank Passbook cannot read and finds out after.
        Row(Modifier.fillMaxWidth().padding(start = PbSpace.s2), verticalAlignment = Alignment.CenterVertically) {
            T(WelcomeBanks.line(), PbType.caption, c.inkMuted, Modifier.weight(1f))
            InfoButton("What Passbook reads", WelcomeBanks.lines())
        }
        Gap(PbSpace.s3)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            QuietButton("Try sample data", onSample)
            QuietButton("Add by hand", onAdd)
        }
    }
}

/**
 * The sample statement as a sum that does itself: the closing balance runs up from the opening one as money in and out are
 * counted, and the tick arrives when it lands. One movement, once; with reduced motion it is simply there. Read out as the
 * finished sentence, never as figures ticking.
 */
@Composable
private fun WelcomeSum() {
    val c = LocalPb.current
    val opening = 1_20_500_00L; val moneyIn = 86_000_00L; val moneyOut = 64_182_00L; val closing = opening + moneyIn - moneyOut
    val still = reducedMotion()
    val run = remember { androidx.compose.animation.core.Animatable(if (still) 1f else 0f) }
    LaunchedEffect(Unit) { if (!still) { kotlinx.coroutines.delay(350); run.animateTo(1f, androidx.compose.animation.core.tween(1100, easing = PbMotion.standard)) } }
    val t = run.value
    // In, then out: the figure climbs past the closing balance and settles back, as the statement's own lines run.
    val shown = if (t < 0.5f) opening + (moneyIn * (t / 0.5f)).toLong() else opening + moneyIn - (moneyOut * ((t - 0.5f) / 0.5f)).toLong()
    val landed = t >= 1f
    val tick by androidx.compose.animation.core.animateFloatAsState(if (landed) 1f else 0f, if (still) androidx.compose.animation.core.snap() else PbMotion.spatial(), label = "tick")
    Card(Modifier.clearAndSetSemantics { contentDescription = "Sample statement: opening ${Spoken.amount(opening, false, false)}, " +
        "plus ${Spoken.amount(moneyIn, false, false)} in, less ${Spoken.amount(moneyOut, false, false)} out, comes to ${Spoken.amount(closing, false, false)}. Matches the statement." }) {
        T("Sample statement, October", PbType.caption, c.inkMuted)
        Gap(PbSpace.s1)
        Amount(shown / 100 * 100, PbType.amountLg, showPaise = false)
        Gap(PbSpace.s2)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            WelcomeTerm("Opening", opening, null, true)
            WelcomeTerm("In", moneyIn, "+", t > 0f)
            WelcomeTerm("Out", moneyOut, "−", t >= 0.5f)
        }
        Gap(PbSpace.s3)
        Row(Modifier.graphicsLayer { alpha = tick; translationY = (1f - tick) * 8.dp.toPx() }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
            ProofMark(ProofTone.Ok, 18.dp)
            T("Matches the statement, to the rupee", PbType.caption.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium), c.gain)
        }
    }
}

/** One term of the sample sum: its name over its figure, lit once the count has reached it. */
@Composable
private fun RowScope.WelcomeTerm(label: String, minor: Long, op: String?, lit: Boolean) {
    val c = LocalPb.current
    val ink by androidx.compose.animation.animateColorAsState(if (lit) c.ink else c.inkFaint, PbMotion.effects(), label = "term")
    Column(Modifier.weight(1f)) {
        T(label, PbType.caption, c.inkMuted, maxLines = 1)
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (op != null) T("$op ", PbType.body, ink)
            Amount(minor, PbType.body.copy(fontFeatureSettings = "tnum"), showPaise = false, tint = ink)
        }
    }
}

// ---- Breakdown ----

@Composable
fun BreakdownScreen(dao: PassbookDao, homeDao: HomeDao, periodKey: String, onBack: () -> Unit, openCategory: (Long?) -> Unit) {
    val c = LocalPb.current
    val now = remember { Dates.currentMonth() }
    val period = Period.of(periodKey)
    val months = remember(period, now) { period.monthKeys(now) }
    val name = period.title(now)
    // One figure per top-level category, each subcategory counted inside its parent ([app.passbook.data.Categories.rollUp]); the
    // figure above is their sum, the same as Home's.
    val loadedRows by remember(months) { homeDao.rolledUp(months) }.collectAsStateWithLifecycle(null)
    val rows = loadedRows.orEmpty()
    val spend = rows.sumOf { it.totalMinor }
    val book by app.passbook.data.Categories.book.collectAsStateWithLifecycle()
    val earliest by androidx.compose.runtime.remember(homeDao) { homeDao.earliestTxnAt() }.collectAsStateWithLifecycle(null)
    val counted by androidx.compose.runtime.remember(dao) { dao.countedAccounts() }.collectAsStateWithLifecycle(0)
    val latest by androidx.compose.runtime.remember(dao) { dao.latestTxnAt() }.collectAsStateWithLifecycle(null)
    val note = historyNote(earliest, period, now)
    var chosenSlice by rememberSaveable(periodKey) { mutableStateOf<Int?>(null) }

    Screen(c.toneHome, "$name spend", root = false, onBack = onBack) {
        if (loadedRows == null) { pageSkeleton(); return@Screen }
        // Nothing to break down: a sentence, not a hero-sized ₹0 over an empty list.
        if (rows.isEmpty() && spend == 0L) {
            item(key = "none") { EmptyState(Glyph.Chart, "Nothing spent in $name yet", "Spending read " + (if (period == Period.ThisMonth) "this month" else "for ${period.span(now)}") + " appears here, category by category.", PbData.hues(c)[0]) }
            return@Screen
        }
        item(key = "figure") {
            PageHero("Spent in $name", below = {
                DeltaPill(period.span(now), plural(counted, "account"), modifier = Modifier.padding(top = PbSpace.s3))
                if (note != null) T(note, PbType.caption, c.stale, Modifier.padding(top = PbSpace.s2))
            }) { Amount(spend, PbType.amountHero, showPaise = false) }
        }
        // Each category's colour: the one the owner chose, else its rank's, as on Home's bar.
        fun hue(i: Int, r: app.passbook.data.Categories.Line) = if (r.name == null) c.inkFaint else CategoryColour.of(c, book, r.categoryId, PbData.hues(c).let { it[i % it.size] })
        if (rows.size > 1) item(key = "donut") {
            // The shares as a ring, coloured as the rows below are; tapping a slice shows only its row.
            Box(Modifier.fillMaxWidth().padding(bottom = PbSpace.s2), contentAlignment = Alignment.Center) {
                Donut(rows.mapIndexed { i, r -> Slice(r.name ?: "Uncategorised", r.totalMinor, hue(i, r)) }, chosenSlice, { chosenSlice = it }, centreLabel = "Spent in $name")
            }
        }
        item(key = "rows") {
            Card(padded = false) {
                if (rows.isEmpty()) T("No spending recorded in this period.", PbType.body, c.inkMuted, Modifier.padding(PbSpace.s4))
                rows.forEachIndexed { i, r ->
                    if (chosenSlice != null && chosenSlice != i) return@forEachIndexed
                    if (i > 0 && chosenSlice == null) Rule()
                    val share = if (spend > 0) r.totalMinor.toFloat() / spend else 0f
                    val hue = hue(i, r)
                    val subs = r.parts.filter { !it.own }
                    Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Show transactions") { openCategory(r.categoryId) }.padding(horizontal = PbSpace.s4, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.padding(end = PbSpace.s2).size(10.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(3.dp)).background(hue))
                            T(r.name ?: "Uncategorised", PbType.bodyStrong, if (r.name == null) c.inkFaint else c.ink, Modifier.weight(1f).padding(end = PbSpace.s2), maxLines = 1)
                            Amount(r.totalMinor, PbType.bodyStrong, showPaise = false)
                        }
                        Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(c.surfaceRaised)) {
                            Box(Modifier.fillMaxWidth(share.coerceIn(0.01f, 1f)).fillMaxHeight().clip(CircleShape).background(hue))
                        }
                        Row {
                            T(plural(r.count, "transaction") + if (subs.isEmpty()) "" else " · with " + subs.joinToString(", ") { app.passbook.data.Categories.partName(it, book) },
                                PbType.caption, c.inkMuted, Modifier.weight(1f), maxLines = 2)
                            T("${Math.round(share * 100)}%", PbType.caption, c.inkMuted)
                        }
                    }
                }
            }
        }
        item(key = "closing") {
            // Proof that the categories add up to the figure above.
            val sum = rows.sumOf { it.totalMinor }
            val text = (if (rows.size == 1) "1 category. It comes" else "${rows.size} categories. They add up") + " to ${Money.plain(sum, paise = true)}, the figure above." +
                (if (rows.any { it.parts.isNotEmpty() }) " Subcategories are counted inside their category; tap one to see its split." else "")
            if (chosenSlice != null) QuietButton("Show every category", { chosenSlice = null })
            T(text, PbType.caption, c.inkMuted, Modifier.fillMaxWidth().padding(top = PbSpace.s1))
        }
    }
}

// ---- Category transactions ----

/**
 * One category's spending in a period. A category with subcategories lists its own payments and theirs, every row once, with the split as
 * a ring and a line per part: a subcategory opens its own page, "Other <category>" shows only the category's own payments here.
 */
@Composable
fun CategoryScreen(dao: PassbookDao, homeDao: HomeDao, periodKey: String, categoryId: Long?, onBack: () -> Unit, openTxn: (Long) -> Unit, openCategory: (Long) -> Unit = {}) {
    val c = LocalPb.current
    val now = remember { Dates.currentMonth() }
    val period = Period.of(periodKey)
    val months = remember(period, now) { period.monthKeys(now) }
    val book by app.passbook.data.Categories.book.collectAsStateWithLifecycle()
    val ids = remember(book, categoryId) { categoryId?.let { id -> listOf(id) + (if (book.parentOf(id) == null) book.children(id).map { it.id } else emptyList()) } }
    val rows by remember(months, ids) { if (ids == null) homeDao.spendTxns(months, null) else homeDao.spendTxnsIn(months, ids) }.collectAsStateWithLifecycle(emptyList())
    val lines by remember(months) { homeDao.rolledUp(months) }.collectAsStateWithLifecycle(emptyList())
    val line = lines.firstOrNull { it.categoryId == categoryId }
    val categories by androidx.compose.runtime.remember(dao) { dao.categories() }.collectAsStateWithLifecycle(emptyList())
    val counted by androidx.compose.runtime.remember(dao) { dao.countedAccounts() }.collectAsStateWithLifecycle(0)
    val name = if (categoryId == null) "Uncategorised" else book.name(categoryId) ?: rows.firstOrNull()?.categoryName ?: categories.firstOrNull { it.id == categoryId }?.name ?: ""
    val parentName = book.parentOf(categoryId)?.let(book::name)
    var chosen by rememberSaveable(categoryId, periodKey) { mutableStateOf<Int?>(null) }
    val parts = line?.parts.orEmpty()
    val shown = chosen?.let { i -> parts.getOrNull(i) }?.let { p -> rows.filter { it.categoryId == p.categoryId } } ?: rows

    Screen(c.toneHome, name, root = false, onBack = onBack) {
        item(key = "summary") {
            Card {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (categoryId != null) { CategoryMark(categoryId, name, 40.dp); GapW(PbSpace.s3) }
                    Column(Modifier.weight(1f)) {
                        T(plural(rows.size, "transaction"), PbType.bodyStrong)
                        T(HomeWords.covers(period.span(now), counted, parentName), PbType.caption, c.inkMuted)
                    }
                    Amount(rows.sumOf { it.amountMinor }, PbType.amountLg, showPaise = false)
                }
                Gap(PbSpace.s2)
                T(if (parts.isNotEmpty()) "The transactions below, its own and its subcategories', add up to this amount." else "The transactions below add up to this amount.", PbType.caption, c.inkMuted)
            }
        }
        if (parts.isNotEmpty() && line != null) {
            section("Split")
            item(key = "split") {
                val hues = PbData.hues(c)
                fun hue(i: Int, p: app.passbook.data.Categories.Part) = CategoryColour.of(c, book, p.categoryId, hues[i % hues.size])
                Card {
                    if (parts.size > 1) Box(Modifier.fillMaxWidth().padding(bottom = PbSpace.s3), contentAlignment = Alignment.Center) {
                        Donut(parts.mapIndexed { i, p -> Slice(app.passbook.data.Categories.partName(p, book), p.totalMinor, hue(i, p)) }, chosen, { chosen = it }, centreLabel = name)
                    }
                    parts.forEachIndexed { i, p ->
                        if (chosen != null && chosen != i) return@forEachIndexed
                        if (i > 0 && chosen == null) Rule()
                        Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = if (p.own) "Show only these" else "Open") { if (p.own) chosen = if (chosen == i) null else i else p.categoryId?.let(openCategory) }
                            .padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.padding(end = PbSpace.s2).size(10.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(3.dp)).background(hue(i, p)))
                            Column(Modifier.weight(1f).padding(end = PbSpace.s2)) {
                                T(app.passbook.data.Categories.partName(p, book), PbType.bodyStrong, maxLines = 2)
                                T(plural(p.count, "payment"), PbType.caption, c.inkMuted)
                            }
                            Amount(p.totalMinor, PbType.bodyStrong, showPaise = false)
                            if (!p.own) LineIcon(Glyph.Chevron, c.inkFaint, 20.dp, Modifier.padding(start = PbSpace.s1))
                        }
                    }
                    if (chosen != null) QuietButton("Show the whole of $name", { chosen = null })
                    if (!app.passbook.data.Categories.splitAddsUp(line)) T("A refund larger than what was spent on one part in a month is taken off $name as a whole, so the parts add up to more than ${Money.plain(line.totalMinor)}.", PbType.caption, c.inkMuted, Modifier.padding(top = PbSpace.s2))
                }
            }
        }
        items(shown, key = { "t-${it.id}" }) { r -> TxnCard(r, onClick = { openTxn(r.id) }) }
    }
}

/** Home's line for the tag pinned from its page: what it came to this month and in how many payments, as the tag's page counts them. */
@Composable
private fun PinnedTag(tag: String, rows: List<TxnRow>, accounts: List<Account>, extras: Map<Long, TxnExtras.Extra>, onClick: () -> Unit) {
    val c = LocalPb.current
    val today = remember { MoneyTime.today() }
    val f = remember(tag, rows, accounts, extras) {
        val i = app.passbook.data.TagAnalysis.input(rows, Tags.byId(extras), tag, Tags.outOfSpend(accounts))
        app.passbook.data.TagAnalysis.figures(i.rows, app.passbook.data.TagAnalysis.range(app.passbook.data.TagAnalysis.Period.ThisMonth, today))
    }
    Card(onClick = onClick, padded = false) {
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = PbSpace.s4, vertical = PbSpace.s3), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            TagBadge(tag, 32.dp)
            Column(Modifier.weight(1f)) {
                T(tag, PbType.bodyStrong, maxLines = 1)
                T("This month · ${f.payments} payment${if (f.payments == 1) "" else "s"}", PbType.caption, c.inkMuted, maxLines = 2)
            }
            Amount(f.spentMinor, PbType.rowAmount, showPaise = false)
            LineIcon(Glyph.Chevron, c.inkFaint, 20.dp)
        }
    }
}
