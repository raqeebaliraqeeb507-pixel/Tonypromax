package com.tony.promax

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Local owner-voice check (no cloud, no extra library): MFCC + delta features, a 16-point VQ codebook of the owner's
 * voice, and a threshold calibrated from the owner's own 3 samples times TOLERANCE.
 * This is a lightweight verifier, NOT bank-grade security: a recording or a very similar voice may pass.
 */
object TonyVoiceprint {
    private const val SR = 16000
    private const val FRAME = 400
    private const val HOP = 160
    private const val NFFT = 512
    private const val NMEL = 26
    private const val NCEP = 12
    private const val DIM = NCEP * 2
    private const val CODE = 16
    private const val MIN_VOICED = 150
    /** Bigger = more forgiving (sore throat, cold) but also lets more strangers in. */
    private const val TOLERANCE = 1.2

    @Volatile var enrolling = false
    @Volatile var lastRatio = -1.0
    var pauseHook: (() -> Unit)? = null
    var resumeHook: (() -> Unit)? = null
    private var appCtx: Context? = null

    private class Print(val mean: DoubleArray, val std: DoubleArray, val code: Array<DoubleArray>, val thr: Double)
    @Volatile private var cached: Print? = null
    @Volatile private var loaded = false

    fun init(c: Context) { if (appCtx == null) appCtx = c.applicationContext }
    private fun prefs() = appCtx?.getSharedPreferences("TonyPrefs", Context.MODE_PRIVATE)
    fun enabled(): Boolean = prefs()?.getBoolean("voice_gate", true) ?: false

    // ---------------- storage ----------------
    private fun load(): Print? {
        if (loaded) return cached
        val s = prefs()?.getString("voiceprint", "") ?: ""
        cached = try {
            if (s.isEmpty()) null else {
                val j = JSONObject(s)
                fun arr(a: JSONArray) = DoubleArray(a.length()) { a.getDouble(it) }
                val cj = j.getJSONArray("code")
                Print(arr(j.getJSONArray("mean")), arr(j.getJSONArray("std")), Array(cj.length()) { arr(cj.getJSONArray(it)) }, j.getDouble("thr"))
            }
        } catch (e: Exception) { null }
        loaded = true
        return cached
    }

    private fun save(p: Print?) {
        val e = prefs()?.edit() ?: return
        if (p == null) e.remove("voiceprint") else {
            val j = JSONObject()
            j.put("mean", JSONArray(p.mean.toList())); j.put("std", JSONArray(p.std.toList()))
            j.put("thr", p.thr)
            val c = JSONArray(); for (r in p.code) c.put(JSONArray(r.toList())); j.put("code", c)
            e.putString("voiceprint", j.toString())
        }
        e.apply()
        cached = p; loaded = true
    }

    fun hasPrint(): Boolean = load() != null

    // ---------------- features ----------------
    private val hamming = DoubleArray(FRAME) { 0.54 - 0.46 * cos(2 * PI * it / (FRAME - 1)) }
    private val melFb: Array<DoubleArray> by lazy {
        fun h2m(f: Double) = 2595.0 * log10(1.0 + f / 700.0)
        fun m2h(m: Double) = 700.0 * (10.0.pow(m / 2595.0) - 1.0)
        val lo = h2m(80.0); val hi = h2m(7600.0)
        val bins = IntArray(NMEL + 2) { ((NFFT + 1) * m2h(lo + (hi - lo) * it / (NMEL + 1)) / SR).toInt() }
        Array(NMEL) { m ->
            val f = DoubleArray(NFFT / 2 + 1)
            val a = bins[m]; val b = max(bins[m + 1], a + 1); val c = max(bins[m + 2], b + 1)
            for (k in a until b) if (k < f.size) f[k] = (k - a).toDouble() / (b - a)
            for (k in b until c) if (k < f.size) f[k] = (c - k).toDouble() / (c - b)
            f
        }
    }
    private val dct: Array<DoubleArray> by lazy {
        Array(NCEP) { k -> DoubleArray(NMEL) { n -> cos(PI * (k + 1) * (n + 0.5) / NMEL) } }
    }

    private fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { val t = re[i]; re[i] = re[j]; re[j] = t; val u = im[i]; im[i] = im[j]; im[j] = u }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            val wr = cos(ang); val wi = sin(ang)
            var i = 0
            while (i < n) {
                var cr = 1.0; var ci = 0.0
                for (k in 0 until len / 2) {
                    val ur = re[i + k]; val ui = im[i + k]
                    val vr = re[i + k + len / 2] * cr - im[i + k + len / 2] * ci
                    val vi = re[i + k + len / 2] * ci + im[i + k + len / 2] * cr
                    re[i + k] = ur + vr; im[i + k] = ui + vi
                    re[i + k + len / 2] = ur - vr; im[i + k + len / 2] = ui - vi
                    val nr = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = nr
                }
                i += len
            }
            len = len shl 1
        }
    }

    private fun pcmToDouble(b: ByteArray, n: Int): DoubleArray = DoubleArray(n / 2) {
        ((b[2 * it].toInt() and 0xff) or (b[2 * it + 1].toInt() shl 8)).toShort().toDouble()
    }

    /** voiced frames only; each = 12 MFCC + 12 delta */
    fun feats(x: DoubleArray): List<DoubleArray> {
        if (x.size < FRAME * 3) return emptyList()
        val y = DoubleArray(x.size)
        for (i in 1 until x.size) y[i] = x[i] - 0.97 * x[i - 1]
        val nf = (y.size - FRAME) / HOP + 1
        val cep = Array(nf) { DoubleArray(NCEP) }
        val en = DoubleArray(nf)
        val re = DoubleArray(NFFT); val im = DoubleArray(NFFT)
        val logmel = DoubleArray(NMEL)
        for (f in 0 until nf) {
            java.util.Arrays.fill(re, 0.0); java.util.Arrays.fill(im, 0.0)
            var e = 0.0
            for (i in 0 until FRAME) { val v = y[f * HOP + i] * hamming[i]; re[i] = v; e += v * v }
            en[f] = ln(e + 1e-6)
            fft(re, im)
            for (m in 0 until NMEL) {
                var s = 0.0
                val w = melFb[m]
                for (k in w.indices) if (w[k] != 0.0) s += w[k] * (re[k] * re[k] + im[k] * im[k])
                logmel[m] = ln(s + 1e-6)
            }
            for (k in 0 until NCEP) { var s = 0.0; for (m in 0 until NMEL) s += dct[k][m] * logmel[m]; cep[f][k] = s }
        }
        val sorted = en.sortedArray()
        val p20 = sorted[(nf * 0.2).toInt()]
        val p90 = sorted[min(nf - 1, (nf * 0.9).toInt())]
        if (p90 - p20 < 1.5) return emptyList()
        val thr = p20 + 0.45 * (p90 - p20)
        val out = ArrayList<DoubleArray>()
        for (f in 1 until nf - 1) {
            if (en[f] <= thr) continue
            val v = DoubleArray(DIM)
            for (k in 0 until NCEP) { v[k] = cep[f][k]; v[NCEP + k] = (cep[f + 1][k] - cep[f - 1][k]) / 2.0 }
            out.add(v)
        }
        return out
    }

    // ---------------- model ----------------
    private fun kmeans(d: List<DoubleArray>, k0: Int): Array<DoubleArray> {
        val k = max(2, min(k0, d.size / 8))
        val c = Array(k) { d[it * d.size / k].copyOf() }
        val asg = IntArray(d.size)
        for (iter in 0 until 12) {
            for (i in d.indices) {
                var best = 0; var bd = Double.MAX_VALUE
                for (j in 0 until k) { val s = dist2(d[i], c[j]); if (s < bd) { bd = s; best = j } }
                asg[i] = best
            }
            val sum = Array(k) { DoubleArray(DIM) }; val cnt = IntArray(k)
            for (i in d.indices) { cnt[asg[i]]++; for (q in 0 until DIM) sum[asg[i]][q] += d[i][q] }
            for (j in 0 until k) if (cnt[j] > 0) for (q in 0 until DIM) c[j][q] = sum[j][q] / cnt[j]
        }
        return c
    }

    private fun dist2(a: DoubleArray, b: DoubleArray): Double { var s = 0.0; for (i in a.indices) { val d = a[i] - b[i]; s += d * d }; return s }

    private fun score(d: List<DoubleArray>, code: Array<DoubleArray>): Double {
        var tot = 0.0
        for (v in d) { var bd = Double.MAX_VALUE; for (c in code) { val s = dist2(v, c); if (s < bd) bd = s }; tot += sqrt(bd) }
        return tot / d.size
    }

    private fun norm(d: List<DoubleArray>, mean: DoubleArray, std: DoubleArray): List<DoubleArray> =
        d.map { v -> DoubleArray(DIM) { (v[it] - mean[it]) / std[it] } }

    fun enroll(samples: List<List<DoubleArray>>): String {
        val all = samples.flatten()
        val mean = DoubleArray(DIM); val std = DoubleArray(DIM)
        for (v in all) for (i in 0 until DIM) mean[i] += v[i]
        for (i in 0 until DIM) mean[i] = mean[i] / all.size.toDouble()
        for (v in all) for (i in 0 until DIM) std[i] += (v[i] - mean[i]) * (v[i] - mean[i])
        for (i in 0 until DIM) std[i] = max(1e-3, sqrt(std[i] / all.size))
        val ns = samples.map { norm(it, mean, std) }
        var worst = 0.0
        for (t in ns.indices) {
            val train = ArrayList<DoubleArray>()
            for (i in ns.indices) if (i != t) train.addAll(ns[i])
            worst = max(worst, score(ns[t], kmeans(train, CODE)))
        }
        val code = kmeans(ns.flatten(), CODE)
        val thr = worst * TOLERANCE
        save(Print(mean, std, code, thr))
        return "thr=%.2f".format(thr)
    }

    /** ratio <= 1.0 means owner. */
    private fun verify(f: List<DoubleArray>): Double {
        val p = load() ?: return 0.0
        val r = score(norm(f, p.mean, p.std), p.code) / p.thr
        lastRatio = r
        return r
    }

    // ---------------- gate used by LiveClient mic loop ----------------
    private var gateState = 0   // 0 passthrough, 1 collecting, 2 owner, 3 stranger
    private val gateBuf = ByteArrayOutputStream()
    private var lastCheck = 0

    @Synchronized fun gateBegin() {
        gateBuf.reset(); lastCheck = 0
        gateState = if (enabled() && hasPrint() && !enrolling) 1 else 0
    }

    /** Returns the audio to send (maybe the held-back earlier audio), or null to drop this chunk. */
    @Synchronized fun gate(buf: ByteArray, n: Int): ByteArray? {
        if (gateState == 0 || gateState == 2) return buf
        if (gateState == 3) return null
        gateBuf.write(buf, 0, n)
        val total = gateBuf.size()
        if (total < SR * 2 * 2 || total - lastCheck < SR) return null
        lastCheck = total
        val bytes = gateBuf.toByteArray()
        val f = feats(pcmToDouble(bytes, bytes.size))
        if (f.size >= MIN_VOICED) {
            return if (verify(f) <= 1.0) { gateState = 2; gateBuf.reset(); bytes } else { gateState = 3; gateBuf.reset(); null }
        }
        if (total > SR * 2 * 10) { gateState = 3; gateBuf.reset() }
        return null
    }

    // ---------------- UI box ----------------
    private fun record(sec: Int): DoubleArray? {
        val minBuf = AudioRecord.getMinBufferSize(SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, SR, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, max(minBuf, 8000))
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); return null }
        val total = SR * sec
        val sh = ShortArray(total)
        var got = 0
        try {
            rec.startRecording()
            while (got < total) {
                val r = rec.read(sh, got, min(total - got, 1600))
                if (r <= 0) break
                got += r
            }
        } finally { try { rec.stop() } catch (e: Exception) { }; rec.release() }
        return DoubleArray(got) { sh[it].toDouble() }
    }

    fun buildBox(act: Activity): View {
        init(act)
        val box = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 40, 0, 20) }
        val title = TextView(act).apply { text = "🔐 Voice Biometric Box (مالک کی آواز)"; textSize = 16f }
        val status = TextView(act)
        fun ui(msg: String) { act.runOnUiThread { status.text = msg } }
        fun refresh() { status.text = if (hasPrint()) "✔ مالک کی آواز محفوظ ہے" else "✘ ابھی کوئی آواز محفوظ نہیں" }
        refresh()
        fun hasMic() = ContextCompat.checkSelfPermission(act, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        val recBtn = Button(act).apply {
            text = "3 نمونے ریکارڈ کریں (RECORD 3 SAMPLES)"
            setOnClickListener {
                if (!hasMic()) { Toast.makeText(act, "پہلے مائیک کی اجازت دیں", Toast.LENGTH_LONG).show(); return@setOnClickListener }
                if (enrolling) return@setOnClickListener
                Thread {
                    enrolling = true
                    try {
                        pauseHook?.invoke()
                        Thread.sleep(900)
                        val samples = ArrayList<List<DoubleArray>>()
                        var tries = 0
                        while (samples.size < 3 && tries < 6) {
                            ui("نمونہ " + (samples.size + 1) + "/3 — اب 5 سیکنڈ عام انداز میں کچھ بھی بولیں…")
                            Thread.sleep(500)
                            val x = record(5)
                            val f = if (x != null) feats(x) else emptyList()
                            if (f.size >= MIN_VOICED) samples.add(f) else { ui("آواز بہت کم یا شور زیادہ تھا، دوبارہ بولیں"); tries++; Thread.sleep(1200) }
                        }
                        if (samples.size == 3) {
                            val r = enroll(samples)
                            act.runOnUiThread { refresh(); Toast.makeText(act, "آواز محفوظ ہو گئی ($r)", Toast.LENGTH_LONG).show() }
                        } else ui("ناکام: بہتر خاموش جگہ پر دوبارہ کوشش کریں")
                    } catch (e: Exception) { ui("خرابی: " + e.message) }
                    finally { enrolling = false; resumeHook?.invoke() }
                }.start()
            }
        }
        val testBtn = Button(act).apply {
            text = "آواز ٹیسٹ کریں (TEST MY VOICE)"
            setOnClickListener {
                if (!hasMic() || !hasPrint() || enrolling) { Toast.makeText(act, "پہلے آواز محفوظ کریں", Toast.LENGTH_LONG).show(); return@setOnClickListener }
                Thread {
                    enrolling = true
                    try {
                        pauseHook?.invoke(); Thread.sleep(900)
                        ui("4 سیکنڈ بولیں…")
                        val x = record(4)
                        val f = if (x != null) feats(x) else emptyList()
                        if (f.size < 60) ui("آواز کم تھی، دوبارہ کوشش کریں")
                        else { val r = verify(f); ui("ratio = %.2f  →  %s  (1.00 یا کم = مالک)".format(r, if (r <= 1.0) "مالک ✔" else "اجنبی ✘")) }
                    } catch (e: Exception) { ui("خرابی: " + e.message) }
                    finally { enrolling = false; resumeHook?.invoke() }
                }.start()
            }
        }
        val delBtn = Button(act).apply {
            text = "آواز مٹائیں (DELETE VOICEPRINT)"
            setOnClickListener { save(null); refresh(); Toast.makeText(act, "آواز مٹا دی گئی", Toast.LENGTH_SHORT).show() }
        }
        val sw = Switch(act).apply {
            text = "صرف مالک کی آواز مانیں (OWNER ONLY)"
            isChecked = enabled()
            setOnCheckedChangeListener { _, c -> prefs()?.edit()?.putBoolean("voice_gate", c)?.apply() }
        }
        box.addView(title); box.addView(status); box.addView(recBtn); box.addView(testBtn); box.addView(delBtn); box.addView(sw)
        return box
    }
}
