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
        if (savedInfo.isNotEmpty()) sb.append("Saved Monitor: $savedInfo. ")

        val rxMb = TrafficStats.getMobileRxBytes() / (1024 * 1024)
        val txMb = TrafficStats.getMobileTxBytes() / (1024 * 1024)
        if (rxMb >= 0) sb.append("Mobile Data Used Since Boot: ${rxMb + txMb} MB. ")

        if (c.checkSelfPermission(Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) {
            sb.append("SMS Permission is NOT granted yet—tell user to tap the green permissions button in the 3-line menu.")
            return sb.toString()
        }

        try {
            val uri = Uri.parse("content://sms/inbox")
            val cursor = c.contentResolver.query(uri, arrayOf("address", "body", "date"), null, null, "date DESC")
            var count = 0
            val fmt = SimpleDateFormat("dd MMM yyyy (EEEE) hh:mm a", Locale.ENGLISH)
            cursor?.use { cur ->
                while (cur.moveToNext() && count < 25) {
                    val addr = cur.getString(0) ?: ""
                    val body = cur.getString(1) ?: ""
                    val dt = cur.getLong(2)
                    val isShortSender = !addr.startsWith("+") || addr.length <= 7
                    if (isShortSender) {
                        sb.append("SMS [${fmt.format(Date(dt))}] from $addr: ${body.replace("\n", " ")} | ")
                        count++
                    }
                }
            }
            if (count == 0) sb.append("No company/telecom SMS found in recent 25 inbox messages.")
        } catch (e: Exception) {
            sb.append("SMS error: ${e.message}")
        }
        return sb.toString()
    }
}
