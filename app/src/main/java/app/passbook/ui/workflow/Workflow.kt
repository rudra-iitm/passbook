package app.passbook.ui.workflow


/** The four chapters of a sync, as the app does them: Gmail is connected, bank mail is fetched and read, statements are read, the ledger is rebuilt. */
enum class WorkflowGroup(val title: String) { Connections("Gmail"), Inbox("Bank mail"), Files("Statements"), Results("Ledger") }

/**
 * The stages of a sync, in order. Each is one the sync reports ([liveWorkflowStatus] says which event drives which), and there are
 * no others: a sync sends nothing to Drive and reads no files but bank mail and its statements. [title] and [detail] are the
 * wording used when the caller gives none.
 */
enum class WorkflowStage(val group: WorkflowGroup, val title: String, val detail: String) {
    ConnectingGmail(WorkflowGroup.Connections, "Connecting to Gmail", "Asking Google for read-only access to your mail."),
    GmailConnected(WorkflowGroup.Connections, "Gmail connected", "Ready to fetch your bank mail."),
    FetchingMail(WorkflowGroup.Inbox, "Fetching bank mail", "Asking Gmail for new bank and Groww emails."),
    ReadingEmails(WorkflowGroup.Inbox, "Reading emails", "Reading each alert for a payment, a balance or a fund order."),
    FindingStatements(WorkflowGroup.Files, "Finding statements", "Looking through bank and Groww mail for statement PDFs."),
    OpeningStatements(WorkflowGroup.Files, "Opening statements", "Opening statement PDFs on this phone."),
    ReadingStatements(WorkflowGroup.Files, "Reading statements", "Reading the rows of each statement and checking them against its text."),
    UpdatingLedger(WorkflowGroup.Results, "Updating the ledger", "Matching statements to alerts and rebuilding the ledger."),
    Complete(WorkflowGroup.Results, "Everything is ready", "The sync has finished."),
    ;

    val connected: Boolean get() = this == GmailConnected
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
