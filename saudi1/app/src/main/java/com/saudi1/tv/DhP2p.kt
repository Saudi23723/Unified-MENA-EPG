package com.saudi1.tv

import android.util.Base64
import android.util.Log
import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random

/**
 * The owner's home cameras (Dahua NVR, owner 9 Dec 2026: "Live Home, like DMSS on the phone, inside our app"):
 * the NVR is reached the way DMSS reaches it, by its serial number through Dahua's P2P cloud (easy4ip), with no port
 * opened at home. Ported from the open dh-p2p project (MIT, github.com/khoanguyen-3fc/dh-p2p): the cloud handshake,
 * the hole punch to the NVR (or the cloud's relay when the punch does not get through) and PTCP, Dahua's TCP over
 * UDP. Each TCP connection made to [rtspPort] / [httpPort] on this device (127.0.0.1) is carried to the NVR's own
 * RTSP (554) / web (80) port, so the player and the pictures speak to the NVR as on the home network.
 */
class DhP2p(private val sn: String, private val user: String, private val pass: String, cloud: String = "easy4ip",
            /** older firmware (the owner's XVR, 2021) opens the channel without the login; newer asks for it */
            private val login: Boolean = true) {
    private val host: String; private val port: Int; private val cUser: String; private val cKey: String
    init {
        if (cloud == "amcrest") { host = "p2p.amcrestview.com"; port = 8800; cUser = "default\\1ee97e027b2140a19b08606dcede9b9e"; cKey = "da16f30fd0af413d97921ce0d24e165c" }
        else { host = "www.easy4ipcloud.com"; port = 8800; cUser = "cba1b29e32cb17aa46b8ff9e73c7f40b"; cKey = "996103384cdf19179e19243e959bbf8b" }
    }

    @Volatile var state = "Connecting…"; private set
    @Volatile var rtspPort = 0; private set
    @Volatile var httpPort = 0; private set
    @Volatile private var closed = false
    @Volatile private var lastHeard = System.currentTimeMillis()
    val alive get() = !closed && System.currentTimeMillis() - lastHeard < 30_000

    private var cseq = 0
    private lateinit var tunnel: DatagramSocket
    private lateinit var peer: InetSocketAddress
    private val servers = ArrayList<ServerSocket>()

    // ---- PTCP session (as dh-p2p's PTCPSession) ----
    private var sent = 0L; private var recv = 0L; private var count = 0L; private var lid = 0L; private var rmid = 0L

    private class Pkt(val sent: Long, val recv: Long, val pid: Long, val lmid: Long, val rmid: Long, val body: ByteArray)

    @Synchronized private fun ptcpSend(body: ByteArray) {
        val sync = body.size == 4 && body[0] == 0.toByte() && body[1] == 3.toByte()
        val pid = if (sync) 0x0002FFFFL else (0x0000FFFFL - count) and 0xFFFFFFFFL
        val b = java.nio.ByteBuffer.allocate(24 + body.size)
        b.put("PTCP".toByteArray()); b.putInt(sent.toInt()); b.putInt(recv.toInt()); b.putInt(pid.toInt()); b.putInt(lid.toInt()); b.putInt(rmid.toInt()); b.put(body)
        sent += body.size; lid++; if (body.isNotEmpty() && !sync) count++
        val a = b.array(); tunnel.send(DatagramPacket(a, a.size, peer))
    }

    private fun parsePkt(d: ByteArray, n: Int): Pkt? {
        if (n < 24 || d[0] != 'P'.code.toByte() || d[1] != 'T'.code.toByte() || d[2] != 'C'.code.toByte() || d[3] != 'P'.code.toByte()) return null
        val b = java.nio.ByteBuffer.wrap(d, 0, n); b.position(4)
        val s = b.int.toLong() and 0xFFFFFFFFL; val r = b.int.toLong() and 0xFFFFFFFFL; val p = b.int.toLong() and 0xFFFFFFFFL
        val l = b.int.toLong() and 0xFFFFFFFFL; val m = b.int.toLong() and 0xFFFFFFFFL
        return Pkt(s, r, p, l, m, d.copyOfRange(24, n))
    }

    /** the handshake's reads: every packet counts, in the order it came (as dh-p2p) */
    private fun ptcpRead(timeout: Int = 5000): Pkt {
        val buf = ByteArray(65536)
        while (true) {
            val dp = DatagramPacket(buf, buf.size); tunnel.soTimeout = timeout; tunnel.receive(dp)
            val p = parsePkt(buf, dp.length) ?: continue
            synchronized(this) { recv += p.body.size; rmid = p.lmid }
            return p
        }
    }
    private fun ptcpReadBody(): Pkt { var p = ptcpRead(); while (p.body.isEmpty()) p = ptcpRead(); return p }

    // ---- the cloud's HTTP-like requests over UDP ----
    private fun udp() = DatagramSocket(0)
    private fun dhSend(s: DatagramSocket, to: InetSocketAddress, path: String, body: String = "") {
        cseq++
        val nonce = Random.nextInt(0, Int.MAX_VALUE)
        val date = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())
        val digest = Base64.encodeToString(MessageDigest.getInstance("SHA-1").digest("$nonce${date}DHP2P:$cUser:$cKey".toByteArray()), Base64.NO_WRAP)
        val sb = StringBuilder("${if (body.isNotEmpty()) "DHPOST" else "DHGET"} $path HTTP/1.1\r\nCSeq: $cseq\r\n")
        sb.append("Authorization: WSSE profile=\"UsernameToken\"\r\n")
        sb.append("X-WSSE: UsernameToken Username=\"$cUser\", PasswordDigest=\"$digest\", Nonce=\"$nonce\", Created=\"$date\"\r\n")
        if (body.isNotEmpty()) sb.append("Content-Type: \r\nContent-Length: ${body.length}\r\n")
        sb.append("\r\n").append(body)
        val a = sb.toString().toByteArray(); s.send(DatagramPacket(a, a.size, to))
    }
    private class Res(val code: Int, val status: String, val body: Map<String, String>)
    // Discovery shares a UDP socket between probe and info. A late reply must
    // not be consumed as the response to the next request.
    private fun discoveryRead(s: DatagramSocket, endpoint: InetSocketAddress, timeout: Int): Res {
        val end = System.nanoTime() + timeout * 1_000_000L
        val data = ByteArray(8192)
        while (true) {
            val remaining = end - System.nanoTime()
            if (remaining <= 0) throw SocketTimeoutException()
            s.soTimeout = (remaining / 1_000_000L).toInt().coerceAtLeast(1)
            val packet = DatagramPacket(data, data.size)
            s.receive(packet)
            if (packet.socketAddress != endpoint) continue
            val text = String(data, 0, packet.length, Charsets.UTF_8)
            val seq = text.substringBefore("\r\n\r\n").lineSequence()
                .firstOrNull { it.startsWith("CSeq:", true) }?.substringAfter(':')?.trim()?.toIntOrNull()
            if (seq != null && seq != cseq) continue
            val reply = parseResponse(text)
            if (reply.code >= 200) return reply
        }
    }
    private fun dhRead(s: DatagramSocket, timeout: Int = 8000): Res {
        val buf = ByteArray(8192); val dp = DatagramPacket(buf, buf.size); s.soTimeout = timeout; s.receive(dp)
        return parseResponse(String(buf, 0, dp.length, Charsets.UTF_8))
    }
    private fun parseResponse(t: String): Res {
        val head = t.substringBefore("\r\n\r\n"); val body = t.substringAfter("\r\n\r\n", "")
        val st = head.substringBefore("\r\n").split(" ", limit = 3)
        return Res(st.getOrNull(1)?.toIntOrNull() ?: 0, st.getOrNull(2) ?: "", xml(body))
    }
    /** what is being asked, for the message on the screen when it fails */
    private var step = ""
    /** the answers so far (codes only), shown with a failure */
    val trace = ArrayList<String>()
    private fun dhOk(s: DatagramSocket): Res {
        val r = try { dhRead(s) } catch (e: SocketTimeoutException) { throw Exception("$step: no answer") }
        if (r.code >= 300) throw Exception(if (r.code == 404 && step == "find NVR") "the cloud does not know this serial number (404)" else "$step: ${r.code} ${r.status}  (${trace.joinToString(", ")})")
        trace += "$step ${r.code}"
        return r
    }
    private fun xml(body: String): Map<String, String> {
        val out = HashMap<String, String>()
        if (body.isBlank()) return out
        try {
            val p = android.util.Xml.newPullParser(); p.setInput(java.io.StringReader(body))
            val stack = ArrayList<String>()
            while (p.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) when (p.eventType) {
                org.xmlpull.v1.XmlPullParser.START_TAG -> stack.add(p.name)
                org.xmlpull.v1.XmlPullParser.END_TAG -> if (stack.isNotEmpty()) stack.removeAt(stack.size - 1)
                org.xmlpull.v1.XmlPullParser.TEXT -> if (p.text.isNotBlank()) {
                    val path = stack.joinToString("/")
                    val name = if (path == "body/US" || path == "body/DS") {
                        if (path in out) "$path#${out.size}" else path
                    } else path
                    out[name] = p.text.trim()
                }
            }
        } catch (e: Exception) { }
        return out
    }
    private fun addr(s: String): InetSocketAddress { val h = s.substringBeforeLast(':'); return InetSocketAddress(InetAddress.getByName(h), s.substringAfterLast(':').toInt()) }

    // ---- the device password, as DMSS sends it ----
    private fun md5(s: String) = MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02X".format(it) }
    private fun ofb(key: ByteArray, iv: ByteArray, data: ByteArray) =
        Cipher.getInstance("AES/OFB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv)) }.doFinal(data)
    private fun dk(key: String, nonce: String): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(key.toCharArray(), nonce.toByteArray(), 20000, 256)).encoded
    private val IV = "2z52*lk9o6HRyJrf".toByteArray()
    private fun enc(key: String, nonce: String, s: String) = Base64.encodeToString(ofb(dk(key, nonce), IV, s.toByteArray()), Base64.NO_WRAP)
    private fun dec(key: String, nonce: String, s: String) = String(ofb(dk(key, nonce), IV, Base64.decode(s, Base64.DEFAULT)))
    private fun auth(key: String, nonce: String, salt: String, payload: String = ""): String {
        val now = System.currentTimeMillis() / 1000
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key.toByteArray(), "HmacSHA256")) }
        val a = Base64.encodeToString(mac.doFinal("$nonce$now$payload".toByteArray()), Base64.NO_WRAP)
        return "<CreateDate>$now</CreateDate><DevAuth>$a</DevAuth><Nonce>$nonce</Nonce>" + (if (salt.isNotEmpty()) "<RandSalt>$salt</RandSalt>" else "") + "<UserName>$user</UserName>"
    }
    private fun info(enc: String?): String {
        if (enc.isNullOrBlank()) return ""
        return try { org.json.JSONObject(String(ofb("kRjmsUB&ezmdGLL67H#\$ojw@XflcaIaf".toByteArray(), "MydvJw*Iw1w&i^kk".toByteArray(), Base64.decode(enc, Base64.DEFAULT)))).optString("randsalt") } catch (e: Exception) { "" }
    }

    private class Directory(val main: InetSocketAddress, val socket: DatagramSocket, val salt: String)

    private fun lookup(ip: InetAddress): CloudRoute.Candidate<Directory> {
        val main = InetSocketAddress(ip, port)
        val m = udp()
        var keep = false
        try {
            fun request(path: String): Map<String,String> {
                dhSend(m, main, path)
                val r = discoveryRead(m, main, 3000)
                when (r.code) {
                    401, 403 -> throw CloudRoute.Error(CloudRoute.Failure.ACCESS)
                    404 -> throw CloudRoute.Error(CloudRoute.Failure.DIRECTORY)
                    !in 200..299 -> throw CloudRoute.Error(CloudRoute.Failure.TRANSPORT)
                }
                return r.body
            }
            request("/probe/p2psrv")
            val found = request("/online/p2psrv/$sn")
            val routes = found.entries.filter { (name, v) ->
                name.startsWith("body/") && v.matches(Regex("""[\w.-]+:\d{1,5}""")) &&
                    v.substringAfterLast(':').toInt() in 1..65535
            }.sortedBy { if (it.key.substringBefore('#') == "body/US") 0 else 1 }
                .map { it.value }.distinct().take(4)
            if (routes.isEmpty()) throw CloudRoute.Error(CloudRoute.Failure.DIRECTORY)
            var salt = ""
            var online = false
            for (route in routes) {
                val endpoint = try { addr(route) } catch (_: java.io.IOException) { continue }
                udp().use { sock ->
                    fun ask(path: String): Res? {
                        return try {
                            dhSend(sock, endpoint, path)
                            val res = discoveryRead(sock, endpoint, 2200)
                            if (res.code == 401 || res.code == 403) throw CloudRoute.Error(CloudRoute.Failure.ACCESS)
                            if (res.code in 200..299) { online = true; res } else null
                        } catch (_: java.net.SocketTimeoutException) { null }
                          catch (_: java.net.SocketException) { null }
                    }
                    ask("/probe/device/$sn")
                    val data = ask("/info/device/$sn")
                    if (data != null) salt = info(data.body["body/Info"])
                }
                if (salt.isNotEmpty()) break
            }
            keep = true
            return CloudRoute.Candidate(Directory(main, m, salt), online) { m.close() }
        } catch (e: CloudRoute.Error) {
            throw e
        } catch (_: java.io.IOException) {
            throw CloudRoute.Error(CloudRoute.Failure.TRANSPORT)
        } finally {
            if (!keep) m.close()
        }
    }

    fun start() {
        state = "Finding the NVR…"
        val pool = CloudRoute.addresses(InetAddress.getAllByName(host).toList())
        var used = 0
        var missingChannel: CloudRoute.Error? = null
        // A healthy directory can still have a stale session. On a channel 404
        // allow one fresh session on a different, confirmed address for the same
        // provider. Neither authorization failures nor timeouts replay a login.
        while (true) {
            val (route, attempts) = try {
                CloudRoute.select(pool.drop(used), ::lookup)
            } catch (e: CloudRoute.Error) {
                if (e.kind == CloudRoute.Failure.ACCESS) throw e
                throw missingChannel ?: e
            }
            used += attempts
            if (missingChannel != null && !route.confirmed) {
                route.release()
                throw missingChannel
            }
            val d = route.value
            var device: DatagramSocket? = null
            try {
                openChannel(d.socket, d.main, d.salt, route.confirmed, used) { device = it }
                return
            } catch (e: Exception) {
                route.release()
                device?.close()
                if (e is CloudRoute.Error && e.kind == CloudRoute.Failure.CHANNEL &&
                    missingChannel == null && used < pool.size) {
                    missingChannel = e
                    trace.clear()
                    continue
                }
                close()
                throw e
            }
        }
    }

    private fun openChannel(m: DatagramSocket, main: InetSocketAddress, salt: String, confirmed: Boolean,
                            attempts: Int, created: (DatagramSocket) -> Unit) {
        step = "relay"; dhSend(m, main, "/online/relay"); val relay = dhOk(m).body["body/Address"] ?: throw Exception("no relay")

        val dev = udp().also(created)
        val key = md5("$user:Login to $salt:$pass")
        val nonce = Random.nextInt(0, Int.MAX_VALUE).toString()
        val laddr = if (login) enc(key, nonce, "127.0.0.1:${dev.localPort}") else "127.0.0.1:${dev.localPort}"
        val aid = Random.nextBytes(8)
        val ident = "<Identify>${aid.joinToString(" ") { "%x".format(it.toInt() and 0xFF) }}</Identify>"
        dhSend(dev, main, "/device/$sn/p2p-channel",
            if (login) "<body>${auth(key, nonce, salt, laddr)}$ident<IpEncrptV2>true</IpEncrptV2><LocalAddr>$laddr</LocalAddr><version>5.0.0</version></body>"
            else "<body>$ident<IpEncrpt>true</IpEncrpt><LocalAddr>$laddr</LocalAddr><version>5.0.0</version></body>")

        step = "relay agent"; dhSend(m, addr(relay), "/relay/agent"); val ag = dhOk(m).body
        val token = ag["body/Token"] ?: throw Exception("no relay token"); val agent = addr(ag["body/Agent"] ?: throw Exception("no relay agent"))
        dhSend(m, agent, "/relay/start/$token", "<body><Client>:0</Client></body>"); dhOk(m)

        step = "NVR channel"
        var r = try { dhRead(dev, 7000) } catch (e: SocketTimeoutException) { throw Exception("the NVR did not answer (${trace.joinToString(", ")})") }
        if (r.code < 200) r = try { dhRead(dev, 7000) } catch (e: SocketTimeoutException) { throw Exception("the NVR did not answer (${trace.joinToString(", ")})") }
        trace += "channel ${r.code}"
        if (r.code == 401 || r.code == 403) throw CloudRoute.Error(CloudRoute.Failure.ACCESS, attempts, confirmed)
        if (r.code == 404) throw CloudRoute.Error(
            if (confirmed) CloudRoute.Failure.CHANNEL else CloudRoute.Failure.DEVICE, attempts, confirmed)
        if (r.code >= 400) throw Exception("NVR answered ${r.code} ${r.status} (${trace.joinToString(", ")})")
        val devNonce = r.body["body/Nonce"] ?: nonce
        val devLocal = if (!login) (r.body["body/LocalAddr"] ?: "") else try { dec(key, devNonce, r.body["body/LocalAddr"] ?: "") } catch (e: Exception) { "" }
        val pub = addr(r.body["body/PubAddr"] ?: throw Exception("the NVR gave no address"))

        dhSend(m, main, "/device/$sn/relay-channel", "<body>${if (login) auth(key, devNonce, salt) else ""}<agentAddr>${agent.address.hostAddress}:${agent.port}</agentAddr></body>")
        val relayReply = dhRead(m, 10000)
        if (relayReply.code >= 400) throw java.io.IOException("Relay unavailable")

        // the cloud's relay answers first; the NVR is then asked straight (the hole punch). When the punch does not get
        // through (some home routers), the relay itself carries everything (dh-p2p --relay)
        tunnel = m; peer = agent
        ptcpSend(byteArrayOf(0, 3, 1, 0)); ptcpRead()
        state = "Connecting to the NVR…"
        val reached = try { holePunch(dev, pub, devLocal, aid) } catch (e: Exception) { Log.w("SAUDI", "home cams: punch: $e"); false }
        var direct = false
        if (reached) {
            ptcpSend(byteArrayOf(0x17, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)); val sp = ptcpReadBody(); val sign = sp.body.copyOfRange(12, sp.body.size)
            ptcpSend(ByteArray(0))
            val keep = arrayOf(sent, recv, count, lid, rmid)
            direct = try { devicePtcp(dev, pub, sign) } catch (e: Exception) { Log.w("SAUDI", "home cams: direct: $e"); false }
            if (!direct) { tunnel = m; peer = agent; sent = keep[0]; recv = keep[1]; count = keep[2]; lid = keep[3]; rmid = keep[4] }
        }
        if (direct) m.close() else dev.close()
        lastHeard = System.currentTimeMillis()
        state = if (direct) "Live" else "Live (relay)"
        Thread({ reader() }, "home-ptcp-in").apply { isDaemon = true }.start()
        Thread({ while (!closed) { try { Thread.sleep(5000); ptcpSend(byteArrayOf(0x13, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)) } catch (e: Exception) { } } }, "home-ptcp-hb").apply { isDaemon = true }.start()
        rtspPort = listen(554); httpPort = listen(80)
    }

    private fun eaddr(a: String, invert: Boolean): ByteArray {
        val h = a.substringBeforeLast(':'); val p = a.substringAfterLast(':').toInt()
        val b = byteArrayOf((p shr 8).toByte(), p.toByte()) + InetAddress.getByName(h).address
        return if (invert) ByteArray(b.size) { (0xFF - (b[it].toInt() and 0xFF)).toByte() } else b
    }

    private fun holePunch(dev: DatagramSocket, pub: InetSocketAddress, devLocal: String, aid0: ByteArray): Boolean {
        val aid = ByteArray(8) { (0xFF - (aid0[it].toInt() and 0xFF)).toByte() }
        val cookie = Random.nextBytes(4); val trans = Random.nextBytes(12)
        fun hx(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
        val pubS = "${pub.address.hostAddress}:${pub.port}"
        val a = hx(0xff, 0xfe, 0xff, 0xe7) + cookie + trans + hx(0x7f, 0xd5, 0xff, 0xf7) + aid + hx(0xff, 0xfb, 0xff, 0xf7, 0xff, 0xfe) + eaddr(pubS, true)
        dev.send(DatagramPacket(a, a.size, pub))
        val buf = ByteArray(65536)
        var dp = DatagramPacket(buf, buf.size); dev.soTimeout = 5000; dev.receive(dp)
        val rtrans = buf.copyOfRange(8, 20)
        val b = hx(0xfe, 0xfe, 0xff, 0xe7) + cookie + rtrans + hx(0x7f, 0xd6, 0xff, 0xf7) + aid + hx(0xff, 0xfb, 0xff, 0xf7, 0xff, 0xfe) + (if (devLocal.contains(':')) eaddr(devLocal, false) else ByteArray(6))
        dev.send(DatagramPacket(b, b.size, pub))
        if (login) {
            dp = DatagramPacket(buf, buf.size); dev.receive(dp)
            val c = hx(0xfe, 0xfe, 0xff, 0xf3) + cookie + rtrans + hx(0x7f, 0xd6, 0xff, 0xf7) + aid + hx(0xff, 0xfb, 0xff, 0xf7, 0xff, 0xfe) + hx(0xa8, 0x13, 0x3f, 0x57, 0xfe, 0x37)
            repeat(5) { dev.send(DatagramPacket(c, c.size, pub)) }
        }
        repeat(5) { try { dp = DatagramPacket(buf, buf.size); dev.soTimeout = 2000; dev.receive(dp) } catch (e: SocketTimeoutException) { } }
        return true
    }

    private fun devicePtcp(dev: DatagramSocket, pub: InetSocketAddress, sign: ByteArray): Boolean {
        tunnel = dev; peer = pub; sent = 0; recv = 0; count = 0; lid = 0; rmid = 0
        ptcpSend(byteArrayOf(0, 3, 1, 0)); var p = ptcpRead()
        if (p.body.isEmpty() || p.body[0] != 0.toByte()) return false
        ptcpSend(byteArrayOf(0x19, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0) + sign)
        p = ptcpReadBody(); if (p.body[0] != 0x1A.toByte()) return false
        ptcpSend(byteArrayOf(0x1b, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)); ptcpRead()
        return true
    }

    // ---- the tunnel ----
    private class Conn(val sock: Socket, val out: OutputStream) { val ready = LinkedBlockingQueue<Boolean>(1) }
    private val conns = ConcurrentHashMap<Int, Conn>()
    /** what came ahead of a lost packet, by where it starts (the NVR's count of bytes sent) */
    private val ahead = java.util.TreeMap<Long, ByteArray>()
    private var gapSince = 0L

    private fun reader() {
        val buf = ByteArray(65536)
        while (!closed) {
            try {
                val dp = DatagramPacket(buf, buf.size); tunnel.soTimeout = 1000; tunnel.receive(dp)
                val p = parsePkt(buf, dp.length) ?: continue
                lastHeard = System.currentTimeMillis()
                if (p.body.isEmpty()) continue
                // in order, as TCP: what comes ahead of a gap waits (up to a second) for what is missing
                synchronized(this) {
                    rmid = p.lmid
                    if (p.sent < recv) { ptcpSend(ByteArray(0)); return@synchronized }
                    ahead[p.sent] = p.body
                    if (p.sent > recv && gapSince == 0L) gapSince = System.currentTimeMillis()
                    if (gapSince != 0L && System.currentTimeMillis() - gapSince > 1000 && ahead.firstKey() > recv) recv = ahead.firstKey()
                    while (ahead.isNotEmpty() && ahead.firstKey() <= recv) {
                        val e = ahead.pollFirstEntry()!!
                        if (e.key == recv) { recv += e.value.size; handle(e.value) }
                    }
                    gapSince = if (ahead.isEmpty()) 0L else (if (gapSince == 0L) System.currentTimeMillis() else gapSince)
                    ptcpSend(ByteArray(0))
                }
            } catch (e: SocketTimeoutException) {
            } catch (e: Exception) { if (!closed) Log.w("SAUDI", "home cams: $e") }
        }
    }

    private fun handle(b: ByteArray) {
        val bb = java.nio.ByteBuffer.wrap(b)
        when (b[0].toInt()) {
            0x10 -> { if (b.size < 12) return; val realm = bb.getInt(4); val c = conns[realm] ?: return
                try { c.out.write(b, 12, b.size - 12); c.out.flush() } catch (e: Exception) { drop(realm, c, false) } }
            0x12 -> { if (b.size < 12) return; val realm = bb.getInt(4); val st = String(b, 12, b.size - 12)
                val c = conns[realm] ?: return
                if (st.startsWith("CONN")) c.ready.offer(true) else { c.ready.offer(false); drop(realm, c, false) } }
            else -> {}
        }
    }

    private fun drop(realm: Int, c: Conn, tell: Boolean) {
        if (conns.remove(realm) == null) return
        try { c.sock.close() } catch (e: Exception) { }
        if (tell) try { ptcpSend(java.nio.ByteBuffer.allocate(16).putInt(0x12000000).putInt(realm).putInt(0).put("DISC".toByteArray()).array()) } catch (e: Exception) { }
    }

    private fun listen(remote: Int): Int {
        val ss = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1")); servers.add(ss)
        Thread({
            while (!closed) {
                val s = try { ss.accept() } catch (e: Exception) { break }
                Thread({ pipe(s, remote) }, "home-conn").apply { isDaemon = true }.start()
            }
        }, "home-listen-$remote").apply { isDaemon = true }.start()
        return ss.localPort
    }

    private fun pipe(s: Socket, remote: Int) {
        val realm = Random.nextInt()
        val c = Conn(s, s.getOutputStream()); conns[realm] = c
        try {
            s.tcpNoDelay = true
            ptcpSend(java.nio.ByteBuffer.allocate(20).putInt(0x11000000).putInt(realm).putInt(0).putInt(remote).put(byteArrayOf(127, 0, 0, 1)).array())
            if (c.ready.poll(10, TimeUnit.SECONDS) != true) { drop(realm, c, true); return }
            val input: InputStream = s.getInputStream(); val buf = ByteArray(1024)
            while (!closed) {
                val n = input.read(buf); if (n <= 0) break
                ptcpSend(java.nio.ByteBuffer.allocate(12 + n).putInt(0x10000000 or n).putInt(realm).putInt(0).put(buf, 0, n).array())
            }
        } catch (e: Exception) { }
        drop(realm, c, true)
    }

    fun close() {
        closed = true
        for (s in servers) try { s.close() } catch (e: Exception) { }
        for ((r, c) in conns) drop(r, c, true)
        try { tunnel.close() } catch (e: Exception) { }
    }
}
