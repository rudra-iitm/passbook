package app.passbook.ui.workflow


/** The four chapters of a run. */
enum class WorkflowGroup(val title: String) { Connections("Connections"), Inbox("Inbox"), Files("Files"), Results("Results") }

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

    val connected: Boolean get() = this == GmailConnected || this == DriveConnected
}

/**
 * How the operation behind the stage stands.
 * [Running] is the only state that animates progress. [Done] is used only once the operation itself has confirmed success.
 */
enum class OpState { Running, Done, Empty, Failed }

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
    val totals: List<Pair<String, String>> = emptyList(),   // completion: "Emails read" to "27"
)
