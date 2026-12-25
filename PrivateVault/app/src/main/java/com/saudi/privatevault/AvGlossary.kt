package com.saudi.privatevault

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.speech.tts.TextToSpeech
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * The aviation dictionary, English and Arabic: the core words a student pilot meets on the
 * private, instrument and instructor tests, plus every key term the animated explanations teach,
 * collected as they are made. Searchable in either language; a tap says the word aloud.
 */
object AvGlossary {
    class Term(val en: String, val ar: String, val def: String, val defAr: String = "", val learned: Boolean = false)

    /** The dictionary's own words, for a listener or a writer to spell them by. */
    fun names(): List<String> = CORE.map { it.en }

    /** The term of exactly this name ("AoA", "angle of attack"): its name, its Arabic, its meaning. */
    fun exact(name: String): Triple<String, String, String>? {
        val n = name.trim().lowercase(); if (n.isEmpty()) return null
        val t = CORE.firstOrNull { x -> val e = x.en.lowercase(); e == n || e.substringBefore(" (") == n || (e.contains("($n)")) || (" / " in e && n in e.split(" / ")) } ?: return null
        return Triple(t.en, t.ar, t.def)
    }

    private val CORE = listOf(
        // Aerodynamics and controls
        Term("Lift", "قوة الرفع", "The upward aerodynamic force made by the wing, at right angles to the relative wind."),
        Term("Weight", "الوزن", "The force of gravity pulling the airplane down."),
        Term("Thrust", "قوة الدفع", "The forward force made by the propeller or engine."),
        Term("Drag", "قوة السحب (المقاومة)", "The force that resists motion through the air; parasite and induced drag."),
        Term("Angle of attack (AoA)", "زاوية الهجوم", "The angle between the wing's chord line and the relative wind."),
        Term("Critical angle of attack", "زاوية الهجوم الحرجة", "The angle of attack beyond which the wing stalls, at any airspeed."),
        Term("Stall", "الانهيار (فقدان الرفع)", "Loss of lift when the critical angle of attack is exceeded."),
        Term("Spin", "الدوران اللولبي", "An aggravated stall with autorotation; one wing more stalled than the other."),
        Term("Relative wind", "الريح النسبية", "The airflow meeting the wing, opposite to the flight path."),
        Term("Chord line", "خط الوتر", "A straight line from the wing's leading edge to its trailing edge."),
        Term("Ground effect", "التأثير الأرضي", "Less induced drag within about one wingspan of the ground."),
        Term("Load factor", "عامل الحمل", "Total lift divided by weight, in G; rises in turns."),
        Term("Adverse yaw", "الانعراج المعاكس", "The nose yawing away from the turn because of aileron drag."),
        Term("Slip", "الانزلاق الجانبي", "Flight with the nose pointed to the outside of the turn's path; too little rudder."),
        Term("Skid", "الانزلاق للخارج", "Too much rudder in a turn; the tail slides outward."),
        Term("Elevator", "دفّة الارتفاع (الرافعة)", "Tail surface that controls pitch about the lateral axis."),
        Term("Aileron", "الجُنيح", "Wing surfaces that control roll about the longitudinal axis."),
        Term("Rudder", "دفّة الاتجاه", "Tail surface that controls yaw about the vertical axis."),
        Term("Flaps", "القلّابات", "Trailing-edge surfaces that add lift and drag for slower, steeper approaches."),
        Term("Trim tab", "لسان الموازنة", "A small surface that relieves control pressure."),
        Term("Pitch", "الميلان الطولي", "Nose up or down movement about the lateral axis."),
        Term("Roll (bank)", "الدحرجة (الميلان الجانبي)", "Wing up or down movement about the longitudinal axis."),
        Term("Yaw", "الانعراج", "Nose left or right movement about the vertical axis."),
        Term("Longitudinal axis", "المحور الطولي", "Nose-to-tail axis through the CG; roll."),
        Term("Lateral axis", "المحور العرضي", "Wingtip-to-wingtip axis through the CG; pitch."),
        Term("Vertical axis", "المحور العمودي", "Top-to-bottom axis through the CG; yaw."),
        Term("Torque / P-factor", "العزم / العامل P", "Left-turning tendencies from the propeller, strongest at high power and low airspeed."),
        // Weight and balance and performance
        Term("Center of gravity (CG)", "مركز الثقل", "The point where the airplane would balance; total moment ÷ total weight."),
        Term("Moment", "العزم", "Weight × arm."),
        Term("Arm", "الذراع", "Distance from the datum to an item, in inches."),
        Term("Datum", "خط المرجع", "The reference line from which all arms are measured."),
        Term("Empty weight", "الوزن الفارغ", "The airplane's weight with fixed equipment, unusable fuel and full oil as defined in the POH."),
        Term("Useful load", "الحمولة المفيدة", "Pilot, passengers, baggage and usable fuel."),
        Term("Maximum takeoff weight", "أقصى وزن للإقلاع", "The highest weight approved for takeoff."),
        Term("Density altitude", "الارتفاع الكثافي", "Pressure altitude corrected for non-standard temperature; the altitude the airplane 'feels'."),
        Term("Pressure altitude", "الارتفاع الضغطي", "Altitude read with 29.92 inHg set in the altimeter."),
        Term("Standard atmosphere (ISA)", "الجو القياسي", "15 °C and 29.92 inHg at sea level, 2 °C cooler per 1,000 ft."),
        Term("Takeoff distance", "مسافة الإقلاع", "Ground roll plus the distance to clear a 50 ft obstacle."),
        Term("Vx", "سرعة أفضل زاوية صعود", "Best angle of climb speed: most altitude per distance."),
        Term("Vy", "سرعة أفضل معدل صعود", "Best rate of climb speed: most altitude per time."),
        Term("Vso / Vs1", "سرعة الانهيار", "Stall speed in landing configuration / in a specified configuration."),
        Term("Vne", "السرعة التي لا تُتجاوز", "Never-exceed speed, the red line."),
        Term("Va", "سرعة المناورة", "Maneuvering speed; full abrupt control deflection will not overstress the airplane."),
        // Instruments
        Term("Altimeter", "مقياس الارتفاع", "Shows altitude above the pressure level set in its window."),
        Term("Altimeter setting", "ضبط مقياس الارتفاع", "Local pressure set so the altimeter reads field elevation on the ground."),
        Term("Airspeed indicator", "مؤشر السرعة الجوية", "Shows speed through the air from pitot and static pressure."),
        Term("Vertical speed indicator (VSI)", "مؤشر السرعة العمودية", "Shows rate of climb or descent in feet per minute."),
        Term("Attitude indicator", "مؤشر الوضعية (الأفق الاصطناعي)", "Gyro instrument showing pitch and bank against the horizon."),
        Term("Heading indicator", "مؤشر الاتجاه", "Gyro compass; set it to the magnetic compass in straight-and-level flight."),
        Term("Turn coordinator", "منسّق الانعطاف", "Shows rate of roll and turn; the ball shows slip or skid."),
        Term("Pitot tube", "أنبوب بيتو", "Senses ram air pressure for the airspeed indicator."),
        Term("Static port", "فتحة الضغط الساكن", "Senses still air pressure for the altimeter, VSI and airspeed indicator."),
        Term("Magnetic compass", "البوصلة المغناطيسية", "Shows magnetic heading; has turning and acceleration errors."),
        Term("Indicated airspeed (IAS)", "السرعة الجوية المبيّنة", "Speed read on the airspeed indicator."),
        Term("True airspeed (TAS)", "السرعة الجوية الحقيقية", "Actual speed through the air; higher than IAS at altitude."),
        Term("Groundspeed (GS)", "السرعة الأرضية", "Speed over the ground; TAS corrected for wind."),
        // Navigation
        Term("True course (TC)", "المسار الحقيقي", "Direction of the intended path measured from true north."),
        Term("Magnetic heading (MH)", "الاتجاه المغناطيسي", "True heading corrected for variation."),
        Term("Variation", "الاختلاف المغناطيسي", "Angle between true and magnetic north; east is least, west is best."),
        Term("Deviation", "انحراف البوصلة", "Compass error caused by the airplane's own magnetic fields."),
        Term("Wind correction angle (WCA)", "زاوية تصحيح الريح", "Angle the nose is turned into the wind to hold the course."),
        Term("Drift", "الانجراف", "Sideways movement of the airplane caused by wind."),
        Term("Headwind", "ريح أمامية (معاكسة)", "Wind against the direction of flight; lowers groundspeed."),
        Term("Tailwind", "ريح خلفية", "Wind from behind; raises groundspeed."),
        Term("Crosswind", "ريح جانبية", "Wind across the runway or course."),
        Term("Nautical mile (NM)", "ميل بحري", "6,076 ft; one minute of latitude."),
        Term("Knot (kt)", "عقدة", "One nautical mile per hour."),
        Term("Latitude", "خط العرض", "Distance north or south of the equator, in degrees."),
        Term("Longitude", "خط الطول", "Distance east or west of the prime meridian, in degrees."),
        Term("Sectional chart", "خريطة القطاع (VFR)", "The 1:500,000 VFR chart used for pilotage."),
        Term("Pilotage", "الملاحة بالمعالم", "Navigating by visible landmarks."),
        Term("Dead reckoning", "الملاحة التقديرية", "Navigating by computed heading, speed and time."),
        Term("VOR", "منارة VOR", "VHF ground station giving radials (magnetic courses) from the station."),
        Term("Radial", "الشعاع (الراديال)", "A magnetic course out from a VOR."),
        Term("GPS", "نظام التموضع العالمي", "Satellite navigation."),
        // Airport and airspace
        Term("Runway", "المدرج", "Numbered by magnetic direction ÷ 10."),
        Term("Taxiway", "ممر التدرج", "Path between runways and ramps."),
        Term("Traffic pattern", "نمط حركة المطار (الدائرة)", "Standard path around the airport: upwind, crosswind, downwind, base, final."),
        Term("Downwind leg", "ضلع مع الريح", "Leg flown parallel to the runway, opposite the landing direction."),
        Term("Base leg", "الضلع القاعدي", "Leg at right angles to the runway before final."),
        Term("Final approach", "الاقتراب النهائي", "Leg lined up with the runway to land."),
        Term("Go-around", "إعادة المحاولة (إلغاء الهبوط)", "Abandoning the landing and climbing away."),
        Term("Flare", "التسوية قبل الملامسة", "Raising the nose just above the runway to slow for touchdown."),
        Term("Airspace", "المجال الجوي", "Classes A, B, C, D, E (controlled) and G (uncontrolled)."),
        Term("Controlled airspace", "المجال الجوي المراقَب", "Airspace where ATC service is provided."),
        Term("Class G airspace", "المجال الجوي من الفئة G", "Uncontrolled airspace."),
        Term("Control tower", "برج المراقبة", "ATC facility controlling the airport's traffic."),
        Term("Air traffic control (ATC)", "مراقبة الحركة الجوية", "The service that separates and directs aircraft."),
        Term("Clearance", "التصريح", "ATC authorization to proceed."),
        Term("Transponder", "جهاز المستجيب (الترانسبوندر)", "Replies to radar with a code (squawk) and altitude."),
        Term("CTAF", "تردد الإبلاغ المشترك", "Common Traffic Advisory Frequency at a non-towered airport."),
        Term("Pilot-controlled lighting", "إنارة يتحكم بها الطيار", "Runway lights turned on by clicking the mic on the CTAF."),
        Term("PAPI / VASI", "أضواء مؤشر مسار الاقتراب", "Lights that show if you are high, low or on the glide path."),
        Term("NOTAM", "إشعار للطيارين", "Notice to Air Missions: time-critical changes."),
        Term("TFR", "قيد طيران مؤقت", "Temporary flight restriction."),
        // Weather
        Term("METAR", "تقرير الطقس الروتيني للمطار", "Hourly observed weather at an airport."),
        Term("TAF", "تنبؤ الطقس للمطار", "Terminal aerodrome forecast, usually 24–30 hours."),
        Term("PIREP", "تقرير الطيار", "Pilot weather report."),
        Term("AIRMET / SIGMET", "تحذيرات الطقس (أيرميت / سيغميت)", "Weather advisories for hazards; SIGMET is more severe."),
        Term("Ceiling", "السقف", "Height of the lowest broken or overcast layer or vertical visibility."),
        Term("Visibility", "مدى الرؤية", "Distance you can see, in statute miles."),
        Term("Dew point", "نقطة الندى", "Temperature at which the air becomes saturated."),
        Term("Temperature–dew point spread", "الفرق بين الحرارة ونقطة الندى", "Small spread means fog or low clouds are likely."),
        Term("Front", "الجبهة الهوائية", "Boundary between two air masses."),
        Term("Cold front", "جبهة باردة", "Fast, steep; cumulus, showers, thunderstorms."),
        Term("Warm front", "جبهة دافئة", "Slow, shallow; stratus, steady rain, low ceilings."),
        Term("Stable air", "هواء مستقر", "Resists vertical motion: stratus, smooth, poor visibility."),
        Term("Unstable air", "هواء غير مستقر", "Rises freely: cumulus, turbulence, good visibility."),
        Term("Thunderstorm", "عاصفة رعدية", "Needs moisture, lifting action and unstable air."),
        Term("Wind shear", "قص الريح", "Sudden change in wind speed or direction."),
        Term("Turbulence", "الاضطراب الجوي", "Irregular air motion."),
        Term("Icing", "التجليد (تكوّن الجليد)", "Ice forming on the airframe; needs visible moisture at or below freezing."),
        Term("Carburetor icing", "تجليد المكربن", "Ice in the carburetor, possible even in warm humid air."),
        Term("Fog", "الضباب", "A cloud at the surface: radiation, advection, upslope, steam."),
        Term("Temperature inversion", "الانعكاس الحراري", "Temperature rising with altitude; stable air, poor visibility."),
        // IFR
        Term("Instrument Flight Rules (IFR)", "قواعد الطيران الآلي", "Flight by reference to instruments under ATC."),
        Term("Visual Flight Rules (VFR)", "قواعد الطيران البصري", "Flight by visual reference, with weather minimums."),
        Term("ILS", "نظام الهبوط الآلي", "Localizer and glide slope for a precision approach."),
        Term("Localizer", "محدِّد المسار (اللوكالايزر)", "Lateral guidance to the runway centerline."),
        Term("Glide slope", "مسار الانزلاق", "Vertical guidance on the approach, usually 3°."),
        Term("Decision altitude (DA)", "ارتفاع القرار", "On a precision approach, where you must see the runway or go missed."),
        Term("Minimum descent altitude (MDA)", "أدنى ارتفاع للهبوط", "Lowest altitude on a non-precision approach until the runway is in sight."),
        Term("Missed approach", "الاقتراب الفاشل", "Climbing away when the approach can't be completed."),
        Term("Holding pattern", "نمط الانتظار", "Racetrack flown at a fix while waiting; standard turns are right."),
        Term("Alternate airport", "المطار البديل", "Where you will go if you can't land at the destination."),
        // Human factors and rules
        Term("Hypoxia", "نقص الأكسجين", "Not enough oxygen to the body; first sign is often euphoria."),
        Term("Spatial disorientation", "التوهان المكاني", "Not knowing your attitude without visual references; trust the instruments."),
        Term("Pilot in command (PIC)", "قائد الطائرة", "The pilot finally responsible for the flight."),
        Term("Airworthiness", "صلاحية الطيران", "The airplane meets its type design and is safe to fly."),
        Term("Flight review", "المراجعة الطيرانية", "Required every 24 calendar months."),
        Term("Medical certificate", "الشهادة الطبية", "Required to act as PIC (or BasicMed)."),
        Term("Aeronautical decision-making (ADM)", "اتخاذ القرار الطيراني", "A systematic approach to choosing the best course of action."),
    )

    private const val KEY = "glossary_learned"

    /** Every term: the core list and the ones the animations taught. */
    fun all(ctx: Context): List<Term> {
        val learned = try { JSONArray(VaultLock.prefs(ctx).getString(KEY, "[]")) } catch (e: Exception) { JSONArray() }
        val have = CORE.map { it.en.lowercase() }.toHashSet()
        val extra = ArrayList<Term>()
        for (i in 0 until learned.length()) {
            val o = learned.optJSONObject(i) ?: continue
            val en = o.optString("en"); if (en.isBlank() || en.lowercase() in have) continue
            have.add(en.lowercase())
            extra.add(Term(en, o.optString("ar"), o.optString("def"), o.optString("def_ar"), learned = true))
        }
        return (CORE + extra).sortedBy { it.en.lowercase() }
    }

    /** Keeps the key terms an animation taught, so the dictionary grows with the book. */
    fun learn(ctx: Context, terms: JSONArray?) {
        if (terms == null || terms.length() == 0) return
        val prefs = VaultLock.prefs(ctx)
        val learned = try { JSONArray(prefs.getString(KEY, "[]")) } catch (e: Exception) { JSONArray() }
        val have = HashSet<String>()
        for (i in 0 until learned.length()) learned.optJSONObject(i)?.optString("en")?.lowercase()?.let { have.add(it) }
        for (i in 0 until terms.length()) {
            val o = terms.optJSONObject(i) ?: continue
            val en = o.optString("en").trim(); if (en.isEmpty() || en.lowercase() in have) continue
            have.add(en.lowercase())
            learned.put(JSONObject().put("en", en).put("ar", o.optString("ar")).put("def", o.optString("def")).put("def_ar", o.optString("def_ar")))
        }
        prefs.edit().putString(KEY, learned.toString()).apply()
    }

    /** The dictionary on screen; [only] shows just those terms (an animation's own), with a way to see all. */
    @SuppressLint("SetTextI18n")
    fun show(act: Activity, only: JSONArray? = null, title: String = "📖 Aviation dictionary · قاموس الطيران") {
        val d = act.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val dlg = Dialog(act, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val root = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF0F141A.toInt()); setPadding(dp(14), dp(30), dp(14), dp(10)) }
        val head = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(TextView(act).apply { text = title; textSize = 18f; setTextColor(0xFFFFD60A.toInt()) }, LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(TextView(act).apply { text = "✕"; textSize = 22f; setTextColor(0xFFFFFFFF.toInt()); setPadding(dp(12), dp(4), dp(4), dp(4)); setOnClickListener { dlg.dismiss() } })
        root.addView(head)
        val search = EditText(act).apply {
            hint = "Search English or عربي"; setTextColor(0xFFFFFFFF.toInt()); setHintTextColor(0xFF7F8B97.toInt()); textSize = 16f
            background = EfbUi.cardBg(act, 0xFF1C2630.toInt(), 12); setPadding(dp(12), dp(10), dp(12), dp(10)); isSingleLine = true
        }
        root.addView(search, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10); bottomMargin = dp(8) })
        val list = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        root.addView(ScrollView(act).apply { addView(list) }, LinearLayout.LayoutParams(-1, 0, 1f))

        var tts: TextToSpeech? = null
        tts = TextToSpeech(act) { }
        val terms: List<Term> = if (only != null) (0 until only.length()).mapNotNull { i ->
            only.optJSONObject(i)?.let { Term(it.optString("en"), it.optString("ar"), it.optString("def"), it.optString("def_ar")) }
        } else all(act)

        fun fill(q: String) {
            list.removeAllViews()
            val qq = q.trim().lowercase()
            val shown = terms.filter { qq.isEmpty() || it.en.lowercase().contains(qq) || it.ar.contains(qq) || it.def.lowercase().contains(qq) }
            for (t in shown) {
                val card = LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL; background = EfbUi.cardBg(act, 0xFF18212B.toInt(), 12)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                }
                val top = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
                top.addView(TextView(act).apply { text = t.en; textSize = 16f; setTextColor(0xFFFFFFFF.toInt()); setTypeface(typeface, android.graphics.Typeface.BOLD) },
                    LinearLayout.LayoutParams(0, -2, 1f))
                top.addView(TextView(act).apply { text = t.ar; textSize = 16f; setTextColor(0xFF64D2FF.toInt()); textDirection = View.TEXT_DIRECTION_RTL; gravity = Gravity.END },
                    LinearLayout.LayoutParams(0, -2, 1f))
                card.addView(top)
                if (t.def.isNotEmpty()) card.addView(TextView(act).apply { text = t.def; textSize = 13.5f; setTextColor(0xFFB8C4CF.toInt()); setPadding(0, dp(4), 0, 0) })
                if (t.defAr.isNotEmpty()) card.addView(TextView(act).apply { text = t.defAr; textSize = 13.5f; setTextColor(0xFFFFD60A.toInt()); textDirection = View.TEXT_DIRECTION_RTL; setPadding(0, dp(3), 0, 0) })
                if (t.learned) card.addView(TextView(act).apply { text = "✨ from your animations"; textSize = 11f; setTextColor(0xFF7F8B97.toInt()); setPadding(0, dp(3), 0, 0) })
                // A tap says it: the English word, then the Arabic.
                card.setOnClickListener {
                    val tt = tts ?: return@setOnClickListener
                    tt.language = Locale.US; tt.speak(t.en.substringBefore(" (").substringBefore(" /"), TextToSpeech.QUEUE_FLUSH, null, "en")
                    tt.language = Locale("ar"); tt.speak(t.ar, TextToSpeech.QUEUE_ADD, null, "ar")
                }
                list.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            }
            if (shown.isEmpty()) list.addView(TextView(act).apply { text = "No match · ما في نتيجة"; setTextColor(0xFF7F8B97.toInt()); setPadding(dp(4), dp(10), 0, 0) })
            if (only != null) list.addView(TextView(act).apply {
                text = "📖 Open the full dictionary · القاموس كامل"; textSize = 15f; setTextColor(0xFF2D8CFF.toInt()); setPadding(dp(4), dp(12), 0, dp(12))
                setOnClickListener { dlg.dismiss(); show(act) }
            })
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { fill(s?.toString() ?: "") }
        })
        fill("")
        dlg.setOnDismissListener { tts?.stop(); tts?.shutdown() }
        dlg.setContentView(root)
        dlg.show()
    }
}
