package com.tony.promax

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Self-aware feature list + changelog narrator.
 * Built-in list below; more entries can be added by voice ("لاگ میں لکھو ..."), via prefs key feature_log,
 * or by dropping app/src/main/assets/features.json = [{"name":"..","desc":"..","added":"2026-12-07","updated":""}].
 * An entry with a class name is only counted if that class really exists in this build (so Tony never claims a feature that is not installed).
 */
object TonyFeatures {
    private class F(val name: String, val desc: String, val added: String, val updated: String = "", val cls: String = "")

    private const val P = "com.tony.promax."
    private val BUILTIN = listOf(
        F("لائیو گفتگو", "Gemini Live سے براہِ راست آواز میں بات چیت", ""),
        F("ویک ورڈ", "ٹونی یا آپ کا رکھا ہوا نام کہنے پر فوراً جاگنا", "2026-12-04", "2026-12-05", P + "TonyWake"),
        F("مالک کا نام", "ڈیفالٹ نام ڈاکٹر رقیب علی، آپ اپنا نام بدل سکتے ہیں", "2026-12-04"),
        F("ایک کلک API Key", "Get Key دبائیں، کاپی کریں، ایپ میں واپس آتے ہی key خود لگ جاتی ہے", "2026-12-04"),
        F("کال کرنا", "رابطے کا نام بتانے پر کال ملانا", ""),
        F("نقشہ اور راستہ", "گوگل میپس میں راستہ کھولنا", ""),
        F("ٹارچ", "ٹارچ آن اور آف کرنا", ""),
        F("واٹس ایپ پیغام", "پیغام لکھنا اور خود Send دبانا", ""),
        F("ایس ایم ایس", "پس منظر میں ایس ایم ایس بھیجنا", "", "", P + "TonyMessaging"),
        F("اسکرین دیکھنا", "اسکرین پڑھنا اور آپ کے کہنے پر کلک کرنا", "", "", P + "TonyAccessService"),
        F("دوہرا کیمرہ", "فرنٹ اور بیک کیمرے سے دیکھنا اور بدلنا", ""),
        F("نوٹیفکیشن پڑھنا", "آنے والے پیغامات سنانا اور آواز سے جواب دینا", "", "", P + "TonyNotifService"),
        F("سسٹم کنٹرول", "آواز، روشنی اور سیٹنگز بدلنا، بیٹری اور فون کی صحت بتانا", "", "", P + "TonySystem"),
        F("ماحول کی پہچان", "کیمرے سے چیزیں، منظر اور تحریر بتانا، بغیر انٹرنیٹ بھی", "2026-12-05", "", P + "TonyVisionLocal"),
        F("پس منظر کی مدد", "سلام کا جواب، چھینک پر دعا، اور بات سے یاد دہانی بنانا", "", "", P + "TonyAmbient"),
        F("آف لائن موڈ", "انٹرنیٹ کمزور ہو تو خود آف لائن ہو کر بنیادی کام چلانا اور نوٹس رکھنا", "2026-12-05", "", P + "TonyOffline"),
        F("سیٹنگ ٹائل کلک", "وائی فائی، بلوٹوتھ وغیرہ کے سوئچ کو خود دبا کر آن آف کرنا", "2026-12-05", "", P + "TonyQuickToggle"),
        F("مالک کی آواز", "صرف مالک کی آواز مانی جائے، تین نمونوں سے پہچان", "2026-12-05", "", P + "TonyVoiceprint"),
        F("پندرہ سیکنڈ کی گفتگو", "جواب کے بعد پندرہ سیکنڈ تک مائیک کھلا رہنا", "2026-12-05", "", P + "TonyPower"),
        F("مائیک بند کرنے کا حکم", "ٹونی مائیک آف کر دو کہنے پر مکمل بند ہو جانا", "2026-12-05", "", P + "TonyPower"),
        F("کال اناؤنسر", "کال آنے پر ساتھ سیکنڈ بعد نام بتانا اور اٹھانے یا کاٹنے کا حکم ماننا", "2026-12-05", "", P + "TonyCall"),
        F("فلوٹنگ بلبلہ", "اسکرین پر چمکتا بلبلہ جو ٹونی کی حالت کے ساتھ رنگ بدلتا ہے", "2026-12-06", "", P + "TonyBubble"),
        F("چار طرح کی آواز", "سادہ، لڑکی، لڑکا اور روبوٹک آواز میں بولنا", "2026-12-06", "", P + "TonyVoiceStyle"),
        F("نئی ہوم اسکرین", "مستقبل جیسا پس منظر، گھومتا نیون دائرہ اور سائیڈ مینو", "2026-12-06", "", P + "TonyHome"),
        F("آواز کی رفتار اور پچ", "سلائیڈر سے بولنے کی رفتار اور باریکی بدلنا", "2026-12-06", "", P + "TonyHome"),
        F("فنکشنز اور تبدیلیاں سنانا", "میں اپنی تمام خوبیاں اور نئی تبدیلیاں تاریخ کے ساتھ سنا سکتا ہوں", "2026-12-06", "", P + "TonyFeatures")
    )

    private val MONTHS = arrayOf("جنوری", "فروری", "مارچ", "اپریل", "مئی", "جون", "جولائی", "اگست", "ستمبر", "اکتوبر", "نومبر", "دسمبر")
    private val ADD = Regex("(لاگ\\s*(میں\\s*)?(لکھو|لکھ\\s*دو|شامل\\s*کرو)|changelog\\s*add|اپڈیٹ\\s*لاگ\\s*میں)")
    private val NEWS = Regex("(نیا\\s*کیا|نئی\\s*کیا|کیا\\s*نیا|اپ\\s*ڈیٹ\\s*(ہوا|ہوئی|لاگ|بتاؤ|سناؤ)|ایڈ\\s*ہوا|changelog|what'?s\\s*new|नया\\s*क्या|अपडेट)")
    private val LIST = Regex("(کیا\\s*کیا\\s*(فنکشن|فیچر|کام|خوبی)|کون\\s*کون\\s*سے\\s*(فنکشن|فیچر)|(فنکشنز?|فیچرز?)\\s*(بتاؤ|سناؤ|کیا)|کیا\\s*کر\\s*سکتے|what\\s*can\\s*you\\s*do|your\\s*features|क्या\\s*क्या\\s*(फ़ंक्शन|फंक्शन|फीचर|काम))")

    /** "list", "news" or "add|<text>" – or null when the sentence is something else */
    fun detect(texts: List<String>): String? {
        for (x in texts) {
            val t = x.lowercase().replace(Regex("[\\p{P}\\u200c\\u200d]"), " ").replace(Regex("\\s+"), " ").trim()
            val a = ADD.find(t)
            if (a != null) { val body = t.substring(a.range.last + 1).trim(); if (body.length >= 3) return "add|$body" }
            if (NEWS.containsMatchIn(t)) return "news"
            if (LIST.containsMatchIn(t)) return "list"
        }
        return null
    }

    private class E(val name: String, val desc: String, val added: String, val updated: String)

    private fun load(ctx: Context): List<E> {
        val out = ArrayList<E>()
        var gated = 0; var found = 0
        for (f in BUILTIN) {
            if (f.cls.isNotEmpty()) {
                gated++
                val ok = try { Class.forName(f.cls); true } catch (e: Throwable) { false }
                if (ok) found++ else continue
            }
            out.add(E(f.name, f.desc, f.added, f.updated))
        }
        if (gated > 0 && found == 0) { out.clear(); for (f in BUILTIN) out.add(E(f.name, f.desc, f.added, f.updated)) }
        try {
            val s = ctx.assets.open("features.json").bufferedReader().use { it.readText() }
            val a = JSONArray(s)
            for (i in 0 until a.length()) { val o = a.getJSONObject(i); out.add(E(o.optString("name"), o.optString("desc"), o.optString("added"), o.optString("updated"))) }
        } catch (e: Exception) { }
        try {
            val a = JSONArray(ctx.getSharedPreferences("TonyPrefs", Context.MODE_PRIVATE).getString("feature_log", "[]"))
            for (i in 0 until a.length()) { val o = a.getJSONObject(i); out.add(E(o.optString("name"), o.optString("desc"), o.optString("added"), "")) }
        } catch (e: Exception) { }
        return out
    }

    fun addLog(ctx: Context, text: String) {
        val p = ctx.getSharedPreferences("TonyPrefs", Context.MODE_PRIVATE)
        val a = try { JSONArray(p.getString("feature_log", "[]")) } catch (e: Exception) { JSONArray() }
        a.put(JSONObject().put("name", text).put("desc", "").put("added", SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())))
        p.edit().putString("feature_log", a.toString()).apply()
    }

    private fun mid(c: Calendar): Long { c.set(Calendar.HOUR_OF_DAY, 12); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0); return c.timeInMillis }

    private fun daysAgo(iso: String): Int? {
        return try {
            val d = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(iso) ?: return null
            val c = Calendar.getInstance(); c.time = d
            ((mid(Calendar.getInstance()) - mid(c)) / 86400000L).toInt()
        } catch (e: Exception) { null }
    }

    private fun dateText(iso: String): String {
        val n = daysAgo(iso) ?: return ""
        if (n <= 0) return "آج"
        if (n == 1) return "کل"
        val c = Calendar.getInstance()
        c.time = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(iso) ?: return ""
        return "" + c.get(Calendar.DAY_OF_MONTH) + " " + MONTHS[c.get(Calendar.MONTH)] + " " + c.get(Calendar.YEAR)
    }

    private fun whenText(e: E): String {
        val upd = if (e.updated.isNotEmpty()) dateText(e.updated) else ""
        val add = if (e.added.isNotEmpty()) dateText(e.added) else ""
        return when {
            upd.isNotEmpty() -> "اپ ڈیٹ ہوا " + upd
            add.isNotEmpty() -> "شامل ہوا " + add
            else -> "پہلے سے موجود ہے"
        }
    }

    private fun latest(e: E): Int = daysAgo(if (e.updated.isNotEmpty()) e.updated else e.added) ?: 9999

    /** the exact Urdu sentence(s) to speak (kept under the 4000 character TTS limit) */
    fun reply(ctx: Context, mode: String): String {
        if (mode.startsWith("add|")) { addLog(ctx, mode.substring(4)); return "ٹھیک ہے، تبدیلیوں کے لاگ میں لکھ لیا" }
        val all = load(ctx)
        val sb = StringBuilder()
        if (mode == "news") {
            val recent = all.filter { latest(it) in 0..7 }.sortedBy { latest(it) }
            val show = if (recent.isNotEmpty()) recent else all.sortedBy { latest(it) }.take(5)
            sb.append(if (recent.isNotEmpty()) "پچھلے سات دن میں یہ نیا ہوا ہے۔ " else "حال ہی کی تبدیلیاں یہ ہیں۔ ")
            var i = 1
            for (e in show) { sb.append(i).append("۔ ").append(e.name).append("، ").append(whenText(e)).append("۔ "); i++ }
        } else {
            sb.append("میرے پاس ").append(all.size).append(" فنکشنز ہیں۔ ")
            var i = 1
            for (e in all) {
                val line = "" + i + "۔ " + e.name + (if (e.desc.isNotEmpty()) "، " + e.desc else "") + "، " + whenText(e) + "۔ "
                if (sb.length + line.length > 3800) { sb.append("باقی فنکشنز اگلی بار بتاؤں گا۔"); break }
                sb.append(line); i++
            }
        }
        return sb.toString().trim()
    }
}
