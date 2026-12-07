package com.tony.promax

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

object TonyVoiceStyle {
    // Gemini Live کی سب سے قدرتی، جوان اور دلکش آوازیں: Aoede (خاتون) یا Puck (مردانہ)
    private const val PREF_VOICE = "live_voice_name"

    fun liveVoice(): String = "Aoede"

    fun prompt(): String =
        " | VOICE & TONE: Speak in a natural, youthful, warm, crystal-clear and energetic Urdu voice. " +
        "Respond immediately without hesitation in 1-2 crisp, friendly sentences."

    fun detect(texts: List<String>): String? {
        for (t in texts) {
            if (t.contains("مردانہ آواز") || t.contains("لڑکے کی آواز") || t.contains("male voice")) return "Puck"
            if (t.contains("مائرہ") || t.contains("لڑکی کی آواز") || t.contains("female voice")) return "Aoede"
        }
        return null
    }

    fun set(c: Context, v: String) {
        c.getSharedPreferences("TonyPrefs", Context.MODE_PRIVATE).edit().putString(PREF_VOICE, v).apply()
    }

    fun confirm(v: String): String = "آواز تبدیل کر دی گئی ہے۔"

    fun applyTts(tts: TextToSpeech) {
        try {
            // قدرتی جوان پچ اور صاف رفتار (بھاری یا سست آواز نہیں)
            tts.setPitch(1.04f)
            tts.setSpeechRate(1.02f)
            val voices = tts.voices ?: return
            val best = voices.filter { v ->
                (v.locale.language == "ur" || v.locale.language == "hi") && !v.features.contains("notInstalled")
            }.maxByOrNull { v ->
                var sc = v.quality
                if (v.locale.language == "ur") sc += 150
                if (!v.isNetworkConnectionRequired) sc += 50
                val n = v.name.lowercase(Locale.ROOT)
                if (n.contains("female") || n.contains("wavenet") || n.contains("neural")) sc += 80
                sc
            }
            if (best != null) tts.voice = best
        } catch (e: Exception) { }
    }
}
