package com.tony.promax

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings

/**
 * Turns the Tony accessibility service ON/OFF by voice, without opening any screen.
 * Needs the one-time permission:  adb shell pm grant com.tony.promax android.permission.WRITE_SECURE_SETTINGS
 */
object TonyAccessCtl {
    private const val SVC = "com.tony.promax.TonyAccessService"
    const val GRANT_MSG = "سر، اس کے لیے ایک بار اجازت چاہیے۔ کمپیوٹر یا وائرلیس ڈیبگنگ سے یہ کمانڈ چلائیں: adb shell pm grant com.tony.promax android.permission.WRITE_SECURE_SETTINGS"

    private val SCREEN = Regex("(screen|اسکرین|سکرین|स्क्रीन|स्क्रिन)")
    private val LOOK = Regex("(dekh|देख|دیکھ|read|پڑھ|पढ़|पढ)")
    private val STOPW = Regex("(band|بند|बंद|बन्द|off|ruk|रुक|رک|stop|اسٹاپ|स्टॉप|hata|हटा|ہٹا)")

    /** true = turn on, false = turn off, null = not about this */
    fun detect(texts: List<String>): Boolean? {
        for (x in texts) {
            val t = x.lowercase().replace(Regex("[\\p{P}\\u200c\\u200d]"), " ").replace(Regex("\\s+"), " ").trim()
            if (!SCREEN.containsMatchIn(t) || !LOOK.containsMatchIn(t)) continue
            return !STOPW.containsMatchIn(t)
        }
        return null
    }

    fun canWrite(c: Context): Boolean =
        c.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED

    private fun entries(raw: String?): MutableList<String> {
        val out = ArrayList<String>()
        if (raw == null || raw == "null") return out
        for (e in raw.split(":")) if (e.isNotBlank()) out.add(e.trim())
        return out
    }

    private fun same(a: String, b: ComponentName): Boolean {
        val ca = ComponentName.unflattenFromString(a) ?: return false
        return ca.packageName == b.packageName && ca.className == b.className
    }

    fun isOn(c: Context): Boolean {
        val me = ComponentName(c.packageName, SVC)
        return entries(Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)).any { same(it, me) } &&
            Settings.Secure.getInt(c.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 1
    }

    /** returns the Urdu sentence to speak */
    fun set(c: Context, on: Boolean): String {
        if (!canWrite(c)) return GRANT_MSG
        return try {
            val cr = c.contentResolver
            val me = ComponentName(c.packageName, SVC)
            val list = entries(Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES))
            val has = list.any { same(it, me) }
            if (on) {
                if (!has) list.add(me.flattenToString())
                Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, list.joinToString(":"))
                Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
                "ٹھیک ہے، اسکرین دیکھنا شروع کر دیا"
            } else {
                val keep = list.filter { !same(it, me) }
                Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, keep.joinToString(":"))
                if (keep.isEmpty()) Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 0)
                "ٹھیک ہے، اسکرین دیکھنا بند کر دیا"
            }
        } catch (e: Exception) { "سر، ایکسیسبلٹی بدل نہیں سکا۔ اجازت دوبارہ دیں۔" }
    }
}
