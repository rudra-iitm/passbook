package app.passbook.ui.workflow

import androidx.compose.ui.graphics.Color

/** The four chapters of a run. Each has its own pastel palette, taken from the workflow reference. */
enum class WorkflowGroup(val title: String, val tint: Color, val ink: Color, val back: Color, val shade: Color) {
    Connections("Connections", Color(0xFFEDDFF6), Color(0xFF674786), Color(0xFFDAC2ED), Color(0xFFBDA1DC)),
    Inbox("Inbox", Color(0xFFDEECFC), Color(0xFF365C82), Color(0xFFC2DAFA), Color(0xFFA0C2E9)),
    Files("Files", Color(0xFFD9EEE1), Color(0xFF365F50), Color(0xFFB9DFCA), Color(0xFF9BCCB3)),
    Results("Results", Color(0xFFF6E3CF), Color(0xFF81583C), Color(0xFFEDD0AF), Color(0xFFDDBA91)),
}

/** The twelve stages, in order. [title] and [detail] are the wording used when the caller gives none. */
enum class WorkflowStage(val group: WorkflowGroup, val title: String, val detail: String) {
    ConnectingGmail(WorkflowGroup.Connections, "Connecting to Gmail", "Opening a connection to your inbox."),
    GmailConnected(WorkflowGroup.Connections, "Gmail connected", "Your inbox is ready to sync."),
    ConnectingDrive(WorkflowGroup.Connections, "Connecting to Drive", "Opening a connection to your file destination."),
    DriveConnected(WorkflowGroup.Connections, "Drive connected", "Your destination folder is ready."),
    SyncingGmail(WorkflowGroup.Inbox, "Syncing Gmail", "Collecting messages from your inbox."),
    ReadingEmails(WorkflowGroup.Inbox, "Reading emails", "Reading your messages."),
    FindingAttachments(WorkflowGroup.Inbox, "Finding attachments", "Looking through messages for attached files."),
    PreparingFiles(WorkflowGroup.Files, "Preparing files", "Preparing documents."),
    UploadingToDrive(WorkflowGroup.Files, "Uploading to Drive", "Sending files to your Drive folder."),
    ParsingWithGemini(WorkflowGroup.Results, "Parsing with Gemini", "Extracting the details from your documents."),
    OrganizingResults(WorkflowGroup.Results, "Organizing results", "Filing the extracted details with each document."),
    Complete(WorkflowGroup.Results, "Everything is ready", "The run has finished."),
    ;

    val number: Int get() = ordinal + 1
    val connecting: Boolean get() = this == ConnectingGmail || this == ConnectingDrive
    val connected: Boolean get() = this == GmailConnected || this == DriveConnected
}

/**
 * How the operation behind the stage stands.
 * [Running] is the only state that animates progress. [Done] is used only once the operation itself has confirmed success.
 */
enum class OpState { Running, Done, Empty, Failed }

/** The words drawn inside an illustration. Real runs pass real names; only the preview uses sample ones. */
data class SceneLabels(
    val inbox: List<String> = listOf("Bank alerts", "Card alerts", "Statements"),
    val folders: List<String> = listOf("Statements", "Receipts", "Backups"),
    val message: String = "Message",
    val attachment: String = "statement.pdf",
    val documents: List<String> = listOf("Statement", "Statement", "Statement"),
    val upload: String = "statement.pdf",
    val paperTitle: String = "Statement",
    val paperLines: List<String> = listOf("", "", ""),          // sender, date, total as printed on the paper; blank draws a placeholder bar
    val slips: List<Pair<String, String>> = listOf("Account" to "", "Period" to "", "Rows" to ""),
    val results: List<String> = emptyList(),                    // finished files, newest first; at most three are drawn
    val resultsTitle: String = "Processed files",
    val resultsFromDrive: Boolean = false,                      // which mark heads the finished list
    val paused: String = "Paused",
) {
    companion object {
        /** The sample wording of the reference demo. Preview only. */
        val Sample = SceneLabels(
            inbox = listOf("Monthly invoice", "Payment receipt", "Account statement"),
            folders = listOf("Invoices", "Receipts", "Statements"),
            attachment = "invoice.pdf", documents = listOf("Receipt", "Statement", "Invoice"), upload = "invoice.pdf",
            paperTitle = "Invoice", paperLines = listOf("Acme Studio", "12 Nov", "₹1,250"),
            slips = listOf("Vendor" to "Acme Studio", "Issued" to "12 Nov", "Total" to "₹1,250"),
            results = listOf("invoice.pdf", "receipt.pdf", "statement.pdf"), resultsFromDrive = true,
        )
    }
}

/**
 * Everything the workflow status component needs.
 * [progress] is a real fraction (items or bytes done over the total); leave it null when the total is unknown.
 */
data class WorkflowStatus(
    val stage: WorkflowStage,
    val state: OpState = OpState.Running,
    val progress: Float? = null,
    val headline: String = stage.title,
    val detail: String = stage.detail,
    val progressLabel: String? = null,           // "Fetched 12 of 40", shown beside the indicator
    val labels: SceneLabels = SceneLabels(),
    val totals: List<Pair<String, String>> = emptyList(),   // completion: "Emails read" to "27"
)
