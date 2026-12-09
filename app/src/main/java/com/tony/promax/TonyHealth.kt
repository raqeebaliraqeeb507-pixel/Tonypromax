package com.tony.promax

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

/** Live "feature_status": lists Tony's functions and says which work and, if not, which permission/service is off. */
object TonyHealth {
    private class Fn(val name: String, val keys: List<String>, val check: (Context) -> List<String>)

    private fun p(c: Context, perm: String, label: String): String? =
        if (c.checkSelfPermission(perm) == android.content.pm.PackageManager.PERMISSION_GRANTED) null else label
    private fun pref(c: Context, k: String, d: Boolean) = c.getSharedPreferences("TonyPrefs", Context.MODE_PRIVATE).getBoolean(k, d)
    private fun notifListener(c: Context) =
        (Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners") ?: "").contains(c.packageName)

    /** problems for the call announcer (also used by the drawer switch) */
    fun callProblems(c: Context): List<String> = listOfNotNull(
        p(c, Manifest.permission.READ_PHONE_STATE, "فون کی اجازت بند ہے"),
        p(c, Manifest.permission.ANSWER_PHONE_CALLS, "کال اٹھانے کی اجازت بند ہے"),
        p(c, Manifest.permission.READ_CONTACTS, "رابطوں کی اجازت بند ہے (نام نہیں بتا سکے گا)"),
        p(c, Manifest.permission.RECORD_AUDIO, "مائیک کی اجازت بند ہے")
    )

    fun callMissingPerms(c: Context): Array<String> = arrayOf(
        Manifest.permission.READ_PHONE_STATE, Manifest.permission.ANSWER_PHONE_CALLS,
        Manifest.permission.READ_CONTACTS, Manifest.permission.RECORD_AUDIO
    ).filter { c.checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED }.toTypedArray()

    private val FNS: List<Fn> = listOf(
        Fn("کال کا اعلان", listOf("call", "کال", "کॉल", "announce", "اعلان", "ऐलान")) { c ->
            listOfNotNull(if (pref(c, "call_announce", true)) null else "مینو میں کال اعلان کا سوئچ بند ہے") + callProblems(c) },
        Fn("SMS بھیجنا", listOf("sms", "message", "پیغام", "میسج", "मैसेज")) { c ->
            listOfNotNull(p(c, Manifest.permission.SEND_SMS, "SMS بھیجنے کی اجازت بند ہے"), p(c, Manifest.permission.READ_CONTACTS, "رابطوں کی اجازت بند ہے")) },
        Fn("پیکج اور بیلنس مانیٹر", listOf("sim", "package", "پیکج", "balance", "بیلنس", "ڈیٹا", "data", "load", "لوڈ")) { c ->
            listOfNotNull(p(c, Manifest.permission.RECEIVE_SMS, "SMS وصول کرنے کی اجازت بند ہے"), p(c, Manifest.permission.READ_SMS, "SMS پڑھنے کی اجازت بند ہے")) },
        Fn("اسکرین دیکھنا اور کنٹرول", listOf("screen", "اسکرین", "سکرین", "स्क्रीन", "access", "ایکسیس", "control", "کنٹرول", "whatsapp", "واٹس")) { c ->
            if (TonyAccessService.instance != null || TonyAccessCtl.canWrite(c)) emptyList()
            else listOf("ایکسیسبلٹی بند ہے اور خود آن کرنے والی ADB اجازت (WRITE_SECURE_SETTINGS) بھی نہیں دی گئی") },
        Fn("نوٹیفکیشن پڑھنا", listOf("notification", "نوٹیفکیشن", "नोटिफिकेशन")) { c ->
            listOfNotNull(if (notifListener(c)) null else "نوٹیفکیشن ایکسیس بند ہے") },
        Fn("مائیک اور آواز سننا", listOf("mic", "مائیک", "voice", "آواز", "listen", "سننا", "live", "لائیو")) { c ->
            listOfNotNull(p(c, Manifest.permission.RECORD_AUDIO, "مائیک کی اجازت بند ہے")) },
        Fn("کیمرہ اور دیکھنا", listOf("camera", "کیمرہ", "vision", "torch", "ٹارچ")) { c ->
            listOfNotNull(p(c, Manifest.permission.CAMERA, "کیمرے کی اجازت بند ہے")) },
        Fn("سسٹم سیٹنگز بدلنا", listOf("system", "سسٹم", "brightness", "چمک", "settings", "سیٹنگ")) { c ->
            listOfNotNull(if (Settings.System.canWrite(c)) null else "سسٹم سیٹنگ بدلنے کی اجازت بند ہے") },
        Fn("ڈسٹرب نہ کریں اور آواز", listOf("dnd", "disturb", "ڈسٹرب", "volume", "ساؤنڈ", "silent", "سائلنٹ")) { c ->
            val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            listOfNotNull(if (nm.isNotificationPolicyAccessGranted) null else "ڈسٹرب نہ کریں کی رسائی بند ہے") },
        Fn("اسکرین پر بلبلہ", listOf("bubble", "بلبلہ", "overlay", "اوورلے")) { c ->
            listOfNotNull(if (Settings.canDrawOverlays(c)) null else "دوسری ایپس کے اوپر دکھانے کی اجازت بند ہے") },
        Fn("پس منظر میں چلتے رہنا", listOf("battery", "بیٹری", "background", "پس منظر", "alive")) { c ->
            val pm = c.getSystemService(Context.POWER_SERVICE) as PowerManager
            listOfNotNull(if (pm.isIgnoringBatteryOptimizations(c.packageName)) null else "بیٹری پر پابندی لگی ہے، Unrestricted کر دیں") },
        Fn("ٹونی کے نوٹیفکیشن", listOf("post", "alert", "الرٹ")) { c ->
            if (Build.VERSION.SDK_INT >= 33) listOfNotNull(p(c, "android.permission.POST_NOTIFICATIONS", "نوٹیفکیشن دکھانے کی اجازت بند ہے")) else emptyList() },
        Fn("سیٹنگ کھولنا", listOf("open", "کھولنا", "کھول")) { _ -> emptyList() }
    )

    fun report(c: Context, name: String): String {
        val q = name.trim().lowercase()
        val sel = if (q.isEmpty() || q == "all" || q == "list") FNS else FNS.filter { f -> f.name.lowercase().contains(q) || q.contains(f.name.lowercase()) || f.keys.any { q.contains(it.lowercase()) } }
        if (sel.isEmpty()) return "NOT_FOUND: یہ نام میری فہرست میں نہیں۔ فہرست: " + FNS.joinToString("، ") { it.name }
        val sb = StringBuilder()
        var bad = 0
        for (f in sel) {
            val pr = try { f.check(c) } catch (e: Exception) { listOf("جانچ نہیں ہو سکی") }
            if (pr.isEmpty()) sb.append(f.name).append(": ٹھیک ہے۔ ") else { bad++; sb.append(f.name).append(": مسئلہ — ").append(pr.joinToString("، ")).append("۔ ") }
        }
        sb.append("(کل ").append(sel.size).append("، مسئلے والے ").append(bad).append("۔ یہ جانچ صرف اجازتیں اور سروسز دیکھتی ہے؛ کوڈ یا بلڈ کی غلطی ایپ کے اندر سے نظر نہیں آتی۔)")
        return sb.toString()
    }
}
