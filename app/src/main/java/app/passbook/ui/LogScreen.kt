package app.passbook.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import app.passbook.ErrorLog

/** What went wrong lately, kept on the phone. Shown newest first; sharing it is the owner's choice and uses the phone's share sheet. */
@Composable
fun LogScreen(onBack: () -> Unit) {
    val c = LocalPb.current
    val context = LocalContext.current
    var text by remember { mutableStateOf(ErrorLog.read()) }
    Screen(c.toneNeutral, "Activity log", root = false, onBack = onBack) {
        item(key = "about") { T("Crashes and failures the app recovered from, with where they happened. No email or statement text is recorded, and nothing is sent anywhere unless you share it.", PbType.caption, c.inkMuted) }
        if (text.isBlank()) { item(key = "none") { EmptyState(Glyph.Info, "Nothing has gone wrong", "If a sync, a backup or a page fails, what happened is noted here.", PbData.hues(c)[0]) }; return@Screen }
        item(key = "actions") {
            Row(Modifier.fillMaxWidth()) {
                QuietButton("Share", { context.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, text.takeLast(20_000)), "Share the activity log")) })
                QuietButton("Clear", { ErrorLog.clear(); text = "" }, danger = true)
            }
        }
        item(key = "text") {
            // Entries are separated by a line starting at the margin; newest first.
            val entries = text.trimEnd().split(Regex("\\n(?=\\S)")).reversed().take(120)
            Card { Row(Modifier.horizontalScroll(rememberScrollState())) { androidx.compose.foundation.text.BasicText(entries.joinToString("\n\n"), style = PbType.caption.copy(color = c.inkMuted, fontFamily = FontFamily.Monospace)) } }
        }
    }
}
