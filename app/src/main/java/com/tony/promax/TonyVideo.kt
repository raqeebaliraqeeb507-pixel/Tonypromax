package com.tony.promax

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore

/**
 * Gallery videos -> TikTok (share sheet straight into the TikTok app) and opening a video editor app/site.
 * The editing itself is done by Tony with his screen tools inside the editor; the editor's Export saves into the gallery.
 */
object TonyVideo {
    private val TIKTOK = arrayOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill", "com.zhiliaoapp.musically.go")
    private val EDITORS = linkedMapOf(
        "capcut" to "com.lemon.lvoverseas", "inshot" to "com.camerasideas.instashot",
        "vn" to "com.frontrow.vlog", "kinemaster" to "com.nexstreaming.app.kinemasterfree"
    )
    private class V(val name: String, val sec: Long, val uri: Uri)

    private fun perm() = if (Build.VERSION.SDK_INT >= 33) "android.permission.READ_MEDIA_VIDEO" else "android.permission.READ_EXTERNAL_STORAGE"
    private fun installed(c: Context, pkg: String) = try { c.packageManager.getPackageInfo(pkg, 0); true } catch (e: Exception) { false }
    private const val NEED_PERM = "NEED: گیلری کی اجازت کی چھوٹی کھڑکی کھول دی ہے، صارف Allow دبائے پھر دوبارہ کہے۔"

    private fun load(c: Context, q: String, limit: Int): List<V> {
        val out = ArrayList<V>()
        val sel = if (q.isBlank()) null else MediaStore.Video.Media.DISPLAY_NAME + " LIKE ?"
        val args = if (q.isBlank()) null else arrayOf("%" + q + "%")
        val proj = arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.DURATION)
        try {
            c.contentResolver.query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, proj, sel, args, MediaStore.Video.Media.DATE_ADDED + " DESC")?.use { cur ->
                while (cur.moveToNext() && out.size < limit) {
                    val id = cur.getLong(0)
                    out.add(V(cur.getString(1) ?: "video", cur.getLong(2) / 1000, Uri.withAppendedPath(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id.toString())))
                }
            }
        } catch (e: Exception) { }
        return out
    }

    private fun isFilter(q: String) = q.isBlank() || Regex("(?i)(latest|last|new|recent|آخری|نئی|سب سے نئی)").containsMatchIn(q)

    fun list(c: Context, query: String): String {
        if (TonyAuto.askPerms(c, arrayOf(perm()))) return NEED_PERM
        val l = load(c, if (isFilter(query)) "" else query, 8)
        if (l.isEmpty()) return "EMPTY: گیلری میں کوئی ویڈیو نہیں ملی"
        return "OK: " + l.mapIndexed { i, v -> "${i + 1}) ${v.name} (${v.sec} سیکنڈ)" }.joinToString("، ")
    }

    fun post(c: Context, video: String, caption: String): String {
        if (TonyAuto.askPerms(c, arrayOf(perm()))) return NEED_PERM
        val q = video.trim()
        val l = load(c, if (isFilter(q) || q.all { it.isDigit() }) "" else q, 8)
        if (l.isEmpty()) return "NOT_FOUND: ایسی ویڈیو گیلری میں نہیں ملی"
        val idx = if (q.isNotEmpty() && q.all { it.isDigit() }) (q.toInt() - 1).coerceIn(0, l.size - 1) else 0
        val v = l[idx]
        fun mk(): Intent = Intent(Intent.ACTION_SEND).setType("video/*").putExtra(Intent.EXTRA_STREAM, v.uri)
            .putExtra(Intent.EXTRA_TEXT, caption).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        for (p in TIKTOK) {
            if (!installed(c, p)) continue
            try { c.startActivity(mk().setPackage(p)); return "OK: ${v.name} ٹک ٹاک میں کھول دی۔ صارف سے کہیں کیپشن دیکھ کر Post دبا دے۔" } catch (e: Exception) { }
        }
        return try {
            c.startActivity(Intent.createChooser(mk(), "TikTok").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "OK: ٹک ٹاک نہیں ملی، شیئر کی فہرست کھول دی ہے۔ صارف خود ٹک ٹاک چنے۔"
        } catch (e: Exception) { "ERROR: ویڈیو شیئر نہیں ہو سکی" }
    }

    fun openEditor(c: Context, which: String): String {
        val w = which.trim().lowercase()
        val have = EDITORS.filter { installed(c, it.value) }
        val pick = have.entries.firstOrNull { w.isNotEmpty() && (w.contains(it.key) || it.key.contains(w)) } ?: have.entries.firstOrNull()
        if (pick != null) {
            val i = c.packageManager.getLaunchIntentForPackage(pick.value)
            if (i != null) {
                try { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return "OK: ${pick.key} کھول دی۔ اب اسکرین ٹولز سے ایڈیٹ کریں، آخر میں Export دبائیں تاکہ ویڈیو گیلری میں محفوظ ہو۔" } catch (e: Exception) { }
            }
        }
        return try {
            c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.capcut.com/editor")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "OK: فون میں ایڈیٹر ایپ نہیں ملی، ویب ایڈیٹر کھول دیا۔ ویب سے محفوظ کی گئی ویڈیو ڈاؤن لوڈز میں آتی ہے، گیلری میں نہیں۔"
        } catch (e: Exception) { "ERROR: ایڈیٹر نہیں کھل سکا" }
    }
}
