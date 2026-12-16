package com.tony.promax

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.provider.ContactsContract
import android.provider.Telephony

object TonySimAutoAlert {
    private var started = false
    private val DIGIT = arrayOf("زیرو", "ایک", "دو", "تین", "چار", "پانچ", "چھ", "سات", "آٹھ", "نو")
    private val U_ONES = arrayOf("زیرو", "ایک", "دو", "تین", "چار", "پانچ", "چھ", "سات", "آٹھ", "نو", "دس", "گیارہ", "بارہ", "تیرہ", "چودہ", "پندرہ", "سولہ", "سترہ", "اٹھارہ", "انیس")
    private val U_2D = arrayOf(
        "زیرو زیرو","زیرو ایک","زیرو دو","زیرو تین","زیرو چار","زیرو پانچ","زیرو چھ","زیرو سات","زیرو آٹھ","زیرو نو",
        "دس","گیارہ","بارہ","تیرہ","چودہ","پندرہ","سولہ","سترہ","اٹھارہ","انیس",
        "بیس","اکیس","بائیس","تئیس","چوبیس","پچیس","چھبیس","ستائیس","اٹھائیس","انتیس",
        "تیس","اکتیس","بتیس","تینتیس","چونتیس","پینتیس","چھتیس","سینتیس","اڑتیس","انتالیس",
        "چالیس","اکتالیس","بیالیس","تینتالیس","چوالیس","پینتالیس","چھیالیس","سینتالیس","اڑتالیس","انچاس",
        "پچاس","اکاون","باون","ترپن","چون","پچپن","چھپن","ستاون","اٹھاون","انسٹھ",
        "ساٹھ","اکسٹھ","باسٹھ","تریسٹھ","چونسٹھ","پینسٹھ","چھیاسٹھ","سڑسٹھ","اڑسٹھ","انہتر",
        "ستر","اکہتر","بہتر","تہتر","چوہتر","پچتر","چھہتر","ستتر","اٹھتر","اناسی",
        "اسی","اکیاسی","بیاسی","تراسی","چوراسی","پچاسی","چھیاسی","ستاسی","اٹھاسی","نواسی",
        "نوے","اکیانوے","بانوے","تریانوے","چورانوے","پچانوے","چھیانوے","ستانوے","اٹھانوے","ننانوے"
    )

    private fun groupUrdu(s: String): String {
        if (s.length == 2) return U_2D[s.toIntOrNull() ?: return s]
        if (s.length == 3) {
            val h = s[0] - '0'; val r = s.substring(1).toIntOrNull() ?: 0
            val hd = if (h == 0) "زیرو" else "${U_ONES[h]} سو"
            return if (r == 0) hd else "$hd ${U_2D[r]}"
        }
        if (s.length == 4) {
            val d1 = s[0] - '0'; val d2 = s[1] - '0'; val r = s.substring(2).toIntOrNull() ?: 0
            val p1 = if (d1 == 0) "زیرو" else U_ONES[d1]
            val p2 = if (d2 == 0) "زیرو" else "${U_ONES[d2]} سو"
            return "$p1 $p2${if (r == 0) "" else " ${U_2D[r]}"}".trim()
        }
        return s.map { DIGIT[it - '0'] }.joinToString(" ")
    }

    private fun formatPkNumber(raw: String): String {
        var d = raw.filter { it in '0'..'9' }
        if (d.startsWith("92") && d.length == 12) d = "0" + d.substring(2)
        if (d.length == 11 && d.startsWith("03")) {
            return "${groupUrdu(d.substring(0, 4))}، ${groupUrdu(d.substring(4, 6))}، ${groupUrdu(d.substring(6, 8))}، ${groupUrdu(d.substring(8, 11))}"
        }
        return d.map { DIGIT[it - '0'] }.joinToString(" ")
    }

    private fun findContactName(c: Context, num: String): String? {
        if (c.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        return try {
            val u = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(num))
            var out: String? = null
            c.contentResolver.query(u, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) out = it.getString(0)
            }
            out
        } catch (_: Exception) { null }
    }

    private var directTts: android.speech.tts.TextToSpeech? = null
    private fun speakLoudDirect(app: Context, text: String, fallback: (String) -> Unit) {
        maxMedia(app)
        try { fallback(text) } catch (_: Exception) {}
        try {
            directTts?.shutdown()
            directTts = android.speech.tts.TextToSpeech(app) { st ->
                if (st == android.speech.tts.TextToSpeech.SUCCESS) {
                    try {
                        directTts?.language = java.util.Locale("ur", "PK")
                        directTts?.setSpeechRate(0.95f)
                        val b = android.os.Bundle().apply { putInt(android.speech.tts.TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC) }
                        directTts?.speak(text, android.speech.tts.TextToSpeech.QUEUE_FLUSH, b, "sms_alert")
                    } catch (_: Exception) {}
                }
            }
        } catch (_: Exception) {}
    }

    private fun maxMedia(app: Context) {
        try {
            val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.setStreamVolume(AudioManager.STREAM_MUSIC, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), 0)
        } catch (_: Exception) {}
    }

    fun start(c: Context, onLoudSpeak: (String) -> Unit) {
        if (started) return
        started = true
        val app = c.applicationContext
        val rx = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, i: Intent) {
                if (i.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
                val msgs = Telephony.Sms.Intents.getMessagesFromIntent(i) ?: return
                val sender = (msgs.firstOrNull()?.originatingAddress ?: "").trim()
                val lowSender = sender.lowercase()
                val body = msgs.joinToString(" ") { it.messageBody ?: "" }.replace("\n", " ").trim()
                val low = body.lowercase()
                if (body.length < 3) return

                // 1. Ignore spam, bank OTP, missed-call alerts, and auto-reply templates (like Corona / Call Me)
                val junkWords = listOf(
                    "hbl", "meezan", "ubl", "bank", "otp", "easypaisa", "jazzcash",
                    "corona", "کورونا", "ڈریں نہیں", "لڑیں", "missed call", "call me",
                    "please call", "i am busy", "driving", "meeting", "unsub", "reply 1"
                )
                if (junkWords.any { low.contains(it) }) return

                // 2. SIM Internet Package Activation Alert
                val isShortCode = lowSender.length <= 8 || lowSender.contains("jazz") || lowSender.contains("zong") || lowSender.contains("telenor") || lowSender.contains("ufone") || lowSender.contains("scom")
                val isActivated = low.contains("subscribed") || low.contains("activated") || low.contains("laga diya") || low.contains("lag gaya") || low.contains("bundle") || low.contains("package") || low.contains("offer")
                val hasData = low.contains("mb") || low.contains("gb") || low.contains("internet") || low.contains("data")

                if (isShortCode && isActivated && hasData) {
                    val mbMatch = Regex("(\\d+(?:\\.\\d+)?\\s*(?:gb|mb))", RegexOption.IGNORE_CASE).find(body)?.value ?: ""
                    val netName = when {
                        lowSender.contains("jazz") || low.contains("jazz") -> "جاز"
                        lowSender.contains("zong") || low.contains("zong") -> "زونگ"
                        lowSender.contains("telenor") || low.contains("telenor") -> "ٹیلی نار"
                        lowSender.contains("ufone") || low.contains("ufone") -> "یوفون"
                        else -> sender
                    }
                    maxMedia(app)
                    val msg = buildString {
                        append("سر، آپ کی $netName سم پر ابھی نیا انٹرنیٹ پیکج لگ چکا ہے۔ ")
                        if (mbMatch.isNotEmpty()) append("اس میں $mbMatch ڈیٹا ملا ہے، ")
                        append("تفصیل یہ ہے: ${body.take(150)}")
                    }
                    onLoudSpeak(msg)
                    return
                }

                // 3. Real Pakistani Mobile Number Personal Message (+923... or 03...)
                val digitsOnly = sender.filter { it in '0'..'9' }
                val isPkMobile = (digitsOnly.length == 11 && digitsOnly.startsWith("03")) ||
                                   (digitsOnly.length == 12 && digitsOnly.startsWith("923"))
                if (isPkMobile) {
                    val who = findContactName(app, sender) ?: formatPkNumber(sender)
                    maxMedia(app)
                    speakLoudDirect(app, "سر، $who کا میسج آیا ہے، پیغام یہ ہے: ${body.take(220)}", onLoudSpeak)
                }
            }
        }
        try { app.registerReceiver(rx, IntentFilter(Telephony.Sms.Intents.SMS_RECEIVED_ACTION)) } catch (_: Exception) {}
    }
}
