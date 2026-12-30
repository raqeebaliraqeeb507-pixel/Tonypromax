package com.tony.promax

import android.content.ContentValues
import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.BatteryManager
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
    /** optional on-device AI (AICore / Gemini Nano) hook: short answer or null. Unset = local matcher only. */
    @Volatile var localAi: ((String) -> String?)? = null

    fun model(c: Context): Model? = synchronized(this) { voskModel ?: File(c.filesDir, MODEL_NAME).takeIf { it.exists() }?.let { Model(it.absolutePath) }.also { voskModel = it } }
    @Volatile private var armAfterSpeech = false
    /** called when TTS finishes: free the mic and start the 15 s command window */
    fun onSpoken() {
        if (!armAfterSpeech) return
        armAfterSpeech = false
        val n = System.currentTimeMillis()
        muteUntil = n + 250L
        awakeUntil = n + 15000L
    }
    fun hasWake(c: Context, t: String) = wakeRegex(c).containsMatchIn(t.lowercase())

    // ---- wake-word-only interruption while the device voice is talking ----
    @Volatile var onBarge: (() -> Unit)? = null
    @Volatile private var spokenHasWake = false
    private var watcher: SpeechService? = null
    private var watchGen = 0
    private var watching = false

    fun watchWake(c: Context, saying: String) {
        if (hasWake(c, saying)) spokenHasWake = true      // would hear itself
        if (offline || watching) return                   // offline: the main Vosk listener does it
        watching = true
        val gen = ++watchGen
        Thread {
            val s = try { model(c)?.let { SpeechService(Recognizer(it, 16000f), 16000f) } } catch (e: Exception) { null }
            ui.post {
                if (s == null) return@post
                if (gen != watchGen) { s.shutdown(); return@post }
                watcher = s
                s.startListening(object : RecognitionListener {
                    fun check(j: String?, key: String) {
                        val t = try { JSONObject(j ?: return).optString(key) } catch (e: Exception) { return }
                        if (gen == watchGen && !spokenHasWake && hasWake(c, t)) { stopWatch(); onBarge?.invoke() }
                    }
                    override fun onPartialResult(h: String?) { check(h, "partial") }
                    override fun onResult(h: String?) { check(h, "text") }
                    override fun onFinalResult(h: String?) { }
                    override fun onError(e: Exception?) { }
                    override fun onTimeout() { }
                })
            }
        }.start()
    }

    fun stopWatch() {
        watchGen++
        watching = false
        spokenHasWake = false
        val s = watcher ?: return
        watcher = null
        try { s.stop(); s.shutdown() } catch (e: Exception) { }
    }

    /** after an interruption: open the mic and wait for the next command */
    fun afterBarge() {
        armAfterSpeech = false
        muteUntil = 0L
        awakeUntil = System.currentTimeMillis() + 15000L
    }

    // ---- find my phone ----
    private val FIND = Regex("(فون|موبائل|फोन|फ़ोन|मोबाइल|phone|mobile).{0,14}(کہاں|کدھر|ڈھونڈ|कहां|कहाँ|किधर|ढूंढ|ढूँढ|kahan|dhund|find)|(ڈھونڈ|ढूंढ|ढूँढ|find).{0,14}(فون|موبائل|फोन|मोबाइल|phone)")
    private val FOUND = Regex("مل گیا|بند کرو|بند کر دو|मिल गया|बंद करो|बंद कर दो|mil gaya|band karo")
    private var ring: android.media.Ringtone? = null
    private var oldAlarmVol = 0
    private var ringLoop: Runnable? = null

    /** null: not a finder command; "": ringing started (stay quiet); else reply */
    fun finder(c: Context, t: String): String? {
        val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val s = t.lowercase()
        if (ring != null && FOUND.containsMatchIn(s)) { stopRing(c); return "جی سر، گھنٹی بند کر دی۔" }
        if (!FIND.containsMatchIn(s)) return null
        if (ring != null) return ""
        return try {
            val uri = android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_ALARM)
            val r = android.media.RingtoneManager.getRingtone(c.applicationContext, uri)!!
            r.audioAttributes = android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ALARM).build()
            oldAlarmVol = am.getStreamVolume(AudioManager.STREAM_ALARM)
            am.setStreamVolume(AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
            ring = r
            val end = System.currentTimeMillis() + 120000L      // safety stop after 2 minutes
            ringLoop = object : Runnable {
                override fun run() {
                    if (System.currentTimeMillis() > end) { stopRing(c); return }
                    if (!r.isPlaying) r.play()
                    ui.postDelayed(this, 500)
                }
            }.also { ui.post(it) }
            ""
        } catch (e: Exception) { "الارم گھنٹی نہیں بج سکی۔" }
    }

    private fun stopRing(c: Context) {
        ringLoop?.let { ui.removeCallbacks(it) }; ringLoop = null
        try { ring?.stop() } catch (e: Exception) { }
        ring = null
        try { (c.getSystemService(Context.AUDIO_SERVICE) as AudioManager).setStreamVolume(AudioManager.STREAM_ALARM, oldAlarmVol, 0) } catch (e: Exception) { }
    }

    // ---- torch with a time limit ----
    private var torchJob: Runnable? = null
    private var torchLock: android.os.PowerManager.WakeLock? = null

    private fun torch(c: Context, on: Boolean): Boolean = try {
        val cm = c.getSystemService(Context.CAMERA_SERVICE) as android.hardware.camera2.CameraManager
        val id = cm.cameraIdList.first { cm.getCameraCharacteristics(it).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
        cm.setTorchMode(id, on); true
    } catch (e: Exception) { false }

    fun cancelTorchTimer() {
        torchJob?.let { ui.removeCallbacks(it) }; torchJob = null
        try { torchLock?.let { if (it.isHeld) it.release() } } catch (e: Exception) { }
        torchLock = null
    }

    fun torchTimer(c: Context, minutes: Double): String {
        cancelTorchTimer()
        if (!torch(c, true)) return "ٹارچ آن نہیں ہو سکی۔"
        val ms = (minOf(minutes, 180.0) * 60000).toLong()
        val app = c.applicationContext
        torchLock = (app.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager)
            .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "tony:torch").apply { acquire(ms + 5000) }
        torchJob = Runnable { torch(app, false); cancelTorchTimer() }.also { ui.postDelayed(it, ms) }
        val m = minOf(minutes, 180.0)
        return "ٹارچ ${if (m == Math.rint(m)) m.toInt().toString() else m.toString()} منٹ کے لیے آن کر دی ہے۔"
    }

    /** timed torch command; an "off" command only cancels the timer and returns null */
    fun torchCmd(c: Context, t: String): String? {
        val w = tokens(t)
        if (w.none { it in set("ٹارچ टॉर्च टार्च torch فلیش फ्लैश flash") }) return null
        if (has(t, OFF)) { cancelTorchTimer(); return null }
        if (w.any { it in set("بعد बाद baad یاد याद") }) return null
        var min = 0.0
        for (i in 1 until w.size) {
            val f = if (w[i] in MINW) 1.0 else if (w[i] in HOURW) 60.0 else continue
            min += (w[i - 1].toIntOrNull()?.toDouble() ?: NUMS[w[i - 1]] ?: continue) * f
        }
        return if (min > 0) torchTimer(c, min) else null
    }

    fun mute(ms: Long) { muteUntil = System.currentTimeMillis() + ms }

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

    @Synchronized private fun tick() {
        if (disabled) return
        val noNet = (ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).activeNetwork == null
        if (probe()) { good++; bad = 0 } else { good = 0; bad = if (noNet) 4 else bad + 1 }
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
                val rec = Recognizer(model(ctx)!!, 16000f)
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
        override fun onPartialResult(h: String?) {
            // while speaking, only the wake word interrupts
            if (offline && System.currentTimeMillis() < muteUntil && !spokenHasWake &&
                hasWake(ctx, try { JSONObject(h ?: return).optString("partial") } catch (e: Exception) { "" })) { muteUntil = 0L; onBarge?.invoke() }
        }
        override fun onResult(h: String?) { handleVosk(h) }
        override fun onFinalResult(h: String?) { handleVosk(h) }
        override fun onError(e: Exception?) { }
        override fun onTimeout() { }
    }

    private fun wakeRegex(c: Context = ctx): Regex {
        val raw = c.getSharedPreferences("TonyPrefs", Context.MODE_PRIVATE).getString("wake_name", "")?.trim().orEmpty()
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
        if (hasWake(ctx, t) || now < awakeUntil) finder(ctx, t)?.let { awakeUntil = 0; if (it.isNotEmpty()) speak(it); return }
        if (now < muteUntil) return
        if (TonyMasterUnlock.busy()) { TonyMasterUnlock.handle(ctx, listOf(t))?.let { speak(it) }; return }
        val m = wakeRegex().find(t)
        if (m != null) {
            val rest = (t.substring(0, m.range.first) + " " + t.substring(m.range.last + 1)).trim()
            if (rest.length < 2 || rest in setOf("सर", "جی", "سر", "जी", "sir")) {
                muteUntil = now + 6000L   // upper limit; onSpoken() ends it earlier
                awakeUntil = 0L
                ui.post {
                    armAfterSpeech = true
                    try { say("حکم کریں سر") } catch (e: Exception) { }
                    ui.postDelayed({ onSpoken() }, 6000L)
                }
            } else handleText(rest, true)
        } else if (now < awakeUntil) {
            if (Regex("(हुक्म|हुकम|حکم) (करें|करे|کریں)").containsMatchIn(t)) return   // own echo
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
        "mujhe", "मुझे", "please", "ek", "a", "the", "to", "ke", "के", "ka", "का", "ki", "की", "मिलाओ", "मिला", "ملاؤ", "ملا")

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

    // ---------------- date / open app / timed lock ----------------
    private fun set(s: String) = s.split(" ").toSet()
    private val LOCKW = set("lock लॉक लाक लोक لاک")
    private val MINW = set("منٹ منٹس मिनट मिनटों minute minutes min")
    private val HOURW = set("گھنٹہ گھنٹے گھنٹا گھنٹوں घंटा घंटे घंटों घण्टा घण्टे hour hours ghanta ghante")
    private val OPENW = set("کھولو کھول کھولیں खोलो खोल खोलें खोलिए open kholo khol ओपन اوپن")
    private val FILL = set("کو کی کا کے لیے لئے تک کر دو دیں دے کرو ایپ اپلیکیشن میری میرا اور ذرا پلیز को की का के लिए तक कर दो दें दे करो ऐप एप एप्लिकेशन मेरा मेरी और ज़रा प्लीज app ko ki ka ke liye kar do karo please the for")
    private val NUMS: Map<String, Double> by lazy {
        val m = HashMap<String, Double>()
        listOf("ایک دو تین چار پانچ چھ سات آٹھ نو دس گیارہ بارہ تیرہ چودہ پندرہ سولہ سترہ اٹھارہ انیس بیس اکیس بائیس تئیس چوبیس پچیس چھبیس ستائیس اٹھائیس انتیس تیس",
            "एक दो तीन चार पांच छह सात आठ नौ दस ग्यारह बारह तेरह चौदह पंद्रह सोलह सत्रह अठारह उन्नीस बीस इक्कीस बाईस तेईस चौबीस पच्चीस छब्बीस सत्ताईस अट्ठाईस उनतीस तीस")
            .forEach { l -> l.split(" ").forEachIndexed { i, w -> m[w] = i + 1.0 } }
        "پینتیس:35 चालीस:40 پینتالیس:45 पैंतालीस:45 पैंतीस:35 چالیس:40 پچاس:50 पचास:50 پچپن:55 पचपन:55 ساٹھ:60 साठ:60 نوے:90 नब्बे:90 पाँच:5 छे:6 آدھا:0.5 آدھے:0.5 आधा:0.5 आधे:0.5 ڈیڑھ:1.5 डेढ़:1.5 ڈھائی:2.5 ढाई:2.5"
            .split(" ").forEach { val p = it.split(":"); m[p[0]] = p[1].toDouble() }
        m
    }
    private val APPS by lazy {
        listOf("whatsapp" to "(व्हाट्स|वाट्स|वॉट्स|व्हाट्सए) ?(ऐप|एप|अप|प)?|واٹس ?(ایپ|اپ)", "youtube" to "यू ?ट्यूब|یو ?ٹیوب",
            "facebook" to "फेस ?बुक|فیس ?بک", "instagram" to "इंस्टाग्राम|इंस्टा|انسٹاگرام|انسٹا", "tiktok" to "टिक ?(टॉक|टोक)|ٹک ?ٹاک",
            "chrome" to "क्रोम|کروم", "settings" to "सेटिंग्स|सेटिंग|سیٹنگز|سیٹنگ", "gallery" to "गैलरी|گیلری", "maps" to "मैप्स|मैप|میپس|میپ",
            "calculator" to "कैलकुलेटर|کیلکولیٹر", "messenger" to "मैसेंजर|میسنجر", "play store" to "प्ले ?स्टोर|پلے ?سٹور")
            .map { Regex(it.second) to it.first }
    }

    fun tokens(t: String): List<String> {
        var s = t.lowercase().replace(Regex("[?!,؟۔،।]"), " ").replace(Regex("(\\p{Nd})(?=\\p{L})"), "$1 ")
        for ((r, name) in APPS) s = r.replace(s, name)
        return s.split(Regex("\\s+")).filter { it.isNotEmpty() }
    }

    /** app name to minutes; null when this is not a timed lock command */
    fun parseLock(t: String): Pair<String, Double>? {
        val w = tokens(t)
        if (w.none { it in LOCKW } || w.any { it == "ان" || it == "अन" || it == "un" }) return null
        val used = HashSet<Int>()
        var min = 0.0
        for (i in w.indices) {
            val f = if (w[i] in MINW) 1.0 else if (w[i] in HOURW) 60.0 else continue
            used.add(i)
            val n = w.getOrNull(i - 1)?.let { it.toIntOrNull()?.toDouble() ?: NUMS[it] } ?: continue
            min += n * f
            used.add(i - 1)
        }
        if (used.isEmpty()) return null
        return w.filterIndexed { i, x -> i !in used && x !in LOCKW && x !in FILL }.joinToString(" ") to min
    }

    private fun parseOpen(t: String): String? {
        val w = tokens(t)
        if (w.none { it in OPENW }) return null
        return w.filter { it !in OPENW && it !in FILL }.joinToString(" ").ifEmpty { null }
    }

    private fun isDateQuery(t: String): Boolean {
        val w = tokens(t)
        fun any(s: String) = s.split(" ").any { it in w }
        if (any("کل कल kal")) return false
        val today = any("آج आज aaj today")
        val ask = any("کیا کون کونسا کونسی क्या कौन कौनसा कौनसी kya kaun what بتاؤ بتائیں बताओ बताइए batao")
        return (any("تاریخ तारीख तारीक tareekh tarikh date") && (ask || today)) || (any("دن दिन din day") && today && ask)
    }

    /** task to minutes; null when this is not a "remind me after X" command */
    fun parseReminder(t: String): Pair<String, Double>? {
        val w = tokens(t)
        if (!Regex("یاد (دلا|کرا|کروا)|याद (दिला|करा|करवा)|yaad (dila|kara|karwa)|remind").containsMatchIn(w.joinToString(" "))) return null
        val used = HashSet<Int>()
        var min = 0.0
        for (i in w.indices) {
            val f = if (w[i] in MINW) 1.0 else if (w[i] in HOURW) 60.0 else continue
            val n = w.getOrNull(i - 1)?.let { it.toIntOrNull()?.toDouble() ?: NUMS[it] } ?: continue
            min += n * f
            used.add(i); used.add(i - 1)
        }
        if (min <= 0.0) return null
        for (i in w.indices) if (w[i] in set("یاد याद yaad remind")) { used.add(i); used.add(i + 1) }
        val drop = set("بعد میں مجھے बाद में मुझे baad mein after me mujhe")
        val task = w.filterIndexed { i, x -> i !in used && x !in drop }.toMutableList()
        val tail = set("دینا دو دیں دینے ہے کا کی کرنا कर देना दो दें है का की करना dena do hai karna")
        while (task.isNotEmpty() && task.last() in tail) task.removeAt(task.size - 1)
        return task.joinToString(" ") to min
    }

    private fun dateReply(): String {
        val d = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Karachi"))
        val day = "پیر منگل بدھ جمعرات جمعہ ہفتہ اتوار".split(" ")[d.dayOfWeek.value - 1]
        val month = "جنوری فروری مارچ اپریل مئی جون جولائی اگست ستمبر اکتوبر نومبر دسمبر".split(" ")[d.monthValue - 1]
        return "آج $day ہے، ${d.dayOfMonth} $month ${d.year}۔"
    }

    // ---------------- offline phone control ----------------
    private val UP = set("زیادہ بڑھا بڑھاؤ بڑھاو ज्यादा ज़्यादा बढ़ा बढ़ाओ up increase zyada barha barhao")
    private val DOWN = set("کم گھٹا گھٹاؤ کماؤ कम घटा घटाओ down decrease kam")
    private val MORE_NUMS: Map<String, Double> by lazy {
        val m = HashMap<String, Double>()
        listOf("इकतीस बत्तीस तैंतीस चौंतीस पैंतीस छत्तीस सैंतीस अड़तीस उनतालीस चालीस इकतालीस बयालीस तैंतालीस चवालीस पैंतालीस छियालीस सैंतालीस अड़तालीस उनचास पचास इक्यावन बावन तिरपन चौवन पचपन छप्पन सत्तावन अट्ठावन उनसठ साठ इकसठ बासठ तिरसठ चौंसठ पैंसठ छियासठ सड़सठ अड़सठ उनहत्तर सत्तर इकहत्तर बहत्तर तिहत्तर चौहत्तर पचहत्तर छिहत्तर सतहत्तर अठहत्तर उनासी अस्सी इक्यासी बयासी तिरासी चौरासी पचासी छियासी सत्तासी अट्ठासी नवासी नब्बे इक्यानवे बानवे तिरानवे चौरानवे पचानवे छियानवे सत्तानवे अट्ठानवे निन्यानवे सौ",
            "اکتیس بتیس تینتیس چونتیس پینتیس چھتیس سینتیس اڑتیس انتالیس چالیس اکتالیس بیالیس تینتالیس چوالیس پینتالیس چھیالیس سینتالیس اڑتالیس انچاس پچاس اکاون باون ترپن چون پچپن چھپن ستاون اٹھاون انسٹھ ساٹھ اکسٹھ باسٹھ تریسٹھ چونسٹھ پینسٹھ چھیاسٹھ سڑسٹھ اڑسٹھ انہتر ستر اکہتر بہتر تہتر چوہتر پچھتر چھہتر ستتر اٹھتر اناسی اسی اکیاسی بیاسی تراسی چوراسی پچاسی چھیاسی ستاسی اٹھاسی نواسی نوے اکانوے بانوے ترانوے چورانوے پچانوے چھیانوے ستانوے اٹھانوے ننانوے سو")
            .forEach { l -> l.split(" ").forEachIndexed { i, w -> m[w] = i + 31.0 } }
        m
    }

    fun math(t: String): String? {
        val w = tokens(t.replace(Regex("([+*×÷/])"), " $1 "))
        fun any(s: String) = s.split(" ").any { it in w }
        val op = when {
            any("جمع پلس प्लस जमा जोड़ो plus +") -> '+'
            any("تفریق منفی مائنس माइनस घटा घटाओ minus") -> '-'
            any("ضرب गुणा इंटू into times multiply × *") -> '*'
            any("تقسیم भाग बटा divide ÷ /") -> '/'
            else -> return null
        }
        val n = ArrayList<Double>()
        for (i in w.indices) {
            if ((w[i] == "دو" || w[i] == "दो") && (w.getOrNull(i - 1) == "کر" || w.getOrNull(i - 1) == "कर")) continue
            val v = w[i].toIntOrNull()?.toDouble() ?: NUMS[w[i]] ?: MORE_NUMS[w[i]] ?: continue
            if ((w[i] == "سو" || w[i] == "सौ") && i > 0 && n.isNotEmpty() && (w[i - 1] in NUMS)) n[n.lastIndex] = n.last() * 100 else n.add(v)
        }
        if (n.size != 2) return null
        if (op == '/' && n[1] == 0.0) return "صفر پر تقسیم نہیں ہو سکتی۔"
        val r = when (op) { '+' -> n[0] + n[1]; '-' -> n[0] - n[1]; '*' -> n[0] * n[1]; else -> n[0] / n[1] }
        val s = if (r == Math.rint(r)) r.toLong().toString() else String.format(Locale.US, "%.2f", r)
        return "جواب ہے $s۔"
    }

    private fun phone(t: String): String? {
        val w = tokens(t)
        fun any(s: String) = s.split(" ").any { it in w }
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val up = w.any { it in UP }
        val down = w.any { it in DOWN }
        // never hijack a note or an outgoing message
        if (has(t, NOTE) || (has(t, SMS) && any("بھیجو भेजो send bhejo لکھو लिखो"))) return null

        if (any("پینل पैनल panel")) {
            val s = TonyAccessService.instance ?: return "ایکسیسبیلٹی آن کریں۔"
            s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)
            return "پینل کھول دیا ہے۔"
        }
        if (any("بیٹری چارجنگ चार्जिंग बैटरी battery charging")) {
            if (any("سیور सेवर saver")) return null
            val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
            val pct = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / maxOf(1, i.getIntExtra(BatteryManager.EXTRA_SCALE, 100))
            val st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
            return "بیٹری $pct فیصد ہے اور فون " + if (charging) "چارج ہو رہا ہے۔" else "چارج نہیں ہو رہا۔"
        }
        val msg = any("میسج پیغام मैसेज message sms एसएमएस")
        if (msg && any("آخری आखिरी आखरी पिछला پچھلا last akhri")) return lastSms()
        if (msg && any("ٹون टोन tone")) {
            val off = has(t, OFF)
            if (!off && !has(t, ON)) return null
            val p = ctx.getSharedPreferences("TonyPrefs", Context.MODE_PRIVATE)
            val ring = am.getStreamVolume(AudioManager.STREAM_RING)
            val old = am.getStreamVolume(AudioManager.STREAM_NOTIFICATION)
            return try {
                if (off && old > 0) p.edit().putInt("saved_notif", old).apply()
                val v = if (off) 0 else p.getInt("saved_notif", am.getStreamMaxVolume(AudioManager.STREAM_NOTIFICATION) / 2)
                am.setStreamVolume(AudioManager.STREAM_NOTIFICATION, v, 0)
                if (am.getStreamVolume(AudioManager.STREAM_RING) != ring) {
                    am.setStreamVolume(AudioManager.STREAM_NOTIFICATION, old, 0)
                    am.setStreamVolume(AudioManager.STREAM_RING, ring, 0)
                    "اس فون میں میسج اور رنگ کی آواز جڑی ہوئی ہے، اس لیے تبدیلی نہیں کی۔"
                } else if (off) "میسج ٹون بند کر دی ہے۔" else "میسج ٹون آن کر دی ہے۔"
            } catch (e: SecurityException) { "اس کے لیے Do Not Disturb کی اجازت دیں۔" }
        }
        if (any("رنگ रिंग ring رنگٹون रिंगटोन ringtone") && any("دیکھو چیک देखो चेक check dekho")) {
            val vol = am.getStreamVolume(AudioManager.STREAM_RING)
            return when {
                am.ringerMode == AudioManager.RINGER_MODE_VIBRATE -> "فون تھرتھراہٹ پر ہے، رنگ ٹون نہیں بجے گی۔"
                am.ringerMode == AudioManager.RINGER_MODE_SILENT || vol == 0 -> "رنگ ٹون بند ہے۔"
                else -> "رنگ ٹون چالو ہے، آواز $vol از ${am.getStreamMaxVolume(AudioManager.STREAM_RING)} ہے۔"
            }
        }
        val mode = when {
            any("خاموش سائلنٹ साइलेंट खामोश silent") -> AudioManager.RINGER_MODE_SILENT
            any("تھرتھراہٹ وائبریشن وائبریٹ वाइब्रेट वाइब्रेशन vibrate vibration") -> AudioManager.RINGER_MODE_VIBRATE
            any("عام نارمل नॉर्मल सामान्य normal") && any("حالت موڈ فون मोड फोन mode phone") -> AudioManager.RINGER_MODE_NORMAL
            else -> null
        }
        if (mode != null) return try {
            am.ringerMode = mode
            when (mode) { AudioManager.RINGER_MODE_SILENT -> "فون خاموش کر دیا ہے۔"; AudioManager.RINGER_MODE_VIBRATE -> "فون تھرتھراہٹ پر کر دیا ہے۔"; else -> "فون عام حالت میں ہے۔" }
        } catch (e: SecurityException) {
            try { ctx.startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (x: Exception) { }
            "Do Not Disturb کی اجازت آن کریں۔"
        }
        if ((up || down) && any("والیوم آواز گھنٹی رنگ वॉल्यूम वाल्यूम आवाज आवाज़ घंटी रिंग volume awaz")) {
            val st = if (any("گھنٹی رنگ घंटी रिंग ring")) AudioManager.STREAM_RING else AudioManager.STREAM_MUSIC
            val steps = if (any("تھوڑی تھوڑا थोड़ा थोड़ी thori thora")) 1 else 2
            return try {
                repeat(steps) { am.adjustStreamVolume(st, if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI) }
                if (up) "آواز بڑھا دی ہے۔" else "آواز کم کر دی ہے۔"
            } catch (e: SecurityException) { "Do Not Disturb کی وجہ سے آواز نہیں بدل سکی۔" }
        }
        if ((up || down) && any("روشنی برائٹنس रोशनी ब्राइटनेस brightness")) return brightness(up)
        if (any("ڈیٹا डेटा डाटा data") && (has(t, ON) || has(t, OFF))) return TonyQuickToggle.toggle("mobile_data", onOff(t) ?: "on")
        val screen = any("اسکرین سکرین स्क्रीन screen")
        if (((screen && any("لاک बंद بند लॉक लाक lock off")) || (any("فون फोन phone") && any("لاک लॉक लाक lock"))) && !any("دیکھنا देखना dekhna"))
            return if (ScreenLockTool.lock().startsWith("OK")) "اسکرین لاک کر دی ہے۔" else "اسکرین لاک نہیں ہو سکی، ایکسیسبیلٹی چیک کریں۔"
        return math(t)
    }

    private fun brightness(up: Boolean): String {
        val done = if (up) "روشنی بڑھا دی ہے۔" else "روشنی کم کر دی ہے۔"
        if (android.provider.Settings.System.canWrite(ctx))
            return if (TonySystem.set(ctx, "brightness", if (up) "up" else "down", true).startsWith("DONE")) done else "روشنی نہیں بدل سکی۔"
        val s = TonyAccessService.instance ?: return "WRITE_SETTINGS یا ایکسیسبیلٹی کی اجازت دیں۔"
        s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)
        Thread.sleep(900)
        val q = java.util.ArrayDeque<android.view.accessibility.AccessibilityNodeInfo>()
        s.rootInActiveWindow?.let { q.add(it) }
        var ok = false
        while (q.isNotEmpty() && !ok) {
            val n = q.removeFirst()
            val c = n.className?.toString().orEmpty()
            if (c.contains("SeekBar") || c.contains("Slider")) {
                val a = if (up) android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                ok = n.performAction(a)
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { q.add(it) }
        }
        s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        return if (ok) done else "روشنی کا سلائیڈر نہیں ملا۔"
    }

    private fun lastSms(): String {
        if (ctx.checkSelfPermission(android.Manifest.permission.READ_SMS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            return "پیغام پڑھنے کی اجازت دیں۔"
        ctx.contentResolver.query(android.net.Uri.parse("content://sms/inbox"), arrayOf("address", "body"), null, null, "date DESC")?.use { c ->
            if (c.moveToFirst()) return "آخری پیغام ${c.getString(0)} کی طرف سے ہے: ${c.getString(1)}"
        }
        return "کوئی پیغام نہیں ملا۔"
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
        torchCmd(ctx, t)?.let { return it }
        TonyMasterUnlock.handle(ctx, listOf(t))?.let { return it }
        if (t.contains("call assist") || t.contains("کال اسسٹ") || t.contains("कॉल असिस्ट")) {
            val off = t.contains("بند") || t.contains("آف") || t.contains("band") || t.contains("off") || t.contains("stop") || t.contains("बंद")
            return TonyCall.setCallAssist(ctx, !off)
        }
        parseReminder(t)?.let { (task, min) -> return TonyReminder.set(ctx, task, min) }
        parseLock(t)?.let { (app, min) ->
            if (app.isEmpty()) return "کون سی ایپ لاک کرنی ہے؟"
            if (min <= 0.0) return "کتنی دیر کے لیے لاک کروں؟"
            val r = AppLockTool.lockApp(ctx, app, min)
            return when {
                r.startsWith("OK") -> "$app کو ${Math.ceil(minOf(min, 1440.0)).toInt()} منٹ کے لیے لاک کر دیا ہے۔" +
                    if (TonyAccessService.instance == null) " لیکن ایکسیسبیلٹی آن کریں، تبھی لاک چلے گا۔" else ""
                r.startsWith("NOT_FOUND") -> "$app نام کی ایپ نہیں ملی۔"
                r.startsWith("REFUSED") -> "یہ ایپ حفاظت کی وجہ سے لاک نہیں ہو سکتی۔"
                else -> r
            }
        }
        if (!has(t, SMS) && !has(t, NOTE) && isDateQuery(t)) return dateReply()
        phone(t)?.let { return it }
        if (listOf("سیٹنگ", "setting", "सेटिंग").any { it in t }) TonySettingsOpen.detect(listOf(t))?.let { return TonySettingsOpen.run(ctx, it) }
        if (!has(t, TORCH) && !has(t, WIFI) && !has(t, BT) && !has(t, CAM) && !has(t, NOTE)) parseOpen(t)?.let { app ->
            val r = run("open_app", JSONObject().put("name", app))
            return if (r == "done") "$app کھول دی ہے۔" else r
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
        return localAi?.let { ai -> try { ai(t) } catch (e: Throwable) { null } }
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
