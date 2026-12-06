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

/** Four switchable voices: natural (default), girl, boy, robot. Works for Gemini Live (voiceName + style prompt) and Android TTS (pitch/rate/voice). */
object TonyVoiceStyle {
    const val NATURAL = "natural"
    const val GIRL = "girl"
    const val BOY = "boy"
    const val ROBOT = "robot"

    @Volatile private var cur = NATURAL
    private var lastTts: TextToSpeech? = null
    private var lastApplied = ""

    fun init(c: Context) {
        TonyHome.loadTune(c)
        cur = c.getSharedPreferences("TonyPrefs", Context.MODE_PRIVATE).getString("voice_style", NATURAL) ?: NATURAL
    }

    fun set(c: Context, s: String) {
        cur = s
        c.getSharedPreferences("TonyPrefs", Context.MODE_PRIVATE).edit().putString("voice_style", s).apply()
    }

    fun current(): String = cur

    /** Gemini Live prebuilt voice for the current style. */
    fun liveVoice(): String = when (cur) { GIRL -> "Aoede"; BOY -> "Puck"; ROBOT -> "Algenib"; else -> "Charon" }

    fun prompt(): String = when (cur) {
        GIRL -> " | FINAL VOICE STYLE (overrides earlier style lines): speak in a soft, gentle, natural young female voice and manner, and use feminine Urdu grammar for yourself (بول رہی ہوں). "
        BOY -> " | FINAL VOICE STYLE (overrides earlier style lines): speak in a natural, plain young male voice and manner, with masculine Urdu grammar for yourself (بول رہا ہوں). "
        ROBOT -> " | FINAL VOICE STYLE (overrides earlier style lines): speak like a heavy robotic machine: flat, deep, monotone, mechanical, with short clipped pauses between phrases and no emotion at all. "
        else -> " | FINAL VOICE STYLE (overrides earlier style lines): speak in a completely natural, plain, warm, human-like Urdu voice at a comfortable steady pace, like a real person talking, with no theatrics. "
    }

    /** Android TextToSpeech (standard + offline). Cheap: only re-applies when the engine or style changed. */
    fun applyTts(t: TextToSpeech) {
        val key = cur + TonyHome.tuneKey()
        if (t === lastTts && lastApplied == key) return
        lastTts = t; lastApplied = key
        try {
            when (cur) {
                GIRL -> { t.setPitch(1.3f * TonyHome.pitchMul()); t.setSpeechRate(1.0f * TonyHome.rateMul()) }
                BOY -> { t.setPitch(0.9f * TonyHome.pitchMul()); t.setSpeechRate(0.98f * TonyHome.rateMul()) }
                ROBOT -> { t.setPitch(0.5f * TonyHome.pitchMul()); t.setSpeechRate(0.85f * TonyHome.rateMul()) }
                else -> { t.setPitch(1.0f * TonyHome.pitchMul()); t.setSpeechRate(0.97f * TonyHome.rateMul()) }
            }
            val want = if (cur == GIRL) "female" else if (cur == BOY || cur == ROBOT) "male" else ""
            if (want.isNotEmpty()) {
                val v = t.voices?.firstOrNull { x ->
                    (x.locale.language == "ur" || x.locale.language == "hi") && !x.features.contains("notInstalled") &&
                        (if (want == "female") x.name.lowercase().contains("female") else (x.name.lowercase().contains("male") && !x.name.lowercase().contains("female")))
                }
                if (v != null) t.voice = v
            }
        } catch (e: Exception) { }
    }

    private val VOICE = Regex("(آواز|awaz|awaaz|avaz|voice|आवाज)")
    private val ROBOTR = Regex("(روبوٹ|روبوٹک|robotic|robot|रोबोट|रोबोटिक)")
    private val GIRLR = Regex("(لڑکی|larki|\\bgirl\\b|female|लड़की|लडकी)")
    private val BOYR = Regex("(لڑکے|لڑکا|larke|larka|\\bboy\\b|\\bmale\\b|लड़के|लड़का|लडके)")
    private val NATR = Regex("(سادہ|سادی|نارمل|نیچرل|\\bsada\\b|\\bsadi\\b|normal|natural|सादा|साधारण|नॉर्मल|नैचुरल)")

    /** returns the style named in the sentence ("larki ki awaz mein bolo" etc.), or null */
    fun detect(texts: List<String>): String? {
        for (x in texts) {
            val t = x.lowercase().replace(Regex("[\\p{P}\\u200c\\u200d]"), " ")
            if (!VOICE.containsMatchIn(t)) continue
            if (ROBOTR.containsMatchIn(t)) return ROBOT
            if (GIRLR.containsMatchIn(t)) return GIRL
            if (BOYR.containsMatchIn(t)) return BOY
            if (NATR.containsMatchIn(t)) return NATURAL
        }
        return null
    }

    fun confirm(s: String): String = when (s) {
        GIRL -> "ٹھیک ہے، اب میں لڑکی کی آواز میں بولوں گی۔"
        BOY -> "ٹھیک ہے، اب میں لڑکے کی آواز میں بولوں گا۔"
        ROBOT -> "ٹھیک ہے۔ اب۔ میں۔ روبوٹک آواز میں۔ بولوں گا۔"
        else -> "ٹھیک ہے، اب میں سادہ اور قدرتی آواز میں بولوں گا۔"
    }

    /** Voice Style box for MainActivity: tap a choice to switch (same effect as the voice command). */
    fun buildBox(act: Activity): View {
        init(act)
        val box = LinearLayout(act)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(0, 40, 0, 20)
        val title = TextView(act)
        title.text = "🎙 Voice Style (آواز کا انداز)"
        title.textSize = 16f
        box.addView(title)
        val g = RadioGroup(act)
        val items = listOf(NATURAL to "سادہ / قدرتی (Natural)", GIRL to "لڑکی کی آواز (Girl)", BOY to "لڑکے کی آواز (Boy)", ROBOT to "روبوٹک آواز (Robot)")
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
