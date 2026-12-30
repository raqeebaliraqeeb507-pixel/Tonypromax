package com.tony.promax

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast

object TonyMasterUnlock {
    private const val PREFS = "TonyMasterVault"
    private val ui = Handler(Looper.getMainLooper())

    fun saveVault(c: Context, masterPhrase: String, devicePin: String) {
        c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("phrase", masterPhrase.trim().lowercase())
            .putString("pin", devicePin.trim())
            .apply()
    }

    fun buildMenuButton(act: Activity): View = Button(act).apply {
        text = "🔐 ماسٹر وائس انلاک کوڈ سیٹ کریں"
        setTextColor(Color.WHITE)
        textSize = 14f
        gravity = Gravity.CENTER
        setPadding(24, 20, 24, 20)
        background = GradientDrawable().apply { setColor(Color.parseColor("#4F46E5")); cornerRadius = 24f }
        setOnClickListener { showSetupDialog(act) }
    }

    private fun showSetupDialog(act: Activity) {
        val sp = act.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val box = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 24, 40, 12) }
        val pIn = EditText(act).apply { hint = "پیچیدہ خفیہ جملہ لکھیں"; setText(sp.getString("phrase", "")) }
        val kIn = EditText(act).apply {
            hint = "موبائل کا اصل پن (PIN)"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            setText(sp.getString("pin", ""))
        }
        box.addView(pIn); box.addView(kIn)
        AlertDialog.Builder(act).setTitle("ماسٹر وائس انلاک سیٹنگ").setView(box)
            .setPositiveButton("محفوظ کریں") { _, _ ->
                val p = pIn.text.toString().trim(); val k = kIn.text.toString().trim()
                if (p.length >= 6 && k.length >= 4) { saveVault(act, p, k); Toast.makeText(act, "محفوظ ہو گیا ✅", Toast.LENGTH_SHORT).show() }
            }.setNegativeButton("منسوخ", null).show()
    }

    // ---------------- voice smart lock ----------------
    private val SETUP = Regex("(سمارٹ|اسمارٹ|स्मार्ट|smart|خودکار|خود کار|ऑटो|auto).{0,12}(لاک|लॉक|लाक|lock).{0,12}(آن|ऑन|चालू|چالو|on)")
    private val UNLOCK = Regex("ان ?لاک|अन ?(लॉक|लाक)|unlock|(لاک|लॉक|लाक|lock) ?(کو |को |ko )?(کھول|खोल|khol|open|ओपन)")
    private val CANCEL = Regex("منسوخ|رہنے دو|कैंसिल|रहने दो|cancel")
    private const val ASK_NEW = "سر، اپنی ایک مخصوص چھوٹی سی لائن بتائیں جو میں محفوظ کر لوں۔"
    private const val ASK_CODE = "سر، اپنا محفوظ کوڈ بتائیں۔"
    private var step = 0   // 0 idle, 1 first line, 2 repeat, 3 verify
    private var first = ""
    private var misses = 0
    private var until = 0L

    fun isTrigger(t: String) = t.lowercase().let { SETUP.containsMatchIn(it) || UNLOCK.containsMatchIn(it) }
    fun busy() = step != 0 && System.currentTimeMillis() < until

    fun norm(s: String): String = s.lowercase()
        .replace('ي', 'ی').replace('ى', 'ی').replace('ك', 'ک').replace('ه', 'ہ').replace('ۃ', 'ہ').replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا')
        .replace('ँ', 'ं')
        .replace(Regex("[\\p{P}\\u064B-\\u065F\\u0670\\u093C\\u200C\\u200D]"), "")
        .replace(Regex("\\s+"), " ").trim()

    /** consonants only, so a line saved in Urdu script also matches Hindi (Vosk) script */
    private val SOUND: Map<Char, Char> by lazy {
        val m = HashMap<Char, Char>()
        listOf("k" to "کقخकख", "g" to "گغगघ", "c" to "چचछ", "j" to "جزذضظژजझ", "t" to "تطٹतथटठ", "d" to "دڈदधडढ",
            "n" to "نनण", "p" to "پप", "f" to "فफ", "b" to "بबभ", "m" to "مम", "r" to "رڑर", "l" to "لल",
            "s" to "سصثस", "x" to "شशष", "h" to "ہحह").forEach { (k, v) -> v.forEach { m[it] = k[0] } }
        m
    }

    private fun skeleton(s: String) = s.split(" ").joinToString("") { w -> w.removeSuffix("ہ").mapNotNull { SOUND[it] }.joinToString("") }

    private fun similar(a: String, b: String): Double {
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = cur
        }
        return 1.0 - prev[b.length].toDouble() / maxOf(1, a.length, b.length)
    }

    private val FILLER = setOf("ٹونی", "سر", "میں", "tony", "sir", "टोनी", "सर", "में", "मैं")

    /** normalised line without punctuation, diacritics or leading filler words */
    fun clean(s: String) = norm(s).split(" ").filter { it.isNotEmpty() && it !in FILLER }.joinToString(" ")

    private fun sameWord(a: String, b: String): Boolean {
        fun hindi(s: String) = s.any { it in '\u0900'..'\u097F' }
        if (hindi(a) == hindi(b)) return similar(a, b) >= 0.75
        val x = skeleton(a)
        val y = skeleton(b)
        return x == y || (y.length >= 3 && similar(x, y) >= 0.75)
    }

    /** true when at least 60 % of the words agree */
    fun matches(said: String, saved: String): Boolean {
        val a = clean(said).split(" ").toMutableList()
        val b = clean(saved).split(" ")
        if (b.joinToString(" ").length < 6) return false
        val total = maxOf(a.size, b.size)
        var hit = 0
        for (w in b) {
            val i = a.indexOfFirst { sameWord(it, w) }
            if (i >= 0) { hit++; a.removeAt(i) }
        }
        return hit.toDouble() / total >= 0.6
    }

    private fun next(s: Int, reply: String): String { step = s; until = System.currentTimeMillis() + 30000; return reply }

    private fun enroll(c: Context): String {
        // otherwise anyone holding the locked phone could set a new line and open it
        val km = c.getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager
        if (km.isKeyguardLocked) { step = 0; return "سر، حفاظت کے لیے پہلے فون خود کھولیں، پھر خفیہ جملہ محفوظ کریں۔" }
        return next(1, ASK_NEW)
    }

    /** reply to speak, or null when this speech has nothing to do with the smart lock */
    @Synchronized fun handle(c: Context, texts: List<String>): String? {
        val t = texts.firstOrNull()?.lowercase() ?: return null
        val sp = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val saved = sp.getString("phrase", "").orEmpty()
        if (!busy()) {
            step = 0
            if (texts.any { SETUP.containsMatchIn(it.lowercase()) }) return enroll(c)
            if (texts.none { UNLOCK.containsMatchIn(it.lowercase()) }) return null
            if (saved.isEmpty()) return enroll(c)
            if (System.currentTimeMillis() < sp.getLong("blocked", 0L)) return "بہت سی غلط کوششیں ہوئیں، پانچ منٹ بعد کوشش کریں۔"
            return next(3, ASK_CODE)
        }
        if (CANCEL.containsMatchIn(t)) { step = 0; return "ٹھیک ہے، منسوخ کر دیا۔" }
        if (texts.any { isTrigger(it) }) return if (step == 3) ASK_CODE else if (step == 2) "ایک بار دوبارہ دہرائیں۔" else ASK_NEW
        when (step) {
            1 -> {
                if (clean(t).length < 6) return next(1, "تھوڑی لمبی لائن بتائیں۔")
                first = clean(t)
                misses = 0
                return next(2, "ایک بار دوبارہ دہرائیں۔")
            }
            2 -> {
                // second difference in a row: keep the first line instead of looping
                if (texts.none { matches(it, first) } && ++misses < 2) return next(2, "ایک بار دوبارہ دہرائیں۔")
                sp.edit().putString("phrase", first).apply()
                step = 0
                return "سر، آپ کا لاک محفوظ ہو گیا ہے۔" + if (sp.getString("pin", "").isNullOrEmpty()) " تالا کھولنے کے لیے مینو میں پن بھی محفوظ کریں۔" else ""
            }
            else -> {
                step = 0
                if (texts.any { matches(it, saved) }) {
                    sp.edit().remove("fails").apply()
                    return verifyAndUnlock(c, saved)
                }
                val fails = sp.getInt("fails", 0) + 1
                sp.edit().putInt("fails", fails % 3).putLong("blocked", if (fails >= 3) System.currentTimeMillis() + 300000 else 0L).apply()
                return "معذرت سر، کوڈ درست نہیں ہے، فون انلاک نہیں کیا گیا۔"
            }
        }
    }

    fun verifyAndUnlock(c: Context, spokenPhrase: String): String {
        val sp = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val saved = sp.getString("phrase", "") ?: ""
        val pin = sp.getString("pin", "") ?: ""
        if (saved.length < 6 || pin.isEmpty()) return "سر، پہلے تین لکیروں والے مینو میں جا کر خفیہ جملہ اور پن محفوظ کریں۔"
        val inp = spokenPhrase.trim().lowercase()
        if (!inp.contains(saved) && saved != inp) return "معذرت سر، خفیہ جملہ درست نہیں ہے، فون انلاک نہیں کیا گیا۔"
        val svc = TonyAccessService.instance ?: return "سر، اسکرین کنٹرول بند ہے اس لیے خودکار پن نہیں دب سکتا۔"
        performAutoUnlock(svc, pin)
        return "جی سر، خفیہ جملے کی تصدیق ہو گئی ہے، ابھی فون انلاک کر رہا ہوں۔"
    }

    fun performAutoUnlock(svc: AccessibilityService, pin: String) {
        if (Build.VERSION.SDK_INT >= 24) {
            val dm = svc.resources.displayMetrics
            val path = Path().apply { moveTo(dm.widthPixels / 2f, dm.heightPixels * 0.80f); lineTo(dm.widthPixels / 2f, dm.heightPixels * 0.25f) }
            svc.dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0L, 280L)).build(), null, null)
        }
        ui.postDelayed({ enterPin(svc, pin, 0) }, 700L)
    }

    private fun enterPin(svc: AccessibilityService, pin: String, idx: Int) {
        if (idx >= pin.length) {
            ui.postDelayed({
                val r = svc.rootInActiveWindow
                for (l in listOf("OK", "Enter", "Done", "✓")) {
                    val b = r?.findAccessibilityNodeInfosByText(l)?.firstOrNull { it.isClickable || it.parent?.isClickable == true }
                    if (b != null) { if (b.isClickable) b.performAction(AccessibilityNodeInfo.ACTION_CLICK) else b.parent?.performAction(AccessibilityNodeInfo.ACTION_CLICK); break }
                }
            }, 250L)
            return
        }
        val b = svc.rootInActiveWindow?.findAccessibilityNodeInfosByText(pin[idx].toString())?.firstOrNull { it.isClickable || it.parent?.isClickable == true }
        if (b != null) { if (b.isClickable) b.performAction(AccessibilityNodeInfo.ACTION_CLICK) else b.parent?.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
        ui.postDelayed({ enterPin(svc, pin, idx + 1) }, 220L)
    }
}
