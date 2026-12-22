package com.saudi.privatevault

import android.content.Context
import android.net.Uri
import android.os.Build
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URL

/** Talks to خزنتي on the laptop (PrivateVault/laptop/khazanti.py). Every call blocks: run it off the main thread. */
object LaptopClient {
    private const val DISCOVERY_PORT = 47802

    class Found(val url: String, val name: String)

    sealed class LoginResult {
        object Ok : LoginResult()
        object Wrong : LoginResult()
        class Wait(val seconds: Int) : LoginResult()
        object Unreachable : LoginResult()
    }

    /** [sources]: the "phone:<id>" marks of files already sent from this phone. */
    class Index(val name: String, val folders: List<Folder>, val items: List<VaultItem>, val sources: Set<String>,
                /** Each item's source mark, and the marks of what was deleted on the vault. */
                val srcOf: Map<String, String> = emptyMap(), val deleted: Set<String> = emptySet())

    class NotAuthorized : IOException("not authorized")

    /** The vault cannot turn this file into a PDF (no LibreOffice there). */
    class NoConverter : IOException("no converter")

    private val OFFICE = setOf("doc", "docx", "odt", "rtf", "ppt", "pptx", "odp", "xls", "xlsx", "ods", "pages")

    fun isOffice(name: String) = name.substringAfterLast('.', "").lowercase() in OFFICE

    fun url(ctx: Context): String? = VaultLock.prefs(ctx).getString("laptop_url", null)
    private fun token(ctx: Context): String? = VaultLock.prefs(ctx).getString("laptop_token", null)
    fun isLinked(ctx: Context) = url(ctx) != null && token(ctx) != null

    fun unlink(ctx: Context) {
        VaultLock.prefs(ctx).edit().remove("laptop_token").apply()
    }

    /**
     * Typed addresses may lack the scheme or the port: a laptop on the home
     * network is plain http on port 47801, a cloud vault (a name such as
     * khazanti-me.duckdns.org) is https on the standard port.
     */
    fun normalize(input: String): String {
        var s = input.trim().trimEnd('/')
        if (!s.startsWith("http://") && !s.startsWith("https://")) {
            val host = s.substringBefore('/').substringBefore(':')
            val local = host == "localhost" || host.matches(Regex("[0-9.]+"))
            s = (if (local) "http://" else "https://") + s
        }
        val uri = Uri.parse(s)
        if (uri.port == -1 && uri.scheme == "http") s = "http://${uri.host}:47801"
        return s
    }

    /** Asks the home network where the laptop is. */
    fun discover(): List<Found> {
        val found = mutableListOf<Found>()
        DatagramSocket().use { s ->
            s.broadcast = true
            s.soTimeout = 2500
            val msg = "KHAZNATI_DISCOVER".toByteArray()
            s.send(DatagramPacket(msg, msg.size, InetAddress.getByName("255.255.255.255"), DISCOVERY_PORT))
            val buf = ByteArray(256)
            val deadline = System.currentTimeMillis() + 2500
            while (System.currentTimeMillis() < deadline) {
                val p = DatagramPacket(buf, buf.size)
                try {
                    s.receive(p)
                } catch (e: SocketTimeoutException) {
                    break
                }
                val parts = String(p.data, 0, p.length, Charsets.UTF_8).split(" ", limit = 3)
                if (parts.size >= 2 && parts[0] == "KHAZNATI") {
                    val url = "http://${p.address.hostAddress}:${parts[1]}"
                    if (found.none { it.url == url }) found.add(Found(url, parts.getOrElse(2) { "" }))
                }
            }
        }
        return found
    }

    fun login(ctx: Context, url: String, password: String): LoginResult {
        val body = JSONObject().put("password", password).put("device", "${Build.MANUFACTURER} ${Build.MODEL}")
        val conn = try { open("$url/api/login", null) } catch (e: Exception) { return LoginResult.Unreachable }
        return try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            when (conn.responseCode) {
                200 -> {
                    val token = JSONObject(conn.inputStream.bufferedReader().readText()).getString("token")
                    VaultLock.prefs(ctx).edit().putString("laptop_url", url).putString("laptop_token", token).apply()
                    remember(ctx, url, token)
                    LoginResult.Ok
                }
                403, 429 -> {
                    val wait = try {
                        JSONObject(conn.errorStream.bufferedReader().readText()).optInt("wait", 0)
                    } catch (e: Exception) {
                        0
                    }
                    if (wait > 0) LoginResult.Wait(wait) else LoginResult.Wrong
                }
                else -> LoginResult.Unreachable
            }
        } catch (e: Exception) {
            LoginResult.Unreachable
        } finally {
            conn.disconnect()
        }
    }

    // ---- more than one vault: the cloud and the laptop, each with its own sign-in ----

    private fun links(ctx: Context): JSONObject = try { JSONObject(VaultLock.prefs(ctx).getString("vault_links", "{}")!!) } catch (e: Exception) { JSONObject() }

    /** Every vault this device has signed in to, kept so another can stand in when one is off. */
    private fun remember(ctx: Context, url: String, token: String) {
        val l = links(ctx).put(url, token)
        VaultLock.prefs(ctx).edit().putString("vault_links", l.toString()).apply()
    }

    /** The vaults known, the cloud (https) first. */
    fun known(ctx: Context): List<String> {
        val l = links(ctx)
        url(ctx)?.let { u -> token(ctx)?.let { if (!l.has(u)) remember(ctx, u, it) } }
        return links(ctx).keys().asSequence().toList().sortedBy { if (it.startsWith("https")) 0 else 1 }
    }

    /**
     * The vault in use does not answer (the laptop is off): the first other one that
     * does, the cloud first, becomes the one in use. True when one was found.
     */
    fun failover(ctx: Context): Boolean {
        val now = url(ctx)
        val l = links(ctx)
        for (u in known(ctx)) {
            if (u == now) continue
            val t = l.optString(u)
            if (t.isEmpty()) continue
            val ok = try {
                val c = open("$u/api/status", t).apply { connectTimeout = 6000; readTimeout = 8000 }
                try {
                    c.responseCode == 200 && c.inputStream.bufferedReader().use {
                        JSONObject(it.readText()).optBoolean("authed", false)
                    }
                } finally { c.disconnect() }
            } catch (e: Exception) { false }
            if (ok) {
                VaultLock.prefs(ctx).edit().putString("laptop_url", u).putString("laptop_token", t).apply()
                return true
            }
        }
        return false
    }

    fun isCloud(ctx: Context) = url(ctx)?.startsWith("https") == true

    fun index(ctx: Context): Index = try {
        indexOnce(ctx)
    } catch (e: NotAuthorized) {
        throw e
    } catch (e: IOException) {
        if (failover(ctx)) indexOnce(ctx) else throw e
    }

    private fun indexOnce(ctx: Context): Index {
        val base = url(ctx) ?: throw NotAuthorized()
        val status = getJson(ctx, "$base/api/status")
        val json = getJson(ctx, "$base/api/index")
        val folders = mutableListOf<Folder>()
        val fa = json.getJSONArray("folders")
        for (i in 0 until fa.length()) {
            val o = fa.getJSONObject(i)
            folders.add(Folder(o.getString("id"), o.getString("name"), o.nullableString("parent"), o.optLong("created")))
        }
        val items = mutableListOf<VaultItem>()
        val sources = mutableSetOf<String>()
        val srcOf = HashMap<String, String>()
        val ia = json.getJSONArray("items")
        for (i in 0 until ia.length()) {
            val o = ia.getJSONObject(i)
            o.nullableString("src")?.let { sources.add(it); srcOf[o.getString("id")] = it }
            items.add(
                VaultItem(
                    o.getString("id"), o.getString("name"), "", o.optString("mime"), o.optLong("size"),
                    o.optLong("added"), o.nullableString("folder"),
                )
            )
        }
        val deleted = HashSet<String>()
        json.optJSONArray("deleted")?.let { d -> for (i in 0 until d.length()) d.optJSONObject(i)?.optString("src")?.takeIf { it.isNotEmpty() }?.let { deleted.add(it) } }
        return Index(status.optString("name"), folders, items, sources, srcOf, deleted)
    }

    /** Deletes a file or a folder (and all in it) on the vault, for every device. */
    fun delete(ctx: Context, kind: String, id: String) {
        val base = url(ctx) ?: throw NotAuthorized()
        val conn = open("$base/api/delete", token(ctx))
        try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(JSONObject().put("kind", kind).put("id", id).toString().toByteArray()) }
            if (conn.responseCode == 401 || conn.responseCode == 403) throw NotAuthorized()
            if (conn.responseCode !in 200..299) throw IOException("HTTP ${conn.responseCode}")
        } finally {
            conn.disconnect()
        }
    }

    /** Address the player streams from; the token rides along because players cannot add headers. */
    fun fileUrl(ctx: Context, id: String): String =
        "${url(ctx)}/api/file/${Uri.encode(id)}?t=${Uri.encode(token(ctx) ?: "")}"

    /** Copies one laptop file to [target], reporting progress from 0 to 100. */
    fun download(ctx: Context, id: String, target: File, asPdf: Boolean = false, progress: (Int) -> Unit) {
        val url = if (asPdf) "${url(ctx)}/api/pdf/${Uri.encode(id)}?t=${Uri.encode(token(ctx) ?: "")}" else fileUrl(ctx, id)
        val conn = open(url, null)
        // Turning a long document into a PDF can take a while the first time.
        if (asPdf) conn.readTimeout = 300000
        try {
            if (conn.responseCode == 401) throw NotAuthorized()
            if (conn.responseCode == 501 || conn.responseCode == 415) throw NoConverter()
            if (conn.responseCode != 200) throw IOException("HTTP ${conn.responseCode}")
            val total = conn.contentLengthLong
            val tmp = File(target.path + ".part")
            conn.inputStream.use { inp ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(256 * 1024)
                    var done = 0L
                    var last = -1
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        val pct = if (total > 0) (done * 100 / total).toInt() else 0
                        if (pct != last) {
                            last = pct
                            progress(pct)
                        }
                    }
                }
            }
            if (!tmp.renameTo(target)) {
                tmp.delete()
                throw IOException("could not save")
            }
        } finally {
            conn.disconnect()
        }
    }

    /** Sends one phone file into [path] on the laptop ("الهاتف/folder/name"); [src] makes repeats no-ops. */
    fun upload(ctx: Context, file: File, path: String, src: String, progress: (Long) -> Unit) {
        val base = url(ctx) ?: throw NotAuthorized()
        val q = "path=" + Uri.encode(path) + "&src=" + Uri.encode(src)
        val conn = open("$base/api/upload?$q", token(ctx))
        try {
            conn.requestMethod = "PUT"
            conn.doOutput = true
            conn.readTimeout = 120000
            // Stream big videos instead of holding them in memory.
            conn.setFixedLengthStreamingMode(file.length())
            conn.setRequestProperty("Content-Type", "application/octet-stream")
            conn.outputStream.use { out ->
                file.inputStream().use { inp ->
                    val buf = ByteArray(256 * 1024)
                    var done = 0L
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        progress(done)
                    }
                }
            }
            if (conn.responseCode == 401) throw NotAuthorized()
            if (conn.responseCode != 200) throw IOException("HTTP ${conn.responseCode}")
        } finally {
            conn.disconnect()
        }
    }

    /**
     * The shared copy of a document's notes: [query] names it ("item=<id>" for a
     * file of that vault, "src=phone:<id>" for a phone file sent there). With
     * [body], sends this device's copy and gets back the merged one. Null when
     * the vault does not hold the document or cannot be reached.
     */
    fun syncNotes(ctx: Context, query: String, body: String?): JSONObject? {
        val base = url(ctx) ?: return null
        val conn = open("$base/api/notes?$query", token(ctx))
        return try {
            if (body != null) {
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toByteArray()) }
            }
            if (conn.responseCode != 200) null else JSONObject(conn.inputStream.bufferedReader().readText())
        } catch (e: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    /** Shared state with no file behind it (the flight map's drawings), merged like notes. */
    /** Why the last request for a signature failed, for the pilot. */
    @Volatile var signProblem = ""

    /**
     * Sends a flight for the instructor to sign, through the cloud first (the instructor's phone can
     * reach it; a laptop at home it cannot): the private link, or null with [signProblem]. Off the main thread.
     */
    fun signRequest(ctx: Context, entry: JSONObject): String? {
        signProblem = "no vault linked"
        val l = links(ctx)
        for (base in known(ctx)) {
            val tok = l.optString(base).ifEmpty { if (base == url(ctx)) token(ctx) ?: "" else "" }
            val conn = open("$base/api/signreq", tok.ifEmpty { null })
            try {
                conn.requestMethod = "POST"; conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(JSONObject().put("entry", entry).toString().toByteArray()) }
                when (conn.responseCode) {
                    200 -> {
                        val t = JSONObject(conn.inputStream.bufferedReader().readText()).optString("token")
                        if (t.isNotEmpty()) return base.trimEnd('/') + "/sign/" + t
                    }
                    404 -> signProblem = "update"
                    401 -> signProblem = "sign in again"
                    else -> signProblem = "HTTP ${conn.responseCode}"
                }
            } catch (e: Exception) {
                if (signProblem.isEmpty() || signProblem == "no vault linked") signProblem = "unreachable"
            } finally { conn.disconnect() }
        }
        return null
    }

    /** What became of a request (by its link): null while unanswered or unreachable. */
    fun signResult(ctx: Context, link: String): JSONObject? {
        val base = link.substringBefore("/sign/")
        val tokenOfLink = link.substringAfter("/sign/")
        val tok = links(ctx).optString(base).ifEmpty { token(ctx) ?: "" }
        val conn = open("$base/api/signreq?token=" + Uri.encode(tokenOfLink), tok.ifEmpty { null })
        return try {
            if (conn.responseCode != 200) null else JSONObject(conn.inputStream.bufferedReader().readText()).takeIf { it.optBoolean("done") }
        } catch (e: Exception) { null } finally { conn.disconnect() }
    }

    @Volatile var trackProblem = ""

    /**
     * One position of a live-tracked flight to the cloud (the internet-reachable vault): the
     * track's link the first time, the same afterwards; null with [trackProblem] when it fails.
     */
    fun trackPost(ctx: Context, body: JSONObject): String? {
        val l = links(ctx)
        val bases = known(ctx).sortedByDescending { it.startsWith("https") }
        trackProblem = if (bases.isEmpty()) "no vault linked" else ""
        for (base in bases) {
            val tok = l.optString(base).ifEmpty { if (base == url(ctx)) token(ctx) ?: "" else "" }
            val conn = open("$base/api/track", tok.ifEmpty { null })
            try {
                conn.requestMethod = "POST"; conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toString().toByteArray()) }
                when (conn.responseCode) {
                    200 -> {
                        val t = JSONObject(conn.inputStream.bufferedReader().readText()).optString("token")
                        if (t.isNotEmpty()) return base.trimEnd('/') + "/track/" + t
                    }
                    404 -> trackProblem = "update"
                    401 -> trackProblem = "sign in again"
                    else -> trackProblem = "HTTP ${conn.responseCode}"
                }
            } catch (e: Exception) {
                if (trackProblem.isEmpty()) trackProblem = "unreachable"
            } finally { conn.disconnect() }
        }
        return null
    }

    /** Asks the cloud to fetch its newest program now instead of at night; true when it started. */
    fun updateCloud(ctx: Context): Boolean {
        val l = links(ctx)
        for (base in known(ctx).filter { it.startsWith("https") }) {
            val conn = open("$base/api/cloud/selfupdate", l.optString(base).ifEmpty { null })
            try {
                conn.requestMethod = "POST"; conn.doOutput = true
                conn.outputStream.use { it.write("{}".toByteArray()) }
                if (conn.responseCode == 200) return true
            } catch (e: Exception) {} finally { conn.disconnect() }
        }
        return false
    }

    fun syncKv(ctx: Context, name: String, body: String?): JSONObject? = syncAt(ctx, "kv?name=" + Uri.encode(name), body)

    private fun syncAt(ctx: Context, pathAndQuery: String, body: String?): JSONObject? {
        val base = url(ctx) ?: return null
        val conn = open("$base/api/$pathAndQuery", token(ctx))
        return try {
            if (body != null) {
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toByteArray()) }
            }
            if (conn.responseCode != 200) null else JSONObject(conn.inputStream.bufferedReader().readText())
        } catch (e: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    class AiAnswer(val text: String?, val engine: String?, val problem: String?, val detail: String = "")

    /** Asks the vault's study assistant (Gemini, or the server's own model). */
    fun ai(ctx: Context, mode: String, text: String, question: String = ""): AiAnswer {
        val base = url(ctx) ?: return AiAnswer(null, null, "unlinked")
        val conn = open("$base/api/ai", token(ctx))
        conn.readTimeout = 600000
        return try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            val body = JSONObject().put("mode", mode).put("text", text).put("question", question)
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            when (conn.responseCode) {
                200 -> JSONObject(conn.inputStream.bufferedReader().readText()).let { AiAnswer(it.optString("answer"), it.optString("engine"), null) }
                404 -> AiAnswer(null, null, "old")
                503 -> AiAnswer(null, null, "none", why(conn))
                else -> AiAnswer(null, null, "failed", why(conn).ifEmpty { "HTTP ${conn.responseCode}" })
            }
        } catch (e: Exception) {
            AiAnswer(null, null, "offline")
        } finally {
            conn.disconnect()
        }
    }

    /** What the vault said went wrong, to show the pilot. */
    private fun why(conn: java.net.HttpURLConnection): String = try {
        JSONObject(conn.errorStream?.bufferedReader()?.readText() ?: "").optString("detail")
    } catch (e: Exception) {
        ""
    }

    /** Saves (or with "" removes) the Gemini key on the vault; returns its status, null if unreachable. */
    fun setAiKey(ctx: Context, key: String): JSONObject? {
        val base = url(ctx) ?: return null
        val conn = open("$base/api/ai/key", token(ctx))
        return try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(JSONObject().put("key", key).toString().toByteArray()) }
            if (conn.responseCode == 200) JSONObject(conn.inputStream.bufferedReader().readText()) else null
        } catch (e: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    private fun getJson(ctx: Context, url: String): JSONObject {
        val conn = open(url, token(ctx))
        try {
            if (conn.responseCode == 401) throw NotAuthorized()
            if (conn.responseCode != 200) throw IOException("HTTP ${conn.responseCode}")
            return JSONObject(conn.inputStream.bufferedReader().readText())
        } finally {
            conn.disconnect()
        }
    }

    /** A file the vault serves under /api/…, with this device's sign-in; null when not linked. */
    fun vaultConnection(ctx: Context, path: String): HttpURLConnection? {
        val base = url(ctx) ?: return null
        return open("$base/api/$path", token(ctx)).apply { readTimeout = 120000 }
    }

    private fun open(url: String, token: String?): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 5000
        conn.readTimeout = 30000
        // Never forward credentials or authenticated requests to redirect targets.
        conn.instanceFollowRedirects = false
        if (token != null) conn.setRequestProperty("Authorization", "Bearer $token")
        return conn
    }

    private fun JSONObject.nullableString(key: String): String? =
        if (isNull(key)) null else optString(key, "").ifEmpty { null }
}
