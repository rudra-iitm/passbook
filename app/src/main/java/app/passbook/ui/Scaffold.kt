package app.passbook.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.passbook.ai.Pipeline
import app.passbook.data.Account
import app.passbook.data.Seed
import app.passbook.data.PassbookDao
import app.passbook.data.TxnRow


private val BottomClearance = 104.dp

/** Every screen sits on a tone wash that fades into the ground within about 600dp. */
@Composable
fun Screen(
    tone: Color, title: String, root: Boolean, onBack: (() -> Unit)? = null,
    trailing: @Composable () -> Unit = {}, content: LazyListScope.() -> Unit,
) {
    val c = LocalPb.current
    Box(
        Modifier.fillMaxSize().background(c.bg).drawBehind {
            val end = 600.dp.toPx()
            drawRect(
                Brush.verticalGradient(0f to tone, (200f / 600f) to lerp(c.bg, tone, 0.55f), 1f to c.bg, startY = 0f, endY = end),
                size = size.copy(height = minOf(size.height, end)),
            )
        }
    ) {
        LazyColumn(
            // imePadding keeps a field being typed in above the keyboard; the bottom clearance is the floating bar plus the system's own bar.
            Modifier.fillMaxSize().statusBarsPadding().imePadding(),
            contentPadding = PaddingValues(start = PbSpace.s4, end = PbSpace.s4, top = PbSpace.s4,
                bottom = BottomClearance + androidx.compose.foundation.layout.WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()),
            verticalArrangement = Arrangement.spacedBy(PbSpace.s3),
        ) {
            item(key = "top") {
                Row(Modifier.fillMaxWidth().heightIn(min = PbSpace.s8).padding(bottom = PbSpace.s2), verticalAlignment = Alignment.CenterVertically) {
                    if (onBack != null) {
                        androidx.compose.material3.IconButton(onClick = onBack, modifier = Modifier.size(PbSpace.s8).semantics { contentDescription = "Back" }) {
                            LineIcon(Glyph.Back, c.accent)
                        }
                    }
                    T(title, if (root) PbType.titleRoot else PbType.title, modifier = Modifier.weight(1f).semantics { heading() }, maxLines = 1)
                    trailing()
                }
            }
            content()
        }
    }
}

fun LazyListScope.section(title: String) = item(key = "sec-$title") {
    T(title, PbType.section, modifier = Modifier.padding(top = PbSpace.s3).semantics { heading() })
}

// ---- Bottom bar ----

enum class Tab(val route: String, val label: String, val glyph: Glyph) {
    Home("home", "Home", Glyph.Home), Ledger("ledger", "Transactions", Glyph.List),
    Invest("invest", "Investments", Glyph.Chart), Sources("sources", "Sources", Glyph.Mail),
}

@Composable
fun BottomBar(current: String?, onSelect: (Tab) -> Unit, modifier: Modifier = Modifier) {
    val c = LocalPb.current
    // The bar as it was first drawn: a floating pill with a full-height rounded highlight behind the active icon.
    // Each item is a selectable tab with its name for screen readers and Material's ripple on press.
    Row(modifier.clip(CircleShape).background(c.bar).padding(PbSpace.s2).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s1)) {
        Tab.entries.forEach { tab ->
            val on = tab.route == current
            Box(
                Modifier.size(64.dp, PbSpace.s8).clip(CircleShape).background(if (on) c.surfaceRaised else Color.Transparent)
                    .selectable(selected = on, role = androidx.compose.ui.semantics.Role.Tab, onClick = { onSelect(tab) })
                    .semantics { contentDescription = tab.label },
                contentAlignment = Alignment.Center,
            ) { LineIcon(tab.glyph, if (on) c.ink else c.inkMuted) }
        }
    }
}
