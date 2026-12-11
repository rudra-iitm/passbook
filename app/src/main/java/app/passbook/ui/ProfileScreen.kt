package app.passbook.ui

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.imePadding
import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.passbook.PassbookApp
import app.passbook.ai.Secrets
import app.passbook.bills.Bill
import app.passbook.bills.BillsDao
import app.passbook.data.PassbookDao
import app.passbook.statements.StatementDoc
import app.passbook.sync.SyncState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * What the app keeps about its owner and how it is set up, in preferences on this phone only. Two kinds of thing, kept apart.
 *
 * The owner's own, which belong to a ledger: the name, and whether logos are fetched from the web. While sample data is open
 * these are read from and written to a file of their own ([app.passbook.data.OwnerPrefs.SAMPLE_SUFFIX], as budgets, goals, tags and
 * routines are), so a name typed while looking around is never put in the real profile and is gone once sample data is left. A yes
 * to web logos given over made-up merchants is not a yes to asking Google about real ones, so that is the sample's own too.
 *
 * The phone's, which stay in the one file whichever data is open: the look and the app lock. The look is how the app is drawn on
 * this phone and says nothing about a ledger. The lock guards the app's door: the real ledger is one tap behind sample data (Leave
 * on Home), and the home-screen widget and the notices read the lock straight from this file with no page open, so a lock that
 * lapsed or was set aside on sample data would leave real figures in the open. The first-run guide on Home is the real ledger's
 * as well; it is not shown on sample data, so nothing there writes it.
 */
object Profile {
    private const val PREFS = "passbook-profile"
    val name = MutableStateFlow("")
    /** "system", "light" or "dark". Follows the phone until the owner picks one. */
    val theme = MutableStateFlow("system")
    /** Whether opening the app asks for the phone's fingerprint, face or screen lock ([AppLock]). */
    val lock = MutableStateFlow(false)
    /** Whether merchant logos are fetched from the internet. Off: every merchant shows its initials and nothing is asked of any server. */
    val webLogos = MutableStateFlow(false)
    /** Whether the first-run guide on Home has been dismissed. */
    val guided = MutableStateFlow(true)
    /** Which data the values above were last read for: sample or the owner's own. Null until the first [load]. */
    @Volatile private var loadedFor: Boolean? = null

    /** Whether sample data is open. The app object is asked directly when it is the context: its own applicationContext is not itself until Android has finished creating it. */
    private fun onSample(context: Context): Boolean = ((context as? PassbookApp) ?: (context.applicationContext as? PassbookApp))?.demo == true
    /** The file for what belongs to a ledger: the real profile, or its twin while sample data is open. */
    internal fun ownFile(sample: Boolean): String = if (sample) PREFS + app.passbook.data.OwnerPrefs.SAMPLE_SUFFIX else PREFS
    private fun phone(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun own(context: Context, sample: Boolean) = context.getSharedPreferences(ownFile(sample), Context.MODE_PRIVATE)

    fun setGuided(context: Context, done: Boolean) { phone(context).edit().putBoolean("guided", done).apply(); guided.value = done }
    fun setLock(context: Context, on: Boolean) { phone(context).edit().putBoolean("lock", on).apply(); lock.value = on; PassbookWidget.refresh(context) }
    fun setWebLogos(context: Context, on: Boolean, sample: Boolean = onSample(context)) { own(context, sample).edit().putBoolean("webLogos", on).apply(); webLogos.value = on }

    /**
     * Reads the profile again if the data now open is not the data it was last read for. Sample data is normally entered by a restart,
     * which reads everything afresh, but a debug launch can switch to it after the app has started; the avatar on every tab calls this,
     * so no page shows the other ledger's name.
     */
    fun ensure(context: Context) { val sample = onSample(context); if (loadedFor != sample) load(context, sample) }

    fun load(context: Context, sample: Boolean = onSample(context)) {
        val p = phone(context)
        // Decided once and written down. Called as the app starts, before the ledger is opened: a ledger file already there means an install from before.
        // It is a decision about the real ledger, so it is not made (and the real file not written) while sample data is open.
        if (!sample && !p.contains("webLogos")) p.edit().putBoolean("webLogos", firstWebLogos(context.getDatabasePath("passbook.db").exists())).commit()
        val mine = own(context, sample)
        name.value = mine.getString("name", "").orEmpty()
        // On sample data logos from the web start off, whatever the owner chose for their own.
        webLogos.value = mine.getBoolean("webLogos", false)
        theme.value = p.getString("theme", "system").takeIf { it in setOf("system", "light", "dark") } ?: "system"
        lock.value = p.getBoolean("lock", false); guided.value = p.getBoolean("guided", false)
        loadedFor = sample
    }
    fun setTheme(context: Context, value: String) {
        phone(context).edit().putString("theme", value).apply()
        theme.value = value
    }
    fun setName(context: Context, value: String, sample: Boolean = onSample(context)) {
        val v = value.trim().take(40)
        own(context, sample).edit().putString("name", v).apply()
        name.value = v
    }
    /** Under the name field: where the name shows and where it is kept. On sample data it is the sample's, and goes with it. */
    fun nameNote(sample: Boolean): String = "Shown here and as your initials at the top of each tab. It stays on this phone." +
        if (sample) " Sample data is open, so this name is kept with the sample and is gone when you leave it." else ""
    /** Logos from the web start off on a new install, since each one asks a Google server about a merchant; an install that already had them keeps them. */
    fun firstWebLogos(existingInstall: Boolean): Boolean = existingInstall
    fun initials(name: String): String = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(2).joinToString("") { it.first().uppercase() }
}

/**
 * The owner's mark: initials once a name is set, a person outline until then. With [onClick] it is a button; [onLongClick] adds a
 * long press. [touch], when wider than [size], is how far across the area that takes the touch is: the disc is drawn [size] across
 * in the middle of it, so it looks as it did.
 */
@Composable
fun Avatar(modifier: Modifier = Modifier, size: Dp = 40.dp, onClick: (() -> Unit)? = null, onLongClick: (() -> Unit)? = null, label: String = "Profile", touch: Dp = size) {
    val c = LocalPb.current
    // Drawn on every tab, so this is where the profile is brought in step with the data that is open (see [Profile.ensure]).
    val context = LocalContext.current
    androidx.compose.runtime.LaunchedEffect(Unit) { Profile.ensure(context) }
    val name by Profile.name.collectAsStateWithLifecycle()
    val letters = Profile.initials(name)
    Box(
        modifier.size(if (touch > size) touch else size).clip(CircleShape)
            .then(when {
                onClick != null && onLongClick != null -> Modifier.combinedClickable(role = Role.Button, onClickLabel = "Open profile", onLongClickLabel = "Open settings", onLongClick = onLongClick, onClick = onClick)
                onClick != null -> Modifier.clickable(role = Role.Button, onClick = onClick)
                else -> Modifier
            })
            // Said by what it does or is, once: the initials drawn in it are not read out as two letters as well.
            .clearAndSetSemantics { contentDescription = if (onClick != null) label else "Your profile picture" },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(size).clip(CircleShape).background(c.surfaceRaised), contentAlignment = Alignment.Center) {
            if (letters.isEmpty()) LineIcon(Glyph.Person, c.ink, size * 0.55f)
            else T(letters, PbType.bodyStrong.copy(fontSize = (size.value * 0.36f).sp, fontWeight = FontWeight.SemiBold), c.ink)
        }
    }
}

/** The avatar at the top-left of every tab: a tap opens Profile, a long press opens Settings. Nothing is drawn outside the app's pages. */
@Composable
fun ProfileButton(size: Dp = 44.dp, modifier: Modifier = Modifier, touch: Dp = size) {
    val nav = LocalProfileNav.current ?: return
    Avatar(modifier, size = size, onClick = nav.profile, onLongClick = nav.settings, label = "Profile and settings", touch = touch)
}

/**
 * The profile page, opened from the avatar at the top-left of any tab: who you are, then your money, organised. Where it is kept,
 * what it means and why it can be trusted, each row with what it holds now. How the app behaves is on Settings, behind the gear.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    dao: PassbookDao, billsDao: BillsDao, open: (String) -> Unit = {}, onClose: () -> Unit, openInvest: () -> Unit,
    openCards: () -> Unit, openBills: () -> Unit, openSettings: () -> Unit, openDocuments: () -> Unit = {},
) {
    val c = LocalPb.current
    val context = LocalContext.current
    val host = context.applicationContext as PassbookApp
    val name by Profile.name.collectAsStateWithLifecycle()
    val accounts by androidx.compose.runtime.remember(dao) { dao.accounts() }.collectAsStateWithLifecycle(emptyList())
    val rows by androidx.compose.runtime.remember(dao) { dao.allTxns() }.collectAsStateWithLifecycle(emptyList())
    val buys by androidx.compose.runtime.remember(dao) { dao.fundBuys() }.collectAsStateWithLifecycle(emptyList())
    val docs by remember(host) { host.statements.dao().docs() }.collectAsStateWithLifecycle(emptyList())
    val held by remember(host) { host.statements.dao().latestHoldings() }.collectAsStateWithLifecycle(emptyList())
    val bills by androidx.compose.runtime.remember(billsDao) { billsDao.bills() }.collectAsStateWithLifecycle(emptyList())
    var sheet by remember { mutableStateOf<String?>(null) }   // "name"
    val documentCount by remember { host.db.documentDao().count() }.collectAsStateWithLifecycle(0)
    val categoryBook by app.passbook.data.Categories.book.collectAsStateWithLifecycle()

    val banks = accounts.filter { it.kind == "bank" }
    val cards = accounts.filter { it.kind == "card" }
    val fundCount = if (held.isNotEmpty()) held.size else buys.map { it.scheme }.distinct().size
    // Half up, and 100 only once nothing is left ([percentDone]).
    fun pct(n: Int) = percentDone(n, rows.size)
    val statements = docs.filter { it.filename.isNotEmpty() }
    val taxYear = remember { app.passbook.data.TaxYear.of(app.passbook.data.MoneyTime.today()) }

    Screen(c.toneNeutral, "Profile", root = false, onBack = onClose, trailing = {
        IconAction(Glyph.Gear, "Settings", openSettings, tint = c.ink, size = 22.dp)
    }) {
        // Modest: you, then your money. The name is a quiet line to tap, not a call to action.
        item(key = "me") {
            Row(Modifier.fillMaxWidth().padding(start = PbSpace.s1, bottom = PbSpace.s2), verticalAlignment = Alignment.CenterVertically) {
                Avatar(size = 56.dp, onClick = { sheet = "name" }, label = "Edit name")
                Column(Modifier.weight(1f).padding(start = PbSpace.s3)) {
                    if (name.isBlank()) T("Add your name", PbType.body, c.inkMuted, Modifier.androidxMinTouch().clip(androidx.compose.foundation.shape.RoundedCornerShape(PbRadius.sm)).clickable(role = Role.Button, onClickLabel = "Edit name") { sheet = "name" }, maxLines = 1)
                    else T(name, PbType.heading, c.ink, Modifier.clickable(role = Role.Button, onClickLabel = "Edit name") { sheet = "name" }, maxLines = 1)
                    T(if (rows.isEmpty()) "Kept on this phone" else "${rows.size} transactions · kept on this phone", PbType.caption, c.inkMuted, maxLines = 2)
                }
            }
        }
        Places.profile().forEach { g ->
            group(g.title) {
                g.places.forEachIndexed { i, p ->
                    val last = i == g.places.lastIndex
                    when (p) {
                        Place.Accounts -> SettingRow(p, banks.size.toString(), { open("accounts") }, last, extra = { banks.map { it.name }.distinctBy { Brands.bank(it)?.name ?: it }.take(3).forEach { Logo(Brands.bank(it), it, size = 24.dp, says = it) } })
                        Place.Cards -> SettingRow(p, cards.size.toString(), openCards, last, extra = { cards.map { it.name }.distinctBy { Brands.bank(it)?.name ?: it }.take(3).forEach { Logo(Brands.bank(it), it, size = 24.dp, says = it) } })
                        Place.Investments -> SettingRow(p, if (fundCount == 1) "1 fund" else "$fundCount funds", openInvest, last)
                        Place.Bills -> SettingRow(p, bills.count { it.status == Bill.ACTIVE }.let { if (it == 0) "None tracked" else "$it tracked" }, openBills, last)
                        Place.Budget -> SettingRow(p, "", { open("budget") }, last)
                        Place.Goals -> SettingRow(p, "", { open("goals") }, last)
                        // What it is goes under its name, not at the trailing edge where figures go: there it would crowd the name out at large text.
                        Place.Ask -> SettingRow(p, "", { open(askRoute()) }, last, caption = "Ask about your own money")
                        Place.Recurring -> SettingRow(p, "", { open("recurring") }, last)
                        Place.Routines -> SettingRow(p, routinesSummary(rows), { open("routines") }, last)
                        Place.Owed -> SettingRow(p, "", { open("owed") }, last)
                        Place.Tax -> SettingRow(p, "$taxYear–${(taxYear + 1) % 100}", { open("tax") }, last)
                        Place.Tags -> SettingRow(p, "", { open("tags") }, last)
                        // What it holds goes under its name, where large text has room for it.
                        Place.Categories -> SettingRow(p, "", { open("categories") }, last, caption = CategoriesSummary.of(categoryBook))
                        // How many payments have a payee named, and how many have a category: what was "How complete the ledger is".
                        Place.Payees -> SettingRow(p, if (rows.isEmpty()) "" else "${pct(rows.count { it.payee != null || it.isOwnTransfer })}% named", { open("payees") }, last)
                        Place.Health -> SettingRow(p, if (rows.isEmpty()) "" else "${pct(rows.count { it.categoryId != null })}% categorised", { open("health") }, last)
                        Place.Statements -> SettingRow(p, if (statements.isEmpty()) "None read" else "${statements.count { it.balanced == true }} of ${statements.size} add up", { open("statements") }, last)
                        Place.Log -> SettingRow(p, "", { open("log") }, last)
                        Place.Documents -> SettingRow(p, if (documentCount == 0) "None" else documentCount.toString(), openDocuments, last)
                        Place.Settings -> SettingRow(p, "", openSettings, last)
                        else -> Unit
                    }
                }
            }
        }
    }

    if (sheet != null) androidx.compose.material3.ModalBottomSheet(onDismissRequest = { sheet = null }, containerColor = c.surface, contentColor = c.ink) {
        // Ends above the keyboard and scrolls, so the button under the typed word stays reachable.
        Column(Modifier.imePadding().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = PbSpace.s5).padding(bottom = PbSpace.s6), verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            var draft by remember { mutableStateOf(name) }
            Heading("Your name")
            EntryField(draft, { draft = it }, "Name")
            T(Profile.nameNote(host.demo), PbType.caption, c.inkMuted)
            PrimaryButton("Save", { Profile.setName(context, draft); sheet = null })
        }
    }
}

/**
 * Every place anything goes from this phone, as the "What leaves this phone" sheet lists it: what goes now, for the switches as they
 * are ([now]); what each switch still off would start sending ([wouldAdd]); and what is true whatever the switches say ([also]).
 * Each thing that can leave is in exactly one of the first two. Plain Kotlin, so the lists are tested.
 */
object Privacy {
    /**
     * The switches as they are. [gmail]: Gmail has been connected. [gemini]: a Gemini key is saved; nothing goes to Gemini without one.
     * [statements], [askCloud], [fullContext]: the owner's three choices about what Gemini is given, each of which sends nothing
     * until a key is saved. [drive]: a backup has gone to Drive, or Drive backup is switched on. [logos]: Merchant logos is on.
     * [funds]: a mutual fund is held, which is the only time fund prices are asked for.
     * [sample]: sample data is open. It stores no mail, so [gmail] is always false there, and nothing is fetched from Gmail while it
     * is open whatever the owner's own ledger is connected to. The Gmail line then says that, and what leaving sample data starts
     * again, instead of pointing to a Connect button that Sources does not offer on sample data. With no mail fetched, none is
     * read by Gemini there either: with a key saved, the alert emails and statements are listed as what leaving sample data starts
     * again, not as going now. What Ask sends is the same on sample data, so those lines do not change.
     */
    data class Switches(val gmail: Boolean = false, val gemini: Boolean = false, val statements: Boolean = false, val askCloud: Boolean = false,
        val fullContext: Boolean = false, val drive: Boolean = false, val logos: Boolean = false, val funds: Boolean = false,
        val sample: Boolean = false)

    private const val GMAIL = "Passbook asks Google for your bank emails and statement attachments, with read-only access you approve."
    private const val BANK_SITE = "when a statement email has a link instead of a PDF, that link is opened there to download the statement."
    private const val ALERTS = "the text of your bank alert emails, to be read, on every sync including those in the background."
    private const val STATEMENTS = "the text of each statement with every row, and the names of what you hold. Account, card, PAN and phone numbers are taken out first; only their last four digits go."
    private const val QUESTIONS = "the words of a question Ask cannot read on this phone, with today's date."
    private const val RECORDS = "each question, and the parts of your records needed to answer it: payees, amounts, dates, categories, tags, titles, notes, account names with their last digits, balances and holdings."
    private const val BACKUP = "your backup file, locked with your backup password"
    private const val AMFI = "the day's mutual fund prices are downloaded. Nothing about you is sent."
    private const val ICONS = "the web address of a merchant or bank, to fetch its logo."

    /** What goes from this phone as it is set up now. Empty when nothing does. */
    fun now(s: Switches): List<String> = buildList {
        if (s.gmail) {
            add("Gmail: $GMAIL")
            add("Your bank's own website: $BANK_SITE")
        }
        if (s.gemini && !s.sample) add("Google's Gemini service: $ALERTS" + if (s.statements) " Also $STATEMENTS" else " Statements are not sent; that is switched off.")
        if (s.gemini && s.askCloud) add("Google's Gemini service: $QUESTIONS Nothing from your records.")
        if (s.gemini && s.fullContext) add("Google's Gemini service, with full context on in Ask: $RECORDS")
        if (s.drive) add("Google Drive: $BACKUP, when you back up there.")
        if (s.funds) add("AMFI (amfiindia.com): $AMFI")
        if (s.logos) add("Google's icon service: $ICONS")
    }

    /** What each thing still off would start sending, named as the page that holds it names it. */
    fun wouldAdd(s: Switches): List<String> = buildList {
        if (!s.gmail) add((if (s.sample) "Leaving sample data: no mail is fetched while sample data is open. With your own ledger open and Gmail connected, $GMAIL"
            else "Connect Gmail, on Sources: $GMAIL") + " A statement sent as a link is downloaded from the bank's own website.")
        // A key is saved, and no mail is read while sample data is open: what Gemini is given to read starts again with the owner's own ledger.
        if (s.sample && s.gemini) add("Leaving sample data, with your Gemini key saved: no mail is read while sample data is open. With your own ledger open and Gmail connected, Google's Gemini service is given $ALERTS" +
            if (s.statements) " Also $STATEMENTS" else " Statements are not sent; that is switched off.")
        // With no key, the three choices below it send nothing however they are set, so saving the key is what would start each one that is on.
        val wait = if (s.gemini) "" else " Nothing is sent until a key is saved."
        if (!s.gemini) add("A Gemini key, saved under ${Place.Reader.title}: $ALERTS" +
            (if (s.statements) " Also $STATEMENTS" else "") +
            (if (s.askCloud) " Also $QUESTIONS" else "") +
            (if (s.fullContext) " Also, from Ask, $RECORDS" else ""))
        if (!s.statements) add("Send statements to Gemini cloud, under ${Place.Reader.title}: $STATEMENTS$wait")
        if (!s.askCloud) add("${app.passbook.ask.AskSettings.TITLE}: $QUESTIONS Nothing from your records.$wait")
        if (!s.fullContext) add("${app.passbook.ask.AskSettings.FULL_TITLE}, in Ask: $RECORDS$wait")
        if (!s.drive) add("Drive backup, on ${Place.Backup.title}: $BACKUP, goes to your own Google Drive.")
        if (!s.funds) add("Holding a mutual fund: AMFI (amfiindia.com) is asked for prices, and $AMFI")
        if (!s.logos) add("${Place.Logos.title}: Google's icon service is given $ICONS")
    }

    /** True whatever the switches say. */
    fun also(): List<String> = listOf(
        // The on-device Gemini library (ML Kit) carries Google's usage reporting: events kept in a database and a job that uploads them.
        // The manifest takes out the three components it needs (see AndroidManifest.xml), so an event is dropped before it is stored.
        "Passbook has no analytics or advertising code of its own. The Google library that runs on-device Gemini can store and send usage reports to Google; the parts that do that are taken out of this app, so none are stored or sent.",
        "On-device Gemini belongs to Android, in its AICore app. Passbook hands it text on this phone and gets an answer back. Anything AICore reports about its own use, and the download of its model, is Android's and not part of this list.",
        "What you send yourself goes only where you send it, when you tap Share: feedback, the coverage report, a statement's layout, a backup file.",
        "If you delete all your data, Google is asked once to withdraw the Gmail and Drive access you gave.",
    )
}

/** A small labelled group of rows in one card; the heading sits outside the card, as on Home. A blank [label] draws the card alone. */
internal fun androidx.compose.foundation.lazy.LazyListScope.group(label: String, rows: @Composable () -> Unit) {
    item(key = "g-${label.ifBlank { "plain" }}") {
        Column {
            if (label.isNotBlank()) T(label, PbType.caption.copy(fontWeight = FontWeight.Medium), LocalPb.current.inkMuted, Modifier.padding(start = PbSpace.s4, top = PbSpace.s2, bottom = PbSpace.s2).semantics { heading() })
            Card(padded = false) { rows() }
        }
    }
}

/** A setting that is on or off: the whole row flips it, and a switch (not a chevron) says so. [caption] says what "on" means now. */
@Composable
internal fun SwitchRow(place: Place, caption: String, checked: Boolean, last: Boolean = false, onChange: (Boolean) -> Unit) {
    val c = LocalPb.current
    Row(Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
        .padding(start = PbSpace.s4, end = PbSpace.s3).heightIn(min = 62.dp).padding(vertical = PbSpace.s2), verticalAlignment = Alignment.CenterVertically) {
        LineIcon(place.glyph, c.ink, 22.dp, Modifier.padding(end = 14.dp))
        Column(Modifier.weight(1f).padding(end = PbSpace.s2)) {
            T(place.title, PbType.body, maxLines = 2)
            T(caption, PbType.caption, c.inkMuted, maxLines = 2)
        }
        // Drawn only: the row above takes the touch, so the switch and its label are one target.
        androidx.compose.material3.Switch(checked = checked, onCheckedChange = null,
            colors = androidx.compose.material3.SwitchDefaults.colors(checkedTrackColor = c.accent, checkedThumbColor = c.onAccent, uncheckedTrackColor = c.surfaceRaised, uncheckedThumbColor = c.inkMuted, uncheckedBorderColor = c.borderControl))
    }
    if (!last) Rule(Modifier.padding(start = 52.dp))
}

/**
 * One line of a group: a line icon, what it is, its current value at the trailing edge, and a chevron when it opens something.
 * Without [onClick] it only states a fact (the version). [danger] draws it in the loss colour, for the one row that deletes.
 */
@Composable
internal fun SettingRow(
    place: Place, value: String, onClick: (() -> Unit)?, last: Boolean = false, valueColor: androidx.compose.ui.graphics.Color? = null,
    danger: Boolean = false, extra: (@Composable () -> Unit)? = null, caption: String? = null,
) {
    val c = LocalPb.current
    val ink = if (danger) c.loss else c.ink
    Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier.semantics(mergeDescendants = true) {})
        .padding(start = PbSpace.s4, end = PbSpace.s3).heightIn(min = 54.dp).padding(vertical = PbSpace.s2), verticalAlignment = Alignment.CenterVertically) {
        LineIcon(place.glyph, ink, 22.dp, Modifier.padding(end = 14.dp))
        // The name keeps room for its longest word; a long value gives way and ends in "…" rather than squeezing the name out at large text.
        NameAndValue(Modifier.weight(1f), name = {
            if (caption == null) T(place.title, PbType.body, ink, maxLines = 2)
            else Column {
                T(place.title, PbType.body, ink, maxLines = 2)
                T(caption, PbType.caption, c.inkMuted, maxLines = 2)
            }
        }, value = if (extra == null && value.isEmpty()) null else ({
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (extra != null) Row(Modifier.padding(end = PbSpace.s2), horizontalArrangement = Arrangement.spacedBy(PbSpace.s1)) { extra() }
                if (value.isNotEmpty()) T(value, PbType.body.copy(fontFeatureSettings = "tnum"), valueColor ?: c.inkMuted, maxLines = 1)
            }
        }))
        if (onClick != null) LineIcon(Glyph.Chevron, c.inkFaint, 18.dp, Modifier.padding(start = PbSpace.s1))
    }
    if (!last) Rule(Modifier.padding(start = 52.dp))
}

/** A row's name at the start and its value at the end. The value is measured first but never takes the room the name needs for its longest word. */
@Composable
private fun NameAndValue(modifier: Modifier, name: @Composable () -> Unit, value: (@Composable () -> Unit)?) {
    androidx.compose.ui.layout.Layout(content = { name(); value?.invoke() }, modifier = modifier) { ms, c ->
        val gap = PbSpace.s2.roundToPx()
        val v = ms.getOrNull(1)?.let { m ->
            val room = (c.maxWidth - ms[0].minIntrinsicWidth(c.maxHeight) - gap).coerceAtLeast(0)
            m.measure(androidx.compose.ui.unit.Constraints(maxWidth = room))
        }
        val n = ms[0].measure(androidx.compose.ui.unit.Constraints(maxWidth = (c.maxWidth - (v?.let { it.width + gap } ?: 0)).coerceAtLeast(0)))
        val h = maxOf(n.height, v?.height ?: 0)
        layout(c.maxWidth, h) {
            n.place(0, (h - n.height) / 2)
            v?.place(c.maxWidth - v.width, (h - v.height) / 2)
        }
    }
}

/** One appearance choice, drawn as a little page in that theme (the system choice is half and half). */
@Composable
internal fun LookChoice(key: String, label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = LocalPb.current
    Column(modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(PbRadius.md)).selectable(selected = selected, role = Role.RadioButton, onClick = onClick).padding(vertical = PbSpace.s2), horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.size(width = 64.dp, height = 104.dp).clearAndSetSemantics { }) {
            val r = androidx.compose.ui.geometry.CornerRadius(12.dp.toPx())
            fun page(p: PbColors, left: Float, right: Float) {
                clipRect(left = left, right = right) {
                    drawRoundRect(p.bg, cornerRadius = r)
                    val pad = 8.dp.toPx(); val line = 7.dp.toPx()
                    drawRoundRect(p.ink, Offset(pad, 16.dp.toPx()), Size(size.width * 0.5f, line), androidx.compose.ui.geometry.CornerRadius(line / 2))
                    listOf(36, 58, 80).forEach { y -> drawRoundRect(p.surfaceRaised.copy(alpha = 1f).let { if (p === InkColors) androidx.compose.ui.graphics.Color(0xFF2A2A31) else androidx.compose.ui.graphics.Color(0xFFDCDCD8) }, Offset(pad, y.dp.toPx()), Size(size.width - pad * 2, 14.dp.toPx()), androidx.compose.ui.geometry.CornerRadius(5.dp.toPx())) }
                }
            }
            when (key) { "light" -> page(PaperColors, 0f, size.width); "dark" -> page(InkColors, 0f, size.width); else -> { page(PaperColors, 0f, size.width / 2); page(InkColors, size.width / 2, size.width) } }
            drawRoundRect(if (selected) c.accent else c.borderControl.copy(alpha = 0.5f), cornerRadius = r, style = Stroke((if (selected) 2.5f else 1f).dp.toPx()))
        }
        T(label, PbType.control, if (selected) c.ink else c.inkMuted, Modifier.padding(top = PbSpace.s2), maxLines = 1)
    }
}

/** At least 48dp to touch, however small the text inside is. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
internal fun Modifier.androidxMinTouch(): Modifier = this.then(Modifier.minimumInteractiveComponentSize())
