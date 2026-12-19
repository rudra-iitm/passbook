package app.passbook.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.passbook.ask.AskChart
import app.passbook.ask.AskQuery
import app.passbook.ask.Block
import app.passbook.ask.CalloutKind
import app.passbook.ask.Figure
import app.passbook.ask.FollowUp
import app.passbook.ask.SourceChip
import app.passbook.ask.SourceKind
import androidx.compose.ui.graphics.graphicsLayer
import app.passbook.ask.TableRow
import app.passbook.data.TxnRow
import kotlin.math.abs

/** What a block may do when tapped: run a query, ask words, open a page, or show rows. Set once by the page. */
internal class AskActions(
    val run: (String, AskQuery) -> Unit,
    val ask: (String) -> Unit,
    val open: (String) -> Unit,
    val rows: (List<TxnRow>) -> Unit,
    /** The page's one line on where questions are read, true to the switches as they are now. */
    val privacy: () -> String = { "" },
)

/** One block of an answer, set directly on the page. [first]: this is the answer's first showing, so the figure counts up. */
@Composable
internal fun AnswerBlock(b: Block, allRows: List<TxnRow>, act: AskActions, first: Boolean) {
    when (b) {
        is Block.Headline -> Headline(b, first)
        is Block.Callout -> Callout(b)
        is Block.Note -> T(b.text, PbType.caption, LocalPb.current.stale)
        is Block.SamePerson -> {
            val ctx = androidx.compose.ui.platform.LocalContext.current
            androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(PbSpace.s2)) {
                T(b.text, PbType.caption, LocalPb.current.inkMuted, Modifier.weight(1f))
                IconChip("Split", Glyph.Person, outlined = true) { app.passbook.ask.PayeeAliases.split(ctx, b.keys); act.run("Split them apart", b.split) }
            }
        }
        is Block.Chart -> ChartBlock(b, allRows, act)
        is Block.Table -> TableBlock(b.rows, act)
        is Block.Txns -> TxnsBlock(b, allRows, act)
        is Block.Sources -> SourcesBlock(b.chips, allRows, act)
        is Block.FollowUps -> FollowUpsBlock(b.chips, act)
        is Block.Used -> UsedBlock(b.lines)
    }
}

/** The figure, large, and the one sentence that says it. Read by TalkBack as that sentence alone. */
@Composable
private fun Headline(b: Block.Headline, first: Boolean) {
    val c = LocalPb.current
    val still = reducedMotion()
    val said = b.sentence.ifBlank { listOfNotNull(b.label, when (val f = b.figure) { is Figure.Money -> Money.plain(f.minor, paise = f.minor % 100 != 0L); is Figure.Count -> "${f.n} ${f.noun}"; is Figure.Words -> f.text }).joinToString(": ") }
    Column(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = said; liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(PbSpace.s1)) {
        b.label?.let { T(it, PbType.cardTitle, c.inkMuted, maxLines = 2) }
        when (val f = b.figure) {
            is Figure.Money -> {
                // Counts up from nothing the first time an answer lands; after that, and with animations off, it is simply there.
                val t = remember(f.minor) { Animatable(if (first && !still) 0f else 1f) }
                LaunchedEffect(f.minor) { if (t.value < 1f) t.animateTo(1f, tween(620)) }
                val shown = if (t.value >= 1f) f.minor else Math.round(f.minor * app.passbook.ui.SyncCoins.ease(t.value).toDouble())
                Amount(shown, PbType.amountHero, showSign = f.signed && f.minor > 0, showPaise = f.minor % 100 != 0L)
            }
            is Figure.Count -> Row(verticalAlignment = Alignment.Bottom) {
                T(Money.groupIndian(f.n.toLong()), PbType.amountHero.copy(fontFeatureSettings = "tnum"))
                T(" " + f.noun, PbType.lead, c.inkMuted, Modifier.padding(bottom = 8.dp))
            }
            is Figure.Words -> T(f.text, PbType.title)
        }
        // Blank under a full-context answer: Gemini's checked words say it just above.
        if (b.sentence.isNotBlank()) T(b.sentence, PbType.lead, c.ink, Modifier.padding(top = PbSpace.s1))
    }
}

@Composable
private fun Callout(b: Block.Callout) {
    val c = LocalPb.current
    val (glyph, hue) = when (b.kind) {
        CalloutKind.VsLast -> Glyph.Chart to c.accent
        CalloutKind.Large -> Glyph.Alert to c.stale
        CalloutKind.Share -> Glyph.Target to c.accent
        CalloutKind.NotCounted -> Glyph.Info to c.inkMuted
        CalloutKind.Statements -> Glyph.Check to c.gain
    }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(PbRadius.md)).background(c.surfaceRaised).padding(horizontal = PbSpace.s3, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
        Box(Modifier.size(28.dp).clip(CircleShape).background(hue.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) { LineIcon(glyph, hue, 16.dp) }
        T(b.text, PbType.body, c.ink, Modifier.weight(1f))
    }
}

// ---- Charts ----

@Composable
private fun ChartBlock(b: Block.Chart, allRows: List<TxnRow>, act: AskActions) {
    Box(Modifier.fillMaxWidth().padding(vertical = PbSpace.s1)) {
        when (val ch = b.chart) {
            is AskChart.Months -> MonthBars(ch, b.alt, act)
            is AskChart.Versus -> VersusBars(ch, b.alt) { act.rows(allRows) }
            is AskChart.Ranked -> RankedBars(ch, act)
            is AskChart.Cumulative -> CumulativeLine(ch, b.alt) { act.rows(allRows) }
            is AskChart.Split -> SplitTiles(ch, act)
        }
    }
}

/** A trend: one bar a month, the running month hatched lighter and marked "so far". Each bar asks that month's total. */
@Composable
private fun MonthBars(ch: AskChart.Months, alt: String, act: AskActions) {
    val c = LocalPb.current
    val peak = ch.bars.maxOf { abs(it.minor) }.coerceAtLeast(1L).toFloat()
    Column(Modifier.fillMaxWidth().semantics { contentDescription = alt }) {
        Row(Modifier.fillMaxWidth().height(150.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
            ch.bars.forEach { b ->
                Column(Modifier.weight(1f).clip(RoundedCornerShape(PbRadius.sm))
                    .then(if (b.ask != null) Modifier.clickable(role = Role.Button, onClickLabel = "Show ${b.label}") { act.run(b.label + if (b.partial) " so far" else "", b.ask) } else Modifier),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                    T(Money.short(b.minor), PbType.label, if (b.partial) c.accent else c.inkMuted, maxLines = 1)
                    val h = 4.dp + 112.dp * (abs(b.minor) / peak)
                    Box(Modifier.padding(top = 4.dp).width(26.dp).height(h).clip(RoundedCornerShape(topStart = 7.dp, topEnd = 7.dp, bottomStart = 3.dp, bottomEnd = 3.dp))
                        .background(if (b.partial) c.accent.copy(alpha = 0.35f) else c.ink.copy(alpha = 0.55f))
                        .then(if (b.partial) Modifier.drawWithCache {
                            // The open month: an outline in the accent over a lighter fill, so "not over yet" reads at a glance.
                            val stroke = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
                            onDrawWithContent { drawContent(); drawRoundRect(c.accent, style = stroke, cornerRadius = CornerRadius(7.dp.toPx())) }
                        } else Modifier))
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = PbSpace.s1), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ch.bars.forEach { b -> T(b.label, PbType.label.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center), if (b.partial) c.accent else c.inkMuted, Modifier.weight(1f).padding(horizontal = 1.dp), maxLines = 1) }
        }
        if (ch.bars.any { it.partial }) T("The last month is not over yet", PbType.caption, c.inkFaint, Modifier.padding(top = PbSpace.s1))
    }
}

/** A comparison: two bars side by side, the difference said between them. Tapping opens the rows behind both. */
@Composable
private fun VersusBars(ch: AskChart.Versus, alt: String, open: () -> Unit) {
    val c = LocalPb.current
    val peak = maxOf(abs(ch.a.minor), abs(ch.b.minor)).coerceAtLeast(1L).toFloat()
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(PbRadius.md)).clickable(role = Role.Button, onClickLabel = "Show the transactions", onClick = open).semantics(mergeDescendants = true) { contentDescription = alt }) {
        Row(Modifier.fillMaxWidth().height(160.dp), horizontalArrangement = Arrangement.spacedBy(PbSpace.s4), verticalAlignment = Alignment.Bottom) {
            listOf(ch.a to c.accent, ch.b to c.ink.copy(alpha = 0.45f)).forEach { (s, fill) ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                    Amount(s.minor, PbType.figure, showPaise = false)
                    Box(Modifier.padding(top = PbSpace.s1).fillMaxWidth(0.46f).height(6.dp + 100.dp * (abs(s.minor) / peak)).clip(RoundedCornerShape(topStart = PbRadius.sm, topEnd = PbRadius.sm, bottomStart = 3.dp, bottomEnd = 3.dp)).background(fill))
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = PbSpace.s1), horizontalArrangement = Arrangement.spacedBy(PbSpace.s4)) {
            listOf(ch.a, ch.b).forEach { s ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    T(s.label, PbType.control, c.ink, maxLines = 1)
                    T(if (s.count == 1) "1 payment" else "${s.count} payments", PbType.caption, c.inkMuted, maxLines = 1)
                }
            }
        }
        Row(Modifier.align(Alignment.CenterHorizontally).padding(top = PbSpace.s3).clip(CircleShape).background(c.surfaceRaised).padding(horizontal = PbSpace.s3, vertical = 6.dp)) {
            T(ch.difference + if (ch.difference != "The same") " than ${ch.b.label}" else "", PbType.caption.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"), c.ink, maxLines = 1)
        }
    }
}

/** A top-N: rank, logo or monogram, name, its count, and a bar of its share of the first. Each asks its own total. */
@Composable
private fun RankedBars(ch: AskChart.Ranked, act: AskActions) {
    val c = LocalPb.current
    // Parts of one whole also get the app's ring (as a tag's page and the month's breakdown draw it); a slice tapped lights its row.
    var picked by androidx.compose.runtime.saveable.rememberSaveable(ch) { androidx.compose.runtime.mutableStateOf<Int?>(null) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (ch.donut) {
            val slices = remember(ch, c) { ch.bars.map { Slice(it.label, it.minor, PbData.hueFor(it.label, c)) } }
            Box(Modifier.fillMaxWidth().padding(bottom = PbSpace.s3), contentAlignment = Alignment.Center) { Donut(slices, picked, { picked = it }, diameter = 168.dp) }
        }
        ch.bars.forEachIndexed { i, b ->
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(PbRadius.md))
                .then(if (picked != null && picked != i) Modifier.graphicsLayer { alpha = 0.4f } else Modifier)
                .then(if (b.ask != null) Modifier.clickable(role = Role.Button) { act.run(b.label, b.ask) } else Modifier).padding(vertical = 6.dp, horizontal = PbSpace.s1),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
                T("${i + 1}", PbType.figure, c.inkFaint, Modifier.width(18.dp), maxLines = 1)
                if (b.mark != app.passbook.ask.RowMark.None) RowMarkTile(b.mark) else IconTile(Glyph.Tag, PbData.hueFor(b.label, c), 36.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        T(b.label, PbType.bodyStrong, c.ink, Modifier.weight(1f), maxLines = 1)
                        Amount(b.minor, PbType.rowAmount, showPaise = b.minor % 100 != 0L, modifier = Modifier.padding(start = PbSpace.s2))
                    }
                    // The share bar, drawn as Home draws its category bar: a rounded fill on a faint track.
                    val hue = if (b.logo) c.accent else PbData.hueFor(b.label, c)
                    Box(Modifier.fillMaxWidth().height(5.dp).clip(CircleShape).background(c.surfaceRaised)) {
                        Box(Modifier.fillMaxWidth(b.fraction.coerceIn(0.02f, 1f)).height(5.dp).clip(CircleShape).background(hue))
                    }
                    b.detail?.let { T(it, PbType.caption, c.inkMuted, maxLines = 1) }
                }
            }
        }
    }
}

/**
 * A month's total as it built up, day by day, in the accent over a soft area, as Home's cash-flow chart draws, with the month before
 * as a faint dashed line over the same days. Paths are made once per size and data, never per frame.
 */
@Composable
private fun CumulativeLine(ch: AskChart.Cumulative, alt: String, open: () -> Unit) {
    val c = LocalPb.current
    val peak = maxOf(ch.now.maxOrNull() ?: 0L, ch.before?.maxOrNull() ?: 0L).coerceAtLeast(1L).toFloat()
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(PbRadius.md)).clickable(role = Role.Button, onClickLabel = "Show the transactions", onClick = open).semantics(mergeDescendants = true) { contentDescription = alt }) {
        Row(horizontalArrangement = Arrangement.spacedBy(PbSpace.s4), modifier = Modifier.padding(bottom = PbSpace.s2)) {
            Legend(ch.nowLabel, c.accent, dashed = false)
            ch.beforeLabel?.let { Legend(it, c.inkMuted, dashed = true) }
        }
        Spacer(Modifier.fillMaxWidth().height(132.dp).drawWithCache {
            val pad = 6.dp.toPx(); val w = size.width - pad * 2; val h = size.height - pad * 2
            fun x(i: Int) = pad + w * (i.toFloat() / (ch.days - 1).coerceAtLeast(1))
            fun y(v: Long) = pad + h - h * (v / peak)
            fun path(vs: List<Long>) = Path().apply { vs.forEachIndexed { i, v -> if (i == 0) moveTo(x(i), y(v)) else lineTo(x(i), y(v)) } }
            val now = path(ch.now)
            val area = Path().apply { addPath(now); lineTo(x(ch.now.lastIndex), pad + h); lineTo(x(0), pad + h); close() }
            val before = ch.before?.let { path(it) }
            val fill = Brush.verticalGradient(listOf(c.accent.copy(alpha = 0.24f), c.accent.copy(alpha = 0.02f)), startY = pad, endY = pad + h)
            val dash = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))
            val line = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            val ghost = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = dash)
            val end = Offset(x(ch.now.lastIndex), y(ch.now.lastOrNull() ?: 0L))
            onDrawBehind {
                drawLine(c.borderControl.copy(alpha = 0.5f), Offset(0f, pad + h), Offset(size.width, pad + h), 1.dp.toPx(), pathEffect = dash)
                before?.let { drawPath(it, c.inkMuted.copy(alpha = 0.7f), style = ghost) }
                if (ch.now.size > 1) { drawPath(area, fill); drawPath(now, c.accent, style = line) }
                drawCircle(c.bg, 6.dp.toPx(), end); drawCircle(c.accent, 4.dp.toPx(), end)
            }
        })
        Row(Modifier.fillMaxWidth().padding(top = PbSpace.s1)) {
            T("1", PbType.caption, c.inkMuted, Modifier.weight(1f), maxLines = 1)
            T("${ch.days}", PbType.caption, c.inkMuted, maxLines = 1)
        }
    }
}

@Composable
private fun Legend(label: String, color: Color, dashed: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(Modifier.size(width = 16.dp, height = 8.dp)) {
            drawLine(color, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 2.dp.toPx(), StrokeCap.Round,
                pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())) else null)
        }
        T(label, PbType.caption, LocalPb.current.inkMuted, maxLines = 1)
    }
}

/** What a net worth part is, which decides its dot's colour: money the owner has, money invested, or money owed. */
internal enum class SplitTone { Have, Invested, Owed }

/**
 * The tone of each part, by what the part is ([NetWorthShown]'s labels) and never by where it stands: an answer leaves a part out
 * when there is no figure for it, and by position the next part then took the colour of the one left out.
 */
internal fun splitTones(labels: List<String>): List<SplitTone> = labels.map {
    when (it) { NetWorthShown.INVESTED -> SplitTone.Invested; NetWorthShown.ON_CARDS -> SplitTone.Owed; else -> SplitTone.Have }
}

/** Net worth's parts as Home's tiles, each opening the page that explains it. */
@Composable
private fun SplitTiles(ch: AskChart.Split, act: AskActions) {
    val c = LocalPb.current
    // Home's three colours, given by what each part is ([splitTones]).
    val tones = splitTones(ch.parts.map { it.label })
    Tiles {
        ch.parts.forEachIndexed { i, p ->
            Tile({ act.open(p.route) }) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(when (tones[i]) { SplitTone.Have -> c.gain; SplitTone.Invested -> c.accentBase; SplitTone.Owed -> c.loss }))
                T(p.label, PbType.caption, c.inkMuted, Modifier.padding(top = PbSpace.s2), maxLines = 1)
                Amount(p.minor, PbType.figure, showPaise = false)
            }
        }
    }
}

// ---- Lists ----

@Composable
private fun TableBlock(rows: List<TableRow>, act: AskActions) {
    val c = LocalPb.current
    var all by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    Card(padded = false) {
        (if (all) rows else rows.take(app.passbook.ask.AskFlow.SHOWN)).forEachIndexed { i, r ->
            if (i > 0) Rule(Modifier.padding(start = PbSpace.s4))
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).then(if (r.ask != null) Modifier.clickable(role = Role.Button) { act.run(r.label, r.ask) } else Modifier)
                .padding(horizontal = PbSpace.s4, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
                r.rank?.let { T("$it", PbType.figure, c.inkFaint, Modifier.width(18.dp), maxLines = 1) }
                if (r.mark != app.passbook.ask.RowMark.None) RowMarkTile(r.mark)
                Column(Modifier.weight(1f)) {
                    T(r.label, PbType.bodyStrong, maxLines = 2)
                    r.detail?.let { T(it, PbType.caption, c.inkMuted, maxLines = 3) }
                }
                r.minor?.let { Amount(it, PbType.rowAmount, showPaise = it % 100 != 0L) }
                if (r.ask != null) LineIcon(Glyph.Chevron, c.inkFaint, 18.dp)
            }
        }
        if (rows.size > app.passbook.ask.AskFlow.SHOWN && !all) QuietButton("Show all ${rows.size}", { all = true }, Modifier.padding(horizontal = PbSpace.s2))
    }
}

@Composable
private fun TxnsBlock(b: Block.Txns, allRows: List<TxnRow>, act: AskActions) {
    Card(padded = false) {
        // Each row's mark as the Transactions list draws it: the payee's logo with the bank's badge, or the owner's purpose when one names it.
        b.rows.forEachIndexed { i, r -> if (i > 0) Rule(Modifier.padding(start = 68.dp)); TxnLine(r, leading = { RowAvatar(r) }) { act.open("txn/${r.id}") } }
        if (b.total > b.rows.size) QuietButton("Show all ${b.total}", { act.rows(allRows) }, Modifier.padding(horizontal = PbSpace.s2))
    }
}

// ---- Chips ----

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourcesBlock(chips: List<SourceChip>, allRows: List<TxnRow>, act: AskActions) {
    val c = LocalPb.current
    Column(verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
        T("Sources", PbType.label.copy(letterSpacing = androidx.compose.ui.unit.TextUnit.Unspecified), c.inkFaint, Modifier.semantics { heading() })
        FlowRow(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
            chips.forEach { s ->
                val glyph = when (s.kind) { SourceKind.Rows -> Glyph.List; SourceKind.Statement -> Glyph.Doc; SourceKind.Account -> if (s.route?.startsWith("card/") == true) Glyph.CardIcon else Glyph.Bank; SourceKind.Email -> Glyph.Mail }
                val onClick = { if (s.kind == SourceKind.Rows) act.rows(allRows) else s.route?.let(act.open) ?: Unit }
                if (s.bank != null) BankChip(s.label, s.bank, document = s.kind == SourceKind.Statement, onClick = onClick)
                else IconChip(s.label, glyph, outlined = true, onClick = onClick)
            }
        }
    }
}

/** What was worked out for a full-context answer that names no one result as the answer: a quiet list, no figure put up. */
@Composable
private fun UsedBlock(lines: List<String>) {
    val c = LocalPb.current
    androidx.compose.foundation.layout.Column(verticalArrangement = Arrangement.spacedBy(PbSpace.s1)) {
        T("Sources", PbType.label, c.inkFaint)
        lines.forEach { T(it, PbType.caption, c.inkMuted, maxLines = 3) }
    }
}

@Composable
private fun FollowUpsBlock(chips: List<FollowUp>, act: AskActions) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
        chips.forEach { f -> IconChip(f.label, Glyph.Chevron, outlined = false, trailingGlyph = true) { act.run(f.question, f.query) } }
    }
}

/** A chip with a small glyph: [outlined] for a source (it opens something), filled for a next question (it asks). */
@Composable
internal fun IconChip(text: String, glyph: Glyph, outlined: Boolean, trailingGlyph: Boolean = false, onClick: () -> Unit) {
    val c = LocalPb.current
    Row(Modifier.heightIn(min = 40.dp).clip(CircleShape)
        .then(if (outlined) Modifier.drawWithCache { val s = Stroke(1.dp.toPx()); onDrawBehind { drawRoundRect(c.hairline.copy(alpha = 0.9f).let { h -> if (h.alpha < 0.1f) c.borderControl.copy(alpha = 0.35f) else h }, style = s, cornerRadius = CornerRadius(size.height / 2)) } } else Modifier.background(c.surfaceRaised))
        .clickable(role = Role.Button, onClick = onClick).padding(start = if (trailingGlyph) 16.dp else 12.dp, end = if (trailingGlyph) 10.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!trailingGlyph) LineIcon(glyph, c.inkMuted, 16.dp)
        T(text, PbType.control, c.ink, maxLines = 1)
        if (trailingGlyph) LineIcon(glyph, c.inkFaint, 14.dp)
    }
}

/** A source chip for an account or a statement: the bank's logo (or monogram), a small document mark for a statement. As compact as a chip. */
@Composable
private fun BankChip(text: String, bank: String, document: Boolean, onClick: () -> Unit) {
    val c = LocalPb.current
    Row(Modifier.heightIn(min = 40.dp).clip(CircleShape)
        .drawWithCache { val s = Stroke(1.dp.toPx()); onDrawBehind { drawRoundRect(c.hairline.copy(alpha = 0.9f).let { h -> if (h.alpha < 0.1f) c.borderControl.copy(alpha = 0.35f) else h }, style = s, cornerRadius = CornerRadius(size.height / 2)) } }
        .clickable(role = Role.Button, onClick = onClick).padding(start = 8.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(24.dp)) {
            Logo(Brands.bank(bank), fallback = bank, size = 20.dp, modifier = Modifier.align(Alignment.Center).unspoken())
            if (document) Box(Modifier.align(Alignment.BottomEnd).size(13.dp).clip(CircleShape).background(c.surface), contentAlignment = Alignment.Center) { LineIcon(Glyph.Doc, c.inkMuted, 10.dp) }
        }
        T(text, PbType.control, c.ink, maxLines = 1)
    }
}

/** The mark at the start of an answer's row ([app.passbook.ask.RowMark]): a logo or its monogram, a category's or tag's glyph on its colour, or a neutral glyph. */
@Composable
internal fun RowMarkTile(m: app.passbook.ask.RowMark, size: androidx.compose.ui.unit.Dp = 36.dp) {
    val c = LocalPb.current
    when (m) {
        is app.passbook.ask.RowMark.Payee -> Logo(Brands.merchant(m.name), fallback = m.name, size = size, modifier = Modifier.unspoken())
        is app.passbook.ask.RowMark.Fund -> Logo(Brands.fund(m.name) ?: Brands.merchant(m.name), fallback = m.name, size = size, modifier = Modifier.unspoken())
        is app.passbook.ask.RowMark.Bank -> Logo(Brands.bank(m.account), fallback = m.account, size = size, modifier = Modifier.unspoken())
        is app.passbook.ask.RowMark.Category -> {
            val book = app.passbook.data.Categories.book.collectAsStateWithLifecycle().value
            val id = book.own.firstOrNull { it.name.equals(m.name, true) }?.id ?: app.passbook.data.Seed.categories.firstOrNull { it.name.equals(m.name, true) }?.id
            CategoryMark(id, m.name, size)
        }
        is app.passbook.ask.RowMark.Tag -> TagMarkTile(m.name, size)
        is app.passbook.ask.RowMark.Neutral -> IconTile(if (m.key == "since") Glyph.Plus else Glyph.Info, c.inkMuted, size)
        app.passbook.ask.RowMark.None -> {}
    }
}

/** For the page: the hue a suggestion card's glyph gets. */
internal fun cardHue(i: Int, c: PbColors): Color = PbData.hues(c)[i % PbData.hues(c).size]
