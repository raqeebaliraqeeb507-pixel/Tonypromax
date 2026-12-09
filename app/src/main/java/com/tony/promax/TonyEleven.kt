package com.tony.promax

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * ElevenLabs voice for Tony's normal (standby) replies. Each sentence chunk is fetched (2 in parallel) and played in order.
 * Any failure (no internet, bad key, HTTP error) falls back to the phone's own TTS for that chunk, so Tony never goes silent.
 * Urdu needs an Eleven v3 (or newer) model id; voice id comes from your own ElevenLabs "My Voices".
 */
object TonyEleven {
    private const val PREFS = "TonyPrefs"
    private class Item(val fut: Future<File?>, val gen: Int, val done: (Boolean) -> Unit)

    private val q = LinkedBlockingQueue<Item>()
    private val fetchExec = Executors.newFixedThreadPool(2)
    private val client = OkHttpClient.Builder().connectTimeout(6, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
    @Volatile private var gen = 0
    @Volatile private var curLatch: CountDownLatch? = null
    private var worker: Thread? = null
    @Volatile var lastError: String = ""

    private fun sp(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun online(c: Context): Boolean = try {
        val cm = c.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val nc = cm.getNetworkCapabilities(cm.activeNetwork)
        nc != null && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    } catch (e: Exception) { false }

    fun enabled(c: Context): Boolean {
        val s = sp(c)
        if (!s.getBoolean("eleven_on", false)) return false
        if (s.getString("eleven_key", "").isNullOrBlank() || s.getString("eleven_voice", "").isNullOrBlank()) return false
        if (TonyOffline.offline) return false
        if (TonySweet.active()) return false
        return online(c)
    }

    /** flush = true: drop everything queued and stop what is playing (new turn). done(true) = played, done(false) = use phone TTS */
    fun speak(c: Context, text: String, flush: Boolean, done: (Boolean) -> Unit) {
        val app = c.applicationContext
        if (flush) stop()
        val g = gen
        val fut = fetchExec.submit(Callable<File?> { fetch(app, text) })
        q.put(Item(fut, g, done))
        ensureWorker()
    }

    fun stop() {
        gen++
        q.clear()
        curLatch?.countDown()
    }

    /** replaces tts?.stop() calls so a stop also silences ElevenLabs */
    fun stopAll(t: TextToSpeech?) {
        try { t?.stop() } catch (e: Exception) { }
        stop()
    }

    private fun ensureWorker() {
        synchronized(this) {
            if (worker?.isAlive == true) return
            val w = Thread {
                while (true) {
                    val item = try { q.take() } catch (e: InterruptedException) { return@Thread }
                    if (item.gen != gen) continue
                    var ok = false
                    try {
                        val f = item.fut.get(25, TimeUnit.SECONDS)
                        if (f != null && item.gen == gen) ok = play(f) else f?.delete()
                    } catch (e: Exception) { lastError = "fetch/play: " + e.javaClass.simpleName }
                    if (item.gen == gen) item.done(ok)
                }
            }
            w.isDaemon = true
            w.start()
            worker = w
        }
    }

    private fun play(f: File): Boolean {
        val latch = CountDownLatch(1)
        var good = true
        val mp = MediaPlayer()
        try {
            mp.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            mp.setDataSource(f.absolutePath)
            mp.setOnCompletionListener { latch.countDown() }
            mp.setOnErrorListener { _, _, _ -> good = false; latch.countDown(); true }
            mp.prepare()
            curLatch = latch
            mp.start()
            latch.await(120, TimeUnit.SECONDS)
        } catch (e: Exception) {
            good = false
            lastError = "player: " + e.javaClass.simpleName
        } finally {
            curLatch = null
            try { mp.stop() } catch (e: Exception) { }
            try { mp.release() } catch (e: Exception) { }
            f.delete()
        }
        return good
    }

    private fun fetch(app: Context, text: String): File? {
        return try {
            val s = sp(app)
            val key = s.getString("eleven_key", "")?.trim().orEmpty()
            val voice = s.getString("eleven_voice", "")?.trim().orEmpty()
            val model = s.getString("eleven_model", "")?.trim().orEmpty().ifEmpty { "eleven_v3" }
            val body = JSONObject().put("text", text).put("model_id", model).toString()
            val req = Request.Builder()
                .url("https://api.elevenlabs.io/v1/text-to-speech/" + Uri.encode(voice) + "?output_format=mp3_44100_64")
                .header("xi-api-key", key)
                .post(body.toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(req).execute().use { r ->
                if (!r.isSuccessful) {
                    lastError = "HTTP " + r.code + " " + (r.body?.string() ?: "").take(160)
                    return null
                }
                val bytes = r.body?.bytes() ?: return null
                if (bytes.size < 500) { lastError = "خالی آڈیو"; return null }
                val f = File.createTempFile("el", ".mp3", app.cacheDir)
                f.writeBytes(bytes)
                lastError = ""
                f
            }
        } catch (e: Exception) {
            lastError = "net: " + e.javaClass.simpleName + " " + (e.message ?: "").take(80)
            null
        }
    }

    // ---------------- settings box (side menu) ----------------
    private fun bg(color: Int, d: Float): GradientDrawable {
        val g = GradientDrawable()
        g.setColor(color)
        g.cornerRadius = 14f * d
        g.setStroke((1.2f * d).toInt(), Color.parseColor("#5500E5FF"))
        return g
    }

    private fun field(act: Activity, hint: String, value: String, secret: Boolean, d: Float): EditText {
        val et = EditText(act)
        et.hint = hint
        et.setText(value)
        et.setHintTextColor(Color.parseColor("#8896B3"))
        et.setTextColor(Color.WHITE)
        et.setSingleLine(true)
        et.inputType = InputType.TYPE_CLASS_TEXT or (if (secret) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_VARIATION_URI)
        et.background = bg(Color.parseColor("#33000000"), d)
        val p = (10 * d).toInt()
        et.setPadding(p, p, p, p)
        return et
    }

    fun buildBox(act: Activity): View {
        val d = act.resources.displayMetrics.density
        val s = sp(act)
        val box = LinearLayout(act)
        box.orientation = LinearLayout.VERTICAL
        val p = (12 * d).toInt()
        box.setPadding(p, p, p, p)
        box.background = bg(Color.parseColor("#22FFFFFF"), d)
        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.setMargins(0, (6 * d).toInt(), 0, (10 * d).toInt())
        box.layoutParams = lp

        val title = TextView(act)
        title.text = "ElevenLabs آواز (عام موڈ)"
        title.textSize = 16f
        title.setTextColor(Color.parseColor("#8DF7FF"))
        box.addView(title)

        val sw = Switch(act)
        sw.text = "ElevenLabs آواز استعمال کریں"
        sw.setTextColor(Color.WHITE)
        sw.isChecked = s.getBoolean("eleven_on", false)
        box.addView(sw)

        val gap = LinearLayout.LayoutParams(-1, -2)
        gap.setMargins(0, (6 * d).toInt(), 0, 0)
        val key = field(act, "ElevenLabs API Key", s.getString("eleven_key", "") ?: "", true, d)
        val voice = field(act, "Voice ID (My Voices سے)", s.getString("eleven_voice", "") ?: "", false, d)
        val model = field(act, "Model ID (اردو کے لیے eleven_v3)", s.getString("eleven_model", "eleven_v3") ?: "eleven_v3", false, d)
        box.addView(key, gap); box.addView(voice, gap); box.addView(model, gap)

        fun save() {
            s.edit().putBoolean("eleven_on", sw.isChecked).putString("eleven_key", key.text.toString().trim())
                .putString("eleven_voice", voice.text.toString().trim()).putString("eleven_model", model.text.toString().trim()).apply()
        }

        val b1 = Button(act)
        b1.text = "محفوظ کریں"
        b1.setOnClickListener { save(); Toast.makeText(act, "محفوظ ہو گیا", Toast.LENGTH_SHORT).show() }
        box.addView(b1, LinearLayout.LayoutParams(-1, -2))

        val b2 = Button(act)
        b2.text = "آواز ٹیسٹ کریں"
        b2.setOnClickListener {
            save()
            Toast.makeText(act, "ٹیسٹ جاری ہے…", Toast.LENGTH_SHORT).show()
            val h = Handler(Looper.getMainLooper())
            Thread {
                val f = fetch(act.applicationContext, "سر، یہ ایلیون لیبز کی آواز کا ٹیسٹ ہے۔")
                val ok = f != null && play(f)
                h.post { Toast.makeText(act, if (ok) "آواز ٹھیک چل گئی" else "ناکام: " + lastError, Toast.LENGTH_LONG).show() }
            }.start()
        }
        box.addView(b2, LinearLayout.LayoutParams(-1, -2))

        val note = TextView(act)
        note.text = "نیٹ نہ ہو یا ایرر آئے تو فون کی اپنی آواز خود آ جاتی ہے۔"
        note.textSize = 12f
        note.setTextColor(Color.parseColor("#8896B3"))
        box.addView(note)
        return box
    }
}
