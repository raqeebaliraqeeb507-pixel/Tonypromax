package com.tony.promax

import android.content.Context

/** "Assistant ON" state (the START TONY button turns it on) + exact voice shutdown phrase detection ("<name> mic off kar do"). */
object TonyPower {
    const val MSG = "ٹھیک ہے سر، میں مکمل بند ہو رہا ہوں۔ دوبارہ چلانے کے لیے ایپ میں جا کر اسسٹنٹ آن کر لیجیے گا۔"

    private fun prefs(c: Context) = c.getSharedPreferences("TonyPrefs", Context.MODE_PRIVATE)
    fun isOn(c: Context): Boolean = prefs(c).getBoolean("assistant_on", false)
    fun setOn(c: Context, on: Boolean) { prefs(c).edit().putBoolean("assistant_on", on).apply() }

    private val MIC = Regex("(\\bmic\\b|\\bmike\\b|microphone|مائیک|مائک|مایک|माइक|माईक|मायक)")
    private val OFF = Regex("(\\boff\\b|آف|اوف|ऑफ|ऑफ़|बंद|بند)")
    private val DO = Regex("(کر\\s*دو|کردو|کر\\s*دیں|کر\\s*دیجیے|کر\\s*دیجئے|\\bkar\\s*do\\b|\\bkardo\\b|कर\\s*दो|करदो|कर\\s*दीजिए)")

    /** All four parts must be in one utterance: wake name + mic + off + kar do. */
    fun isShutdownCommand(c: Context, texts: List<String>): Boolean {
        val raw = prefs(c).getString("wake_name", "")?.trim().orEmpty()
        for (x in texts) {
            val t = x.lowercase().replace(Regex("[\\p{P}\\u200c\\u200d]"), " ").replace(Regex("\\s+"), " ").trim()
            if (t.length < 8) continue
            if (MIC.containsMatchIn(t) && OFF.containsMatchIn(t) && DO.containsMatchIn(t) && TonyWake.find(t, raw) != null) return true
        }
        return false
    }
}
