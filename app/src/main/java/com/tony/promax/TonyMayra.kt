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

    private var lastAppliedMode = ""
    fun applyTts(t: TextToSpeech) {
        try {
            val wantMale = offlineMode == "male"
            t.setPitch(if (wantMale) 0.88f else 1.26f)
            t.setSpeechRate(if (wantMale) 0.98f else 1.04f)
            if (lastAppliedMode == offlineMode) return
            lastAppliedMode = offlineMode
            val voices = t.voices ?: return
            val pool = voices.filter { v ->
                (v.locale.language == "ur" || v.locale.language == "hi") &&
                    !v.features.contains("notInstalled") &&
                    !v.isNetworkConnectionRequired
            }
            val best = pool.maxByOrNull { v ->
                var sc = v.quality
                val n = v.name.lowercase(Locale.ROOT)
                if (wantMale) {
                    if (n.contains("female") || n.contains("urf") || n.contains("hia") || n.contains("hic")) sc -= 5000
                    if ((n.contains("male") && !n.contains("female")) || n.contains("urm") || n.contains("hie") || n.contains("hid")) sc += 1000
                } else {
                    if (v.locale.language == "ur") sc += 120
                    if (n.contains("female") || n.contains("urf") || n.contains("hia") || n.contains("hic")) sc += 500
                    if ((n.contains("male") && !n.contains("female")) || n.contains("urm") || n.contains("hie") || n.contains("hid")) sc -= 5000
                }
                sc
            }
            if (best != null) {
                try { t.voice = best } catch (_: Exception) { t.setLanguage(Locale("ur", "PK")) }
            }
        } catch (_: Exception) {
            try { t.setLanguage(Locale("ur", "PK")) } catch (_: Exception) { }
        }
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
            text = "▸ آف لائن وائس (شوخ مائرہ / مردانہ)"
            textSize = 15f
            setPadding(8, 16, 8, 16)
            setOnClickListener {
                val show = panel.visibility != View.VISIBLE
                panel.visibility = if (show) View.VISIBLE else View.GONE
                text = if (show) "▾ آف لائن وائس (شوخ مائرہ / مردانہ)" else "▸ آف لائن وائس (شوخ مائرہ / مردانہ)"
            }
        }
        val rg = RadioGroup(c)
        val items = listOf("mayra" to "شوخ مائرہ (خواتین آواز)", "male" to "مردانہ آواز")
        items.forEach { (id, label) ->
            val rb = RadioButton(c).apply {
                text = label
                isChecked = offlineMode == id
                setOnClickListener {
                    lastAppliedMode = ""; setOffline(c, id)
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
