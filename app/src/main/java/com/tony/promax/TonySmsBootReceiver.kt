package com.tony.promax

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony

class TonySmsBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Telephony.Sms.Intents.SMS_RECEIVED_ACTION) {
            try {
                val msgs = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
                val sb = StringBuilder()
                var sender = ""
                for (m in msgs) {
                    if (sender.isEmpty()) sender = m.displayOriginatingAddress ?: ""
                    sb.append(m.displayMessageBody ?: "")
                }
                TonySimMonitor.handleIncomingRaw(context.applicationContext, sender, sb.toString().trim())
            } catch (e: Exception) { }
        }
    }
}
