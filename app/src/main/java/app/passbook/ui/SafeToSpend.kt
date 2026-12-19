package app.passbook.ui

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.passbook.bills.RegularPayments
import app.passbook.data.Categories
import app.passbook.data.HomeDao
import app.passbook.data.MoneyTime
import app.passbook.data.PassbookDao
import app.passbook.data.Spending
import app.passbook.data.TxnRow
import app.passbook.data.counted
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** What reaches the bank each month after tax, as the owner typed it. Kept with the budget's limits, under its own key. */
object TakeHomePay {
    /** The key the phone build has always kept it under: a change here loses everyone's figure. */
    const val KEY = "flex.income"
    private const val PREFS = "passbook-budget"
    val minor = MutableStateFlow<Long?>(null)

    /** Read from the budget's settings, which [BudgetStore.load] has open. */
    internal fun load(all: Map<String, *>) { minor.value = all[KEY]?.let { (it as? Long) ?: it.toString().toLongOrNull() }?.takeIf { it > 0 } }

    /** A null or zero [value] goes back to the salary found in the payments. Kept as text, so it travels in a backup with the rest. */
    fun set(context: Context, value: Long?) {
        val e = app.passbook.data.OwnerPrefs.of(context, PREFS).edit()
        if (value == null || value <= 0) e.remove(KEY) else e.putString(KEY, value.toString())
        e.commit(); minor.value = value?.takeIf { it > 0 }
    }
}

/**
 * What is left for everyday spending this month once regular payments, SIPs and goals are met: take-home pay, less the regular
 * payments of the month (paid and still due), the SIPs, what the goals still need this month, and what has gone day to day so
 * far. Pure; [rememberSafeToSpend] feeds it.
 */
object SafeToSpend {
    data class Month(val incomeMinor: Long, val incomeFound: Boolean, val regularMinor: Long, val sipMinor: Long, val goalsMinor: Long, val dayToDayMinor: Long, val daysLeft: Int) {
        /** Negative once more has gone than the month allows. */
        val safeMinor: Long get() = incomeMinor - regularMinor - sipMinor - goalsMinor - dayToDayMinor
    }

    /**
     * Money in filed under Salary in the newest month that has any, this month or the one before: a salary paid on the last
     * working day lands in the month before the one it pays for. Money back is never income.
     */
    fun salaryFound(rows: List<TxnRow>, today: LocalDate, zone: ZoneId = MoneyTime.zone): Long {
        val salary = rows.counted().filter { it.amountMinor > 0 && !Spending.isRefund(it) && Categories.current.rootName(it.categoryId, it.categoryName) == "Salary" }
        fun inMonth(m: YearMonth) = salary.filter { YearMonth.from(Instant.ofEpochMilli(it.postedAt).atZone(zone)) == m }.sumOf { it.amountMinor }
        val now = YearMonth.from(today)
        return inMonth(now).takeIf { it > 0 } ?: inMonth(now.minusMonths(1))
    }

    /**
     * The month. [regular] is this month's regular payments ([RegularPayments.month]); [spentMinor] all spending this month, of
     * which what went on regular payments is taken out to leave the day-to-day part. Null with no pay typed in and none found.
     */
    fun month(storedMinor: Long?, foundMinor: Long, regular: RegularPayments.Month, spentMinor: Long, sipMinor: Long, goalsMinor: Long, today: LocalDate): Month? {
        val income = storedMinor ?: foundMinor.takeIf { it > 0 } ?: return null
        val daysLeft = YearMonth.from(today).lengthOfMonth() - today.dayOfMonth + 1
        return Month(income, storedMinor == null, regular.paidMinor + regular.dueMinor, sipMinor, goalsMinor, (spentMinor - regular.paidMinor).coerceAtLeast(0), daysLeft)
    }

    /** "₹420 a day, about ₹2,940 a week, for 12 days", or how far past it the month has gone. */
    fun pace(m: Month): String {
        val safe = m.safeMinor
        if (safe <= 0) return "Passed by ${Money.plain(-safe)} this month"
        val day = safe / m.daysLeft
        return "${Money.plain(day)} a day, about ${Money.plain(day * 7)} a week, for ${if (m.daysLeft == 1) "the last day" else "${m.daysLeft} days"}"
    }

    /** How the figure is worked out, a line each, in the order they are taken away. */
    fun how(m: Month): List<String> = buildList {
        add("${Money.plain(m.incomeMinor)} take-home pay" + if (m.incomeFound) ", found in your payments" else "")
        add("minus ${Money.plain(m.regularMinor)} in regular payments this month")
        if (m.sipMinor > 0) add("minus ${Money.plain(m.sipMinor)} in SIPs")
        if (m.goalsMinor > 0) add("minus ${Money.plain(m.goalsMinor)} for your goals")
        add("minus ${Money.plain(m.dayToDayMinor)} spent day to day so far")
    }

    const val NO_PAY = "Passbook works out what is left for everyday spending once bills, SIPs and goals are met. No regular salary was found in your payments yet."
}

/** The month as it stands, with the salary found and the pay typed in. [month] is null until there is a pay to work from. */
data class SafeToSpendState(val month: SafeToSpend.Month?, val foundMinor: Long, val storedMinor: Long?)

/** Null while the payments, bills, goals and funds load. */
@Composable
fun rememberSafeToSpend(dao: PassbookDao, homeDao: HomeDao): SafeToSpendState? {
    val today = remember { MoneyTime.today() }
    val thisKey = remember { Dates.monthKey(Dates.currentMonth()) }
    val txns by remember(dao) { dao.allTxns() }.collectAsStateWithLifecycle(null as List<TxnRow>?)
    val spend by remember(homeDao) { homeDao.spendRows(listOf(thisKey)) }.collectAsStateWithLifecycle(null as List<app.passbook.ai.Spend>?)
    val stored by TakeHomePay.minor.collectAsStateWithLifecycle()
    val goals by GoalStore.goals.collectAsStateWithLifecycle()
    val bills = rememberTrackedBills(today)
    val money = rememberGoalMoney(dao, goals)
    return remember(txns, spend, stored, bills, money) {
        val all = txns; val rows = spend; val b = bills; val m = money
        if (all == null || rows == null || b == null || m == null) return@remember null
        val regular = RegularPayments.goingOut(all, b, today)
        val month = RegularPayments.month(regular, rows.filter { it.amountMinor > 0 }.map { it.postedAt to it.amountMinor }, YearMonth.from(today),
            back = rows.filter { it.amountMinor < 0 }.map { it.payee to -it.amountMinor })
        val found = SafeToSpend.salaryFound(all, today)
        SafeToSpendState(SafeToSpend.month(stored, found, month, Budgets.spent(rows), m.sipMonthlyMinor, m.stillThisMonth(goals, today), today), found, stored)
    }
}

/** Budget's card: the figure, how far it goes a day, and how it is worked out on a tap. Asks for the pay when none is known. */
@Composable
fun SafeToSpendCard(s: SafeToSpendState, onChangePay: () -> Unit) {
    val c = LocalPb.current
    val m = s.month
    Card {
        if (m == null) {
            T("Safe to spend", PbType.heading)
            Gap(PbSpace.s1)
            T(SafeToSpend.NO_PAY, PbType.body, c.inkMuted)
            Gap(PbSpace.s2)
            PrimaryButton("Enter your take-home pay", onChangePay)
            return@Card
        }
        var open by rememberSaveable { mutableStateOf(false) }
        T("Safe to spend this month", PbType.body, c.inkMuted)
        Amount(m.safeMinor.coerceAtLeast(0), PbType.amountLg, showPaise = false)
        T(SafeToSpend.pace(m), PbType.bodyStrong, if (m.safeMinor <= 0) c.stale else c.ink, Modifier.padding(top = PbSpace.s1))
        AnimatedVisibility(open) {
            Column(Modifier.fillMaxWidth().padding(top = PbSpace.s3).readAsOne(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                SafeToSpend.how(m).forEach { T(it, PbType.caption, c.inkMuted) }
            }
        }
        Gap(PbSpace.s1)
        Row(Modifier.offset(x = -PbSpace.s3), horizontalArrangement = Arrangement.spacedBy(PbSpace.s1)) {
            QuietButton(if (open) "Hide how" else "How it is worked out", { open = !open })
            QuietButton("Change pay", onChangePay)
        }
    }
}

/** Home's line: the figure and the day's share, or a pointer to Budget while no pay is known. A tap opens Budget. */
@Composable
fun SafeToSpendLine(s: SafeToSpendState, openBudget: () -> Unit) {
    val c = LocalPb.current
    val m = s.month
    Row(Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(PbRadius.lg)).clickable(role = Role.Button, onClickLabel = "See what is safe to spend", onClick = openBudget)
        .heightIn(min = 56.dp).padding(horizontal = PbSpace.s4, vertical = PbSpace.s3), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).readAsOne()) {
            if (m == null) T("Enter your take-home pay on Budget", PbType.body, c.inkMuted)
            else {
                T(Money.plain(m.safeMinor.coerceAtLeast(0)) + " safe to spend", PbType.bodyStrong)
                T(SafeToSpend.pace(m), PbType.caption, if (m.safeMinor <= 0) c.stale else c.inkMuted)
            }
        }
        LineIcon(Glyph.Chevron, c.inkFaint, 18.dp, Modifier.unspoken())
    }
}

/** The sheet for the pay: typed in, or back to the salary found in the payments. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun TakeHomePaySheet(s: SafeToSpendState, onDone: () -> Unit) {
    val c = LocalPb.current
    val context = LocalContext.current
    var draft by remember { mutableStateOf(((s.storedMinor ?: s.foundMinor.takeIf { it > 0 }) ?: 0L).let { if (it > 0) (it / 100).toString() else "" }) }
    PbSheet(onDismissRequest = onDone, containerColor = c.surface, contentColor = c.ink) {
        SheetForm(actions = {
            PrimaryButton("Save", { TakeHomePay.set(context, draft.toLongOrNull()?.times(100)); onDone() }, enabled = (draft.toLongOrNull() ?: 0) > 0)
            if (s.storedMinor != null && s.foundMinor > 0) QuietButton("Use the salary found in my payments", { TakeHomePay.set(context, null); onDone() })
        }) {
            Heading("Take-home pay")
            T("What reaches your bank each month after tax. It stays on this phone.", PbType.caption, c.inkMuted)
            EntryField(draft, { draft = it.filter(Char::isDigit).take(9) }, "Rupees a month", number = true)
        }
    }
}
