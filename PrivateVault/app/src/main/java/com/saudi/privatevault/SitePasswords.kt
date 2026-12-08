package com.saudi.privatevault

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebView
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Remembers the sign-in for a site opened in the study book, so the bank's login page fills
 * itself in. Kept only on this device, locked with a key that lives in the phone's secure key
 * store (it never leaves it), one sign-in per site.
 */
object SitePasswords {
    private const val ALIAS = "study_site_passwords"
    private const val PREF = "site_login_"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build())
        return g.generateKey()
    }

    private fun site(url: String?): String =
        try { android.net.Uri.parse(url ?: "").host?.removePrefix("www.") ?: "" } catch (e: Exception) { "" }

    fun save(ctx: Context, url: String?, user: String, pass: String) {
        val s = site(url); if (s.isEmpty() || pass.isEmpty()) return
        try {
            val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, key())
            val body = c.doFinal(JSONObject().put("u", user).put("p", pass).toString().toByteArray())
            val packed = Base64.encodeToString(c.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(body, Base64.NO_WRAP)
            VaultLock.prefs(ctx).edit().putString(PREF + s, packed).apply()
        } catch (e: Exception) { }
    }

    /** The sign-in kept for this page's site: user and password, or null. */
    fun load(ctx: Context, url: String?): Pair<String, String>? {
        val packed = VaultLock.prefs(ctx).getString(PREF + site(url), null) ?: return null
        return try {
            val (iv, body) = packed.split(":", limit = 2)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
            val o = JSONObject(String(c.doFinal(Base64.decode(body, Base64.NO_WRAP))))
            o.optString("u") to o.optString("p")
        } catch (e: Exception) { null }
    }

    fun forget(ctx: Context, url: String?) { VaultLock.prefs(ctx).edit().remove(PREF + site(url)).apply() }

    /**
     * Listens on the page for a sign-in being sent (the form submitted, the sign-in button pressed
     * or Enter in the password box) and hands what was typed to [onLogin]; and fills a login
     * form in with [saved] when one shows. Run after every page load.
     */
    fun hookJs(saved: Pair<String, String>?): String {
        val u = JSONObject.quote(saved?.first ?: "")
        val p = JSONObject.quote(saved?.second ?: "")
        return """(function(U, P){
            function setv(el, v){
                try {
                    var d = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value');
                    d.set.call(el, v);
                } catch (x) { el.value = v; }
                el.dispatchEvent(new Event('input', { bubbles: true }));
                el.dispatchEvent(new Event('change', { bubbles: true }));
            }
            function userBox(pw){
                var f = pw.form || document;
                var c = f.querySelectorAll('input[type=email],input[type=text],input:not([type])');
                var best = null;
                for (var i = 0; i < c.length; i++){
                    if (c[i].getClientRects().length === 0) continue;
                    if (c[i].compareDocumentPosition(pw) & Node.DOCUMENT_POSITION_FOLLOWING) best = c[i];
                }
                return best;
            }
            function grab(){
                var pws = document.querySelectorAll('input[type=password]');
                for (var i = 0; i < pws.length; i++){
                    var pw = pws[i];
                    if (!pw.value) continue;
                    var ub = userBox(pw);
                    try { SbLogin.saw(ub ? ub.value : '', pw.value); } catch (x) {}
                    return;
                }
            }
            function fill(){
                if (!P) return;
                var pws = document.querySelectorAll('input[type=password]');
                for (var i = 0; i < pws.length; i++){
                    var pw = pws[i];
                    if (pw.getClientRects().length === 0 || pw.value) continue;
                    var ub = userBox(pw);
                    if (ub && U && !ub.value) setv(ub, U);
                    setv(pw, P);
                }
            }
            if (!window.__sbLogin){
                window.__sbLogin = 1;
                document.addEventListener('submit', grab, true);
                document.addEventListener('click', function(e){
                    var t = e.target && e.target.closest ? e.target.closest('button,input[type=submit],a,[role=button]') : null;
                    if (t) grab();
                }, true);
                document.addEventListener('keydown', function(e){ if (e.key === 'Enter') grab(); }, true);
            }
            fill();
            // A login form drawn by the page's own script after loading.
            setTimeout(fill, 800); setTimeout(fill, 2000);
            return 'ok';
        })($u, $p)"""
    }

    /** The bridge the page's sign-in reaches; only ever keeps what the person typed. */
    class Bridge(private val ctx: Context, private val web: WebView) {
        @JavascriptInterface
        fun saw(user: String, pass: String) {
            web.post {
                val url = web.url
                val had = load(ctx, url)
                if (had?.first == user && had.second == pass) return@post
                save(ctx, url, user, pass)
                android.widget.Toast.makeText(ctx, "🔑 Sign-in remembered on this device", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }
}
