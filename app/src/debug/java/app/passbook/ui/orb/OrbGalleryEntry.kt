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
 * Every orb variant side by side, at real size beside a stand-in for the bar on the page's ground, and enlarged 4×, in any mood,
 * tab tint and theme. F is the one the app uses ([OrbStyle.Default]); A–E are the alternatives it was chosen over, kept here so
 * the choice can be revisited.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OrbGallery(onBack: () -> Unit) {
    var mood by remember { mutableStateOf(OrbMood.Idle) }
    var tab by remember { mutableStateOf("None") }
    var dark by remember { mutableStateOf(true) }
    var size by remember { mutableStateOf(44) }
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
                        listOf(36, 40, 44).forEach { s -> Chip("${s}dp", s == size) { size = s } }
                    }
                }
            }
            variants.forEach { style ->
                item(key = style.name) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column(Modifier.width(160.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            T(style.name, PbType.caption)
                            BarStandIn(tone) { StyledOrb(mood, Modifier, size.dp, palette, 1f, 1f, level, false, null, style) }
                        }
                        StyledOrb(mood, Modifier.clip(RoundedCornerShape(12.dp)).background(c.bg), (size * 4).dp, palette, 1f, 1f, level, false, null, style)
                    }
                }
            }
        }
    }
}

/** The bar's right end and the Ask box beside it, on the page's ground just above the bar, as the real bar lays them out. */
@Composable
private fun BarStandIn(tone: Color?, orb: @Composable () -> Unit) {
    val c = LocalPb.current
    Box(Modifier.width(160.dp).height(76.dp).clip(RoundedCornerShape(12.dp))
        .background(Brush.verticalGradient(listOf(lerp(c.bg, tone ?: c.bg, 0.12f), c.bg))), contentAlignment = Alignment.CenterStart) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.width(88.dp).height(60.dp).clip(RoundedCornerShape(topEnd = 30.dp, bottomEnd = 30.dp)).background(c.bar)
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

/** The variants explored. Debug builds only. */
private val variants = listOf(
    OrbStyle.Default.copy(name = "F Nebula (chosen)"),
    /** A: mesh-forward wireframe, depth-faded edges, small joints, a faint body. Read as a globe. */
    OrbStyle("A Mesh", points = 110, k = 3, edgeAlpha = 0.62f, dotAlpha = 0.5f, bodyAlpha = 0.14f),
    /** B: dense point cloud with whisper edges (closest to Thinking Orbs, in colour). Read as a dotted sticker. */
    OrbStyle("B Cloud", points = 170, k = 3, edgeAlpha = 0.14f, dotAlpha = 0.9f, dotRadiusDp = 0.55f, bodyAlpha = 0.14f),
    /** C: a sparse core mesh inside a slower, larger, fainter shell, over a moderate body. Busy at 40 dp. */
    OrbStyle("C Shells", points = 72, k = 3, edgeAlpha = 0.5f, dotAlpha = 0.35f, shellPoints = 46, shellAlpha = 0.26f, bodyAlpha = 0.24f),
    /** D: soft body and fine latitude ribbons, almost no mesh. Too thin at real size; reads as a gyroscope. */
    OrbStyle("D Ribbons", points = 60, k = 0, edgeAlpha = 0f, dotAlpha = 0.35f, dotRadiusDp = 0.36f, ribbons = 5, ribbonAlpha = 0.5f, bodyAlpha = 0.32f),
    /** E: a jittered translucent mesh with two ribbons through it over a static body. Close, but flat colour. */
    OrbStyle("E Hybrid", points = 92, k = 3, edgeAlpha = 0.46f, dotAlpha = 0.42f, ribbons = 2, ribbonAlpha = 0.34f, bodyAlpha = 0.3f, jitter = 0.4f, glow = true, shimmer = 0.5f),
)
