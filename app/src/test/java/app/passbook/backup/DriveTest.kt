package app.passbook.backup

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URLDecoder
import java.time.Instant
import java.time.ZoneId

/** The Drive client, run over real HTTP against a small stand-in for Google Drive on this machine. */
class DriveTest {
    @get:Rule val tmp = TemporaryFolder()
    /** One request as the stand-in sees it, and what it answers. Just enough HTTP for HttpURLConnection. */
    private class Req(val method: String, val path: String, val query: Map<String, String>, val headers: Map<String, String>, val body: ByteArray)
    private class Res(val code: Int, val body: ByteArray = ByteArray(0), val headers: Map<String, String> = emptyMap()) {
        constructor(code: Int, text: String, headers: Map<String, String> = emptyMap()) : this(code, text.toByteArray(), headers)
    }

    private lateinit var socket: ServerSocket
    private lateinit var base: String
    @Volatile private var running = true

    private class Stored(val id: String, val name: String, val parent: String, var bytes: ByteArray, val createdAt: Instant)
    private val folders = LinkedHashMap<String, String>()      // id -> name
    private val files = LinkedHashMap<String, Stored>()
    private val pending = HashMap<String, JSONObject>()       // upload session -> metadata
    private var clock = Instant.parse("2026-11-01T06:00:00Z")
    private var refuse: Pair<Int, String>? = null             // answer everything with this status and reason
    private val seenAuth = ArrayList<String?>()

    private fun describe(f: Stored) = JSONObject().put("id", f.id).put("name", f.name).put("size", f.bytes.size.toString()).put("createdTime", f.createdAt.toString())

    private fun answer(x: Req): Res {
        seenAuth += x.headers["authorization"]
        refuse?.let { (code, reason) ->
            return Res(code, JSONObject().put("error", JSONObject().put("code", code).put("message", "Refused for the test").put("errors", JSONArray().put(JSONObject().put("reason", reason)))).toString())
        }
        val path = x.path
        return when {
            x.method == "GET" && path == "/drive/v3/files" -> {
                val q = x.query["q"].orEmpty()
                val out = JSONArray()
                if (q.contains("mimeType")) folders.filter { (_, name) -> q.contains("name = '$name'") }.forEach { (id, name) -> out.put(JSONObject().put("id", id).put("name", name)) }
                else files.values.filter { q.contains("'${it.parent}' in parents") }.forEach { out.put(describe(it)) }
                Res(200, JSONObject().put("files", out).toString())
            }
            x.method == "POST" && path == "/drive/v3/files" -> {
                val id = "folder${folders.size + 1}"; folders[id] = JSONObject(String(x.body)).getString("name")
                Res(200, JSONObject().put("id", id).toString())
            }
            x.method == "POST" && path == "/upload/drive/v3/files" -> {
                val session = "s${pending.size + 1}"; pending[session] = JSONObject(String(x.body))
                Res(200, "", mapOf("Location" to "$base/session/$session"))
            }
            x.method == "PUT" && path.startsWith("/session/") -> {
                val meta = pending.getValue(path.removePrefix("/session/"))
                clock = clock.plusSeconds(86_400)
                val f = Stored("file${files.size + 1}", meta.getString("name"), meta.getJSONArray("parents").getString(0), x.body, clock)
                files[f.id] = f
                Res(200, describe(f).toString())
            }
            x.method == "GET" && path.startsWith("/drive/v3/files/") -> files[path.substringAfterLast("/")]?.let { Res(200, it.bytes) } ?: Res(404, "{}")
            x.method == "DELETE" && path.startsWith("/drive/v3/files/") -> { files.remove(path.substringAfterLast("/")); Res(204) }
            else -> Res(400, "{}")
        }
    }

    private fun readLine(input: java.io.InputStream): String {
        val line = ByteArrayOutputStream()
        while (true) { val b = input.read(); if (b < 0 || b == '\n'.code) break; if (b != '\r'.code) line.write(b) }
        return line.toString("ISO-8859-1")
    }

    @Before fun start() {
        socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        base = "http://127.0.0.1:${socket.localPort}"
        Thread {
            while (running) {
                val client = try { socket.accept() } catch (e: java.io.IOException) { break }
                client.use { c ->
                    val input = c.getInputStream().buffered()
                    val (method, target) = readLine(input).split(" ").let { it[0] to it[1] }
                    val headers = HashMap<String, String>()
                    while (true) { val h = readLine(input); if (h.isEmpty()) break; headers[h.substringBefore(":").trim().lowercase()] = h.substringAfter(":").trim() }
                    val body = ByteArray(headers["content-length"]?.toIntOrNull() ?: 0).also { var n = 0; while (n < it.size) { val r = input.read(it, n, it.size - n); if (r < 0) break; n += r } }
                    val query = target.substringAfter("?", "").split("&").filter { it.contains("=") }.associate { it.substringBefore("=") to URLDecoder.decode(it.substringAfter("="), "UTF-8") }
                    val res = answer(Req(method, target.substringBefore("?"), query, headers, body))
                    val out = c.getOutputStream()
                    val head = StringBuilder("HTTP/1.1 ${res.code} X\r\nConnection: close\r\n")
                    res.headers.forEach { (k, v) -> head.append("$k: $v\r\n") }
                    if (res.code != 204) head.append("Content-Length: ${res.body.size}\r\n")
                    out.write(head.append("\r\n").toString().toByteArray(Charsets.ISO_8859_1))
                    if (res.code != 204) out.write(res.body)
                    out.flush()
                }
            }
        }.apply { isDaemon = true }.start()
    }
    @After fun stop() { running = false; socket.close() }

    private fun api() = DriveApi("token-for-test", base)

    @Test fun `the folder is made once and found afterwards`() {
        val first = api().folder()
        assertEquals(first, api().folder())
        assertEquals(mapOf(first to DriveApi.FOLDER), folders)
        assertTrue(seenAuth.all { it == "Bearer token-for-test" })
    }

    @Test fun `a backup goes up whole and comes back the same`() {
        val bytes = ByteArray(700_000) { (it * 31).toByte() }
        val local = tmp.newFile("out.zip").apply { writeBytes(bytes) }
        val api = api(); val folder = api.folder()
        val sent = api.upload(folder, "passbook-backup-2026-11-14-1442.zip", local)
        assertEquals("passbook-backup-2026-11-14-1442.zip", sent.name); assertEquals(700_000L, sent.sizeBytes)
        assertEquals(listOf(sent), api.list(folder))
        val back = tmp.newFile("in.zip")
        api.download(sent.id, back)
        assertArrayEquals(bytes, back.readBytes())
    }

    @Test fun `only the newest are kept, and only the app's own files are removed`() {
        val api = api(); val folder = api.folder()
        val local = tmp.newFile("b.zip").apply { writeText("zip") }
        repeat(9) { api.upload(folder, "passbook-backup-2026-11-0${it + 1}-0900.zip", local) }
        api.upload(folder, "holiday-photos.zip", local)                      // something else the owner put in the folder
        api.upload(folder, "passbook-demo-backup-2026-11-10-0900.zip", local)
        val doomed = DrivePolicy.toDelete(api.list(folder), keep = 7)
        assertEquals(listOf("passbook-backup-2026-11-02-0900.zip", "passbook-backup-2026-11-01-0900.zip"), doomed.map { it.name })
        doomed.forEach { api.delete(it.id) }
        val left = api.list(folder).map { it.name }
        assertEquals(9, left.size); assertTrue("holiday-photos.zip" in left); assertTrue("passbook-demo-backup-2026-11-10-0900.zip" in left)
        assertFalse("passbook-backup-2026-11-01-0900.zip" in left)
        assertEquals(left.first(), "passbook-demo-backup-2026-11-10-0900.zip")   // newest first
        api.delete("already-gone")   // deleting something that is not there is not an error
    }

    @Test fun `a refusal is explained in words the owner can act on`() {
        refuse = 403 to "accessNotConfigured"
        val off = assertThrows(DriveApi.Failed::class.java) { api().folder() }
        assertEquals(403, off.code); assertEquals("accessNotConfigured", off.reason)
        assertTrue(DrivePolicy.explain(off).contains("Enable the Google Drive API")); assertFalse(DrivePolicy.needsApproval(off))

        refuse = 401 to "authError"
        assertTrue(DrivePolicy.needsApproval(assertThrows(DriveApi.Failed::class.java) { api().list("x") }))
        refuse = 403 to "storageQuotaExceeded"
        assertTrue(DrivePolicy.explain(assertThrows(DriveApi.Failed::class.java) { api().upload("x", "n.zip", tmp.newFile("q.zip")) }).contains("full"))
        refuse = 503 to "backendError"
        assertTrue(DrivePolicy.explain(assertThrows(DriveApi.Failed::class.java) { api().download("x", tmp.newFile("d.zip")) }).contains("busy"))
        assertTrue(DrivePolicy.explain(java.net.UnknownHostException("www.googleapis.com")).contains("No connection"))
    }

    @Test fun `nothing goes to Drive unlocked, and the owner is told what to do`() {
        val e = BackupRunner.NoPassword()
        assertFalse("not a passing failure: retrying cannot help until a password is set", e is java.io.IOException)
        assertTrue(DrivePolicy.explain(e).contains("backup password"))
    }

    @Test fun `backup names carry the minute, and sizes read plainly`() {
        val ist = ZoneId.of("Asia/Kolkata")
        val at = Instant.parse("2026-11-14T09:12:00Z").toEpochMilli()
        assertEquals("passbook-backup-2026-11-14-1442.zip", DrivePolicy.name(at, ist, demo = false))
        assertEquals("passbook-demo-backup-2026-11-14-1442.zip", DrivePolicy.name(at, ist, demo = true))
        assertEquals("5.2 MB", DrivePolicy.size(5_452_595)); assertEquals("18 KB", DrivePolicy.size(18_500)); assertEquals("900 bytes", DrivePolicy.size(900))
    }
}
