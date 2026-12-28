package com.saudi1.tv

import android.os.Bundle
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import coil.load
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SetupActivity : AppCompatActivity() {
    private lateinit var codeStatus: TextView
    // English or Arabic on this screen (owner, 18 Dec 2026): a button at the top switches, the choice is kept
    private var ar = App.prefs.getBoolean("setup_ar", java.util.Locale.getDefault().language == "ar")
    private fun tr(en: String, a: String) = if (ar) a else en
    private var promoOk = false
    private var price = ""
    private var waiting = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_setup)
        val server = findViewById<EditText>(R.id.server)
        val user = findViewById<EditText>(R.id.user)
        val pass = findViewById<EditText>(R.id.pass)
        val msg = findViewById<TextView>(R.id.msg)
        codeStatus = findViewById(R.id.codeStatus)
        findViewById<TextView>(R.id.code).text = Device.pretty
        if (Device.manual) { server.setText(Prefs.server); user.setText(Prefs.user); pass.setText(Prefs.pass) }
        else server.setText("https://")

        val reload = findViewById<TextView>(R.id.reload)
        reload.setTextColor(getColorStateList(R.color.on_focus))
        reload.setOnClickListener { lifecycleScope.launch { activate(true) } }
        val lang = findViewById<TextView>(R.id.lang)
        lang.setTextColor(getColorStateList(R.color.on_focus))
        lang.setOnClickListener { ar = !ar; App.prefs.edit().putBoolean("setup_ar", ar).apply(); texts(); lifecycleScope.launch { activate(false) } }

        val save = findViewById<TextView>(R.id.save)
        save.setTextColor(getColorStateList(R.color.on_focus))
        save.setOnClickListener {
            var s = server.text.toString().trim()
            if (!s.startsWith("http")) s = "http://$s"
            Prefs.server = s; Prefs.user = user.text.toString(); Prefs.pass = pass.text.toString()
            msg.text = "Checking…"
            lifecycleScope.launch {
                val r = withContext(Dispatchers.IO) {
                    try {
                        if (!Api.login()) "Wrong username or password"
                        else if (Api.load(cached = false)) "" else "Could not load the channels"
                    } catch (e: Exception) { "Could not reach the server" }
                }
                if (r.isEmpty()) { Device.manual = true; finish() } else msg.text = r
            }
        }
        // a promo code from the owner: spent on this device (once), the owner then sees the device marked with it
        val promo = findViewById<TextView>(R.id.promo)
        promo.setTextColor(getColorStateList(R.color.on_focus))
        promo.setOnClickListener {
            val e = EditText(this).apply { hint = "XXXX-XXXX"; gravity = android.view.Gravity.CENTER; textSize = 26f
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                filters = arrayOf(android.text.InputFilter.LengthFilter(9)) }
            androidx.appcompat.app.AlertDialog.Builder(this).setTitle(tr("Promo code", "كود الخصم")).setView(e)
                .setPositiveButton(tr("OK", "تم")) { _, _ ->
                    codeStatus.text = tr("Checking the promo code…", "جاري فحص الكود…")
                    lifecycleScope.launch {
                        val r = withContext(Dispatchers.IO) { Device.promo(e.text.toString()) }
                        if (r.isEmpty()) { promoOk = true; texts() }
                        codeStatus.text = if (r.isEmpty()) tr("Promo code accepted ✓  Your provider will finish the activation — this screen opens by itself.", "تم قبول الكود ✓  بيتفعّل الجهاز قريباً — هالشاشة بتفتح لحالها.") else r
                    }
                }.setNegativeButton(tr("Cancel", "إلغاء"), null).show()
            e.requestFocus()
        }
        promoOk = App.prefs.getBoolean("promo_ok", false)
        texts()
        // no promo code: pay from the phone (only when the owner turned payment on) — a QR to the owner's payment page
        val pay = findViewById<TextView>(R.id.pay)
        pay.setTextColor(getColorStateList(R.color.on_focus))
        lifecycleScope.launch {
            val o = withContext(Dispatchers.IO) { Device.payInfo() } ?: return@launch
            price = o.optString("price"); texts()
            pay.visibility = android.view.View.VISIBLE
            pay.setOnClickListener {
                val d = resources.displayMetrics.density
                val u = o.optString("url")
                val box = android.widget.LinearLayout(this@SetupActivity).apply { orientation = android.widget.LinearLayout.VERTICAL; gravity = android.view.Gravity.CENTER; setPadding((24 * d).toInt(), (18 * d).toInt(), (24 * d).toInt(), (8 * d).toInt()) }
                val qr = android.widget.ImageView(this@SetupActivity)
                qr.load("https://api.qrserver.com/v1/create-qr-code/?size=440x440&margin=14&data=" + java.net.URLEncoder.encode(u, "UTF-8"))
                box.addView(qr, android.widget.LinearLayout.LayoutParams((240 * d).toInt(), (240 * d).toInt()))
                box.addView(TextView(this@SetupActivity).apply { text = tr("Scan with your phone, or open:\n", "امسح الكود بجوالك، أو افتح:\n") + u.removePrefix("https://") + tr("\n\nAfter the payment this screen opens by itself once your provider activates the device.", "\n\nبعد الدفع هالشاشة بتفتح لحالها أول ما ينفعّل الجهاز."); textSize = 15f; gravity = android.view.Gravity.CENTER; setPadding(0, (14 * d).toInt(), 0, 0) })
                androidx.appcompat.app.AlertDialog.Builder(this@SetupActivity).setTitle(pay.text).setView(box).setPositiveButton(tr("Close", "إغلاق"), null).show()
            }
        }
        reload.requestFocus()
        // the owner may add this device any moment: check every 10 seconds while this screen is open
        lifecycleScope.launch { while (isActive) { activate(false); delay(10_000) } }
    }

    private fun texts() {
        findViewById<TextView>(R.id.lang).text = tr("العربية", "English")
        findViewById<TextView>(R.id.title).text = tr("Activate this device", "فعّل هذا الجهاز")
        findViewById<TextView>(R.id.sub).text = tr("Three ways to start: pay, a promo code, or send this code to your provider", "ثلاث طرق للبدء: ادفع، أو أدخل كود خصم، أو أرسل هذا الرقم للتفعيل")
        findViewById<TextView>(R.id.reload).text = tr("⟳  Reload", "⟳  تحديث")
        findViewById<TextView>(R.id.promo).text = if (promoOk) tr("🎟  Promo code accepted ✓", "🎟  تم قبول الكود ✓") else tr("🎟  Enter a promo code", "🎟  أدخل كود خصم")
        findViewById<TextView>(R.id.pay).text = tr("💳  Pay now", "💳  ادفع الآن") + if (price.isEmpty()) "" else "  ·  $price"
        val dir = if (ar) android.view.View.LAYOUT_DIRECTION_RTL else android.view.View.LAYOUT_DIRECTION_LTR
        (findViewById<TextView>(R.id.title).parent as android.view.View).layoutDirection = dir
    }

    private suspend fun activate(byHand: Boolean) {
        if (byHand) codeStatus.text = tr("Checking…", "جاري الفحص…")
        val st = withContext(Dispatchers.IO) { Device.check() }
        when (st) {
            "active" -> {
                codeStatus.text = tr("Activated ✓  Loading channels…", "تم التفعيل ✓  جاري تحميل القنوات…")
                val ok = withContext(Dispatchers.IO) { try { Api.load(cached = false) } catch (e: Exception) { false } }
                if (ok) finish() else codeStatus.text = tr("Activated, but the channels could not load. Press Reload.", "تم التفعيل، بس القنوات ما حمّلت. اضغط تحديث.")
            }
            "stopped" -> codeStatus.text = tr("This device is stopped. Contact your provider.", "هذا الجهاز موقوف. تواصل معنا.")
            "expired" -> codeStatus.text = tr("Your subscription has ended. Contact your provider.", "انتهى الاشتراك. تواصل معنا.")
            "offline" -> codeStatus.text = tr("No internet connection", "ما في اتصال بالإنترنت")
            else -> codeStatus.text = if (App.prefs.getBoolean("promo_ok", false)) tr("Promo code accepted ✓  Waiting for the activation…", "تم قبول الكود ✓  بانتظار التفعيل…") else tr("Waiting for activation…", "بانتظار التفعيل…")
        }
    }
}
