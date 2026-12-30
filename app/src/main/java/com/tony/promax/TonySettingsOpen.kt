package com.tony.promax

import android.accessibilityservice.AccessibilityService
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.HandlerThread
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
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
        return PAGES.mapNotNull { p -> p.rx.find(raw)?.let { p.key to it.value.length } }.maxByOrNull { it.second }?.first ?: "settings"
    }

    private fun intents(ctx: Context, key: String): List<Intent> {
        val pkg = Uri.parse("package:" + ctx.packageName)
        fun a(s: String) = Intent(s)
        fun ap(s: String) = Intent(s, pkg)
        val list = ArrayList<Intent>()
        when (key) {
            "battery" -> list.add(a("android.intent.action.POWER_USAGE_SUMMARY"))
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
        val cmd = page.trim().lowercase()
        val generic = cmd == "settings" || cmd in ALL_KEYS
        val deep = !generic && SettingsMap.hasItem(c, page)     // a learned inner item, not the category screen
        fun start(list: List<Intent>) = list.any { i ->
            try { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true } catch (e: Exception) { false }
        }
        // 1. direct Android intent (last list entry is the main Settings screen, kept for the end)
        var ok = key != "settings" && !deep && start(intents(c, key).dropLast(1))
        if (!ok) {
            // 2. exact activity learned earlier
            if (SettingsMap.openSaved(c, cmd)) return "OK: سیٹنگ کھول دی ہے۔"
            // 3. last resort: walk the learned path with clicks and scrolling
            if (!generic) {
                SettingsMap.expect(cmd)
                SettingsMap.go(c, page, key == "settings")?.let { return it }
            }
            ok = start(intents(c, key))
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

    private val FILLER = "کی کا کے کو والی والا دو دیں کریں کرو ٹونی tony ki ka ko की का के को दो करो टोनी".split(" ").toSet()

    /** "open:<page>", "close" or null */
    fun detect(texts: List<String>): String? {
        for (x in texts) {
            val t = x.lowercase().replace(Regex("[\\p{P}\\u200c\\u200d]"), " ").replace(Regex("\\s+"), " ").trim()
            if (pendingClose && DONE.containsMatchIn(t)) return "close"
            val sw = SETW.containsMatchIn(t)
            val ov = OPENV.containsMatchIn(t)
            if (sw && CLOSEV.containsMatchIn(t) && !ov) return "close"
            if (ov) {
                if (sw) SettingsMap.titleIn(t)?.let { return "open:$it" }
                for (p in PAGES) if (p.rx.containsMatchIn(t) && p.key !in SKIP && (!(p.key in NEEDSET) || sw)) return "open:" + p.key
                if (sw) {
                    // keep the spoken name so the page can be remembered under it
                    val q = t.split(" ").filter { !SETW.containsMatchIn(it) && !OPENV.containsMatchIn(it) && it !in FILLER }.joinToString(" ")
                    return "open:" + if (q.length >= 3) q else "settings"
                }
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

/** Learns the Settings menu tree (book-style paths) into SQLite and walks it step by step. */
object SettingsMap {
    private const val SEP = " > "
    private const val ROOT = "Settings"
    private val ROOT_TITLES = setOf("settings", "سیٹنگز", "ترتیبات", "सेटिंग", "सेटिंग्स")
    /** final rows that are never clicked automatically */
    private val RISKY = Regex("reset|erase|delete|uninstall|deactivate|remove|ری سیٹ|مٹا|حذف|रीसेट|हटा|मिटा", RegexOption.IGNORE_CASE)
    private val worker by lazy { Handler(HandlerThread("tony-setmap").apply { start() }.looper) }
    @Volatile private var db: Db? = null
    @Volatile private var walking = false
    private var current: String? = null
    private var eventTitle: String? = null
    private var pending: Runnable? = null
    /** last directly launchable Settings activity, "package/class" */
    @Volatile private var lastActivity: String? = null
    @Volatile private var wanted: Pair<String, Long>? = null
    /** shared screens that would open the wrong page */
    private val SHARED = Regex("(SubSettings|Homepage\\w*|\\.Settings)$")

    private class Db(c: Context) : SQLiteOpenHelper(c, "tony_settings_map.db", null, 1) {
        override fun onCreate(d: SQLiteDatabase) {
            d.execSQL("CREATE TABLE nodes(id INTEGER PRIMARY KEY AUTOINCREMENT, parent_id INTEGER, title TEXT, depth INTEGER, full_path TEXT UNIQUE, component_name TEXT)")
        }
        override fun onOpen(d: SQLiteDatabase) { d.execSQL("CREATE TABLE IF NOT EXISTS shortcuts(cmd TEXT PRIMARY KEY, component_name TEXT)") }
        override fun onUpgrade(d: SQLiteDatabase, o: Int, n: Int) { }
    }

    private fun db(c: Context): Db = db ?: synchronized(this) { db ?: Db(c.applicationContext).also { db = it } }

    private fun paths(c: Context, where: String, vararg args: String): List<String> {
        val out = ArrayList<String>()
        db(c).readableDatabase.rawQuery("SELECT full_path FROM nodes WHERE $where ORDER BY depth, id", args).use { while (it.moveToNext()) out.add(it.getString(0)) }
        return out
    }

    private fun put(c: Context, path: String, component: String) {
        val parts = path.split(SEP)
        var parentId = 0L
        if (parts.size > 1) db(c).readableDatabase.rawQuery("SELECT id FROM nodes WHERE full_path=?", arrayOf(parts.dropLast(1).joinToString(SEP)))
            .use { if (it.moveToFirst()) parentId = it.getLong(0) }
        val v = ContentValues()
        v.put("parent_id", parentId); v.put("title", parts.last()); v.put("depth", parts.size - 1); v.put("full_path", path); v.put("component_name", component)
        db(c).writableDatabase.insertWithOnConflict("nodes", null, v, SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun hasItem(c: Context, q: String) = paths(c, "depth>=2 AND title=? COLLATE NOCASE", clean(q)).isNotEmpty()

    /** remember which command the next matching page belongs to */
    fun expect(cmd: String) { wanted = cmd to System.currentTimeMillis() + 60000L }

    private fun save(c: Context, cmd: String, component: String) {
        val v = ContentValues()
        v.put("cmd", cmd); v.put("component_name", component)
        db(c).writableDatabase.insertWithOnConflict("shortcuts", null, v, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun openSaved(c: Context, cmd: String): Boolean {
        val comp = db(c).readableDatabase.rawQuery("SELECT component_name FROM shortcuts WHERE cmd=?", arrayOf(cmd))
            .use { if (it.moveToFirst()) it.getString(0) else null } ?: return false
        return try {
            c.startActivity(Intent().setClassName(comp.substringBefore("/"), comp.substringAfter("/")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            true
        } catch (e: Exception) {
            db(c).writableDatabase.delete("shortcuts", "cmd=?", arrayOf(cmd))     // stale after an update
            false
        }
    }

    private fun remember(svc: AccessibilityService, pkg: String, cls: String) {
        val info = try { svc.packageManager.getActivityInfo(android.content.ComponentName(pkg, cls), 0) }
            catch (e: Exception) { return }     // a dialog or view, not an activity
        lastActivity = if (info.exported && info.permission == null && !SHARED.containsMatchIn(cls)) "$pkg/$cls" else null
    }

    // ---------------- passive learning ----------------
    fun onEvent(svc: AccessibilityService, e: AccessibilityEvent) {
        val pkg = e.packageName?.toString() ?: return
        if (!pkg.contains("settings", true)) return
        val state = e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        if (state) remember(svc, pkg, e.className?.toString().orEmpty())
        if (walking) return
        val text = if (state) e.text.firstOrNull()?.toString() else null
        val comp = if (state) pkg + "/" + (e.className ?: "") else pkg
        worker.post {
            if (text != null) eventTitle = text
            pending?.let { worker.removeCallbacks(it) }
            val r = Runnable { try { scan(svc, comp) } catch (x: Exception) { } }
            pending = r
            worker.postDelayed(r, 700L)
        }
    }

    private fun all(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        out.add(root)
        var i = 0
        while (i < out.size && out.size < 600) {
            val n = out[i++]
            for (k in 0 until n.childCount) n.getChild(k)?.let { out.add(it) }
        }
        return out
    }

    private fun clean(s: CharSequence?) = s?.toString()?.replace(">", "›")?.replace("\n", " ")?.trim().orEmpty()

    /** clickable row around a title, or null for headers */
    private fun row(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var x: AccessibilityNodeInfo? = n
        var d = 0
        while (x != null && d < 4) { if (x.isClickable) return x; x = x.parent; d++ }
        return null
    }

    private fun items(root: AccessibilityNodeInfo): List<Pair<String, AccessibilityNodeInfo>> =
        all(root).filter { it.viewIdResourceName?.endsWith(":id/title") == true }
            .mapNotNull { n -> val t = clean(n.text); val r = row(n); if (t.isEmpty() || r == null) null else t to r }

    private fun pageTitle(root: AccessibilityNodeInfo): String {
        for (n in all(root)) {
            val id = n.viewIdResourceName.orEmpty()
            if (id.endsWith("collapsing_toolbar") || id.endsWith(":id/action_bar")) {
                val t = clean(n.contentDescription).ifEmpty { all(n).map { clean(it.text) }.firstOrNull { it.isNotEmpty() }.orEmpty() }
                if (t.isNotEmpty()) return t
            }
        }
        return clean(eventTitle)
    }

    private fun scan(svc: AccessibilityService, component: String) {
        val root = svc.rootInActiveWindow ?: return
        if (root.packageName?.toString()?.contains("settings", true) != true) return
        val title = pageTitle(root)
        val isRoot = title.lowercase() in ROOT_TITLES || component.contains("Homepage", true)
        val cur = current?.split(SEP)
        val path: String? = when {
            isRoot -> ROOT
            title.isEmpty() -> null
            cur != null && cur.last().equals(title, true) -> current
            else -> {
                val child = current?.let { paths(svc, "full_path=?", it + SEP + title).firstOrNull() }
                val up = cur?.indexOfLast { it.equals(title, true) } ?: -1
                child ?: if (up >= 0) cur!!.take(up + 1).joinToString(SEP) else paths(svc, "title=? COLLATE NOCASE", title).singleOrNull()
            }
        }
        current = path
        wanted?.let { (cmd, until) ->
            val t = title.lowercase()
            val comp = lastActivity
            if (comp != null && System.currentTimeMillis() < until && (t == cmd || (t.length >= 4 && cmd.contains(t)))) { save(svc, cmd, comp); wanted = null }
        }
        if (path == null) return    // parent unknown: better to skip than to store a wrong path
        put(svc, path, component)
        for ((t, _) in items(root)) put(svc, path + SEP + t, "")
    }

    // ---------------- search and walk ----------------
    fun titleIn(text: String): String? {
        val d = db ?: return null
        var best: String? = null
        d.readableDatabase.rawQuery("SELECT DISTINCT title FROM nodes WHERE depth>0 AND length(title)>=4", null).use {
            while (it.moveToNext()) { val t = it.getString(0); if (text.contains(t.lowercase()) && t.length > (best?.length ?: 0)) best = t }
        }
        return best
    }

    /** null when the map does not know this item */
    fun go(c: Context, query: String, partial: Boolean): String? {
        val q = clean(query)
        if (q.length < 3 || TonyAccessService.instance == null) return null
        var path = paths(c, "depth>=? AND title=? COLLATE NOCASE", if (partial) "1" else "2", q).firstOrNull()
        if (path == null && partial) path = paths(c, "depth>0 AND instr(lower(title), lower(?))>0", q).firstOrNull()
        val target = path ?: return null
        if (walking) return "OK: ابھی پچھلا راستہ چل رہا ہے۔"
        walking = true
        worker.post { try { walk(c.applicationContext, target.split(SEP)) } catch (e: Exception) { } finally { walking = false; current = null } }
        return "OK: راستہ: $target، وہاں لے جا رہا ہوں۔"
    }

    /** finds a row by title, scrolling down the page when needed */
    private fun find(svc: AccessibilityService, title: String, seen: MutableSet<String>): AccessibilityNodeInfo? {
        var lastSize = -1
        for (i in 0 until 12) {
            val root = svc.rootInActiveWindow ?: return null
            val list = items(root)
            list.firstOrNull { it.first.equals(title, true) }?.let { return it.second }
            list.forEach { seen.add(it.first) }
            val sc = all(root).firstOrNull { it.isScrollable } ?: return null
            if (!sc.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) || (i > 1 && seen.size == lastSize)) return null
            lastSize = seen.size
            Thread.sleep(600)
        }
        return null
    }

    private fun walk(c: Context, parts: List<String>) {
        c.startActivity(Intent("android.settings.SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        Thread.sleep(1200)
        for (i in 1 until parts.size) {
            val svc = TonyAccessService.instance ?: return
            val seen = LinkedHashSet<String>()
            val r = find(svc, parts[i], seen)
            if (r == null) {
                if (seen.isNotEmpty()) refresh(c, parts.take(i).joinToString(SEP), seen)
                return say(c, "'${parts[i]}' نہیں ملا، اس شاخ کو اپ ڈیٹ کر دیا ہے")
            }
            val last = i == parts.size - 1
            // the final switch or destructive row is left for the user to press
            if (last && (RISKY.containsMatchIn(parts[i]) || all(r).any { it.isCheckable })) return say(c, "'${parts[i]}' سامنے ہے، خود دبائیں")
            if (last) lastActivity = null
            if (!r.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return say(c, "'${parts[i]}' پر کلک نہیں ہو سکا")
            Thread.sleep(1000)
        }
        // target reached: next time open it in one step
        val cmd = wanted?.first
        val comp = lastActivity
        if (cmd != null && comp != null) { save(c, cmd, comp); wanted = null }
    }

    /** replaces only this branch: drops children no longer on the page, adds new ones */
    private fun refresh(c: Context, parent: String, seen: Set<String>) {
        for (p in paths(c, "substr(full_path,1,?)=?", (parent + SEP).length.toString(), parent + SEP)) {
            if (p.removePrefix(parent + SEP).substringBefore(SEP) !in seen) db(c).writableDatabase.delete("nodes", "full_path=?", arrayOf(p))
        }
        seen.forEach { put(c, parent + SEP + it, "") }
    }

    private fun say(c: Context, m: String) {
        Handler(Looper.getMainLooper()).post { Toast.makeText(c, m, Toast.LENGTH_LONG).show() }
    }
}
