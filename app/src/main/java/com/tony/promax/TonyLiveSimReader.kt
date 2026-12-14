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
    private val PKG_OR_LOAD = Regex("(mb|gb|package|offer|subscribed|activated|load|loaded|recharge|balance|remaining|left|valid|expire|پیکج|ایم بی|جی بی|بیلنس|لوڈ)", RegexOption.IGNORE_CASE)
    private val IGNORE_OTP = Regex("(otp|verification code|pin is|password|login code|bank|easypaisa|jazzcash|hbl|meezan|ubl)", RegexOption.IGNORE_CASE)

    fun getReport(c: Context): String {
        val sb = StringBuilder()
        val nowFmt = SimpleDateFormat("dd MMM yyyy (EEEE) hh:mm a", Locale.ENGLISH).format(Date())
        sb.append("TODAY: $nowFmt. ")

        val sp = c.applicationContext.getSharedPreferences("TonySim", Context.MODE_PRIVATE)
        val savedInfo = sp.all.entries.joinToString(", ") { "${it.key}=${it.value}" }
        if (savedInfo.isNotEmpty()) sb.append("MONITOR: $savedInfo. ")

        val rxMb = TrafficStats.getMobileRxBytes() / (1024 * 1024)
        val txMb = TrafficStats.getMobileTxBytes() / (1024 * 1024)
        if (rxMb >= 0) sb.append("DATA_USED_SINCE_BOOT: ${rxMb + txMb} MB. ")

        if (c.checkSelfPermission(Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) {
            sb.append("ERROR: READ_SMS permission is OFF. Tell user to tap the green permissions button in the 3-line menu.")
            return sb.toString()
        }

        try {
            val uri = Uri.parse("content://sms/inbox")
            val cursor = c.contentResolver.query(uri, arrayOf("address", "body", "date"), null, null, "date DESC")
            var found = 0
            var scanned = 0
            val fmt = SimpleDateFormat("dd MMM yyyy (EEEE) hh:mm a", Locale.ENGLISH)
            cursor?.use { cur ->
                while (cur.moveToNext() && scanned < 200 && found < 5) {
                    scanned++
                    val addr = cur.getString(0) ?: ""
                    val body = cur.getString(1) ?: ""
                    val dt = cur.getLong(2)
                    if (addr.startsWith("+") && addr.length > 7) continue
                    if (IGNORE_OTP.containsMatchIn(body)) continue
                    if (PKG_OR_LOAD.containsMatchIn(body)) {
                        sb.append("SMS_${found + 1} [${fmt.format(Date(dt))}] ($addr): ${body.replace("\n", " ")} || ")
                        found++
                    }
                }
            }
            if (found == 0) sb.append("NO_PACKAGE_SMS: Inbox has no SIM load or package SMS.")
        } catch (e: Exception) {
            sb.append("SMS_READ_ERROR: ${e.message}")
        }
        return sb.toString()
    }
}
