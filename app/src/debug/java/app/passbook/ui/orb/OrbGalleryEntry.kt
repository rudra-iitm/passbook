package app.passbook.ui.orb

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.passbook.ui.LocalPb
import app.passbook.ui.PassbookTheme
import app.passbook.ui.PbType
import app.passbook.ui.T

/** Debug builds only: the orb gallery behind `--es open orbs`. */
internal val orbGallery: (@Composable (onBack: () -> Unit) -> Unit)? = { OrbGallery(it) }

/**
 * The orb at real size beside a stand-in for the bar on the page's ground, and enlarged 4×, in any mood, tab tint, theme and size.
 * "Canvas" forces the API 29–32 fallback on, so it can be compared with the shader on this phone.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OrbGallery(onBack: () -> Unit) {
    var mood by remember { mutableStateOf(OrbMood.Idle) }
    var tab by remember { mutableStateOf("None") }
    var dark by remember { mutableStateOf(true) }
    var size by remember { mutableStateOf(48) }
    var canvasOnly by remember { mutableStateOf(OrbDebug.forceCanvas) }
    PassbookTheme(dark = dark) {
        val c = LocalPb.current
        val tone = when (tab) { "Home" -> c.toneHome; "Txn" -> c.toneTxn; "Invest" -> c.toneInvest; "Sources" -> c.toneSources; else -> null }
        val palette = rememberOrbPalette(tone)
        val level = remember { { val t = System.nanoTime() / 1e9; (0.5 + 0.5 * kotlin.math.sin(t * 5.1) * kotlin.math.sin(t * 1.3)).toFloat() } }
        LazyColumn(Modifier.fillMaxSize().background(c.bg).statusBarsPadding().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) { Chip("Back", false) { onBack() }; T("  Orb lab", PbType.section) }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        OrbMood.entries.forEach { m -> Chip(m.name, m == mood) { mood = m } }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("None", "Home", "Txn", "Invest", "Sources").forEach { t -> Chip(t, t == tab) { tab = t } }
                        Chip(if (dark) "Dark" else "Light", false) { dark = !dark }
                        Chip("Canvas", canvasOnly) { canvasOnly = !canvasOnly; OrbDebug.forceCanvas = canvasOnly }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        // A size chosen here is also what the real bar draws, once you go back to a tab.
                        listOf(40, 44, 48).forEach { s -> Chip("${s}dp", s == size) { size = s; OrbDebug.barSizeDp = s.toFloat() } }
                    }
                }
            }
            item(key = "orb-$canvasOnly") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    BarStandIn(tone) { AssistantOrb(mood, Modifier, size.dp, palette, level = level) }
                    Box(Modifier.padding(start = 40.dp, top = 30.dp, bottom = 40.dp)) { AssistantOrb(mood, Modifier, (size * 4).dp.coerceAtMost(260.dp), palette, level = level) }
                }
            }
        }
    }
}

/** The bar's right end and the Ask box beside it, on the page's ground just above the bar, as the real bar lays them out. */
@Composable
private fun BarStandIn(tone: Color?, orb: @Composable () -> Unit) {
    val c = LocalPb.current
    Box(Modifier.width(200.dp).height(80.dp).clip(RoundedCornerShape(12.dp))
        .background(Brush.verticalGradient(listOf(lerp(c.bg, tone ?: c.bg, 0.12f), c.bg))), contentAlignment = Alignment.CenterStart) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.width(120.dp).height(60.dp).clip(RoundedCornerShape(topEnd = 30.dp, bottomEnd = 30.dp)).background(c.bar)
                .border(1.dp, if (c.edge.alpha > 0f) c.edge else c.hairline, RoundedCornerShape(topEnd = 30.dp, bottomEnd = 30.dp)))
            Box(Modifier.size(60.dp), contentAlignment = Alignment.Center) { orb() }
        }
    }
}

@Composable
private fun Chip(label: String, on: Boolean, onClick: () -> Unit) {
    val c = LocalPb.current
    Box(Modifier.clip(CircleShape).background(if (on) c.ink else Color.Transparent).border(1.dp, c.hairline, CircleShape).clickable(onClick = onClick)
        .padding(horizontal = 10.dp, vertical = 6.dp)) { T(label, PbType.caption, if (on) c.bg else c.ink) }
}
