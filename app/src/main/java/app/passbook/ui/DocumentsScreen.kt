package app.passbook.ui

import androidx.compose.foundation.layout.imePadding
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.passbook.PassbookApp
import app.passbook.backup.DrivePolicy
import app.passbook.data.DocGuess
import app.passbook.data.DocKind
import app.passbook.data.Document
import app.passbook.data.DocumentFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** The types the file picker offers: PDFs and pictures (a photographed receipt or a scanned payslip). */
internal val documentTypes = arrayOf("application/pdf", "image/*")

/** "Payslip · October 2026 · 120 KB" */
internal fun documentLine(d: Document, showKind: Boolean = true): String = listOfNotNull(
    DocKind.of(d.kind).label.takeIf { showKind }, d.forMonth?.let { runCatching { Dates.monthYear(it) }.getOrNull() }, DrivePolicy.size(d.sizeBytes),
).joinToString(" · ")

/** What went wrong adding files, in words for the owner. [failed] of [total] did not arrive; [why] is the first reason. */
internal fun addProblem(failed: Int, total: Int, why: Exception): String {
    val reason = when (why) {
        is DocumentFiles.TooLarge, is DocumentFiles.NotAllowed -> why.message.orEmpty()
        is java.io.IOException -> "The file could not be read."
        else -> "Something unexpected stopped it (${why.javaClass.simpleName})."
    }
    return if (total == 1) reason else "$failed of $total files were not added. $reason"
}

/**
 * Adds the picked files one after another and reports once. Used by the Documents page and by a transaction's attachments.
 * Returns how many arrived and, when some did not, why.
 */
internal suspend fun addDocuments(app: PassbookApp, uris: List<Uri>, kind: DocKind?, txnKey: String?): Pair<Int, String?> {
    var added = 0; var failed = 0; var first: Exception? = null
    for (uri in uris) {
        try { DocumentFiles.add(app, app.db.documentDao(), uri, kind, txnKey); added++ }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { failed++; if (first == null) first = e }
    }
    return added to first?.let { addProblem(failed, uris.size, it) }
}

/** Everything the owner has put into the app, newest month first, with one tap to open a file and one to change what is recorded about it. */
@Composable
fun DocumentsScreen(onBack: () -> Unit) {
    val c = LocalPb.current
    val context = LocalContext.current
    val app = context.applicationContext as PassbookApp
    val dao = remember(app) { app.db.documentDao() }
    val scope = rememberCoroutineScope()
    val loaded by remember(dao) { dao.all() }.collectAsStateWithLifecycle(null as List<Document>?)
    val docs = loaded
    var filter by rememberSaveable { mutableStateOf<String?>(null) }   // a DocKind key, or null for all
    var adding by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<Pair<String, String>?>(null) }   // strong + rest of the last result
    var problem by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<Document?>(null) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult   // backed out of the picker: nothing happened
        adding = true; said = null; problem = null
        scope.launch {
            try {
                val (added, why) = addDocuments(app, uris, filter?.let { DocKind.of(it) }, null)
                if (added > 0) said = "Added." to "$added ${if (added == 1) "file" else "files"}. Tap one to check its type and month."
                problem = why
            } finally { adding = false }
        }
    }

    editing?.let { d -> DocumentSheet(d, onDismiss = { editing = null }, onOpenFailed = { problem = "No app on this phone could open that file, or the file is missing." }) }

    Screen(c.toneNeutral, "Documents", root = false, onBack = onBack, trailing = {
        // The app's one icon button, on the same raised disc as before. While files are being copied in, the disc holds the turning
        // coin and says so; it is not a button then, since a second press would do nothing.
        val disc = Modifier.clip(androidx.compose.foundation.shape.CircleShape).background(c.surfaceRaised)
        if (adding) Box(disc.size(PbSpace.s8).says("Adding documents"), contentAlignment = Alignment.Center) { Loader(22.dp, c.ink) }
        // With nothing kept yet the page's own button says the same thing larger, so the header holds nothing.
        else if (!docs.isNullOrEmpty()) IconAction(Glyph.Plus, "Add documents", { pick.launch(documentTypes) }, disc, tint = c.ink, size = 22.dp)
    }) {
        if (docs == null) return@Screen
        said?.let { (strong, rest) -> item(key = "said") { Banner(strong, rest, PillTone.Ok) } }
        problem?.let { item(key = "problem") { Banner("Not added.", it, PillTone.Error) } }
        if (docs.isEmpty()) {
            item(key = "empty") {
                EmptyState(Glyph.Doc, "Keep your papers here", "Payslips, statements, tax forms and receipts. Each file is copied into Passbook, stays on this phone, and is included in your backups.", PbData.hues(c)[2]) {
                    PrimaryButton(if (adding) "Adding" else "Add PDFs or pictures", { pick.launch(documentTypes) }, enabled = !adding, loading = adding)
                }
            }
            return@Screen
        }
        val kinds = DocKind.entries.filter { k -> docs.any { it.kind == k.key } }
        val shown = docs.filter { filter == null || it.kind == filter }
        if (kinds.size > 1) item(key = "kinds") {
            Row(Modifier.horizontalScroll(rememberScrollState()).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                ChoiceChip("All · ${docs.size}", filter == null, { filter = null })
                kinds.forEach { k -> ChoiceChip("${k.plural} · ${docs.count { it.kind == k.key }}", filter == k.key, { filter = k.key }) }
            }
        }
        item(key = "list") {
            Card(padded = false) {
                shown.forEachIndexed { i, d ->
                    if (i > 0) Rule()
                    ValueRow(d.title, documentLine(d, showKind = filter == null) + if (d.txnKey != null) " · attached to a transaction" else "",
                        onClick = { editing = d }, leading = { LineIcon(Glyph.Doc, c.ink) }, trailing = { LineIcon(Glyph.Chevron, c.inkFaint, 20.dp) })
                }
            }
        }
        item(key = "total") {
            T("${docs.size} ${if (docs.size == 1) "document" else "documents"} · ${DrivePolicy.size(docs.sumOf { it.sizeBytes })} on this phone, and in every backup. Files are not encrypted.", PbType.caption, c.inkMuted)
        }
    }
}

/** One document: open it, or change its name, type, month and note. Changes are saved with the button; closing the sheet any other way keeps it as it was. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DocumentSheet(doc: Document, onDismiss: () -> Unit, onOpenFailed: () -> Unit) {
    val c = LocalPb.current
    val context = LocalContext.current
    val app = context.applicationContext as PassbookApp
    val scope = rememberCoroutineScope()
    var title by remember(doc.id) { mutableStateOf(doc.title) }
    var kind by remember(doc.id) { mutableStateOf(doc.kind) }
    var month by remember(doc.id) { mutableStateOf(doc.forMonth.orEmpty()) }
    var note by remember(doc.id) { mutableStateOf(doc.note.orEmpty()) }
    var confirmDelete by remember { mutableStateOf(false) }
    val monthOk = month.isBlank() || DocGuess.typedMonth(month) != null
    val changed = title.trim() != doc.title || kind != doc.kind || month.trim() != doc.forMonth.orEmpty() || note.trim() != doc.note.orEmpty()

    // Opens at full height: half open, the Save and Delete buttons were below the fold.
    PbSheet(onDismissRequest = onDismiss, containerColor = c.surface, contentColor = c.ink,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(horizontal = PbSpace.s5).padding(bottom = PbSpace.s6), verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            Heading(doc.title, maxLines = 2)
            T(documentLine(doc) + " · added ${Dates.dayMonth(doc.addedAt)}", PbType.caption, c.inkMuted)
            PrimaryButton("Open", { if (!DocumentFiles.open(context, doc)) { onOpenFailed(); onDismiss() } })
            Rule()
            EntryField(title, { title = it.take(80) }, "Name")
            FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                DocKind.entries.forEach { k -> ChoiceChip(k.label, kind == k.key, { kind = k.key }) }
            }
            EntryField(month, { month = it.take(7) }, "Month it is for, as 2026-10 (optional)")
            if (!monthOk) T("Write the month as year-month, like 2026-10, or leave it empty.", PbType.caption, c.loss)
            EntryField(note, { note = it.take(200) }, "Note (optional)")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                QuietButton(if (confirmDelete) "Tap again to delete" else "Delete", danger = true, onClick = {
                    if (!confirmDelete) confirmDelete = true
                    else scope.launch { DocumentFiles.remove(app, app.db.documentDao(), doc); onDismiss() }
                })
                PrimaryButton("Save changes", {
                    scope.launch {
                        app.db.documentDao().update(doc.copy(title = title.trim().ifEmpty { doc.title }, kind = kind, forMonth = DocGuess.typedMonth(month), note = note.trim().ifEmpty { null }))
                        onDismiss()
                    }
                }, Modifier.weight(1f), enabled = changed && monthOk)
            }
        }
    }
}

/** The files attached to one transaction, inside its page: each opens with a tap, and more can be added. */
@Composable
fun TxnAttachments(txnKey: String) {
    val c = LocalPb.current
    val context = LocalContext.current
    val app = context.applicationContext as PassbookApp
    val scope = rememberCoroutineScope()
    val docs by remember(txnKey) { app.db.documentDao().forTxn(txnKey) }.collectAsStateWithLifecycle(emptyList())
    var adding by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<Document?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        adding = true; problem = null
        scope.launch { try { problem = addDocuments(app, uris, DocKind.Receipt, txnKey).second } finally { adding = false } }
    }
    editing?.let { d -> DocumentSheet(d, onDismiss = { editing = null }, onOpenFailed = { problem = "No app on this phone could open that file, or the file is missing." }) }

    Card(padded = false) {
        docs.forEach { d ->
            ValueRow(d.title, documentLine(d), onClick = { editing = d }, leading = { LineIcon(Glyph.Doc, c.ink) }, trailing = { LineIcon(Glyph.Chevron, c.inkFaint, 20.dp) })
            Rule()
        }
        Row(Modifier.padding(horizontal = PbSpace.s2)) {
            QuietButton(if (adding) "Adding…" else if (docs.isEmpty()) "Attach a receipt or document" else "Attach another", enabled = !adding, onClick = { pick.launch(documentTypes) })
        }
        problem?.let { Banner("Not attached.", it, PillTone.Error, Modifier.padding(start = PbSpace.s4, end = PbSpace.s4, bottom = PbSpace.s4)) }
    }
}
