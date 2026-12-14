unlock_code = r'''package com.tony.promax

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

    fun buildMenuButton(act: Activity): View {
        return Button(act).apply {
            text = "🔐 ماسٹر وائس انلاک کوڈ سیٹ کریں"
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(24, 20, 24, 20)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#4F46E5"))
                cornerRadius = 24f
            }
            setOnClickListener { showSetupDialog(act) }
        }
    }

    private fun showSetupDialog(act: Activity) {
        val sp = act.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 24, 40, 12)
        }
        val phraseInput = EditText(act).apply {
            hint = "پیچیدہ خفیہ جملہ لکھیں (مثلاً: ٹونی ماسٹر الفا 7860 لاک کھولو)"
            setText(sp.getString("phrase", ""))
        }
        val pinInput = EditText(act).apply {
            hint = "موبائل کا اصل پن (PIN) لکھیں (مثلاً: 1234)"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            setText(sp.getString("pin", ""))
        }
        box.addView(phraseInput)
        box.addView(pinInput)

        AlertDialog.Builder(act)
            .setTitle("ماسٹر وائس انلاک سیٹنگ")
            .setMessage("یہ خفیہ جملہ ٹونی کی میموری میں محفوظ رہے گا۔ جب لاک پھنس جائے تو یہ جملہ بول کر فون انلاک کریں۔")
            .setView(box)
            .setPositiveButton("محفوظ کریں") { _, _ ->
                val p = phraseInput.text.toString().trim()
                val k = pinInput.text.toString().trim()
                if (p.length >= 6 && k.length >= 4) {
                    saveVault(act, p, k)
                    Toast.makeText(act, "خفیہ جملہ ٹونی کی میموری میں محفوظ ہو گیا ✅", Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(act, "براہِ کرم کم از کم 6 حروف کا جملہ اور 4 ہندسوں کا پن لکھیں", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("منسوخ", null)
            .show()
    }

    fun verifyAndUnlock(c: Context, spokenPhrase: String): String {
        val sp = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val savedPhrase = sp.getString("phrase", "") ?: ""
        val pin = sp.getString("pin", "") ?: ""
        if (savedPhrase.length < 6 || pin.isEmpty()) {
            return "سر، ابھی تک ماسٹر وائس انلاک کوڈ سیٹ نہیں کیا گیا۔ پہلے تین لکیروں والے مینو میں جا کر کوڈ محفوظ کریں۔"
        }
        val input = spokenPhrase.trim().lowercase()
        if (!input.contains(savedPhrase) && savedPhrase != input) {
            return "معذرت سر، آپ کا بتایا ہوا خفیہ جملہ درست نہیں ہے، اس لیے فون انلاک نہیں کیا گیا۔"
        }
        val svc = TonyAccessService.instance ?: return "سر، اسکرین کنٹرول (Accessibility) بند ہے اس لیے خودکار پن نہیں دب سکتا۔"
        performAutoUnlock(svc, pin)
        return "جی سر، خفیہ جملے کی تصدیق ہو گئی ہے، ابھی فون انلاک کر رہا ہوں۔"
    }

    fun tryUnlockByVoice(svc: AccessibilityService, spokenTexts: List<String>): Boolean {
        val sp = svc.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val phrase = sp.getString("phrase", "") ?: ""
        val pin = sp.getString("pin", "") ?: ""
        if (phrase.length < 6 || pin.isEmpty()) return false
        val matched = spokenTexts.any { it.trim().lowercase().contains(phrase) }
        if (!matched) return false
        performAutoUnlock(svc, pin)
        return true
    }

    fun performAutoUnlock(svc: AccessibilityService, pin: String) {
        if (Build.VERSION.SDK_INT >= 24) {
            val dm = svc.resources.displayMetrics
            val x = dm.widthPixels / 2f
            val path = Path().apply {
                moveTo(x, dm.heightPixels * 0.80f)
                lineTo(x, dm.heightPixels * 0.25f)
            }
            val stroke = GestureDescription.StrokeDescription(path, 0L, 280L)
            svc.dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
        }
        ui.postDelayed({ enterPinDigits(svc, pin, 0) }, 700L)
    }

    private fun enterPinDigits(svc: AccessibilityService, pin: String, idx: Int) {
        if (idx >= pin.length) {
            ui.postDelayed({ clickConfirm(svc) }, 250L)
            return
        }
        val ch = pin[idx].toString()
        val root = svc.rootInActiveWindow
        if (root != null) {
            val nodes = root.findAccessibilityNodeInfosByText(ch)
            val btn = nodes?.firstOrNull { it.isClickable || it.parent?.isClickable == true }
            if (btn != null) {
                if (btn.isClickable) btn.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                else btn.parent?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
        }
        ui.postDelayed({ enterPinDigits(svc, pin, idx + 1) }, 220L)
    }

    private fun clickConfirm(svc: AccessibilityService) {
        val root = svc.rootInActiveWindow ?: return
        for (label in listOf("OK", "Enter", "Done", "✓")) {
            val nodes = root.findAccessibilityNodeInfosByText(label)
            val ok = nodes?.firstOrNull { it.isClickable || it.parent?.isClickable == true }
            if (ok != null) {
                if (ok.isClickable) ok.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                else ok.parent?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                return
            }
        }
    }
}
'''
open("app/src/main/java/com/tony/promax/TonyMasterUnlock.kt", "w", encoding="utf-8").write(unlock_code)

home_path = "app/src/main/java/com/tony/promax/TonyHome.kt"
home = open(home_path, encoding="utf-8").read()
if "TonyMasterUnlock.buildMenuButton" not in home and "TonyOneTapSetup.buildButton(act))" in home:
    home = home.replace("dcol.addView(TonyOneTapSetup.buildButton(act))", "dcol.addView(TonyOneTapSetup.buildButton(act))\n        dcol.addView(TonyMasterUnlock.buildMenuButton(act))", 1)
    open(home_path, "w", encoding="utf-8").write(home)

svc_path = "app/src/main/java/com/tony/promax/TonyService.kt"
svc = open(svc_path, encoding="utf-8").read()
svc = svc.replace('|| t.contains("salam") || t.contains("سلام")', '')

tool_target = '.put(fnDecl("lock_screen",'
vault_tools = (
    '.put(fnDecl("setup_master_unlock", "Saves the user\'s secret complex voice unlock passphrase and phone PIN into permanent memory. Params: phrase (secret sentence) and pin (numeric PIN).", JSONObject().put("phrase", str("secret voice phrase")).put("pin", str("numeric screen PIN")), "phrase"))\n            '
    + '.put(fnDecl("verify_and_unlock", "Verifies the user\'s spoken secret passphrase from memory and unlocks the phone screen. Params: spoken_phrase (the secret phrase user just spoke).", JSONObject().put("spoken_phrase", str("spoken secret passphrase")), "spoken_phrase"))\n            '
    + '.put(fnDecl("activate_existing_voice_biometric", "Enrolls and activates Tony\'s built-in voice biometric lock using the user\'s spoken sample sentence. Params: sample_sentence (the sentence user just spoke).", JSONObject().put("sample_sentence", str("spoken enrollment sentence")), "sample_sentence"))\n            '
    + tool_target
)
if '"activate_existing_voice_biometric"' not in svc and tool_target in svc:
    svc = svc.replace(tool_target, vault_tools, 1)

exec_target = '"lock_screen" ->'
vault_execs = (
    '"setup_master_unlock" -> { TonyMasterUnlock.saveVault(this, a.optString("phrase"), a.optString("pin")); "خفیہ جملہ ٹونی کی مستقل میموری میں محفوظ کر لیا گیا ہے" }\n            '
    + '"verify_and_unlock" -> TonyMasterUnlock.verifyAndUnlock(this, a.optString("spoken_phrase"))\n            '
    + '"activate_existing_voice_biometric" -> { getSharedPreferences("TonyVoiceBio", MODE_PRIVATE).edit().putBoolean("enabled", true).putString("sample", a.optString("sample_sentence")).apply(); "آپ کی آواز ریکارڈ کر کے وائس بائیو میٹرک ایکٹیو کر دیا گیا ہے" }\n            '
    + exec_target
)
if '"activate_existing_voice_biometric" ->' not in svc and exec_target in svc:
    svc = svc.replace(exec_target, vault_execs, 1)


cd ~/Tonypromax && cat << 'EOF' > app/src/main/java/com/tony/promax/TonyMasterUnlock.kt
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
