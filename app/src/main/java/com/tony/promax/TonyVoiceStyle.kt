package com.tony.promax

import android.app.Activity
import android.content.Context
import android.speech.tts.TextToSpeech
import android.view.View
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast

/** Switchable voices: myra (default), natural, girl, boy, robot. Offline/startup always uses Myra sweet female TTS. */
object TonyVoiceStyle {
    const val MYRA = "myra"
    const val NATURAL = "natural"
    const val GIRL = "girl"
    const val BOY = "boy"
    const val ROBOT = "robot"

    @Volatile private var cur = MYRA
    private var lastTts: TextToSpeech? = null
    private var lastApplied = ""

    fun init(c: Context) {
        TonyHome.loadTune(c)
        cur = c.getSharedPreferences("TonyPrefs", Context.MODE_PRIVATE).getString("voice_style", MYRA) ?: MYRA
    }

    fun set(c: Context, s: String) {
        cur = s
        c.getSharedPreferences("TonyPrefs", Context.MODE_PRIVATE).edit().putString("voice_style", s).apply()
    }

    fun current(): String = cur

    /** Gemini Live prebuilt voice for the selected style. */
    fun liveVoice(): String = when (cur) {
        MYRA -> "Kore"
        GIRL -> "Aoede"
        BOY -> "Puck"
        ROBOT -> "Algenib"
        else -> "Charon"
    }

    fun prompt(): String = when (cur) {
        MYRA -> " | FINAL VOICE STYLE (overrides earlier style lines): speak in a sweet, cheerful, warm, witty and very friendly young girl voice like Myra AI on TikTok. Talk like a caring, playful best friend with gentle humor and warmth in natural Urdu, using feminine Urdu grammar for yourself (کر رہی ہوں، بتاتی ہوں، جی بالکل!، ارے واہ!). "
        GIRL -> " | FINAL VOICE STYLE (overrides earlier style lines): speak in a soft, gentle, natural young female voice and manner, and use feminine Urdu grammar for yourself (بول رہی ہوں). "
        BOY -> " | FINAL VOICE STYLE (overrides earlier style lines): speak in a natural, plain young male voice and manner, with masculine Urdu grammar for yourself (بول رہا ہوں). "
        ROBOT -> " | FINAL VOICE STYLE (overrides earlier style lines): speak like a heavy robotic machine: flat, deep, monotone, mechanical, with short clipped pauses between phrases and no emotion at all. "
        else -> " | FINAL VOICE STYLE (overrides earlier style lines): speak in a completely natural, plain, warm, human-like Urdu voice at a comfortable steady pace, like a real person talking, with no theatrics. "
    }

    /** Always applies sweet Myra AI female voice for startup & offline TTS. */
    fun applyMyraTts(t: TextToSpeech) {
        val key = "myra_fixed" + TonyHome.tuneKey()
        if (t === lastTts && lastApplied == key) return
        lastTts = t; lastApplied = key
        try {
            t.setPitch(1.22f * TonyHome.pitchMul())
            t.setSpeechRate(1.02f * TonyHome.rateMul())
            val v = t.voices?.firstOrNull { x ->
                (x.locale.language == "ur" || x.locale.language == "hi") &&
                    !x.features.contains("notInstalled") &&
                    x.name.lowercase().contains("female")
            }
            if (v != null) t.voice = v
        } catch (e: Exception) { }
    }

    fun applyTts(t: TextToSpeech) {
        applyMyraTts(t)
    }

    private val VOICE = Regex("(آواز|awaz|awaaz|avaz|voice|आवाज)")
    private val MYRAR = Regex("(مائرا|مائرہ|ماریہ|ماریا|myra|marya|maria|मायरा|मारिया)")
    private val ROBOTR = Regex("(روبوٹ|روبوٹک|robotic|robot|रोबोट|रोबोटिक)")
    private val GIRLR = Regex("(لڑکی|larki|\\bgirl\\b|female|लड़की|लडकी)")
    private val BOYR = Regex("(لڑکے|لڑکا|larke|larka|\\bboy\\b|\\bmale\\b|लड़के|लड़का|लडके)")
    private val NATR = Regex("(سادہ|سادی|نارمل|نیچرل|\\bsada\\b|\\bsadi\\b|normal|natural|सादा|साधारण|नॉर्मल|नैचुरल)")

    fun detect(texts: List<String>): String? {
        for (x in texts) {
            val t = x.lowercase().replace(Regex("[\\p{P}\\u200c\\u200d]"), " ")
            if (MYRAR.containsMatchIn(t)) return MYRA
            if (!VOICE.containsMatchIn(t)) continue
            if (ROBOTR.containsMatchIn(t)) return ROBOT
            if (GIRLR.containsMatchIn(t)) return GIRL
            if (BOYR.containsMatchIn(t)) return BOY
            if (NATR.containsMatchIn(t)) return NATURAL
        }
        return null
    }

    fun confirm(s: String): String = when (s) {
        MYRA -> "جی بالکل! اب لائیو چیٹ میں مائرا اے آئی جیسی پیاری اور دوستانہ آواز چلے گی۔"
        GIRL -> "ٹھیک ہے، اب لائیو چیٹ میں لڑکی کی نرم آواز چلے گی۔"
        BOY -> "ٹھیک ہے، اب لائیو چیٹ میں لڑکے کی آواز چلے گی۔"
        ROBOT -> "ٹھیک ہے۔ اب۔ روبوٹک آواز۔ چلے گی۔"
        else -> "ٹھیک ہے، اب سادہ اور قدرتی آواز چلے گی۔"
    }

    /** Voice Style selector in 3-line drawer for Live Chat voice. */
    fun buildBox(act: Activity): View {
        init(act)
        val box = LinearLayout(act)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(0, 40, 0, 20)
        val title = TextView(act)
        title.text = "🎙 Live Chat Voice (لائیو چیٹ کی آواز)"
        title.textSize = 16f
        box.addView(title)
        val g = RadioGroup(act)
        val items = listOf(
            MYRA to "Myra AI (پیاری اور دوستانہ لڑکی)",
            GIRL to "لڑکی کی نرم آواز (Girl)",
            BOY to "لڑکے کی آواز (Boy)",
            NATURAL to "سادہ / قدرتی آواز (Natural)",
            ROBOT to "روبوٹک آواز (Robot)"
        )
        for ((id, label) in items) {
            val r = RadioButton(act)
            r.text = label
            r.tag = id
            r.id = View.generateViewId()
            g.addView(r)
            if (id == cur) r.isChecked = true
        }
        g.setOnCheckedChangeListener { grp, checked ->
            val v = grp.findViewById<RadioButton>(checked)
            val id = v?.tag as? String ?: return@setOnCheckedChangeListener
            if (id != cur) {
                set(act, id)
                Toast.makeText(act, confirm(id), Toast.LENGTH_SHORT).show()
            }
        }
        box.addView(g)
        return box
    }
}
