package com.tony.promax

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** Builds the YOUR TOOLS block of the Live prompt from the tool list that is really sent, so Tony always knows what he can do. */
object TonyCaps {
    private fun walk(v: Any?, out: MutableList<Pair<String, String>>) {
        when (v) {
            is JSONArray -> for (i in 0 until v.length()) walk(v.opt(i), out)
            is JSONObject -> {
                val n = v.optString("name", "")
                if (n.isNotEmpty() && v.has("description")) out.add(n to v.optString("description", ""))
                val ks = v.keys()
                while (ks.hasNext()) { val k = ks.next(); if (k != "parameters") walk(v.opt(k), out) }
            }
        }
    }

    fun block(tools: Any?): String {
        return try {
            val parsed: Any? = if (tools is JSONArray || tools is JSONObject) tools else JSONTokener(tools.toString()).nextValue()
            val l = ArrayList<Pair<String, String>>()
            walk(parsed, l)
            if (l.isEmpty()) return ""
            val sb = StringBuilder(" | YOUR TOOLS RIGHT NOW (they exist in this very session; if the user asks for any of them call the tool at once and never say you cannot): ")
            for ((n, d) in l) {
                val line = n + " = " + d.replace("\"", "'").replace("\n", " ").take(110) + "; "
                if (sb.length + line.length > 4200) break
                sb.append(line)
            }
            sb.append("RULES: a task that matches a tool above is something you CAN do, so say yes and do it. If the tool answers NEED, say yes you can and give, in one short Urdu sentence, the single thing that must be switched on first, then offer to guide him. Never say I cannot or I am restricted for anything in this list. ")
            sb.toString()
        } catch (e: Exception) { "" }
    }
}
