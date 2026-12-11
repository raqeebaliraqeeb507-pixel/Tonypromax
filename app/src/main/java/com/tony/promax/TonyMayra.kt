package com.tony.promax

import android.content.Context
import android.speech.tts.TextToSpeech
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import java.util.Locale

object TonyMayra {
    private const val PREFS = "TonyPrefs"
    private const val K_OFFLINE = "offline_tts_voice"
    private const val K_LIVE = "live_mayra_on"

    @Volatile private var offlineMode = "default"
    @Volatile private var liveOn = false

    private fun sp(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun init(c: Context) {
        val s = sp(c)
        offlineMode = s.getString(K_OFFLINE, "default") ?: "default"
        liveOn = s.getBoolean(K_LIVE, false)
    }

    fun setOffline(c: Context, mode: String) {
        offlineMode = mode
        sp(c).edit().putString(K_OFFLINE, mode).apply()
    }

    fun setLive(c: Context, enable: Boolean) {
        liveOn = enable
        sp(c).edit().putBoolean(K_LIVE, enable).apply()
    }

    fun liveVoice(): String =
        if (!TonySweet.active() && liveOn) "Leda" else TonySweet.liveVoice()

    fun prompt(): String {
        if (TonySweet.active()) return TonySweet.prompt()
        if (!liveOn) return ""
        return " | VOICE STYLE: speak in a light, gentle, polite young female voice in natural everyday Urdu, 1 to 2 short sentences, warm and unhurried, using feminine grammar (بول رہی ہوں). "
    }

    fun applyTts(t: TextToSpeech) {
        TonySweet.applyTts(t)
        if (offlineMode == "default") { TonySweet.applyTts(t); return }
        try {
            val wantMale = offlineMode == "male"
            t.setPitch(if (wantMale) 0.95f else 1.18f)
            t.setSpeechRate(if (wantMale) 1.00f else 0.96f)
            val voices = t.voices ?: return
            val best = voices.filter { v ->
                (v.locale.language == "ur" || v.locale.language == "hi") &&
                    !v.features.contains("notInstalled")
            }.maxByOrNull { v ->
                var sc = v.quality
                if (v.locale.language == "ur") sc += 150
                if (!v.isNetworkConnectionRequired) sc += 50
                val n = v.name.lowercase(Locale.ROOT)
                if (wantMale) {
                    if (n.contains("male") && !n.contains("female")) sc += 80
                } else {
                    if (n.contains("female")) sc += 80
                }
                sc
            }
            if (best != null) t.voice = best
        } catch (_: Exception) { }
    }

    fun buildOfflineBox(c: Context): View {
        init(c)
        val root = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        val panel = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(24, 6, 8, 10)
        }
        val header = TextView(c).apply {
            text = "▸ آف لائن وائس (مائرہ / ٹونی ککڑ)"
            textSize = 15f
            setPadding(8, 16, 8, 16)
            setOnClickListener {
                val show = panel.visibility != View.VISIBLE
                panel.visibility = if (show) View.VISIBLE else View.GONE
                text = if (show) "▾ آف لائن وائس (مائرہ / ٹونی ککڑ)" else "▸ آف لائن وائس (مائرہ / ٹونی ککڑ)"
            }
        }
        val rg = RadioGroup(c)
        val items = listOf("default" to "ڈیفالٹ", "mayra" to "مائرہ", "male" to "ٹونی ککڑ (مردانہ)")
        items.forEach { (id, label) ->
            val rb = RadioButton(c).apply {
                text = label
                isChecked = offlineMode == id
                setOnClickListener {
                    setOffline(c, id)
                    android.widget.Toast.makeText(c, "آف لائن آواز منتخب: " + label, android.widget.Toast.LENGTH_SHORT).show()
                }
            }
            rg.addView(rb)
        }
        panel.addView(rg)
        root.addView(header)
        root.addView(panel)
        return root
    }

    fun buildLiveChartBox(c: Context): View {
        init(c)
        val root = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        val panel = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(24, 6, 8, 10)
        }
        val header = TextView(c).apply {
            text = "▸ لائیو چارٹ"
            textSize = 15f
            setPadding(8, 16, 8, 16)
            setOnClickListener {
                val show = panel.visibility != View.VISIBLE
                panel.visibility = if (show) View.VISIBLE else View.GONE
                text = if (show) "▾ لائیو چارٹ" else "▸ لائیو چارٹ"
            }
        }
        val cb = CheckBox(c).apply {
            text = "مائرہ انداز (Leda)"
            isChecked = liveOn
            setOnCheckedChangeListener { _, checked -> setLive(c, checked) }
        }
        panel.addView(cb)
        root.addView(header)
        root.addView(panel)
        return root
    }
}
