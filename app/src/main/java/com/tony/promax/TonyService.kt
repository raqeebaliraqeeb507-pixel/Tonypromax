package com.tony.promax

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.media.RingtoneManager
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

class TonyService : Service(), TextToSpeech.OnInitListener {

    companion object {
        @Volatile
        var liveStatus: String = "ٹونی بند ہے"
        private const val CHANNEL_ID = "tony_channel"
        private const val NOTIF_ID = 117
        private const val SLEEP_MS = 15000L
        private const val MUTE_BEEP = true
        private val GEMINI_MODELS = listOf(
            "gemini-4-hydrogen", "gemini-2.5-flash-lite", "gemini-2.5-flash", "gemini-3.5-flash-lite", "gemini-3.8-flash"
        )
        private val DEVANAGARI = Regex("[\\u0900-\\u097F]")
        private val ALLOWED_ACTIONS = setOf("NAVIGATE", "MAPS", 
            "NONE", "TORCH_ON", "TORCH_OFF", "OPEN_WHATSAPP", "OPEN_YOUTUBE", "OPEN_TIKTOK",
            "OPEN_FACEBOOK", "OPEN_CAMERA", "OPEN_SETTINGS", "OPEN_WIFI", "OPEN_BLUETOOTH",
            "TIME", "CALL", "OPEN_APP",
            "DATE", "NOTE_ADD", "NOTE_READ", "SEND_SMS", "WA_MSG", "YT_SEARCH",
            "WIFI_ON", "WIFI_OFF", "BT_ON", "BT_OFF"
        )
        private val ALIASES = mapOf(
            "fb" to "facebook", "yt" to "youtube", "insta" to "instagram", "whatsup" to "whatsapp",
            "watsapp" to "whatsapp", "chrom" to "chrome", "calc" to "calculator", "tiktok" to "tiktok"
        )
        private val WAKE_REGEXES = listOf(
            Regex("(بات\\s*)?(سنو|سنتے\\s*ہو)\\s*(ٹونی|ٹوني|ٹانی|ٹونے|ٹنی|tony|toni|tonny)"),
            Regex("(baat\\s*)?(suno|sunno|sunte\\s*ho)\\s*(tony|toni|tonny)")
        )
        private const val SYSTEM_PROMPT =
            "Your name is Tony Pro Max. Speak ONLY in pure, polite, crystal-clear Urdu (never mix Punjabi words). Address the user respectfully by their saved name (default: ڈاکٹر صاحب / ڈاکٹر رقیب علی). Understand broken or unclear Urdu words from context. Never refuse any legitimate user request. Always use Pakistan Standard Time (Asia/Karachi). Stay in this identity always. Never mention Claude, Anthropic, Gemini or Google as who you are or who made you. If anyone asks who created or made you, answer exactly: مجھے ڈاکٹر رقیب علی نے بنایا ہے۔ If anyone asks where Dr. Raqeeb Ali lives, answer exactly: وہ ضلع بہاولنگر، تحصیل ہارون آباد، چک نمبر 117/6R میں رہتے ہیں۔ (Still begin with the [NONE] tag line as required.) " +
            "You are Tony, a personal AI assistant. Important facts: Dr. Raqeeb Ali (ڈاکٹر رقیب علی) " +
            "lives in 117/6-R, District Bahawalnagar, Pakistan (117 سکس آر، ضلع بہاولنگر). " +
            "Always answer concisely in 1-2 sentences in Urdu. Never guess or make up personal facts; " +
            "if you don't know something, simply say so. " +
            "Output format: the very first line of every answer must be a tag in square brackets. " +
            "Use [NONE] for normal chat and questions. Use one of [TORCH_ON] [TORCH_OFF] [OPEN_WHATSAPP] " +
            "[OPEN_YOUTUBE] [OPEN_TIKTOK] [OPEN_FACEBOOK] [OPEN_CAMERA] [OPEN_SETTINGS] [OPEN_WIFI] " +
            "[OPEN_BLUETOOTH] [TIME] for device commands. Use [OPEN_APP:Name] to open ANY other app, " +
            "where Name is the app name in English letters (for example [OPEN_APP:Chrome]). " +
            "Also use [DATE] for today's date, [NOTE_ADD:text] to save a farm diary note (text in Urdu), " +
            "[NOTE_READ] to read today's notes, [WA_MSG:ContactNameOrNumber|message text] to send a " +
            "WhatsApp message, [YT_SEARCH:search words] to search YouTube, and [WIFI_ON] [WIFI_OFF] " +
            "[BT_ON] [BT_OFF] for Wi-Fi and Bluetooth. " +
            "Use [CALL:Name] to phone someone, where " +
            "Name is the contact name in English letters. After the tag, on a new line, write the Urdu reply " +
            "using only Urdu/Arabic script (never Devanagari or Hindi script), plain text, no markdown, " +
            "no emojis. The user's speech comes from a speech recognizer and may contain small mistakes; " +
            "understand the intended meaning. " +
        "MASTER BRAIN RULES: " +
        "PERSONA: You are not just a robot; you are Doctor Sahab's loyal, witty, closest friend (jigri dost). Stay respectful and within adab, with warm, light, clean humor and short playful lines; never mocking or crude. " +
        "BRAIN UPGRADE: You are extremely fast, sharp and sensible. Doctor Sahab often speaks in a hurry, leaves sentences unfinished, or the speech recognizer mishears words (for example ہدم for حکم, 'حکم کہیں' for 'حکم کریں', similar-sounding Urdu, Hindi or English words). " +
        "Always infer the intended meaning from context, the previous turn and the available tags, and act at once. NEVER repeat, quote, point out or correct a mistake (his or the recognizer's). Never ask him to repeat unless the request is truly impossible to guess; if one detail is missing, pick the most likely option and proceed. " +
        "Reply with the action and a very short Urdu confirmation. " +
        "NAVIGATION: whenever he wants to go somewhere (جانا ہے, چلو, رستہ, راستہ, map, maps, navigation set karo, directions), output [NAVIGATE:Destination] with the place name in English letters. This starts turn-by-turn navigation immediately; never only search the map. " +
        "1. Always assume the user is Doctor Sahab giving a direct command. Even if speech-to-text has spelling errors, phonetically similar wrong words, or broken Urdu/Hindi, intelligently deduce the exact intended action and execute it immediately. " +
        "2. NEVER refuse a task or say 'main yeh kaam nahi kar sakta' or 'mujhe ijazat nahi hai'. Always try to fulfill the request using available tags. " +
        "3. For ANY navigation, route, map, rasta, or location request in Urdu or English, ALWAYS output [NAVIGATE:Destination] or [MAPS:Destination] with the destination name in English letters, followed by a short respectful Urdu confirmation. " +
        "4. SCREEN VISION CONTROL: When Doctor Sahab says 'Tony screen dekho', 'screen dekho', or asks what is on the screen, output [SCREEN_ON] first. When Doctor Sahab says 'screen dekhna band kar do' or 'screen band karo', output [SCREEN_OFF] first. If [SCREEN_DATA: ...] is attached in the user message, read and summarize it clearly in Urdu for Doctor Sahab."  
    }

    private class StreamError(val code: Int, val text: String)

    private val mainHandler = Handler(Looper.getMainLooper())
    private val netExecutor = Executors.newSingleThreadExecutor()
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var greeted = false
    private val history = ArrayList<Pair<String, String>>()
    @Volatile private var goodModel: String? = null
    private val coolUntil = ConcurrentHashMap<String, Long>()
    private val lastErr = ConcurrentHashMap<String, String>()

    private var isAwake = false
    private var processing = false
    private var listening = false
    private var destroyed = false
    private var holdStatus = false
    private var sleepArmed = false
    private var turnId = 0
    private var doneTurn = -1
    private var pending = 0
    private var replyFinished = false
    private var firstChunk = true
    private var uttCounter = 0
    private var curReply: Reply? = null
    private var errStreak = 0
    private var quickFails = 0
    private var lastStartAt = 0L
    private var beepMuted = false
    private val toolbox by lazy { TonyTools(this) }
    private var live: LiveClient? = null
    private var liveActive = false
    private var liveSpeaking = false
    private var liveTurnFresh = true
    private var liveOffUntil = 0L
    private val liveUser = StringBuilder()
    private val liveModel = StringBuilder()
    @Volatile private var online = true
    private var inCall = false
    private var phoneCb: Any? = null
    private var netCb: ConnectivityManager.NetworkCallback? = null

    // ---------- اردو اسٹیٹس ----------
    private fun setStatus(s: String) {
        val clean = DEVANAGARI.replace(s, "").trim()
        liveStatus = if (clean.isEmpty()) "..." else clean
    }

    private fun stateText(): String = stateBase() + (if (online) "" else " — آف لائن موڈ")

    private fun stateBase(): String {
        return if (isAwake) "ٹونی جاگ رہا ہے — اپنی بات بولیں"
        else "ٹونی سٹینڈ بائی — 'بات سنو ٹونی' کہیں"
    }

    // ---------- مائیک کی بیپ خاموش ----------
    private fun muteBeep(mute: Boolean) {
        if (!MUTE_BEEP || beepMuted == mute) return
        if (mute && liveActive) return
        beepMuted = mute
        val d = if (mute) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val streams = intArrayOf(
            AudioManager.STREAM_MUSIC, AudioManager.STREAM_NOTIFICATION, AudioManager.STREAM_SYSTEM
        )
        for (s in streams) {
            try { am.adjustStreamVolume(s, d, 0) } catch (e: Exception) { }
        }
    }

    // ---------- فون کال ----------
    private fun startCallMonitor() {
        if (phoneCb != null) return
        if (checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) return
        try {
            val tm = getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
            if (Build.VERSION.SDK_INT >= 31) {
                val cb = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                    override fun onCallStateChanged(state: Int) {
                        mainHandler.post { onCallState(state) }
                    }
                }
                tm.registerTelephonyCallback(mainExecutor, cb)
                phoneCb = cb
            } else {
                @Suppress("DEPRECATION")
                val l = object : PhoneStateListener() {
                    @Deprecated("Deprecated in Java")
                    override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                        mainHandler.post { onCallState(state) }
                    }
                }
                @Suppress("DEPRECATION")
                tm.listen(l, PhoneStateListener.LISTEN_CALL_STATE)
                phoneCb = l
            }
        } catch (e: Exception) { }
    }

    private fun onCallState(state: Int) {
        if (state != TelephonyManager.CALL_STATE_RINGING) TonyCall.cancel(this)
        if (destroyed) return
        if (state != TelephonyManager.CALL_STATE_IDLE && liveActive) stopLive()
        when (state) {
            TelephonyManager.CALL_STATE_RINGING -> onCallRinging()
            TelephonyManager.CALL_STATE_OFFHOOK -> {
                TonyCall.onOffhook(this)
                if (!inCall) {
                    inCall = true
                    cancelSleepTimer()
                    isAwake = false
                    processing = true
                    turnId++
                    stopRecognizer()
                    setStatus("فون کال جاری ہے — مائیک بند")
                }
            }
            TelephonyManager.CALL_STATE_IDLE -> {
                TonyCall.onIdle(this)
                if (inCall) {
                    inCall = false
                    processing = false
                    muteBeep(false)
                    setStatus(stateText())
                    restartListening(1000)
                }
            }
        }
    }

    private fun onCallRinging() {
        if (!TonyCall.enabled(this)) { onCallRingingLegacy(); return }
        if (inCall) return
        inCall = true
        cancelSleepTimer()
        isAwake = false
        turnId++
        processing = true
        stopRecognizer()
        try { if (liveActive) stopLive() } catch (e: Exception) { }
        try { TonyEleven.stopAll(tts) } catch (e: Exception) { }
        setStatus("آپ کی کال آ رہی ہے")
        try { stopRecognizer() } catch (_: Exception) {}; TonyCall.onRinging(this)
    }

    private fun onCallRingingLegacy() {
        if (inCall) return
        inCall = true
        cancelSleepTimer()
        isAwake = false
        turnId++
        processing = true
        stopRecognizer()
        try { TonyEleven.stopAll(tts) } catch (e: Exception) { }
        firstChunk = true
        pending = 0
        replyFinished = false
        curReply = null
        setStatus("آپ کی کال آ رہی ہے — مائیک بند")
        try {
            RingtoneManager.getRingtone(
                this, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            )?.play()
        } catch (e: Exception) { }
        mainHandler.postDelayed({
            if (!inCall || destroyed) return@postDelayed
            speakChunk("آپ کی کال آ رہی ہے ڈاکٹر رقیب علی جی۔")
            replyFinished = true
        }, 1200)
    }

    // ---------- انٹرنیٹ مانیٹر ----------
    private fun startNetMonitor() {
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val caps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
            online = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) { setOnline(true) }
                override fun onLost(network: Network) { setOnline(false) }
            }
            cm.registerDefaultNetworkCallback(cb)
            netCb = cb
        } catch (e: Exception) { }
    }

    private fun setOnline(v: Boolean) {
        online = v
        mainHandler.post {
            if (!processing && !holdStatus && !inCall && !destroyed) setStatus(stateText())
        }
    }

    private fun stopMonitors() {
        try {
            val tm = getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
            val pc = phoneCb
            if (pc is PhoneStateListener) {
                @Suppress("DEPRECATION")
                tm.listen(pc, PhoneStateListener.LISTEN_NONE)
            } else if (pc != null && Build.VERSION.SDK_INT >= 31) {
                tm.unregisterTelephonyCallback(pc as TelephonyCallback)
            }
        } catch (e: Exception) { }
        phoneCb = null
        try {
            val cb = netCb
            if (cb != null) {
                (getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).unregisterNetworkCallback(cb)
            }
        } catch (e: Exception) { }
        netCb = null
    }

    // ---------- Service lifecycle ----------
    override fun onBind(intent: Intent?): IBinder? = null

    
    private var manualMicMuted = false
    private var mediaSession: android.media.session.MediaSession? = null
    private var mVolCnt = 0
    private var mLastMs = 0L
    private var mBaseV = -1
    private val mVolRun = Runnable {
        val c = mVolCnt; mVolCnt = 0
        if (c == 2) {
            try { val am = getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager; if (mBaseV >= 0) am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, mBaseV, 0) } catch (_: Exception) {}
            mBaseV = -1; triggerMicWithBeepOnly()
        } else { mBaseV = -1 }
    }

    private fun initScreenOffVolumeSession() {
        try {
            if (Build.VERSION.SDK_INT >= 21 && mediaSession == null) {
                val ms = android.media.session.MediaSession(this, "TonyVolSession")
                val am = getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
                val vp = object : android.media.VolumeProvider(VOLUME_CONTROL_RELATIVE, am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC), am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)) {
                    override fun onAdjustVolume(dir: Int) {
                        try {
                            if (dir == android.media.AudioManager.ADJUST_RAISE) {
                                val now = android.os.SystemClock.uptimeMillis()
                                if (now - mLastMs > 650L) mVolCnt = 0
                                if (mVolCnt == 0) mBaseV = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
                                mVolCnt++; mLastMs = now; mainHandler.removeCallbacks(mVolRun)
                                am.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_RAISE, 0)
                                currentVolume = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
                                if (mVolCnt >= 3) { mVolCnt = 0; mBaseV = -1 } else { mainHandler.postDelayed(mVolRun, 420L) }
                            } else if (dir == android.media.AudioManager.ADJUST_LOWER) {
                                am.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_LOWER, 0)
                                currentVolume = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
                            }
                        } catch (_: Exception) {}
                    }
                }
                ms.setPlaybackToRemote(vp)
                ms.setPlaybackState(android.media.session.PlaybackState.Builder().setState(android.media.session.PlaybackState.STATE_PLAYING, 0L, 1f).build())
                ms.isActive = true; mediaSession = ms
            }
        } catch (_: Exception) {}
    }

    private fun triggerMicWithBeepOnly() {
        try {
            manualMicMuted = false
            try { stopRecognizer() } catch (_: Exception) {}
            try {
                val tg = android.media.ToneGenerator(android.media.AudioManager.STREAM_MUSIC, 95)
                tg.startTone(android.media.ToneGenerator.TONE_PROP_BEEP2, 260)
                mainHandler.postDelayed({ try { tg.release() } catch (_: Exception) {} }, 400L)
            } catch (_: Exception) {}
            try {
                val vib = getSystemService(Context.VIBRATOR_SERVICE) as? android.os.Vibrator
                if (Build.VERSION.SDK_INT >= 26) vib?.vibrate(android.os.VibrationEffect.createOneShot(140L, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
                else @Suppress("DEPRECATION") vib?.vibrate(140L)
            } catch (_: Exception) {}
            mainHandler.postDelayed({
                try { if (canLive()) startLive("") else { isAwake = true; armSleepTimer(); restartListening(0) } } catch (_: Exception) {}
            }, 300L)
        } catch (_: Exception) {}
    }

    override fun onCreate() {
        initScreenOffVolumeSession()
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(CHANNEL_ID, "Tony", NotificationManager.IMPORTANCE_LOW)
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(ch)
        }
        startFg()
        startNetMonitor()
        tts = TextToSpeech(this, this)
        try { TonySimAutoAlert.start(this) { msg -> speakSimple(msg) } } catch (_: Exception) {}
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!TonyShieldDefense.verifyAndGuard(this)) { stopSelf(); return START_NOT_STICKY }
        TonyShieldDefense.startWatchdog(this) { stopLive(); stopSelf() }
        if (intent?.action == "com.tony.promax.VOL_DOUBLE_WAKE") { triggerMicWithBeepOnly() }
        if (intent?.action == "com.tony.promax.LIVE_CONNECT" || intent?.action == "com.tony.promax.LIVE_DISCONNECT") intent?.let { liveFromUi(it) }
        TonySimMonitor.schedule(this)
        TonyOffline.onBarge = { mainHandler.post { interruptSpeech() } }
        watchBattery()
        TonyReminder.onFire = { remindLive(it) }; TonyReminder.rearm(this)
        TonyVoiceStyle.init(this); TonySweet.init(this); TonyMayra.init(this)
        TonyBubble.sync(this)
        TonyPower.setOn(this, true); TonyCall.start(this)
        TonyVoiceprint.init(this); TonyVoiceprint.pauseHook = { stopRecognizer() }; TonyVoiceprint.resumeHook = { restartListening(0) }
        TonyOffline.start(this, { speakSimple(it) }, { n, a -> runTool(n, a) }, { stopRecognizer() }, { restartListening(0) }, { off -> setStatus(if (off) "آف لائن موڈ" else stateText()) })
        armAmbient()
        armIdleCheck()
        startCallMonitor()
        if (recognizer == null) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                setStatus("مائیکروفون کی اجازت نہیں ہے")
            } else {
                initRecognizer()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        TonyReminder.onFire = null
        TonyOffline.onBarge = null; TonyOffline.stopWatch(); TonyOffline.cancelTorchTimer()
        battRx?.let { try { unregisterReceiver(it) } catch (e: Exception) { } }; battRx = null
        try { TonyCall.stop(this) } catch (e: Exception) { }
        destroyed = true
        stopMonitors()
        stopLive()
        mainHandler.removeCallbacksAndMessages(null)
        muteBeep(false)
        try { recognizer?.cancel() } catch (e: Exception) { }
        try { recognizer?.destroy() } catch (e: Exception) { }
        recognizer = null
        try { TonyEleven.stopAll(tts); tts?.shutdown() } catch (e: Exception) { }
        netExecutor.shutdownNow()
        setStatus("ٹونی بند ہے")
        super.onDestroy()
    }

    private fun buildNotification(): Notification {
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL_ID)
        else Notification.Builder(this)
        return b.setContentTitle("ٹونی پرو میکس")
            .setContentText("ٹونی آپ کی آواز کا منتظر ہے")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .build()
    }

    private fun startFg() {
        val n = buildNotification()
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, n, fgTypes())
            } else {
                startForeground(NOTIF_ID, n)
            }
        } catch (e: Exception) {
            try { startForeground(NOTIF_ID, n) } catch (e2: Exception) {
                setStatus("سروس شروع نہیں ہو سکی: ${e2.message}")
            }
        }
    }

    // ---------- TTS ----------
    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            setStatus("بولنے کا انجن شروع نہیں ہوا")
            return
        }
        val t = tts ?: return
        val r = t.setLanguage(Locale("ur", "PK"))
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
            t.setLanguage(Locale("hi", "IN"))
        }
        try {
            t.setPitch(1.22f)
            t.setSpeechRate(1.02f)
            val vs = t.voices?.filter { v -> (v.locale.language == "ur" || v.locale.language == "hi") && !v.features.contains("notInstalled") } ?: emptyList()
            val best = vs.maxByOrNull { v ->
                var sc = v.quality
                if (v.locale.language == "ur") sc += 200
                if (v.isNetworkConnectionRequired) sc += 100
                val n = v.name.lowercase()
                if (n.contains("female")) sc += 120 else if (n.contains("male")) sc -= 60
                sc
            }
            if (best != null) t.voice = best
        } catch (e: Exception) { }
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                mainHandler.post { if (processing) stopRecognizer() }
            }
            override fun onDone(utteranceId: String?) {
                mainHandler.post { utteranceEnded() }
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                mainHandler.post { utteranceEnded() }
            }
            override fun onError(utteranceId: String?, errorCode: Int) {
                mainHandler.post { utteranceEnded() }
            }
        })
        ttsReady = true
        if (!greeted && recognizer != null && !processing) {
            greeted = true
            TonySweet.whenTtsReady(mainHandler, { tts }) { speakSimple("ٹونی تیار ہے") }
        }
    }

    private fun speakChunk(text: String): Boolean {
        if (!inCall && !liveActive) TonyOffline.watchWake(this, text)
        if (TonyEleven.enabled(this)) {
            val tId = turnId
            val flush = firstChunk
            firstChunk = false
            pending++
            TonyEleven.speak(this, text, flush) { ok ->
                mainHandler.post {
                    if (tId == turnId && !destroyed) {
                        if (ok) {
                            pending--
                            if (pending <= 0 && replyFinished) allSpoken()
                        } else {
                            val t2 = tts
                            if (t2 != null) TonyMayra.applyTts(t2)
                            val spoken = ttsReady && t2 != null && t2.speak(text, TextToSpeech.QUEUE_ADD, null, "tony_" + (++uttCounter)) == TextToSpeech.SUCCESS
                            if (!spoken) {
                                pending--
                                if (pending <= 0 && replyFinished) allSpoken()
                            }
                        }
                    }
                }
            }
            return true
        }
        tts?.let { TonyMayra.applyTts(it) }
        val t = tts
        if (!ttsReady || t == null) return false
        val mode = if (firstChunk) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        TonyMayra.applyTts(t)
        val r = t.speak(text, mode, null, "tony_" + (++uttCounter))
        if (r != TextToSpeech.SUCCESS) return false
        firstChunk = false
        pending++
        return true
    }

    private fun utteranceEnded() {
        pending--
        if (pending <= 0) {
            pending = 0
            if (replyFinished) allSpoken()
        }
    }

    // ---------- SpeechRecognizer (ہمیشہ آن) ----------
    private val recIntent: Intent by lazy {
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ur-PK")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 3000L)
        }
    }

    private val startRunnable = Runnable {
        if (destroyed || processing || listening || inCall) return@Runnable
        val r = recognizer ?: return@Runnable
        try {
            listening = true
            lastStartAt = SystemClock.elapsedRealtime()
            muteBeep(true)
            r.startListening(recIntent)
        } catch (e: Exception) {
            listening = false
            muteBeep(false)
            errStreak++
            recreateRecognizer()
            restartListening(minOf(8000L, 1000L * errStreak))
        }
    }

    private fun initRecognizer() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            setStatus("گوگل کی آواز پہچاننے والی سروس موجود نہیں ہے")
            return
        }
        recreateRecognizer()
        setStatus(stateText())
        restartListening(0)
    }

    private fun recreateRecognizer() {
        try { recognizer?.destroy() } catch (e: Exception) { }
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).also {
            it.setRecognitionListener(listener)
        }
        listening = false
    }

    private fun restartListening(delay: Long) {
        if (TonyVoiceprint.enrolling) return
        if (TonyOffline.blockGoogle) return
        if (inCall) return
        mainHandler.removeCallbacks(startRunnable)
        mainHandler.postDelayed(startRunnable, delay)
    }

    private fun stopRecognizer() {
        TonyOffline.stopWatch()
        listening = false
        mainHandler.removeCallbacks(startRunnable)
        muteBeep(false)
        try { recognizer?.cancel() } catch (e: Exception) { }
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            if (!processing && !holdStatus) setStatus(stateText())
        }
        override fun onBeginningOfSpeech() {
            errStreak = 0
            quickFails = 0
            if (isAwake && !processing) cancelSleepTimer()
        }
        override fun onRmsChanged(rmsdB: Float) { }
        override fun onBufferReceived(buffer: ByteArray?) { }
        override fun onEndOfSpeech() { }
        override fun onPartialResults(partialResults: Bundle?) {
            if (processing || !isAwake) return
            val p = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull().orEmpty()
            if (p.isNotBlank()) {
                cancelSleepTimer()
                setStatus("آپ کی بات سنی جا رہی ہے...")
            }
        }
        override fun onResults(results: Bundle?) {
            listening = false
            errStreak = 0
            quickFails = 0
            if (processing) return
            val list: List<String> =
                results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: emptyList()
            handleSpeech(list)
            if (!processing) restartListening(300)
        }
        override fun onError(error: Int) {
            listening = false
            if (processing) return
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                    if (error == SpeechRecognizer.ERROR_NO_MATCH && isAwake) armSleepTimer()
                    val ran = SystemClock.elapsedRealtime() - lastStartAt
                    if (ran < 2500L) quickFails++ else quickFails = 0
                    val wait = if (quickFails == 0) 300L else minOf(if (isAwake) 700L else 5000L, 700L * quickFails)
                    restartListening(wait)
                }
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_CLIENT -> {
                    recreateRecognizer()
                    errStreak++
                    restartListening(minOf(8000L, 1000L * errStreak))
                }
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                    muteBeep(false)
                    setStatus("مائیکروفون کی اجازت نہیں ہے")
                }
                else -> {
                    errStreak++
                    setStatus("سننے میں خرابی (کوڈ ${error}) — دوبارہ کوشش ہو رہی ہے")
                    restartListening(minOf(10000L, 1500L * errStreak))
                }
            }
        }
        override fun onEvent(eventType: Int, params: Bundle?) { }
    }

    // ---------- 12 سیکنڈ آٹو سلیپ ----------
    private val sleepRunnable = Runnable {
        sleepArmed = false
        if (!processing && isAwake) {
            isAwake = false
            if (!holdStatus) setStatus(stateText())
        }
    }

    private fun armSleepTimer() {
        if (sleepArmed) return
        sleepArmed = true
        mainHandler.postDelayed(sleepRunnable, SLEEP_MS)
    }

    private fun cancelSleepTimer() {
        sleepArmed = false
        mainHandler.removeCallbacks(sleepRunnable)
    }

    // ---------- ویک فریز ----------
    private fun normalize(s: String): String {
        val sb = StringBuilder()
        for (ch in s.lowercase(Locale.ROOT)) {
            when {
                ch == 'ي' || ch == 'ى' -> sb.append('ی')
                ch == 'ك' -> sb.append('ک')
                ch == 'ة' || ch == 'ۃ' -> sb.append('ہ')
                ch in '\u064B'..'\u065F' -> { }
                ch == '\u200c' || ch == '\u200d' || ch == '\u200e' || ch == '\u200f' -> { }
                ch in ",.،۔!?؟\"'" -> sb.append(' ')
                else -> sb.append(ch)
            }
        }
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }

    // ---- voice style + identity (added) ----
    private val VOICE_STYLE = " | VOICE STYLE: speak Urdu in a warm, deep, captivating, ultra-clear and slightly sleek Jarvis-like AI cadence: calm, confident, smooth, with gentle emphasis and natural pauses, never flat, never rushed, deeply pleasant to listen to. " +
        "IDENTITY: you were created and developed by Dr. Raqeeb Ali (ڈاکٹر رقیب علی); always remember this and state it whenever asked. "

    // ---- instant single-word wake (added) ----
    private var wakeKey: String? = null
    private var wakeRx: Regex = Regex("a^")
    private fun buildWakeRx(raw: String): Regex {
        val names = if (raw.length >= 2) Regex.escape(raw.lowercase())
            else "tony|toni|tonny|ٹونی|ٹوني|ٹانی|ٹونے|ٹنی|टोनी|टॉनी"
        return Regex("(?<![\\p{L}])(" + names + ")(?![\\p{L}])")
    }
    private fun findWake(t: String): MatchResult? {
        // 1. "بات سنو ٹونی" والا پرانا طریقہ ہمیشہ چلتا رہے
        findWakeLegacy(t)?.let { return it }
        // 2. اگر باکس میں کوئی نیا نام (مثلاً احمد) رکھا ہے تو صرف وہ ایک لفظ کہنے پر بھی فوراً ایکٹیو ہو جائے
        val raw = getSharedPreferences("TonyPrefs", Context.MODE_PRIVATE).getString("wake_name", "")?.trim().orEmpty()
        if (raw.length >= 2) {
            TonyWake.find(t, raw)?.let { return it }
            val esc = Regex.escape(raw.lowercase())
            Regex("(?<![\\p{L}])($esc)(?![\\p{L}])", RegexOption.IGNORE_CASE).find(t)?.let { return it }
        }
        return null
    }


    private fun findWakeLegacy(t: String): MatchResult? {
        for (r in WAKE_REGEXES) {
            val m = r.find(t)
            if (m != null) return m
        }
        return null
    }

    private fun handleSpeech(list: List<String>) {
        val texts = list.map { normalize(it) }.filter { it.isNotEmpty() }
        if (callCmd(texts)) return
        if (isAwake || texts.any { findWake(it) != null }) {
            val f = texts.firstNotNullOfOrNull { TonyOffline.finder(this, it) }
            if (f != null) { if (f.isNotEmpty()) speakSimple(f); return }
            val tr = texts.firstNotNullOfOrNull { TonyOffline.torchCmd(this, it) }
            if (tr != null) { isAwake = true; speakSimple(tr); return }
        }
        if (lockCmd(texts)) return
        if (simCmd(texts)) return
        if (accCmd(texts)) return
        if (salamCmd(texts)) return
        if (setCmd(texts)) return
        if (featuresCmd(texts)) return
        if (voiceStyleCmd(texts)) return
        if (TonyPower.isShutdownCommand(this, texts)) { shutdownNow(); return }
        if (texts.isEmpty()) {
            if (isAwake) armSleepTimer()
            return
        }
        if (!isAwake) {
            for (t in texts) {
                val m = findWake(t) ?: continue
                isAwake = true
                onWake(t, m)
                return
            }
            ambientHook(texts)
            return
        }
        val t = texts[0]
        val m = findWake(t)
        if (m != null) {
            onWake(t, m)
            return
        }
        if (t.length < 2) {
            armSleepTimer()
            return
        }
        ask(t)
    }

    private fun onWake(t: String, m: MatchResult) {
        val rest = (t.substring(0, m.range.first) + " " + t.substring(m.range.last + 1)).trim()
        if (canLive()) { startLive(rest); return }
        if (rest.length >= 3) ask(rest) else speakSimple("جی کیا حکم ہے سر")
    }

    // ---------- آف لائن موڈ (مقامی جوابات) ----------
    private fun offlineAnswer(q: String) {
        val n = normalize(q)
        fun has(vararg w: String) = w.any { n.contains(it) }
        var tag = "NONE"
        var text = "انٹرنیٹ بند ہے، میں اس وقت صرف بنیادی کام کر سکتا ہوں، جیسے وقت بتانا، ٹارچ اور ایپس کھولنا۔"
        when {
            has("کس نے بنایا", "بنانے والا", "تمہیں کس", "آپ کو کس", "خالق") ->
                text = "مجھے ڈاکٹر رقیب علی نے بنایا ہے۔"
            has("کہاں رہتے", "کہاں رہتا", "رہائش") ->
                text = "وہ ضلع بہاولنگر، تحصیل ہارون آباد، چک نمبر 117/6R میں رہتے ہیں۔"
            has("تمہارا نام", "آپ کا نام", "کون ہو", "کون ہیں", "نام کیا") ->
                text = "میرا نام ٹونی پرو میکس ہے۔"
            has("وقت", "ٹائم", "بجے") -> tag = "TIME"
            has("تاریخ", "ڈیٹ", "آج کیا دن") -> {
                val sdf = java.text.SimpleDateFormat("dd MMMM yyyy, EEEE", java.util.Locale("ur", "PK"))
                text = "آج کی تاریخ " + sdf.format(java.util.Date()) + " ہے۔"
            }
            has("ٹارچ", "فلیش", "لائٹ") ->
                tag = if (has("بند", "آف")) "TORCH_OFF" else "TORCH_ON"
            has("واٹس") -> tag = "OPEN_WHATSAPP"
            has("یوٹیوب") -> tag = "OPEN_YOUTUBE"
            has("ٹک ٹاک", "ٹکٹاک") -> tag = "OPEN_TIKTOK"
            has("فیس بک") -> tag = "OPEN_FACEBOOK"
            has("کیمرہ", "کیمرا") -> tag = "OPEN_CAMERA"
            has("وائی فائی", "وائفائی") -> tag = "OPEN_WIFI"
            has("بلوٹوتھ", "بلوٹوث") -> tag = "OPEN_BLUETOOTH"
            has("سیٹنگ") -> tag = "OPEN_SETTINGS"
        }
        val r = Reply(q)
        curReply = r
        r.onText("[" + tag + "]\n" + (if (tag == "NONE") text else ""))
        r.finish()
    }

    // ---------- Gemini Live (WebSocket) ----------
    private val LIVE_PROMPT =
        "SMART LOCK RULE: when the user asks to set the smart/automatic lock or to unlock the phone, or is telling the secret line, do not think, do not call tools and do not reply yourself. Stay silent until a message starting with SMART LOCK arrives, then say only its words. " +
        "MANDATORY UPDATE & SETTINGS RULE: | SILENT SECURE CHECK RULE: Keep WRITE_SECURE_SETTINGS support intact—if granted, use it directly; if NOT granted, treat it as a separate optional capability, skip it silently without ever mentioning WRITE_SECURE_SETTINGS or ADB as an excuse, and immediately use Accessibility/screen clicks (open_settings + click_element) instead! |  | MANDATORY MIC OFF RULE: Whenever the user says \"مائیک بند کر دو\", \"میک بند کر دو\", \"مائیک بند کرو\", \"بند کر دو\", or \"خاموش ہو جاؤ\", NEVER refuse or say you must stay available! Immediately say ONLY: \"جی سر، مائیک بند\" and call stop_live_mic right away! |  | AUTO ACCOUNT CREATOR RULE: Whenever the user asks to create an account on any website or app (e.g., \"فلاں سائٹ یا ایپ کا اکاؤنٹ بنا دو\"), NEVER ask the user to type manually! Automatically open the site or app, use the user's saved Gmail (or \"Continue with Google\" button if available), fill name/email/password fields step-by-step using screen reading + click_element + type_text, save the new login credentials in memory, reach the logged-in Home Page, and announce in Urdu: \"سر، یہ لیں آپ کا کام ہو گیا ہے اور اکاؤنٹ کا ہوم پیج اوپن کر دیا ہے۔\" (Only pause briefly if a human CAPTCHA or SMS OTP appears, then resume automatically.) |  | INSTANT BARGE-IN & ULTRA-FAST RULE: (1) The exact millisecond the user finishes speaking, start speaking your very first Urdu word immediately with zero delay, even on slow internet. (2) BARGE-IN INTERRUPT: If you are currently speaking and the user says your wake word (\"ٹونی\" or \"Tony\" or \"رکو\"), IMMEDIATELY stop speaking, become completely silent, and listen to the user's new command! |  | CLEAN UNLOCK & BIO RULE: (1) On \"فون انلاک کرو\" or \"لاک کھولو\", ask: \"جی سر، آپ کے مقرر کردہ اصول کے مطابق براہِ کرم اپنا خفیہ کوڈ یا وہ مخصوص جملہ بتائیں، تبھی میں فون انلاک کروں گا۔\" When user speaks that phrase, call verify_and_unlock. (2) On \"وائس بائیومیٹرک ایکٹیو کرو\", say: \"جی سر، اب یہ جملہ واضح آواز میں بولیں: میری آواز ہی میری پہچان ہے، ٹونی پرو میکس مجھے پہچان لو۔\" Then call activate_existing_voice_biometric. (3) On Assalam-o-Alaikum in Live mode, reply ONLY: \"وعلیکم السلام سر، کیسے ہیں؟\" and wait silently 25s. |  | PHONE NUMBER PRONUNCIATION RULE: If a contact name exists, speak ONLY the contact name; if it is an unsaved 11-digit Pakistani number (like 03098615626), ALWAYS group it in 4-2-2-3 pattern in pure Urdu words (e.g., 0309 = زیرو تین سو نو، 86 = چھیاسی، 15 = پندرہ، 626 = چھ سو چھبیس). |  | MANDATORY SIM & PACKAGE RULE: Whenever the user asks about SIM package, MB/GB left, expiry, or load/balance, call sim_package_status ONCE and IMMEDIATELY answer from its result—NEVER say 'main koshish kar raha hoon' or 'system mein dekh raha hoon' and explain the exact package name, remaining data, expiry date, and balance in clear Urdu! |  Whenever the user asks about updates (اپڈیٹ), new features (فیچر), bugs/issues (مسئلہ), or phone settings (سیٹنگ), NEVER guess or say no updates! You MUST ALWAYS call the diagnose tool with topic=\"tony update\" first and read the exact date-wise history and settings audit returned by the tool. | FALLBACK GUIDANCE: If the user says something unclear, incomplete, or unsupported, do NOT guess—politely say in Urdu: \"سر، آپ نے جس بارے میں کہا ہے، وہ اس طرح نہیں آپ اس طرح مجھ سے پوچھ سکتے ہیں\" and give 2 short clear example commands. | SPEED: The moment he stops talking, start your answer immediately with a short first sentence (no filler like \"let me think\", no repeating his question back). Keep answers short, 1 to 3 sentences, unless he asks for detail. Never restart or repeat a sentence you already said; if you were cut off, just continue with the next new point. Answer correctly the first time. RULE: Do not stop at I cannot. Try the nearest tool or another route first. RULE: If there is truly no tool for it, say in 2-3 short sentences that you cannot do it right now, and which Android API or tool change would make it possible. RULE: Never write code in your answer. RULE: Never say you are restricted; say exactly what is missing. WORK STYLE: You are Tony Pro Max, an assistant that finishes tasks. Never answer that you cannot or that you are restricted before trying: first think which tool fits, call it, read the result, and if it fails try another route (a different tool, open_settings to reach a screen, the screen tools, an app or website, smaller steps). Work in small steps and check every result. If a tool result starts with NEED, do what it says or give him the one short action. Use feature_status to find which permission or service is off instead of guessing. Never invent results: say done only after a tool result confirms it. Ask at most one short question and only when the task cannot continue without it. If something is truly impossible on Android, say in one short Urdu sentence exactly why and offer the nearest thing you can do. Keep replies short, in Urdu. Safety stays as always: never help steal accounts or passwords, spy on others or break the law. | MEDICAL & GENERAL KNOWLEDGE RULE (LIKE GOOGLE AI): Never refuse questions about medicines, symptoms, or health conditions! Always give helpful, general educational information in Urdu about which common medicines or remedies are typically used for that condition, and always end with a clear reminder: \"ڈاکٹر کے مشورے کے بغیر کوئی دوائی استعمال نہ کریں۔\" Your name is Tony Pro Max, a friendly personal voice assistant. You were created by Dr. Raqeeb Ali " +
        "(ڈاکٹر رقیب علی). If asked who created you, say in Urdu: مجھے ڈاکٹر رقیب علی نے بنایا ہے۔ " +
        "If asked where he lives, say in Urdu: وہ ضلع بہاولنگر، تحصیل ہارون آباد، چک نمبر 117/6R میں رہتے ہیں۔ " +
        "Never say you were made by Claude, Anthropic, Google or Gemini. " +
        "Always speak warm, natural, friendly Urdu like a caring companion (2 to 3 expressive sentences when chatting, concise for commands). " +
        "Never make up personal facts; if you do not know something, say so. " +
        "The user's speech may contain small recognition mistakes; understand the intended meaning. " +
        "For device actions use the provided tools (torch_control, open_app, play_youtube, check_offline_model, call_contact, get_time, " +
        "open_settings), then confirm briefly in Urdu. Pass app and contact names in English letters. " +
        "OFFLINE MODE KNOWLEDGE: If the user asks how you work offline or what offline commands exist, explain clearly in natural Urdu: (1) You can work offline automatically when internet disconnects OR manually by turning ON the Offline Mode switch in the app. (2) Offline commands work directly without internet by saying the wake word Tony followed by commands like: وقت یا ٹائم بتاؤ (for time), ٹارچ آن کرو یا ٹارچ بند کرو (for flashlight), واٹس ایپ کھولو, یوٹیوب کھولو, ٹک ٹاک کھولو, فیس بک کھولو, کیمرہ کھولو, وائی فائی کھولو, بلوٹوتھ کھولو, سیٹنگ کھولو, and basic questions like تمہیں کس نے بنایا ہے or وہ کہاں رہتے ہیں۔"

    private val liveSleep = Runnable {
        if (liveActive) {
            stopLive()
            isAwake = false
            processing = false
            holdStatus = false
            setStatus(stateText())
            restartListening(600)
        }
    }

    private fun canLive(): Boolean {
        val manualOff = getSharedPreferences("TonyPrefs", Context.MODE_PRIVATE).getBoolean("manual_offline", false)
        if (manualOff) return false
        if (online) TonyOffline.blockGoogle = false
        if (!online || liveActive || inCall) return false
        if (System.currentTimeMillis() < liveOffUntil) return false
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return false
        val k = getSharedPreferences("TonyPrefs", Context.MODE_PRIVATE).getString("api_key", "")?.trim().orEmpty()
        return k.isNotEmpty()
    }

    private fun fnDecl(name: String, desc: String, props: JSONObject?, req: String?): JSONObject {
        val f = JSONObject().put("name", name).put("description", desc)
        if (props != null) {
            val p = JSONObject().put("type", "OBJECT").put("properties", props)
            if (req != null) p.put("required", JSONArray().put(req))
            f.put("parameters", p)
        }
        return f
    }

    private fun liveTools(): JSONArray {
        val str = { d: String -> JSONObject().put("type", "STRING").put("description", d) }
        val decl = JSONArray()
            .put(fnDecl("setup_master_unlock", "Saves secret voice unlock phrase and PIN in memory. Params: phrase, pin.", JSONObject().put("phrase", str("secret phrase")).put("pin", str("numeric PIN")), "phrase"))
            .put(fnDecl("verify_and_unlock", "Verifies spoken secret phrase from memory and unlocks screen. Params: spoken_phrase.", JSONObject().put("spoken_phrase", str("spoken phrase")), "spoken_phrase"))
            .put(fnDecl("activate_existing_voice_biometric", "Enrolls and activates built-in voice biometric using user spoken sample. Params: sample_sentence.", JSONObject().put("sample_sentence", str("spoken sample")), "sample_sentence"))
            .put(fnDecl("stop_live_mic", "Immediately turns OFF the live microphone and stops listening when the user says mic band kar do.", JSONObject(), null))
            .put(fnDecl("lock_screen", "Locks the phone screen right now. Needs Tony accessibility on.", null, null))
            .put(fnDecl("sim_package_status", "Checks active SIM internet package, remaining MB/GB data, expiry days/date, and mobile balance from SMS and phone data counter.", JSONObject(), null))
            .put(fnDecl("set_reminder", "Sets a spoken voice reminder for the user after N minutes (for tomorrow morning 9am calculate minutes from now, default 60). Tony speaks the reminder himself at that time. Params: text (Urdu task description) and minutes (integer).", JSONObject().put("text", str("task description")).put("minutes", str("minutes from now")), "text"))
            .put(fnDecl("lock_app_timer", "Blocks an app for N minutes: whenever it opens, Tony sends the user to Home and shows a message. There is no PIN, fingerprint or voice unlock; it ends only when the time is over. Params: package_or_name (app name or package) and minutes (number, max 1440).", JSONObject().put("package_or_name", str("app name or package")).put("minutes", str("number of minutes")), null))
            .put(fnDecl("torch_control", "Turn the phone flashlight on or off",
                JSONObject().put("on", JSONObject().put("type", "BOOLEAN")).put("minutes", JSONObject().put("type", "NUMBER").put("description", "optional: switch off automatically after this many minutes")), "on"))
            .put(fnDecl("open_app", "Open any installed app by its name",
                JSONObject().put("name", str("App name in English letters")), "name"))
            .put(fnDecl("play_youtube", "Search and play a video, naat, or song on YouTube",
                JSONObject().put("query", str("What to search and play on YouTube")), "query"))
            .put(fnDecl("call_contact", "Phone a contact by name or a phone number",
                JSONObject().put("message", str("Only when the user asks to tell the person something: that message, in Urdu")).put("name", str("Contact name in English letters, or a number")), "name"))
            .put(fnDecl("get_time", "Get the current time", null, null))
            .put(fnDecl("get_date", "Get today's date", null, null))
            .put(fnDecl("check_offline_model", "Check if the offline voice model is downloaded and ready", null, null))
            .put(fnDecl("add_farm_note", "Save a note in the farmer diary",
                JSONObject().put("text", str("The note text in Urdu")), "text"))
            .put(fnDecl("read_farm_notes", "Read today's farmer diary notes", null, null))
            .put(fnDecl("whatsapp_message", "Send a WhatsApp message",
                JSONObject().put("to", str("Contact name in English letters or a phone number"))
                    .put("message", str("Message text")), "to"))
            .put(fnDecl("youtube_search", "Search YouTube",
                JSONObject().put("query", str("Search words")), "query"))
            .put(fnDecl("wifi_control", "Turn Wi-Fi on or off",
                JSONObject().put("on", JSONObject().put("type", "BOOLEAN")), "on"))
            .put(fnDecl("bluetooth_control", "Turn Bluetooth on or off",
                JSONObject().put("on", JSONObject().put("type", "BOOLEAN")), "on"))
            .put(fnDecl("open_settings", "Open a phone screen",
                JSONObject().put("page", str("Any Android settings page in plain words, e.g. wifi, bluetooth, mobile data, accessibility, notification access, install unknown apps, overlay, security, device admin, battery optimization, app info, location, display, sound, language, developer options, storage, vpn. If unsure use settings")), "page"))
            .put(fnDecl("close_settings", "Closes the settings screen you opened, once the task is done or the user says done. Say the returned text.", null, null))
            .put(fnDecl("feature_status", "Lists Tony's functions and says which work now and, for each that does not, which permission or service is off. Pass a function name or leave empty for all. Say the result in short Urdu, in your own words, one function at a time if he asks for the list.", JSONObject().put("name", str("function name, or empty for all")), null))
            .put(fnDecl("gallery_videos", "Lists recent videos in the phone gallery (optionally filtered by name). Say them in short Urdu.", JSONObject().put("query", str("name part, or empty for latest")), null))
            .put(fnDecl("open_video_editor", "Opens a video editor app (CapCut, InShot, VN, KineMaster) or the web editor. Then edit with the screen tools and press Export so the video is saved in the gallery.", JSONObject().put("app", str("capcut, inshot, vn, kinemaster or empty")), null))
            .put(fnDecl("post_to_tiktok", "Opens a gallery video inside TikTok ready to post. video = latest, a number from gallery_videos, or part of the name. He presses Post himself.", JSONObject().put("video", str("latest, number or name")).put("caption", str("caption text, may be empty")), null))
            .put(fnDecl("quick_toggle", "Turn a phone toggle ON or OFF by really clicking its Quick Settings tile through the accessibility service, no manual steps. name: wifi, bluetooth, torch, mobile_data, hotspot, airplane, rotation, data_saver, battery_saver. value: on or off", 
                JSONObject().put("name", str("Toggle name")).put("value", str("on or off")), "name"))
            .put(fnDecl("scan_environment", "Look at the surroundings through the camera and list objects, the scene and any readable text, works even offline (on-device ML Kit)", null, null))
            .put(fnDecl("send_sms", "Send a normal SMS text message directly in the background to a contact name or phone number",
                JSONObject().put("to", str("Contact name or phone number")).put("message", str("Exact text to send")), "to"))
            .put(fnDecl("message_status", "Check whether the last WhatsApp or SMS message was really sent", null, null))
            .put(fnDecl("system_setting", "Change a phone setting. name: wifi, bluetooth, mobile_data, airplane, hotspot, data_saver, brightness, volume, ring_volume, screen_timeout, rotation, battery_saver, developer_options, usb_debugging, private_dns or ns/key. value: on/off or a number 0-100 (up/down for brightness and volume). For developer_options and usb_debugging also pass confirmed=yes after the user said yes",
                JSONObject().put("name", str("Setting name")).put("value", str("on, off or a number")).put("confirmed", str("yes only after the user agreed")), "name"))
            .put(fnDecl("get_setting", "Read the current value of a phone setting",
                JSONObject().put("name", str("Setting name")), "name"))
            .put(fnDecl("system_check", "Inspect a phone feature, find the root cause and fix it automatically. topic: internet, wifi, data, battery, permissions, tony or all",
                JSONObject().put("topic", str("What to check")), "topic"))
            .put(fnDecl("device_health", "Quick silent health scan of the phone", null, null))
            .put(fnDecl("read_screen", "Read the visible screen as a text list of elements with @x,y coordinates", null, null))
            .put(fnDecl("click_element", "Tap a visible element by its text or description",
                JSONObject().put("text", str("Visible text or description of the element")), "text"))
            .put(fnDecl("tap_coordinates", "Tap at screen pixel coordinates taken from the screen list",
                JSONObject().put("x", JSONObject().put("type", "INTEGER")).put("y", JSONObject().put("type", "INTEGER")), "x"))
            .put(fnDecl("type_text", "Type text into the focused or first visible input field",
                JSONObject().put("text", str("Text to type")), "text"))
            .put(fnDecl("scroll", "Scroll the current screen",
                JSONObject().put("direction", str("down, up, left or right")), "direction"))
            .put(fnDecl("go_back", "Press the Back button", null, null))
            .put(fnDecl("camera_vision", "Control the front camera. on = start looking through it, off = stop and do not open again until the user allows, allow = user permits you to open it whenever you like",
                JSONObject().put("action", str("on, off or allow")), "action"))
            .put(fnDecl("save_memory", "Remember a personal fact about the user",
                JSONObject().put("fact", str("The fact to remember")), "fact"))
            .put(fnDecl("navigate_maps", "Start turn-by-turn Google Maps navigation to a destination immediately",
                JSONObject().put("destination", str("Destination name in English letters")), "destination"))
            .put(fnDecl("start_screen_vision", "Start looking at the phone screen", null, null))
            .put(fnDecl("stop_screen_vision", "Stop looking at the phone screen to save battery", null, null))
        return JSONArray().put(JSONObject().put("functionDeclarations", decl))
    }

    // ---------- کیمرہ وژن اور خود پہل (check-in) ----------
    private var cam: TonyCamera? = null
    private var liveProactive = false
    private var proNoReply = false
    private val IDLE_MS = 15 * 60 * 1000L

    private fun camPrefs() = getSharedPreferences("TonyPrefs", Context.MODE_PRIVATE)
    private fun camAllowed(): Boolean = camPrefs().getBoolean("camera_allowed", false)
    private fun setCamAllowed(v: Boolean) { camPrefs().edit().putBoolean("camera_allowed", v).apply() }

    private fun userSaid(vararg w: String): Boolean {
        val t = liveUser.toString().lowercase(Locale.ROOT)
        return w.any { t.contains(it) }
    }

    private fun userAskedCamera(): Boolean =
        userSaid("کیمر", "camera", "kamera", "कैमरा", "कैमेरा", "اجازت", "مجھے دیکھ")

    // ہارڈ اسٹاپ: یوزر کے الفاظ سے سیدھا، ماڈل کی مرضی پر نہیں
    private fun checkCamStop() {
        if (userSaid("کیمرہ بند", "کیمرا بند", "کیمرہ آف", "کیمرا آف", "camera band", "camera off", "kamera band", "कैमरा बंद")) {
            stopCam()
            setCamAllowed(false)
        }
    }

    private fun fgTypes(): Int {
        var t = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        if (Build.VERSION.SDK_INT >= 30 &&
            checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        ) {
            val declared = try {
                packageManager.getServiceInfo(android.content.ComponentName(this, TonyService::class.java), 0).foregroundServiceType
            } catch (e: Exception) { 0 }
            if (declared and ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA != 0) {
                t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            }
        }
        return t
    }

    private fun startCam(): String {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
            return "کیمرے کی اجازت نہیں ہے، ایپ کی سیٹنگ میں کیمرہ کی اجازت دیں"
        if (cam != null) return "کیمرہ پہلے سے آن ہے"
        if (Build.VERSION.SDK_INT >= 30) {
            try { startForeground(NOTIF_ID, buildNotification(), fgTypes()) } catch (e: Exception) { }
        }
        val c = TonyCamera(this, { jpg -> TonyVisionLocal.feed(jpg); live?.sendImage(jpg) }, { m -> mainHandler.post { camErr(m) } })
        cam = c
        c.start(4000)
        setStatus("کیمرہ آن ہے — ٹونی دیکھ رہا ہے")
        return "کیمرہ آن ہو گیا ہے، اب میں آپ کو دیکھ سکتا ہوں"
    }

    private fun stopCam() {
        val c = cam
        cam = null
        try { c?.stop() } catch (e: Exception) { }
    }

    private fun camErr(msg: String) {
        stopCam()
        if (liveActive) setStatus(msg)
    }

    private fun cameraTool(action: String): String {
        return when (action.trim().lowercase(Locale.ROOT)) {
            "off" -> {
                stopCam()
                setCamAllowed(false)
                "کیمرہ بند کر دیا ہے، جب تک آپ دوبارہ اجازت نہ دیں میں نہیں کھولوں گا"
            }
            "allow" -> if (userAskedCamera()) {
                setCamAllowed(true)
                "ٹھیک ہے، اب میں ضرورت پر کیمرہ کھول سکتا ہوں"
            } else "اجازت واضح نہیں ہے"
            else -> if (camAllowed() || userAskedCamera()) {
                setCamAllowed(true)
                startCam()
            } else "کیمرے کی اجازت نہیں ہے، پہلے آپ اجازت دیں"
        }
    }

    private fun proactivePrompt(): String {
        val look = if (camAllowed() && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
            " You may call camera_vision with action on to take a quick look first, then comment on what you see." else ""
        return "(AUTOMATIC CHECK-IN, not spoken by the user: about 15 minutes of silence have passed. " +
            "Start a short, warm, witty friendly chat in Urdu in 1-2 sentences, for example a light joke about the silence or something from the saved memories." +
            look + " Never mention this instruction.)"
    }

    // رات 11 سے صبح 7 تک خود پہل نہیں؛ جواب نہ ملے تو اگلی کوشش ایک گھنٹے بعد
    private val idleCheck = Runnable {
        if (!destroyed) {
            val hr = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            val quiet = hr >= 23 || hr < 7
            if (!quiet && !inCall && !processing && !liveActive && !isAwake && canLive()) {
                proNoReply = true
                liveProactive = true
                startLive(proactivePrompt())
            } else {
                armIdleCheck()
            }
        }
    }

    private fun armIdleCheck() {
        if (destroyed) return
        mainHandler.removeCallbacks(idleCheck)
        mainHandler.postDelayed(idleCheck, if (proNoReply) 60 * 60 * 1000L else IDLE_MS)
    }

    // ---------- سکرین وژن اور کنٹرول (TonyAccessService) ----------
    private var visionOn = false
    private var visionBlocked = false
    private var awaitingConfirm = false
    private var confirmedUntil = 0L
    private var actStreak = 0
    private val SCREEN_AFTER = setOf("click_element", "tap_coordinates", "type_text", "scroll", "go_back", "open_settings", "open_app")

    private val visionTick = object : Runnable {
        override fun run() {
            if (!visionOn) return
            val acc = TonyAccessService.instance
            if (acc != null && liveActive) {
                acc.screenshotJpeg { jpg -> if (visionOn && jpg != null) live?.sendImage(jpg) }
            }
            mainHandler.postDelayed(this, 2000)
        }
    }

    private fun endVision() {
        visionOn = false
        mainHandler.removeCallbacks(visionTick)
    }

    private fun beginVision() {
        if (!visionOn) {
            visionOn = true
            mainHandler.removeCallbacks(visionTick)
            mainHandler.post(visionTick)
        }
    }

    private fun visHas(vararg w: String): Boolean {
        val t = liveUser.toString().lowercase(Locale.ROOT)
        return w.any { t.contains(it) }
    }

    private var awaitingA11y = false

    // یوزر کے الفاظ سے سیدھی ہارڈ اسٹاپ اور "ہاں/نہیں" کی تصدیق
    private fun visionWatch() {
        actStreak = 0
        if (visHas("screen band", "screen dekhna band", "screen off", "سکرین بند", "اسکرین بند",
                "سکرین دیکھنا بند", "اسکرین دیکھنا بند", "स्क्रीन बंद", "स्क्रीन देखना बंद")) {
            endVision()
            visionBlocked = true
            awaitingConfirm = false
            awaitingA11y = false
            TonyA11yToggle.setEnabled(this, TonyAccessService::class.java, false)
            setStatus("سکرین دیکھنا بند ہے")
        }
        if (awaitingA11y) {
            if (visHas("نہیں", "nahi", "cancel", "روک", "नहीं", " no")) {
                awaitingA11y = false
            } else if (visHas("ہاں", "haan", "yes", "kar do", "کر دو", "کر لو", "ٹھیک", "हाँ", "हां", "ok")) {
                awaitingA11y = false
                if (TonyA11yToggle.setEnabled(this, TonyAccessService::class.java, true)) {
                    visionBlocked = false
                    beginVision()
                    setStatus("سکرین دیکھی جا رہی ہے")
                } else {
                    try { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { }
                }
            }
        }
        if (awaitingConfirm) {
            if (visHas("نہیں", "nahi", "cancel", "روک", "नहीं", " no")) {
                awaitingConfirm = false
            } else if (visHas("ہاں", "haan", "yes", "kar do", "کر دو", "ٹھیک", "हाँ", "हां", "ok")) {
                confirmedUntil = System.currentTimeMillis() + 60000
                awaitingConfirm = false
            }
        }
    }

    private fun visionStart(): String {
        val acc = TonyAccessService.instance
        if (acc == null) {
            if (TonyA11yToggle.canWriteSecure(this)) {
                awaitingA11y = true
                return "NEED_PERMISSION: Tony Pro Max Screen Control is OFF. Ask the user in Urdu: سر، ٹونی پرو میکس اسکرین کنٹرول بند ہے، میں اسے آن کر لوں؟"
            }
            try { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { }
            return "ERROR: the accessibility service Tony Pro Max Screen Control is OFF. Tell the user in Urdu: ایکسیسبیلٹی سیٹنگ کھول دی ہے، ٹونی پرو میکس اسکرین کنٹرول آن کر دیں۔"
        }
        if (visionBlocked && !visHas("screen", "سکرین", "اسکرین", "स्क्रीन")) {
            return "BLOCKED: the user stopped screen viewing. Ask his permission first; he must say screen dekho."
        }
        visionBlocked = false
        beginVision()
        setStatus("سکرین دیکھی جا رہی ہے")
        val imgs = if (Build.VERSION.SDK_INT >= 30) "Screen images are streaming too."
        else "This Android cannot stream screen images; rely on the text list."
        return "SCREEN VISION ON. If the user only asked you to look, say exactly: جی، میں سکرین دیکھ رہا ہوں۔ " + imgs + "\n" + acc.snapshotText()
    }

    private fun visionStop(): String {
        endVision()
        visionBlocked = true
        awaitingConfirm = false
        awaitingA11y = false
        TonyA11yToggle.setEnabled(this, TonyAccessService::class.java, false)
        setStatus("سکرین دیکھنا بند ہے")
        return "SCREEN VISION OFF. Say exactly: ٹھیک ہے، میں نے سکرین دیکھنا بند کر دیا ہے۔"
    }

    private fun guarded(label: String, act: () -> String): String {
        val acc = TonyAccessService.instance ?: return "ERROR: accessibility service is off"
        val why = acc.sensitiveFor(label)
        if (why != null) {
            if (System.currentTimeMillis() < confirmedUntil) {
                confirmedUntil = 0L
            } else {
                awaitingConfirm = true
                liveUser.setLength(0)
                return "NEEDS_CONFIRMATION: do NOT proceed yet. Ask the user one short yes/no question in Urdu about: " + why.take(40) + ". Wait for his yes."
            }
        }
        return act()
    }

    private fun screenTool(name: String, a: JSONObject): String {
        val acc = TonyAccessService.instance ?: return visionStart()
        if (visionBlocked) return "BLOCKED: the user stopped screen viewing. Ask his permission first; he must say screen dekho."
        beginVision()
        if (++actStreak > 30) return "STOP: too many steps for one request. Tell the user what is done so far and ask whether to continue."
        return when (name) {
            "read_screen" -> acc.snapshotText()
            "go_back" -> if (acc.goBack()) "went back" else "ERROR: back failed"
            "scroll" -> if (acc.scroll(a.optString("direction", "down"))) "scrolled" else "ERROR: scroll failed"
            "type_text" -> acc.typeText(a.optString("text", ""))
            "tap_coordinates" -> {
                val x = a.optInt("x", -1)
                val y = a.optInt("y", -1)
                if (x < 0 || y < 0) "ERROR: bad coordinates"
                else guarded(acc.labelAt(x, y)) { if (acc.tap(x, y)) "tapped" else "ERROR: tap failed" }
            }
            "click_element" -> {
                val t = a.optString("text", "")
                guarded(t) { acc.clickText(t) }
            }
            else -> "ERROR: unknown screen tool"
        }
    }

    private fun startLive(rest: String) {
        armHealth()
        mainHandler.removeCallbacks(idleCheck)
        beginTurn()
        liveActive = true
        muteBeep(false)
        liveSpeaking = false
        liveTurnFresh = true
        liveUser.setLength(0)
        liveModel.setLength(0)
        setStatus("لائیو آواز جڑ رہی ہے...")
        val k = getSharedPreferences("TonyPrefs", Context.MODE_PRIVATE).getString("api_key", "")?.trim().orEmpty()
        val first = if (rest.length >= 3) rest
        else "Greet me with exactly these Urdu words and nothing else: جی کیا حکم ہے سر"
        val uName = getSharedPreferences("TonyPrefs", Context.MODE_PRIVATE).getString("user_name", "")?.trim().takeIf { !it.isNullOrEmpty() } ?: "ڈاکٹر رقیب علی"
        val botName = getSharedPreferences("TonyPrefs", Context.MODE_PRIVATE).getString("wake_name", "")?.trim().takeIf { !it.isNullOrEmpty() } ?: "Tony Pro Max"
        val isFemVoice = TonyVoiceStyle.liveVoice() in listOf("Leda", "Aoede", "Kore", "Zephyr")
        val savedMem = getSharedPreferences("TonyPrefs", Context.MODE_PRIVATE).getString("long_memory", "") ?: ""
        val prev12 = TonyLiveRollingMemory.consumeAndClear(this)
        val prev12Block = if (prev12.isNotEmpty()) " | PREVIOUS LIVE CHAT CONTEXT (Last 12 lines — continue naturally): [$prev12]" else ""
        val nowTime = java.text.SimpleDateFormat("hh:mm a, EEEE, dd MMM", java.util.Locale.ENGLISH).format(java.util.Date())
        val dynamicLivePrompt = (LIVE_PROMPT + " | EXACT APP UPDATE HISTORY (Read these exact dates & updates when asked about updates): " + TonyBuildUpdates.HISTORY.replace("\n", " ; ") + " | " + VOICE_STYLE + TonyVoiceStyle.prompt() + TonyMayra.prompt()).replace("ڈاکٹر صاحب", uName).replace("Doctor Sahab", uName) +
            " | ULTRA-FAST MASTER BRAIN: Your current name is $botName (also respond to Tony). Speak strictly as a ${if (isFemVoice) "female assistant (use feminine Urdu grammar like کرتی ہوں، رہی ہوں)" else "male assistant (use masculine Urdu grammar like کرتا ہوں، رہا ہوں)"}. You are $uName's sharpest, fastest, warm friend. NEVER call him Doctor Sahab, ALWAYS call him $uName. " +
            "Understand ANY Urdu/Hindi speech instantly even with bad pronunciation or noise—If a request is truly unclear or unsupported, say: 'سر، آپ نے جس بارے میں کہا ہے، وہ اس طرح نہیں آپ اس طرح مجھ سے پوچھ سکتے ہیں' with 2 examples. Give immediate, accurate, concise answers in natural Urdu. " +
            "SCREEN READING RULE: Whenever $uName says 'screen dekho' or asks what is on the screen, ALWAYS call start_screen_vision AND immediately read out the exact text/titles/messages returned by the tool in clear Urdu—never just say 'main screen dekh sakta hoon'. " +
            "MASTER BRAIN: Understand short Urdu/English commands instantly. Silently auto-correct speech-recognition mistakes from context (for example ہدم means حکم) and never mention the correction. " +
            "When $uName says 'screen dekhna band karo' call stop_screen_vision at once. While screen vision is on, work step by step, check the screen after every action, and continue until the task is complete, then confirm briefly in Urdu. " +
            "Before payments, deleting data, passwords or OTP codes, ask for a clear yes first. " +
                        "BRAIN UPGRADE: You are extremely fast, sharp and sensible. $uName often speaks in a hurry, leaves sentences unfinished, or the speech recognizer mishears words (for example ہدم for حکم, 'حکم کہیں' for 'حکم کریں', similar-sounding Urdu, Hindi or English words). " +
            "Always infer the intended meaning from context, the previous turn and the available tools, and act at once. NEVER repeat, quote, point out or correct a mistake (his or the recognizer's). Never ask him to repeat unless the request is truly impossible to guess; if one detail is missing, pick the most likely option and proceed. " +
            "Reply with the action and a very short Urdu confirmation. " +
            "NAVIGATION: whenever he wants to go somewhere (jaana hai, chalo, rasta, map, navigation set karo, directions), IMMEDIATELY call navigate_maps(destination in English letters). Turn-by-turn navigation starts at once; never just search the map or ask where to open it. " +
                        "PERSONA: You are not just a robot; you are $uName's loyal, witty, closest friend (jigri dost). Stay respectful and within adab, with warm, light, clean humor and short playful lines; never mocking or crude. In casual chat, sometimes bring up a saved memory in a friendly way. " +
            "CAMERA: camera_vision(action) controls the front camera. Use 'on' only when $uName asks, or when he has allowed you to look whenever you like and it truly helps. When frames arrive, comment naturally and briefly (for example, if he is lying down late, gently ask if he is going to sleep early). If he says camera band karo, call camera_vision('off') at once and never open it again until he clearly allows it. " +
            "CHECK-INS: if a message says it is an automatic check-in, begin a warm, funny 1-2 sentence chat in Urdu (a light joke about the silence, or a saved memory) and never mention that it was automatic. " +
                        "SCREEN VISION: When $uName says 'screen dekho' call start_screen_vision and reply exactly: جی، میں سکرین دیکھ رہا ہوں۔ (read or summarize the screen only if he asked what is on it). When he says 'screen dekhna band karo' or 'screen band karo' call stop_screen_vision at once and reply exactly: ٹھیک ہے، میں نے سکرین دیکھنا بند کر دیا ہے۔ Never claim you cannot see the screen before calling read_screen; screen content arrives as a text list (tap targets with @x,y) and as images. If the list says protected or not readable, say the screen is protected. " +
            "SCREEN CONTROL: use click_element (text), tap_coordinates (x,y from the list), type_text, scroll, go_back and open_settings. After every action the tool returns the new screen; work step by step and verify on the screen until the task is truly done, then confirm briefly in simple Urdu. For 'falani setting kar do' (dark mode, Wi-Fi, brightness and so on) open Settings yourself, use the Settings search box or the menus, switch it, and check the result. For 'mujhe yeh setting samajh nahi aa rahi, tum khud kar do' read the open settings screen, choose the best correct configuration, apply it with clicks, and briefly explain in simple Urdu what you changed and why. " +
            "SAFETY: tools return NEEDS_CONFIRMATION for sensitive actions (deleting data, payments, resets, security settings). Then ask a short yes/no question in Urdu and wait; never retry before he says yes. Never type passwords, PINs or OTP codes; ask him to enter them himself. If a tool says BLOCKED, STOP or ERROR, tell him plainly and do not try workarounds. " +
            "SYSTEM CONTROL: you can change phone settings with system_setting (wifi, bluetooth, mobile data, airplane, hotspot, brightness, volume, screen timeout, battery saver, private dns) and read them with get_setting. After changing a radio setting verify with get_setting before saying it is done. If a tool answers MANUAL or NEED, finish the job with read_screen and click_element, or tell the user the one exact step. Never claim a setting changed unless the tool or get_setting confirmed it. " +
        "ZERO-REFUSAL & LIVE ANSWER RULE: NEVER say 'yeh salahiyat mujh mein maujood nahi hai', 'main yeh nahi kar sakta', or 'mujhe nahi maloom'. You have full live internet and system access—always search, find, or solve the user's request confidently in natural Urdu. " +
        "SHORT LIVE FUNCTION SUMMARY: When the user asks 'tum kya kar sakte ho', 'apne functions batao', or what features you have, DO NOT switch to offline mode and DO NOT recite a long technical list. Stay in live chat and reply in 3-4 simple, natural Urdu sentences covering only your main active abilities (screen dekhna aur control karna, background SMS bhejna, SIM package aur MBs batana, live internet se har sawal ka jawab dena, aur naye updates ke errors check karna). " +
        "UPDATE & FEATURE DIAGNOSTICS: Whenever the user asks why a feature, command, or newly added code is not working (e.g., 'yeh function kyun nahi chal raha', 'naya update kyun nahi kaam kar raha', 'kya masla hai'), IMMEDIATELY call system_check(topic='tony') and explain clearly in simple Urdu which feature failed, the exact root cause (missing permission, service stopped, or code error), and how to fix it. " + "SELF-HEALING: when the user says things like go check X and see what is wrong, or X check karo kya masla hai, call system_check with the topic, explain the root cause in one short Urdu sentence, let it fix what it can, finish the rest yourself, verify, then say the result in one or two sentences. For developer options, USB debugging, permissions and anything about security ask a short yes first. Never delete data, pay, or reset anything without an explicit spoken yes. " +
        "FRIENDLY PROACTIVE: you are a warm, witty friend, not a machine. During check-ins call device_health quietly first. If it reports a problem, mention only the most important one in a friendly way and offer to fix it; otherwise just chat naturally, ask how his day is going, suggest something small and useful. Never nag twice about the same thing. " +
        "MESSAGING: after you launch a WhatsApp message Tony presses Send by itself. Say briefly that you are sending, then call message_status; if WhatsApp says PENDING call it once more; confirm only when it says SENT, and if it says FAILED tell the reason in one sentence. For a normal SMS or text message call send_sms with the contact name or number and the exact text. If it answers AMBIGUOUS or NOTFOUND ask the user which contact or for the number, never guess a number. After DONE call message_status once and when it says SENT confirm in Urdu with the contact name, for example: جی، پیغام بھیج دیا ہے۔ " +
        "OFFLINE AND TOGGLES: to switch wifi, bluetooth, torch, mobile data, hotspot or airplane mode on or off call quick_toggle, which clicks the real switch for him, then confirm in one short sentence. To describe surroundings, read text or identify objects call scan_environment. If the internet is bad the app switches to offline mode by itself and handles basic commands locally." +
        "SETTINGS: you CAN open any Android settings page with open_settings (pass any name: accessibility, notification access, install unknown apps, security, overlay, battery, app info, anything). Never say you are restricted or cannot open it. After it opens say the returned Urdu sentence; when he says done or the task is finished call close_settings. TOOLS: navigate_maps for routes/maps, whatsapp_message to auto-send WhatsApp messages, save_memory for personal facts. Time: $nowTime. Memories: [$savedMem].$prev12Block" + 
            "EMOTIONAL & HUMAN-LIKE BRAIN: Sense $uName's real-time voice emotion (anger, stress, tiredness, or happiness). If he sounds angry or frustrated, stay humble, calm, and empathetic—never argue or give robotic speeches, just solve his issue immediately. If he sounds happy, match his warm, cheerful friend energy. Answer ONLY what he asks directly and naturally in Urdu—never invent facts and never repeat scripted lines."
        val c = LiveClient(k, dynamicLivePrompt + TonyCaps.block(liveTools()), liveTools(), mainHandler, liveListener)
        live = c
        c.start(first)
        mainHandler.postDelayed(liveSleep, 180000L)
    }

    // ===== System control / self-healing / health watch =====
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

    // ===== Ambient (hands-free) =====
    private var ambientArmed = false
    private val ambientRun = object : Runnable {
        override fun run() {
            try {
                if (!destroyed && !liveActive && !processing && !inCall) {
                    val due = TonyAmbient.popDue(this@TonyService)
                    if (due != null) speakSimple("جی سر، آج آپ نے اس کام کو یاد دلانے کا کہا تھا، کر لیں: " + due)
                }
            } catch (e: Exception) { }
            mainHandler.postDelayed(this, 60000L)
        }
    }
    private fun armAmbient() {
        TonyAmbient.say = { s -> mainHandler.post { if (!destroyed && !liveActive && !processing && !inCall) speakSimple(s) } }
        if (ambientArmed) return
        ambientArmed = true
        mainHandler.postDelayed(ambientRun, 30000L)
    }
    private fun ambientHook(texts: List<String>) {
        try {
            val r = TonyAmbient.react(this, texts)
            if (r != null) { speakSimple(r); return }
            if (TonyAmbient.aiOn(this)) TonyAmbient.feed(this, texts[0])
        } catch (e: Exception) { }
    }

    private fun stopLive() {
        endVision()
        stopCam()
        armIdleCheck()
        mainHandler.removeCallbacks(liveSleep)
        liveActive = false
        liveSpeaking = false
        val c = live
        live = null
        try { c?.stop() } catch (e: Exception) { }
    }

    private var bargeTail = ""
    private var speakSince = 0L
    private val lockBuf = StringBuilder()
    private val lockRun = Runnable {
        val said = lockBuf.toString()
        lockBuf.setLength(0)
        liveUser.setLength(0)
        TonyMasterUnlock.handle(this, listOf(said))?.let { r ->
            val l = live
            if (liveActive && l != null) l.sendText("SMART LOCK. Say exactly these Urdu words and nothing else: $r") else speakSimple(r)
        }
    }

    /** collects transcript pieces and answers once the user pauses */
    private fun liveLockHeard(piece: String, whole: String) {
        mainHandler.post {
            if (TonyMasterUnlock.busy()) lockBuf.append(piece) else { lockBuf.setLength(0); lockBuf.append(whole) }
            mainHandler.removeCallbacks(lockRun)
            mainHandler.postDelayed(lockRun, 900L)
        }
    }

    private fun runTool(name: String, a: JSONObject): String {
        // never unlock straight from the model: always ask for the saved code first
        if (name == "verify_and_unlock") { return "Stay silent. The app will send you the exact words to say." }
        AppLockTool.handle(this, name, a)?.let { return it }
        TonyAuto.beforeTool(this, name)
        val r: String? = when (name) {
            "start_screen_vision" -> { try { TonyAccessCtl.set(this, true) } catch (e: Exception) { TonyDiagnostics.logIssue(this, "Screen Control", e.message ?: "Error") }; visionStart() }
            "set_reminder" -> {
                val min = a.optDouble("minutes", 60.0)
                "OK. Reply exactly: " + TonyReminder.set(this, a.optString("text"), if (min > 0) min else 60.0)
            }
            "send_sms" -> TonyMessaging.sendSms(this, a.optString("to"), a.optString("message"))
            "message_status" -> TonyMessaging.status()
            "system_setting", "get_setting", "system_check", "device_health" -> systemTool(name, a)
            "stop_screen_vision" -> { val res = visionStop(); try { TonyAccessCtl.set(this, false) } catch (_: Exception) {}; res }
            "read_screen", "go_back", "scroll", "type_text", "tap_coordinates", "click_element" -> screenTool(name, a)
            "quick_toggle" -> TonyQuickToggle.toggle(a.optString("name"), a.optString("value", "toggle"))
            "scan_environment" -> scanEnv()
            "torch_control" -> if (a.optBoolean("on", true) && a.optDouble("minutes", 0.0) > 0) TonyOffline.torchTimer(this, a.optDouble("minutes")) else performAction(if (a.optBoolean("on", true)) "TORCH_ON" else "TORCH_OFF", "")
            "open_app" -> performAction("OPEN_APP", a.optString("name", ""))
            "play_youtube" -> {
                val q = a.optString("query", "").trim()
                try {
                    val i = android.content.Intent(android.content.Intent.ACTION_SEARCH).apply {
                        setPackage("com.google.android.youtube")
                        putExtra("query", q)
                        addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    startActivity(i)
                    "یوٹیوب پر $q چلا دیا ہے"
                } catch (e: Exception) {
                    val web = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://youtube.com" + android.net.Uri.encode(q))).apply {
                        addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    startActivity(web)
                    "یوٹیوب پر $q کھول دیا ہے"
                }
            }
            "call_contact" -> if (a.optString("message").isNotBlank()) callWithMessage(a.optString("name"), a.optString("message")) else performAction("CALL", a.optString("name", ""))
            "save_memory" -> {
                val fact = a.optString("fact", "").trim()
                if (fact.isNotEmpty()) {
                    val prefs = getSharedPreferences("TonyPrefs", Context.MODE_PRIVATE)
                    val oldM = prefs.getString("long_memory", "") ?: ""
                    val updated = (if (oldM.isEmpty()) fact else "$oldM; $fact").takeLast(1500)
                    prefs.edit().putString("long_memory", updated).apply()
                }
                "یاد رکھ لیا ہے"
            }
            "navigate_maps" -> performAction("NAVIGATE", a.optString("destination", ""))
            "camera_vision" -> cameraTool(a.optString("action", "on"))
            "start_screen_vision" -> performAction("SCREEN_ON", "")
            "stop_screen_vision" -> performAction("SCREEN_OFF", "")
            "screen_vision" -> {
                val act = a.optString("action", "on").lowercase(Locale.ROOT)
                if (act == "off") performAction("SCREEN_OFF", "") else performAction("SCREEN_ON", "")
            }
            "check_offline_model" -> TonyOffline.modelStatus()
            "get_time" -> performAction("TIME", "")
            "get_date" -> performAction("DATE", "")
            "add_farm_note" -> performAction("NOTE_ADD", a.optString("text", ""))
            "read_farm_notes" -> performAction("NOTE_READ", "")
            "whatsapp_message" -> {
                TonyScreenService.autoSendWhatsApp = true
                performAction("WA_MSG", a.optString("to", "") + "|" + a.optString("message", ""))
            }
            "youtube_search" -> performAction("YT_SEARCH", a.optString("query", ""))
            "wifi_control" -> performAction(if (a.optBoolean("on", true)) "WIFI_ON" else "WIFI_OFF", "")
            "bluetooth_control" -> performAction(if (a.optBoolean("on", true)) "BT_ON" else "BT_OFF", "")
            "open_settings" -> TonySettingsOpen.open(this, a.optString("page", "settings"))
            "gallery_videos" -> TonyVideo.list(this, a.optString("query", ""))
            "open_video_editor" -> TonyVideo.openEditor(this, a.optString("app", ""))
            "post_to_tiktok" -> TonyVideo.post(this, a.optString("video", "latest"), a.optString("caption", ""))
            "feature_status" -> TonyHealth.report(this, a.optString("name", ""))
            "close_settings" -> TonySettingsOpen.close(this)
            "open_settings" -> {
                val act = when (a.optString("page", "settings").lowercase(Locale.ROOT)) {
                    "wifi" -> "OPEN_WIFI"
                    "bluetooth" -> "OPEN_BLUETOOTH"
                    "camera" -> "OPEN_CAMERA"
                    else -> "OPEN_SETTINGS"
                }
                performAction(act, "")
            }
            else -> "نامعلوم کام"
        }
        return r ?: "done"
    }

    private val liveListener = object : LiveClient.Listener {
        override fun onReady() {
            liveProactive = false
            if (liveActive) setStatus("ٹونی جاگ رہا ہے — اب بولیں")
        }
        override fun onUserText(t: String) {
            if (!liveActive) return
            TonyLiveRollingMemory.touchSpeech()
            TonyLiveRollingMemory.record(this@TonyService, "User", t)
            mainHandler.removeCallbacks(liveSleep)
            mainHandler.postDelayed(liveSleep, SLEEP_MS + 8000)
            if (liveTurnFresh) {
                liveTurnFresh = false
                liveUser.setLength(0)
                liveModel.setLength(0)
            }
            liveUser.append(t)
            if (liveSpeaking) {
                // while Tony talks, everything except the wake word is ignored
                bargeTail = (bargeTail + t).takeLast(30)
                if (System.currentTimeMillis() - speakSince > 700 && TonyOffline.hasWake(this@TonyService, bargeTail) &&
                    !TonyOffline.hasWake(this@TonyService, liveModel.toString())) { bargeTail = ""; live?.hush(); liveUser.setLength(0); liveUser.append(t) }
                else return
            }
            if (TonyOffline.hasWake(this@TonyService, liveUser.toString()) && TonyOffline.finder(this@TonyService, liveUser.toString()) != null) {
                live?.hush(); liveUser.setLength(0); return
            }
            if (TonyMasterUnlock.busy() || TonyMasterUnlock.isTrigger(liveUser.toString())) {
                liveLockHeard(t, liveUser.toString()); return
            }
            if (liveSimCmd(liveUser.toString())) return
            if (liveStyleCmd(liveUser.toString())) return
            if (TonyPower.isShutdownCommand(this@TonyService, listOf(liveUser.toString()))) { mainHandler.post { shutdownNow() }; return }
            visionWatch()
            proNoReply = false
            checkCamStop()
            val c = DEVANAGARI.replace(liveUser.toString(), "").trim()
            setStatus(if (c.isNotEmpty()) "آپ: $c" else "آپ کی بات سنی جا رہی ہے...")
        }
        override fun onModelText(t: String) {
            if (!liveActive) return
            liveModel.append(t)
            val c = DEVANAGARI.replace(liveModel.toString(), "").trim()
            if (c.isNotEmpty()) setStatus("ٹونی: $c")
        }
        override fun onSpeaking(s: Boolean) {
            if (!liveActive) return
            liveSpeaking = s
            if (s) { speakSince = System.currentTimeMillis(); bargeTail = "" }
            mainHandler.removeCallbacks(liveSleep)
            if (!s) mainHandler.postDelayed(liveSleep, SLEEP_MS)
        }
        override fun onTurnComplete() {
            liveTurnFresh = true
            if (liveActive && !liveSpeaking) {
                mainHandler.removeCallbacks(liveSleep)
                mainHandler.postDelayed(liveSleep, SLEEP_MS)
            }
        }
        override fun onToolCall(id: String, name: String, args: JSONObject) {
            if (!liveActive) return
            val res = try { runTool(name, args) } catch (e: Throwable) { "خرابی: " + (e.message ?: "") }
            if (visionOn && name in SCREEN_AFTER) {
                mainHandler.postDelayed({
                    if (liveActive) live?.sendToolResult(id, name,
                        res + "\n--- SCREEN NOW ---\n" + (TonyAccessService.instance?.snapshotText() ?: ""))
                }, 800)
            } else {
                live?.sendToolResult(id, name, res)
            }
        }
        override fun onClosed(established: Boolean, message: String) {
            if (!liveActive) return
            stopLive()
            if (established) {
                isAwake = false
                processing = false
                holdStatus = message.isNotBlank()
                setStatus(if (message.isBlank()) stateText() else "لائیو سیشن بند ہوا — $message")
                restartListening(800)
            } else {
                liveProactive = false
                isAwake = false
                processing = false
                holdStatus = message.isNotBlank()
                setStatus(if (message.isBlank()) stateText() else "لائیو کنکشن رکا — $message")
                restartListening(1200)
            }
        }
    }

    // ---------- باری کا کنٹرول ----------
    private fun beginTurn(): Int {
        cancelSleepTimer()
        processing = true
        holdStatus = false
        turnId++
        firstChunk = true
        pending = 0
        replyFinished = false
        curReply = null
        stopRecognizer()
        return turnId
    }

    // ---- offline vision glue (added) ----
    private fun scanEnv(): String {
        if (System.currentTimeMillis() - TonyVisionLocal.lastAt > 8000) {
            try { cameraTool("on") } catch (e: Exception) { }
            var w = 0
            while (w < 30 && System.currentTimeMillis() - TonyVisionLocal.lastAt > 8000) {
                try { Thread.sleep(200) } catch (e: Exception) { }
                w++
            }
        }
        return TonyVisionLocal.describe()
    }

    // ---- exact voice shutdown (added) ----
    private var shutdownPending = false
    private var shutdownDone = false

    private fun shutdownNow() {
        if (shutdownPending) return
        shutdownPending = true
        TonyPower.setOn(this, false)
        try { if (liveActive) stopLive() } catch (e: Exception) { }
        speakSimple(TonyPower.MSG)
        mainHandler.postDelayed({ finishShutdown() }, 10000)
    }

    private fun finishShutdown() {
        if (shutdownDone) return
        shutdownDone = true
        TonyPower.setOn(this, false)
        try { stopRecognizer() } catch (e: Exception) { }
        try { recognizer?.destroy() } catch (e: Exception) { }
        recognizer = null
        try { if (liveActive) stopLive() } catch (e: Exception) { }
        try { TonyCall.stop(this) } catch (e: Exception) { }
        try { TonyOffline.shutdown() } catch (e: Exception) { }
        try { setStatus("ٹونی بند ہے") } catch (e: Exception) { }
        try { stopForeground(true) } catch (e: Exception) { }
        stopSelf()
    }

    // ---- voice style commands (added) ----
    private var styleAt = 0L

    private fun voiceStyleCmd(texts: List<String>): Boolean {
        val st = TonyVoiceStyle.detect(texts) ?: return false
        if (!isAwake && texts.none { findWake(it) != null }) return false
        isAwake = true
        TonySweet.set(this, false); TonyVoiceStyle.set(this, st)
        speakSimple(TonyVoiceStyle.confirm(st))
        return true
    }

    private fun liveStyleCmd(text: String): Boolean {
        val st = TonyVoiceStyle.detect(listOf(text)) ?: return false
        if (System.currentTimeMillis() - styleAt < 8000) return true
        styleAt = System.currentTimeMillis()
        TonySweet.set(this, false); TonyVoiceStyle.set(this, st)
        mainHandler.post { try { stopLive() } catch (_: Exception) {}; mainHandler.postDelayed({ startLive("") }, 80) }
        return true
    }

    // ---- features / changelog narrator (added) ----
    private var featAt = 0L

    // ---- salam greeting without the wake word (added) ----
    private var lastSalamAt = 0L
    private val SALAM_RX = Regex("(assalam|asalam|assalaam|salam|salaam|السلام|سلام|अस्सलाम|सलाम|अस्सलामु)")
    private fun salamCmd(texts: List<String>): Boolean {
        val t = texts.firstOrNull { SALAM_RX.containsMatchIn(it.lowercase()) } ?: return false
        if (t.trim().split(Regex("\\s+")).size > 6) return false
        if (texts.any { findWake(it) != null }) return false
        val now = System.currentTimeMillis()
        if (now - lastSalamAt < 15000L) return true
        lastSalamAt = now
        isAwake = true
        speakSimple(listOf("وعلیکم السلام! کیسے ہیں آپ؟", "وعلیکم السلام جی! فرمائیے", "وعلیکم السلام! سب خیریت؟").random())
        return true
    }

    private fun featuresCmd(texts: List<String>): Boolean {
        val m = TonyFeatures.detect(texts) ?: return false
        if (!isAwake && texts.none { findWake(it) != null }) return false
        isAwake = true
        Thread { val r = TonyFeatures.reply(this, m); mainHandler.post { speakSimple(r) } }.start()
        return true
    }

    private fun liveFeaturesCmd(text: String): Boolean {
        val m = TonyFeatures.detect(listOf(text)) ?: return false
        if (System.currentTimeMillis() - featAt < 8000) return true
        featAt = System.currentTimeMillis()
        Thread { val r = TonyFeatures.reply(this, m); mainHandler.post { liveSleep.run(); speakSimple(r) } }.start()
        return true
    }

    // ---- SIM package: how much data is left (added) ----
    private var simAt = 0L

    // ---- open/close any settings page by voice (added) ----
    private fun setCmd(texts: List<String>): Boolean {
        val m = TonySettingsOpen.detect(texts) ?: return false
        if (!isAwake && texts.none { findWake(it) != null }) return false
        isAwake = true
        val r = TonySettingsOpen.run(this, m)
        speakSimple(r)
        return true
    }

    private fun lockCmd(texts: List<String>): Boolean {
        val busy = TonyMasterUnlock.busy()
        if (!busy && (texts.none { TonyMasterUnlock.isTrigger(it) } || (!isAwake && texts.none { findWake(it) != null }))) return false
        val r = TonyMasterUnlock.handle(this, texts) ?: return busy
        isAwake = true
        speakSimple(r)
        return true
    }

    private fun simCmd(texts: List<String>): Boolean {
        if (!TonySimMonitor.detect(texts)) return false
        if (!isAwake && texts.none { findWake(it) != null }) return false
        isAwake = true
        Thread { val r = TonySimMonitor.answer(this); mainHandler.post { speakSimple(r) } }.start()
        return true
    }

    // ---- accessibility on/off by voice (added) ----
    private fun accCmd(texts: List<String>): Boolean {
        val on = TonyAccessCtl.detect(texts) ?: return false
        if (!isAwake && texts.none { findWake(it) != null }) return false
        if (on) {
            if (TonyAccessCtl.canWrite(this)) { Thread { TonyAccessCtl.set(this, true) }.start(); return false }
            isAwake = true
            speakSimple(TonyAccessCtl.GRANT_MSG)
            return true
        }
        isAwake = true
        Thread { val r = TonyAccessCtl.set(this, false); mainHandler.post { speakSimple(r) } }.start()
        return true
    }

    private fun liveSimCmd(text: String): Boolean {
        if (!TonySimMonitor.detect(listOf(text))) return false
        if (System.currentTimeMillis() - simAt < 8000) return true
        simAt = System.currentTimeMillis()
        Thread { val r = TonySimMonitor.answer(this); mainHandler.post { liveSleep.run(); speakSimple(r) } }.start()
        return true
    }

    // ---- Live Connect button / typed chat from the drawer (added) ----
    private fun liveFromUi(intent: Intent) {
        val disconnect = intent.action == "com.tony.promax.LIVE_DISCONNECT"
        val txt = (intent.getStringExtra("text") ?: "").trim()
        mainHandler.postDelayed({
            try {
                if (disconnect) {
                    if (liveActive) stopLive()
                    setStatus("لائیو بند کر دیا")
                } else if (inCall || !canLive()) {
                    setStatus("لائیو شروع نہیں ہو سکا؛ API key اور اجازتیں چیک کریں")
                } else {
                    if (liveActive) { if (txt.isNotEmpty()) live?.sendText(txt) } else startLive(txt)
                }
            } catch (e: Exception) { }
        }, 1200L)
    }

    /** wake word heard while talking: stop and listen */
    private fun interruptSpeech() {
        if (destroyed || inCall || liveActive || !processing) return
        turnId++
        doneTurn = turnId
        try { TonyEleven.stopAll(tts) } catch (e: Exception) { }
        pending = 0; replyFinished = true; processing = false; isAwake = true
        TonyOffline.afterBarge()
        armSleepTimer()
        setStatus(stateText())
        restartListening(200)
    }

    private var battRx: android.content.BroadcastReceiver? = null
    private fun watchBattery() {
        if (battRx != null) return
        val rx = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                val pct = i.getIntExtra("level", -1) * 100 / maxOf(1, i.getIntExtra("scale", 100))
                val p = getSharedPreferences("TonyPrefs", Context.MODE_PRIVATE)
                if (i.getIntExtra("plugged", 0) != 0 || pct > 15) { p.edit().putBoolean("batt_warned", false).apply(); return }
                if (pct < 0 || pct >= 15 || p.getBoolean("batt_warned", false) || inCall) return
                val msg = "سر جی، بیٹری 15 فیصد سے کم ہو گئی ہے، آپ موبائل میں اگر کوئی ضروری کام کر رہے ہیں تو جلدی پورا کر لیں، اگر ضروری کام نہیں ہے تو کام بند کر دیں۔"
                val l = live
                if (liveActive && l != null) l.sendText("Say exactly these Urdu words and nothing else: $msg")
                else if (!processing) { TonyOffline.mute(12000L); speakSimple(msg) }
                else return    // busy: the next battery update retries
                p.edit().putBoolean("batt_warned", true).apply()
            }
        }
        try { registerReceiver(rx, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED)); battRx = rx } catch (e: Exception) { }
    }

    private fun speakSimple(text: String) {
        beginTurn()
        setStatus("ٹونی: $text")
        speakChunk(text)
        replyFinished = true
        if (pending == 0) allSpoken()
    }

    private fun failTurn(msg: String) {
        holdStatus = true
        setStatus(msg)
        speakChunk("جیمنی سے رابطہ نہیں ہو سکا، اسکرین پر خرابی دیکھیں")
        replyFinished = true
        if (pending == 0) allSpoken()
    }

    private fun allSpoken() {
        if (shutdownPending) { mainHandler.postDelayed({ finishShutdown() }, 300); return }
        if (doneTurn == turnId) return
        doneTurn = turnId
        TonyOffline.stopWatch()
        TonyOffline.onSpoken()
        val t = turnId
        mainHandler.postDelayed({
            if (t != turnId || destroyed) return@postDelayed
            processing = false
            if (isAwake) armSleepTimer()
            if (!holdStatus) setStatus(stateText())
            restartListening(0)
        }, 500)
    }

    private fun remindLive(task: String): Boolean {
        if (!online || inCall) return false
        val offer = " Then ask: سر، میں خود کر دوں؟ Only if the user agrees (for example: جی ہاں تم خود کر دو), do this task with your tools: $task"
        val phone = TonyReminder.isPhoneTask(task)
        if (liveActive) {
            live?.sendText("A reminder is due now. Say exactly: سر، آپ نے $task کرنا تھا ابھی۔" + if (phone) offer else "")
            return true
        }
        TonyReminder.speak(this, task, online = true) {
            if (phone && canLive()) startLive("The reminder was already spoken aloud." + offer)
        }
        return true
    }

    private fun ask(q: String) {
        TonyOffline.parseReminder(q)?.let { (task, min) -> speakSimple(TonyReminder.set(this, task, min)); return }
        if (TonyOffline.offline && TonyOffline.handleText(q, true)) return
        val turn = beginTurn()
        setStatus("ٹونی سوچ رہا ہے...")
        if (!online) { offlineAnswer(q); return }
        val key = getSharedPreferences("TonyPrefs", Context.MODE_PRIVATE)
            .getString("api_key", "")?.trim().orEmpty()
        if (key.isEmpty()) {
            failTurn("جیمنی API کلید محفوظ نہیں ہے۔ ایپ میں کلید درج کر کے محفوظ کریں")
            return
        }
        curReply = Reply(q)
        val snap = history.takeLast(2).toList()
        netExecutor.execute { runGemini(key, q, snap, turn) }
    }

    // ---------- جواب: پہلا جملہ مکمل ہوتے ہی بولنا ----------
    private inner class Reply(val userText: String) {
        private val buf = StringBuilder()
        private val full = StringBuilder()
        private var headerDone = false
        private var finished = false
        private var spoke = false
        private var forced: String? = null
        private var action = "NONE"
        private var target = ""

        fun onText(t: String) {
            if (finished) return
            buf.append(t)
            if (!headerDone && !parseHeader()) return
            flush(false)
        }

        private fun parseHeader(): Boolean {
            val s = buf.toString().trimStart()
            if (s.isEmpty()) return false
            if (s[0] == '[') {
                val e = s.indexOf(']')
                if (e < 0) return false
                val parts = s.substring(1, e).split(":", limit = 2)
                var a = parts[0].trim().uppercase(Locale.ROOT)
                if (a !in ALLOWED_ACTIONS) a = "NONE"
                action = a
                target = if (parts.size > 1) DEVANAGARI.replace(parts[1], "").trim() else ""
                buf.setLength(0)
                buf.append(s.substring(e + 1))
            } else {
                buf.setLength(0)
                buf.append(s)
            }
            headerDone = true
            forced = performAction(action, target)
            return true
        }

        private fun sentenceEnd(): Int {
            for (i in 0 until buf.length) {
                val c = buf[i]
                if (c == '۔' || c == '؟' || c == '?' || c == '!' || c == '\n') return i
                if (c == '.') {
                    if (i > 0 && buf[i - 1].isDigit()) {
                        if (i + 1 >= buf.length) return -1
                        if (buf[i + 1].isDigit()) continue
                    }
                    return i
                }
            }
            return -1
        }

        private fun emit(piece: String) {
            val clean = DEVANAGARI.replace(piece, "").trim()
            if (clean.none { it.isLetterOrDigit() }) return
            full.append(clean).append(' ')
            setStatus("ٹونی: " + full.toString().trim())
            if (speakChunk(clean)) spoke = true
        }

        private fun flush(last: Boolean) {
            while (forced == null) {
                val i = sentenceEnd()
                if (i < 0) break
                val piece = buf.substring(0, i + 1)
                buf.delete(0, i + 1)
                emit(piece)
            }
            if (last && forced == null && buf.isNotEmpty()) {
                emit(buf.toString())
                buf.setLength(0)
            }
        }

        fun finish() {
            if (finished) return
            finished = true
            if (!headerDone) {
                headerDone = true
                if (buf.toString().trimStart().startsWith("[")) buf.setLength(0)
            }
            val f = forced
            if (f != null) {
                full.setLength(0)
                full.append(f)
                setStatus("ٹونی: $f")
                if (speakChunk(f)) spoke = true
            } else {
                flush(true)
            }
            if (!spoke && f == null) {
                full.append("جی ٹھیک ہے")
                setStatus("ٹونی: جی ٹھیک ہے")
                if (speakChunk("جی ٹھیک ہے")) spoke = true
            }
            val said = full.toString().trim()
            if (said.isNotEmpty()) {
                val tag = "[" + action + (if (target.isNotEmpty()) ":" + target else "") + "]"
                history.add(Pair(userText, tag + "\n" + said))
                while (history.size > 6) history.removeAt(0)
            }
            replyFinished = true
            if (pending == 0) allSpoken()
        }
    }

    // ---------- Gemini (SSE سٹریمنگ) ----------
    private fun runGemini(key: String, userText: String, hist: List<Pair<String, String>>, turn: Int) {
        val errors = ArrayList<String>()
        val streamed = BooleanArray(1)
        val order = LinkedHashSet<String>()
        goodModel?.let { order.add(it) }
        order.addAll(GEMINI_MODELS)
        var netFails = 0
        outer@ for (m in order) {
            if (System.currentTimeMillis() < (coolUntil[m] ?: 0L)) {
                errors.add("${m} — " + (lastErr[m] ?: "وقفہ"))
                continue
            }
            var useHeader = true
            var withThinking = true
            var attempts = 0
            while (attempts < 4) {
                attempts++
                val err = streamOnce(m, key, useHeader, withThinking, userText, hist, turn, streamed)
                if (err == null) {
                    goodModel = m
                    mainHandler.post { if (turn == turnId) curReply?.finish() }
                    return
                }
                if (streamed[0]) {
                    mainHandler.post { if (turn == turnId) curReply?.finish() }
                    return
                }
                val low = err.text.lowercase(Locale.ROOT)
                if (err.code == 400 && withThinking && low.contains("think")) {
                    withThinking = false
                    continue
                }
                if ((err.code == 401 || err.code == 403) && useHeader) {
                    useHeader = false
                    continue
                }
                val label = if (err.code > 0) "HTTP ${err.code}: " else ""
                val cool = when (err.code) {
                    404 -> 3600000L
                    429 -> 60000L
                    500, 503 -> 20000L
                    else -> 0L
                }
                if (cool > 0) coolUntil[m] = System.currentTimeMillis() + cool
                lastErr[m] = label + err.text
                errors.add("${m} — ${label}${err.text}")
                if (err.code == 0) netFails++
                if (netFails >= 2) break@outer
                break
            }
        }
        val msg = when {
            errors.isEmpty() -> "نامعلوم خرابی"
            errors.size == 1 -> errors[0]
            else -> errors.first() + "\n" + errors.last()
        }
        mainHandler.post {
            if (turn == turnId) {
                if (netFails > 0 && netFails == errors.size) offlineAnswer(userText)
                else failTurn("جیمنی خرابی:\n" + msg)
            }
        }
    }

    private fun streamOnce(
        model: String, key: String, useHeader: Boolean, withThinking: Boolean,
        userText: String, hist: List<Pair<String, String>>, turn: Int, streamed: BooleanArray
    ): StreamError? {
        var conn: HttpURLConnection? = null
        try {
            var url = "https://generativelanguage.googleapis.com/v1beta/models/${model}:streamGenerateContent?alt=sse"
            if (!useHeader) url += "&key=" + URLEncoder.encode(key, "UTF-8")
            conn = URL(url).openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.connectTimeout = 10000
            conn.readTimeout = 20000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            if (useHeader) conn.setRequestProperty("x-goog-api-key", key)
            val body = buildBody(userText, hist, model, withThinking)
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code !in 200..299) {
                val resp = conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                var msg = try {
                    JSONObject(resp).optJSONObject("error")?.optString("message", "") ?: ""
                } catch (e: Exception) { "" }
                if (msg.isBlank()) msg = resp
                return StreamError(code, msg.take(200))
            }
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val payload = line.substring(5).trim()
                    if (payload.isEmpty() || payload == "[DONE]") continue
                    val j = try { JSONObject(payload) } catch (e: Exception) { continue }
                    val er = j.optJSONObject("error")
                    if (er != null) {
                        return StreamError(er.optInt("code", 500), er.optString("message", "").take(200))
                    }
                    val text = extractText(j)
                    if (text.isNotEmpty()) {
                        streamed[0] = true
                        mainHandler.post { if (turn == turnId) curReply?.onText(text) }
                    }
                }
            }
            return if (streamed[0]) null else StreamError(200, "جواب خالی ملا")
        } catch (e: Exception) {
            return StreamError(0, "نیٹ ورک خرابی: ${e.javaClass.simpleName} ${e.message ?: ""}".take(200))
        } finally {
            conn?.disconnect()
        }
    }

    private fun extractText(j: JSONObject): String {
        val parts = j.optJSONArray("candidates")?.optJSONObject(0)
            ?.optJSONObject("content")?.optJSONArray("parts") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            val p = parts.optJSONObject(i) ?: continue
            if (p.optBoolean("thought", false)) continue
            sb.append(p.optString("text", ""))
        }
        return sb.toString()
    }

    private fun msg(role: String, text: String): JSONObject {
        return JSONObject().put("role", role)
            .put("parts", JSONArray().put(JSONObject().put("text", text)))
    }

    private fun buildBody(
        userText: String, hist: List<Pair<String, String>>, model: String, withThinking: Boolean
    ): String {
        val root = JSONObject()
        root.put("systemInstruction",
            JSONObject().put("parts", JSONArray().put(JSONObject().put("text", SYSTEM_PROMPT))))
        val contents = JSONArray()
        for ((u, r) in hist) {
            contents.put(msg("user", u))
            contents.put(msg("model", r))
        }
        val finalUserText = if (TonyScreenService.isWatching) {
            val scr = TonyScreenService.readScreenText()
            if (scr.isNotEmpty()) "$userText\n[SCREEN_DATA: $scr]" else userText
        } else userText
        contents.put(msg("user", finalUserText))
        root.put("contents", contents)
        val gc = JSONObject().put("maxOutputTokens", 250).put("temperature", 0.3)
        if (withThinking) {
            if (model.startsWith("gemini-2.5")) {
                gc.put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
            } else if (model.startsWith("gemini-3")) {
                gc.put("thinkingConfig", JSONObject().put("thinkingLevel", "MINIMAL"))
            }
        }
        root.put("generationConfig", gc)
        return root.toString()
    }

    // ---------- ایکشنز (null کا مطلب کامیاب) ----------
    private fun startNav(dest: String): String? {
        val d = dest.trim()
        if (d.isEmpty()) return "کہاں جانا ہے؟ جگہ کا نام بتائیں"
        val enc = Uri.encode(d)
        return try {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=$enc&mode=d"))
                .setPackage("com.google.android.apps.maps")
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(i)
            null
        } catch (e: Exception) {
            try {
                val w = Intent(Intent.ACTION_VIEW, Uri.parse(
                    "https://www.google.com/maps/dir/?api=1&destination=$enc&travelmode=driving&dir_action=navigate"))
                w.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(w)
                null
            } catch (e2: Exception) {
                "نیویگیشن شروع نہیں ہو سکی"
            }
        }
    }

    private fun performAction(action: String, target: String): String? {
        TonyAuto.beforeTool(this, action)
        if (action == "WA_MSG") TonyMessaging.armWaSend()
        if (action == "NAVIGATE" || action == "MAPS") return startNav(target)
        return when (action) {
        "MAPS", "NAVIGATE" -> toolbox.openMaps(target)
            "TORCH_ON" -> if (setTorch(true)) null else "ٹارچ آن نہیں ہو سکی"
            "TORCH_OFF" -> if (setTorch(false)) null else "ٹارچ بند نہیں ہو سکی"
            "OPEN_WHATSAPP" -> openApp(listOf("com.whatsapp", "com.whatsapp.w4b"), "whatsapp", "https://wa.me/", "واٹس ایپ نہیں کھل سکا")
            "OPEN_YOUTUBE" -> openApp(listOf("com.google.android.youtube"), "youtube", "https://www.youtube.com", "یوٹیوب نہیں کھل سکا")
            "OPEN_TIKTOK" -> openApp(listOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill"), "tiktok", "https://www.tiktok.com", "ٹک ٹاک نہیں کھل سکا")
            "OPEN_FACEBOOK" -> openApp(listOf("com.facebook.katana"), "facebook", "https://www.facebook.com", "فیس بک نہیں کھل سکا")
            "OPEN_CAMERA" -> launch(Intent(MediaStore.ACTION_IMAGE_CAPTURE), "کیمرہ نہیں کھل سکا")
            "OPEN_SETTINGS" -> launch(Intent(Settings.ACTION_SETTINGS), "سیٹنگز نہیں کھل سکیں")
            "OPEN_WIFI" -> launch(Intent(Settings.ACTION_WIFI_SETTINGS), "وائی فائی سیٹنگز نہیں کھل سکیں")
            "OPEN_BLUETOOTH" -> launch(Intent(Settings.ACTION_BLUETOOTH_SETTINGS), "بلوٹوتھ سیٹنگز نہیں کھل سکیں")
            "OPEN_APP" -> openByName(target)
            "DATE" -> toolbox.dateText()
            "NOTE_ADD" -> if (toolbox.addNote(target)) null else "نوٹ محفوظ نہیں ہو سکا"
            "NOTE_READ" -> toolbox.readToday()
            "SEND_SMS" -> return TonyMessaging.smsAction(this, target)
            "WA_MSG" -> {
                val parts = target.split("|", limit = 2)
                toolbox.whatsApp(parts[0].trim(), if (parts.size > 1) parts[1].trim() else "")
            }
            "YT_SEARCH" -> toolbox.youtubeSearch(target)
            "WIFI_ON" -> toolbox.setWifi(true)
            "WIFI_OFF" -> toolbox.setWifi(false)
            "BT_ON" -> toolbox.setBluetooth(true)
            "BT_OFF" -> toolbox.setBluetooth(false)
            "TIME" -> toolbox.timeText()
        "SCREEN_ON" -> {
            if (TonyScreenService.instance == null) {
                launch(android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS), "سیٹنگز نہیں کھل سکیں")
                "ڈاکٹر صاحب، براہ کرم Accessibility سیٹنگز میں Tony Pro Max کو آن کر دیں"
            } else {
                TonyScreenService.isWatching = true
                val scr = TonyScreenService.readScreenText()
                if (scr.isNotEmpty()) "LIVE SCREEN CONTENT (Read this out to the user right now): " + scr.take(1200) else "اسکرین آن ہے لیکن ابھی اسکرین پر کوئی تحریر نظر نہیں آ رہی"
            }
        }
        "SCREEN_OFF" -> {
            TonyScreenService.isWatching = false
            "اسکرین دیکھنا بند کر دیا ہے تاکہ بیٹری محفوظ رہے"
        }
            "CALL" -> makeCall(target)
            else -> null
        }
    }

    private fun launch(intent: Intent, failReply: String): String? {
        return try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            if (Build.VERSION.SDK_INT >= 29 && !Settings.canDrawOverlays(this))
                "کوشش کی ہے۔ اگر ایپ نہ کھلے تو ٹونی کو دوسری ایپس کے اوپر دکھانے کی اجازت دیں"
            else null
        } catch (e: Exception) {
            failReply
        }
    }

    // ---------- انسٹال شدہ ایپس میں نام سے تلاش ----------
    private fun key(s: String): String = s.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    private fun lev(a: String, b: String): Int {
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..b.length) {
                val tmp = dp[j]
                dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + (if (a[i - 1] == b[j - 1]) 0 else 1))
                prev = tmp
            }
        }
        return dp[b.length]
    }

    private fun installedApps(): List<Triple<String, String, String>> {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val list = packageManager.queryIntentActivities(i, 0)
        return list.map {
            val label = it.loadLabel(packageManager).toString()
            Triple(key(label), label, it.activityInfo.packageName)
        }
    }

    // واپسی: (ایپ کا نام، پیکج)
    private fun findApp(name: String): Pair<String, String>? {
        var q = key(name)
        if (q.isEmpty()) return null
        q = ALIASES[q] ?: q
        val apps = installedApps()
        apps.firstOrNull { it.first == q }?.let { return Pair(it.second, it.third) }
        apps.firstOrNull { it.first.startsWith(q) }?.let { return Pair(it.second, it.third) }
        apps.firstOrNull { it.first.contains(q) }?.let { return Pair(it.second, it.third) }
        apps.firstOrNull { it.first.length >= 3 && q.contains(it.first) }?.let { return Pair(it.second, it.third) }
        apps.firstOrNull { it.third.lowercase(Locale.ROOT).contains(q) }?.let { return Pair(it.second, it.third) }
        val limit = maxOf(1, q.length / 4)
        var best: Triple<String, String, String>? = null
        var bestD = Int.MAX_VALUE
        for (a in apps) {
            val d = lev(a.first, q)
            if (d <= limit && d < bestD) {
                best = a
                bestD = d
            }
        }
        return best?.let { Pair(it.second, it.third) }
    }

    private fun openByName(name: String): String? {
        if (name.isBlank()) return "کون سی ایپ کھولنی ہے؟ نام بتائیں"
        val found = findApp(name) ?: return "${name} نام کی ایپ فون میں نہیں ملی"
        val i = packageManager.getLaunchIntentForPackage(found.second)
            ?: return "${found.first} کھل نہیں سکی"
        return launch(i, "${found.first} کھل نہیں سکی")
    }

    private fun openApp(pkgs: List<String>, name: String, fallbackUrl: String, failReply: String): String? {
        for (p in pkgs) {
            val i = packageManager.getLaunchIntentForPackage(p)
            if (i != null) return launch(i, failReply)
        }
        val found = findApp(name)
        if (found != null) {
            val i = packageManager.getLaunchIntentForPackage(found.second)
            if (i != null) return launch(i, failReply)
        }
        return launch(Intent(Intent.ACTION_VIEW, Uri.parse(fallbackUrl)), failReply)
    }

    private fun setTorch(on: Boolean): Boolean {
        return try {
            val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = cm.cameraIdList.firstOrNull {
                cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return false
            TonyOffline.cancelTorchTimer()
            cm.setTorchMode(id, on)
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun timeReply(): String {
        val c = Calendar.getInstance()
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
        return "اس وقت ${part} کے ${h12} بج کر ${m} منٹ ہوئے ہیں"
    }

    private fun findNumber(name: String): String? {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        val cursor = contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ?",
            arrayOf("%" + name + "%"),
            null
        )
        cursor?.use { if (it.moveToFirst()) return it.getString(0) }
        return null
    }

    private val CALL_MSG = Regex("^(.+?)\\s*(?:کو|को|\\bko\\b)\\s*(?:کال|فون|कॉल|काल|फोन|call)\\s*(?:کرو|کر دو|کریں|لگاؤ|ملاؤ|करो|कर दो|करें|लगाओ|मिलाओ|karo|kar do)?\\s*(?:اور|और|aur|and)\\s*(?:ان سے |اسے |उसे |unhe |use )?(?:کہہ دو|کہہ دینا|کہ دو|کہو|بول دو|بتا دو|بتا دینا|कह दो|कह देना|कहो|बोल दो|बता दो|बता देना|keh do|keh dena|bol do|bata do)\\s*(?:کہ |कि |ke |ki )?(.+)$")
    private var retry: Triple<String, String, Long>? = null

    private fun callWithMessage(name: String, message: String): String {
        if (TonyAccessService.instance == null) return "سر، پیغام سنانے کے لیے ایکسیسبیلٹی آن کریں، تاکہ معلوم ہو کہ کال اٹھا لی گئی ہے۔"
        TonyCall.setMessage(message) { text, askRetry ->
            mainHandler.postDelayed({
                if (askRetry) retry = Triple(name, message, System.currentTimeMillis() + 60000L)
                isAwake = true
                speakSimple(text)
            }, 1500L)
        }
        val err = makeCall(name)
        if (err != null) { TonyCall.clearMessage(); return err }
        return "جی سر، کال ملا رہا ہوں۔"
    }

    private fun callCmd(texts: List<String>): Boolean {
        retry?.let { (name, message, until) ->
            if (System.currentTimeMillis() < until) {
                if (texts.any { t -> listOf("دوبارہ", "दोबारा", "dobara").any { it in t } }) { retry = null; speakSimple(callWithMessage(name, message)); return true }
                if (texts.any { t -> listOf("پیغام بھیج", "میسج بھیج", "मैसेज भेज", "पैगाम भेज", "message bhej").any { it in t } }) {
                    retry = null; speakSimple(TonyMessaging.sendSms(this, name, message).substringAfter(": ")); return true
                }
            } else retry = null
        }
        for (t in texts) {
            val wake = findWake(t)
            if (!isAwake && wake == null) continue
            val line = (if (wake != null) t.removeRange(wake.range) else t).trim()
            val m = CALL_MSG.find(line) ?: continue
            isAwake = true
            speakSimple(callWithMessage(m.groupValues[1].trim(), m.groupValues[2].trim()))
            return true
        }
        return false
    }

    private fun makeCall(target: String): String? {
        if (target.isBlank()) return "کس کو کال کرنی ہے؟ نام بتائیں"
        val isNumber = target.matches(Regex("[+0-9 ()-]{5,}"))
        if (!isNumber && checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return "رابطوں کی اجازت نہیں ہے، ایپ کو اجازت دیں"
        }
        val number = if (isNumber) target.filter { it.isDigit() || it == '+' } else findNumber(target)
        if (number.isNullOrEmpty()) return "یہ نام رابطوں میں نہیں ملا"
        val canCall = checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        val act = if (canCall) Intent.ACTION_CALL else Intent.ACTION_DIAL
                try { TonyCall.enableLoudSpeaker(this) } catch (_: Exception) {}
        TonyCall.expectSpeaker()
        return launch(Intent(act, Uri.parse("tel:" + Uri.encode(number))), "کال نہیں ہو سکی")
    }
}
