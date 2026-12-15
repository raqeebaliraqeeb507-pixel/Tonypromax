package com.tony.promax

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri

object TonyLiveSimReader {
    fun readPackageAndBalance(c: Context): String {
        return try {
            if (c.checkSelfPermission(Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) {
                return "سر، سم پیکج اور ایم بیز چیک کرنے کے لیے پہلے ایس ایم ایس پڑھنے کی اجازت دیں۔"
            }
            val cur = c.contentResolver.query(Uri.parse("content://sms/inbox"), arrayOf("address", "body"), null, null, "date DESC LIMIT 40")
                ?: return "سر، ایس ایم ایس ان باکس تک رسائی نہیں ہو سکی۔"
            val hits = ArrayList<String>()
            cur.use {
                while (it.moveToNext()) {
                    val addr = (it.getString(0) ?: "").lowercase()
                    val body = (it.getString(1) ?: "").replace("\n", " ").trim()
                    val low = body.lowercase()
                    if (low.contains("bank") || low.contains("hbl") || low.contains("meezan") || low.contains("ubl") || low.contains("otp")) continue
                    val isSim = addr.any { ch -> ch.isDigit() } || addr.contains("jazz") || addr.contains("zong") || addr.contains("telenor") || addr.contains("ufone") || addr.contains("scom")
                    val hasPkg = low.contains("mb") || low.contains("gb") || low.contains("data") || low.contains("package") || low.contains("offer") || low.contains("bundle") || low.contains("balance") || low.contains("rs.") || low.contains("valid") || low.contains("expire")
                    if (isSim && hasPkg && body.length > 10) {
                        hits.add(body.take(200))
                        if (hits.size >= 3) break
                    }
                }
            }
            if (hits.isEmpty()) "سر، ان باکس میں سم کمپنی کا کوئی حالیہ پیکج یا ایم بیز والا میسج نہیں ملا۔"
            else "سم کے تازہ میسجز کی تفصیل: " + hits.joinToString(" || ")
        } catch (_: Exception) {
            "سر، پیکج چیک کرتے وقت عارضی رکاوٹ آئی ہے، ایس ایم ایس اجازت چیک کریں۔"
        }
    }
}
