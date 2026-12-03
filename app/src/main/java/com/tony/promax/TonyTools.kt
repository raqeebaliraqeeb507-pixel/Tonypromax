package com.tony.promax

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.ContactsContract
import android.provider.Settings
import android.speech.tts.TextToSpeech
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * ٹونی کے چار کام: وقت/تاریخ، کسان ڈائری، واٹس ایپ/یوٹیوب، وائی فائی/بلوٹوتھ۔
 * ہر فنکشن String? لوٹاتا ہے: null کا مطلب کامیاب، ورنہ بولنے والا اردو پیغام۔
 */
class TonyTools(private val ctx: Context) {

    companion object {
        private const val DIARY_FILE = "kisan_diary.txt"
        private const val DEFAULT_COUNTRY_CODE = "92"   // پاکستان
        private const val WHATSAPP = "com.whatsapp"
        private const val WHATSAPP_BIZ = "com.whatsapp.w4b"
        private const val YOUTUBE = "com.google.android.youtube"
        // Calendar.SUNDAY = 1، اس لیے اتوار سے شروع
        private val DAYS = arrayOf("اتوار", "پیر", "منگل", "بدھ", "جمعرات", "جمعہ", "ہفتہ")
        private val MONTHS = arrayOf(
            "جنوری", "فروری", "مارچ", "اپریل", "مئی", "جون",
            "جولائی", "اگست", "ستمبر", "اکتوبر", "نومبر", "دسمبر"
        )
    }

    // ================= 1. مقامی وقت اور تاریخ =================
    // Calendar فون کے اپنے ٹائم زون کا وقت دیتا ہے۔

    fun timeText(): String {
        val c = Calendar.getInstance(java.util.TimeZone.getTimeZone("Asia/Karachi"))
        val h24 = c.get(Calendar.HOUR_OF_DAY)
        val m = c.get(Calendar.MINUTE)
        val h12 = if (h24 % 12 == 0) 12 else h24 % 12
        val part = when {
            h24 < 4 -> "رات"
            h24 < 12 -> "صبح"
            h24 < 16 -> "دوپہر"
            h24 < 19 -> "شام"
            else -> "رات"
        }
        return if (m == 0) {
            if (h12 == 1) "اس وقت $part کا ایک بجا ہے" else "اس وقت $part کے $h12 بجے ہیں"
        } else {
            "اس وقت $part کے $h12 بج کر $m منٹ ہوئے ہیں"
        }
    }

    fun dateText(): String {
        val c = Calendar.getInstance(java.util.TimeZone.getTimeZone("Asia/Karachi"))
        val day = DAYS[c.get(Calendar.DAY_OF_WEEK) - 1]
        val d = c.get(Calendar.DAY_OF_MONTH)
        val mon = MONTHS[c.get(Calendar.MONTH)]
        val y = c.get(Calendar.YEAR)
        return "آج $day، $d $mon $y ہے"
    }

    fun timeAndDateText(): String = dateText() + "۔ " + timeText()

    // ================= 2. کسان کی روزانہ ڈائری =================
    // فائل: Android/data/com.tony.promax/files/kisan_diary.txt
    // ہر دن کا عنوان خود بنتا ہے اور نوٹ اس کے نیچے جڑتا جاتا ہے۔

    private fun diaryFile(): File {
        val dir = ctx.getExternalFilesDir(null) ?: ctx.filesDir
        return File(dir, DIARY_FILE)
    }

    fun diaryPath(): String = diaryFile().absolutePath

    private fun todayHeader(now: Date): String {
        val cal = Calendar.getInstance().apply { time = now }
        val key = SimpleDateFormat("yyyy-MM-dd", Locale.ENGLISH).format(now)
        return "=== $key (${DAYS[cal.get(Calendar.DAY_OF_WEEK) - 1]}) ==="
    }

    /** آج کی تاریخ کے ساتھ نوٹ فائل کے آخر میں جوڑتا ہے۔ */
    fun addNote(text: String): Boolean {
        val clean = text.trim()
        if (clean.isEmpty()) return false
        return try {
            val f = diaryFile()
            val now = Date()
            val header = todayHeader(now)
            val time = SimpleDateFormat("hh:mm a", Locale.ENGLISH).format(now)
            val hasHeader = f.exists() && f.readLines(Charsets.UTF_8).any { it == header }
            val sb = StringBuilder()
            if (!hasHeader) {
                if (f.exists() && f.length() > 0) sb.append("\n")
                sb.append(header).append("\n")
            }
            sb.append("• ").append(time).append(" — ").append(clean).append("\n")
            f.appendText(sb.toString(), Charsets.UTF_8)
            true
        } catch (e: Exception) {
            false
        }
    }

    /** آج کے سب نوٹ بولنے کے لیے ایک جملے میں۔ */
    fun readToday(): String {
        val f = diaryFile()
        if (!f.exists()) return "آج کا کوئی نوٹ نہیں ہے"
        val header = todayHeader(Date())
        var inToday = false
        val notes = ArrayList<String>()
        try {
            for (line in f.readLines(Charsets.UTF_8)) {
                if (line.startsWith("=== ")) { inToday = (line == header); continue }
                if (inToday && line.startsWith("• ")) {
                    notes.add(line.substringAfter(" — ", line.removePrefix("• ")))
                }
            }
        } catch (e: Exception) {
            return "ڈائری پڑھی نہیں جا سکی"
        }
        if (notes.isEmpty()) return "آج کا کوئی نوٹ نہیں ہے"
        val sb = StringBuilder("آج کے ${notes.size} نوٹ ہیں۔ ")
        notes.forEachIndexed { i, n -> sb.append("نوٹ ${i + 1}: ").append(n).append("۔ ") }
        return sb.toString().trim()
    }

    // ================= 3. واٹس ایپ اور یوٹیوب =================

    private fun installed(pkg: String): Boolean = try {
        ctx.packageManager.getPackageInfo(pkg, 0)
        true
    } catch (e: Exception) {
        false
    }

    private fun start(i: Intent): Boolean = try {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
        true
    } catch (e: Exception) {
        false
    }

    /** فون نمبر کو بین الاقوامی شکل میں بدلتا ہے: 0300... -> 92300... */
    fun normalizeNumber(raw: String): String {
        val plus = raw.trim().startsWith("+")
        val d = raw.filter { it.isDigit() }
        return when {
            plus -> d
            d.startsWith("00") -> d.substring(2)
            d.startsWith("0") -> DEFAULT_COUNTRY_CODE + d.substring(1)
            else -> d
        }
    }

    private fun findNumber(name: String): String? {
        if (ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        val cur = ctx.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ?",
            arrayOf("%$name%"), null
        )
        cur?.use { if (it.moveToFirst()) return it.getString(0) }
        return null
    }

    /**
     * to خالی ہو تو صرف واٹس ایپ کھلتا ہے۔ ورنہ چیٹ کھلتی ہے اور پیغام لکھا ہوا آتا ہے،
     * بھیجنے کا بٹن آپ کو خود دبانا ہوگا (اینڈرائیڈ خود بھیجنے نہیں دیتا)۔
     */
    fun whatsApp(to: String, message: String): String? {
        TonyMessaging.armWaSend()
        val pkg = when {
            installed(WHATSAPP) -> WHATSAPP
            installed(WHATSAPP_BIZ) -> WHATSAPP_BIZ
            else -> null
        } ?: return "واٹس ایپ فون میں انسٹال نہیں ہے"
        if (to.isBlank()) {
            val i = ctx.packageManager.getLaunchIntentForPackage(pkg)
                ?: return "واٹس ایپ نہیں کھل سکا"
            return if (start(i)) null else "واٹس ایپ نہیں کھل سکا"
        }
        val isNumber = to.matches(Regex("[+0-9 ()-]{5,}"))
        if (!isNumber && ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return "رابطوں کی اجازت نہیں ہے، ایپ کو اجازت دیں"
        }
        val raw = if (isNumber) to else findNumber(to)
        if (raw.isNullOrEmpty()) return "یہ نام رابطوں میں نہیں ملا"
        var url = "https://wa.me/" + normalizeNumber(raw)
        if (message.isNotBlank()) url += "?text=" + Uri.encode(message)
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(pkg)
        return if (start(i)) null else "واٹس ایپ چیٹ نہیں کھل سکی"
    }

    /** یوٹیوب میں تلاش۔ ویڈیو خود نہیں چلتی، نتائج میں سے آپ چن لیں۔ */
    fun youtubeSearch(query: String): String? {
        if (installed(YOUTUBE)) {
            if (query.isBlank()) {
                val i = ctx.packageManager.getLaunchIntentForPackage(YOUTUBE)
                if (i != null && start(i)) return null
            } else {
                val i = Intent(Intent.ACTION_SEARCH).setPackage(YOUTUBE).putExtra("query", query)
                if (start(i)) return null
            }
        }
        val url = if (query.isBlank()) "https://www.youtube.com"
        else "https://www.youtube.com/results?search_query=" + Uri.encode(query)
        return if (start(Intent(Intent.ACTION_VIEW, Uri.parse(url)))) null else "یوٹیوب نہیں کھل سکا"
    }

    // ================= 4. وائی فائی اور بلوٹوتھ =================
    // اینڈرائیڈ 10 کے بعد عام ایپ وائی فائی خود آن/آف نہیں کر سکتی،
    // اور اینڈرائیڈ 13 کے بعد بلوٹوتھ بھی نہیں۔ ایسے میں سیٹنگ پینل کھولا جاتا ہے۔

    fun setWifi(on: Boolean): String? {
        val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: return "اس فون میں وائی فائی نہیں ہے"
        if (Build.VERSION.SDK_INT < 29) {
            @Suppress("DEPRECATION")
            val ok = wm.setWifiEnabled(on)
            return if (ok) null else "وائی فائی تبدیل نہیں ہو سکا"
        }
        if (wm.isWifiEnabled == on) return if (on) "وائی فائی پہلے سے آن ہے" else "وائی فائی پہلے سے بند ہے"
        val opened = start(Intent(Settings.Panel.ACTION_WIFI))
        return if (opened) "اینڈرائیڈ کی پابندی کی وجہ سے میں خود وائی فائی نہیں بدل سکتا، پینل کھول دیا ہے، سوئچ دبا دیں"
        else "وائی فائی پینل نہیں کھل سکا"
    }

    fun setBluetooth(on: Boolean): String? {
        val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
            ?: return "اس فون میں بلوٹوتھ نہیں ہے"
        if (Build.VERSION.SDK_INT >= 31 &&
            ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) return "بلوٹوتھ کی اجازت نہیں ہے، ایپ میں اجازت دیں"
        if (adapter.isEnabled == on) return if (on) "بلوٹوتھ پہلے سے آن ہے" else "بلوٹوتھ پہلے سے بند ہے"
        if (Build.VERSION.SDK_INT <= 32) {
            try {
                @Suppress("DEPRECATION")
                val ok = if (on) adapter.enable() else adapter.disable()
                if (ok) return null
            } catch (e: SecurityException) {
            }
        }
        val i = if (on) Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE) else Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
        return if (start(i)) "اینڈرائیڈ کی پابندی کی وجہ سے میں خود بلوٹوتھ نہیں بدل سکتا، اسکرین پر تصدیق یا سیٹنگ دیکھ لیں"
        else "بلوٹوتھ سیٹنگ نہیں کھل سکی"
    }

    fun openMaps(destination: String): String? {
        return try {
            val uri = android.net.Uri.parse("google.navigation:q=" + android.net.Uri.encode(destination))
            val i = android.content.Intent(android.content.Intent.ACTION_VIEW, uri).apply {
                setPackage("com.google.android.apps.maps")
                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (start(i)) null else {
                val web = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://google.com" + android.net.Uri.encode(destination))).apply {
                    addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (start(web)) null else "گوگل میپس نہیں کھل سکا۔"
            }
        } catch (e: Exception) { "نیویگیشن شروع کرنے میں مسئلہ آیا۔" }
    }

}

class TonySpeaker(ctx: Context) : TextToSpeech.OnInitListener {
    private var ready = false
    private var pendingText: String? = null
    private val tts = TextToSpeech(ctx, this)

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) return
        var r = tts.setLanguage(Locale("ur", "PK"))
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
            r = tts.setLanguage(Locale("hi", "IN"))
        }
        ready = true
        pendingText?.let { speak(it); pendingText = null }
    }

    fun speak(text: String) {
        if (!ready) { pendingText = text; return }
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "tony_" + System.currentTimeMillis())
    }

    fun shutdown() {
        try { tts.stop(); tts.shutdown() } catch (e: Exception) { }
    }
}
