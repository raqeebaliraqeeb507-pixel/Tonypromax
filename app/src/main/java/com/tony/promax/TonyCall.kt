package com.tony.promax

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import java.util.Locale

/**
 * Incoming call announcer: rings 7 s normally, then lowers the ringtone, maxes the media volume, says who is calling
 * and listens 10 s for pick up / decline. Everything is restored afterwards.
 */
object TonyCall {
    private const val RING_WAIT = 7000L
    @Volatile var callAssistMode: Boolean = false
    private var assistInCall = false
    private const val LISTEN_MS = 10000L
    private var vosk: org.vosk.android.SpeechService? = null
    private var voskBusy = false
    private var voskFailed = false
    private val focus = AudioManager.OnAudioFocusChangeListener { }
    private val ui = Handler(Looper.getMainLooper())
    @Volatile private var number: String? = null
    private var ringing = false
    private var modified = false
    private var decided = false
    private var origRing = -1
    private var origMusic = -1
    private var origMode = -1
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var rec: SpeechRecognizer? = null
    private var announceRun: Runnable? = null
    private var endRun: Runnable? = null
    private var receiver: BroadcastReceiver? = null

    private val DECLINE = Regex("(نہ\\s*اٹھا|نا\\s*اٹھا|نہیں|نہی|کاٹ|کٹ\\s*کر|ریجیکٹ|\\bna\\s*utha|\\bnahi|\\bnahin|\\bkaat|\\bcut\\b|\\bno\\b|decline|reject|ना\\s*उठा|नहीं|काट|नही)")
    private val ACCEPT = Regex("""(کال\s*اٹھا|اٹھا\s*لو|اٹھالو|اٹھاؤ|اٹھا\s*لیں|اٹھا\s*لے|ریسیو|یس|کر\s*لو|کرلو|اوکے|جی|ہاں|بالکل|\bcall\s*utha|\butha\s*lo|\buthalo|\buthao|\buthai|\bkar\s*lo|\bkarlo|\bhaan|\bhan\b|\bji\b|\bbilkul|\breceive|pick\s*up|\bpickup|\byes\b|\bok\b|okay|उठा\s*लो|उठालो|उठाओ|कर\s*लो|हाँ|हां|जी|यस|ओके)""")
    private val DIGIT = arrayOf("صفر", "ایک", "دو", "تین", "چار", "پانچ", "چھ", "سات", "آٹھ", "نو")

    private fun has(c: Context, p: String) = c.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    fun enabled(c: Context): Boolean =
        c.getSharedPreferences("TonyPrefs", Context.MODE_PRIVATE).getBoolean("call_announce", true) &&
            has(c, Manifest.permission.READ_PHONE_STATE)

    // ---------------- number from the system broadcast ----------------
    fun start(c: Context) {
        if (receiver != null) return
        val r = object : BroadcastReceiver() {
            @Suppress("DEPRECATION")
            override fun onReceive(ctx: Context, i: Intent) {
                val st = i.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
                if (st == TelephonyManager.EXTRA_STATE_RINGING) {
                    val n = i.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
                    if (!n.isNullOrBlank()) number = n
                } else if (st == TelephonyManager.EXTRA_STATE_IDLE) number = null
            }
        }
        try { c.applicationContext.registerReceiver(r, IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED)); receiver = r } catch (e: Exception) { }
    }

    fun stop(c: Context) {
        cancel(c)
        try { receiver?.let { c.applicationContext.unregisterReceiver(it) } } catch (e: Exception) { }
        receiver = null
        try { tts?.shutdown() } catch (e: Exception) { }
        tts = null; ttsReady = false
    }

    // ---------------- ring flow ----------------
    fun setCallAssist(c: Context, on: Boolean): String {
        callAssistMode = on
        c.getSharedPreferences("TonyPrefs", Context.MODE_PRIVATE).edit().putBoolean("call_assist", on).apply()
        return if (on) "جی ہاں سر، میں ابھی آپ کو کال اسسٹ کروں گا۔" else "جی سر، کال اسسٹ بند کر دیا گیا ہے۔"
    }
    fun onRinging(c: Context) {
        val ctx = c.applicationContext
        cancel(ctx)
        ringing = true; decided = false
        ensureTts(ctx)
        if (callAssistMode) {
            val r = Runnable {
                if (ringing && !decided) {
                    decided = true; assistInCall = true
                    try { try {
                        if (Build.VERSION.SDK_INT >= 26) (ctx.getSystemService(Context.TELECOM_SERVICE) as TelecomManager).acceptRingingCall()
                    } catch (_: Exception) {}
                    try {
                        val a = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                        a.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_HEADSETHOOK))
                        a.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_HEADSETHOOK))
                    } catch (_: Exception) {} } catch (e: Exception) {}
                    ui.postDelayed({
                        val a = am(ctx); a.mode = AudioManager.MODE_IN_COMMUNICATION; a.isSpeakerphoneOn = true
                        a.setStreamVolume(AudioManager.STREAM_MUSIC, a.getStreamMaxVolume(AudioManager.STREAM_MUSIC), 0)
                        val st = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                        val ch = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
                        val m = if (ch) "جی کہیے، میں ڈاکٹر کا ٹونی اسسٹنٹ پرو میکس بول رہا ہوں۔ موبائل چارجنگ پر ہے۔" else "جی کہیے، میں ڈاکٹر کا ٹونی اسسٹنٹ پرو میکس بول رہا ہوں۔ موبائل یہاں پر رکھ کر کہیں گئے ہیں، وہ آتے ہیں تو میں بتا دیتا ہوں آپ کو۔"
                        tts?.speak(m, TextToSpeech.QUEUE_FLUSH, null, "assist")
                    }, 2500L)
                }
            }
            announceRun = r; ui.postDelayed(r, RING_WAIT); return
        }
        val r = Runnable { announce(ctx) }
        announceRun = r
        ui.postDelayed(r, RING_WAIT)
    }

    private fun ensureTts(c: Context) {
        if (tts != null) return
        tts = TextToSpeech(c) { st ->
            if (st == TextToSpeech.SUCCESS) {
                val t = tts
                if (t != null) {
                    var r = t.setLanguage(Locale("ur", "PK"))
                    if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) r = t.setLanguage(Locale("hi", "IN"))
                    try { t.setPitch(0.92f); t.setSpeechRate(0.95f) } catch (e: Exception) { }
                    ttsReady = true
                }
            }
        }
    }

    // ---------------- speaker for Tony's own calls + spoken message ----------------
    private var speakerUntil = 0L
    private var msg: String? = null
    private var report: ((String, Boolean) -> Unit)? = null
    private var answered = false
    private var delivered = false
    private var offhook = false
    private var msgTts: TextToSpeech? = null
    private var oldMusic = -1
    private var poll: Runnable? = null

    fun expectSpeaker() { speakerUntil = System.currentTimeMillis() + 60000L }

    /** done(text, askRetry) is called once after the call ends */
    fun setMessage(message: String, done: (String, Boolean) -> Unit) {
        clearMessage()
        msg = message; report = done
    }

    fun clearMessage() {
        poll?.let { ui.removeCallbacks(it) }; poll = null
        try { msgTts?.stop(); msgTts?.shutdown() } catch (_: Exception) {}
        msgTts = null; msg = null; report = null
        answered = false; delivered = false; offhook = false
    }

    fun onOffhook(c: Context) {
        if (System.currentTimeMillis() < speakerUntil) { speakerUntil = 0L; enableLoudSpeaker(c) }
        if (msg == null || offhook) return
        offhook = true
        val ctx = c.applicationContext
        // OFFHOOK starts while still ringing: wait for the dialer's call timer (00:0x) before speaking
        val end = System.currentTimeMillis() + 90000L
        poll = object : Runnable {
            override fun run() {
                if (msg == null) return
                if (timerVisible()) { answered = true; ui.postDelayed({ sayMessage(ctx) }, 1200) }
                else if (System.currentTimeMillis() < end) ui.postDelayed(this, 500)
            }
        }.also { ui.post(it) }
    }

    private fun timerVisible(): Boolean {
        val root = TonyAccessService.instance?.rootInActiveWindow ?: return false
        val pkg = root.packageName?.toString().orEmpty()
        if (listOf("dialer", "incallui", "telecom", "phone", "contacts").none { pkg.contains(it) }) return false
        val timer = Regex("0{1,2}:[0-5]\\d")
        val q = java.util.ArrayDeque<android.view.accessibility.AccessibilityNodeInfo>()
        q.add(root)
        var n = 0
        while (q.isNotEmpty() && n++ < 300) {
            val x = q.removeFirst()
            if (timer.matches(x.text?.toString()?.trim().orEmpty())) return true
            for (i in 0 until x.childCount) x.getChild(i)?.let { q.add(it) }
        }
        return false
    }

    private fun sayMessage(c: Context) {
        val text = msg ?: return
        msgTts = TextToSpeech(c) { st ->
            val t = msgTts
            if (st != TextToSpeech.SUCCESS || t == null) return@TextToSpeech
            val r = t.setLanguage(Locale("ur", "PK"))
            if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) t.setLanguage(Locale("hi", "IN"))
            t.setSpeechRate(0.85f)
            // media stream at full volume: the call's own mic picks it up from the loudspeaker
            val a = am(c)
            oldMusic = a.getStreamVolume(AudioManager.STREAM_MUSIC)
            a.setStreamVolume(AudioManager.STREAM_MUSIC, a.getStreamMaxVolume(AudioManager.STREAM_MUSIC), 0)
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) { }
                override fun onDone(id: String?) { ui.post { spoken(c) } }
                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) { }
            })
            t.speak("السلام علیکم، میں سر کا اسسٹنٹ ٹونی پرو میکس بول رہا ہوں۔ $text", TextToSpeech.QUEUE_FLUSH, null, "callmsg")
        }
    }

    private fun spoken(c: Context) {
        try { am(c).setStreamVolume(AudioManager.STREAM_MUSIC, oldMusic, 0) } catch (_: Exception) {}
        if (msg == null) return
        delivered = true
        ui.postDelayed({
            if (msg == null) return@postDelayed
            try {
                if (Build.VERSION.SDK_INT >= 28 && has(c, Manifest.permission.ANSWER_PHONE_CALLS))
                    (c.getSystemService(Context.TELECOM_SERVICE) as TelecomManager).endCall()
            } catch (_: Exception) {}
        }, 3000)
    }

    fun onIdle(c: Context) {
        if (!offhook) return
        if (msg != null && !delivered) try { if (msgTts != null) am(c).setStreamVolume(AudioManager.STREAM_MUSIC, oldMusic, 0) } catch (_: Exception) {}
        val done = report
        val text = when {
            delivered -> "سر، پیغام سنا دیا گیا ہے۔"
            answered -> "سر، پیغام پورا ہونے سے پہلے کال کٹ گئی۔ دوبارہ کوشش کروں یا پیغام بھیج دوں؟"
            else -> "سر، کال نہیں اٹھائی گئی یا مصروف ہے۔ دوبارہ کوشش کروں یا پیغام بھیج دوں؟"
        }
        val ask = !delivered
        clearMessage()
        done?.invoke(text, ask)
    }

    fun enableLoudSpeaker(c: Context) {
        val ctx = c.applicationContext
        val delays = longArrayOf(0L, 600L, 1600L, 3000L)
        for (d in delays) {
            ui.postDelayed({
                try {
                    val a = am(ctx)
                    a.mode = AudioManager.MODE_IN_COMMUNICATION
                    @Suppress("DEPRECATION")
                    a.isSpeakerphoneOn = true
                    if (Build.VERSION.SDK_INT >= 31) {
                        val spk = a.availableCommunicationDevices.firstOrNull { it.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                        if (spk != null) a.setCommunicationDevice(spk)
                    }
                    a.setStreamVolume(AudioManager.STREAM_VOICE_CALL, a.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL), 0)
                } catch (_: Exception) {}
            }, d)
        }
    }

    private fun am(c: Context) = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private fun announce(c: Context) {
        if (!ringing || decided) return
        val a = am(c)
        origRing = a.getStreamVolume(AudioManager.STREAM_RING)
        origMusic = a.getStreamVolume(AudioManager.STREAM_MUSIC)
        origMode = a.ringerMode
        modified = true
        try { a.setStreamVolume(AudioManager.STREAM_RING, 0, 0) } catch (e: Exception) {
            try { a.setStreamVolume(AudioManager.STREAM_RING, 1, 0) } catch (x: Exception) { }
        }
        try { a.setStreamVolume(AudioManager.STREAM_MUSIC, a.getStreamMaxVolume(AudioManager.STREAM_MUSIC), 0) } catch (e: Exception) { }
        val n = number
        val who: String = if (n.isNullOrBlank()) "نامعلوم نمبر" else (nameFor(c, n) ?: digits(n))
        val text = "جی سر آپ کی کال آ رہی ہے، $who کی کال ہے، اٹھاؤں یا نہ اٹھاؤں؟"
        val t = tts
        if (t == null || !ttsReady) { restore(c); return }
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) { }
            override fun onDone(id: String?) { ui.post { am(c).abandonAudioFocus(focus); listen(c) } }
            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) { ui.post { am(c).abandonAudioFocus(focus); listen(c) } }
        })
        val p = Bundle()
        p.putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC)
        p.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
        try { t.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()) } catch (e: Exception) { }
        a.requestAudioFocus(focus, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        t.speak(text, TextToSpeech.QUEUE_FLUSH, p, "tonycall")
    }

    private val U_ONES = arrayOf("زیرو", "ایک", "دو", "تین", "چار", "پانچ", "چھ", "سات", "آٹھ", "نو", "دس", "گیارہ", "بارہ", "تیرہ", "چودہ", "پندرہ", "سولہ", "سترہ", "اٹھارہ", "انیس")
    private val U_2D = arrayOf(
        "زیرو زیرو","زیرو ایک","زیرو دو","زیرو تین","زیرو چار","زیرو پانچ","زیرو چھ","زیرو سات","زیرو آٹھ","زیرو نو",
        "دس","گیارہ","بارہ","تیرہ","چودہ","پندرہ","سولہ","سترہ","اٹھارہ","انیس",
        "بیس","اکیس","بائیس","تئیس","چوبیس","پچیس","چھبیس","ستائیس","اٹھائیس","انتیس",
        "تیس","اکتیس","بتیس","تینتیس","چونتیس","پینتیس","چھتیس","سینتیس","اڑتیس","انتالیس",
        "چالیس","اکتالیس","بیالیس","تینتالیس","چوالیس","پینتالیس","چھیالیس","سینتالیس","اڑتالیس","انچاس",
        "پچاس","اکاون","باون","ترپن","چون","پچپن","چھپن","ستاون","اٹھاون","انسٹھ",
        "ساٹھ","اکسٹھ","باسٹھ","تریسٹھ","چونسٹھ","پینسٹھ","چھیاسٹھ","سڑسٹھ","اڑسٹھ","انہتر",
        "ستر","اکہتر","بہتر","تہتر","چوہتر","پچتر","چھہتر","ستتر","اٹھتر","اناسی",
        "اسی","اکیاسی","بیاسی","تراسی","چوراسی","پچاسی","چھیاسی","ستاسی","اٹھاسی","نواسی",
        "نوے","اکیانوے","بانوے","تریانوے","چورانوے","پچانوے","چھیانوے","ستانوے","اٹھانوے","ننانوے"
    )

    private fun urduGroup(s: String): String {
        if (s.length == 2) {
            val v = s.toIntOrNull() ?: return s
            return if (v in 0..99) U_2D[v] else s
        }
        if (s.length == 3) {
            val h = s[0] - '0'
            val rem = s.substring(1).toIntOrNull() ?: 0
            val head = if (h == 0) "زیرو" else "${U_ONES[h]} سو"
            return if (rem == 0) head else "$head ${U_2D[rem]}"
        }
        if (s.length == 4) {
            val d1 = s[0] - '0'
            val d2 = s[1] - '0'
            val rem = s.substring(2).toIntOrNull() ?: 0
            val p1 = if (d1 == 0) "زیرو" else U_ONES[d1]
            val p2 = if (d2 == 0) "زیرو" else "${U_ONES[d2]} سو"
            val tail = if (rem == 0) "" else " ${U_2D[rem]}"
            return "$p1 $p2$tail".trim()
        }
        return s.map { if (it in '0'..'9') DIGIT[it - '0'] else it.toString() }.joinToString(" ")
    }

    private fun digits(n: String): String {
        var d = n.filter { it in '0'..'9' }
        if (d.startsWith("92") && d.length == 12) d = "0" + d.substring(2)
        if (d.length == 11 && d.startsWith("03")) {
            val g1 = urduGroup(d.substring(0, 4))
            val g2 = urduGroup(d.substring(4, 6))
            val g3 = urduGroup(d.substring(6, 8))
            val g4 = urduGroup(d.substring(8, 11))
            return "$g1، $g2، $g3، $g4"
        }
        val parts = ArrayList<String>()
        for (ch in n) { if (ch in '0'..'9') parts.add(DIGIT[ch - '0']) else if (ch == '+') parts.add("پلس") }
        return parts.joinToString("، ")
    }

    private fun nameFor(c: Context, n: String): String? {
        if (!has(c, Manifest.permission.READ_CONTACTS)) return null
        return try {
            val u = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(n))
            var out: String? = null
            c.contentResolver.query(u, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use { cu ->
                if (cu.moveToFirst()) out = cu.getString(0)
            }
            out
        } catch (e: Exception) { null }
    }

    // ---------------- 10 s answer window ----------------
    private fun listen(c: Context) {
        if (!ringing || decided) return
        voskFailed = false
        val end = System.currentTimeMillis() + LISTEN_MS
        val er = Runnable {
            if (ringing && !decided) {
                stopVosk()
                try { rec?.destroy() } catch (_: Exception) {}
                rec = null
                restore(c)
                val nextAnnounce = Runnable { announce(c) }
                announceRun = nextAnnounce
                ui.postDelayed(nextAnnounce, RING_WAIT)
            }
        }
        endRun = er
        ui.postDelayed(er, LISTEN_MS)
        startRec(c, end)
    }

    private fun startRec(c: Context, end: Long) {
        if (!ringing || decided || System.currentTimeMillis() >= end) return
        if (vosk != null || voskBusy) return
        if (!voskFailed && !online(c)) { startVosk(c, end); return }
        try {
            try { rec?.destroy() } catch (e: Exception) { }
            val r = SpeechRecognizer.createSpeechRecognizer(c)
            rec = r
            r.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(p: Bundle?) { }
                override fun onBeginningOfSpeech() { }
                override fun onRmsChanged(v: Float) { }
                override fun onBufferReceived(b: ByteArray?) { }
                override fun onEndOfSpeech() { }
                override fun onEvent(t: Int, p: Bundle?) { }
                override fun onPartialResults(b: Bundle?) { handle(c, b) }
                override fun onResults(b: Bundle?) { if (!handle(c, b)) ui.postDelayed({ startRec(c, end) }, 150) }
                override fun onError(e: Int) { if (voskFailed) ui.postDelayed({ startRec(c, end) }, 250) else startVosk(c, end) }
            })
            val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ur-PK")
                        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            i.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            r.startListening(i)
        } catch (e: Exception) { if (!voskFailed) startVosk(c, end) }
    }

    private fun online(c: Context): Boolean {
        val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        return cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    private fun startVosk(c: Context, end: Long) {
        if (!ringing || decided || vosk != null || voskBusy) return
        try { rec?.destroy() } catch (_: Exception) {}
        rec = null
        voskBusy = true
        TonyOffline.mute(LISTEN_MS)
        Thread {
            val s = try {
                TonyOffline.model(c)?.let { org.vosk.android.SpeechService(org.vosk.Recognizer(it, 16000f), 16000f) }
            } catch (_: Exception) { null }
            ui.post {
                voskBusy = false
                if (s == null) { voskFailed = true; startRec(c, end); return@post }
                if (!ringing || decided || System.currentTimeMillis() >= end) { s.shutdown(); return@post }
                vosk = s
                s.startListening(object : org.vosk.android.RecognitionListener {
                    override fun onPartialResult(h: String?) { hear(c, h) }
                    override fun onResult(h: String?) { hear(c, h) }
                    override fun onFinalResult(h: String?) { hear(c, h) }
                    override fun onError(e: Exception?) { }
                    override fun onTimeout() { }
                })
            }
        }.start()
    }

    private fun hear(c: Context, json: String?) {
        val t = try {
            org.json.JSONObject(json ?: return).let { it.optString("text").ifEmpty { it.optString("partial") } }
        } catch (_: Exception) { return }
        if (t.isNotBlank()) handle(c, Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(t)) })
    }

    private fun stopVosk() {
        val s = vosk ?: return
        vosk = null
        try { s.stop(); s.shutdown() } catch (_: Exception) {}
    }

    private fun handle(c: Context, b: Bundle?): Boolean {
        if (decided) return true
        val list = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: return false
        for (x in list) {
            val t = x.lowercase().replace(Regex("[\\p{P}\\u200c\\u200d]"), " ")
            if (DECLINE.containsMatchIn(t)) { decided = true; act(c, false); return true }
            if (ACCEPT.containsMatchIn(t)) { decided = true; act(c, true); return true }
        }
        return false
    }

    private fun act(c: Context, accept: Boolean) {
        try { rec?.destroy() } catch (e: Exception) { }
        rec = null
        stopVosk()
        var done = false
        try {
            val tm = c.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
            if (has(c, Manifest.permission.ANSWER_PHONE_CALLS)) {
                if (accept) { tm.acceptRingingCall(); done = true }
                else if (Build.VERSION.SDK_INT >= 28) { tm.endCall(); done = true }
            }
        } catch (_: Exception) {}
        if (accept && !done) {
            try {
                val a = am(c)
                a.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_HEADSETHOOK))
                a.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_HEADSETHOOK))
            } catch (_: Exception) {}
        }
        try {
            val acc = TonyAccessService.instance
            val root = acc?.rootInActiveWindow
            if (root != null) {
                val targets = if (accept) listOf("Answer", "Accept", "Pick up", "اٹھائیں", "جواب دیں") else listOf("Decline", "Reject", "End", "Hang up", "مسترد", "کاٹیں")
                for (lbl in targets) {
                    var b = root.findAccessibilityNodeInfosByText(lbl)?.firstOrNull { it.isClickable || it.parent?.isClickable == true }
                    if (b == null) {
                        val q = java.util.ArrayDeque<android.view.accessibility.AccessibilityNodeInfo>()
                        q.add(root)
                        while (q.isNotEmpty()) {
                            val n = q.removeFirst()
                            val cd = n.contentDescription?.toString()?.lowercase() ?: ""
                            if (cd.contains(lbl.lowercase()) && (n.isClickable || n.parent?.isClickable == true)) { b = n; break }
                            for (idx in 0 until n.childCount) n.getChild(idx)?.let { q.add(it) }
                        }
                    }
                    if (b != null) {
                        if (b.isClickable) b.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)
                        else b.parent?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)
                        break
                    }
                }
            }
        } catch (_: Exception) {}
        restore(c)
        if (accept) { expectSpeaker(); enableLoudSpeaker(c) }
    }

    private fun finish(c: Context) {
        if (!decided) decided = true
        try { rec?.destroy() } catch (e: Exception) { }
        rec = null
        stopVosk()
        restore(c)
    }

    private fun restore(c: Context) {
        if (!modified) return
        modified = false
        val a = am(c)
        try { if (origMode >= 0) a.ringerMode = origMode } catch (e: Exception) { }
        try { if (origRing >= 0) a.setStreamVolume(AudioManager.STREAM_RING, origRing, 0) } catch (e: Exception) { }
        try { if (origMusic >= 0) a.setStreamVolume(AudioManager.STREAM_MUSIC, origMusic, 0) } catch (e: Exception) { }
    }

    /** call answered, ended or app shutting down: undo everything */
    fun cancel(c: Context) {
        ringing = false
        announceRun?.let { ui.removeCallbacks(it) }; announceRun = null
        endRun?.let { ui.removeCallbacks(it) }; endRun = null
        try { rec?.destroy() } catch (e: Exception) { }
        rec = null
        stopVosk()
        am(c).abandonAudioFocus(focus)
        try { tts?.stop() } catch (e: Exception) { }
        restore(c.applicationContext)
    }
}
