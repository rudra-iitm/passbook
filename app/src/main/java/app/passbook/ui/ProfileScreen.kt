package app.passbook.ui

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.passbook.PassbookApp
import app.passbook.ai.Secrets
import app.passbook.bills.Bill
import app.passbook.bills.BillsDao
import app.passbook.data.PassbookDao
import app.passbook.statements.StatementDoc
import app.passbook.sync.SyncState
import kotlinx.coroutines.flow.MutableStateFlow

/** The one thing the app keeps about its owner: the name to show. Stored in preferences on this phone only. */
object Profile {
    private const val PREFS = "passbook-profile"
    val name = MutableStateFlow("")
    /** "system", "light" or "dark". Follows the phone until the owner picks one. */
    val theme = MutableStateFlow("system")
    fun load(context: Context) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        name.value = p.getString("name", "").orEmpty()
        theme.value = p.getString("theme", "system").takeIf { it in setOf("system", "light", "dark") } ?: "system"
    }
    fun setTheme(context: Context, value: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("theme", value).apply()
        theme.value = value
    }
    fun setName(context: Context, value: String) {
        val v = value.trim().take(40)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("name", v).apply()
        name.value = v
    }
    fun initials(name: String): String = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(2).joinToString("") { it.first().uppercase() }
}

/** The owner's mark: initials once a name is set, a person outline until then. With [onClick] it is a button. */
@Composable
fun Avatar(modifier: Modifier = Modifier, size: Dp = 40.dp, onClick: (() -> Unit)? = null) {
    val c = LocalPb.current
    val name by Profile.name.collectAsStateWithLifecycle()
    val letters = Profile.initials(name)
    Box(
        modifier.size(size).clip(CircleShape).background(c.surfaceRaised)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .semantics { contentDescription = if (onClick != null) "Profile" else "Your profile picture" },
        contentAlignment = Alignment.Center,
    ) {
        if (letters.isEmpty()) LineIcon(Glyph.Person, c.ink, size * 0.55f)
        else T(letters, PbType.bodyStrong.copy(fontSize = (size.value * 0.36f).sp, fontWeight = FontWeight.SemiBold), c.ink)
    }
}

/** A share shown as a ring: how much of something is done. */
@Composable
private fun Ring(fraction: Float, modifier: Modifier = Modifier) {
    val c = LocalPb.current
    Canvas(modifier.size(36.dp).clearAndSetSemantics { }) {
        val w = 4.dp.toPx()
        drawArc(c.surfaceRaised, 0f, 360f, false, Offset(w / 2, w / 2), Size(size.width - w, size.height - w), style = Stroke(w))
        drawArc(c.ink, -90f, 360f * fraction.coerceIn(0f, 1f), false, Offset(w / 2, w / 2), Size(size.width - w, size.height - w), style = Stroke(w, cap = StrokeCap.Round))
    }
}

/** One square of the profile grid: what it is, how many there are, and where a tap leads. */
@Composable
private fun CountTile(glyph: Glyph, count: Int, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalPb.current
    Card(modifier, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(c.surfaceRaised), contentAlignment = Alignment.Center) { LineIcon(glyph, c.ink, 22.dp) }
            T(count.toString(), PbType.section, modifier = Modifier.weight(1f).padding(start = PbSpace.s2), maxLines = 1)
        }
        Gap(PbSpace.s4)
        T(label, PbType.body, c.inkMuted, maxLines = 2)
    }
}

/**
 * The profile page, opened from the avatar on Home: who you are, the places you would go to change how the app is fed,
 * a grid counting what it holds for you, and how complete the ledger is. The gear opens the few settings there are.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    dao: PassbookDao, billsDao: BillsDao, onClose: () -> Unit, openSources: () -> Unit, openInvest: () -> Unit, openLedger: () -> Unit,
    openCards: () -> Unit, openNetWorth: () -> Unit, openBills: () -> Unit, openPreview: () -> Unit, openBackup: () -> Unit = {}, openDocuments: () -> Unit = {},
) {
    val c = LocalPb.current
    val context = LocalContext.current
    val host = context.applicationContext as PassbookApp
    val name by Profile.name.collectAsStateWithLifecycle()
    val accounts by androidx.compose.runtime.remember(dao) { dao.accounts() }.collectAsStateWithLifecycle(emptyList())
    val rows by androidx.compose.runtime.remember(dao) { dao.allTxns() }.collectAsStateWithLifecycle(emptyList())
    val emails by androidx.compose.runtime.remember(dao) { dao.emailCount() }.collectAsStateWithLifecycle(0)
    val buys by androidx.compose.runtime.remember(dao) { dao.fundBuys() }.collectAsStateWithLifecycle(emptyList())
    val docs by remember(host) { host.statements.dao().docs() }.collectAsStateWithLifecycle(emptyList())
    val held by remember(host) { host.statements.dao().latestHoldings() }.collectAsStateWithLifecycle(emptyList())
    val bills by androidx.compose.runtime.remember(billsDao) { billsDao.bills() }.collectAsStateWithLifecycle(emptyList())
    val lastSync by SyncState.lastSyncAt.collectAsStateWithLifecycle()
    val hasKey = remember { Secrets(context).geminiKey != null }
    var settings by remember { mutableStateOf(false) }
    // Read each time the page is shown, so it is right on the way back from the Backup page.
    val backupAt = listOfNotNull(app.passbook.backup.BackupRunner.lastBackupAt(context), app.passbook.backup.DriveBackup.lastAt(context)).maxOrNull()
    val documentCount by remember { (context.applicationContext as app.passbook.PassbookApp).db.documentDao().count() }.collectAsStateWithLifecycle(0)
    val backupLine = backupAt?.let { "Last saved ${Dates.shortDateTime(it)}" } ?: "Never saved outside the app"

    Screen(c.toneNeutral, "Profile", root = false, onBack = onClose, trailing = {
        androidx.compose.material3.FilledTonalIconButton(onClick = { settings = true }, modifier = Modifier.semantics { contentDescription = "Settings" },
            colors = androidx.compose.material3.IconButtonDefaults.filledTonalIconButtonColors(containerColor = c.surfaceRaised)) { LineIcon(Glyph.Gear, c.ink, 22.dp) }
    }) {
        item(key = "me") {
            Column(Modifier.fillMaxWidth().padding(vertical = PbSpace.s3), horizontalAlignment = Alignment.CenterHorizontally) {
                Avatar(size = 96.dp)
                Gap(PbSpace.s3)
                if (name.isBlank()) PromptChip("Your name", onClick = { settings = true }) else T(name, PbType.title, maxLines = 1)
                Gap(PbSpace.s1)
                T("Everything here is kept on this phone", PbType.caption, c.inkMuted)
            }
        }
        item(key = "options") {
            Card(padded = false) {
                ValueRow("Sources", if (emails == 0) "Gmail is not connected" else "Gmail · " + (lastSync?.let { "checked ${Dates.shortDateTime(it)}" } ?: "connected"),
                    onClick = openSources, leading = { IconTile(Glyph.Mail, PbData.hues(c)[3]) }, trailing = { LineIcon(Glyph.Chevron, c.inkFaint, 20.dp) })
                Rule()
                ValueRow("Email reader", if (hasKey) "Gemini cloud, with the phone as fallback" else "On this phone",
                    onClick = openSources, leading = { IconTile(Glyph.Spark, PbData.hues(c)[0]) }, trailing = { Pill(if (hasKey) "On" else "Off", if (hasKey) PillTone.Ok else PillTone.Neutral); LineIcon(Glyph.Chevron, c.inkFaint, 20.dp) })
                Rule()
                ValueRow("Bills", "Recurring payments and what is due", onClick = openBills, leading = { IconTile(Glyph.Bell, PbData.hues(c)[1]) }, trailing = { LineIcon(Glyph.Chevron, c.inkFaint, 20.dp) })
                Rule()
                ValueRow("Documents", if (documentCount == 0) "Payslips, statements, receipts" else "$documentCount ${if (documentCount == 1) "file" else "files"} kept",
                    onClick = openDocuments, leading = { IconTile(Glyph.Doc, PbData.hues(c)[2]) }, trailing = { LineIcon(Glyph.Chevron, c.inkFaint, 20.dp) })
                Rule()
                ValueRow("Backup", backupLine, subtitleColor = if (backupAt == null) c.stale else null,
                    onClick = openBackup, leading = { IconTile(Glyph.Copy, c.gain) }, trailing = { LineIcon(Glyph.Chevron, c.inkFaint, 20.dp) })
                Rule()
                ValueRow("Workflow preview", "The sync stages, with sample data", onClick = openPreview, leading = { IconTile(Glyph.Hourglass, c.inkMuted) }, trailing = { LineIcon(Glyph.Chevron, c.inkFaint, 20.dp) })
            }
        }
        item(key = "grid") {
            Column(verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
                val tiles = listOf<Triple<Glyph, Pair<Int, String>, () -> Unit>>(
                    Triple(Glyph.Bank, accounts.count { it.kind == "bank" } to "Bank accounts", openNetWorth),
                    Triple(Glyph.CardIcon, accounts.count { it.kind == "card" } to "Credit cards", openCards),
                    Triple(Glyph.Chart, (if (held.isNotEmpty()) held.size else buys.map { it.scheme }.distinct().size) to "Investments", openInvest),
                    Triple(Glyph.Doc, docs.count { it.status == StatementDoc.READ && it.filename.isNotEmpty() } to "Statements read", openSources),
                    Triple(Glyph.Mail, emails to "Emails", openSources),
                    Triple(Glyph.Bell, bills.count { it.status == Bill.ACTIVE } to "Bills tracked", openBills),
                )
                tiles.chunked(2).forEach { pair ->
                    Row(Modifier.height(androidx.compose.foundation.layout.IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) { pair.forEach { (g, v, go) -> CountTile(g, v.first, v.second, go, Modifier.weight(1f).fillMaxHeight()) } }
                }
            }
        }
        if (rows.isNotEmpty()) {
            item(key = "stats-head") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    T("Statistics", PbType.section, modifier = Modifier.weight(1f))
                    InfoButton("Statistics", listOf(
                        "How complete the ledger is, out of ${rows.size} transactions.",
                        "Categorised: has a category, whether chosen by Gemini, by a rule or by you.",
                        "Named: the other party is known, not just a reference or handle.",
                        "Confirmed: also found on a bank or card statement, not only in an alert email.",
                    ))
                }
            }
            item(key = "stats") {
                Card(padded = false) {
                    val total = rows.size.toFloat()
                    val stats = listOf(
                        Triple(rows.count { it.categoryId != null } / total, "Transactions categorised", openLedger),
                        Triple(rows.count { it.payee != null || it.isOwnTransfer } / total, "Transactions with a named payee", openLedger),
                        Triple(rows.count { it.inStatement } / total, "Transactions confirmed by a statement", openSources),
                    )
                    stats.forEachIndexed { i, (f, label, go) ->
                        if (i > 0) Rule()
                        ValueRow("${(f * 100).toInt()}%", label, onClick = go, leading = { Ring(f) }, trailing = { LineIcon(Glyph.Chevron, c.inkFaint, 20.dp) })
                    }
                }
            }
        }
    }

    if (settings) androidx.compose.material3.ModalBottomSheet(onDismissRequest = { settings = false }, containerColor = c.surface, contentColor = c.ink) {
        var draft by remember { mutableStateOf(name) }
        Column(Modifier.padding(horizontal = PbSpace.s5).padding(bottom = PbSpace.s6), verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            T("Settings", PbType.section)
            EntryField(draft, { draft = it }, "Your name")
            T("Shown on the profile and as your initials on Home. It stays on this phone.", PbType.caption, c.inkMuted)
            PrimaryButton("Save", { Profile.setName(context, draft); settings = false })
            Rule()
            T("Appearance", PbType.bodyStrong)
            val theme by Profile.theme.collectAsStateWithLifecycle()
            Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                listOf("system" to "Same as phone", "light" to "Light", "dark" to "Dark").forEach { (key, label) -> ChoiceChip(label, selected = theme == key, onClick = { Profile.setTheme(context, key) }) }
            }
            Rule()
            T("Your mail, transactions, statements and keys are stored only on this phone. Email and statement text is sent to Gemini to be read when a key is saved; merchant logos are fetched from Google's icon service by the merchant's web address. Nothing else leaves the device.", PbType.caption, c.inkMuted)
            T("Passbook " + runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty(), PbType.caption, c.inkFaint)
        }
    }
}
