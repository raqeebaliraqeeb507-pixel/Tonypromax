package com.tony.promax

import android.Manifest
import android.accessibilityservice.GestureDescription
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Path
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.provider.Settings
import android.telephony.SmsManager
import android.view.accessibility.AccessibilityNodeInfo

/** 1) WhatsApp: after the chat opens with the typed text, find and press Send.
 *  2) Direct SMS through SmsManager with contact lookup. */
object TonyMessaging {
    @Volatile var waState = "IDLE"
    @Volatile var smsState = "IDLE"
    @Volatile private var waUntil = 0L
    @Volatile private var waThread: Thread? = null
    private const val SMS_ACTION = "com.tony.promax.SMS_SENT"
    private var smsReg = false
    private var reqId = 100

    fun status(): String = "WhatsApp: $waState | SMS: $smsState"

    // ================= WhatsApp auto-send =================
    /** call right when a WhatsApp message is launched; watches the screen for up to 20 s and presses Send once */
    @Synchronized
    fun armWaSend() {
        waUntil = System.currentTimeMillis() + 20000L
        waState = "PENDING"
        if (waThread?.isAlive == true) return
        waThread = Thread { waLoop() }.also { it.isDaemon = true; it.start() }
    }

    private fun walk(n: AccessibilityNodeInfo?, depth: Int, pred: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (n == null || depth > 25) return null
        if (pred(n)) return n
        for (i in 0 until n.childCount) {
            val r = walk(n.getChild(i), depth + 1, pred)
            if (r != null) return r
        }
        return null
    }

    private fun findInput(root: AccessibilityNodeInfo) = walk(root, 0) {
        (it.viewIdResourceName ?: "").endsWith(":id/entry") ||
            (it.isEditable && (it.className?.toString() ?: "").contains("EditText"))
    }

    private fun findSend(root: AccessibilityNodeInfo) = walk(root, 0) {
        val id = it.viewIdResourceName ?: ""
        val d = it.contentDescription?.toString()?.trim() ?: ""
        it.isVisibleToUser && (id.endsWith(":id/send") || d.equals("Send", true) || d == "بھیجیں" || d == "भेजें")
    }

    private fun press(svc: TonyAccessService, node: AccessibilityNodeInfo): Boolean {
        var n: AccessibilityNodeInfo? = node
        var i = 0
        while (n != null && i < 4) {
            if (n.isClickable && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            n = n.parent; i++
        }
        val r = Rect()
        node.getBoundsInScreen(r)
        if (r.isEmpty) return false
        val p = Path().apply { moveTo(r.exactCenterX(), r.exactCenterY()) }
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(p, 0, 80)).build()
        return svc.dispatchGesture(g, null, null)
    }

    private fun waLoop() {
        var lastTxt = ""
        var stable = 0
        var sawWa = false
        var clicks = 0
        while (System.currentTimeMillis() < waUntil) {
            try {
                Thread.sleep(450)
                val svc = TonyAccessService.instance
                if (svc == null) { waState = "FAILED: ایکسیسبیلٹی سروس بند ہے"; return }
                val root = svc.rootInActiveWindow ?: continue
                if (!(root.packageName?.toString() ?: "").startsWith("com.whatsapp")) continue
                sawWa = true
                val input = findInput(root) ?: continue
                val hint = Build.VERSION.SDK_INT >= 26 && input.isShowingHintText
                val txt = if (hint) "" else (input.text?.toString()?.trim() ?: "")
                if (txt.isEmpty()) {
                    if (clicks > 0) { waState = "SENT"; waUntil = 0; return }   // field emptied after our click
                    stable = 0; lastTxt = ""; continue
                }
                stable = if (txt == lastTxt) stable + 1 else 0
                lastTxt = txt
                if (stable < 1) continue
                val send = findSend(root) ?: continue
                if (clicks >= 3) break
                clicks++
                press(svc, send)
                Thread.sleep(900)
            } catch (e: InterruptedException) { return } catch (e: Exception) { }
        }
        if (waState == "PENDING") waState = if (!sawWa) "FAILED: واٹس ایپ کھلا نہیں" else "FAILED: Send بٹن نہیں ملا یا پیغام خالی تھا"
    }

    // ================= SMS =================
    private class Res(val number: String?, val name: String?, val err: String?)

    private fun digits(s: String) = s.filter { it.isDigit() }

    private fun resolve(ctx: Context, to: String): Res {
        val q = to.trim()
        if (digits(q).length >= 7) return Res(q.filter { it.isDigit() || it == '+' }, q, null)
        if (ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED)
            return Res(null, null, "NEED: Contacts کی اجازت چاہیے (ایپ سیٹنگز > Permissions)")
        val hits = ArrayList<Pair<String, String>>()
        val tokens = (listOf(q) + q.split(" ").filter { it.length >= 2 }).distinct()
        for (tk in tokens) {
            try {
                ctx.contentResolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ?", arrayOf("%$tk%"), null
                )?.use { c -> while (c.moveToNext()) hits.add(Pair(c.getString(0) ?: "", c.getString(1) ?: "")) }
            } catch (e: Exception) { }
            if (hits.isNotEmpty()) break
        }
        if (hits.isEmpty()) return Res(null, null, "NOTFOUND: '$q' نام کا کوئی کانٹیکٹ نہیں ملا۔ صارف سے نمبر یا پورا نام پوچھیں۔")
        val exact = hits.filter { it.first.equals(q, true) }
        val pool = if (exact.isNotEmpty()) exact else hits
        val byNum = pool.groupBy { digits(it.second).takeLast(10) }
        if (byNum.size == 1) { val h = pool[0]; return Res(h.second.filter { it.isDigit() || it == '+' }, h.first, null) }
        val names = pool.map { it.first }.distinct().take(4).joinToString("، ")
        return Res(null, null, "AMBIGUOUS: کئی کانٹیکٹ ملے ($names)۔ صارف سے پوچھیں کون سا۔")
    }

    private fun ensureReceiver(ctx: Context) {
        if (smsReg) return
        smsReg = true
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                if (resultCode == Activity.RESULT_OK) { if (!smsState.startsWith("FAILED")) smsState = "SENT" }
                else smsState = "FAILED: نیٹ ورک نے SMS قبول نہیں کی (کوڈ $resultCode) — بیلنس/سگنل دیکھیں"
            }
        }
        val f = IntentFilter(SMS_ACTION)
        if (Build.VERSION.SDK_INT >= 33) ctx.applicationContext.registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED)
        else ctx.applicationContext.registerReceiver(r, f)
    }

    fun sendSms(ctx: Context, to: String, message: String): String {
        if (message.isBlank()) return "FAILED: پیغام خالی ہے۔ صارف سے پوچھیں کیا لکھنا ہے۔"
        if (ctx.checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            try { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { }
            return "NEED: SMS بھیجنے کی اجازت نہیں۔ ایپ سیٹنگز کھول دی ہیں، SMS آن کریں، یا چلائیں: adb shell pm grant ${ctx.packageName} android.permission.SEND_SMS"
        }
        val res = resolve(ctx, to)
        if (res.number == null) return res.err ?: "FAILED"
        return try {
            ensureReceiver(ctx)
            @Suppress("DEPRECATION")
            val sm = if (Build.VERSION.SDK_INT >= 31) ctx.getSystemService(SmsManager::class.java) else SmsManager.getDefault()
            val parts = sm.divideMessage(message)
            val sent = ArrayList<PendingIntent>()
            for (p in parts) {
                sent.add(PendingIntent.getBroadcast(ctx, reqId++, Intent(SMS_ACTION).setPackage(ctx.packageName),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            }
            smsState = "SENDING"
            if (parts.size > 1) sm.sendMultipartTextMessage(res.number, null, parts, sent, null)
            else sm.sendTextMessage(res.number, null, message, sent[0], null)
            "DONE: ${res.name} (${res.number}) کو SMS روانہ کر دی۔ ایک بار message_status سے تصدیق کریں۔"
        } catch (e: SecurityException) {
            "NEED: SMS کی اجازت/سم نہیں ملی: " + e.message
        } catch (e: Exception) {
            smsState = "FAILED: " + e.message
            "FAILED: SMS نہیں گئی: " + e.message
        }
    }

    /** for performAction(): target = "name_or_number|text". null = success */
    fun smsAction(ctx: Context, target: String): String? {
        val i = target.indexOf('|')
        if (i < 0) return "SMS کے لیے نام اور پیغام دونوں چاہئیں"
        val r = sendSms(ctx, target.substring(0, i), target.substring(i + 1))
        return if (r.startsWith("DONE")) null else r
    }
}
