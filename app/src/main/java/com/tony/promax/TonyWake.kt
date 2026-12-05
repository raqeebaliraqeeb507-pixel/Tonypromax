package com.tony.promax

/** Custom wake-name matching. Compares by a consonant "skeleton" so Ahmed == احمد == अहमद and Tony == ٹونی. */
object TonyWake {
    private val DEFAULT = "tony|toni|tonny|ٹونی|ٹوني|ٹانی|ٹونے|ٹنی|टोनी|टॉनी|टोणी"
    private val MAP: Map<Char, String> = mapOf(
        'ب' to "b", 'پ' to "p", 'ت' to "t", 'ٹ' to "t", 'ث' to "s", 'ج' to "j", 'چ' to "c", 'ح' to "h", 'خ' to "k",
        'د' to "d", 'ڈ' to "d", 'ذ' to "s", 'ر' to "r", 'ڑ' to "r", 'ز' to "s", 'ژ' to "s", 'س' to "s", 'ش' to "s",
        'ص' to "s", 'ض' to "s", 'ط' to "t", 'ظ' to "s", 'غ' to "g", 'ف' to "f", 'ق' to "k", 'ک' to "k", 'ك' to "k",
        'گ' to "g", 'ل' to "l", 'م' to "m", 'ن' to "n", 'ں' to "n", 'ہ' to "h", 'ه' to "h", 'ۃ' to "h",
        'क' to "k", 'ख' to "k", 'ग' to "g", 'घ' to "g", 'च' to "c", 'छ' to "c", 'ज' to "j", 'झ' to "j",
        'ट' to "t", 'ठ' to "t", 'त' to "t", 'थ' to "t", 'ड' to "d", 'ढ' to "d", 'द' to "d", 'ध' to "d",
        'न' to "n", 'ण' to "n", 'प' to "p", 'फ' to "f", 'ब' to "b", 'भ' to "b", 'म' to "m", 'र' to "r",
        'ल' to "l", 'श' to "s", 'ष' to "s", 'स' to "s", 'ह' to "h"
    )

    fun skel(s0: String): String {
        val s = s0.lowercase()
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            val n = if (i + 1 < s.length) s[i + 1] else ' '
            var out = ""
            var step = 1
            if (c in 'a'..'z') {
                if (n == 'h' && (c == 'c' || c == 's' || c == 'k' || c == 'g' || c == 't' || c == 'd')) {
                    out = if (c == 'c') "c" else c.toString(); step = 2
                } else if (n == 'h' && c == 'p') { out = "f"; step = 2 }
                else if (c in "aeiouyvw") out = ""
                else if (c == 'q' || c == 'c') out = "k"
                else if (c == 'z') out = "s"
                else if (c == 'x') out = "ks"
                else out = c.toString()
            } else {
                out = MAP[c] ?: ""
            }
            if (out.isNotEmpty() && !(sb.isNotEmpty() && sb.last() == out.last() && out.length == 1)) sb.append(out)
            i += step
        }
        return sb.toString()
    }

    fun find(t: String, raw: String): MatchResult? {
        val lead = "(?<![\\p{L}])"
        val tail = "(?![\\p{L}])"
        val r = if (raw.length < 2) "Tony" else raw
        if (raw.length < 2) Regex(lead + "(" + DEFAULT + ")" + tail, RegexOption.IGNORE_CASE).find(t)?.let { return it }
        else Regex(lead + "(" + Regex.escape(r) + ")" + tail, RegexOption.IGNORE_CASE).find(t)?.let { return it }
        val sk = skel(r)
        if (sk.length < 2) return null
        for (w in t.split(Regex("[^\\p{L}\\p{M}]+"))) {
            if (w.length >= 2 && skel(w) == sk) {
                Regex(lead + Regex.escape(w) + tail).find(t)?.let { return it }
            }
        }
        return null
    }
}
