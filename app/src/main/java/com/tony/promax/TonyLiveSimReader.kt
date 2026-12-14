package com.tony.promax

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.net.TrafficStats
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object TonyLiveSimReader {
    fun getReport(c: Context): String {
        val sb = StringBuilder()
        val sp = c.applicationContext.getSharedPreferences("TonySim", Context.MODE_PRIVATE)
        val savedInfo = sp.all.entries.joinToString(", ") { "${it.key}=${it.value}" }
        if (savedInfo.isNotEmpty()) sb.append("Saved Monitor Data: $savedInfo. ")

        val mobileRxMb = TrafficStats.getMobileRxBytes() / (1024 * 1024)
        val mobileTxMb = TrafficStats.getMobileTxBytes() / (1024 * 1024)
        if (mobileRxMb >= 0) sb.append("Phone Mobile Data Used Since Boot: ${mobileRxMb + mobileTxMb} MB. ")

        if (c.checkSelfPermission(Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) {
            sb.append("SMS Permission not granted yet—ask user to allow SMS permission in App Info.")
            return sb.toString()
        }

        try {
            val uri = Uri.parse("content://sms/inbox")
            val cursor = c.contentResolver.query(uri, arrayOf("address", "body", "date"), null, null, "date DESC")
            var count = 0
            val fmt = SimpleDateFormat("dd MMM yyyy hh:mm a", Locale.ENGLISH)
            cursor?.use { cur ->
                while (cur.moveToNext() && count < 40) {
                    val addr = (cur.getString(0) ?: "").lowercase()
                    val body = cur.getString(1) ?: ""
                    val dt = cur.getLong(2)
                    val low = body.lowercase()
                    val isTelecom = addr.any { it.isLetter() } || addr.length <= 6
                    val isPkgOrBal = low.contains("mb") || low.contains("gb") || low.contains("package") ||
                        low.contains("offer") || low.contains("subscribed") || low.contains("activated") ||
                        low.contains("balance") || low.contains("rs.") || low.contains("valid") ||
                        low.contains("expire") || low.contains("پیکج") || low.contains("ایم بی") || low.contains("جی بی") || low.contains("بیلنس")
                    if (isTelecom && isPkgOrBal) {
                        sb.append("SMS [${fmt.format(Date(dt))}] from ${cur.getString(0)}: ${body.replace("
", " ")} | ")
                        count++
                        if (count >= 5) break
                    }
                }
            }
            if (count == 0) sb.append("No recent package/balance SMS found in inbox.")
        } catch (e: Exception) {
            sb.append("SMS read error: ${e.message}")
        }
        return sb.toString()
    }
}
