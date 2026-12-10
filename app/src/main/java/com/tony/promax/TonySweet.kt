package com.tony.promax

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.speech.tts.TextToSpeech
import android.view.View
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/**
 * Meethi Awaaz: one extra voice next to the existing Voice Style list. While it is ON only this voice speaks
 * (Gemini Live voice Aoede + soft Urdu/Hindi manner, phone TTS pitch 1.03 / rate 0.93 with the best female ur/hi voice, ElevenLabs stays quiet).
 * It switches itself OFF as soon as another voice style is chosen. The old voice styles are not changed.
 */
object TonySweet {
    @Volatile private var on = false
    @Volatile private var base = ""
    private var lastT: TextToSpeech? = null

    private fun sp(c: Context) = c.applicationContext.getSharedPreferences("TonyPrefs", Context.MODE_PRIVATE)

    fun init(c: Context) {
        val s = sp(c)
        on = s.getBoolean("sweet_on", false)
        base = s.getString("sweet_base", "") ?: ""
    }

    /** true only while Meethi Awaaz is switched on and no other voice style was chosen after it */
    fun active(): Boolean = on && TonyVoiceStyle.liveVoice() == base

    fun set(c: Context, enable: Boolean) {
        on = enable
        base = TonyVoiceStyle.liveVoice()
        sp(c).edit().putBoolean("sweet_on", enable).putString("sweet_base", base).apply()
    }

    fun liveVoice(): String = if (active()) "Aoede" else TonyVoiceStyle.liveVoice()

    fun prompt(): String = if (active())
        " | FINAL VOICE STYLE (overrides every earlier style line): speak in a soft, sweet, gentle young female voice with a slightly playful, lightly cheerful warmth, in natural everyday Urdu/Hindi, unhurried and kind, using feminine grammar for yourself (بول رہی ہوں). "
    else ""

    /** drop-in for TonyVoiceStyle.applyTts: the old style is applied first, then this preset on top when it is active */
    fun applyTts(t: TextToSpeech) {
        TonyVoiceStyle.applyTts(t)
        if (!active()) return
        try {
            t.setPitch(1.03f)
            t.setSpeechRate(0.93f)
            if (t !== lastT) { lastT = t; pickSweet(t) }
        } catch (e: Exception) { }
    }

    private fun pickSweet(t: TextToSpeech) {
        try {
            val all = (t.voices ?: return).filter { x -> (x.locale.language == "ur" || x.locale.language == "hi") && !x.features.contains("notInstalled") }
            if (all.isEmpty()) return
            fun fem(n: String): Int { val s = n.lowercase(); return if (s.contains("female")) 2 else if (s.contains("male")) 0 else 1 }
            val best = all.sortedWith(
                compareByDescending<android.speech.tts.Voice> { fem(it.name) }
                    .thenByDescending { it.quality }
                    .thenByDescending { if (it.locale.language == "ur") 1 else 0 }
                    .thenBy { if (it.isNetworkConnectionRequired) 1 else 0 }
            ).first()
            if (fem(best.name) > 0) t.voice = best
        } catch (e: Exception) { }
    }

    /** runs block only after the TextToSpeech engine is ready and the voice settings are applied; gives up waiting after 5 s */
    fun whenTtsReady(h: android.os.Handler, get: () -> TextToSpeech?, block: () -> Unit) {
        val t0 = System.currentTimeMillis()
        fun step() {
            val t = get()
            val ok = t != null && (try { t.voices != null } catch (e: Exception) { false })
            if (ok || System.currentTimeMillis() - t0 > 5000L) {
                if (t != null) { lastT = null; applyTts(t) }
                block()
            } else h.postDelayed({ step() }, 150L)
        }
        step()
    }

    fun buildBox(act: Activity): View {
        init(act)
        val d = act.resources.displayMetrics.density
        val box = LinearLayout(act)
        box.orientation = LinearLayout.VERTICAL
        val pd = (12 * d).toInt()
        box.setPadding(pd, pd, pd, pd)
        val g = GradientDrawable()
        g.setColor(Color.parseColor("#22FFFFFF"))
        g.cornerRadius = 14f * d
        g.setStroke((1.2f * d).toInt(), Color.parseColor("#55FF7AC8"))
        box.background = g
        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.setMargins(0, (6 * d).toInt(), 0, (10 * d).toInt())
        box.layoutParams = lp
        val sw = Switch(act)
        sw.text = "🍬 میٹھی آواز (Meethi Awaaz)"
        sw.textSize = 16f
        sw.isChecked = active()
        box.addView(sw, LinearLayout.LayoutParams(-1, -2))
        val note = TextView(act)
        note.text = "آن ہو تو صرف یہی نرم اور میٹھی لڑکی کی آواز بولے گی۔ کوئی اور آواز چنتے ہی یہ خود بند ہو جاتی ہے۔ Live کو بند کر کے دوبارہ جوڑیں۔"
        note.textSize = 12f
        note.setTextColor(Color.parseColor("#8896B3"))
        box.addView(note)
        sw.setOnCheckedChangeListener { _, v ->
            set(act, v)
            Toast.makeText(act, if (v) "جی، اب میں میٹھی آواز میں بات کروں گی۔" else "میٹھی آواز بند، پہلے والی آواز واپس۔", Toast.LENGTH_SHORT).show()
        }
        return box
    }
}
