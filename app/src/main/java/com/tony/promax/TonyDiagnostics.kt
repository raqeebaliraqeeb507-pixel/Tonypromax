package com.tony.promax

import android.content.Context
import android.content.pm.PackageManager
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object TonyDiagnostics {
    private const val PREF = "TonyDiagPrefs"
    private const val KEY_LOGS = "module_errors"

    fun logIssue(ctx: Context, module: String, reason: String, fixHint: String = "") {
        try {
            val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            val arr = JSONArray(sp.getString(KEY_LOGS, "[]") ?: "[]")
            val next = JSONArray()
            val time = SimpleDateFormat("hh:mm a, dd MMM", Locale.ENGLISH).format(Date())
            val obj = JSONObject()
                .put("module", module)
                .put("reason", reason)
                .put("fix", fixHint)
                .put("time", time)
            next.put(obj)
            for (i in 0 until minOf(arr.length(), 14)) {
                val old = arr.optJSONObject(i) ?: continue
                if (old.optString("module") != module) next.put(old)
            }
            sp.edit().putString(KEY_LOGS, next.toString()).apply()
        } catch (_: Exception) {}
    }

    fun clearIssue(ctx: Context, module: String) {
        try {
            val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            val arr = JSONArray(sp.getString(KEY_LOGS, "[]") ?: "[]")
            val next = JSONArray()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (obj.optString("module") != module) next.put(obj)
            }
            sp.edit().putString(KEY_LOGS, next.toString()).apply()
        } catch (_: Exception) {}
    }

    fun reportUrdu(ctx: Context): String {
        val issues = mutableListOf<String>()
        // Live permission & service checks
        if (!TonyAccessCtl.canWrite(ctx)) {
            issues.add("1. آٹو اسکرین کنٹرول (Accessibility Auto-Toggle): کوڈ موجود ہے لیکن WRITE_SECURE_SETTINGS کی اجازت نہیں ملی۔ حل: Termux یا ADB سے 'adb shell pm grant com.tony.promax android.permission.WRITE_SECURE_SETTINGS' چلائیں۔")
        }
        if (ctx.checkSelfPermission(android.Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            issues.add("2. پسِ پردہ SMS بھیجنا: فیچر موجود ہے لیکن SEND_SMS کی اجازت بند ہے۔ ایپ کی Settings > Permissions میں جا کر SMS آن کریں۔")
        }
        if (ctx.checkSelfPermission(android.Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED ||
            ctx.checkSelfPermission(android.Manifest.permission.RECEIVE_SMS) != PackageManager.PERMISSION_GRANTED) {
            issues.add("3. سم پیکج اور لوڈ الرٹ (0.5s): کوڈ موجود ہے لیکن READ_SMS یا RECEIVE_SMS کی اجازت نہیں ہے۔")
        }

        // Check saved runtime/update failures
        try {
            val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            val arr = JSONArray(sp.getString(KEY_LOGS, "[]") ?: "[]")
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val mod = o.optString("module")
                val rsn = o.optString("reason")
                val fix = o.optString("fix")
                val tm = o.optString("time")
                issues.add("• ماڈیول '$mod' ($tm): یہ فیچر موجود ہے لیکن اس وجہ سے نہیں چل رہا -> $rsn ${if (fix.isNotEmpty()) "| حل: $fix" else ""}")
            }
        } catch (_: Exception) {}

        return if (issues.isEmpty()) {
            "سر، ٹونی پرو میکس کے تمام فیچرز اور اپڈیٹس بالکل ٹھیک کام کر رہے ہیں، کوئی رکاوٹ یا ایرر نہیں ملا۔"
        } else {
            "سر، آپ نے جو فیچرز یا کوڈ اپڈیٹ کیے تھے ان میں یہ مسائل پائے گئے ہیں:
" + issues.joinToString("
")
        }
    }
}
