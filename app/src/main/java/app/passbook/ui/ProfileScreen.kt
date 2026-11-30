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

/** The institution in an account name, without "Card" or "Account" after it. */
private fun bankOfName(account: String): String = Brands.bank(account)?.name ?: account

/** One measure of how complete the ledger is: a ring filled to [fraction] with the percentage inside and its name beneath. */
@Composable
private fun HealthRing(fraction: Float, label: String, hue: androidx.compose.ui.graphics.Color, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalPb.current
    val pct = (fraction * 100).toInt()
    Column(modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(PbRadius.md)).clickable(role = Role.Button, onClickLabel = "Open", onClick = onClick)
        .semantics(mergeDescendants = true) { contentDescription = "$label, $pct percent" }.padding(vertical = PbSpace.s2), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(76.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(76.dp).clearAndSetSemantics { }) {
                val w = 8.dp.toPx()
                val inset = Offset(w / 2, w / 2); val box = Size(size.width - w, size.height - w)
                drawArc(c.surfaceRaised, 0f, 360f, false, inset, box, style = Stroke(w))
                if (fraction > 0f) drawArc(hue, -90f, 360f * fraction.coerceIn(0f, 1f), false, inset, box, style = Stroke(w, cap = StrokeCap.Round))
            }
            T("$pct%", PbType.bodyStrong.copy(fontFeatureSettings = "tnum"), maxLines = 1)
        }
        T(label, PbType.caption, c.inkMuted, Modifier.padding(top = PbSpace.s2), maxLines = 1)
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

    val theme by Profile.theme.collectAsStateWithLifecycle()
    val banks = accounts.filter { it.kind == "bank" }
    val cards = accounts.filter { it.kind == "card" }
    val fundCount = if (held.isNotEmpty()) held.size else buys.map { it.scheme }.distinct().size
    val connected = emails > 0
    val hues = PbData.hues(c)
    val chevron: @Composable () -> Unit = { LineIcon(Glyph.Chevron, c.inkFaint, 20.dp) }

    Screen(c.toneHome, "Profile", root = false, onBack = onClose, trailing = {
        androidx.compose.material3.FilledTonalIconButton(onClick = { settings = true }, modifier = Modifier.semantics { contentDescription = "Settings" },
            colors = androidx.compose.material3.IconButtonDefaults.filledTonalIconButtonColors(containerColor = c.ink.copy(alpha = 0.12f))) { LineIcon(Glyph.Gear, c.ink, 22.dp) }
    }) {
        // Who this is: the picture, the name, and the one promise the app makes about where it all lives.
        item(key = "me") {
            Column(Modifier.fillMaxWidth().padding(top = PbSpace.s2, bottom = PbSpace.s4), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(112.dp).clip(CircleShape).background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(hues[0], hues[2], hues[1]))), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(104.dp).clip(CircleShape).background(c.bg), contentAlignment = Alignment.Center) { Avatar(size = 96.dp, onClick = { settings = true }) }
                }
                Gap(PbSpace.s3)
                if (name.isBlank()) PromptChip("Add your name", onClick = { settings = true }) else T(name, PbType.title, maxLines = 1)
                Gap(PbSpace.s2)
                DeltaPill("On this phone only", if (rows.isEmpty()) null else "${rows.size} transactions")
            }
        }
        // What the app holds, as four figures in one strip. Each opens the page behind it.
        item(key = "counts") {
            Card(padded = false) {
                Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min)) {
                    listOf(
                        Triple(banks.size, "Accounts", openNetWorth), Triple(cards.size, if (cards.size == 1) "Card" else "Cards", openCards),
                        Triple(fundCount, if (fundCount == 1) "Fund" else "Funds", openInvest), Triple(bills.count { it.status == Bill.ACTIVE }, "Bills", openBills),
                    ).forEachIndexed { i, (n, label, go) ->
                        if (i > 0) Box(Modifier.padding(vertical = PbSpace.s4).fillMaxHeight().size(width = 1.dp, height = 1.dp).background(c.hairline))
                        Column(Modifier.weight(1f).clickable(role = Role.Button, onClickLabel = "Open $label", onClick = go).padding(vertical = PbSpace.s4), horizontalAlignment = Alignment.CenterHorizontally) {
                            T(n.toString(), PbType.amountLg, maxLines = 1)
                            T(label, PbType.caption, c.inkMuted, maxLines = 1)
                        }
                    }
                }
                // The institutions themselves, by their marks.
                val names = (banks + cards).map { it.name }.distinctBy { Brands.bank(it)?.name ?: it }
                if (names.isNotEmpty()) {
                    Rule()
                    Row(Modifier.fillMaxWidth().padding(horizontal = PbSpace.s4, vertical = PbSpace.s3), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                        names.take(6).forEach { Logo(Brands.bank(it), it, size = 32.dp) }
                        T(names.joinToString(", ") { bankOfName(it) }, PbType.caption, c.inkMuted, Modifier.weight(1f).padding(start = PbSpace.s1), maxLines = 2)
                    }
                }
            }
        }
        // How complete the ledger is, as three rings side by side.
        if (rows.isNotEmpty()) item(key = "health") {
            Card {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label("Ledger health", Modifier.weight(1f))
                    InfoButton("Ledger health", listOf(
                        "How complete the ledger is, out of ${rows.size} transactions.",
                        "Categorised: has a category, whether chosen by Gemini, by a rule or by you.",
                        "Named: the other party is known, not just a reference or handle.",
                        "Confirmed: also found on a bank or card statement, not only in an alert email.",
                    ))
                }
                Gap(PbSpace.s3)
                val total = rows.size.toFloat()
                Row(Modifier.fillMaxWidth()) {
                    HealthRing(rows.count { it.categoryId != null } / total, "Categorised", hues[0], openLedger, Modifier.weight(1f))
                    HealthRing(rows.count { it.payee != null || it.isOwnTransfer } / total, "Named", hues[3], openLedger, Modifier.weight(1f))
                    HealthRing(rows.count { it.inStatement } / total, "Confirmed", c.gain, openSources, Modifier.weight(1f))
                }
            }
        }
        section("Where it comes from")
        item(key = "sources") {
            Card(padded = false) {
                ValueRow("Gmail", if (connected) "$emails emails · " + (lastSync?.let { "checked ${Dates.shortDateTime(it)}" } ?: "connected") else "Not connected",
                    onClick = openSources, leading = { Logo(Brands.gmail, "Gmail") }, trailing = { Pill(if (connected) "Connected" else "Connect", if (connected) PillTone.Ok else PillTone.Stale); chevron() })
                Rule(Modifier.padding(start = 68.dp))
                ValueRow("Email reader", if (hasKey) "Gemini cloud, with the phone as fallback" else "On this phone",
                    onClick = openSources, leading = { IconTile(Glyph.Spark, hues[0]) }, trailing = { chevron() })
                Rule(Modifier.padding(start = 68.dp))
                val read = docs.count { it.status == StatementDoc.READ && it.filename.isNotEmpty() }
                ValueRow("Statements", if (read == 0) "None read yet" else "$read read", onClick = openSources, leading = { IconTile(Glyph.Doc, hues[1]) }, trailing = { chevron() })
            }
        }
        section("Yours to keep")
        item(key = "keep") {
            Card(padded = false) {
                ValueRow("Backup", backupLine, subtitleColor = if (backupAt == null) c.stale else null, onClick = openBackup, leading = { IconTile(Glyph.Copy, c.gain) }, trailing = { chevron() })
                Rule(Modifier.padding(start = 68.dp))
                ValueRow("Documents", if (documentCount == 0) "Payslips, statements, receipts" else "$documentCount ${if (documentCount == 1) "file" else "files"} kept",
                    onClick = openDocuments, leading = { IconTile(Glyph.Doc, hues[2]) }, trailing = { chevron() })
                Rule(Modifier.padding(start = 68.dp))
                ValueRow("Bills", "Recurring payments and what is due", onClick = openBills, leading = { IconTile(Glyph.Bell, hues[1]) }, trailing = { chevron() })
            }
        }
        section("App")
        item(key = "app") {
            Card(padded = false) {
                ValueRow("Appearance", when (theme) { "light" -> "Light"; "dark" -> "Dark"; else -> "Same as phone" }, onClick = { settings = true }, leading = { IconTile(Glyph.Gear, hues[4]) }, trailing = { chevron() })
                Rule(Modifier.padding(start = 68.dp))
                ValueRow("How a sync works", "The stages, shown with sample data", onClick = openPreview, leading = { IconTile(Glyph.Hourglass, hues[7]) }, trailing = { chevron() })
            }
        }
        item(key = "foot") {
            T("Passbook " + runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty() + " · Your ledger is stored only on this phone.",
                PbType.caption, c.inkFaint, Modifier.fillMaxWidth().padding(top = PbSpace.s2, start = PbSpace.s1))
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
