package com.tony.promax

import android.content.Context
import android.graphics.Color
import android.speech.tts.TextToSpeech
import android.view.View
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import java.util.Locale

object TonyVoiceStyle {

    fun autoSelectByName(c: Context, rawName: String): Boolean {
        val n = rawName.trim().lowercase()
        if (n.isEmpty()) return false
        val femaleList = listOf(
            "مائرہ", "myra", "maira", "علینہ", "alina", "aleena", "آمنہ", "amna", "amina",
            "سارہ", "sara", "sarah", "فاطمہ", "fatima", "عائشہ", "ayesha", "aisha",
            "زینب", "zainab", "مریم", "maryam", "mariam", "اقرا", "iqra", "حنا", "hina",
            "ندا", "nida", "ثنا", "sana", "کومل", "komal", "انعم", "anam", "نور", "noor",
            "ایمان", "iman", "eman", "خدیجہ", "khadija", "رابعہ", "rabia", "مہک", "mehak",
            "سدرہ", "sidra", "صبا", "saba", "اریبہ", "areeba", "لائبہ", "laiba", "جویریہ", "javeria"
        )
        val maleExceptions = listOf("حمزہ", "hamza", "طلحہ", "talha", "اسامہ", "usama", "حذیفہ", "huzaifa", "موسی", "musa", "عیسی", "isa", "مصطفی", "mustafa", "مرتضی", "murtaza")
        val isFemale = femaleList.any { n.contains(it) } ||
            (!maleExceptions.any { n.contains(it) } && (n.endsWith("ہ") || n.endsWith("ا") || n.endsWith("ی") || n.endsWith("a") || n.endsWith("i")))
        val targetVoice = if (isFemale) "Leda" else "Puck"
        set(c, targetVoice)
        return isFemale
    }

    private const val PREF_VOICE = "live_voice_name"
    private var currentVoice = "Leda"

    fun init(c: Context) {
        currentVoice = c.getSharedPreferences("TonyPrefs", Context.MODE_PRIVATE)
            .getString(PREF_VOICE, "Leda") ?: "Leda"
    }

    fun liveVoice(): String = currentVoice

    fun prompt(): String = if (currentVoice == "Leda" || currentVoice == "Aoede" || currentVoice == "Zephyr")
        " | ULTRA-NATURAL MYRA VOICE (OVERRIDES ALL ROBOTIC TONES): You are speaking in a very sweet, soft, youthful, slightly high-pitched, lively and charming Pakistani girl voice like viral TikTok assistant Myra. Speak natural, conversational everyday Urdu with genuine human emotion—warmth, gentle smile in your voice, playful lightness when joking, soft care and empathy when the user is sad or tired, and lively excitement ('جی سر!', 'ارے واہ!', 'ابھی کر دیتی ہوں نا!'). Strictly use feminine Urdu grammar (کر رہی ہوں، بتاتی ہوں، سن رہی ہوں). Never sound like a newsreader or robot."
    else
        " | VOICE & TONE: Speak in a natural, confident, warm and energetic male Urdu voice using masculine grammar (کر رہا ہوں، بتاتا ہوں). Respond immediately in 1-2 crisp sentences."

    fun detect(texts: List<String>): String? {
        for (t in texts) {
            if (t.contains("مردانہ آواز") || t.contains("لڑکے کی آواز") || t.contains("male voice")) return "Puck"
            if (t.contains("مائرہ") || t.contains("لڑکی کی آواز") || t.contains("female voice")) return "Leda"
        }
        return null
    }

    fun set(c: Context, v: String) {
        currentVoice = v
        c.getSharedPreferences("TonyPrefs", Context.MODE_PRIVATE).edit().putString(PREF_VOICE, v).apply()
    }

    fun confirm(v: String): String = "آواز تبدیل کر دی گئی ہے۔"

    fun buildBox(c: Context): View {
        init(c)
        val box = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 16, 16, 16)
        }
        val title = TextView(c).apply {
            text = "🎙 آواز کا انتخاب (AI Voice)"
            textSize = 16f
            setTextColor(Color.WHITE)
        }
        box.addView(title)

        val options = listOf(
            "Aoede" to "مائرہ (نرم اور جوان آواز)",
            "Kore" to "کورے (صاف اور پرسکون آواز)",
            "Puck" to "پک (جوان مردانہ آواز)",
            "Charon" to "کیرون (گہری جاروس آواز)"
        )

        val rg = RadioGroup(c)
        for ((idName, label) in options) {
            val rb = RadioButton(c).apply {
                text = label
                setTextColor(Color.WHITE)
                isChecked = (currentVoice == idName)
                setOnClickListener { set(c, idName) }
            }
            rg.addView(rb)
        }
        box.addView(rg)
        return box
    }

    fun applyTts(tts: TextToSpeech) {
        try {
            val isMale = currentVoice == "Puck" || currentVoice == "Charon"
            tts.setPitch(if (isMale) 0.96f else 1.04f)
            tts.setSpeechRate(1.02f)
            val voices = tts.voices ?: return
            val best = voices.filter { v ->
                (v.locale.language == "ur" || v.locale.language == "hi") && !v.features.contains("notInstalled")
            }.maxByOrNull { v ->
                var sc = v.quality
                if (v.locale.language == "ur") sc += 150
                if (!v.isNetworkConnectionRequired) sc += 50
                val n = v.name.lowercase(Locale.ROOT)
                if (isMale) {
                    if (n.contains("male") && !n.contains("female")) sc += 80
                } else {
                    if (n.contains("female")) sc += 80
                }
                sc
            }
            if (best != null) tts.voice = best
        } catch (e: Exception) { }
    }
}
