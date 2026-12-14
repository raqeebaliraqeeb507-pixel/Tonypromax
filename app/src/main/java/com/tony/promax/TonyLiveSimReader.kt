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
        val nowFmt = SimpleDateFormat("dd MMM yyyy (EEEE) hh:mm a", Locale.ENGLISH).format(Date())
        sb.append("Current Date/Time: $nowFmt. ")

        val sp = c.applicationContext.getSharedPreferences("TonySim", Context.MODE_PRIVATE)
        val savedInfo = sp.all.entries.joinToString(", ") { "${it.key}=${it.value}" }
        if (savedInfo.isNotEmpty()) sb.append("Saved Monitor Data: $savedInfo. ")

        val mobileRxMb = TrafficStats.getMobileRxBytes() / (1024 * 1024)
        val mobileTxMb = TrafficStats.getMobileTxBytes() / (1024 * 1024)
        if (mobileRxMb >= 0) sb.append("Mobile Data Used Since Phone Boot: ${mobileRxMb + mobileTxMb} MB. ")

        if (c.checkSelfPermission(Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) {
            sb.append("SMS Permission is NOT granted yet—tell user to allow SMS permission in App Info so Tony can read package SMS.")
            return sb.toString()
        }

        try {
            val uri = Uri.parse("content://sms/inbox")
            val cursor = c.contentResolver.query(uri, arrayOf("address", "body", "date"), null, null, "date DESC")
            var count = 0
            val fmt = SimpleDateFormat("dd MMM yyyy (EEEE) hh:mm a", Locale.ENGLISH)
            cursor?.use { cur ->
                while (cur.moveToNext() && count < 60) {
                    val addr = (cur.getString(0) ?: "").lowercase()
                    val body = cur.getString(1) ?: ""
                    val dt = cur.getLong(2)
                    val low = body.lowercase()
                    val isTelecom = addr.any { it.isLetter() } || addr.length <= 6
                    val isPkgOrBal = low.contains("mb") || low.contains("gb") || low.contains("package") ||
                        low.contains("offer") || low.contains("subscribed") || low.contains("activated") ||
                        low.contains("remaining") || low.contains("left") || low.contains("consumed") ||
                        low.contains("balance") || low.contains("rs.") || low.contains("valid") ||
                        low.contains("expire") || low.contains("پیکج") || low.contains("ایم بی") || low.contains("جی بی") || low.contains("بیلنس")
                    if (isTelecom && isPkgOrBal) {
                        sb.append("SMS [${fmt.format(Date(dt))}] from ${cur.getString(0)}: ${body.replace("\n", " ")} | ")
                        count++
                        if (count >= 7) break
                    }
                }
            }
            if (count == 0) sb.append("No recent package or balance SMS found in inbox.")
        } catch (e: Exception) {
            sb.append("SMS read error: ${e.message}")
        }
        return sb.toString()
    }
}
