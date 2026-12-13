package com.tony.promax

import android.content.Context
import org.json.JSONArray

object TonyLiveRollingMemory {
    private const val PREF = "TonyLiveRollMem"
    private const val KEY = "last12_lines"
    private const val MAX_LINES = 12
    private val currentLines = ArrayList<String>()
    private var lastTouchAt = 0L

    fun touchSpeech() {
        lastTouchAt = System.currentTimeMillis()
    }

    fun isRecentlySpeaking(windowMs: Long = 12000L): Boolean =
        System.currentTimeMillis() - lastTouchAt < windowMs

    @Synchronized
    fun record(c: Context, role: String, text: String) {
        val clean = text.replace("\n", " ").trim()
        if (clean.length < 2) return
        val entry = "$role: $clean"
        if (currentLines.isNotEmpty() && currentLines.last().startsWith("$role: ")) {
            val prev = currentLines.removeAt(currentLines.size - 1)
            val merged = (prev + " " + clean).takeLast(240)
            currentLines.add(merged)
        } else {
            currentLines.add(entry.take(240))
        }
        while (currentLines.size > MAX_LINES) currentLines.removeAt(0)
        val arr = JSONArray()
        for (l in currentLines) arr.put(l)
        c.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putString(KEY, arr.toString()).apply()
    }

    @Synchronized
    fun consumeAndClear(c: Context): String {
        val sp = c.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val raw = sp.getString(KEY, "") ?: ""
        sp.edit().remove(KEY).apply()
        currentLines.clear()
        if (raw.isEmpty()) return ""
        return try {
            val arr = JSONArray(raw)
            val list = ArrayList<String>()
            for (i in 0 until arr.length()) list.add(arr.getString(i))
            if (list.isEmpty()) "" else list.joinToString(" | ")
        } catch (_: Exception) { "" }
    }
}
