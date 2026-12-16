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
 *  - Balance / load SMS ("Rs. 100 loaded, new balance Rs. 88.50") is spoken in Urdu and the last balance is remembered.
 * Data numbers come from the phone's own counter (estimate, all apps, all SIMs); balance is the figure from the last SMS received.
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

    class Pkg(val mb: Double, val minutes: String?, val days: Int, val name: String? = null)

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
        val isStatusSms = Regex("(remaining|rem|left|baqi|baki|status|balance|باقی|بقایا)").containsMatchIn(t)
        if ((!ACT.containsMatchIn(t) && !isStatusSms) || NEG.containsMatchIn(t)) return null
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
        return Pkg(best, minutes, days, pkgName(body))
    }

    private val NAME2 = Regex("(?i)your\\s+([A-Za-z0-9 +]{3,40}?)\\s+(?:has been|is)\\s+(?:successfully\\s+)?activated")
    private val NAME1 = Regex("(?i)(?:subscribed to|subscribed|activated)\\s*(?:the\\s+|to\\s+)?([A-Za-z0-9 +]{3,40}?)(?=[.,!]| has| is| valid|$)")

    private fun pkgName(body: String): String? {
        val s = body.replace(Regex("\\s+"), " ")
        val n = (NAME2.find(s) ?: NAME1.find(s))?.groupValues?.get(1)?.trim() ?: return null
        return if (n.length >= 3 && n.any { it.isLetter() }) n else null
    }

    // ---------------- balance / load SMS ----------------
    class Money(val loaded: Double?, val balance: Double?)

    private val RS = Regex("(?:(?<![a-z])(?:rs\\.?|pkr|rupees?|روپے|روپیہ)\\s*(\\d{1,6}(?:\\.\\d{1,2})?)|(\\d{1,6}(?:\\.\\d{1,2})?)\\s*(?:(?<![a-z])rs\\b|pkr|rupees?|روپے|روپیہ))")
    private val LOADW = Regex("(loaded|load|credited|recharged|top-?up|لوڈ|ریچارج\\s*ہو|ریچارج\\s*کامیاب|ری\\s*چارج\\s*ہو)")
    private val BALKW = Regex("(balance|\\bbal\\b|credit(?!ed)|بیلنس|بیلینس|کریڈٹ)")
    private val NOMONEY = Regex("(to\\s+(load|recharge)|(load|recharge)\\s+now|لوڈ\\s*کریں|ریچارج\\s*کریں|eligible|jazzcash|easypaisa|wallet|transaction|\\btid\\b|ibft|bank|\\bfrom\\s+\\+?\\d{10,}|deduct|debit|\\bcharged|unsuccessful|failed|insufficient|ناکام|کٹ)")

    /** loaded amount and/or balance found in a SMS; null when there is no money figure at all */
    fun parseMoney(sender: String, body: String): Money? {
        if (PERSONAL.matches(sender.trim())) return null
        val t = norm(body)
        val ms = RS.findAll(t).toList()
        if (ms.isEmpty()) return null
        var loaded: Double? = null
        var bal: Double? = null
        val blocked = NOMONEY.containsMatchIn(t)
        for (i in ms.indices) {
            val m = ms[i]
            val v = (m.groups[1]?.value ?: m.groups[2]?.value)?.toDoubleOrNull() ?: continue
            val prevEnd = if (i > 0) ms[i - 1].range.last + 1 else 0
            val nextStart = if (i + 1 < ms.size) ms[i + 1].range.first else t.length
            val before = t.substring(maxOf(prevEnd, m.range.first - 22), m.range.first)
            val after = t.substring(m.range.last + 1, minOf(nextStart, m.range.last + 1 + 22))
            val bAfter = BALKW.find(after)
            val lAfter = LOADW.find(after)
            val isBal = BALKW.containsMatchIn(before)
            val isLoad = !isBal && (LOADW.containsMatchIn(before) || (lAfter != null && (bAfter == null || lAfter.range.first < bAfter.range.first)))
            if (isLoad) { if (loaded == null && !blocked) loaded = v }
            else if (isBal || bAfter != null) bal = v
        }
        if (loaded == null && bal == null) return null
        return Money(loaded, bal)
    }

    private fun money(d: Double): String =
        if (d == Math.floor(d)) d.toInt().toString() else String.format(Locale.US, "%.2f", d)

    fun loadSummary(m: Money): String {
        val l = m.loaded ?: return ""
        val b = m.balance
        return if (b != null) "سر، آپ کی سم پر ابھی " + money(l) + " روپے کا لوڈ ہو گیا ہے، اور اب آپ کا کل بیلنس " + money(b) + " روپے ہو گیا ہے۔"
        else "سر، آپ کی سم پر ابھی " + money(l) + " روپے کا لوڈ ہو گیا ہے۔"
    }

    private fun saveBalance(c: Context, b: Double) {
        p(c).edit().putLong("bal100", Math.round(b * 100.0)).putLong("balAt", System.currentTimeMillis()).apply()
    }

    private fun balAnswer(c: Context): String {
        val sp = p(c)
        if (!sp.contains("bal100")) return "سر، ابھی مجھے بیلنس کا کوئی پیغام نہیں ملا۔ جیسے ہی کمپنی کا بیلنس یا لوڈ کا پیغام آئے گا میں بتا دوں گا۔"
        val b = sp.getLong("bal100", 0L) / 100.0
        val days = (System.currentTimeMillis() - sp.getLong("balAt", 0L)) / 86400000L
        val old = if (days >= 1L) " یہ $days دن پرانا پیغام ہے، اس کے بعد کی کٹوتی شامل نہیں۔" else ""
        return "سر، آخری پیغام کے مطابق آپ کا بیلنس " + money(b) + " روپے ہے۔$old"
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
                .putInt("announced", mask).putString("name", k.name ?: "").putString("minutes", k.minutes ?: "").putInt("days", k.days)
                .putLong("when", System.currentTimeMillis()).apply()
        }
        schedule(c)
    }


    fun scanInbox(c: Context) {
        try {
            if (ContextCompat.checkSelfPermission(c, android.Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) return
            val sp = p(c)
            val cur = c.contentResolver.query(
                android.net.Uri.parse("content://sms/inbox"),
                arrayOf("address", "body", "date"),
                null, null, "date DESC LIMIT 80"
            ) ?: return
            cur.use { cu ->
                while (cu.moveToNext()) {
                    val addr = cu.getString(0) ?: ""
                    val body = cu.getString(1) ?: ""
                    val dt = cu.getLong(2)
                    if (!sp.contains("bal100")) {
                        val mo = parseMoney(addr, body)
                        if (mo?.balance != null) saveBalance(c, mo.balance)
                    }
                    val k = parse(addr, body)
                    if (k != null) {
                        val total = (k.mb * MB).toLong()
                        var usedEst = 0L
                        try {
                            if (android.os.Build.VERSION.SDK_INT >= 23) {
                                val nsm = c.getSystemService(Context.NETWORK_STATS_SERVICE) as android.app.usage.NetworkStatsManager
                                val bucket = nsm.querySummaryForDevice(android.net.ConnectivityManager.TYPE_MOBILE, null, dt, System.currentTimeMillis())
                                usedEst = maxOf(0L, bucket.rxBytes + bucket.txBytes)
                            }
                        } catch (_: Exception) {}
                        var mask = 0
                        for (i in LEVELS.indices) if (LEVELS[i].toLong() * GB >= total) mask = mask or (1 shl i)
                        sp.edit().putLong("total", total).putLong("used", usedEst).putLong("last", counter())
                            .putInt("announced", mask).putString("name", k.name ?: "").putString("minutes", k.minutes ?: "").putInt("days", k.days)
                            .putLong("when", dt).apply()
                        schedule(c)
                        break
                    }
                }
            }
        } catch (_: Exception) {}
    }


    fun stopFaltuData(c: Context): String {
        if (android.os.Build.VERSION.SDK_INT < 23) return "سر، یہ فیچر اینڈرائیڈ 6 یا اس سے اوپر چلتا ہے۔"
        return try {
            val nsm = c.getSystemService(Context.NETWORK_STATS_SERVICE) as android.app.usage.NetworkStatsManager
            val now = System.currentTimeMillis()
            val stats = nsm.querySummary(android.net.ConnectivityManager.TYPE_MOBILE, null, now - 86400000L, now)
            val usageMap = HashMap<Int, Long>()
            val bucket = android.app.usage.NetworkStats.Bucket()
            while (stats.hasNextBucket()) {
                stats.getNextBucket(bucket)
                if (bucket.uid > 1000) usageMap[bucket.uid] = (usageMap[bucket.uid] ?: 0L) + bucket.rxBytes + bucket.txBytes
            }
            stats.close()
            val am = c.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
            val pm = c.packageManager
            val top = usageMap.entries.sortedByDescending { it.value }.take(5)
            val stoppedNames = ArrayList<String>()
            var topPkg: String? = null
            for ((uid, bytes) in top) {
                if (bytes / MB < 2L) continue
                val pkgs = pm.getPackagesForUid(uid) ?: continue
                for (pkg in pkgs) {
                    if (pkg == c.packageName || pkg.contains("whatsapp") || pkg.contains("google.android.gms")) continue
                    try { am.killBackgroundProcesses(pkg) } catch (_: Exception) {}
                    if (topPkg == null) topPkg = pkg
                    val label = try { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() } catch (_: Exception) { pkg }
                    if (!stoppedNames.contains(label)) stoppedNames.add(label)
                }
            }
            if (stoppedNames.isEmpty()) {
                "سر، اس وقت بیک گراؤنڈ میں کوئی ایپ فالتو ڈیٹا نہیں کھا رہی۔"
            } else {
                if (topPkg != null) {
                    try {
                        val i = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + topPkg))
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        c.startActivity(i)
                    } catch (_: Exception) {}
                }
                "جی سر، میں نے " + stoppedNames.joinToString("، ") + " کا بیک گراؤنڈ ڈیٹا پراسیس روک دیا ہے، اور سب سے زیادہ ڈیٹا لینے والی ایپ کی سیٹنگ کھول دی ہے تاکہ آپ اس کا بیک گراؤنڈ ڈیٹا مکمل بند کر سکیں۔"
            }
        } catch (_: Exception) {
            "سر، فالتو ڈیٹا روکنے کے لیے پہلے سیٹنگز میں جا کر Usage Access کی اجازت آن کریں۔"
        }
    }

    /** the exact spoken answer to "how much data is left" – works offline */
    fun answer(c: Context): String {
        val k = askKind
        askKind = 0
        val parts = ArrayList<String>()
        if ((k and 4) != 0) parts.add(pkgAnswer(c))
        else if (k == 0 || (k and 1) != 0) parts.add(dataAnswer(c))
        if ((k and 2) != 0) parts.add(balAnswer(c))
        return parts.joinToString(" ")
    }

    private val MONTHS_UR = arrayOf("جنوری", "فروری", "مارچ", "اپریل", "مئی", "جون", "جولائی", "اگست", "ستمبر", "اکتوبر", "نومبر", "دسمبر")

    /** which package is active, size, data left, minutes and expiry – from the recorded activation SMS */
    private fun pkgAnswer(c: Context): String {
        scanInbox(c)
        val sp = p(c)
        val total = sp.getLong("total", 0L)
        if (total <= 0L) return "سر، ابھی میرے پاس کسی پیکج کا ریکارڈ نہیں ہے۔ جب پیکج کا پیغام آئے گا تو میں خود ریکارڈ شروع کر دوں گا۔"
        update(c)
        val name = sp.getString("name", "") ?: ""
        val mins = sp.getString("minutes", "") ?: ""
        val days = sp.getInt("days", 0)
        val at = sp.getLong("when", 0L)
        val sb = StringBuilder("سر، ")
        if (name.isNotEmpty()) sb.append("آپ کا ").append(name).append(" پیکج لگا ہوا ہے۔ ") else sb.append("آپ کا پیکج لگا ہوا ہے۔ ")
        sb.append("اس میں ").append(sizeText(total.toDouble() / MB)).append(" ڈیٹا تھا، ")
        val used = sp.getLong("used", 0L)
        val r = remaining(c)
        sb.append("جس میں سے تقریباً ").append(remText(used)).append(" خرچ ہو چکی ہے، ")
        if (r <= 0L) sb.append("اور اب ڈیٹا ختم ہو چکا ہے۔ ") else sb.append("اور تقریباً ").append(remText(r)).append(" باقی ہے۔ ")
        if (mins.isNotEmpty()) sb.append("اس میں ").append(mins).append(" منٹ تھے۔ ")
        if (days > 0 && at > 0L) {
            val exp = at + days * 86400000L
            val left = Math.ceil((exp - System.currentTimeMillis()) / 86400000.0).toInt()
            val cal = java.util.Calendar.getInstance()
            cal.timeInMillis = exp
            val ds = cal.get(java.util.Calendar.DAY_OF_MONTH).toString() + " " + MONTHS_UR[cal.get(java.util.Calendar.MONTH)]
            if (left > 0) sb.append("یہ ").append(ds).append(" تک چلے گا، یعنی تقریباً ").append(left).append(" دن باقی ہیں۔")
            else sb.append("اس کی مدت ").append(ds).append(" کو ختم ہو چکی ہوگی۔")
        } else sb.append("مدت کا مجھے پیغام سے پتا نہیں چلا۔")
        return sb.toString()
    }

    /** package + balance in one answer (used by the Live tool sim_status) */
    fun status(c: Context): String {
        val parts = ArrayList<String>()
        parts.add(pkgAnswer(c))
        if (p(c).contains("bal100")) parts.add(balAnswer(c))
        return parts.joinToString(" ")
    }

    private fun dataAnswer(c: Context): String {
        scanInbox(c)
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
            val txt = body.toString()
            val k = parse(sender, txt)
            val mo = parseMoney(sender, txt)
            if (k == null && (mo == null || (mo.loaded == null && mo.balance == null))) { fin(); return }
            val key = (sender + txt).hashCode()
            val sp = p(c)
            if (sp.getInt("lastKey", 0) == key && System.currentTimeMillis() - sp.getLong("lastKeyAt", 0L) < 60000L) { fin(); return }
            sp.edit().putInt("lastKey", key).putLong("lastKeyAt", System.currentTimeMillis()).apply()
            val bal = mo?.balance
            if (bal != null) saveBalance(c, bal)
            val say: String? = if (k != null) { activate(c, k); summary(k) } else if (mo != null && mo.loaded != null) loadSummary(mo) else null
            if (say == null) { fin(); return }
            ui.postDelayed({ fin() }, 9500L)
            speak(c, say, fin, 0L)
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

    private val BALW = Regex("(بیلنس|بیلینس|balance|\\bbal\\b|credit|کریڈٹ|बैलेंस|پیسے|paise|paisay|rupay|रुपये|روپے)")
    private val TELL = Regex("(بتا|سنا|batao|bata|बता|check|چیک|what|kya|کیا)")
    private val PKGW = Regex("(पैकेज|پیکج|package|pakage|pkg|पैक)")
    private val PKGQ = Regex("(कौन|कौनसा|कौन सा|کون|کونسا|کونسی|kaun|which|लगा|لگا|active|एक्टिव|ایکٹو|कब तक|کب تک|कितनी देर|کتنی دیر|चलेगा|چلے گا|valid|expiry|मियाद|مدت|वैलिडिटी|ویلیڈیٹی)")
    @Volatile private var askKind = 0

    /** true for "how much data / balance is left"; the kind is remembered for answer() */
    fun detect(texts: List<String>): Boolean {
        for (x in texts) {
            val t = x.lowercase().replace(Regex("[\\p{P}\\u200c\\u200d]"), " ").replace(Regex("\\s+"), " ").trim()
            val d = ASK.containsMatchIn(t) && DATA.containsMatchIn(t)
            val b = BALW.containsMatchIn(t) && (ASK.containsMatchIn(t) || TELL.containsMatchIn(t))
            val k = PKGW.containsMatchIn(t) && PKGQ.containsMatchIn(t)
            if (d || b || k) { askKind = (if (d) 1 else 0) or (if (b) 2 else 0) or (if (k) 4 else 0); return true }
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
    fun speak(c: Context, text: String, done: (() -> Unit)?, delayMs: Long = 0L) {
        val app = c.applicationContext
        val t0 = System.currentTimeMillis()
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
                        val wait = maxOf(0L, delayMs - (System.currentTimeMillis() - t0))
                        ui.postDelayed({ try { t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "sim") } catch (e: Exception) { fin() } }, wait)
                    } else ui.post { fin() }
                }
                ui.postDelayed({ fin() }, 30000L + delayMs)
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
