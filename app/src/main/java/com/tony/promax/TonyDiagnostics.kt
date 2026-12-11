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
        if (TonyOffline.offline || TonyOffline.blockGoogle) {
            return "یہ اپڈیٹ اور تشخیصی رپورٹ صرف لائیو چارٹ (Live Mode) میں دستیاب ہے۔"
        }

        val todayStr = SimpleDateFormat("dd MMM yyyy (EEEE)", Locale.ENGLISH).format(Date())
        val sb = StringBuilder()
        sb.append("سر، آج کی تاریخ $todayStr ہے۔ پچھلے دنوں (آج، کل اور پرسوں) ٹونی پرو میکس میں آنے والی نئی اپڈیٹس کی تاریخ وار فہرست یہ ہے:\n")
        sb.append(TonyBuildUpdates.HISTORY).append("\n\n")
        sb.append("اس موبائل کی دستیاب ڈائریکٹ سیٹنگز کا نقشہ: ").append(TonySettingsOpen.deviceSettingsMap(ctx)).append("\n\n")

        val issues = mutableListOf<String>()
        val spMain = ctx.getSharedPreferences("TonyPrefs", Context.MODE_PRIVATE)
        if (spMain.getBoolean("live_mayra_on", false) && TonySweet.active()) {
            issues.add("• مائرہ آواز (TonyMayra): مائرہ آن ہے لیکن میٹھی آواز (Sweet Voice) بھی آن ہونے کی وجہ سے مائرہ دب گئی ہے۔ حل: سائیڈ مینو سے Sweet Voice بند کریں۔")
        }
        if (!TonyAccessCtl.canWrite(ctx)) {
            issues.add("• آٹو اسکرین کنٹرول: کوڈ موجود ہے لیکن WRITE_SECURE_SETTINGS کی اجازت نہیں ملی۔")
        }
        if (ctx.checkSelfPermission(android.Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            issues.add("• پسِ پردہ SMS بھیجنا: SEND_SMS کی اجازت بند ہے۔")
        }

        try {
            val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            val arr = JSONArray(sp.getString(KEY_LOGS, "[]") ?: "[]")
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val mod = o.optString("module")
                val rsn = o.optString("reason")
                val fix = o.optString("fix")
                val tm = o.optString("time")
                issues.add("• ماڈیول '$mod' ($tm): کام نہ کرنے کی وجہ -> $rsn ${if (fix.isNotEmpty()) "| حل: $fix" else ""}")
            }
        } catch (_: Exception) {}

        if (issues.isEmpty()) {
            sb.append("اس وقت تمام فیچرز اور اجازتیں بالکل ٹھیک کام کر رہی ہیں، کوئی ایرر یا رکاوٹ نہیں ملی۔")
        } else {
            sb.append("ان فیچرز میں یہ رکاوٹیں یا پرمیشن کے مسائل پائے گئے ہیں:\n")
            sb.append(issues.joinToString("\n"))
        }
        return sb.toString()
    }
}
