package app.passbook.ui

import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.passbook.data.TxnRow
import kotlin.math.abs

// ---- What kind of row this is ----

/** Money moved between two of your own accounts. Not spending, so it is drawn differently. */
val TxnRow.isOwnTransfer: Boolean get() = categorySource == "transfer" || categoryName == "Own transfer"
val TxnRow.isRefund: Boolean get() = categoryName == "Refund" || (categorySource == "refund" && amountMinor > 0)
/**
 * No category, kept for the owner to check, or nobody named on anything but an own transfer. A row the owner has already decided on
 * is settled, named or not; a row the ledger does not count has nothing to file. The same rule as `PassbookDao.attentionCount`.
 */
val TxnRow.needsAttention: Boolean get() = !excluded && (categoryId == null || categorySource == "check" || (payee == null && !isOwnTransfer && categorySource != "you" && categorySource != "routine"))
/** What a row says about whether it is counted: "Not counted", "Counted by you", or nothing for an ordinary row. */
val TxnRow.countLabel: String? get() = when { excluded -> "Not counted"; countedByYou -> "Counted by you"; else -> null }
/** "Axis Bank ··1234" */
val TxnRow.accountLabel: String get() = if (masked.isEmpty()) accountName else "$accountName " + Masked.digits(masked)
/** The bank's first word and the last digits: enough to tell accounts apart on one line. Cash has no digits. */
val TxnRow.accountShort: String get() = if (masked.isEmpty()) accountName else accountName.substringBefore(" ") + " " + Masked.digits(masked)

object Transfers {
    private const val WINDOW_MS = 36 * 3_600_000L

    /**
     * The other end of each own transfer, by row id. Uses the same test the ledger builder uses:
     * the same amount leaving one account and arriving in a different one within a day and a half.
     * A row whose other end was never seen has no entry.
     */
    fun counterparts(rows: List<TxnRow>): Map<Long, TxnRow> {
        val moved = rows.filter { it.isOwnTransfer }
        val incoming = moved.filter { it.amountMinor > 0 }.sortedBy { it.postedAt }.toMutableList()
        val pairs = HashMap<Long, TxnRow>()
        for (out in moved.filter { it.amountMinor < 0 }.sortedBy { it.postedAt }) {
            val match = incoming.firstOrNull {
                (it.accountName != out.accountName || it.masked != out.masked) && it.amountMinor == -out.amountMinor && abs(it.postedAt - out.postedAt) <= WINDOW_MS
            } ?: continue
            incoming.remove(match)
            pairs[out.id] = match; pairs[match.id] = out
        }
        return pairs
    }
}

// ---- Leading tiles ----

/**
 * The merchant's logo, with the paying account's bank as a small badge on its corner. A payee with no logo of its own takes the logo
 * of the brand its title, tags or subcategory name ([RowLabel.mark]).
 */
@Composable
fun MerchantTile(row: TxnRow, size: Dp = 40.dp, badge: Dp = 18.dp) = MarkTile(row, rowMark(row, null), size, badge)

@Composable
private fun MarkTile(row: TxnRow, mark: RowLabel.Mark, size: Dp = 40.dp, badge: Dp = 18.dp) {
    val c = LocalPb.current
    // A picture of the payee and the paying bank, both of which the row beside it names in words: drawn, not spoken.
    Box(Modifier.size(size + 6.dp).unspoken()) {
        MarkLogo(row, mark, size, Modifier.shared("txn-logo-${row.id}"))
        // The ring separates the badge from the tile beneath it.
        Box(Modifier.align(Alignment.BottomEnd).size(badge + 4.dp).clip(RoundedCornerShape((badge + 4.dp) / 4)).background(c.surface), contentAlignment = Alignment.Center) {
            Logo(Brands.bank(row.accountName), fallback = row.accountName, size = badge)
        }
    }
}

/** Two opposite arrows on a neutral tile: money that moved, not money that was spent. */
@Composable
fun TransferTile(size: Dp = 40.dp) {
    val c = LocalPb.current
    Box(Modifier.size(size + 6.dp)) {
        Box(Modifier.size(size).clip(RoundedCornerShape(size / 4)).background(c.surfaceRaised), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(size * 0.6f)) {
                val u = this.size.minDimension / 24f
                val w = 1.75f * u
                fun line(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(c.inkMuted, Offset(x1 * u, y1 * u), Offset(x2 * u, y2 * u), w, StrokeCap.Round)
                line(4f, 8f, 20f, 8f); line(16f, 4f, 20f, 8f); line(16f, 12f, 20f, 8f)
                line(20f, 16f, 4f, 16f); line(8f, 12f, 4f, 16f); line(8f, 20f, 4f, 16f)
            }
        }
    }
}

// ---- Transaction card ----

/** The well-known name for a payee the bank wrote under its legal name ("Munchmart Technolog" is Swish); null when the payee already says it. */
fun brandAlias(payee: String?): String? {
    val brand = Brands.merchant(payee) ?: return null
    val squash = { x: String -> x.lowercase().filter { it.isLetterOrDigit() } }
    return brand.name.takeUnless { squash(payee.orEmpty()).contains(squash(it)) }
}

/**
 * Top: who (logo and name), which account, when. Bottom: how much (the largest text) and what for.
 * Missing data is a prompt, in place. [counterpart] is the other end of an own transfer, when known.
 */
@Composable
fun TxnCard(row: TxnRow, onClick: () -> Unit, modifier: Modifier = Modifier, counterpart: TxnRow? = null) {
    Card(modifier, padded = false) { TxnRowItem(row, onClick, counterpart) }
}

/**
 * One transaction on one row: who (logo and name), what for and from where (one muted line), and how much at the trailing edge.
 * Money coming in is tinted; everything else is plain ink. A missing category reads as a quiet prompt, in place.
 */
@Composable
fun TxnRowItem(
    row: TxnRow, onClick: () -> Unit, counterpart: TxnRow? = null,
    /** The owner's tags on it, shown as small chips under the row. */
    tags: List<String> = emptyList(),
    /** Null when the list is not choosing rows; otherwise whether this row is chosen, drawn as a tick in place of its logo. */
    selected: Boolean? = null, onLongClick: (() -> Unit)? = null,
    /** By purpose: named by what it was for ([RowLabel]); the purpose's mark replaces the payee's logo only when the owner's purpose names it. */
    purpose: Boolean = false, ownTitle: String? = null,
) {
    val c = LocalPb.current
    val out = row.amountMinor < 0
    val transfer = row.isOwnTransfer
    val alias = if (transfer) null else brandAlias(row.payee)
    val title = when {
        transfer && counterpart != null -> (if (out) "To " else "From ") + counterpart.accountLabel
        // Only one side was seen: it is still the owner's own money, and the row says so with whatever name the bank gave.
        transfer -> row.payee?.takeIf { !it.startsWith("To ") && !it.startsWith("From ") }?.let { if (out) "To yourself · $it" else "From yourself · $it" } ?: if (out) "To your own account" else "From your own account"
        row.payee != null -> alias ?: row.payee
        else -> if (out) "Unknown payee" else "Unknown sender"
    }
    // The bank's first word and the last digits are enough to tell accounts apart on one line.
    val account = row.accountShort
    val what = when { transfer -> "Own transfer"; row.isRefund -> "Refund"; else -> row.categoryName }
    // A row the ledger does not count says so where the category would be, and its amount is drawn faint: it is in no total.
    val label = row.countLabel
    val shownTags = tags.filter { it != TxnExtras.BOOKMARK }
    // A row filed under one of the owner's subcategories is named by it, by purpose, when it has no title of its own.
    val book by app.passbook.data.Categories.book.collectAsStateWithLifecycle()
    val sub = book.parentOf(row.categoryId)?.let { book.name(row.categoryId) }
    val named = if (purpose && !transfer) RowLabel.of(title, ownTitle, tags, account, if (app.passbook.data.TagAnalysis.placeholderTime(row)) null else Dates.time(row.postedAt), subcategory = sub) else null
    val marks = if (named?.source == RowLabel.Source.Tag) shownTags.drop(1) else shownTags
    ValueRow(
        named?.title ?: title,
        if (named != null) (if (row.excluded) "$label · " else "") + named.second + (if (named.source == RowLabel.Source.Payee && what != null) " · $what" else "")
        else if (row.excluded) label + " · " + account else (what ?: "Add category") + " · " + account + (label?.let { " · $it" } ?: ""),
        modifier = if (selected == null) Modifier else Modifier.background(if (selected) c.accentSoft else Color.Transparent)
            .semantics { this.selected = selected; stateDescription = if (selected) "Selected" else "Not selected" },
        onClick = { if (selected == null) TxnPeek.row = row; onClick() },
        subtitleColor = if (row.excluded) c.stale else if (what == null && named == null) c.accent else null,
        leading = {
            if (selected != null) SelectMark(selected) else if (transfer) TransferTile()
            else { val m = rowMark(row, named); if (m == RowLabel.Mark.Purpose && named != null) PurposeTile(row, named) else MarkTile(row, m) }
        },
        onLongClick = onLongClick,
        below = if (marks.isEmpty()) null else ({ TagMarks(marks) }),
        trailing = { Amount(row.amountMinor, PbType.rowAmount, showSign = true, showPaise = row.amountMinor % 100 != 0L, tint = if (row.excluded) c.inkFaint else if (!out && !transfer) c.gain else null) },
    )
}

/**
 * By purpose, the row's mark says what it was for: its tag's own mark and colour when a tag names it, else its category's mark on the
 * category's colour, in a circle. The paying account's bank stays as the small badge.
 */
@Composable
private fun PurposeTile(row: TxnRow, named: RowLabel.Label, size: Dp = 40.dp, badge: Dp = 18.dp) {
    val c = LocalPb.current
    // The category's own mark and colour where the owner chose them (a subcategory's, else its parent's); otherwise as always.
    val book by app.passbook.data.Categories.book.collectAsStateWithLifecycle()
    val hue = if (named.tag != null) tagHue(named.tag) else CategoryColour.named(c, book, row.categoryId, row.categoryName)
    val glyph = if (named.tag != null) tagGlyph(named.tag) else if (row.categoryId != null && (book.isOwn(row.categoryId) || book.looks.containsKey(row.categoryId))) CategoryColour.glyph(book, row.categoryId, row.categoryName) else CategoryLook.glyph(row.categoryName)
    Box(Modifier.size(size + 6.dp).unspoken()) {
        Box(Modifier.size(size).clip(CircleShape).background(hue.copy(alpha = 0.22f)), contentAlignment = Alignment.Center) { LineIcon(glyph, hue, size * 0.55f) }
        Box(Modifier.align(Alignment.BottomEnd).size(badge + 4.dp).clip(RoundedCornerShape((badge + 4.dp) / 4)).background(c.surface), contentAlignment = Alignment.Center) {
            Logo(Brands.bank(row.accountName), fallback = row.accountName, size = badge)
        }
    }
}

/**
 * A transaction's mark outside the Transactions list (an Ask answer): the same rule as the list by purpose ([RowLabel.mark]): the
 * payee's logo, else the logo of a brand the owner's title, tag or subcategory names, else the owner's purpose glyph when one of
 * those names it, else the payee's monogram; the bank's badge in every case.
 */
@Composable
internal fun RowAvatar(row: TxnRow) {
    if (row.isOwnTransfer) { TransferTile(); return }
    val extras by TxnExtras.all.collectAsStateWithLifecycle()
    val book by app.passbook.data.Categories.book.collectAsStateWithLifecycle()
    val x = extras[row.id]
    val sub = book.parentOf(row.categoryId)?.let { book.name(row.categoryId) }
    val named = RowLabel.of(row.payee ?: "", x?.title, x?.tags.orEmpty(), row.accountShort, null, subcategory = sub)
    val m = rowMark(row, named)
    if (m == RowLabel.Mark.Purpose) PurposeTile(row, named) else MarkTile(row, m)
}

/** A row's place in a selection: a filled tick when chosen, an empty ring when not. The size of a logo tile, so nothing moves. */
@Composable
private fun SelectMark(on: Boolean) {
    val c = LocalPb.current
    Box(Modifier.size(46.dp), contentAlignment = Alignment.CenterStart) {
        Box(Modifier.size(28.dp).clip(CircleShape).background(if (on) c.accentFill else Color.Transparent)
            .then(if (on) Modifier else Modifier.border(2.dp, c.borderControl, CircleShape)), contentAlignment = Alignment.Center) {
            if (on) LineIcon(Glyph.Check, c.onAccentFill, 18.dp)
        }
    }
}

/** A row's tags, small, each with its own colour: at most two named, then how many more. A long name gives way with an ellipsis. */
@Composable
internal fun TagMarks(tags: List<String>) {
    val c = LocalPb.current
    Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        tags.take(2).forEach { t ->
            Row(Modifier.widthIn(max = 150.dp).clip(CircleShape).background(c.surfaceRaised).padding(horizontal = 8.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.unspoken()) { TagIcon(t, 12.dp) }
                T(t, PbType.caption, c.inkMuted, Modifier.padding(start = 5.dp), maxLines = 1)
            }
        }
        if (tags.size > 2) T("+${tags.size - 2}", PbType.caption, c.inkMuted, Modifier.says("and ${tags.size - 2} more ${if (tags.size == 3) "tag" else "tags"}"), maxLines = 1)
    }
}

/**
 * Holds the place of a detail page while its data loads: a figure, then a few rows. The shapes sit where the real ones will,
 * so the page does not jump, and a page that is merely waiting never shows "nothing here".
 */
fun androidx.compose.foundation.lazy.LazyListScope.pageSkeleton() {
    item(key = "loading-hero") {
        Column(Modifier.fillMaxWidth().padding(vertical = PbSpace.s5).clearAndSetSemantics { }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            Box(Modifier.size(44.dp).clip(CircleShape).breathe().background(LocalPb.current.surfaceRaised))
            Box(Modifier.width(120.dp).height(12.dp).clip(CircleShape).breathe().background(LocalPb.current.surfaceRaised))
            Box(Modifier.width(200.dp).height(40.dp).clip(RoundedCornerShape(PbRadius.md)).breathe().background(LocalPb.current.surfaceRaised))
        }
    }
    items(3, key = { "loading-row-$it" }) { TxnCardSkeleton() }
}

/** Holds the place of a [TxnCard] while the list loads. Same shape and height as a row, so nothing moves when rows arrive. */
@Composable
fun TxnCardSkeleton(modifier: Modifier = Modifier) {
    val c = LocalPb.current
    Card(modifier.clearAndSetSemantics { }, padded = false) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 68.dp).padding(horizontal = PbSpace.s4, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3),
        ) {
            Box(Modifier.size(46.dp)) { Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).breathe().background(c.surfaceRaised)) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                Bone(132.dp, 14.dp); Bone(96.dp, 10.dp)
            }
            Bone(64.dp, 16.dp)
        }
    }
}

/** A quiet block standing in for text that has not loaded. */
@Composable
fun Bone(width: Dp, height: Dp, modifier: Modifier = Modifier) =
    Box(modifier.width(width).height(height).clip(CircleShape).breathe().background(LocalPb.current.surfaceRaised))

/**
 * The slow breath every placeholder shares: opacity easing between dim and full about once a second, so a page that is waiting
 * reads as working rather than stuck. Still when the phone asks for less motion.
 */
@Composable
fun Modifier.breathe(): Modifier {
    if (reducedMotion()) return this
    val a = androidx.compose.animation.core.rememberInfiniteTransition(label = "breathe").animateFloat(0.45f, 1f,
        androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(900, easing = androidx.compose.animation.core.FastOutSlowInEasing), androidx.compose.animation.core.RepeatMode.Reverse), label = "breathe-alpha")
    return graphicsLayer { alpha = a.value }
}
