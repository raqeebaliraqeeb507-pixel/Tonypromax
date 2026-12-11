package com.tony.promax

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper

/**
 * Opens ANY Android settings page for Tony (voice command, or the open_settings Live tool).
 * Android itself still decides who may flip a switch: Tony opens the right screen and tells you what to turn on.
 * Security-type pages are closed again when you say "ہو گیا", or automatically after 2 minutes.
 */
object TonySettingsOpen {
    private val ui = Handler(Looper.getMainLooper())
    @Volatile private var pendingClose = false
    private var closeRun: Runnable? = null
    private const val AUTO_CLOSE_MS = 120000L

    private class P(val rx: Regex, val key: String)
    private val PAGES = listOf(
        P(Regex("(system|سسٹم|सिस्टम)"), "system"),
        P(Regex("(developer|ڈویلپر|डेवलपर)"), "developer"),
        P(Regex("(battery|بیٹری|बैटरी)"), "battery"),
        P(Regex("(hotspot|ہاٹ\\s*اسپاٹ|हॉटस्पॉट)"), "hotspot"),
        P(Regex("(vpn|وی\\s*پی\\s*این|वीपीएन)"), "vpn"),
        P(Regex("(biometric|fingerprint|فنگربرنٹ|فنگر\\s*پرنٹ|فیس\\s*لاک)"), "security"),
        P(Regex("(notification\\s*(access|listener)|نوٹیفکیشن\\s*(ایکسیس|رسائی|لسنر)|नोटिफिकेशन\\s*(एक्सेस|लिसनर))"), "notification_access"),
        P(Regex("(accessib|ایکسیسبل|ایکسیس\\s*ایبل|एक्सेसिब)"), "accessibility"),
        P(Regex("(overlay|draw\\s*over|display\\s*over|اوپر\\s*دکھ|ओवरले|ऊपर\\s*दिख)"), "overlay"),
        P(Regex("(write\\s*settings|modify\\s*system|سسٹم\\s*سیٹنگ\\s*میں\\s*تبدیل)"), "write_settings"),
        P(Regex("(usage\\s*(access|data)|یوزیج|यूसेज)"), "usage_access"),
        P(Regex("(unknown\\s*(apps|sources)|install\\s*unknown|نامعلوم\\s*(ایپ|ذرائع)|अज्ञात)"), "install_unknown"),
        P(Regex("(battery\\s*optim|بیٹری\\s*آپٹیم|बैटरी\\s*ऑप्टिम)"), "battery_optimization"),
        P(Regex("(battery\\s*saver|بیٹری\\s*سیور|बैटरी\\s*सेवर)"), "battery_saver"),
        P(Regex("(device\\s*admin|ڈیوائس\\s*ایڈمن|डिवाइस\\s*एडमिन)"), "device_admin"),
        P(Regex("(developer|ڈیولپر|डेवलपर)"), "developer"),
        P(Regex("(security|سیکیورٹی|سکیورٹی|सिक्योरिटी|सुरक्षा)"), "security"),
        P(Regex("(privacy|پرائیویسی|प्राइवेसी)"), "privacy"),
        P(Regex("(app\\s*info|app\\s*details|restricted\\s*setting|ایپ\\s*انفو|ऐप\\s*इन्फो)"), "app_details"),
        P(Regex("(do\\s*not\\s*disturb|\\bdnd\\b|ڈسٹرب|डिस्टर्ब)"), "dnd_access"),
        P(Regex("(all\\s*files|فائلز\\s*ایکسیس|सभी\\s*फाइल)"), "all_files"),
        P(Regex("(exact\\s*alarm|ایگزیکٹ\\s*الارم)"), "exact_alarm"),
        P(Regex("(hotspot|ہاٹ\\s*اسپاٹ|हॉटस्पॉट|tether)"), "hotspot"),
        P(Regex("(airplane|flight\\s*mode|ہوائی\\s*جہاز|एयरप्लेन)"), "airplane"),
        P(Regex("(\\bnfc\\b)"), "nfc"),
        P(Regex("(\\bvpn\\b)"), "vpn"),
        P(Regex("(location|لوکیشن|लोकेशन)"), "location"),
        P(Regex("(default\\s*apps?|ڈیفالٹ\\s*ایپ|डिफ़ॉल्ट\\s*ऐप|डिफॉल्ट\\s*ऐप)"), "default_apps"),
        P(Regex("(all\\s*apps|تمام\\s*ایپس|सभी\\s*ऐप)"), "all_apps"),
        P(Regex("(voice\\s*input|وائس\\s*ان\\s*پٹ)"), "voice_input"),
        P(Regex("(\\btts\\b|text\\s*to\\s*speech|ٹی\\s*ٹی\\s*ایس)"), "tts"),
        P(Regex("(language|زبان|भाषा)"), "language"),
        P(Regex("(date\\s*(and|&)?\\s*time|تاریخ\\s*اور\\s*وقت|तारीख)"), "date"),
        P(Regex("(storage|اسٹوریج|स्टोरेज)"), "storage"),
        P(Regex("(about\\s*phone|device\\s*info|فون\\s*کے\\s*بارے|फोन\\s*के\\s*बारे)"), "about"),
        P(Regex("(\\bcast\\b|کاسٹ)"), "cast"),
        P(Regex("(display|ڈسپلے|डिस्प्ले|brightness)"), "display"),
        P(Regex("(\\bsound\\b|ساؤنڈ|साउंड)"), "sound"),
        P(Regex("(mobile\\s*data|data\\s*usage|موبائل\\s*ڈیٹا|मोबाइल\\s*डेटा)"), "mobile_data"),
        P(Regex("(wi-?fi|وائی\\s*فائی|वाई-?फाई)"), "wifi"),
        P(Regex("(bluetooth|بلوٹوتھ|ब्लूटूथ)"), "bluetooth")
    )
    private val ALL_KEYS: Set<String> = PAGES.map { it.key }.toSet() + setOf("settings")
    private val SENSITIVE = setOf("security", "device_admin", "install_unknown", "accessibility", "notification_access", "overlay",
        "write_settings", "usage_access", "developer", "privacy", "vpn", "dnd_access", "app_details", "all_files", "battery_optimization", "exact_alarm")
    private val LABEL = mapOf(
        "settings" to "سیٹنگز", "wifi" to "وائی فائی", "bluetooth" to "بلوٹوتھ", "mobile_data" to "موبائل ڈیٹا", "airplane" to "ہوائی جہاز موڈ",
        "hotspot" to "ہاٹ اسپاٹ", "nfc" to "این ایف سی", "location" to "لوکیشن", "display" to "ڈسپلے", "sound" to "ساؤنڈ",
        "dnd_access" to "ڈسٹرب نہ کریں کی رسائی", "battery_saver" to "بیٹری سیور", "battery_optimization" to "بیٹری آپٹیمائزیشن",
        "accessibility" to "ایکسیسبلٹی", "notification_access" to "نوٹیفکیشن کی رسائی", "overlay" to "دوسری ایپس کے اوپر دکھانے کی اجازت",
        "write_settings" to "سسٹم سیٹنگ بدلنے کی اجازت", "usage_access" to "استعمال کی رسائی", "install_unknown" to "نامعلوم ایپس انسٹال کرنے کی اجازت",
        "app_details" to "ٹونی کی ایپ انفو", "all_apps" to "تمام ایپس", "default_apps" to "ڈیفالٹ ایپس", "voice_input" to "وائس ان پٹ",
        "tts" to "ٹیکسٹ ٹو اسپیچ", "language" to "زبان", "date" to "تاریخ اور وقت", "storage" to "اسٹوریج", "vpn" to "وی پی این",
        "privacy" to "پرائیویسی", "security" to "سیکیورٹی", "device_admin" to "ڈیوائس ایڈمن", "developer" to "ڈیولپر آپشنز",
        "about" to "فون کے بارے میں", "cast" to "کاسٹ", "exact_alarm" to "الارم کی اجازت", "all_files" to "تمام فائلوں کی رسائی"
    )

    private fun resolve(page: String): String {
        val raw = page.trim().lowercase()
        val k = raw.replace(' ', '_').replace('-', '_')
        if (k in ALL_KEYS) return k
        for (p in PAGES) if (p.rx.containsMatchIn(raw)) return p.key
        return "settings"
    }

    private fun intents(ctx: Context, key: String): List<Intent> {
        val pkg = Uri.parse("package:" + ctx.packageName)
        fun a(s: String) = Intent(s)
        fun ap(s: String) = Intent(s, pkg)
        val list = ArrayList<Intent>()
        when (key) {
            "wifi" -> list.add(a("android.settings.WIFI_SETTINGS"))
            "bluetooth" -> list.add(a("android.settings.BLUETOOTH_SETTINGS"))
            "mobile_data" -> { list.add(a("android.settings.DATA_USAGE_SETTINGS")); list.add(a("android.settings.DATA_ROAMING_SETTINGS")) }
            "airplane" -> list.add(a("android.settings.AIRPLANE_MODE_SETTINGS"))
            "hotspot" -> { list.add(Intent().setClassName("com.android.settings", "com.android.settings.TetherSettings")); list.add(a("android.settings.WIRELESS_SETTINGS")) }
            "nfc" -> list.add(a("android.settings.NFC_SETTINGS"))
            "location" -> list.add(a("android.settings.LOCATION_SOURCE_SETTINGS"))
            "display" -> list.add(a("android.settings.DISPLAY_SETTINGS"))
            "sound" -> list.add(a("android.settings.SOUND_SETTINGS"))
            "dnd_access" -> list.add(a("android.settings.NOTIFICATION_POLICY_ACCESS_SETTINGS"))
            "battery_saver" -> list.add(a("android.settings.BATTERY_SAVER_SETTINGS"))
            "battery_optimization" -> { list.add(a("android.settings.IGNORE_BATTERY_OPTIMIZATION_SETTINGS")); list.add(ap("android.settings.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS")) }
            "accessibility" -> list.add(a("android.settings.ACCESSIBILITY_SETTINGS"))
            "notification_access" -> list.add(a("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
            "overlay" -> { list.add(ap("android.settings.action.MANAGE_OVERLAY_PERMISSION")); list.add(a("android.settings.action.MANAGE_OVERLAY_PERMISSION")) }
            "write_settings" -> { list.add(ap("android.settings.action.MANAGE_WRITE_SETTINGS")); list.add(a("android.settings.action.MANAGE_WRITE_SETTINGS")) }
            "usage_access" -> list.add(a("android.settings.USAGE_ACCESS_SETTINGS"))
            "install_unknown" -> { list.add(ap("android.settings.MANAGE_UNKNOWN_APP_SOURCES")); list.add(a("android.settings.MANAGE_UNKNOWN_APP_SOURCES")) }
            "app_details" -> list.add(ap("android.settings.APPLICATION_DETAILS_SETTINGS"))
            "all_apps" -> list.add(a("android.settings.MANAGE_ALL_APPLICATIONS_SETTINGS"))
            "default_apps" -> list.add(a("android.settings.MANAGE_DEFAULT_APPS_SETTINGS"))
            "voice_input" -> list.add(a("android.settings.VOICE_INPUT_SETTINGS"))
            "tts" -> list.add(a("com.android.settings.TTS_SETTINGS"))
            "language" -> list.add(a("android.settings.LOCALE_SETTINGS"))
            "date" -> list.add(a("android.settings.DATE_SETTINGS"))
            "storage" -> list.add(a("android.settings.INTERNAL_STORAGE_SETTINGS"))
            "vpn" -> list.add(a("android.settings.VPN_SETTINGS"))
            "privacy" -> list.add(a("android.settings.PRIVACY_SETTINGS"))
            "security" -> list.add(a("android.settings.SECURITY_SETTINGS"))
            "device_admin" -> { list.add(Intent().setClassName("com.android.settings", "com.android.settings.DeviceAdminSettings")); list.add(a("android.settings.SECURITY_SETTINGS")) }
            "developer" -> list.add(a("android.settings.APPLICATION_DEVELOPMENT_SETTINGS"))
            "about" -> list.add(a("android.settings.DEVICE_INFO_SETTINGS"))
            "cast" -> list.add(a("android.settings.CAST_SETTINGS"))
            "exact_alarm" -> if (Build.VERSION.SDK_INT >= 31) list.add(ap("android.settings.REQUEST_SCHEDULE_EXACT_ALARM")) else list.add(ap("android.settings.APPLICATION_DETAILS_SETTINGS"))
            "all_files" -> { list.add(ap("android.settings.action.MANAGE_ALL_FILES_ACCESS_PERMISSION")); list.add(a("android.settings.action.MANAGE_ALL_FILES_ACCESS_PERMISSION")) }
        }
        list.add(a("android.settings.SETTINGS"))
        return list
    }

    /** opens the page; returns the Urdu sentence (starts with OK:) for the Live tool result */
    fun open(ctx: Context, page: String): String {
        val c = ctx.applicationContext
        val key = resolve(page)
        var ok = false
        for (i in intents(c, key)) {
            try { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); ok = true; break } catch (e: Exception) { }
        }
        if (!ok) return "ERROR: سیٹنگ کی اسکرین نہیں کھل سکی"
        val label = LABEL[key] ?: "سیٹنگز"
        if (key in SENSITIVE) {
            pendingClose = true
            closeRun?.let { ui.removeCallbacks(it) }
            val r = Runnable { if (pendingClose) close(c) }
            closeRun = r
            ui.postDelayed(r, AUTO_CLOSE_MS)
            return "OK: $label کھول دی ہے۔ مطلوبہ سوئچ آن کریں، کام ہو جائے تو 'ہو گیا' کہیں، میں اسکرین بند کر دوں گا۔"
        }
        return "OK: $label کھول دی ہے۔"
    }

    /** closes the settings screen (HOME via accessibility, else brings Tony to the front) */
    fun close(ctx: Context): String {
        val c = ctx.applicationContext
        pendingClose = false
        closeRun?.let { ui.removeCallbacks(it) }
        closeRun = null
        val svc = TonyAccessService.instance
        if (svc != null) {
            try { svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME); return "ٹھیک ہے، سیٹنگ کی اسکرین بند کر دی" } catch (e: Exception) { }
        }
        return try {
            c.startActivity(Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
            "ٹھیک ہے، سیٹنگ کی اسکرین بند کر دی"
        } catch (e: Exception) { "ERROR: اسکرین بند نہیں ہو سکی" }
    }

    // ---------------- voice command (normal mode / offline) ----------------
    private val SETW = Regex("(سیٹنگ|settings?|सेटिंग)")
    private val OPENV = Regex("(کھول|khol|खोल|ओपन|\\bopen\\b|دکھا|dikha|दिखा)")
    private val CLOSEV = Regex("(بند|\\bband\\b|बंद|\\bclose\\b|ہٹا)")
    private val DONE = Regex("(ہو\\s*گیا|ہوگیا|ho\\s*gaya|हो\\s*गया|\\bdone\\b)")
    private val SKIP = setOf("wifi", "bluetooth", "hotspot", "airplane", "mobile_data")
    private val NEEDSET = setOf("location", "display", "sound", "storage", "language", "date", "security", "privacy", "about", "cast", "tts", "default_apps", "all_apps", "voice_input", "nfc", "vpn")

    /** "open:<page>", "close" or null */
    fun detect(texts: List<String>): String? {
        for (x in texts) {
            val t = x.lowercase().replace(Regex("[\\p{P}\\u200c\\u200d]"), " ").replace(Regex("\\s+"), " ").trim()
            if (pendingClose && DONE.containsMatchIn(t)) return "close"
            val sw = SETW.containsMatchIn(t)
            val ov = OPENV.containsMatchIn(t)
            if (sw && CLOSEV.containsMatchIn(t) && !ov) return "close"
            if (ov) {
                for (p in PAGES) if (p.rx.containsMatchIn(t) && p.key !in SKIP && (!(p.key in NEEDSET) || sw)) return "open:" + p.key
                if (sw) return "open:settings"
            }
        }
        return null
    }

    /** spoken answer for a detect() result */
    fun run(ctx: Context, m: String): String =
        (if (m == "close") close(ctx) else open(ctx, m.removePrefix("open:"))).removePrefix("OK: ").removePrefix("ERROR: ")

    /** Scans all real settings screens on this phone brand so Tony knows exact paths */
    fun deviceSettingsMap(ctx: Context): String {
        val pm = ctx.packageManager
        val actions = listOf(
            "android.settings.SETTINGS", "android.settings.ACCESSIBILITY_SETTINGS",
            "android.settings.WIFI_SETTINGS", "android.settings.WIRELESS_SETTINGS",
            "android.settings.DATA_ROAMING_SETTINGS", "android.settings.NETWORK_OPERATOR_SETTINGS",
            "android.settings.BLUETOOTH_SETTINGS", "android.settings.APPLICATION_DEVELOPMENT_SETTINGS",
            "android.settings.BATTERY_SAVER_SETTINGS", "android.settings.IGNORE_BATTERY_OPTIMIZATION_SETTINGS",
            "android.settings.DISPLAY_SETTINGS", "android.settings.SOUND_SETTINGS",
            "android.settings.INTERNAL_STORAGE_SETTINGS", "android.settings.SECURITY_SETTINGS",
            "android.settings.PRIVACY_SETTINGS", "android.settings.LOCATION_SOURCE_SETTINGS",
            "android.settings.MANAGE_ALL_APPLICATIONS_SETTINGS", "android.settings.NOTIFICATION_LISTENER_SETTINGS",
            "android.settings.ACTION_MANAGE_OVERLAY_PERMISSION", "android.settings.VPN_SETTINGS",
            "android.settings.LOCALE_SETTINGS", "android.settings.DATE_SETTINGS", "android.settings.DEVICE_INFO_SETTINGS"
        )
        val okList = actions.filter { pm.resolveActivity(Intent(it), 0) != null }.map { it.substringAfterLast(".") }
        return "Brand: ${Build.MANUFACTURER} ${Build.MODEL} | Available Direct Screens: " + okList.joinToString(", ")
    }

    /** Silently checks internal settings in background and reports which setting caused the issue */
    fun auditProblem(ctx: Context, problem: String): String {
        val p = problem.lowercase()
        val cr = ctx.contentResolver
        val found = mutableListOf<String>()
        try {
            if (p.contains("net") || p.contains("internet") || p.contains("نیٹ") || p.contains("انٹرنیٹ") || p.contains("سلو")) {
                val dns = android.provider.Settings.Global.getString(cr, "private_dns_mode") ?: "off"
                val air = android.provider.Settings.Global.getInt(cr, android.provider.Settings.Global.AIRPLANE_MODE_ON, 0)
                val data = android.provider.Settings.Global.getInt(cr, "mobile_data", 1)
                if (air == 1) found.add("Airplane Mode آن ہے (سیٹنگ: wireless)")
                if (dns == "hostname") found.add("Private DNS کسٹم موڈ پر لگا ہے جو نیٹ روک سکتا ہے (سیٹنگ: network)")
                if (data == 0) found.add("Mobile Data بند ہے (سیٹنگ: mobile_data)")
            }
            if (p.contains("screen") || p.contains("display") || p.contains("بند") || p.contains("روشنی") || p.contains("اسکرین")) {
                val timeout = android.provider.Settings.System.getInt(cr, android.provider.Settings.System.SCREEN_OFF_TIMEOUT, 30000) / 1000
                found.add("Screen Timeout اس وقت ${timeout} سیکنڈ پر سیٹ ہے (سیٹنگ: display)")
            }
            if (p.contains("battery") || p.contains("چارج") || p.contains("بیٹری") || p.contains("بند ہو")) {
                val saver = android.provider.Settings.Global.getInt(cr, "low_power", 0)
                if (saver == 1) found.add("Battery Saver آن ہے جو بیک گراؤنڈ ایپس روک رہا ہے (سیٹنگ: battery)")
            }
            if (!TonyAccessCtl.canWrite(ctx)) {
                found.add("WRITE_SECURE_SETTINGS کی اجازت بند ہے (سیٹنگ: accessibility / developer)")
            }
        } catch (_: Exception) {}
        return if (found.isEmpty()) {
            "میں نے بیک گراؤنڈ میں آپ کے ${Build.MANUFACTURER} موبائل کی اندرونی سیٹنگز چیک کیں، بنیادی ویلیوز نارمل ہیں۔ بتائیں کون سی سیٹنگ کھولنی ہے؟"
        } else {
            "جی ہاں سر، میں نے بیک گراؤنڈ میں آپ کے ${Build.MANUFACTURER} موبائل کی سیٹنگز چیک کر لی ہیں اور مسئلہ پکڑا گیا ہے: " + found.joinToString(" ؛ ") + " — آپ کہیں تو میں سیدھا اس کا اندرونی صفحہ اوپن کر کے دکھا دوں؟"
        }
    }

}
