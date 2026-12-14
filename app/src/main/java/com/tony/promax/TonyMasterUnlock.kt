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
