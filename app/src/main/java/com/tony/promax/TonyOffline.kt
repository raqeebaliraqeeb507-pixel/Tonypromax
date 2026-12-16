package com.tony.promax

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

/**
 * Smart offline fallback: network + latency monitor, Vosk offline speech, local intent matcher, SQLite notes.
 * Everything here is additive; TonyService only calls start(), handleText(), blockGoogle.
 */
object TonyOffline {
    private const val MODEL_NAME = "vosk-model-small-hi-0.22"
    private const val MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-hi-0.22.zip"
    const val OFFLINE_MSG = "Main abhi offline mode mein chal raha hoon, aap basic settings, calls, aur SMS kar sakte hain."
    private const val ONLINE_MSG = "انٹرنیٹ واپس آ گیا ہے، میں آن لائن موڈ میں ہوں۔"

    @Volatile var offline = false
    @Volatile var blockGoogle = false
    @Volatile var disabled = false
    private var started = false
    private lateinit var ctx: Context
    private lateinit var say: (String) -> Unit
    private lateinit var tool: (String, JSONObject) -> String
    private lateinit var pauseGoogle: () -> Unit
    private lateinit var resumeGoogle: () -> Unit
    private lateinit var onState: (Boolean) -> Unit
    private val ui = Handler(Looper.getMainLooper())
    private val exec: ScheduledExecutorService = Executors.newScheduledThreadPool(2)
    private var bad = 0
    private var good = 0
    private var speechService: SpeechService? = null
    private var voskModel: Model? = null
    @Volatile private var muteUntil = 0L
    @Volatile private var awakeUntil = 0L
    @Volatile private var downloading = false
    private var db: NotesDb? = null

    fun start(c: Context, sayFn: (String) -> Unit, toolFn: (String, JSONObject) -> String,
              pause: () -> Unit, resume: () -> Unit, state: (Boolean) -> Unit) {
        disabled = false
        if (started) return
        started = true
        ctx = c.applicationContext
        say = sayFn; tool = toolFn; pauseGoogle = pause; resumeGoogle = resume; onState = state
        db = NotesDb(ctx)
        ensureModel()
        try {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onLost(network: Network) { exec.execute { tick() } }
                override fun onAvailable(network: Network) { exec.execute { tick() } }
            })
        } catch (e: Exception) { }
        exec.scheduleWithFixedDelay({ try { tick() } catch (e: Exception) { } }, 3, 12, TimeUnit.SECONDS)
    }

    fun shutdown() { disabled = true; offline = false; blockGoogle = false; stopVosk() }

    fun setManualOffline(on: Boolean) {
        if (!started) return
        if (on) {
            blockGoogle = modelDir().exists()
            if (!offline) goOffline()
            if (!blockGoogle) ui.post { try { resumeGoogle() } catch (_: Exception) {} }
        } else {
            blockGoogle = false
            if (offline) goOnline()
        }
    }

    fun modelStatus(): String {
        if (!started) return "ابھی اسسٹنٹ آن نہیں ہے، پہلے Start بٹن دبائیں۔"
        if (modelDir().exists()) return "جی ہاں، آف لائن وائس ماڈل مکمل ڈاؤن لوڈ ہو چکا ہے اور بالکل تیار ہے۔"
        if (downloading) return "آف لائن وائس ماڈل ابھی ڈاؤن لوڈ ہو رہا ہے، براہ کرم ایک منٹ انتظار کریں۔"
        ensureModel()
        return "آف لائن ماڈل ابھی ڈاؤن لوڈ نہیں تھا، میں نے ابھی ڈاؤن لوڈ شروع کر دیا ہے۔"
    }

    // ---------------- network + speed monitor ----------------
    private fun probe(): Boolean {
        return try {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val net = cm.activeNetwork ?: return false
            val nc = cm.getNetworkCapabilities(net) ?: return false
            if (!nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return false
            if (nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                val kb = nc.linkDownstreamBandwidthKbps
                if (kb in 1..250) return false
            }
            val t0 = SystemClock.elapsedRealtime()
            val con = URL("https://www.gstatic.com/generate_204").openConnection() as HttpURLConnection
            con.connectTimeout = 4000
            con.readTimeout = 4000
            con.requestMethod = "GET"
            val code = con.responseCode
            con.disconnect()
            val rtt = SystemClock.elapsedRealtime() - t0
            code in 200..399 && rtt < 2500
        } catch (e: Exception) { false }
    }

    private fun tick() {
        if (disabled) return
        if (probe()) { good++; bad = 0 } else { bad++; good = 0 }
        if (!offline && bad >= 4) goOffline()
        else if (offline && good >= 2) goOnline()
        else if (!offline && good >= 1) ensureModel()
    }

    private fun speak(t: String) {
        muteUntil = System.currentTimeMillis() + 1500L + t.length * 40L
        ui.post { try { say(t) } catch (e: Exception) { } }
    }

    private fun goOffline() {
        offline = true
        if (!modelDir().exists()) {
            blockGoogle = false
            ui.post { try { resumeGoogle() } catch (_: Exception) {} }
        }
        ui.post { try { onState(true) } catch (e: Exception) { } }
        speak(OFFLINE_MSG)
        startVosk()
    }

    private fun goOnline() {
        offline = false
        blockGoogle = false
        stopVosk()
        ui.post { try { onState(false) } catch (e: Exception) { } }
        speak(ONLINE_MSG)
        ui.postDelayed({ try { resumeGoogle() } catch (e: Exception) { } }, 3000)
        ensureModel()
    }

    // ---------------- Vosk offline speech ----------------
    private fun modelDir() = File(ctx.filesDir, MODEL_NAME)

    private fun ensureModel() {
        if (downloading || modelDir().exists()) return
        try {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            // allow 4G download
        } catch (e: Exception) { }
        downloading = true
        if (started) speak("آف لائن وائس ماڈل ڈاؤن لوڈ ہو رہا ہے، براہ کرم ایک منٹ انتظار کریں۔")
        exec.execute {
            try {
                val tmpZip = File(ctx.cacheDir, "vosk.zip")
                val client = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()
                client.newCall(Request.Builder().url(MODEL_URL).build()).execute().use { r ->
                    if (!r.isSuccessful) throw RuntimeException("HTTP " + r.code)
                    r.body!!.byteStream().use { i -> FileOutputStream(tmpZip).use { o -> i.copyTo(o) } }
                }
                val tmpDir = File(ctx.filesDir, "vosk_tmp")
                tmpDir.deleteRecursively(); tmpDir.mkdirs()
                val root = tmpDir.canonicalPath + File.separator
                ZipInputStream(tmpZip.inputStream()).use { z ->
                    var e = z.nextEntry
                    while (e != null) {
                        val out = File(tmpDir, e.name)
                        if (!out.canonicalPath.startsWith(root)) throw RuntimeException("bad zip")
                        if (e.isDirectory) out.mkdirs() else { out.parentFile?.mkdirs(); FileOutputStream(out).use { o -> z.copyTo(o) } }
                        e = z.nextEntry
                    }
                }
                File(tmpDir, MODEL_NAME).renameTo(modelDir())
                tmpDir.deleteRecursively(); tmpZip.delete()
                if (started) speak("آف لائن وائس ماڈل ڈاؤن لوڈ مکمل ہو گیا ہے، اب آف لائن کمانڈز تیار ہیں۔")
            } catch (e: Exception) {
                if (started) speak("آف لائن ماڈل ڈاؤن لوڈ نہیں ہو سکا، انٹرنیٹ چیک کریں۔")
            }
            downloading = false
        }
    }

    private fun startVosk() {
        if (speechService != null) return
        if (!modelDir().exists()) { ensureModel(); return }
        exec.execute {
            try {
                if (voskModel == null) voskModel = Model(modelDir().absolutePath)
                val rec = Recognizer(voskModel!!, 16000f)
                val ss = SpeechService(rec, 16000f)
                blockGoogle = true
                ui.post { try { pauseGoogle() } catch (e: Exception) { } }
                Thread.sleep(800)
                ss.startListening(voskListener)
                speechService = ss
            } catch (e: Exception) {
                blockGoogle = false
                ui.post { try { resumeGoogle() } catch (x: Exception) { } }
            }
        }
    }

    private fun stopVosk() {
        val ss = speechService ?: return
        speechService = null
        try { ss.stop() } catch (e: Exception) { }
        try { ss.shutdown() } catch (e: Exception) { }
    }

    private val voskListener = object : RecognitionListener {
        override fun onPartialResult(h: String?) { }
        override fun onResult(h: String?) { handleVosk(h) }
        override fun onFinalResult(h: String?) { handleVosk(h) }
        override fun onError(e: Exception?) { }
        override fun onTimeout() { }
    }

    private fun wakeRegex(): Regex {
        val raw = ctx.getSharedPreferences("TonyPrefs", Context.MODE_PRIVATE).getString("wake_name", "")?.trim().orEmpty()
        val baseNames = "tony|toni|tonny|toney|ٹونی|ٹوني|ٹانی|टोनी|टॉनी|टोणी|टूनी|तुनी|तोनी|टौनी|धोनी|टनी"
        val names = if (raw.length >= 2) Regex.escape(raw.lowercase()) + "|" + baseNames else baseNames
        return Regex("(" + names + ")")
    }

    private fun handleVosk(json: String?) {
        if (json == null || !offline) return
        val text = try { JSONObject(json).optString("text", "") } catch (e: Exception) { "" }
        val t = text.trim().lowercase()
        if (t.length < 2) return
        val now = System.currentTimeMillis()
        if (now < muteUntil) return
        val m = wakeRegex().find(t)
        if (m != null) {
            val rest = (t.substring(0, m.range.first) + " " + t.substring(m.range.last + 1)).trim()
            if (rest.length < 2) {
                awakeUntil = now + 10000
                speak("جی حکم کریں")
            } else handleText(rest, true)
        } else if (now < awakeUntil) {
            awakeUntil = 0
            handleText(t, true)
        }
    }

    // ---------------- local intents ----------------
    private val ON = listOf("on", "चालू", "ऑन", "खोल", "शुरू", "जला", "चला", "आन", "آن", "چالو", "کھول", "جلا", "چلا")
    private val OFF = listOf("off", "बंद", "बन्द", "ऑफ", "बुझा", "آف", "بند", "بجھا")
    private val TORCH = listOf("torch", "flashlight", "light", "batti", "लाइट", "बत्ती", "لائٹ", "بتی", "टॉर्च", "टार्च", "टोर्च", "फ्लैशलाइट", "फ्लैश", "फ्लेश", "फ्लैस", "ٹارچ", "ٹورچ", "فلیش")
    private val WIFI = listOf("wifi", "wi-fi", "वाईफाई", "वाई फाई", "वाइफाई", "वायफाय", "وائی فائی", "وائفائی")
    private val BT = listOf("bluetooth", "ब्लूटूथ", "ब्लू टूथ", "بلوٹوتھ")
    private val CALL = listOf("call", "कॉल", "फोन", "फ़ोन", "کال", "فون")
    private val SMS = listOf("sms", "एसएमएस", "एस एम एस", "मैसेज", "message", "میسج", "پیغام")
    private val NOTE = listOf("note", "नोट", "نوٹ")
    private val NOTE_SAVE = listOf("likho", "लिखो", "लिख", "save", "सेव", "yaad", "याद", "لکھو", "محفوظ", "یاد")
    private val NOTE_READ = listOf("sunao", "सुनाओ", "सुना", "padho", "पढ़ो", "पढ़", "batao", "बताओ", "دکھاؤ", "سناؤ", "پڑھو", "بتاؤ", "list")
    private val TIME = listOf("time", "समय", "वक्त", "टाइम", "وقت", "ٹائم")
    private val CAM = listOf("camera", "कैमरा", "کیمرہ", "کیمرا")
    private val SWITCH = listOf("switch", "बदल", "पलट", "स्विच", "سوئچ", "بدل", "پلٹ")
    private val LOOK = listOf("dekho", "देखो", "देख", "scan", "دیکھو", "what is this", "kya hai", "क्या है")
    private val DIGITS = mapOf("शून्य" to "0", "ज़ीरो" to "0", "जीरो" to "0", "एक" to "1", "दो" to "2", "तीन" to "3", "चार" to "4",
        "पांच" to "5", "पाँच" to "5", "छह" to "6", "छे" to "6", "सात" to "7", "आठ" to "8", "नौ" to "9")
    private val STOP = setOf("ko", "को", "کو", "karo", "करो", "kar", "कर", "do", "दो", "bhejo", "भेजो", "بھیجو", "کرو", "لگاؤ", "लगाओ",
        "mujhe", "मुझे", "please", "ek", "a", "the", "to", "ke", "के", "ka", "का", "ki", "की")

    private fun has(t: String, l: List<String>) = l.any { t.contains(it) }

    private fun digitsOf(words: List<String>): String {
        val sb = StringBuilder()
        for (w in words) {
            if (w.all { it.isDigit() }) sb.append(w) else DIGITS[w]?.let { sb.append(it) }
        }
        return sb.toString()
    }

    private fun onOff(t: String): String? {
        val off = has(t, OFF)
        val on = has(t, ON)
        return if (off) "off" else if (on) "on" else null
    }

    private fun run(name: String, a: JSONObject): String = try { tool(name, a) } catch (e: Exception) { "ERROR: " + e.message }

    private fun setRadio(name: String, v: String): String {
        val r = run("system_setting", JSONObject().put("name", name).put("value", v).put("confirmed", "yes"))
        val u = r.uppercase()
        return if (u.startsWith("ERROR") || u.contains("MANUAL") || u.contains("NOT_FOUND") || u.contains("DENIED") || u.contains("NEEDS")) {
            TonyQuickToggle.toggle(name, v)
        } else r
    }

    /** returns true if handled. fallback=true => speak a not-understood line when nothing matched. */
    fun handleText(text: String, fallback: Boolean): Boolean {
        val t = text.trim().lowercase()
        if (t.isEmpty()) return false
        Thread {
            val reply: String? = try { route(t) } catch (e: Exception) { "ERROR: " + e.message }
            if (reply != null) speak(short(reply))
            else if (fallback) speak("سر، آپ نے جس بارے میں کہا ہے، وہ اس طرح نہیں آپ اس طرح مجھ سے پوچھ سکتے ہیں: مثلاً ٹارچ آن کرو، وائی فائی کھولو، فلاں کو کال ملاؤ یا ایس ایم ایس بھیجو۔")
        }.start()
        return true
    }

    private fun short(r: String): String = if (r.length > 4000) r.take(4000) else r

    private fun route(t: String): String? {
        if (t.contains("call assist") || t.contains("کال اسسٹ") || t.contains("कॉल असिस्ट")) {
            val off = t.contains("بند") || t.contains("آف") || t.contains("band") || t.contains("off") || t.contains("stop") || t.contains("बंद")
            return TonyCall.setCallAssist(ctx, !off)
        }
        TonyAccessCtl.detect(listOf(t))?.let { return TonyAccessCtl.set(ctx, it) }
        if (TonySimMonitor.detect(listOf(t))) return TonySimMonitor.answer(ctx)
        TonyFeatures.detect(listOf(t))?.let { return TonyFeatures.reply(ctx, it) }
        TonyVoiceStyle.detect(listOf(t))?.let { TonyVoiceStyle.set(ctx, it); return TonyVoiceStyle.confirm(it) }
        val words = t.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if ((t.contains("model") || t.contains("ماڈل") || t.contains("मॉडल")) && (t.contains("download") || t.contains("ڈاؤن") || t.contains("डाउनलोड") || t.contains("offline") || t.contains("آف لائن"))) {
            return modelStatus()
        }
        if (has(t, TORCH)) {
            val v = (onOff(t) ?: "on") == "on"
            val r = run("torch_control", JSONObject().put("on", v))
            if (r.uppercase().startsWith("ERROR")) {
                try {
                    val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as android.hardware.camera2.CameraManager
                    val id = cm.cameraIdList.firstOrNull()
                    if (id != null) { cm.setTorchMode(id, v); return if (v) "فلیش لائٹ آن کر دی ہے" else "فلیش لائٹ بند کر دی ہے" }
                } catch (_: Exception) {}
            }
            return r
        }
        if (has(t, WIFI)) return setRadio("wifi", onOff(t) ?: "on")
        if (has(t, BT)) return setRadio("bluetooth", onOff(t) ?: "on")
        if (has(t, CAM)) {
            return when {
                has(t, SWITCH) -> run("camera_vision", JSONObject().put("action", "switch"))
                has(t, OFF) -> run("camera_vision", JSONObject().put("action", "off"))
                else -> run("scan_environment", JSONObject())
            }
        }
        if (has(t, LOOK) && !has(t, CALL)) return run("scan_environment", JSONObject())
        if (has(t, SMS)) {
            val i = words.indexOfFirst { w -> SMS.any { w.contains(it) } }
            val after = words.drop(i + 1).filter { it !in STOP }
            if (after.isEmpty()) return "ایس ایم ایس کس کو بھیجوں؟"
            val dg = digitsOf(after.take(12))
            val to: String; val body: String
            if (dg.length >= 7) {
                to = dg
                body = after.drop(after.indexOfLast { it.all { c -> c.isDigit() } || DIGITS.containsKey(it) } + 1).joinToString(" ")
            } else { to = after[0]; body = after.drop(1).joinToString(" ") }
            if (body.isBlank()) return "پیغام کیا لکھوں؟"
            return run("send_sms", JSONObject().put("to", to).put("message", body))
        }
        if (has(t, CALL)) {
            val i = words.indexOfFirst { w -> CALL.any { w.contains(it) } }
            val rest = (words.take(i) + words.drop(i + 1)).filter { it !in STOP }
            if (rest.isEmpty()) return "کس کو کال کروں؟"
            val dg = digitsOf(rest)
            val who = if (dg.length >= 7) dg else rest.joinToString(" ")
            return run("call_contact", JSONObject().put("name", who))
        }
        if (has(t, NOTE) || has(t, listOf("yaad rakh", "याद रख", "یاد رکھ"))) {
            val read = has(t, NOTE_READ) && !has(t, listOf("likho", "लिखो", "لکھو"))
            if (read) {
                val l = db?.last(5) ?: emptyList()
                return if (l.isEmpty()) "کوئی نوٹ محفوظ نہیں ہے" else "آپ کے نوٹس: " + l.joinToString("۔ ")
            }
            val idx = words.indexOfFirst { w -> NOTE_SAVE.any { w.contains(it) } }
            var body = if (idx >= 0) words.drop(idx + 1) else words
            body = body.filter { w -> !NOTE.any { w.contains(it) } }
            val b = body.joinToString(" ").trim()
            if (b.isEmpty()) return "نوٹ میں کیا لکھوں؟"
            db?.add(b)
            return "نوٹ محفوظ کر لیا"
        }
        if (has(t, TIME)) {
            return SimpleDateFormat("hh:mm a", Locale.US).format(Date()).let { "ابھی وقت ہے $it" }
        }
        if (t.contains("date") || t.contains("tareekh") || t.contains("تاریخ") || t.contains("तारीख")) {
            return java.text.SimpleDateFormat("dd MMMM yyyy", java.util.Locale.US).format(java.util.Date()).let { "آج کی تاریخ ہے $it" }
        }
        if (t.contains("open") || t.contains("kholo") || t.contains("کھولو") || t.contains("खोलो")) {
            val clean = t.replace(Regex("open|kholo|کھولو|खोलो|app|ایپ|کو|को"), "").trim()
            val pm = ctx.packageManager
            for (app in pm.getInstalledApplications(0)) {
                val lbl = pm.getApplicationLabel(app).toString().lowercase()
                if (clean.isNotEmpty() && (lbl.contains(clean) || clean.contains(lbl))) {
                    pm.getLaunchIntentForPackage(app.packageName)?.let {
                        it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        ctx.startActivity(it)
                        return "${pm.getApplicationLabel(app)} کھول دیا ہے"
                    }
                }
            }
        }
        return null
    }

    // ---------------- notes DB ----------------
    private class NotesDb(c: Context) : SQLiteOpenHelper(c, "tony_offline.db", null, 1) {
        override fun onCreate(d: SQLiteDatabase) {
            d.execSQL("CREATE TABLE notes(id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER, body TEXT)")
        }
        override fun onUpgrade(d: SQLiteDatabase, o: Int, n: Int) { }
        fun add(b: String) {
            val v = ContentValues()
            v.put("ts", System.currentTimeMillis()); v.put("body", b)
            writableDatabase.insert("notes", null, v)
        }
        fun last(n: Int): List<String> {
            val out = ArrayList<String>()
            readableDatabase.rawQuery("SELECT body FROM notes ORDER BY id DESC LIMIT " + n, null).use { c ->
                while (c.moveToNext()) out.add(c.getString(0))
            }
            return out
        }
    }
}
