#!/usr/bin/env python3
# Tony Pro Max: System control + Self-healing + Health watch.  Run from the repo root.
import os, re, subprocess, sys

BASE = "app/src/main/java/com/tony/promax/"
SVC = BASE + "TonyService.kt"
MAN = "app/src/main/AndroidManifest.xml"
for p in (SVC, MAN):
    if not os.path.exists(p):
        print("فائل نہیں ملی:", p, "— repo کے root فولڈر میں چلائیں"); sys.exit(1)

def rep(text, old, new, name):
    if old not in text:
        print("نہیں ملا:", name, "— کچھ نہیں بدلا"); sys.exit(1)
    return text.replace(old, new, 1)

def kt(parts):
    return "\n".join('        "' + x + '" +' for x in parts)

SYS = r'''package com.tony.promax

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

/** Settings control, diagnosis and self-healing. Power levels:
 *  - WRITE_SECURE_SETTINGS (one-time:  adb shell pm grant com.tony.promax android.permission.WRITE_SECURE_SETTINGS)
 *  - WRITE_SETTINGS        (one-time:  adb shell appops set com.tony.promax WRITE_SETTINGS allow)
 *  - Termux + adb loopback for radios (svc/cmd). Without it, Settings panels open and Tony clicks them with the screen tools. */
object TonySystem {
    private const val TERMUX = "com.termux"
    private const val ADB = "/data/data/com.termux/files/usr/bin/adb"
    private val BLOCK = listOf("lock_", "lockscreen", "device_provisioned", "user_setup_complete", "install_non_market", "package_verifier")
    private val SENSITIVE = listOf("usb_debugging", "developer_options")

    class Report {
        val issues = ArrayList<String>()
        val fixed = ArrayList<String>()
        val manual = ArrayList<String>()
        fun text(): String {
            if (issues.isEmpty() && fixed.isEmpty() && manual.isEmpty()) return "OK: کوئی مسئلہ نہیں ملا۔"
            val sb = StringBuilder()
            issues.forEach { sb.append("PROBLEM: ").append(it).append('\n') }
            fixed.forEach { sb.append("FIXED: ").append(it).append('\n') }
            manual.forEach { sb.append("TODO: ").append(it).append('\n') }
            return sb.toString().trim()
        }
    }

    // ---------- raw settings ----------
    private fun getRaw(ctx: Context, ns: String, key: String): String? = try {
        val cr = ctx.contentResolver
        when (ns) {
            "system" -> Settings.System.getString(cr, key)
            "global" -> Settings.Global.getString(cr, key)
            "secure" -> Settings.Secure.getString(cr, key)
            else -> null
        }
    } catch (e: Exception) { null }

    private fun gi(ctx: Context, ns: String, key: String): Int? = getRaw(ctx, ns, key)?.toIntOrNull()

    private fun putRaw(ctx: Context, ns: String, key: String, value: String): String? {
        if (BLOCK.any { key.startsWith(it) }) return "BLOCKED: $key محفوظ سیٹنگ ہے، تبدیل نہیں کروں گا۔"
        return try {
            val cr = ctx.contentResolver
            val ok = when (ns) {
                "system" -> {
                    if (!Settings.System.canWrite(ctx)) {
                        try { ctx.startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + ctx.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { }
                        return "NEED: Modify system settings کی اجازت دیں (اسکرین کھول دی ہے) یا adb shell appops set ${ctx.packageName} WRITE_SETTINGS allow"
                    }
                    Settings.System.putString(cr, key, value)
                }
                "global" -> Settings.Global.putString(cr, key, value)
                "secure" -> Settings.Secure.putString(cr, key, value)
                else -> return "UNKNOWN namespace: $ns"
            }
            if (ok) null else "FAILED: $ns/$key نہیں بدلا"
        } catch (e: SecurityException) {
            "NEED: WRITE_SECURE_SETTINGS چاہیے۔ ایک بار چلائیں: adb shell pm grant ${ctx.packageName} android.permission.WRITE_SECURE_SETTINGS"
        } catch (e: Exception) { "FAILED: " + e.message }
    }

    private fun done(err: String?, ok: String) = err ?: ("DONE: $ok")

    // ---------- Termux / adb loopback ----------
    private fun termuxReady(ctx: Context): Boolean =
        ctx.packageManager.getLaunchIntentForPackage(TERMUX) != null &&
            ctx.checkSelfPermission("com.termux.permission.RUN_COMMAND") == PackageManager.PERMISSION_GRANTED

    fun termux(ctx: Context, shellCmd: String): Boolean = try {
        val i = Intent("com.termux.RUN_COMMAND").apply {
            setClassName(TERMUX, "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/sh")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-c", shellCmd))
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
        }
        ctx.startService(i) != null
    } catch (e: Exception) { false }

    private fun openPanel(ctx: Context, name: String) {
        val i = when (name) {
            "wifi" -> if (Build.VERSION.SDK_INT >= 29) Intent(Settings.Panel.ACTION_WIFI) else Intent(Settings.ACTION_WIFI_SETTINGS)
            "mobile_data", "data" -> if (Build.VERSION.SDK_INT >= 29) Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY) else Intent(Settings.ACTION_DATA_ROAMING_SETTINGS)
            "bluetooth" -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            "airplane" -> Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS)
            "hotspot" -> Intent("android.settings.TETHER_SETTINGS")
            "data_saver" -> Intent(Settings.ACTION_IGNORE_BACKGROUND_DATA_RESTRICTIONS_SETTINGS, Uri.parse("package:" + ctx.packageName))
            else -> Intent(Settings.ACTION_SETTINGS)
        }
        try { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { }
    }

    /** radios. returns (dispatched, message) */
    private fun radio(ctx: Context, name: String, on: Boolean): Pair<Boolean, String> {
        val w = if (on) "enable" else "disable"
        val cmd = when (name) {
            "wifi" -> "svc wifi $w"
            "mobile_data", "data" -> "svc data $w"
            "bluetooth" -> "cmd bluetooth_manager $w"
            "airplane" -> "cmd connectivity airplane-mode $w"
            "data_saver" -> "cmd netpolicy set restrict-background " + (if (on) "true" else "false")
            else -> null
        }
        if (cmd != null && termuxReady(ctx) && termux(ctx, "$ADB shell $cmd"))
            return Pair(true, "DONE: $name ${if (on) "on" else "off"} کی کمانڈ بھیج دی۔ get_setting($name) سے تصدیق کریں۔")
        openPanel(ctx, name)
        return Pair(false, "MANUAL: $name کا پینل کھول دیا ہے۔ read_screen اور click_element سے خود بدلیں، پھر get_setting سے تصدیق کریں۔ " +
            "(براہ راست کنٹرول کے لیے Termux + adb لوپ بیک اور RUN_COMMAND اجازت چاہیے)")
    }

    // ---------- volume / brightness ----------
    private fun volume(ctx: Context, stream: String, v: String): String {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val st = when (stream) {
            "ring" -> AudioManager.STREAM_RING; "alarm" -> AudioManager.STREAM_ALARM
            "notification" -> AudioManager.STREAM_NOTIFICATION; "call" -> AudioManager.STREAM_VOICE_CALL
            else -> AudioManager.STREAM_MUSIC
        }
        val max = am.getStreamMaxVolume(st); val cur = am.getStreamVolume(st)
        val step = maxOf(1, max / 7)
        val target = when {
            v == "up" -> cur + step; v == "down" -> cur - step; v == "mute" -> 0; v == "max" -> max
            v.toIntOrNull() != null -> v.toInt() * max / 100
            else -> return "FAILED: volume کی قدر 0-100، up، down، mute یا max ہو"
        }.coerceIn(0, max)
        return try {
            am.setStreamVolume(st, target, 0); "DONE: $stream volume ${target * 100 / max}%"
        } catch (e: SecurityException) { "NEED: Do Not Disturb اجازت کی وجہ سے آواز نہیں بدل سکا" }
    }

    private fun brightness(ctx: Context, v: String): String {
        val cur = (gi(ctx, "system", "screen_brightness") ?: 128) * 100 / 255
        val pct = when {
            v == "up" -> cur + 15; v == "down" -> cur - 15; v == "max" -> 100; v == "min" -> 5
            v == "auto" -> -1
            v.toIntOrNull() != null -> v.toInt()
            else -> return "FAILED: brightness کی قدر 0-100، up، down، auto ہو"
        }
        if (pct == -1) return done(putRaw(ctx, "system", "screen_brightness_mode", "1"), "auto brightness on")
        val e1 = putRaw(ctx, "system", "screen_brightness_mode", "0")
        if (e1 != null) return e1
        val raw = (pct.coerceIn(1, 100) * 255 / 100).coerceIn(1, 255)
        return done(putRaw(ctx, "system", "screen_brightness", raw.toString()), "brightness ${pct.coerceIn(1, 100)}%")
    }

    // ---------- public tool API ----------
    fun set(ctx: Context, name: String, value: String, confirmed: Boolean): String {
        val n = name.lowercase().trim().replace(" ", "_").replace("-", "_")
        val v = value.lowercase().trim()
        val on = v in listOf("on", "true", "1", "enable", "enabled", "yes", "آن")
        if (n in SENSITIVE && !confirmed)
            return "CONFIRMATION: یہ حساس سیٹنگ ہے۔ صارف سے مختصر ہاں/نہیں پوچھیں؛ ہاں ملے تو confirmed=yes کے ساتھ دوبارہ کال کریں۔"
        return when (n) {
            "wifi", "bluetooth", "airplane", "mobile_data", "data", "data_saver" -> radio(ctx, n, on).second
            "hotspot" -> { openPanel(ctx, "hotspot"); "MANUAL: ہاٹ اسپاٹ پینل کھول دیا ہے؛ screen tools سے آن/آف کریں۔" }
            "brightness" -> brightness(ctx, v)
            "volume", "media_volume" -> volume(ctx, "media", v)
            "ring_volume" -> volume(ctx, "ring", v)
            "alarm_volume" -> volume(ctx, "alarm", v)
            "notification_volume" -> volume(ctx, "notification", v)
            "call_volume" -> volume(ctx, "call", v)
            "screen_timeout" -> done(putRaw(ctx, "system", "screen_off_timeout", ((v.toIntOrNull() ?: 60) * 1000).toString()), "screen timeout $v s")
            "rotation", "auto_rotate" -> done(putRaw(ctx, "system", "accelerometer_rotation", if (on) "1" else "0"), "auto rotate $v")
            "battery_saver" -> done(putRaw(ctx, "global", "low_power", if (on) "1" else "0"), "battery saver $v")
            "developer_options" -> done(putRaw(ctx, "global", "development_settings_enabled", if (on) "1" else "0"), "developer options $v")
            "usb_debugging" -> done(putRaw(ctx, "global", "adb_enabled", if (on) "1" else "0"), "usb debugging $v")
            "private_dns" -> done(putRaw(ctx, "global", "private_dns_mode", if (on || v == "auto") "opportunistic" else "off"), "private dns $v")
            else -> {
                val p = n.split("/")
                if (p.size == 2 && p[0] in listOf("system", "global", "secure")) done(putRaw(ctx, p[0], p[1], value.trim()), "${p[0]}/${p[1]} = $value")
                else "UNKNOWN: $name — wifi, bluetooth, mobile_data, airplane, hotspot, brightness, volume, screen_timeout, battery_saver, developer_options, usb_debugging, private_dns یا ns/key استعمال کریں"
            }
        }
    }

    fun get(ctx: Context, name: String): String {
        val n = name.lowercase().trim().replace(" ", "_")
        fun onoff(ns: String, k: String) = when (gi(ctx, ns, k)) { 1 -> "on"; 0 -> "off"; else -> "unknown" }
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return n + " = " + when (n) {
            "wifi" -> onoff("global", "wifi_on"); "bluetooth" -> onoff("global", "bluetooth_on")
            "airplane" -> onoff("global", "airplane_mode_on"); "mobile_data", "data" -> onoff("global", "mobile_data")
            "battery_saver" -> onoff("global", "low_power"); "developer_options" -> onoff("global", "development_settings_enabled")
            "usb_debugging" -> onoff("global", "adb_enabled"); "rotation" -> onoff("system", "accelerometer_rotation")
            "brightness" -> ((gi(ctx, "system", "screen_brightness") ?: 0) * 100 / 255).toString() + "%"
            "volume" -> (am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / maxOf(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC))).toString() + "%"
            "screen_timeout" -> ((gi(ctx, "system", "screen_off_timeout") ?: 0) / 1000).toString() + " s"
            "private_dns" -> getRaw(ctx, "global", "private_dns_mode") ?: "unknown"
            else -> {
                val p = n.split("/")
                if (p.size == 2) getRaw(ctx, p[0], p[1]) ?: "null" else "UNKNOWN"
            }
        }
    }

    // ---------- diagnose + self-heal ----------
    private fun attempt(r: Report, allowed: Boolean, okMsg: String, block: () -> Boolean) {
        if (!allowed) return
        if (block()) r.fixed.add(okMsg) else r.manual.add("$okMsg — خودکار طریقہ ناکام؛ screen tools سے یا ہاتھ سے کریں")
    }

    /** explicit=true: user asked -> safe + ask fixes.  explicit=false: background -> only safe fixes. */
    fun diagnose(ctx: Context, topic: String, explicit: Boolean): Report {
        val r = Report()
        val t = topic.lowercase()
        val all = t.isBlank() || listOf("all", "health", "everything", "sab", "سب").any { t.contains(it) }
        fun has(vararg k: String) = all || k.any { t.contains(it) }
        val pkg = ctx.packageName

        if (has("net", "internet", "data", "wifi", "wi-fi", "dns", "نیٹ", "انٹرنیٹ", "ڈیٹا", "وائی")) {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val air = gi(ctx, "global", "airplane_mode_on")
            val caps = try { cm.getNetworkCapabilities(cm.activeNetwork) } catch (e: Exception) { null }
            val ok = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
            if (air == 1) {
                r.issues.add("ایئرپلین موڈ آن ہے")
                attempt(r, explicit, "ایئرپلین موڈ بند") { radio(ctx, "airplane", false).first }
            } else if (!ok) {
                val wifi = gi(ctx, "global", "wifi_on"); val data = gi(ctx, "global", "mobile_data")
                r.issues.add(if (caps == null) "کوئی نیٹ ورک جڑا نہیں" else "نیٹ ورک جڑا ہے مگر انٹرنیٹ تصدیق شدہ نہیں")
                if (wifi == 0 && data == 0) {
                    r.issues.add("وائی فائی اور موبائل ڈیٹا دونوں بند ہیں")
                    attempt(r, explicit, "موبائل ڈیٹا آن") { radio(ctx, "mobile_data", true).first }
                }
                if (getRaw(ctx, "global", "private_dns_mode") == "hostname") {
                    r.issues.add("پرائیویٹ DNS مخصوص ہوسٹ پر ہے، وجہ DNS ہو سکتی ہے")
                    attempt(r, true, "پرائیویٹ DNS خودکار") { putRaw(ctx, "global", "private_dns_mode", "opportunistic") == null }
                }
            }
            if (Build.VERSION.SDK_INT >= 24 && cm.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED) {
                r.issues.add("ڈیٹا سیور آن ہے، بیک گراؤنڈ انٹرنیٹ بلاک ہو سکتا ہے")
                attempt(r, explicit, "ڈیٹا سیور آف / ٹونی کو استثنیٰ") { radio(ctx, "data_saver", false).first }
            }
        }
        if (has("battery", "power", "background", "بیٹری", "بیک")) {
            if (gi(ctx, "global", "low_power") == 1) {
                r.issues.add("بیٹری سیور آن ہے")
                attempt(r, true, "بیٹری سیور آف") { putRaw(ctx, "global", "low_power", "0") == null }
            }
            val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
            if (Build.VERSION.SDK_INT >= 23 && !pm.isIgnoringBatteryOptimizations(pkg)) {
                r.issues.add("ٹونی بیٹری آپٹیمائزیشن میں ہے، سسٹم اسے بند کر سکتا ہے")
                attempt(r, explicit, "بیٹری آپٹیمائزیشن سے استثنیٰ") {
                    val viaTermux = termuxReady(ctx) && termux(ctx, "$ADB shell cmd deviceidle whitelist +$pkg")
                    if (!viaTermux) try {
                        ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    } catch (e: Exception) { }
                    viaTermux
                }
            }
            val b = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (b != null) {
                val temp = b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)
                val lvl = b.getIntExtra(BatteryManager.EXTRA_LEVEL, 100)
                if (temp >= 450) r.issues.add("فون بہت گرم ہے (${temp / 10}°C)")
                if (lvl in 1..15) r.issues.add("بیٹری کم ہے ($lvl%)")
            }
        }
        if (has("tony", "permission", "perm", "access", "ٹونی", "پرمیشن", "اجازت")) {
            val need = ArrayList<String>()
            need.add(Manifest.permission.RECORD_AUDIO); need.add(Manifest.permission.CAMERA)
            if (Build.VERSION.SDK_INT >= 33) need.add("android.permission.POST_NOTIFICATIONS")
            for (p in need) if (ctx.checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) {
                r.issues.add("اجازت بند: " + p.substringAfterLast('.'))
                attempt(r, explicit, p.substringAfterLast('.') + " کی اجازت") { termuxReady(ctx) && termux(ctx, "$ADB shell pm grant $pkg $p") }
            }
            if (TonyAccessService.instance == null) {
                r.issues.add("ٹونی کی ایکسیسبیلٹی سروس بند ہے")
                attempt(r, explicit, "ایکسیسبیلٹی سروس آن") { enableA11y(ctx) }
            }
            if (ctx.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") != PackageManager.PERMISSION_GRANTED)
                r.manual.add("ایک بار چلائیں: adb shell pm grant $pkg android.permission.WRITE_SECURE_SETTINGS")
        }
        return r
    }

    private fun enableA11y(ctx: Context): Boolean {
        val svc = ctx.packageName + "/" + ctx.packageName + ".TonyAccessService"
        val cur = getRaw(ctx, "secure", "enabled_accessibility_services") ?: ""
        if (cur.contains(svc)) return true
        val nv = if (cur.isBlank()) svc else "$cur:$svc"
        return putRaw(ctx, "secure", "enabled_accessibility_services", nv) == null &&
            putRaw(ctx, "secure", "accessibility_enabled", "1") == null
    }

    fun notify(ctx: Context, text: String) {
        try {
            if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) return
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val b = if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(NotificationChannel("tony_health", "Tony Health", NotificationManager.IMPORTANCE_DEFAULT))
                android.app.Notification.Builder(ctx, "tony_health")
            } else android.app.Notification.Builder(ctx)
            nm.notify(7001, b.setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("Tony Pro Max").setContentText(text).setAutoCancel(true).build())
        } catch (e: Exception) { }
    }
}
'''

# ================= TonyService.kt =================
S = open(SVC, encoding="utf-8").read()
if "TonySystem." in S:
    print("TonyService.kt پہلے سے پیچ شدہ ہے — صرف TonySystem.kt تازہ کی")
else:
    glue = r'''    // ===== System control / self-healing / health watch =====
    private var healthArmed = false
    private val healthLast = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val healthRun = object : Runnable {
        override fun run() {
            Thread {
                try {
                    val r = TonySystem.diagnose(this@TonyService, "all", false)
                    val now = System.currentTimeMillis()
                    val fresh = r.issues.filter { now - (healthLast[it] ?: 0L) > 30 * 60 * 1000L }
                    if (fresh.isNotEmpty()) { fresh.forEach { healthLast[it] = now }; TonySystem.notify(this@TonyService, fresh.first()) }
                    if (r.fixed.isNotEmpty()) TonySystem.notify(this@TonyService, "خودکار ٹھیک کیا: " + r.fixed.first())
                } catch (e: Exception) { }
            }.start()
            mainHandler.postDelayed(this, 10 * 60 * 1000L)
        }
    }
    private fun armHealth() {
        if (healthArmed) return
        healthArmed = true
        mainHandler.postDelayed(healthRun, 60000L)
    }
    private fun systemTool(name: String, a: JSONObject): String = try {
        when (name) {
            "system_setting" -> TonySystem.set(this, a.optString("name"), a.optString("value"), a.optString("confirmed").lowercase() in listOf("yes", "true", "1"))
            "get_setting" -> TonySystem.get(this, a.optString("name"))
            "system_check" -> TonySystem.diagnose(this, a.optString("topic", "all"), true).text()
            else -> TonySystem.diagnose(this, "all", false).text()
        }
    } catch (e: Exception) { "ERROR: " + e.message }

'''
    S = rep(S, "    private fun stopLive() {\n", glue + "    private fun stopLive() {\n", "stopLive")
    m = re.search(r"\n( *)(private )?fun startLive\(rest: String\) \{\n", S)
    if not m:
        print("نہیں ملا: startLive — کچھ نہیں بدلا"); sys.exit(1)
    S = S[:m.end()] + "        armHealth()\n" + S[m.end():]
    S = rep(S, '            "start_screen_vision" -> visionStart()\n',
            '            "start_screen_vision" -> visionStart()\n'
            '            "system_setting", "get_setting", "system_check", "device_health" -> systemTool(name, a)\n', "runTool")
    anchor = '                JSONObject().put("page", str("One of: settings, wifi, bluetooth, camera")), "page"))\n'
    decls = (
        '            .put(fnDecl("system_setting", "Change a phone setting. name: wifi, bluetooth, mobile_data, airplane, hotspot, data_saver, brightness, volume, ring_volume, screen_timeout, rotation, battery_saver, developer_options, usb_debugging, private_dns or ns/key. value: on/off or a number 0-100 (up/down for brightness and volume). For developer_options and usb_debugging also pass confirmed=yes after the user said yes",\n'
        '                JSONObject().put("name", str("Setting name")).put("value", str("on, off or a number")).put("confirmed", str("yes only after the user agreed")), "name"))\n'
        '            .put(fnDecl("get_setting", "Read the current value of a phone setting",\n'
        '                JSONObject().put("name", str("Setting name")), "name"))\n'
        '            .put(fnDecl("system_check", "Inspect a phone feature, find the root cause and fix it automatically. topic: internet, wifi, data, battery, permissions, tony or all",\n'
        '                JSONObject().put("topic", str("What to check")), "topic"))\n'
        '            .put(fnDecl("device_health", "Quick silent health scan of the phone", null, null))\n'
    )
    S = rep(S, anchor, anchor + decls, "liveTools")
    a2 = '"TOOLS: navigate_maps for routes/maps,'
    prompt = kt([
        "SYSTEM CONTROL: you can change phone settings with system_setting (wifi, bluetooth, mobile data, airplane, hotspot, brightness, volume, screen timeout, battery saver, private dns) and read them with get_setting. After changing a radio setting verify with get_setting before saying it is done. If a tool answers MANUAL or NEED, finish the job with read_screen and click_element, or tell the user the one exact step. Never claim a setting changed unless the tool or get_setting confirmed it. ",
        "SELF-HEALING: when the user says things like go check X and see what is wrong, or X check karo kya masla hai, call system_check with the topic, explain the root cause in one short Urdu sentence, let it fix what it can, finish the rest yourself, verify, then say the result in one or two sentences. For developer options, USB debugging, permissions and anything about security ask a short yes first. Never delete data, pay, or reset anything without an explicit spoken yes. ",
        "FRIENDLY PROACTIVE: you are a warm, witty friend, not a machine. During check-ins call device_health quietly first. If it reports a problem, mention only the most important one in a friendly way and offer to fix it; otherwise just chat naturally, ask how his day is going, suggest something small and useful. Never nag twice about the same thing. ",
    ])
    S = rep(S, a2, prompt[prompt.index('"'):] + "\n        " + a2, "prompt")
    open(SVC, "w", encoding="utf-8").write(S)

open(BASE + "TonySystem.kt", "w", encoding="utf-8").write(SYS)

# ================= Manifest =================
M = open(MAN, encoding="utf-8").read()
if "xmlns:tools" not in M:
    M = rep(M, "<manifest", '<manifest xmlns:tools="http://schemas.android.com/tools"', "manifest tag")
perms = [
    ('android.permission.WRITE_SECURE_SETTINGS', ' tools:ignore="ProtectedPermissions"'),
    ('android.permission.WRITE_SETTINGS', ' tools:ignore="ProtectedPermissions"'),
    ('android.permission.MODIFY_AUDIO_SETTINGS', ''),
    ('android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS', ''),
    ('com.termux.permission.RUN_COMMAND', ''),
]
add = "".join(f'    <uses-permission android:name="{p}"{x}/>\n' for p, x in perms if p not in M)
if add:
    M = rep(M, "<application", add + "    <application", "application tag")
if 'android:name="com.termux"' not in M:
    if "<queries>" in M:
        M = M.replace("<queries>", '<queries>\n        <package android:name="com.termux"/>', 1)
    else:
        M = rep(M, "<application", '    <queries>\n        <package android:name="com.termux"/>\n    </queries>\n    <application', "queries")
open(MAN, "w", encoding="utf-8").write(M)

print("✅ سب پیچ لگ گئے۔ git push ہو رہا ہے...")
def sh(*c):
    return subprocess.run(c).returncode
sh("git", "add", "-A")
sh("git", "commit", "-m", "Tony: system control, self-healing, health watch")
sh("git", "push")
