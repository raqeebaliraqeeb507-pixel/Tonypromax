#!/usr/bin/env python3
# Tony Pro Max: WhatsApp auto-Send + direct SMS (SEND_SMS).  Run from the repo root.
import os, re, subprocess, sys

BASE = "app/src/main/java/com/tony/promax/"
SVC, TOOLS = BASE + "TonyService.kt", BASE + "TonyTools.kt"
MAN = "app/src/main/AndroidManifest.xml"
CFG = "app/src/main/res/xml/tony_access_config.xml"
for p in (SVC, MAN):
    if not os.path.exists(p):
        print("فائل نہیں ملی:", p, "— repo کے root فولڈر میں چلائیں"); sys.exit(1)

def rep(text, old, new, name):
    if old not in text:
        print("نہیں ملا:", name, "— کچھ نہیں بدلا"); sys.exit(1)
    return text.replace(old, new, 1)

def kt(parts):
    return "\n".join('        "' + x + '" +' for x in parts)

MSG = r'''package com.tony.promax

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
'''

# ---------- TonyService.kt ----------
S = open(SVC, encoding="utf-8").read()
T = open(TOOLS, encoding="utf-8").read() if os.path.exists(TOOLS) else None
notes, armed = [], False

if "TonyMessaging." in S:
    print("TonyService.kt پہلے سے پیچ شدہ ہے")
    armed = True
else:
    pa = re.search(r"\n( *)(?:private |internal )?fun performAction\((\w+): String,\s*(\w+): String\)[^{\n]*\{\n", S)
    if pa:
        act, tgt = pa.group(2), pa.group(3)
        hook = f'        if ({act} == "WA_MSG") TonyMessaging.armWaSend()\n'
        S = S[:pa.end()] + hook + S[pa.end():]
        armed = True
        wa = re.search(r'\n( *)"WA_MSG"\s*->', S[pa.end():])
        if wa:
            pos = pa.end() + wa.start() + 1
            S = S[:pos] + f'            "SEND_SMS" -> return TonyMessaging.smsAction(this, {tgt})\n' + S[pos:]
        else:
            notes.append("performAction میں WA_MSG شاخ نہیں ملی؛ SEND_SMS صرف لائیو ٹول سے چلے گا")
    else:
        notes.append("performAction کا ہیڈر نہیں ملا؛ SEND_SMS ایکشن (SSE راستہ) نہیں جڑا")
    done_allowed = False
    for m in re.finditer(r'"WA_MSG"', S):
        ls = S.rfind("\n", 0, m.start()) + 1
        le = S.find("\n", m.end())
        line = S[ls:le]
        if "->" in line or "armWaSend" in line or "==" in line:
            continue
        S = S[:m.start()] + '"SEND_SMS", ' + S[m.start():]
        done_allowed = True
        break
    if not done_allowed:
        notes.append("ALLOWED_ACTIONS میں SEND_SMS خود شامل نہیں ہو سکا")
    S = rep(S, '            "start_screen_vision" -> visionStart()\n',
            '            "start_screen_vision" -> visionStart()\n'
            '            "send_sms" -> TonyMessaging.sendSms(this, a.optString("to"), a.optString("message"))\n'
            '            "message_status" -> TonyMessaging.status()\n', "runTool")
    anchor = '                JSONObject().put("page", str("One of: settings, wifi, bluetooth, camera")), "page"))\n'
    decls = (
        '            .put(fnDecl("send_sms", "Send a normal SMS text message directly in the background to a contact name or phone number",\n'
        '                JSONObject().put("to", str("Contact name or phone number")).put("message", str("Exact text to send")), "to"))\n'
        '            .put(fnDecl("message_status", "Check whether the last WhatsApp or SMS message was really sent", null, null))\n'
    )
    S = rep(S, anchor, anchor + decls, "liveTools")
    a2 = '"TOOLS: navigate_maps for routes/maps,'
    prompt = kt([
        "MESSAGING: after you launch a WhatsApp message Tony presses Send by itself. Say briefly that you are sending, then call message_status; if WhatsApp says PENDING call it once more; confirm only when it says SENT, and if it says FAILED tell the reason in one sentence. For a normal SMS or text message call send_sms with the contact name or number and the exact text. If it answers AMBIGUOUS or NOTFOUND ask the user which contact or for the number, never guess a number. After DONE call message_status once and when it says SENT confirm in Urdu with the contact name, for example: جی، پیغام بھیج دیا ہے۔ ",
    ])
    S = rep(S, a2, prompt[prompt.index('"'):] + "\n        " + a2, "prompt")

# ---------- TonyTools.kt (live WhatsApp path) ----------
if T is not None and "TonyMessaging." not in T:
    mt = re.search(r"\n( *)(?:private |internal )?fun whatsApp\([^)]*\)[^{=\n]*\{\n", T)
    if mt:
        T = T[:mt.end()] + "        TonyMessaging.armWaSend()\n" + T[mt.end():]
        armed = True
    else:
        notes.append("TonyTools.whatsApp کا ہیڈر نہیں ملا")
elif T is not None:
    armed = True
if not armed:
    print("ناکام: واٹس ایپ ایکشن میں auto-send کا ہُک کہیں نہیں لگ سکا — کچھ نہیں بدلا۔ performAction اور TonyTools.whatsApp کی لائنیں مجھے بھیجیں۔")
    sys.exit(1)

# ---------- manifest ----------
M = open(MAN, encoding="utf-8").read()
if "android.permission.SEND_SMS" not in M:
    M = rep(M, "<application",
            '    <uses-permission android:name="android.permission.SEND_SMS"/>\n'
            '    <uses-feature android:name="android.hardware.telephony" android:required="false"/>\n'
            '    <application', "application tag")
open(MAN, "w", encoding="utf-8").write(M)

# ---------- accessibility config: expose view ids ----------
if os.path.exists(CFG):
    C = open(CFG, encoding="utf-8").read()
    if "flagReportViewIds" not in C:
        m = re.search(r'android:accessibilityFlags="([^"]*)"', C)
        if m:
            C = C[:m.start()] + f'android:accessibilityFlags="{m.group(1)}|flagReportViewIds"' + C[m.end():]
        else:
            C = re.sub(r"(<accessibility-service\b)", r'\1 android:accessibilityFlags="flagReportViewIds"', C, count=1)
        open(CFG, "w", encoding="utf-8").write(C)
else:
    notes.append("tony_access_config.xml نہیں ملی (view ids بغیر بھی کام کرے گا، content-desc/کوآرڈینیٹ سے)")

open(SVC, "w", encoding="utf-8").write(S)
if T is not None:
    open(TOOLS, "w", encoding="utf-8").write(T)
open(BASE + "TonyMessaging.kt", "w", encoding="utf-8").write(MSG)

for n in notes:
    print("⚠", n)
print("✅ سب پیچ لگ گئے۔ git push ہو رہا ہے...")
def sh(*c):
    return subprocess.run(c).returncode
sh("git", "add", "-A")
sh("git", "commit", "-m", "Tony: WhatsApp auto-send + direct SMS")
sh("git", "push")
