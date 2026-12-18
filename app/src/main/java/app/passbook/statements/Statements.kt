package app.passbook.statements

import android.content.Context
import app.passbook.ai.Categories
import app.passbook.ai.GeminiCloud
import app.passbook.ai.Secrets
import app.passbook.gmail.Gmail
import app.passbook.gmail.Ingest
import app.passbook.gmail.Institutions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Statements that arrive by email: fetched from Gmail, opened on the phone, read by Gemini, checked, then handed to the ledger.
 * Each step leaves the document in a state the next run can pick up from, so nothing is fetched or read twice.
 */
object Statements {
    private val IST: ZoneId = ZoneId.of("Asia/Kolkata")
    /** A statement of what is held rather than of what moved; it goes to its own reader. */
    const val HOLDINGS = "holdings"
    /** An EPF passbook the owner added: read into a provident fund balance ([readEpf]), never into the ledger. */
    const val EPF = "epf"
    /** The institution an EPF passbook is stored under. */
    const val EPFO = "EPFO"
    /** Raised when the reading or checking rules change, so statements already opened are read again with the new rules. */
    const val READER = 2
    private fun dir(context: Context) = File(context.filesDir, "statements").apply { mkdirs() }
    private fun file(context: Context, id: String) = File(dir(context), id.replace(':', '_') + ".pdf")

    /** What the email says about the PDF's password, so the owner knows what to type. */
    internal fun passwordHint(body: String): String? {
        val flat = body.replace(Regex("\\s+"), " ")
        Regex("(?i)how (do i|to) (access|open|view)").find(flat)?.let { return flat.substring(it.range.first, minOf(flat.length, it.range.first + 520)).trim() }
        val at = Regex("(?i)password").find(flat)?.range?.first ?: return null
        val start = flat.lastIndexOfAny(charArrayOf('.', ':'), at).let { if (it < 0 || at - it > 160) maxOf(0, at - 60) else it + 1 }
        return flat.substring(start, minOf(flat.length, start + 520)).trim()
    }

    /** Where an email says nothing usable about the password, what a bank is known to use. Only rules a bank prints in its own mail. */
    private val knownPasswords = mapOf("Canara Bank" to "Canara Bank's statements open with your Customer ID.")

    /** What the owner is told about a statement's password: the email's own words, else the bank's known rule, else nothing. */
    fun hintFor(sender: String, body: String): String? = passwordHint(body) ?: knownPasswords[Institutions.of(sender)] ?: Cas.passwordHint(Cas.institution(sender))

    /** The kind and account a statement's subject names: Canara's "E- Pass Sheet For Your Account Number: XXXXXXXX9372" is bank account 9372. */
    fun subjectAccount(subject: String): Pair<String, String>? =
        Regex("""(?i)\bpass ?sheet\b.*?account (?:number|no\.?)\s*:?\s*[X*]*([0-9]{3,6})\b""").find(subject)?.let { "bank" to it.groupValues[1].takeLast(4) }

    /** The sender recorded for a statement the owner added from a file. */
    const val ADDED = "added by you"

    /**
     * Written on a statement just before its PDF is opened, and cleared by whatever the opening comes to. Still there at the next
     * run means the app was stopped inside the PDF reader (a crash the code could not catch, or the system ending the sync).
     */
    private const val OPENING = "Being opened on the phone, attempt "
    /** Openings that never finished before the statement is given up on, so one bad file cannot stop every sync after it. */
    private const val MAX_ATTEMPTS = 2
    internal fun opening(n: Int): String = "$OPENING$n."
    internal fun attempts(note: String?): Int = if (note?.startsWith(OPENING) == true) note.removePrefix(OPENING).trimEnd('.').toIntOrNull() ?: 1 else 0

    /** What can be said of a file before it is accepted as a statement. Null when it is fine. */
    internal fun refusal(head: ByteArray, size: Long): String? = when {
        size > 12L * 1024 * 1024 -> "The file is larger than a statement can be (12 MB)."
        head.size < 5 || String(head, 0, 5, Charsets.ISO_8859_1) != "%PDF-" -> "That file is not a PDF."
        else -> null
    }

    /**
     * Takes in a statement PDF the owner picked, for banks that send a link and no attachment. [institution] is the bank's name
     * as its account is listed. The file is copied into the app and then opened and read exactly like an emailed statement.
     * Returns why it was refused, or null when it was taken.
     */
    suspend fun addByHand(context: Context, dao: StatementDao, uri: android.net.Uri, institution: String, name: String,
        /** What the file is when it is not a bank's or card's statement: [HOLDINGS] for a CAS, [EPF] for an EPF passbook. */
        kind: String? = null): String? = withContext(Dispatchers.IO) {
        val bytes = try { context.contentResolver.openInputStream(uri)?.use { input -> val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(16384)
            while (true) { val n = input.read(buf); if (n < 0) break; out.write(buf, 0, n); if (out.size() > 12L * 1024 * 1024) break }
            out.toByteArray() } } catch (e: java.io.IOException) { null } ?: return@withContext "The file could not be opened."
        refusal(bytes.copyOf(minOf(bytes.size, 5)), bytes.size.toLong())?.let { return@withContext it }
        val now = System.currentTimeMillis()
        val id = "added-$now:0"
        file(context, id).writeBytes(bytes)
        dao.upsert(StatementDoc(id, "added-$now", ADDED, name.take(80), name.take(80).ifEmpty { "statement.pdf" }, now, Cas.passwordHint(institution), StatementDoc.LOCKED, institution = institution, accountKind = kind))
        null
    }

    private const val LINK_FAILED = "The statement is a link in the email and could not be fetched:"

    /** Downloads statement PDFs not seen before. Returns how many were added. */
    suspend fun fetch(context: Context, token: String, dao: StatementDao, days: Int? = null,
        /** Try again the linked statements that could not be fetched before. Set for a sync the owner asked for, not for the half-hourly one. */
        retryLinks: Boolean = false, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }): Int {
        val known = dao.emailIds().toSet()
        var added = 0
        // With a chosen first day, statements are looked for no further back than that. A holdings statement is a snapshot, so the
        // newest one is wanted however recent the first day is.
        val mails = (if (days == null) Gmail.statementMails(token, known) else Gmail.statementMails(token, known, days = days)).map { it to false } +
            (if (days == null) Gmail.holdingMails(token, known) else Gmail.holdingMails(token, known, days = maxOf(days, 45))).map { it to true } +
            // The depositories' monthly CAS: every broker's holdings and every fund folio in one statement. A bonus on top of the rest.
            (try { Gmail.casMails(token, known, days = maxOf(days ?: 100, 45)) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { emptyList() }).map { it to true }
        // Statements sent as a link. Each is fetched from the bank's own site; one that cannot be is remembered with the reason,
        // except when the connection dropped, which is worth another try at the next sync.
        val knownLinks = if (!retryLinks) known else known - dao.allDocs().filter { it.status == StatementDoc.FAILED && it.note?.startsWith(LINK_FAILED) == true }.map { it.emailId }.toSet()
        val linked = try { if (days == null) Gmail.linkedStatementMails(token, knownLinks) else Gmail.linkedStatementMails(token, knownLinks, days = days) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { emptyList() }
        for (m in linked) {
            val e = m.email; val id = "${e.id}:0"
            if (m.links.isEmpty()) {
                dao.upsert(StatementDoc(id, e.id, e.sender, e.subject, "", e.receivedAt, null, StatementDoc.FAILED,
                    note = if (m.linkHosts.isEmpty()) "The email has no PDF attached and no link." else "The statement is behind a link to ${m.linkHosts.take(3).joinToString(", ")}, which is not the bank's own address, so it was not followed."))
                continue
            }
            var why: String? = null; var dropped = false
            val bytes = m.links.take(3).firstNotNullOfOrNull { link ->
                try { Gmail.download(link, e.sender) } catch (x: kotlinx.coroutines.CancellationException) { throw x }
                catch (x: java.net.UnknownHostException) { dropped = true; null } catch (x: java.net.SocketTimeoutException) { dropped = true; null }
                catch (x: java.io.IOException) { why = x.message; null }
            }
            if (bytes != null) {
                withContext(Dispatchers.IO) { file(context, id).writeBytes(bytes) }
                dao.upsert(StatementDoc(id, e.id, e.sender, e.subject, "statement.pdf", e.receivedAt, passwordHint(e.body), StatementDoc.LOCKED))
                added++
            } else if (!dropped || why != null) dao.upsert(StatementDoc(id, e.id, e.sender, e.subject, "", e.receivedAt, null, StatementDoc.FAILED, note = "$LINK_FAILED ${why ?: "no answer"}."))
        }
        val total = mails.sumOf { it.first.pdfs.size }
        for ((m, holdings) in mails) {
            val e = m.email
            if (m.pdfs.isEmpty()) {
                // Remembered, so the message is not fetched again on every sync.
                dao.upsert(StatementDoc("${e.id}:0", e.id, e.sender, e.subject, "", e.receivedAt, null, StatementDoc.FAILED, note = "The email has no PDF attached."))
                continue
            }
            m.pdfs.forEachIndexed { i, (name, attachmentId) ->
                val id = "${e.id}:$i"
                withContext(Dispatchers.IO) { file(context, id).writeBytes(Gmail.attachment(token, e.id, attachmentId)) }
                val named = if (holdings) null else subjectAccount(e.subject)
                dao.upsert(StatementDoc(id, e.id, e.sender, e.subject, name, e.receivedAt, hintFor(e.sender, e.body), StatementDoc.LOCKED, accountKind = if (holdings) HOLDINGS else named?.first, last4 = named?.second))
                added++
                onProgress(added, total)
            }
        }
        return added
    }

    /** Opens every PDF still waiting, with no password first and then the saved one. */
    suspend fun unlock(context: Context, dao: StatementDao, secrets: Secrets, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }) = withContext(Dispatchers.IO) {
        val waiting = dao.allDocs().filter { it.status == StatementDoc.LOCKED }
        for ((n, doc) in waiting.withIndex()) {
            onProgress(n, waiting.size)
            val f = file(context, doc.id)
            if (!f.exists()) { dao.upsert(doc.copy(status = StatementDoc.FAILED, note = "The downloaded file is missing.")); continue }
            val tried = attempts(doc.note)
            if (tried >= MAX_ATTEMPTS) { dao.upsert(doc.copy(status = StatementDoc.FAILED, note = "This PDF stopped Passbook each time it was opened, so it is not tried again.")); continue }
            dao.upsert(doc.copy(note = opening(tried + 1)))
            // One sender can use more than one password (a monthly statement and one asked for on demand), so every saved one is tried.
            // A statement added by hand is tried with its own saved passwords and then with those already saved for the same bank's emails.
            val saved = secrets.statementPasswords(doc.sender) + (if (doc.sender != ADDED) emptyList() else
                dao.allDocs().map { it.sender }.distinct().filter { it != ADDED && Institutions.of(it) == doc.institution }.flatMap { secrets.statementPasswords(it) })
            var r = PdfText.extract(context, f, null)
            if (r is PdfText.Result.NeedsPassword && saved.isNotEmpty()) {
                // Banks differ on capitals; the same letters are tried in the three usual shapes.
                for (p in saved.flatMap { listOf(it, it.uppercase(), it.lowercase()) }.distinct()) { r = PdfText.extract(context, f, p); if (r !is PdfText.Result.NeedsPassword) break }
                if (r is PdfText.Result.NeedsPassword) { dao.upsert(doc.copy(status = StatementDoc.WRONG, note = "The saved password did not open this file.")); continue }
            }
            when (r) {
                is PdfText.Result.NeedsPassword -> dao.upsert(doc.copy(note = null))   // stays locked until a password is saved
                is PdfText.Result.Failed -> dao.upsert(doc.copy(status = StatementDoc.FAILED, note = "Could not open the PDF: ${r.why}"))
                is PdfText.Result.Pages -> dao.upsert(doc.copy(status = StatementDoc.TEXT, pages = r.pages.size, text = r.pages.joinToString("\u000C"), note = null))
            }
        }
    }

    /** A new password for [sender]: every file from that sender that is still shut is tried again on the next run. */
    suspend fun passwordSaved(dao: StatementDao, sender: String) {
        dao.allDocs().filter { it.sender == sender && it.status == StatementDoc.WRONG }.forEach { dao.upsert(it.copy(status = StatementDoc.LOCKED, note = null)) }
    }

    /** Told to the reader with every statement: what the stand-ins [StatementRedact] left in place of numbers are, and to copy them. */
    private const val STAND_INS = "Account, card, PAN, phone and long reference numbers were replaced before this text was sent, by stand-ins such as [N3-6789] or [PAN1]. The digits after the dash are the number's own last four. Wherever such a number belongs in your answer (a reference, a narration), copy its stand-in exactly as written, brackets included."

    private fun prompt(part: String, n: Int, of: Int) = """
You read part $n of $of of a bank account or credit card statement from India (text taken from a PDF, columns may run together) and return what it says as one JSON object.
The object has: institution (the bank's name), account_kind (bank | card), last4 (the last four digits of the account or card number), period_from and period_to (YYYY-MM-DD), opening_balance (for a card: the previous balance or previous amount due), closing_balance (for a card: the total amount due), rows.
rows is an array with one object per transaction line, in the order printed: date (YYYY-MM-DD), description (the line's narration exactly as written, joined onto one line), amount (digits and decimals as printed, no commas), direction (out = debit, withdrawal, purchase, fee or interest charged; in = credit, deposit, payment received, refund), balance (the running balance printed on that line, or empty), reference (a cheque, UPI or transaction reference printed on the line, or empty), payee (a clean display name for the other party taken from the narration, or empty), mode (UPI | CARD | NEFT | IMPS | MANDATE | ATM | OTHER), category.
Only real transaction lines are rows. Opening and closing balance lines, totals, summaries, reward points, limits and notices are not rows.
A number followed by [withdrawal], [deposit] or [balance] was printed in that column: [withdrawal] is out, [deposit] is in, [balance] is the running balance. Do not include the tag in any field.
Copy every number exactly as printed. Never calculate, round or guess. Leave a field empty if this part does not print it.
$STAND_INS
For an out row choose category from: ${Categories.outgoing.joinToString(", ")}. For an in row choose from: ${Categories.incoming.joinToString(", ")}. Leave it empty if unsure. Money sent to a person is "Family and friends".

STATEMENT TEXT:
$part
""".trim()

    private fun JSONObject.s(k: String): String = if (isNull(k)) "" else optString(k, "")
    internal fun parse(answer: String): ParsedPart? = runCatching {
        val o = JSONObject(answer)
        val a = o.optJSONArray("rows")
        val rows = buildList { if (a != null) for (i in 0 until a.length()) a.optJSONObject(i)?.let { r ->
            add(ParsedRow(r.s("date"), r.s("description"), r.s("amount"), r.s("direction"), r.s("balance"), r.s("reference"), r.s("payee"), r.s("mode"), r.s("category")))
        } }
        ParsedPart(o.s("institution"), o.s("account_kind"), o.s("last4"), o.s("period_from"), o.s("period_to"), o.s("opening_balance"), o.s("closing_balance"), rows)
    }.getOrNull()

    private class CloudDown(val why: String) : Exception(why)

    /** Gemini cloud as it is: one question, one answer. */
    internal val realCloud: suspend (key: String, model: String, prompt: String) -> String = { key, model, prompt -> GeminiCloud.ask(key, model, prompt) }
    /** What [ask] sends through. Always [realCloud] in the app; a test puts a stand-in here so that nothing is sent anywhere. */
    @Volatile internal var cloud: suspend (key: String, model: String, prompt: String) -> String = realCloud

    /**
     * The one place statement text leaves the phone. It takes only text that has been through [StatementRedact] (nothing else has
     * this type), sends that, and gives back the answer with the numbers put back in on the phone.
     */
    private suspend fun ask(key: String, models: MutableList<String>, prompt: StatementRedact.Sendable, onWait: (String) -> Unit): String {
        var last = ""
        while (models.isNotEmpty()) {
            val model = models.first()
            for (pause in listOf(0L, 5_000L, 15_000L, 35_000L)) {
                if (pause > 0) { onWait("Gemini cloud is busy; trying again in ${pause / 1000}s"); delay(pause) }
                try { return prompt.restore(cloud(key, model, prompt.text)) }
                catch (e: GeminiCloud.Failed) {
                    last = "$model: ${e.code} ${e.message}"
                    when {
                        e.badKey -> throw CloudDown("Gemini cloud rejected the key (${e.code}: ${e.message}).")
                        e.code == 400 || e.code == 404 -> break   // this model cannot take it: the next one may
                        e.code in setOf(429, 500, 502, 503, 504) -> continue
                        else -> throw CloudDown("Gemini cloud failed (${e.code}: ${e.message}).")
                    }
                } catch (e: java.io.IOException) { last = "no connection"; continue }
            }
            models.removeAt(0)
        }
        throw CloudDown("Gemini cloud stayed unavailable ($last).")
    }

    /**
     * Reads up to [max] opened statements with Gemini. Returns how many were read and, if the cloud gave up, why.
     * A statement the cloud could not get to stays as it is and is tried again on the next run.
     */
    /**
     * Why opened statements are not being read, in words for the place statements are listed; null when they will be read at the next sync.
     * Statements are read only by Gemini cloud, so without a key, or with sending them switched off, they wait.
     */
    fun notReadWhy(hasKey: Boolean, sendStatements: Boolean): String? = when {
        !hasKey -> "Not read: statements are read by Gemini cloud, and no Gemini key is saved."
        !sendStatements -> "Not read: \"Send statements to Gemini cloud\" is off in the email reader's settings."
        else -> null
    }

    /** The same, for the statements [waiting] to be read: none is held back when every one of them is read on the phone. */
    fun notReadWhy(hasKey: Boolean, sendStatements: Boolean, waiting: List<StatementDoc>): String? =
        if (waiting.all(::readsOnPhone)) null else notReadWhy(hasKey, sendStatements)

    /** The start of the note on a statement read on the phone by [CanaraPassSheet]: what the owner is told, and how it is known later. */
    const val ON_PHONE = "Read on this phone; nothing was sent to Gemini."

    private fun canara(doc: StatementDoc) = Institutions.of(doc.sender) == "Canara Bank" || (doc.sender == ADDED && doc.institution == "Canara Bank")

    /** Banks whose statements are read on the phone by Passbook's own rules. Every other bank's statements need Gemini cloud. */
    val onPhoneBanks: List<String> = listOf("Canara Bank")

    /** A statement Passbook reads on the phone by its own rules: a Canara Bank pass sheet, from Canara's own address or added as Canara's. */
    fun readsOnPhone(doc: StatementDoc): Boolean = doc.accountKind != HOLDINGS && doc.text != null && canara(doc) && CanaraPassSheet.parse(doc.text) != null

    /** A statement that was read on the phone, not by Gemini. */
    fun readByRules(doc: StatementDoc): Boolean = doc.note?.startsWith(ON_PHONE) == true

    /**
     * Reads, on the phone, every opened statement the rules can read ([readsOnPhone]), whatever the Gemini settings are; one that
     * Gemini read before is read again, once, since the rules copy every figure exactly. Returns how many were read.
     */
    internal suspend fun readOnPhone(dao: StatementDao): Int {
        var n = 0
        for (doc in dao.allDocs()) {
            // One the rules read before and could not make add up is read again at every sync: the text is still here, reading it
            // costs nothing, and a rule corrected since then gets its chance.
            if (doc.status != StatementDoc.TEXT && !(doc.status in setOf(StatementDoc.READ, StatementDoc.FAILED) && (!readByRules(doc) || doc.balanced != true))) continue
            if (!readsOnPhone(doc)) continue
            val p = CanaraPassSheet.parse(doc.text!!) ?: continue
            // A row whose direction nothing printed proves is not given one: it is left out, and the note says so.
            val rows = p.rows.mapNotNull { r ->
                StatementRow(docId = doc.id, idx = r.number - 1, day = r.day.toString(), amountMinor = r.amountMinor ?: return@mapNotNull null, description = r.description,
                    payee = r.payee?.let(app.passbook.gmail.Readers::tidy), category = r.category, mode = r.mode, reference = r.reference, balanceMinor = r.balanceMinor, chained = r.chained)
            }
            val left = p.rows.size - rows.size
            val note = listOfNotNull(ON_PHONE, p.why?.let { "It does not add up: $it" },
                if (left > 0) "$left ${if (left == 1) "row was" else "rows were"} left out because nothing printed shows which way the money went." else null).joinToString(" ")
            dao.saveReading(doc.copy(status = StatementDoc.READ, institution = "Canara Bank", accountKind = "bank", last4 = p.last4,
                periodFrom = p.from.toString(), periodTo = p.to.toString(), openingMinor = p.openingMinor, closingMinor = p.closingMinor,
                rows = rows.size, dropped = left, balanced = p.balanced, note = note), rows)
            n++
        }
        return n
    }

    /**
     * [sendToCloud] is the owner's "Send statements to Gemini cloud" setting. Off, nothing here sends anything: the statements stay
     * opened and waiting, and the answer says why. Statements the phone reads by its own rules ([readOnPhone]) are read first, always.
     */
    suspend fun read(dao: StatementDao, key: String?, model: String, sendToCloud: Boolean, max: Int = 6, onPart: (fraction: Float, name: String) -> Unit = { _, _ -> }, onProgress: (String) -> Unit = {}): Pair<Int, String?> {
        val local = readOnPhone(dao)
        val (cloud, why) = readByCloud(dao, key, model, sendToCloud, max, onPart, onProgress)
        return local + cloud to why
    }

    private suspend fun readByCloud(dao: StatementDao, key: String?, model: String, sendToCloud: Boolean, max: Int, onPart: (fraction: Float, name: String) -> Unit, onProgress: (String) -> Unit): Pair<Int, String?> {
        val todo = dao.allDocs().filter { it.status == StatementDoc.TEXT && it.text != null && it.accountKind != HOLDINGS }.sortedByDescending { it.receivedAt }.take(max)
        if (todo.isEmpty()) return 0 to null
        notReadWhy(!key.isNullOrBlank(), sendToCloud)?.let { return 0 to it }
        if (key.isNullOrBlank()) return 0 to null
        val models = (listOf(model) + GeminiCloud.FALLBACK_MODELS).distinct().toMutableList()
        var done = 0
        for (doc in todo) {
            val parts = StatementCheck.parts(doc.text!!.split('\u000C'))
            val received = Instant.ofEpochMilli(doc.receivedAt).atZone(IST).toLocalDate()
            val checked = ArrayList<CheckedRow>(); var dropped = 0; var unreadable = 0
            var head = ParsedPart(); var closing = ""
            val reasons = HashMap<String, Int>()
            try {
                parts.forEachIndexed { i, part ->
                    onProgress("Reading statement ${done + 1} of ${todo.size} · part ${i + 1} of ${parts.size}")
                    onPart((done + i.toFloat() / parts.size) / todo.size, (Institutions.of(doc.sender) ?: "Statement") + if (doc.subject.contains("card", ignoreCase = true)) " card" else "")
                    // Sent without its account, card, PAN and phone numbers; the rows that come back are checked against the part as printed.
                    val p = parse(ask(key, models, StatementRedact.redact(part).wrap { prompt(it, i + 1, parts.size) }) { onProgress(it) })
                    if (p == null) { unreadable++; return@forEachIndexed }
                    // Header fields are taken from the first part that prints them; the closing balance from the last.
                    head = head.copy(
                        institution = head.institution.ifEmpty { p.institution }, accountKind = head.accountKind.ifEmpty { p.accountKind }, last4 = head.last4.ifEmpty { p.last4 },
                        periodFrom = head.periodFrom.ifEmpty { p.periodFrom }, periodTo = head.periodTo.ifEmpty { p.periodTo }, opening = head.opening.ifEmpty { p.opening },
                    )
                    if (p.closing.isNotEmpty()) closing = p.closing
                    for (r in p.rows) StatementCheck.check(r, part, received.minusDays(500), received.plusDays(1)) { reasons.merge(it, 1, Int::plus) }?.let { checked += it } ?: dropped++
                }
            } catch (e: CloudDown) {
                return done to e.why
            }
            val whole = doc.text
            val card = head.accountKind.equals("card", ignoreCase = true) || (head.accountKind.isEmpty() && doc.subject.contains("card", ignoreCase = true))
            // What the statement prints, else the account its email's subject named.
            val last4 = head.last4.filter(Char::isDigit).takeLast(4).takeIf { it.length >= 2 && whole.contains(it) } ?: doc.last4
            fun printed(s: String) = StatementCheck.money(s)?.takeIf { v -> whole.replace(",", "").contains(java.math.BigDecimal(kotlin.math.abs(v)).movePointLeft(2).setScale(2).toPlainString()) }
            var a = StatementCheck.assemble(card, checked, printed(head.opening), printed(closing))
            // A wrong total is a common misreading (a statement prints many). If the rows lead from one printed total
            // to another figure that is itself printed on the statement, that figure is the total that was meant.
            // Not where the statement prints a running balance: there every intermediate balance is printed, and any partial sum would "match".
            if (a.balanced != true && a.rows.isNotEmpty() && a.rows.none { it.row.balanceMinor != null }) {
                val sum = a.rows.sumOf { it.amountMinor }
                fun onPaper(v: Long) = v != 0L && whole.replace(",", "").let { t -> Regex("(?<![0-9.])" + Regex.escape(java.math.BigDecimal(kotlin.math.abs(v)).movePointLeft(2).setScale(2).toPlainString()) + "(?![0-9])").containsMatchIn(t) }
                val open = a.openingMinor; val close = a.closingMinor
                if (open != null && onPaper(open + sum)) a = a.copy(closingMinor = open + sum, balanced = true)
                else if (close != null && onPaper(close - sum)) a = a.copy(openingMinor = close - sum, balanced = true)
            }
            // A part the reader gave no usable answer for may have held rows. However well the rest adds up, the statement is not proof.
            if (unreadable > 0 && a.balanced == true) a = a.copy(balanced = false)
            if (reasons.isNotEmpty()) android.util.Log.i("Passbook", "Statement rows left out: $reasons")
            fun day(s: String) = runCatching { LocalDate.parse(s.trim()) }.getOrNull()?.toString()
            val rows = a.rows.mapIndexed { i, s ->
                StatementRow(docId = doc.id, idx = i, day = s.row.day.toString(), amountMinor = s.amountMinor, description = s.row.description, payee = s.row.payee,
                    category = s.row.category?.takeIf { it in Categories.all }, mode = s.row.mode, reference = s.row.reference, balanceMinor = s.row.balanceMinor, chained = s.chained)
            }
            val notes = buildList {
                if (unreadable > 0) add("$unreadable of ${parts.size} parts gave no usable answer.")
                // Example rows in the small print are dropped too; that is only worth saying when the totals do not agree.
                if (dropped > 0 && a.balanced != true) add("$dropped rows were left out because their amount or date is not printed in the statement.")
                if (a.balanced == false) add("Opening balance plus the rows does not equal the closing balance, so a row is missing or misread.")
            }
            dao.saveReading(doc.copy(
                status = if (rows.isEmpty() && unreadable == parts.size) StatementDoc.FAILED else StatementDoc.READ,
                // A statement the owner added says which bank it is for when it is added; that is not left to a reading of its text.
                institution = Institutions.of(doc.sender) ?: doc.institution?.takeIf { doc.sender == ADDED } ?: head.institution.trim().ifEmpty { null }, accountKind = if (card) "card" else "bank", last4 = last4,
                periodFrom = day(head.periodFrom) ?: rows.minOfOrNull { it.day }, periodTo = day(head.periodTo) ?: rows.maxOfOrNull { it.day },
                openingMinor = a.openingMinor, closingMinor = a.closingMinor, rows = rows.size, dropped = dropped, balanced = a.balanced, note = notes.joinToString(" ").ifEmpty { null },
            ), rows)
            done++
        }
        return done to null
    }

    /** Who a holdings statement is from: a depository's or registrar's CAS, what the owner said when adding it, else the broker that sent it. */
    internal fun holdingsFrom(doc: StatementDoc): String = Cas.institution(doc.sender) ?: doc.institution?.takeIf { doc.sender == ADDED } ?: Institutions.of(doc.sender) ?: "Groww"

    /**
     * Reads opened holdings statements: what is held, how much, and the statement's value for each line. A broker's own statement
     * and a consolidated account statement (CAS) are read alike. A CAS runs to many pages, so it is read a part at a time, and it
     * lists a share once for each demat account it is in: those lines are added together ([HoldingsCheck.merge]).
     */
    suspend fun readHoldings(dao: StatementDao, key: String?, model: String, sendToCloud: Boolean, onProgress: (String) -> Unit = {}): String? {
        val todo = dao.allDocs().filter { it.status == StatementDoc.TEXT && it.text != null && it.accountKind == HOLDINGS }.sortedByDescending { it.receivedAt }.take(3)
        if (todo.isEmpty() || key.isNullOrBlank()) return null
        if (!sendToCloud) return notReadWhy(hasKey = true, sendStatements = false)
        val models = (listOf(model) + GeminiCloud.FALLBACK_MODELS).distinct().toMutableList()
        for (doc in todo) {
            val text = doc.text!!.replace('\u000C', '\n')
            val parts = StatementCheck.parts(doc.text.split('\u000C'), limit = 24000)
            val parsed = ArrayList<ParsedHolding>(); var asOn: LocalDate? = null; var total = ""
            try {
                parts.forEachIndexed { i, part ->
                    onProgress(if (parts.size == 1) "Reading holdings statement" else "Reading holdings statement · part ${i + 1} of ${parts.size}")
                    val answer = ask(key, models, StatementRedact.redact(part).wrap { safe -> """
You read part ${i + 1} of ${parts.size} of a statement of holdings from India (text taken from a PDF): a broker's demat holdings statement, or a consolidated account statement (CAS) from NSDL, CDSL, CAMS or KFintech. Return what is held as one JSON object.
The object has: as_on (the date the holdings are stated for, YYYY-MM-DD), total_value (the printed grand total of everything held, if this part prints it), holdings.
holdings is an array with one object per line of a holdings table, in every demat account and every mutual fund folio: isin (12 characters; if it wraps onto the next line, join the pieces), name (as printed), quantity (the current balance: shares, or units of a fund), rate (the price or NAV), value.
Copy every number exactly as printed. Never calculate, round or guess. Do not include lines from a transaction section, and do not include totals as holdings.
$STAND_INS

STATEMENT TEXT:
$safe
""".trim() }) { onProgress(it) }
                    val o = runCatching { JSONObject(answer) }.getOrNull()
                    val a = o?.optJSONArray("holdings")
                    if (a != null) for (j in 0 until a.length()) a.optJSONObject(j)?.let { parsed += ParsedHolding(it.s("isin"), it.s("name"), it.s("quantity"), it.s("rate"), it.s("value")) }
                    if (asOn == null) asOn = o?.s("as_on")?.let { runCatching { LocalDate.parse(it.trim()) }.getOrNull() }
                    o?.s("total_value")?.takeIf { it.isNotBlank() }?.let { total = it }
                }
            } catch (e: CloudDown) { return e.why }
            val checked = parsed.mapNotNull { HoldingsCheck.check(it, text) }
            val kept = HoldingsCheck.merge(checked)
            val addsUp = HoldingsCheck.addsUp(kept, total, text)
            val left = parsed.size - checked.size
            val notes = buildList {
                if (left > 0) add("$left lines were left out because their numbers are not printed in the statement or do not multiply out.")
                if (addsUp == false) add("The lines do not add up to the statement's total.")
                if (asOn == null) add("The statement's date could not be confirmed.")
            }
            dao.saveHoldings(doc.copy(
                status = if (kept.isEmpty()) StatementDoc.FAILED else StatementDoc.READ, institution = holdingsFrom(doc), periodTo = asOn?.toString(),
                closingMinor = kept.sumOf { it.valueMinor }, rows = kept.size, dropped = left, balanced = addsUp, note = notes.joinToString(" ").ifEmpty { if (kept.isEmpty()) "No holdings could be read." else null },
            ), kept.mapIndexed { i, h -> Holding(doc.id, i, h.isin, h.name, h.quantity.toPlainString(), h.rate.toPlainString(), h.valueMinor) })
        }
        return null
    }

    /**
     * Reads EPF passbooks the owner added: the member's balance, as the passbook's last line states it. Every figure the reader
     * returns must be printed in the passbook ([EpfCheck]); one that is not leaves the passbook marked as not read, never a guess.
     */
    suspend fun readEpf(dao: StatementDao, key: String?, model: String, sendToCloud: Boolean, onProgress: (String) -> Unit = {}): String? {
        val todo = dao.allDocs().filter { it.status == StatementDoc.TEXT && it.text != null && it.accountKind == EPF }.sortedByDescending { it.receivedAt }.take(4)
        if (todo.isEmpty() || key.isNullOrBlank()) return null
        if (!sendToCloud) return notReadWhy(hasKey = true, sendStatements = false)
        val models = (listOf(model) + GeminiCloud.FALLBACK_MODELS).distinct().toMutableList()
        for (doc in todo) {
            val text = doc.text!!.replace('\u000C', '\n')
            // A passbook grows by a line a month. Who it is for is at its head and its balance at its foot, so a long one goes without its middle.
            val shown = if (text.length <= 30000) text else text.take(4000) + "\n…\n" + text.takeLast(26000)
            onProgress("Reading EPF passbook")
            val answer = try {
                ask(key, models, StatementRedact.redact(shown).wrap { safe -> """
You read an EPFO member passbook from India (text taken from a PDF; some of it may be in Hindi) and return what its last line says as one JSON object.
The object has: member_id, establishment (the employer's name), as_on (the date of the latest closing balance, or of the latest contribution if no closing balance is printed, YYYY-MM-DD), employee_balance, employer_balance, pension_balance (the three running totals on that latest line: employee share, employer share, pension contribution), total (employee and employer share together, only if the passbook prints that figure).
Copy every number exactly as printed. Never calculate, add up, round or guess. Leave a field empty if the passbook does not print it.
$STAND_INS

PASSBOOK TEXT:
$safe
""".trim() }) { onProgress(it) }
            } catch (e: CloudDown) { return e.why }
            val o = runCatching { JSONObject(answer) }.getOrNull()
            val read = o?.let { EpfCheck.check(ParsedEpf(it.s("member_id"), it.s("establishment"), it.s("as_on"), it.s("employee_balance"), it.s("employer_balance"), it.s("pension_balance"), it.s("total")), text, doc.id) }
            if (read == null) dao.upsert(doc.copy(status = StatementDoc.FAILED, institution = EPFO, note = "The balance could not be read: a figure the reader gave is not printed in the passbook."))
            else dao.saveEpf(doc.copy(status = StatementDoc.READ, institution = EPFO, periodTo = read.asOn, closingMinor = read.balanceMinor, rows = 1,
                note = if (read.asOn == null) "The passbook's date could not be confirmed." else null), read)
        }
        return null
    }

    /**
     * The latest price for each held ISIN: AMFI's NAV for a mutual fund, BSE's last closing price for a share ([app.passbook.prices.DailyPrices],
     * which the daily price job also runs). What neither lists keeps the statement's own rate. Returns how many holdings have a price.
     * Never throws except for cancellation.
     */
    suspend fun priceHoldings(dao: StatementDao, context: Context): Int = app.passbook.prices.DailyPrices.refresh(context, dao).let { it.funds + it.shares }

    /**
     * Holdings AMFI does not list (shares, mostly) keep the statement's abbreviation. Gemini is asked to write those names out in full;
     * an answer is used only if it plausibly expands the printed name. Returns how many were named.
     */
    suspend fun nameHoldings(context: Context, dao: StatementDao, key: String?, model: String, sendToCloud: Boolean): Int {
        if (key.isNullOrBlank() || !sendToCloud) return 0   // what is held is statement data too
        val missing = dao.latestHoldingsNow().filter { it.isin !in HoldingNames.names.value }
        if (missing.isEmpty()) return 0
        val models = (listOf(model) + GeminiCloud.FALLBACK_MODELS).distinct().toMutableList()
        val answer = try {
            ask(key, models, StatementRedact.redact(missing.joinToString("\n") { "${it.isin}: ${it.name}" }).wrap { list -> """
These are securities from an Indian demat holdings statement, printed as cramped abbreviations. For each, write the security's full proper name.
Return one JSON object: {"names": [{"isin": "...", "name": "..."}]}. Only expand the abbreviation; if you are not sure what it stands for, return an empty name. Do not add share class suffixes such as "-EQ".

$list
""".trim() }) { }
        } catch (e: CloudDown) { return 0 }
        val a = runCatching { JSONObject(answer).optJSONArray("names") }.getOrNull() ?: return 0
        val byIsin = missing.associateBy { it.isin }
        val good = HashMap<String, String>()
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val h = byIsin[o.s("isin").trim()] ?: continue
            val name = o.s("name").trim()
            if (HoldingNames.plausible(h.name, name)) good[h.isin] = name
        }
        HoldingNames.put(context, good)
        return good.size
    }

    private val monthYear = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH)

    /** Read statements in the shape the ledger builder takes. */
    suspend fun forLedger(dao: StatementDao): List<Ingest.Statement> {
        val rows = dao.allRows().groupBy { it.docId }
        return dao.allDocs().filter { it.status == StatementDoc.READ && it.institution != null && it.accountKind != HOLDINGS }.mapNotNull { d ->
            val mine = rows[d.id].orEmpty()
            if (mine.isEmpty()) return@mapNotNull null
            val to = d.periodTo?.let(LocalDate::parse)
            val rules = readByRules(d)
            Ingest.Statement(
                docId = d.id, institution = d.institution!!, kind = d.accountKind ?: "bank", last4 = d.last4.orEmpty(),
                from = d.periodFrom?.let(LocalDate::parse), to = to, closingMinor = d.closingMinor, balanced = d.balanced,
                origin = d.filename.ifEmpty { d.subject }, receivedAt = d.receivedAt, label = (to?.format(monthYear) ?: "Emailed") + " statement",
                rows = mine.map { val day = LocalDate.parse(it.day)
                    // A pass sheet prints the moment of each payment in its narration; the day it was made can be before the day it was posted.
                    Ingest.StatementLine(day, it.amountMinor, it.description, it.payee, it.category, it.mode, it.reference, it.balanceMinor, it.idx + 1,
                        txnDay = if (rules) CanaraPassSheet.txnDay(it.description, day) else null) },
                readBy = if (rules) "rules" else "cloud",
            )
        }
    }
}
