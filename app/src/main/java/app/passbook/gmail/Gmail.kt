package app.passbook.gmail

import android.util.Base64
import app.passbook.data.Email
import app.passbook.data.PassbookDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate

/** Read-only Gmail access over the REST API. Nothing is sent anywhere except Google. */
object Gmail {
    const val SCOPE = "https://www.googleapis.com/auth/gmail.readonly"
    private const val BASE = "https://gmail.googleapis.com/gmail/v1/users/me"

    /** Senders to look for. Matching is by address fragment, so new domains of the same institution are caught. */
    val senderHints = listOf("bankofbaroda", "bobcard", "hdfcbank", "hdfc.bank", "axisbank", "axis.bank", "icicibank", "icici.bank", "groww") + Institutions.hints

    /** Upper bound on message ids listed in one sync: far above four months of bank mail, there so a paging fault cannot loop forever. */
    private const val LIST_CAP = 5000
    private const val MAX_PDF_BYTES = 12L * 1024 * 1024

    class ApiError(val code: Int, message: String) : Exception(message)

    /** How many days back mail is asked for when the owner has chosen no first day. */
    const val DAYS = 120

    /**
     * [whole]: Gmail listed everything it has for the days asked for, and every message of that list not yet stored was downloaded
     * in this run, so no mail from those days is still to come. False when the list was cut at [LIST_CAP], or held more new mail
     * than one run downloads: the rest comes with later runs.
     */
    data class SyncResult(val found: Int, val added: Int, val whole: Boolean = true)

    private fun getOnce(token: String, path: String): JSONObject {
        val c = URL(BASE + path).openConnection() as HttpURLConnection
        c.setRequestProperty("Authorization", "Bearer $token")
        c.connectTimeout = 20000; c.readTimeout = 30000
        try {
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw ApiError(code, "Gmail answered $code")
            return try { JSONObject(text) } catch (e: org.json.JSONException) { throw ApiError(502, "Gmail sent an unreadable answer") }
        } finally { c.disconnect() }
    }

    /** Gmail limits how fast one user may be read. A "slow down" answer or a dropped connection is retried after a pause. */
    private suspend fun get(token: String, path: String): JSONObject {
        var last: Exception? = null
        for (pause in listOf(0L, 2000L, 8000L, 20000L, 40000L)) {
            if (pause > 0) kotlinx.coroutines.delay(pause)
            try { return getOnce(token, path) }
            catch (e: ApiError) { if (e.code == 429 || e.code == 403 || e.code >= 500) last = e else throw e }   // Gmail reports its per-user rate limit as 403
            catch (e: java.io.IOException) { last = e }
            android.util.Log.w("Passbook", "Gmail request will be retried: ${last.message}")
        }
        throw last!!
    }

    /** One small request that only a working token can make. Throws [ApiError] with the answer's code otherwise. */
    suspend fun check(token: String) { withContext(Dispatchers.IO) { getOnce(token, "/profile") } }

    /** Fetches mail from the hinted senders within [days], skipping what is already stored. */
    suspend fun sync(token: String, dao: PassbookDao, days: Int = 120, max: Int = 400, onProgress: (Int, Int) -> Unit = { _, _ -> }): SyncResult =
        withContext(Dispatchers.IO) {
            val q = URLEncoder.encode("from:(${senderHints.joinToString(" OR ")}) newer_than:${days}d", "UTF-8")
            val ids = mutableListOf<String>()
            var page: String? = null
            do {
                val r = get(token, "/messages?maxResults=100&q=$q" + (page?.let { "&pageToken=" + URLEncoder.encode(it, "UTF-8") } ?: ""))
                r.optJSONArray("messages")?.let { a -> for (i in 0 until a.length()) ids += a.getJSONObject(i).getString("id") }
                page = r.optString("nextPageToken").ifEmpty { null }
            } while (page != null && ids.size < LIST_CAP)   // list the whole window; [max] limits what is downloaded per run, not what is known about

            val known = dao.emailIds().toHashSet()
            val unknown = ids.filter { it !in known }
            val fresh = unknown.take(max)
            var done = 0
            // Two at a time: quick enough to finish in a short background window, gentle on Gmail's limits.
            for (group in fresh.chunked(2)) {
                // A message in a shape this app cannot take apart is skipped; it must not end the sync for every other email.
                val emails = coroutineScope { group.map { id -> async { val m = get(token, "/messages/$id?format=full"); try { toEmail(m).let { e -> if (authentic(m, e)) e else refused(e) } } catch (e: org.json.JSONException) { null } } }.awaitAll() }
                // Gmail's search matches fragments of an address. Only mail whose full sender domain is a known institution's is kept.
                // The id is kept so the message is not downloaded again on every sync; its text is not, so it can never be read as anything.
                dao.insertEmails(emails.filterNotNull().map { if (Institutions.of(it.sender) != null) it else it.copy(subject = "", body = "", kind = "other", amountMinor = null, accountLast4 = null, hasAttachment = false) })
                done += group.size
                onProgress(done, fresh.size)
            }
            SyncResult(ids.size, fresh.size, whole = page == null && unknown.size <= max)
        }

    /** A statement email and its PDF attachments (file name to Gmail attachment id). */
    /** [links]: where a statement sent as a link can be fetched from. [linkHosts]: every host the message links to, for saying why none was usable. */
    class StatementMail(val email: Email, val pdfs: List<Pair<String, String>>, val links: List<String> = emptyList(), val linkHosts: List<String> = emptyList())

    /** Bank and card statement emails with a PDF attached, newest first, skipping messages in [known]. */
    suspend fun statementMails(token: String, known: Set<String>, days: Int = 400, max: Int = 40): List<StatementMail> =
        mailsWithPdf(token, statementQuery(days), known, max)

    /** What Gmail is asked for statements by. Canara calls its statement an "E- Pass Sheet" and never uses the word. */
    fun statementQuery(days: Int): String =
        "from:(${senderHints.filter { it != "groww" }.joinToString(" OR ")}) has:attachment filename:pdf subject:(statement OR \"pass sheet\") newer_than:${days}d"

    /** Groww's monthly statement of what is held (units and shares). Its weekly ledgers, contract notes and margin reports are left alone. */
    suspend fun holdingMails(token: String, known: Set<String>, days: Int = 200, max: Int = 8): List<StatementMail> =
        mailsWithPdf(token, "from:groww has:attachment filename:pdf subject:\"Transaction and Holding Statement\" newer_than:${days}d", known, max)

    /**
     * Statements a bank sends as a link and not as an attachment (HDFC's "SmartStatement"). The message carries no PDF; its
     * button leads to one on the bank's own site. Returned with the links found in it, for [download].
     */
    suspend fun linkedStatementMails(token: String, known: Set<String>, days: Int = 400, max: Int = 14): List<StatementMail> = withContext(Dispatchers.IO) {
        val q = URLEncoder.encode("from:hdfcbanksmartstatement subject:\"Account Statement\" newer_than:${days}d", "UTF-8")
        val ids = mutableListOf<String>()
        get(token, "/messages?maxResults=100&q=$q").optJSONArray("messages")?.let { a -> for (i in 0 until a.length()) ids += a.getJSONObject(i).getString("id") }
        ids.filter { it !in known }.take(max).map { id ->
            val m = get(token, "/messages/$id?format=full")
            val html = StringBuilder()
            fun walk(part: JSONObject) {
                val data = part.optJSONObject("body")?.optString("data").orEmpty()
                if (data.isNotEmpty() && part.optString("mimeType") == "text/html") html.append(String(Base64.decode(data, Base64.URL_SAFE or Base64.NO_WRAP), Charsets.UTF_8))
                part.optJSONArray("parts")?.let { for (i in 0 until it.length()) walk(it.getJSONObject(i)) }
            }
            walk(m.getJSONObject("payload"))
            val e = toEmail(m)
            StatementMail(e, emptyList(), Links.statement(html.toString(), e.sender), Links.hosts(html.toString())).takeIf { authentic(m, e) }
        }.filterNotNull().filter { Institutions.of(it.email.sender) != null }
    }

    /**
     * Fetches a statement PDF from a link. Only https, only the hosts [Links.allowed] passes for [sender], at every step of a
     * redirect; the answer must be a PDF and no larger than an attachment may be. No cookies and no sign-in: if the bank wants
     * either, this fails and says so.
     */
    suspend fun download(url: String, sender: String): ByteArray = withContext(Dispatchers.IO) {
        var at = url
        repeat(6) {
            val u = URL(at)
            if (!Links.allowed(at, sender)) throw java.io.IOException("the link leads to ${u.host}, which is not the bank's own address")
            val c = u.openConnection() as HttpURLConnection
            try {
                c.instanceFollowRedirects = false; c.connectTimeout = 20000; c.readTimeout = 60000
                c.setRequestProperty("Accept", "application/pdf,text/html;q=0.9,*/*;q=0.8")
                // Says plainly what it is. If the bank's site serves statements only to a browser, this fails and the owner is told.
                c.setRequestProperty("User-Agent", "Passbook (personal finance app)")
                val code = c.responseCode
                if (code in 300..399) { at = URL(u, c.getHeaderField("Location") ?: throw java.io.IOException("the bank's site redirected nowhere")).toString(); return@repeat }
                if (code !in 200..299) throw java.io.IOException("the bank's site answered $code at ${Links.shape(at)}")
                if (c.contentLengthLong > MAX_PDF_BYTES) throw java.io.IOException("the file is too large to be a statement")
                val bytes = c.inputStream.use { input -> val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(16384)
                    while (true) { val n = input.read(buf); if (n < 0) break; out.write(buf, 0, n); if (out.size() > MAX_PDF_BYTES) throw java.io.IOException("the file is too large to be a statement") }
                    out.toByteArray() }
                if (bytes.size < 5 || String(bytes, 0, 5, Charsets.ISO_8859_1) != "%PDF-") {
                    // A page that only forwards to the file (a meta refresh, or one link to a PDF) is followed once more.
                    val next = Links.forward(String(bytes, Charsets.UTF_8), at)
                    if (next != null && next != at) { at = next; return@repeat }
                    throw java.io.IOException("the link opened a web page, not a PDF (the bank may want it opened in a browser), at ${Links.shape(at)}")
                }
                return@withContext bytes
            } finally { c.disconnect() }
        }
        throw java.io.IOException("the link redirected too many times")
    }

    /**
     * The monthly consolidated account statement from a depository or registrar ([app.passbook.statements.Cas]). Only mail whose
     * sender's address is the issuer's own, and that passes Gmail's sender check, is taken.
     */
    suspend fun casMails(token: String, known: Set<String>, days: Int = 100, max: Int = 4): List<StatementMail> =
        mailsWithPdf(token, app.passbook.statements.Cas.query(days), known, max) { app.passbook.statements.Cas.institution(it) != null }

    private suspend fun mailsWithPdf(token: String, query: String, known: Set<String>, max: Int, from: (String) -> Boolean = { Institutions.of(it) != null }): List<StatementMail> = withContext(Dispatchers.IO) {
        val q = URLEncoder.encode(query, "UTF-8")
        val ids = mutableListOf<String>()
        var page: String? = null
        do {
            val r = get(token, "/messages?maxResults=100&q=$q" + (page?.let { "&pageToken=" + URLEncoder.encode(it, "UTF-8") } ?: ""))
            r.optJSONArray("messages")?.let { a -> for (i in 0 until a.length()) ids += a.getJSONObject(i).getString("id") }
            page = r.optString("nextPageToken").ifEmpty { null }
        } while (page != null && ids.size < 200)
        ids.filter { it !in known }.take(max).map { id ->
            val m = get(token, "/messages/$id?format=full")
            val pdfs = mutableListOf<Pair<String, String>>()
            fun walk(part: JSONObject) {
                val name = part.optString("filename")
                val att = part.optJSONObject("body")?.optString("attachmentId").orEmpty()
                // A statement PDF is a few hundred kilobytes. Anything far larger is not one, and is held in memory three times over while it is decoded.
                val small = (part.optJSONObject("body")?.optLong("size") ?: 0L) <= MAX_PDF_BYTES
                if (small && att.isNotEmpty() && (name.endsWith(".pdf", ignoreCase = true) || part.optString("mimeType") == "application/pdf")) pdfs += name.ifEmpty { "statement.pdf" } to att
                part.optJSONArray("parts")?.let { for (i in 0 until it.length()) walk(it.getJSONObject(i)) }
            }
            walk(m.getJSONObject("payload"))
            val e = toEmail(m)
            StatementMail(e, pdfs).takeIf { authentic(m, e) }
        }.filterNotNull().filter { from(it.email.sender) }
    }

    suspend fun attachment(token: String, messageId: String, attachmentId: String): ByteArray = withContext(Dispatchers.IO) {
        val data = get(token, "/messages/$messageId/attachments/$attachmentId").getString("data")
        if (data.length > MAX_PDF_BYTES * 4 / 3 + 16) throw java.io.IOException("The attachment is too large to be a statement.")
        Base64.decode(data, Base64.URL_SAFE or Base64.NO_WRAP)
    }

    /** Every value of the header [name] in [m], in the order the message carries them. */
    private fun headers(m: JSONObject, name: String): List<String> {
        val all = m.optJSONObject("payload")?.optJSONArray("headers") ?: return emptyList()
        return (0 until all.length()).map { all.getJSONObject(it) }.filter { it.optString("name").equals(name, ignoreCase = true) }.map { it.optString("value") }
    }

    /** Gmail's own verdict lets [e] be read as from its sender ([Senders.authentic]). A bank's mail that fails it is noted in the activity log. */
    private fun authentic(m: JSONObject, e: Email): Boolean {
        val ok = Senders.authentic(headers(m, "Authentication-Results"), e.sender)
        if (!ok && Institutions.of(e.sender) != null) app.passbook.ErrorLog.note("Mail claiming to be from ${Institutions.of(e.sender)} failed Gmail's sender check and was not read")
        return ok
    }

    /** Kept by id only, so it is not downloaded again, with nothing in it that could be read as a payment. */
    private fun refused(e: Email): Email = e.copy(sender = "unverified", subject = "", body = "", kind = "other", amountMinor = null, accountLast4 = null, hasAttachment = false)

    private fun toEmail(m: JSONObject): Email {
        val payload = m.getJSONObject("payload")
        val headers = payload.optJSONArray("headers")
        fun header(name: String): String {
            if (headers != null) for (i in 0 until headers.length()) {
                val h = headers.getJSONObject(i)
                if (h.getString("name").equals(name, ignoreCase = true)) return h.getString("value")
            }
            return ""
        }
        val from = header("From")
        val address = Senders.address(from)
        val name = Senders.name(from)
        val plain = StringBuilder(); val html = StringBuilder(); var attachment = false
        fun walk(part: JSONObject) {
            val mime = part.optString("mimeType")
            val body = part.optJSONObject("body")
            if (part.optString("filename").isNotEmpty()) attachment = true
            val data = body?.optString("data").orEmpty()
            if (data.isNotEmpty() && part.optString("filename").isEmpty()) {
                val text = String(Base64.decode(data, Base64.URL_SAFE or Base64.NO_WRAP), Charsets.UTF_8)
                if (mime == "text/plain") plain.append(text) else if (mime == "text/html") html.append(text)
            }
            part.optJSONArray("parts")?.let { for (i in 0 until it.length()) walk(it.getJSONObject(i)) }
        }
        walk(payload)
        val body = (if (plain.isNotBlank()) plain.toString() else Extract.htmlToText(html.toString())).trim().take(20000)
        val subject = header("Subject")
        val read = Extract.read(subject, body, attachment)
        return Email(
            id = m.getString("id"), sender = address.lowercase(), senderName = name, subject = subject,
            receivedAt = m.optString("internalDate").toLongOrNull() ?: 0L, body = body, hasAttachment = attachment,
            kind = read.kind, amountMinor = read.amountMinor, accountLast4 = read.last4,
        )
    }
}

/** The links in a message, and which of them may be followed. Pure, so it is tested without a network. */
object Links {
    private val href = Regex("""(?is)<a\b[^>]*?href\s*=\s*["']([^"']+)["'][^>]*>(.*?)</a>""")
    private fun host(url: String): String? = runCatching { java.net.URI(url.trim()).host?.lowercase() }.getOrNull()

    /** True for an https address on a host that belongs to the same institution as [sender]. Anything else is never fetched. */
    fun allowed(url: String, sender: String): Boolean {
        if (!url.trim().startsWith("https://", ignoreCase = true)) return false
        val h = host(url) ?: return false
        val bank = Institutions.of(sender) ?: return false
        return Institutions.of("x@$h") == bank
    }

    /** Links that may be followed and whose own words speak of a statement, in the order they appear; each once. */
    fun statement(html: String, sender: String): List<String> = href.findAll(html)
        .map { unescape(it.groupValues[1]) to it.groupValues[2].replace(Regex("<[^>]+>"), " ") }
        .filter { (url, words) -> allowed(url, sender) && Regex("(?i)statement").containsMatchIn(words) }
        .map { it.first }.distinct().toList()

    /** An address as written in HTML, with its character references turned back into characters. */
    internal fun unescape(s: String): String = s.replace(Regex("&#x([0-9a-fA-F]{1,4});")) { it.groupValues[1].toInt(16).toChar().toString() }
        .replace(Regex("&#([0-9]{1,5});")) { it.groupValues[1].toInt().toChar().toString() }
        .replace("&amp;", "&").replace("&quot;", "\"").replace("&lt;", "<").replace("&gt;", ">").replace(Regex("\\s+"), "").trim()

    /** Where a page that is only a signpost points: a meta refresh, or its single link to a PDF. Null when it says neither. */
    internal fun forward(page: String, from: String): String? {
        val meta = Regex("""(?i)<meta[^>]+http-equiv\s*=\s*["']?refresh["']?[^>]*content\s*=\s*["'][^"']*?url\s*=\s*([^"'>\s]+)""").find(page)?.groupValues?.get(1)
        val pdfs = href.findAll(page).map { unescape(it.groupValues[1]) }.filter { it.substringBefore('?').endsWith(".pdf", true) }.distinct().toList()
        val to = meta?.let(::unescape) ?: pdfs.singleOrNull() ?: return null
        return runCatching { java.net.URL(java.net.URL(from), to).toString() }.getOrNull()
    }

    /** An address with every letter and digit of its path hidden, and only the names of its query fields: enough to diagnose, nothing to leak. */
    fun shape(url: String): String = runCatching { java.net.URI(url).let { u -> (u.host ?: "?") + (u.rawPath ?: "").replace(Regex("[A-Za-z0-9]"), "x").take(40) + (u.rawQuery?.let { q -> "?" + q.split('&').joinToString("&") { it.substringBefore('=') }.take(60) } ?: "") } }.getOrDefault("an unreadable address")

    fun hosts(html: String): List<String> = href.findAll(html).mapNotNull { host(unescape(it.groupValues[1])) }.distinct().toList()
}

/**
 * A first, bank-neutral reading of an email. It decides only whether a message looks like a
 * transaction alert and pulls out the obvious fields. It does not create transactions; the
 * per-bank readers do that once their wording has been checked against real messages.
 */
object Extract {
    data class Reading(val kind: String, val amountMinor: Long?, val last4: String?)

    private val amount = Regex("""(?:Rs\.?|INR|₹)\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)""", RegexOption.IGNORE_CASE)
    private val outWords = Regex("""\b(debited|spent|withdrawn|paid|purchase|payment of|sent)\b""", RegexOption.IGNORE_CASE)
    private val inWords = Regex("""\b(credited|received|deposited|refund(ed)?)\b""", RegexOption.IGNORE_CASE)
    private val account = Regex("""(?:a/c|acct|account|card)[^0-9\n]{0,24}?(?:[xX*]+\s*|ending\s+(?:with\s+|in\s+)?)([0-9]{3,4})\b""", RegexOption.IGNORE_CASE)
    private val notAlert = Regex("""\b(otp|one time password|offer|pre-?approved|cashback up to|webinar|newsletter)\b""", RegexOption.IGNORE_CASE)
    private val statementWords = Regex("""\b(statement|contract note|account summary|cas|pass ?sheet)\b""", RegexOption.IGNORE_CASE)
    /** "E- Pass Sheet For Your Account Number: XXXXXXXX9372": the account a statement's subject names. */
    private val subjectAccount = Regex("""(?i)account (?:number|no\.?)\s*:?\s*[X*]*([0-9]{3,6})\b""")

    fun read(subject: String, body: String, hasAttachment: Boolean): Reading {
        val text = "$subject\n$body"
        if (hasAttachment && statementWords.containsMatchIn(subject)) return Reading("statement", null, subjectAccount.find(subject)?.groupValues?.get(1)?.takeLast(4))
        val a = amount.find(text)?.groupValues?.get(1)?.replace(",", "")?.toBigDecimalOrNull()
        val out = outWords.containsMatchIn(text); val inn = inWords.containsMatchIn(text)
        if (a == null || (!out && !inn) || notAlert.containsMatchIn(subject)) return Reading("other", null, null)
        val minor = a.movePointRight(2).toLong()
        // When both directions appear, the earlier word wins.
        val isOut = out && (!inn || (outWords.find(text)!!.range.first < inWords.find(text)!!.range.first))
        return Reading("candidate", if (isOut) -minor else minor, account.find(text)?.groupValues?.get(1))
    }

    fun htmlToText(html: String): String = html
        .replace(Regex("(?is)<(script|style|head)[^>]*>.*?</\\1>"), " ")
        .replace(Regex("(?i)<br\\s*/?>|</p>|</div>|</tr>|</h[1-6]>"), "\n")
        .replace(Regex("<[^>]+>"), " ")
        .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&#8377;", "₹").replace("&quot;", "\"")
        .replace(Regex("[ \\t\\x0B\\f\\r]+"), " ").replace(Regex("\\n\\s*\\n+"), "\n").trim()
}

/**
 * How far back the stored mail reaches: the earliest day a fetch of mail has completed for. Mail from that day on is in hand; what
 * moved before it was never read. The sync keeps the day (app.passbook.sync.MailFetched) and hands it to [Ingest.rebuild], where a
 * balance has to say which days it knows nothing of. It is not the owner's first day: that day can be moved back before the older
 * mail is fetched, and moved forward long after the mail from before it was read.
 */
object MailReach {
    /** The first day a fetch that asks Gmail for [days] days on [today] covers, today being one of them (app.passbook.sync.SyncStart.daysBack counts the same way). */
    fun firstDay(days: Int, today: LocalDate): LocalDate = today.minusDays(days - 1L)

    /**
     * The day to keep after a fetch. [recorded]: the day kept so far, null when none has been. [whole]: the fetch brought in
     * everything Gmail has for its days, from every account ([Gmail.SyncResult.whole]); one that did not proves nothing about those
     * days, and the day stays as it was. A wider fetch moves the day back. A narrower one never moves it forward: the mail already
     * stored stays stored. [oldestStored]: the day of the oldest stored email, used the one time nothing has been kept yet, for
     * mail an earlier version of the app fetched without keeping the day: it reaches at least as far back as that email.
     */
    fun after(recorded: LocalDate?, whole: Boolean, days: Int, today: LocalDate, oldestStored: LocalDate?): LocalDate? {
        if (!whole) return recorded
        val asked = firstDay(days, today)
        return minOf(asked, recorded ?: oldestStored ?: asked)
    }
}
