package com.tony.promax

import android.app.Activity
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.TrafficStats
import android.os.Handler
import android.os.Looper
import android.provider.Telephony
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.util.Locale

/**
 * Telecom package monitor. Works with the app closed and with no internet:
 *  - TonySmsBootReceiver (manifest, priority 999) gets the activation SMS, parses it and speaks a short Urdu summary with its own TextToSpeech.
 *  - Mobile data usage is counted with TrafficStats (persisted in prefs "TonySim"), checked every ~15 min by an alarm and on every question.
 *  - Spoken alerts when remaining data first drops to 15 / 10 / 5 / 1 GB, and when it is finished.
 * Numbers come from the phone's own counter, so they are an estimate (all apps, all SIMs), not the operator's balance.
 */
object TonySimMonitor {
    private const val PREFS = "TonySim"
    private const val GB = 1024L * 1024L * 1024L
    private const val MB = 1024L * 1024L
    private val LEVELS = intArrayOf(15, 10, 5, 1)
    private const val TICK_MS = 15L * 60L * 1000L
    private const val REQ_PERM = 4417
    private val ui = Handler(Looper.getMainLooper())
    private val lock = Any()

    private fun p(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    class Pkg(val mb: Double, val minutes: String?, val days: Int)

    // ---------------- SMS parsing ----------------
    private val ACT = Regex("(activated|subscribed|successfully|congratulations|فعال\\s*ہو|ایکٹیو\\s*ہو|لگ\\s*گیا|مبارک|सक्रिय)")
    private val NEG = Regex("(unsuccessful|unable|failed|insufficient|deactivat|unsubscrib|cancel|eligible|to\\s+(activate|subscribe)|(subscribe|activate)\\s+now|ناکام|ناکافی)")
    private val AMT = Regex("(\\d{1,6}(?:\\.\\d{1,2})?)\\s*(gb|mb|جی\\s*بی|ایم\\s*بی|gigabytes?|megabytes?)(?![a-z])")
    private val MINS = Regex("(unlimited|ان\\s*لمیٹڈ|لامحدود|\\d{1,6})\\s*(?:(?!gb|mb|data|sms|internet)[a-z\\-]+\\s+){0,2}(?:mins?|minutes?|منٹ)(?![a-z])")
    private val DAYS = Regex("(\\d{1,3})\\s*(?:days?|din|دن)(?![a-z])")
    private val WEEKS = Regex("(\\d{1,2})\\s*(?:weeks?|ہفتے|ہفتہ)")
    private val MONTHS = Regex("(\\d{1,2})\\s*(?:months?|مہینے|مہینہ|ماہ)")
    private val DAILY = Regex("(daily|24\\s*(?:hours?|hrs?)|روزانہ|24\\s*گھنٹ)")
    private val WEEKLY = Regex("(weekly|ہفتہ وار|ہفتہ\\s*وار)")
    private val MONTHLY = Regex("(monthly|ماہانہ)")
    private val PERSONAL = Regex("^\\+?\\d{10,}$")

    private fun norm(s: String): String =
        s.lowercase().replace(Regex("(?<=\\d),(?=\\d{3})"), "").replace(Regex("\\s+"), " ").trim()

    /** null when the SMS is not a package-activation message */
    fun parse(sender: String, body: String): Pkg? {
        if (PERSONAL.matches(sender.trim())) return null
        val t = norm(body)
        if (!ACT.containsMatchIn(t) || NEG.containsMatchIn(t)) return null
        var best = 0.0
        for (m in AMT.findAll(t)) {
            val v = m.groupValues[1].toDoubleOrNull() ?: continue
            val u = m.groupValues[2]
            val mb = if (u.startsWith("g") || u.contains("جی")) v * 1024.0 else v
            if (mb > best) best = mb
        }
        if (best <= 0.0) return null
        var minutes: String? = null
        var minBest = -1
        for (m in MINS.findAll(t)) {
            val g = m.groupValues[1]
            val n = g.toIntOrNull()
            if (n == null) { minutes = "لامحدود"; minBest = Int.MAX_VALUE }
            else if (n > minBest) { minutes = n.toString(); minBest = n }
        }
        var days = 0
        for (m in DAYS.findAll(t)) { val n = m.groupValues[1].toIntOrNull() ?: 0; if (n in 1..400 && n > days) days = n }
        if (days == 0) for (m in WEEKS.findAll(t)) { val n = (m.groupValues[1].toIntOrNull() ?: 0) * 7; if (n > days) days = n }
        if (days == 0) for (m in MONTHS.findAll(t)) { val n = (m.groupValues[1].toIntOrNull() ?: 0) * 30; if (n > days) days = n }
        if (days == 0) days = when {
            DAILY.containsMatchIn(t) -> 1
            WEEKLY.containsMatchIn(t) -> 7
            MONTHLY.containsMatchIn(t) -> 30
            else -> 0
        }
        return Pkg(best, minutes, days)
    }

    private fun num(d: Double): String =
        if (d == Math.floor(d)) d.toInt().toString() else String.format(Locale.US, "%.1f", d)

    private fun sizeText(mb: Double): String =
        if (mb >= 1024.0) num(mb / 1024.0) + " جی بی" else num(mb) + " ایم بی"

    private fun durText(d: Int): String = when {
        d <= 0 -> ""
        d == 1 -> "ایک دن"
        d == 7 -> "ایک ہفتے"
        d in 28..31 -> "ایک مہینے"
        d in 88..92 -> "تین مہینے"
        else -> "$d دن"
    }

    fun summary(k: Pkg): String {
        val sb = StringBuilder("سر، آپ کا پیکج لگ گیا ہے۔ یہ ").append(sizeText(k.mb)).append(" کا پیکج ہے، ")
        if (k.minutes != null) sb.append("اس میں ").append(k.minutes).append(" منٹ ہیں، ")
        val d = durText(k.days)
        if (d.isNotEmpty()) sb.append("اور یہ ").append(d).append(" تک چلے گا۔ ") else sb.append("اور اس کی مدت پیغام میں واضح نہیں لکھی۔ ")
        sb.append("اور میں اس کا ریکارڈ رکھوں گا کہ جیسے جیسے کم ہوگا میں آپ کو بتاتا رہوں گا۔")
        return sb.toString()
    }

    // ---------------- usage tracking ----------------
    private fun counter(): Long {
        val rx = TrafficStats.getMobileRxBytes()
        val tx = TrafficStats.getMobileTxBytes()
        return if (rx < 0L || tx < 0L) -1L else rx + tx
    }

    /** adds the mobile bytes used since the last call; handles the counter reset after a reboot */
    private fun update(c: Context) {
        synchronized(lock) {
            val sp = p(c)
            if (sp.getLong("total", 0L) <= 0L) return
            val cur = counter()
            if (cur < 0L) return
            val last = sp.getLong("last", -1L)
            val delta = if (last < 0L) 0L else if (cur >= last) cur - last else cur
            sp.edit().putLong("used", sp.getLong("used", 0L) + delta).putLong("last", cur).apply()
        }
    }

    private fun remaining(c: Context): Long {
        val sp = p(c)
        return maxOf(0L, sp.getLong("total", 0L) - sp.getLong("used", 0L))
    }

    private fun remText(bytes: Long): String =
        if (bytes >= GB) String.format(Locale.US, "%.2f", bytes.toDouble() / GB) + " جی بی، یعنی " + (bytes / MB) + " ایم بی"
        else (bytes / MB).toString() + " ایم بی"

    private fun activate(c: Context, k: Pkg) {
        synchronized(lock) {
            val total = (k.mb * MB).toLong()
            var mask = 0
            for (i in LEVELS.indices) if (LEVELS[i].toLong() * GB >= total) mask = mask or (1 shl i)
            p(c).edit().putLong("total", total).putLong("used", 0L).putLong("last", counter())
                .putInt("announced", mask).putString("minutes", k.minutes ?: "").putInt("days", k.days)
                .putLong("when", System.currentTimeMillis()).apply()
        }
        schedule(c)
    }

    /** the exact spoken answer to "how much data is left" – works offline */
    fun answer(c: Context): String {
        if (p(c).getLong("total", 0L) <= 0L) return "سر، ابھی میرے پاس کسی پیکج کا ریکارڈ نہیں ہے۔ جب پیکج کا پیغام آئے گا تو میں خود ریکارڈ شروع کر دوں گا۔"
        update(c)
        val r = remaining(c)
        val note = if (counter() < 0L) " موبائل ڈیٹا کی گنتی اس فون پر دستیاب نہیں۔" else ""
        return if (r <= 0L) "سر، آپ کا ڈیٹا ختم ہو چکا ہے۔$note" else "سر، آپ کے پیکج میں تقریباً " + remText(r) + " باقی ہے۔$note"
    }

    // ---------------- 15 / 10 / 5 / 1 GB alerts ----------------
    fun tick(c: Context, done: () -> Unit) {
        var say: String? = null
        try {
            update(c)
            synchronized(lock) {
                val sp = p(c)
                if (sp.getLong("total", 0L) > 0L) {
                    val rem = remaining(c)
                    var mask = sp.getInt("announced", 0)
                    if (rem <= 0L) {
                        if ((mask and 32) == 0) { mask = mask or 47; say = "سر، آپ کا ڈیٹا ختم ہو گیا ہے۔" }
                    } else {
                        var low = -1
                        for (i in LEVELS.indices) {
                            if (rem <= LEVELS[i].toLong() * GB) {
                                if ((mask and (1 shl i)) == 0) low = i
                                mask = mask or (1 shl i)
                            }
                        }
                        if (low >= 0) say = "سر، آپ کے پیکج میں اب صرف " + remText(rem) + " ڈیٹا رہ گیا ہے۔"
                    }
                    sp.edit().putInt("announced", mask).apply()
                }
            }
        } catch (e: Exception) { }
        schedule(c)
        val s = say
        if (s == null) done() else speak(c, s, done)
    }

    fun schedule(c: Context) {
        try {
            val app = c.applicationContext
            val am = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pi = PendingIntent.getBroadcast(app, 9931, Intent(app, TonySimTickReceiver::class.java).setAction("com.tony.promax.SIM_TICK"),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            if (p(app).getLong("total", 0L) <= 0L) am.cancel(pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + TICK_MS, pi)
        } catch (e: Exception) { }
    }

    // ---------------- SMS / boot entry points ----------------
    fun onSms(c: Context, i: Intent, pr: BroadcastReceiver.PendingResult?) {
        var finished = false
        val fin: () -> Unit = { if (!finished) { finished = true; try { pr?.finish() } catch (e: Exception) { } } }
        try {
            val msgs = Telephony.Sms.Intents.getMessagesFromIntent(i)
            if (msgs == null || msgs.isEmpty()) { fin(); return }
            val sender = msgs[0].originatingAddress ?: ""
            val body = StringBuilder()
            for (m in msgs) body.append(m.messageBody ?: "")
            val k = parse(sender, body.toString())
            if (k == null) { fin(); return }
            val key = (sender + body).hashCode()
            val sp = p(c)
            if (sp.getInt("lastKey", 0) == key && System.currentTimeMillis() - sp.getLong("lastKeyAt", 0L) < 60000L) { fin(); return }
            sp.edit().putInt("lastKey", key).putLong("lastKeyAt", System.currentTimeMillis()).apply()
            activate(c, k)
            ui.postDelayed({ fin() }, 9000L)
            speak(c, summary(k), fin)
        } catch (e: Exception) { fin() }
    }

    fun onBoot(c: Context, done: () -> Unit) {
        try { update(c) } catch (e: Exception) { }
        schedule(c)
        done()
    }

    // ---------------- voice question ----------------
    private val ASK = Regex("(کتنا|کتنے|کتنی|kitn|कित|how much|how many|remaining|left|باقی|بچا|بچے|بچی|bach|बच|बाकी|शेष)")
    private val DATA = Regex("(ڈیٹا|ڈاٹا|data|انٹرنیٹ|internet|ایم بی|جی بی|\\bmbs?\\b|\\bgbs?\\b|डेटा|इंटरनेट|एमबी|जीबी|پیکج|package|पैकेज)")

    fun detect(texts: List<String>): Boolean {
        for (x in texts) {
            val t = x.lowercase().replace(Regex("[\\p{P}\\u200c\\u200d]"), " ").replace(Regex("\\s+"), " ").trim()
            if (ASK.containsMatchIn(t) && DATA.containsMatchIn(t)) return true
        }
        return false
    }

    // ---------------- permissions ----------------
    fun ensurePerms(a: Activity) {
        try {
            val need = arrayOf(android.Manifest.permission.RECEIVE_SMS, android.Manifest.permission.READ_SMS)
                .filter { ContextCompat.checkSelfPermission(a, it) != PackageManager.PERMISSION_GRANTED }
            if (need.isEmpty()) return
            val sp = p(a)
            if (sp.getBoolean("permAsked", false)) return
            sp.edit().putBoolean("permAsked", true).apply()
            ActivityCompat.requestPermissions(a, need.toTypedArray(), REQ_PERM)
        } catch (e: Exception) { }
    }

    // ---------------- own TTS (works without TonyService) ----------------
    fun speak(c: Context, text: String, done: (() -> Unit)?) {
        val app = c.applicationContext
        ui.post {
            val holder = arrayOfNulls<TextToSpeech>(1)
            var finished = false
            val fin: () -> Unit = {
                if (!finished) {
                    finished = true
                    try { holder[0]?.stop() } catch (e: Exception) { }
                    try { holder[0]?.shutdown() } catch (e: Exception) { }
                    try { done?.invoke() } catch (e: Exception) { }
                }
            }
            try {
                holder[0] = TextToSpeech(app) { st ->
                    val t = holder[0]
                    if (st == TextToSpeech.SUCCESS && t != null) {
                        var r = t.setLanguage(Locale("ur", "PK"))
                        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) r = t.setLanguage(Locale("hi", "IN"))
                        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                            override fun onStart(id: String?) { }
                            override fun onDone(id: String?) { ui.post { fin() } }
                            @Deprecated("Deprecated in Java")
                            override fun onError(id: String?) { ui.post { fin() } }
                        })
                        t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "sim")
                    } else ui.post { fin() }
                }
                ui.postDelayed({ fin() }, 30000L)
            } catch (e: Exception) { fin() }
        }
    }
}

/** SMS_RECEIVED (priority 999) + BOOT_COMPLETED / app update */
class TonySmsBootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (i.action) {
            "android.provider.Telephony.SMS_RECEIVED" -> TonySimMonitor.onSms(c, i, goAsync())
            Intent.ACTION_BOOT_COMPLETED, "android.intent.action.QUICKBOOT_POWERON", Intent.ACTION_MY_PACKAGE_REPLACED -> {
                val pr = goAsync()
                TonySimMonitor.onBoot(c) { try { pr.finish() } catch (e: Exception) { } }
            }
        }
    }
}

/** 15-minute alarm that re-reads TrafficStats and speaks 15/10/5/1 GB alerts */
class TonySimTickReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val pr = goAsync()
        Thread { TonySimMonitor.tick(c) { try { pr.finish() } catch (e: Exception) { } } }.start()
    }
}
