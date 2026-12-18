package com.saudi1.tv

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/** Cloudflare WARP as the device's VPN (owner, 17 Dec 2026: "like Nanomid", free). When the admin site gives a
 *  device the VPN "WARP", the app signs this device up with WARP once (its own key, as the 1.1.1.1 app does) and
 *  keeps the WireGuard config it gets back; Vpn runs it like any other config. Each device has its own account,
 *  so there is no limit on devices or data. */
object Warp {
    const val WORD = "WARP"
    fun isWarp(v: String) = v.trim().equals(WORD, ignoreCase = true)

    /** this device's WARP config, signed up the first time (network: never on the main thread) */
    fun conf(): String? {
        Secure.get("warp_conf").takeIf { it.isNotBlank() }?.let { return it }
        return try {
            val kp = com.wireguard.crypto.KeyPair()
            val tos = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US)
                .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date())
            val body = JSONObject().put("key", kp.publicKey.toBase64()).put("install_id", "").put("fcm_token", "")
                .put("tos", tos).put("model", android.os.Build.MODEL).put("serial_number", "").put("locale", "en_US")
                .put("os_version", "16.0.0").put("key_type", "curve25519").put("tunnel_type", "wireguard").toString()
            val req = Request.Builder().url("https://api.cloudflareclient.com/v0a5641/reg")
                // the same request as the 1.1.1.1 app (as wgcf sends it)
                .header("User-Agent", "1.1.1.1/6.38.9-5641 (Android 16.0.0)").header("CF-Client-Version", "a-6.38.9-5641")
                .post(body.toRequestBody("application/json".toMediaType())).build()
            val o = App.http.newCall(req).execute().use { r -> if (!r.isSuccessful) return null; JSONObject(r.body!!.string()) }
            val c = o.getJSONObject("config")
            val peer = c.getJSONArray("peers").getJSONObject(0)
            val a = c.getJSONObject("interface").getJSONObject("addresses")
            val ep = peer.optJSONObject("endpoint")
            val host = ep?.optString("host")?.takeIf { it.isNotBlank() } ?: run {
                val h = (ep?.optString("v4")?.takeIf { it.isNotBlank() } ?: "engage.cloudflareclient.com").substringBefore(':')
                h + ":" + (ep?.optJSONArray("ports")?.optInt(0)?.takeIf { it > 0 } ?: 2408)
            }
            val v6 = a.optString("v6").takeIf { it.isNotBlank() }?.let { ", $it/128" } ?: ""
            val conf = "[Interface]\nPrivateKey = ${kp.privateKey.toBase64()}\nAddress = ${a.getString("v4")}/32$v6\n" +
                "DNS = 1.1.1.1, 1.0.0.1\n\n[Peer]\nPublicKey = ${peer.getString("public_key")}\n" +
                "AllowedIPs = 0.0.0.0/0, ::/0\nEndpoint = $host\nPersistentKeepalive = 25\n"
            Secure.put("warp_conf", conf); conf
        } catch (e: Exception) { android.util.Log.w("SAUDI", "warp sign-up: ${e.message}"); null }
    }
}
