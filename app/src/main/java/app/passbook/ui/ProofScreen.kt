package app.passbook.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.passbook.PassbookApp
import app.passbook.ai.GeminiConsent
import app.passbook.ai.Secrets
import app.passbook.data.Account
import app.passbook.data.PassbookDao
import app.passbook.data.TxnRow
import app.passbook.statements.StatementDoc
import app.passbook.statements.StatementRow
import app.passbook.statements.Statements
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** How a statement's own totals came out. */
enum class ProofTone { Ok, Off, Unknown }

/**
 * The mark of a check: a tick in a teal ring when it adds up, an exclamation in an amber ring when it does not, an empty faint
 * ring when nothing has been checked. Drawn, not an emoji, so it sits on the text's baseline at every text size.
 */
@Composable
fun ProofMark(tone: ProofTone, size: Dp = 20.dp) {
    val c = LocalPb.current
    val ink = when (tone) { ProofTone.Ok -> c.gain; ProofTone.Off -> c.stale; ProofTone.Unknown -> c.inkFaint }
    Box(Modifier.size(size).clip(CircleShape).border(1.5.dp, ink, CircleShape).clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
        when (tone) {
            ProofTone.Ok -> LineIcon(Glyph.Check, ink, size * 0.72f)
            ProofTone.Off -> LineIcon(Glyph.Alert, ink, size * 0.72f)
            ProofTone.Unknown -> {}
        }
    }
}

private val monthYear = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)
private val dm = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

private fun date(s: String?): LocalDate? = s?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

/** Each statement row and the transaction it confirms, found as the ledger builder finds it: same account, same amount, within three days. */
internal fun matchRows(rows: List<StatementRow>, txns: List<TxnRow>): Map<Long, Long> {
    val zone = app.passbook.data.MoneyTime.zone
    val open = txns.filter { it.inStatement }.toMutableList()
    val out = HashMap<Long, Long>()
    for (r in rows) {
        val day = date(r.day) ?: continue
        val hit = open.filter { it.amountMinor == r.amountMinor }
            .map { it to kotlin.math.abs(ChronoUnit.DAYS.between(java.time.Instant.ofEpochMilli(it.postedAt).atZone(zone).toLocalDate(), day)) }
            .filter { it.second <= 3 }.minByOrNull { it.second }?.first ?: continue
        open.remove(hit); out[r.id] = hit.id
    }
    return out
}

/**
 * Proof that the ledger adds up, one statement at a time and newest first: each set out as the sum the bank printed (opening, money
 * in, money out, closing), whether it came out, how its rows met the alerts already read, and the rows themselves, each opening
 * the transaction it confirms. [accountId] narrows it to one account; -1 shows every account.
 */
@Composable
fun ProofScreen(dao: PassbookDao, accountId: Long, onBack: () -> Unit, openTxn: (Long) -> Unit, openStatements: () -> Unit, openReader: () -> Unit) {
    val c = LocalPb.current
    val app = LocalContext.current.applicationContext as PassbookApp
    val sdao = remember(app) { app.statements.dao() }
    val loadedDocs by remember(sdao) { sdao.docs() }.collectAsStateWithLifecycle<List<StatementDoc>?>(null)
    val allRows by remember(sdao) { sdao.rows() }.collectAsStateWithLifecycle(emptyList())
    val accounts by remember(dao) { dao.accounts() }.collectAsStateWithLifecycle(emptyList())
    val txns by remember(dao) { dao.allTxns() }.collectAsStateWithLifecycle(emptyList())
    val sendOn by GeminiConsent.statements.collectAsStateWithLifecycle()
    val heldBack = remember(sendOn) { Statements.notReadWhy(Secrets(app).geminiKey != null, sendOn) }
    val only = accounts.firstOrNull { it.id == accountId }

    Screen(c.toneSources, only?.let { bankOf(it) + if (it.kind == "card") " card" else "" } ?: "Statement check", root = false, onBack = onBack) {
        val all = loadedDocs ?: run { pageSkeleton(); return@Screen }
        val scope = all.filter { it.filename.isNotEmpty() && it.accountKind != Statements.HOLDINGS && (only == null || Proof.belongs(only, it) || it.status != StatementDoc.READ) }
        val read = scope.filter { it.status == StatementDoc.READ }.sortedWith(compareByDescending<StatementDoc> { it.periodTo ?: "" }.thenBy { it.institution })
        val locked = Proof.shut(scope)
        val waiting = Proof.waiting(scope)
        val byDoc = allRows.groupBy { it.docId }

        // What is in the way of a check comes first: a locked file, or files held back by a setting.
        if (locked.isNotEmpty()) item(key = "locked") {
            Notice(ProofTone.Off, if (locked.size == 1) "1 statement needs its password" else "${locked.size} statements need their password",
                "Banks lock statement PDFs. Add the password once and every statement from that bank opens.", "Add the password", openStatements)
        }
        // Canara pass sheets are read on the phone at the next sync, key or no key.
        val held = heldBack?.takeIf { Statements.notReadWhy(false, false, waiting) != null }
        if (waiting.isNotEmpty()) item(key = "waiting") {
            Notice(ProofTone.Unknown, if (waiting.size == 1) "1 statement is waiting to be read" else "${waiting.size} statements are waiting to be read",
                held?.removePrefix("Not read: ")?.replaceFirstChar { it.uppercase() } ?: "They are read at the next sync.",
                if (held != null) "Open the email reader" else null, openReader)
        }
        if (read.isEmpty()) {
            if (locked.isEmpty() && waiting.isEmpty()) item(key = "none") {
                EmptyState(Glyph.Doc, "No statements read yet", "Statements arrive by email at each month's end. Once one is read, this page sets it out as a sum and shows whether it adds up.", c.gain) {
                    QuietButton("Open Statements", openStatements)
                }
            }
            return@Screen
        }

        item(key = "summary") {
            val off = read.count { it.balanced == false }; val unknown = read.count { it.balanced == null }
            Row(Modifier.fillMaxWidth().padding(horizontal = PbSpace.s1, vertical = PbSpace.s2), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
                ProofMark(if (off > 0) ProofTone.Off else if (unknown == read.size) ProofTone.Unknown else ProofTone.Ok, 28.dp)
                Column(Modifier.weight(1f)) {
                    T(when {
                        off > 0 -> "$off of ${read.size} ${if (read.size == 1) "statement does" else "statements do"} not add up"
                        read.size == 1 -> if (unknown == 1) "1 statement read, with no totals to check" else "The statement adds up"
                        unknown == 0 -> if (read.size == 2) "Both statements add up" else "All ${read.size} statements add up"
                        else -> "${read.size - unknown} of ${read.size} statements add up"
                    }, PbType.heading)
                    T("Opening balance plus every row equals the closing balance the bank printed.", PbType.caption, c.inkMuted)
                }
            }
        }
        read.forEach { d ->
            item(key = "doc-${d.id}") {
                val account = accounts.firstOrNull { Proof.belongs(it, d) }
                val mine = byDoc[d.id].orEmpty()
                val accountTxns = remember(account, txns) { if (account == null) emptyList() else txns.filter { it.accountName == account.name && it.masked == account.masked } }
                StatementBlock(d, account, mine, accountTxns, openTxn)
            }
        }
    }
}

/** A line across the top of the page about something that stops a check, with the one thing to do about it. */
@Composable
private fun Notice(tone: ProofTone, title: String, text: String, action: String?, onAction: () -> Unit) {
    val c = LocalPb.current
    Card {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            Box(Modifier.padding(top = 2.dp)) { ProofMark(tone) }
            Column(Modifier.weight(1f)) {
                T(title, PbType.bodyStrong, if (tone == ProofTone.Off) c.stale else c.ink)
                T(text, PbType.caption, c.inkMuted)
            }
        }
        if (action != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { QuietButton(action, onAction) }
    }
}

/** One line of the sum: what it is on the left, the operator and the figure in a right-aligned column of tabular digits. */
@Composable
internal fun SumLine(label: String, op: String, minor: Long?, strong: Boolean = false, paise: Boolean = true) {
    val c = LocalPb.current
    val style = if (strong) PbType.heading.copy(fontFeatureSettings = "tnum") else PbType.body.copy(fontFeatureSettings = "tnum")
    Row(Modifier.fillMaxWidth().heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
        // The operator leads in a column of its own, as a sum is written down the margin; the figures keep a clean right edge.
        T(op, style.copy(fontWeight = FontWeight.Medium), if (strong) c.ink else c.inkMuted, Modifier.width(PbSpace.s5))
        T(label, if (strong) PbType.bodyStrong else PbType.body, if (strong) c.ink else c.inkMuted, Modifier.weight(1f).padding(end = PbSpace.s3), maxLines = 2)
        if (minor != null) Amount(minor, style, showPaise = paise) else T("Not printed", PbType.caption, c.inkFaint)
    }
}

@Composable
private fun StatementBlock(d: StatementDoc, account: Account?, rows: List<StatementRow>, accountTxns: List<TxnRow>, openTxn: (Long) -> Unit) {
    val c = LocalPb.current
    var expanded by rememberSaveable(d.id) { mutableStateOf(false) }
    val card = d.accountKind == "card"
    val from = date(d.periodFrom); val to = date(d.periodTo)
    val moneyIn = rows.filter { it.amountMinor > 0 }.sumOf { it.amountMinor }
    val moneyOut = rows.filter { it.amountMinor < 0 }.sumOf { -it.amountMinor }
    val tone = when (d.balanced) { true -> ProofTone.Ok; false -> ProofTone.Off; null -> ProofTone.Unknown }
    val gap = Proof.gapMinor(d, rows.sumOf { it.amountMinor })
    val matched = remember(rows, accountTxns) { matchRows(rows, accountTxns) }
    val unmatchedAlerts = remember(accountTxns, from, to) {
        if (from == null || to == null) 0 else accountTxns.count { t ->
            val day = java.time.Instant.ofEpochMilli(t.postedAt).atZone(app.passbook.data.MoneyTime.zone).toLocalDate()
            !t.inStatement && !day.isBefore(from) && !day.isAfter(to.minusDays(3))
        }
    }
    Card(Modifier.animateContentSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            Logo(Brands.bank(account?.name ?: d.institution.orEmpty()), account?.name ?: d.institution.orEmpty(), size = 36.dp)
            Column(Modifier.weight(1f)) {
                T((account?.let(::bankOf) ?: d.institution.orEmpty()) + (if (card) " card" else "") + (d.last4?.let { " " + Masked.digits(it) } ?: ""), PbType.bodyStrong, maxLines = 1)
                T(listOfNotNull(to?.format(monthYear), if (from != null && to != null) "${from.format(dm)} – ${to.format(dm)}" else null).joinToString(" · "), PbType.caption, c.inkMuted, maxLines = 1)
            }
        }
        Gap(PbSpace.s4)
        // The sum, set out as the statement prints it. For a card the figures are what is owed, so purchases add and payments take away.
        if (card) {
            SumLine("Owed at the start", "", d.openingMinor?.let { -it })
            SumLine("Purchases and charges", "+", moneyOut)
            SumLine("Payments and refunds", "−", moneyIn)
        } else {
            SumLine("Opening balance", "", d.openingMinor)
            SumLine("Money in", "+", moneyIn)
            SumLine("Money out", "−", moneyOut)
        }
        Gap(PbSpace.s1); Rule(); Gap(PbSpace.s1)
        SumLine(if (card) "Owed at the close" else "Closing balance", "=", d.closingMinor?.let { if (card) -it else it }, strong = true)
        // A double rule under the total, as a ledger closes a sum.
        Rule(); Gap(2.dp); Rule()
        Gap(PbSpace.s3)
        Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
            ProofMark(tone, 18.dp)
            T(when (tone) {
                ProofTone.Ok -> "Adds up"
                ProofTone.Off -> if (gap != null && gap != 0L) "Off by ${Money.plain(kotlin.math.abs(gap), paise = gap % 100 != 0L)}" else "Does not add up"
                ProofTone.Unknown -> "Not checked: the statement prints no totals"
            }, PbType.bodyStrong, when (tone) { ProofTone.Ok -> c.gain; ProofTone.Off -> c.stale; ProofTone.Unknown -> c.inkMuted })
        }
        Gap(PbSpace.s1)
        T(ProofWords.counts(d.matched, d.added, unmatchedAlerts), PbType.caption, c.inkMuted)
        if (rows.isNotEmpty()) {
            Gap(PbSpace.s3); Rule()
            val shown = if (expanded) rows else rows.take(4)
            shown.forEachIndexed { i, r ->
                if (i > 0) Rule(Modifier.padding(start = 56.dp))
                RowLine(r, matched[r.id]?.let { id -> accountTxns.firstOrNull { it.id == id }?.payee }, matched[r.id]?.let { id -> { openTxn(id) } })
            }
            if (rows.size > 4) {
                Rule()
                QuietButton(if (expanded) "Show fewer" else "Show all ${rows.size} transactions", { expanded = !expanded }, Modifier.padding(top = PbSpace.s1))
            }
        }
    }
}

/** What a statement's proof says in words, apart from the screen so it is tested. */
internal object ProofWords {
    /**
     * How a statement compares with the bank's alerts, in sentences: how many of its transactions an alert had already announced,
     * how many only the statement knew of, and whether any alert from its dates is not in it. It used to read "76 rows matched to
     * alerts · 12 added from the statement · 0 alerts with no row", which takes knowing how the ledger is built to follow.
     */
    fun counts(matched: Int, added: Int, alertsNotInIt: Int): String = listOf(
        if (matched == 1) "1 transaction matches an alert." else "$matched transactions match an alert.",
        when (added) { 0 -> "None came from the statement alone."; 1 -> "1 more came from the statement alone."; else -> "$added more came from the statement alone." },
        when (alertsNotInIt) { 0 -> "No alert is missing from the statement."; 1 -> "1 alert is not in the statement."; else -> "$alertsNotInIt alerts are not in the statement." },
    ).joinToString(" ")

    /** Under an account's statements: how much of what the account shows a statement has confirmed. Nothing to say for an account with no transactions. */
    fun inStatements(inStatement: Int, all: Int): String? = when {
        all == 0 -> null
        all == 1 -> if (inStatement == 1) "Its 1 transaction is in a statement" else "Its 1 transaction is not in a statement yet"
        inStatement == all -> "All $all transactions are in a statement"
        inStatement == 0 -> "None of the $all transactions is in a statement yet"
        else -> "$inStatement of $all transactions are in a statement"
    }
}

/** One row of the statement as the bank printed it: its day, what it says, and its amount. Opens the transaction it confirms. */
@Composable
private fun RowLine(r: StatementRow, ledgerPayee: String?, onClick: (() -> Unit)?) {
    val c = LocalPb.current
    val day = date(r.day)
    Row(
        Modifier.fillMaxWidth().heightIn(min = PbSpace.s8)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClickLabel = "Open the transaction", onClick = onClick) else Modifier)
            .padding(vertical = PbSpace.s2),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3),
    ) {
        // The day as a small two-line stamp, so the eye can run down the dates.
        Column(Modifier.width(44.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            T(day?.dayOfMonth?.toString() ?: "", PbType.bodyStrong.copy(fontFeatureSettings = "tnum"), c.ink, maxLines = 1)
            T(day?.format(DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH)) ?: "", PbType.caption, c.inkMuted, maxLines = 1)
        }
        Column(Modifier.weight(1f)) {
            // The name the statement gives, else the tidied name the ledger already has for the transaction this row confirms.
            val name = (r.payee ?: ledgerPayee)?.let { brandAlias(it) ?: it }
            T(name ?: r.description, PbType.body, maxLines = 1)
            // The bank's own words, under a name; when there is no name they are the title already.
            if (name != null) T(r.description, PbType.caption, c.inkFaint, maxLines = 1)
        }
        // Quieter than the sum above: the rows are the working, the sum is the answer.
        Amount(r.amountMinor, PbType.body.copy(fontFeatureSettings = "tnum"), showSign = true, tint = if (r.amountMinor > 0) c.gain else null)
        if (onClick != null) LineIcon(Glyph.Chevron, c.inkFaint, 18.dp)
    }
}
