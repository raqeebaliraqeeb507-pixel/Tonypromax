package com.tony.promax

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Handler
import android.util.Base64
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class LiveClient(
    private val key: String,
    private val systemText: String,
    private val tools: JSONArray,
    private val ui: Handler,
    private val cb: Listener
) {
    interface Listener {
        fun onReady()
        fun onUserText(t: String)
        fun onModelText(t: String)
        fun onSpeaking(s: Boolean)
        fun onTurnComplete()
        fun onToolCall(id: String, name: String, args: JSONObject)
        fun onClosed(established: Boolean, message: String)
    }

    companion object {
        // true کریں تو بولتے ہوئے ٹوک سکتے ہیں (مگر ایکو کا خطرہ بڑھتا ہے)
        const val BARGE_IN = false
        // VAD کی ترتیبات: بولنا جلدی پکڑنا اور ختم جلدی سمجھنا
        const val VAD_START = "START_SENSITIVITY_HIGH"
        const val VAD_END = "END_SENSITIVITY_HIGH"
        const val PREFIX_MS = 20
        const val SILENCE_MS = 350
        private const val HOST = "generativelanguage.googleapis.com"
        private val STATIC_MODELS = listOf(
            "gemini-4-live-hydrogen",
            "gemini-4-live",
            "gemini-3.8-live",
            "gemini-3.8-flash-live"
        )
        @Volatile private var goodModel: String? = null
        @Volatile private var goodHeader = true
    }

    @Volatile private var ws: WebSocket? = null
    @Volatile private var curL: Lst? = null
    @Volatile private var alive = true
    @Volatile private var ready = false
    @Volatile private var playing = false
    @Volatile private var flushReq = false
    @Volatile private var muteUntil = 0L
    @Volatile private var models: List<String> = emptyList()
    private var idx = 0
    private var initialText = ""
    private val errors = ArrayList<String>()
    private val q = LinkedBlockingQueue<ByteArray>()
    private val END = ByteArray(0)
    private var written = 0L
    private val cancelled = java.util.Collections.synchronizedSet(HashSet<String>())
    private var aec: AcousticEchoCanceler? = null
    private var ns: NoiseSuppressor? = null
    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    fun start(text: String) {
        initialText = text
        thread(name = "live-start") {
            try {
                models = pickModels()
                val gm = goodModel
                val i = if (gm != null) models.indexOf(gm) else -1
                idx = if (i >= 0) i * 2 + (if (goodHeader) 0 else 1) else 0
                connect()
            } catch (e: Exception) {
                ui.post { cb.onClosed(false, "نیٹ ورک خرابی: " + e.javaClass.simpleName + " " + (e.message ?: "")) }
            }
        }
    }

    private fun pickModels(): List<String> {
        val out = LinkedHashSet<String>()
        goodModel?.let { out.add(it) }
        for (hdr in listOf(true, false)) {
            var c: HttpURLConnection? = null
            try {
                var u = "https://$HOST/v1beta/models?pageSize=200"
                if (!hdr) u += "&key=" + URLEncoder.encode(key, "UTF-8")
                c = URL(u).openConnection() as HttpURLConnection
                c.connectTimeout = 8000
                c.readTimeout = 8000
                if (hdr) c.setRequestProperty("x-goog-api-key", key)
                if (c.responseCode != 200) continue
                val arr = JSONObject(c.inputStream.bufferedReader().use { it.readText() }).optJSONArray("models")
                val found = ArrayList<String>()
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val m = arr.getJSONObject(i)
                        val ms = m.optJSONArray("supportedGenerationMethods") ?: continue
                        var ok = false
                        for (k in 0 until ms.length()) if (ms.getString(k) == "bidiGenerateContent") ok = true
                        if (ok) found.add(m.optString("name").removePrefix("models/"))
                    }
                }
                found.removeAll { it.contains("translate") }
                found.sortBy { n ->
                    val rank = when {
                        n.contains("hydrogen") -> 0
                        n.startsWith("gemini-4-live") || n.startsWith("gemini-4") -> 1
                        n.startsWith("gemini-3.8") || n.contains("3.8") -> 2
                        n.contains("native-audio") -> 3
                        else -> 4
                    }
                    rank * 2 + (if (n.contains("flash")) 0 else 1)
                }
                out.addAll(found)
                break
            } catch (e: Exception) {
            } finally {
                c?.disconnect()
            }
        }
        out.addAll(STATIC_MODELS)
        return out.toList().take(4)
    }

    private fun connect() {
        if (!alive) return
        val model = models[idx / 2]
        val hdr = idx % 2 == 0
        var url = "wss://$HOST/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        if (!hdr) url += "?key=" + URLEncoder.encode(key, "UTF-8")
        val rb = Request.Builder().url(url)
        if (hdr) {
            rb.header("x-goog-api-key", key)
            if (key.startsWith("AQ.")) rb.header("Authorization", "Bearer $key")
        }
        ready = false
        val l = Lst(model, hdr)
        curL = l
        ws = http.newWebSocket(rb.build(), l)
    }

    private inner class Lst(val model: String, val hdr: Boolean) : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (this === curL) webSocket.send(setupJson(model))
        }
        override fun onMessage(webSocket: WebSocket, text: String) { handle(webSocket, this, text) }
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) { handle(webSocket, this, bytes.utf8()) }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            try { webSocket.close(1000, null) } catch (e: Exception) { }
            fail(this, 0, code, reason)
        }
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { fail(this, 0, code, reason) }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val hc = response?.code ?: 0
            val body = try { response?.body?.string() } catch (e: Exception) { null }
            var m = ""
            if (body != null) {
                m = try { JSONObject(body).optJSONObject("error")?.optString("message", "") ?: "" } catch (e: Exception) { "" }
                if (m.isBlank()) m = body.take(160)
            }
            if (m.isBlank()) m = t.javaClass.simpleName + " " + (t.message ?: "")
            fail(this, hc, 0, m)
        }
    }

    private fun fail(l: Lst, http: Int, wsCode: Int, msg0: String) {
        if (l !== curL || !alive) return
        curL = null
        val msg = msg0.ifBlank { "نامعلوم" }.take(200)
        if (ready) {
            ready = false
            val m = if (wsCode == 1000) "" else (if (wsCode > 0) "WS $wsCode: " else "") + msg
            ui.post { cb.onClosed(true, m) }
            stop()
            return
        }
        val label = if (http > 0) "HTTP $http: " else if (wsCode > 0) "WS $wsCode: " else ""
        errors.add(l.model + (if (l.hdr) " [header]" else " [?key]") + " — " + label + msg)
        val next = when {
            http == 0 && wsCode == 0 -> -1
            http == 400 || http == 401 || http == 403 || msg.contains("API key", true) -> idx + 1
            else -> (idx / 2 + 1) * 2
        }
        if (next < 0 || next >= models.size * 2) {
            val all = if (errors.size == 1) errors[0] else errors.first() + "\n" + errors.last()
            ui.post { cb.onClosed(false, all) }
            stop()
        } else {
            idx = next
            connect()
        }
    }

    private fun handle(w: WebSocket, l: Lst, text: String) {
        if (l !== curL || !alive) return
        val j = try { JSONObject(text) } catch (e: Exception) { return }
        if (j.has("setupComplete")) { onSetup(w, l); return }
        val calls = j.optJSONObject("toolCall")?.optJSONArray("functionCalls")
        if (calls != null) {
            for (i in 0 until calls.length()) {
                val c = calls.optJSONObject(i) ?: continue
                val id = c.optString("id")
                val name = c.optString("name")
                val args = c.optJSONObject("args") ?: JSONObject()
                ui.post { cb.onToolCall(id, name, args) }
            }
        }
        val canc = j.optJSONObject("toolCallCancellation")?.optJSONArray("ids")
        if (canc != null) for (i in 0 until canc.length()) cancelled.add(canc.optString(i))
        val sc = j.optJSONObject("serverContent") ?: return
        if (sc.optBoolean("interrupted") && BARGE_IN) {
            flushReq = true
            q.clear()
        }
        val parts = sc.optJSONObject("modelTurn")?.optJSONArray("parts")
        if (parts != null) {
            for (i in 0 until parts.length()) {
                val d = parts.optJSONObject(i)?.optJSONObject("inlineData")?.optString("data", "") ?: ""
                if (d.isNotEmpty()) q.offer(Base64.decode(d, Base64.DEFAULT))
            }
        }
        val ut = sc.optJSONObject("inputTranscription")?.optString("text", "") ?: ""
        if (ut.isNotBlank()) ui.post { cb.onUserText(ut) }
        val mt = sc.optJSONObject("outputTranscription")?.optString("text", "") ?: ""
        if (mt.isNotBlank()) ui.post { cb.onModelText(mt) }
        if (sc.optBoolean("turnComplete")) {
            q.offer(END)
            ui.post { cb.onTurnComplete() }
        }
    }

    private fun setupJson(model: String): String {
        val gen = JSONObject()
            .put("responseModalities", JSONArray().put("AUDIO"))
            .put("speechConfig", JSONObject().put("voiceConfig",
                JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", TonyVoiceStyle.liveVoice()))))
        val vad = JSONObject()
            .put("startOfSpeechSensitivity", VAD_START)
            .put("endOfSpeechSensitivity", VAD_END)
            .put("prefixPaddingMs", PREFIX_MS)
            .put("silenceDurationMs", SILENCE_MS)
        val setup = JSONObject()
            .put("model", "models/$model")
            .put("generationConfig", gen)
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemText))))
            .put("tools", tools)
            .put("realtimeInputConfig", JSONObject().put("automaticActivityDetection", vad))
            .put("inputAudioTranscription", JSONObject())
            .put("outputAudioTranscription", JSONObject())
        return JSONObject().put("setup", setup).toString()
    }

    private fun onSetup(w: WebSocket, l: Lst) {
        goodModel = l.model
        goodHeader = l.hdr
        try {
            startAudio()
        } catch (e: Exception) {
            curL = null
            ui.post { cb.onClosed(false, "آڈیو شروع نہیں ہوا: " + (e.message ?: e.javaClass.simpleName)) }
            stop()
            return
        }
        ready = true
        if (initialText.isNotBlank()) {
            w.send("{\"realtimeInput\":{\"text\":" + JSONObject.quote(initialText) + "}}")
        }
        ui.post { cb.onReady() }
    }

    private fun startAudio() {
        TonyVoiceprint.gateBegin()
        val minIn = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val r = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION, 16000,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minIn, 6400)
        )
        if (r.state != AudioRecord.STATE_INITIALIZED) {
            r.release()
            throw IllegalStateException("مائیک نہیں کھل سکا")
        }
        try { if (AcousticEchoCanceler.isAvailable()) { aec = AcousticEchoCanceler.create(r.audioSessionId); aec?.setEnabled(true) } } catch (e: Exception) { }
        try { if (NoiseSuppressor.isAvailable()) { ns = NoiseSuppressor.create(r.audioSessionId); ns?.setEnabled(true) } } catch (e: Exception) { }
        val minOut = AudioTrack.getMinBufferSize(24000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
            )
            .setAudioFormat(
                AudioFormat.Builder().setSampleRate(24000)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()
            )
            .setBufferSizeInBytes(maxOf(minOut, 48000))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        t.play()
        r.startRecording()
        thread(name = "live-mic") { micLoop(r) }
        thread(name = "live-play") { playLoop(t) }
    }

    private fun micLoop(r: AudioRecord) {
        val buf = ByteArray(1280)
        try {
            while (alive) {
                val n = r.read(buf, 0, buf.size)
                if (n <= 0) {
                    if (!alive) break
                    Thread.sleep(10)
                    continue
                }
                val w = ws
                if (!ready || w == null) continue
                if (!BARGE_IN && (playing || System.currentTimeMillis() < muteUntil)) continue
                val gp = buf
                val b64 = Base64.encodeToString(gp, 0, if (gp === buf) n else gp.size, Base64.NO_WRAP)
                w.send("{\"realtimeInput\":{\"audio\":{\"data\":\"" + b64 + "\",\"mimeType\":\"audio/pcm;rate=16000\"}}}")
            }
        } catch (e: Exception) {
        } finally {
            try { r.stop() } catch (e: Exception) { }
            try { r.release() } catch (e: Exception) { }
            try { aec?.release() } catch (e: Exception) { }
            try { ns?.release() } catch (e: Exception) { }
        }
    }

    private fun playLoop(t: AudioTrack) {
        try {
            while (alive) {
                if (flushReq) {
                    flushReq = false
                    q.clear()
                    t.pause()
                    t.flush()
                    t.play()
                    written = 0
                    if (playing) {
                        playing = false
                        ui.post { cb.onSpeaking(false) }
                    }
                    continue
                }
                val b = q.poll(200, TimeUnit.MILLISECONDS) ?: continue
                if (b === END) {
                    if (playing) {
                        drain(t)
                        playing = false
                        muteUntil = System.currentTimeMillis() + 350
                        ui.post { cb.onSpeaking(false) }
                    }
                    continue
                }
                if (b.isEmpty()) continue
                if (!playing) {
                    playing = true
                    ui.post { cb.onSpeaking(true) }
                    val audioFix = System.currentTimeMillis()
                    while (q.size < 2 && alive && !flushReq && System.currentTimeMillis() - audioFix < 200) Thread.sleep(10)
                }
                var off = 0
                while (off < b.size && alive && !flushReq) {
                    val n = minOf(1920, b.size - off)
                    t.write(b, off, n)
                    written += n / 2
                    off += n
                }
            }
        } catch (e: Exception) {
        } finally {
            try { t.pause() } catch (e: Exception) { }
            try { t.flush() } catch (e: Exception) { }
            try { t.release() } catch (e: Exception) { }
        }
    }

    private fun drain(t: AudioTrack) {
        val target = written
        var n = 0
        while (alive && n < 80 && (t.playbackHeadPosition.toLong() and 0xFFFFFFFFL) < target) {
            Thread.sleep(50)
            n++
        }
    }

    fun sendText(t: String) {
        if (!ready) return
        ws?.send("{\"realtimeInput\":{\"text\":" + JSONObject.quote(t) + "}}")
    }

    fun sendToolResult(id: String, name: String, result: String) {
        if (id.isNotEmpty() && cancelled.remove(id)) return
        val fr = JSONObject().put("name", name).put("response", JSONObject().put("result", result))
        if (id.isNotEmpty()) fr.put("id", id)
        val msg = JSONObject().put("toolResponse",
            JSONObject().put("functionResponses", JSONArray().put(fr)))
        ws?.send(msg.toString())
    }

    /** کیمرے کی ایک JPEG تصویر لائیو سیشن کو بھیجتا ہے */
    fun sendImage(jpeg: ByteArray) {
        val w = ws ?: return
        if (!ready) return
        val b64 = Base64.encodeToString(jpeg, Base64.NO_WRAP)
        w.send("{\"realtimeInput\":{\"video\":{\"data\":\"" + b64 + "\",\"mimeType\":\"image/jpeg\"}}}")
    }

    fun stop() {
        alive = false
        ready = false
        curL = null
        try { ws?.close(1000, "bye") } catch (e: Exception) { }
        ws = null
    }
}
