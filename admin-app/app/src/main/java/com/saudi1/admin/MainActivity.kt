package com.saudi1.admin

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout

/** SAUDI.TV Admin (owner, 5 Dec 2026: "make the website an Android app, like Argon's"): the owner's admin site in its
 *  own app - devices, what each one watches, the guides, promo codes, payments - signed in once and kept signed in.
 *  The pages come from the site itself, so every change to the site is in the app at once, with no update. */
class MainActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var pull: SwipeRefreshLayout
    private var offline: TextView? = null
    @Volatile private var pullAllowed = true

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this).apply {
            setBackgroundColor(Color.parseColor("#090C12"))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = true
            settings.userAgentString = settings.userAgentString + " SAUDI1Admin"
            // the phone's own text size setting must not break the page's layout (owner, 8 Dec 2026: "compatible with
            // the phone, without any issue"); the page itself is made for phone screens
            settings.textZoom = 100
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, false)
        web.webChromeClient = WebChromeClient()
        // the page tells the app when a panel is open: pull-to-refresh is off then, so scrolling up inside the panel
        // never reloads the page and loses what was typed
        web.addJavascriptInterface(object {
            @JavascriptInterface fun setPull(on: Boolean) { runOnUiThread { pullAllowed = on } }
            // the page shows "new version" when the published app is newer than this one
            @JavascriptInterface fun version(): Int = try {
                @Suppress("DEPRECATION") packageManager.getPackageInfo(packageName, 0).versionCode
            } catch (e: Exception) { 0 }
        }, "SaudiApp")
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                val u = r.url
                // the site itself stays in the app; GitHub, Venmo and other links open in the browser
                if (u.host == HOST) return false
                try { startActivity(Intent(Intent.ACTION_VIEW, u)) } catch (e: Exception) { }
                return true
            }
            override fun onPageFinished(v: WebView, url: String) { pull.isRefreshing = false; CookieManager.getInstance().flush() }
            override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) {
                if (r.isForMainFrame) showOffline()
            }
        }
        pull = SwipeRefreshLayout(this).apply {
            setColorSchemeColors(Color.parseColor("#FFB526"))
            setProgressBackgroundColorSchemeColor(Color.parseColor("#121722"))
            addView(web, ViewGroup.LayoutParams(-1, -1))
            setOnRefreshListener { offline?.visibility = View.GONE; web.reload() }
            // pull to refresh only when the page is at its top
            setOnChildScrollUpCallback { _, _ -> web.scrollY > 0 || !pullAllowed }
        }
        val root = FrameLayout(this)
        root.addView(pull, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        if (savedInstanceState != null) web.restoreState(savedInstanceState) else web.loadUrl(START)
    }

    private fun showOffline() {
        pull.isRefreshing = false
        val t = offline ?: TextView(this).apply {
            text = "ما في اتصال بالإنترنت\n\nاسحب لتحت أو اضغط هون لتعيد المحاولة"
            textSize = 18f; setTextColor(Color.WHITE); gravity = android.view.Gravity.CENTER
            setBackgroundColor(Color.parseColor("#090C12"))
            setOnClickListener { visibility = View.GONE; web.reload() }
            (pull.parent as ViewGroup).addView(this, FrameLayout.LayoutParams(-1, -1))
        }.also { offline = it }
        t.visibility = View.VISIBLE
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); web.saveState(out) }
    override fun onPause() { super.onPause(); CookieManager.getInstance().flush() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // the page closes an open panel or goes back to the dashboard first (window.saudiBack); then the app leaves
        web.evaluateJavascript("(window.saudiBack && window.saudiBack()) ? '1' : '0'") { r ->
            if (r?.contains("1") == true) return@evaluateJavascript
            if (web.canGoBack()) web.goBack() else finish()
        }
    }

    companion object {
        const val HOST = "saudi1.1saifsaudi.workers.dev"
        const val START = "https://$HOST/admin"
    }
}
