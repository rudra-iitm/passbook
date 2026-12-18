package app.passbook.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.gestures.scrollBy
import androidx.navigation.NavGraph.Companion.findStartDestination
import kotlinx.coroutines.launch
import androidx.compose.runtime.collectAsState
import app.passbook.ui.motion.ambientLight


private val BottomClearance = 104.dp

/**
 * Every screen sits on a tone wash that fades into the ground within about 600dp.
 * [showKey] opens the page at the item with that key instead of at its top ([OpenAt]): for a link that is about one part of a long
 * page, such as Settings' "Email reader" row and the reader's row at the foot of Sources. A page that takes no such argument can
 * be given one from outside, through [LocalOpenAt].
 */
@Composable
fun Screen(
    tone: Color, title: String, root: Boolean, onBack: (() -> Unit)? = null,
    trailing: @Composable () -> Unit = {}, header: (@Composable () -> Unit)? = null, showKey: Any? = null, content: LazyListScope.() -> Unit,
) {
    val c = LocalPb.current
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    (showKey ?: LocalOpenAt.current)?.let { OpenAt(list, it) }
    // While a sync works (mail fetched, statements read, the ledger rebuilt) the page's light drifts; at rest it is the still wash.
    val syncing = app.passbook.sync.SyncState.step.collectAsState().value != app.passbook.sync.SyncStep.Idle
    Box(Modifier.fillMaxSize().background(c.bg).backdrop(tone, c).ambientLight(tone, c, working = syncing)) {
        LazyColumn(
            // imePadding keeps a field being typed in above the keyboard; the bottom clearance is the floating bar plus the system's own bar.
            // On a tablet or a phone on its side the column keeps a readable width and sits in the middle; the backdrop still fills the screen.
            Modifier.align(Alignment.TopCenter).widthIn(max = 640.dp).fillMaxSize().statusBarsPadding().imePadding(), state = list,
            contentPadding = PaddingValues(start = PbSpace.s4, end = PbSpace.s4, top = PbSpace.s4,
                bottom = BottomClearance + androidx.compose.foundation.layout.WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()),
            verticalArrangement = Arrangement.spacedBy(PbSpace.s3),
        ) {
            item(key = "top") {
                if (header != null) header() else Row(Modifier.fillMaxWidth().heightIn(min = PbSpace.s8).padding(bottom = PbSpace.s2), verticalAlignment = Alignment.CenterVertically) {
                    if (onBack != null) {
                        IconAction(Glyph.Back, "Back", onBack, tint = c.accent, size = 24.dp)
                    }
                    // Every tab has you at its top-left, where Home has always had you, so Profile and Settings are one tap away anywhere.
                    val withYou = root && LocalProfileNav.current != null
                    if (withYou) { ProfileButton(); androidx.compose.foundation.layout.Spacer(Modifier.width(PbSpace.s3)) }
                    if (withYou) FittedTitle(title, PbType.titleRoot, Modifier.weight(1f).semantics { heading() })
                    else T(title, if (root) PbType.titleRoot else PbType.title, modifier = Modifier.weight(1f).semantics { heading() }, maxLines = 1)
                    trailing()
                }
            }
            content()
        }
    }
}

/** The key of the item the page inside should open at, for whoever opens a page it cannot pass [Screen]'s showKey to. Null: the top. */
val LocalOpenAt = androidx.compose.runtime.compositionLocalOf<Any?> { null }

/**
 * Opens a list at the item with [key]: set at the top, or as near it as the end of the list allows. A page fills in as its data
 * arrives, which moves the item, so it is put back each time the list grows: for the first few seconds only, and never once a
 * finger has moved the list. After that the place is the owner's.
 */
@Composable
private fun OpenAt(list: androidx.compose.foundation.lazy.LazyListState, key: Any) {
    androidx.compose.runtime.LaunchedEffect(list, key) {
        var touched = false
        val watch = launch { list.interactionSource.interactions.collect { if (it is androidx.compose.foundation.interaction.DragInteraction.Start) touched = true } }
        kotlinx.coroutines.withTimeoutOrNull(3_000) {
            androidx.compose.runtime.snapshotFlow { list.layoutInfo.totalItemsCount }.collect { count -> if (count > 0 && !touched) bring(list, key) }
        }
        watch.cancel()
    }
}

/**
 * Looks for [key] a screenful at a time from where [list] stands (a lazy list knows the keys only of what it has laid out) and
 * puts it at the top. The steps are not animated, so the page is drawn once, where it ends up. A key the page does not have
 * leaves the list where it was: the search is bounded and goes back to its start.
 */
private suspend fun bring(list: androidx.compose.foundation.lazy.LazyListState, key: Any) {
    val index = list.firstVisibleItemIndex; val offset = list.firstVisibleItemScrollOffset
    repeat(60) {
        val at = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }
        if (at != null) { list.scrollToItem(at.index); return }
        if (!list.canScrollForward) { list.scrollToItem(index, offset); return }
        list.scrollBy((list.layoutInfo.viewportEndOffset - list.layoutInfo.viewportStartOffset).coerceAtLeast(1).toFloat())
    }
    list.scrollToItem(index, offset)
}

/** How a tab's avatar opens your pages: a tap opens Profile, a long press goes straight to Settings. Provided once, around the app's pages. */
data class ProfileNav(val profile: () -> Unit, val settings: () -> Unit)
val LocalProfileNav = androidx.compose.runtime.staticCompositionLocalOf<ProfileNav?> { null }

/**
 * A tab's title beside the avatar and the tab's own buttons. With large text it steps down in size until it fits on one line rather
 * than being cut short: "Transactions" at 1.5x does not fit at full size between the two.
 */
@Composable
private fun FittedTitle(text: String, style: androidx.compose.ui.text.TextStyle, modifier: Modifier = Modifier) {
    val c = LocalPb.current
    var scale by androidx.compose.runtime.remember(text) { androidx.compose.runtime.mutableFloatStateOf(1f) }
    var ready by androidx.compose.runtime.remember(text) { androidx.compose.runtime.mutableStateOf(false) }
    androidx.compose.foundation.text.BasicText(
        text, modifier.drawWithContent { if (ready) drawContent() },
        style.copy(color = c.ink, fontSize = style.fontSize * scale, lineHeight = style.lineHeight * scale), maxLines = 1, softWrap = false,
        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        onTextLayout = { r -> if (r.hasVisualOverflow && scale > 0.6f) scale -= 0.08f else ready = true },
    )
}

/**
 * The light behind a page: the page's own tone glowing from the top-left corner and a cooler companion from the top-right, both gone
 * within a screen-height. Two soft sources read as atmosphere; a flat band of colour reads as a header.
 */
internal fun Modifier.backdrop(tone: Color, c: PbColors): Modifier = drawBehind {
    val h = minOf(size.height, 560.dp.toPx())
    drawRect(Brush.verticalGradient(0f to lerp(c.bg, tone, 0.62f), 0.7f to lerp(c.bg, tone, 0.10f), 1f to c.bg, startY = 0f, endY = h), size = size.copy(height = h))
    drawRect(Brush.radialGradient(listOf(tone.copy(alpha = 0.95f), Color.Transparent), center = androidx.compose.ui.geometry.Offset(size.width * 0.5f, -h * 0.10f), radius = size.width * 1.05f), size = size.copy(height = h))
    drawRect(Brush.radialGradient(listOf(lerp(tone, c.accent, 0.45f).copy(alpha = 0.34f), Color.Transparent), center = androidx.compose.ui.geometry.Offset(size.width * 1.02f, h * 0.10f), radius = size.width * 0.70f), size = size.copy(height = h))
}

fun LazyListScope.section(title: String) = item(key = "sec-$title") {
    T(title, PbType.section, modifier = Modifier.padding(top = PbSpace.s3).semantics { heading() })
}

// ---- Bottom bar ----

enum class Tab(val route: String, val label: String, val glyph: Glyph) {
    Home("home", "Home", Glyph.Home), Ledger("ledger", "Transactions", Glyph.List),
    Invest("invest", "Investments", Glyph.Chart), Sources("sources", "Sources", Glyph.Mail);

    /**
     * The route its page is registered under. Sources takes one optional argument, the part of the page to open at ([SHOW], "reader"
     * for the Email reader's row); the other tabs take none, so theirs is the plain route. Opening [route] always works.
     */
    val page: String get() = if (this == Sources) "$route?$SHOW={$SHOW}" else route

    companion object {
        const val SHOW = "show"
        /** The tab a page's registered route belongs to; null for a page that is not a tab. */
        fun of(route: String?): Tab? = if (route == null) null else entries.firstOrNull { route == it.route || route == it.page }
    }
}

/**
 * The tab a page was opened over: the nearest tab below the top of the back stack ([routes], oldest first), or Home when none is.
 * Pages opened from a tab are pushed over it, so going back from them, or jumping to another tab, starts from this one.
 */
fun tabUnder(routes: List<String?>): Tab = routes.asReversed().firstNotNullOfOrNull { Tab.of(it) } ?: Tab.Home

/**
 * The shape of the back stack, worked out from its routes alone (oldest first, as the navigation library lists them; the graph
 * itself comes first and has no route) so it is tested. The stack is the start page, then at most one tab the bar chose, then
 * whatever was opened over that: pages, and tabs' pages opened by a link on a page ([TabNav.jump]).
 */
object TabStack {
    /** Where the bar's tab sits: the entry over the start page when that is a tab, else the start page itself. -1 for an empty stack. */
    fun base(routes: List<String?>): Int {
        val start = routes.indexOfFirst { it != null }
        return if (start >= 0 && Tab.of(routes.getOrNull(start + 1)) != null) start + 1 else start
    }

    /** How many pages are open over the bar's tab. None: a tab chosen by the bar is on screen. */
    fun over(routes: List<String?>): Int = if (routes.isEmpty()) 0 else routes.size - 1 - base(routes)
}

/**
 * How the app moves between its tabs and the pages opened over them, in one place so the bar, a page's link to a tab and Back agree.
 *
 * The bar swaps the tab over the page the app started on and keeps each tab's place. That page is Home, unless a launch asked for
 * another (`--es open sources`). A page's link to a tab (Profile's Investments, Settings' Gmail and Email reader, Review's list)
 * opens that tab's page over the page it was tapped on, so Back returns to that page. Such a link used to swap tabs like the bar:
 * the page it was tapped on was thrown away and Back went Home.
 */
class TabNav(private val nav: androidx.navigation.NavHostController) {
    /**
     * The page the app started on, which every swap of tabs is made over ([TabStack]). It used to be Home by name. Started on
     * another page, Home is not on the stack, so nothing was swapped: each tab chosen was put on top of the last, and Back walked
     * through them all before leaving.
     */
    private fun start(): Int = nav.graph.findStartDestination().id

    // currentBackStack is marked for the navigation library's own use, but it is the only public view of the whole stack in
    // navigation 2.8; what is open over the bar's tab cannot be told from the visible entries alone. Recheck on upgrading navigation.
    @android.annotation.SuppressLint("RestrictedApi")
    private fun routes(): List<String?> = nav.currentBackStack.value.map { it.destination.route }
    private fun resumed(): Boolean = nav.currentBackStackEntry?.lifecycle?.currentState == androidx.lifecycle.Lifecycle.State.RESUMED

    /**
     * Opens a page from the page that is on screen. A second tap that lands while the first page is still opening comes from an
     * entry that is no longer resumed and is dropped, so a quick double tap cannot stack the same page twice.
     */
    fun go(to: String) { if (resumed()) nav.navigate(to) }

    /**
     * The bar: swaps to [tab], each tab keeping its place. Anything open over the bar's tab is closed first and not kept. Kept, it
     * became the state of the tab underneath and came back (a Profile page with no bars) the next time that tab was chosen.
     */
    fun select(tab: Tab) {
        val routes = routes()
        val over = TabStack.over(routes)
        // The tab's own page, opened by a link, is already what is on screen: choosing it again changes nothing, as on any tab.
        if (over > 0 && Tab.of(routes.last()) == tab) return
        repeat(over) { nav.popBackStack() }
        nav.navigate(tab.route) { popUpTo(start()) { saveState = true }; launchSingleTop = true; restoreState = true }
    }

    /**
     * A page's link to a tab. On a tab chosen by the bar (Home's Investments card) it is the bar's own move. On a page opened over
     * a tab, the tab's page opens over that page, so Back returns to it. [show] names the part of the page to open at; only Sources
     * has parts ([Tab.SHOW]), and with it the page is opened afresh so the request is read.
     */
    fun jump(tab: Tab, show: String = "") {
        if (!resumed()) return
        val routes = routes()
        val to = if (show.isEmpty()) tab.route else tab.route + "?" + Tab.SHOW + "=" + android.net.Uri.encode(show)
        when {
            // Over a page: the tab's page opens on top of it, and Back comes back.
            TabStack.over(routes) > 0 -> if (show.isNotEmpty() || Tab.of(routes.last()) != tab) nav.navigate(to)
            show.isEmpty() -> select(tab)
            // On the bar's own tab, with a part asked for: the tab is opened afresh, since a page restored as it was left reads no request.
            else -> nav.navigate(to) { popUpTo(start()) { saveState = true }; launchSingleTop = true; restoreState = false }
        }
    }
}

/**
 * The floating bar. The tab you are on widens to carry its name, so the bar says where you are in words as well as by position;
 * the others stay as icons. Widths and fills move on springs, so a quick change of mind mid-animation is followed, not queued.
 */
@Composable
fun BottomBar(current: String?, onSelect: (Tab) -> Unit, modifier: Modifier = Modifier, onAsk: (() -> Unit)? = null) {
    val c = LocalPb.current
    // On a narrow screen, or with very large text, four icons and a name do not fit side by side; there the bar is icons only,
    // each still announced by name. With Ask beside the bar, the name needs a wider phone.
    val config = androidx.compose.ui.platform.LocalConfiguration.current
    val extra = ((config.fontScale - 1f).coerceAtLeast(0f) * if (onAsk != null) 200 else 160).toInt()
    val named = config.screenWidthDp >= (if (onAsk != null) 392 else 340) + extra
    // With names shown, the bar keeps one width on every tab: the tab you are on takes what the three icons leave, so the bar does
    // not grow and shrink as you move between "Home" and "Transactions".
    val pill = if (onAsk != null) 52.dp else 56.dp; val gap = 2.dp; val inset = 6.dp
    // Ask is a round button as tall as the bar, beside it; the two are one floating composition, centred together.
    val askSize = PbSpace.s8 + inset * 2; val askGap = PbSpace.s2
    val barWidth = if (onAsk != null) minOf(420.dp, (config.screenWidthDp - 24).dp) - askSize - askGap else minOf(348.dp, (config.screenWidthDp - 32).dp)
    val wide = barWidth - inset * 2 - pill * (Tab.entries.size - 1) - gap * (Tab.entries.size - 1)
    val floating = Modifier.then(if (c.barShadow.alpha > 0f) Modifier.shadow(16.dp, CircleShape, ambientColor = c.barShadow, spotColor = c.barShadow) else Modifier)
        .clip(CircleShape).background(c.bar).drawBehind { drawRoundRect(if (c.edge.alpha > 0f) c.edge else c.hairline, cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2), style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx())) }
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(askGap)) {
    Row(
        (if (named) Modifier.width(barWidth) else Modifier).then(floating).padding(inset).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(gap),
    ) {
        Tab.entries.forEach { tab ->
            val on = tab.route == current
            val fill by androidx.compose.animation.animateColorAsState(if (on) c.ink else Color.Transparent, PbMotion.effects(), label = "tab-fill")
            val ink by androidx.compose.animation.animateColorAsState(if (on) c.bg else c.inkMuted, PbMotion.effects(), label = "tab-ink")
            // Every tab moves on the same spring, so the widths always add up to the bar's and its edge stays still.
            val w by androidx.compose.animation.core.animateDpAsState(if (on) wide else pill, PbMotion.spatial(), label = "tab-width")
            Row(
                Modifier.height(PbSpace.s8).clip(CircleShape).background(fill)
                    .selectable(selected = on, role = androidx.compose.ui.semantics.Role.Tab, onClick = { onSelect(tab) })
                    .semantics { contentDescription = tab.label }
                    .then(if (named) Modifier.width(w) else Modifier.animateContentSizeSpring().widthIn(min = pill))
                    .padding(horizontal = if (on && named) (if (onAsk != null) 14.dp else 18.dp) else (pill - 24.dp) / 2),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(tab.glyph, ink)
                // The tab already says its name whether or not the name is drawn, so the drawn name is not said a second time.
                if (on && named) T(tab.label, PbType.control, ink, Modifier.padding(start = PbSpace.s2).unspoken(), maxLines = 1)
            }
        }
    }
    if (onAsk != null) {
        // Beside the bar, as tall as it: the assistant's orb, floating on its own with no container. The box keeps the button's size,
        // label and touch target; the press shows in the orb itself (it compresses and ripples), so there is no ripple behind it.
        val press = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
        Box(
            Modifier.size(askSize)
                .clickable(interactionSource = press, indication = null, role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "Ask Passbook", onClick = onAsk)
                .semantics { contentDescription = "Ask Passbook" },
            contentAlignment = Alignment.Center,
        ) { AskOrb(press, current) }
    }
    }
}

/**
 * The orb in the Ask button: Idle, or Pressed while a finger is on it, leaning toward the tone of the tab the bar is on. Its own
 * composable, so a press recomposes only this, not the bar.
 */
@Composable
private fun AskOrb(press: androidx.compose.foundation.interaction.InteractionSource, route: String?) {
    val c = LocalPb.current
    val pressed by press.collectIsPressedAsState()
    val tone = when (route) { Tab.Home.route -> c.toneHome; Tab.Ledger.route -> c.toneTxn; Tab.Invest.route -> c.toneInvest; Tab.Sources.route -> c.toneSources; else -> null }
    val size = app.passbook.ui.orb.OrbDebug.barSizeDp.takeIf { it > 0f }?.dp ?: AskOrbSize
    app.passbook.ui.orb.AssistantOrb(if (pressed) app.passbook.ui.orb.OrbMood.Pressed else app.passbook.ui.orb.OrbMood.Idle,
        size = size, palette = app.passbook.ui.orb.rememberOrbPalette(tone))
}

/**
 * The orb's size, centred in the 60 dp Ask box. As its lobes come and go it shows about 41–46 dp across: just under the bar's
 * 48 dp selected tab, so it balances the bar rather than outweighing it, with its short glow still inside the box.
 */
private val AskOrbSize = 48.dp

/** Under the floating bar: the page fades into the ground, so rows scrolling beneath the bar dim out instead of colliding with it. */
@Composable
fun BarScrim(modifier: Modifier = Modifier) {
    val c = LocalPb.current
    Box(modifier.fillMaxWidth().height(148.dp).background(Brush.verticalGradient(0f to c.bg.copy(alpha = 0f), 0.38f to c.bg.copy(alpha = 0.92f), 0.6f to c.bg, 1f to c.bg)))
}
