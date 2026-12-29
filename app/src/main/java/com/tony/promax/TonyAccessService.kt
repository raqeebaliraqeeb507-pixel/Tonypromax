package com.tony.promax

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.Executors

/** ٹونی کی آنکھیں اور ہاتھ: اسکرین پڑھنا، تصویر لینا، ٹیپ، اسکرول، ٹائپ، بیک۔ */
class TonyAccessService : AccessibilityService() {

    companion object {
        @Volatile var instance: TonyAccessService? = null
        private val SENS_RE = Regex("\\b(delete|erase|wipe|factory reset|reset|format|uninstall|remove account|sign out|log out|pay|payment|purchase|buy now|checkout|transfer|send money|subscribe|screen lock|lock screen|fingerprint|face unlock|find my device|play protect)\\b")
        private val SENS_NATIVE = listOf("حذف", "ڈیلیٹ", "مٹا", "ری سیٹ", "ادائیگی", "خرید", "ٹرانسفر", "डिलीट", "रीसेट", "स्क्रीन लॉक")
        private val CONFIRM_WORDS = setOf("ok", "confirm", "yes", "continue", "proceed", "agree", "accept", "done", "delete", "erase", "remove", "pay", "ہاں", "ٹھیک ہے", "تصدیق")
    }

    private class N(val node: AccessibilityNodeInfo, val label: String, val r: Rect)

    private val shotExec = Executors.newSingleThreadExecutor()
    @Volatile var lastShotFail = 0

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        try { if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) AppLockTool.onForeground(this, event?.packageName?.toString()) } catch (e: Exception) { }
        try { event?.let { SettingsMap.onEvent(this, it) } } catch (e: Exception) { }
    }
    override fun onInterrupt() { }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        shotExec.shutdown()
        super.onDestroy()
    }

    // ---------- اسکرین پڑھنا ----------
    private fun descText(n: AccessibilityNodeInfo?, depth: Int, sb: StringBuilder) {
        if (n == null || depth > 3 || sb.length > 80) return
        val t = (n.text ?: n.contentDescription)?.toString()?.trim().orEmpty()
        if (t.isNotEmpty()) {
            if (sb.isNotEmpty()) sb.append(" • ")
            sb.append(t)
        }
        for (i in 0 until n.childCount) descText(n.getChild(i), depth + 1, sb)
    }

    private fun walk(n: AccessibilityNodeInfo?, out: MutableList<N>, seen: HashSet<String>, depth: Int) {
        if (n == null || depth > 40 || out.size > 250) return
        if (n.isVisibleToUser) {
            var label = listOfNotNull(n.text, n.contentDescription, n.hintText)
                .map { it.toString().trim() }.firstOrNull { it.isNotEmpty() } ?: ""
            if (label.isEmpty() && (n.isClickable || n.isCheckable)) {
                val sb = StringBuilder()
                descText(if (n.isCheckable && !n.isClickable) n.parent else n, 0, sb)
                label = sb.toString()
            }
            if (label.isNotEmpty() || n.isClickable || n.isEditable || n.isCheckable) {
                val r = Rect()
                n.getBoundsInScreen(r)
                val key = label + "@" + (r.centerX() / 20) + "," + (r.centerY() / 20)
                if (seen.add(key)) out.add(N(n, label, r))
            }
        }
        for (i in 0 until n.childCount) walk(n.getChild(i), out, seen, depth + 1)
    }

    private fun collect(): List<N> {
        val out = ArrayList<N>()
        val root = rootInActiveWindow ?: return out
        walk(root, out, HashSet(), 0)
        return out
    }

    fun snapshotText(): String {
        val list = collect()
        if (list.isEmpty()) return "(screen text not readable: the screen may be protected or still loading; try read_screen again)"
        val sb = StringBuilder("APP: ").append(rootInActiveWindow?.packageName ?: "").append("\n")
        list.take(120).forEachIndexed { i, n ->
            val fl = ArrayList<String>()
            if (n.node.isClickable) fl.add("tap")
            if (n.node.isCheckable) fl.add(if (n.node.isChecked) "ON" else "OFF")
            if (n.node.isEditable) fl.add(if (n.node.isPassword) "password" else "input")
            if (n.node.isScrollable) fl.add("scroll")
            sb.append(i + 1).append(". ").append(n.label.take(80))
                .append(" [").append(fl.joinToString(",")).append("] @")
                .append(n.r.centerX()).append(",").append(n.r.centerY()).append("\n")
        }
        return sb.toString()
    }

    // ---------- حساس عمل کی پہچان ----------
    private fun isSens(l: String): Boolean = SENS_RE.containsMatchIn(l) || SENS_NATIVE.any { l.contains(it) }

    /** حساس ہو تو وجہ لوٹاتا ہے، ورنہ null */
    fun sensitiveFor(label: String): String? {
        val l = label.lowercase(Locale.ROOT).trim()
        if (l.isEmpty()) return null
        if (isSens(l)) return label
        if (l in CONFIRM_WORDS) {
            val screen = collect().joinToString(" ") { it.label.lowercase(Locale.ROOT) }
            val hit = SENS_RE.find(screen)?.value ?: SENS_NATIVE.firstOrNull { screen.contains(it) }
            if (hit != null) return "$label ($hit)"
        }
        return null
    }

    fun labelAt(x: Int, y: Int): String {
        return collect().filter { it.r.contains(x, y) && it.label.isNotEmpty() }
            .minByOrNull { it.r.width().toLong() * it.r.height() }?.label ?: ""
    }

    // ---------- ہاتھ: ٹیپ، اسکرول، ٹائپ، بیک ----------
    fun clickText(q: String): String {
        val key = q.trim().lowercase(Locale.ROOT)
        if (key.isEmpty()) return "ERROR: text missing"
        val list = collect()
        val hit = list.firstOrNull { it.label.lowercase(Locale.ROOT) == key }
            ?: list.firstOrNull { it.label.lowercase(Locale.ROOT).contains(key) }
            ?: return "NOT_FOUND: no element with text '$q'. Scroll or use read_screen."
        var n: AccessibilityNodeInfo? = hit.node
        var d = 0
        while (n != null && !n.isClickable && d < 6) {
            n = n.parent
            d++
        }
        if (n != null && n.isClickable && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            return "clicked '" + hit.label.take(40) + "'"
        }
        return if (tap(hit.r.centerX(), hit.r.centerY())) "tapped '" + hit.label.take(40) + "' by gesture" else "ERROR: click failed"
    }

    fun tap(x: Int, y: Int): Boolean {
        val p = Path()
        p.moveTo(x.toFloat(), y.toFloat())
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, 60)).build()
        return dispatchGesture(g, null, null)
    }

    private fun swipe(x1: Int, y1: Int, x2: Int, y2: Int): Boolean {
        val p = Path()
        p.moveTo(x1.toFloat(), y1.toFloat())
        p.lineTo(x2.toFloat(), y2.toFloat())
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, 320)).build()
        return dispatchGesture(g, null, null)
    }

    /** down = نیچے کا مواد دیکھنا، up = اوپر کا؛ left/right اسی طرح */
    fun scroll(dir: String): Boolean {
        val dm = resources.displayMetrics
        val w = dm.widthPixels
        val h = dm.heightPixels
        return when (dir.trim().lowercase(Locale.ROOT)) {
            "up" -> swipe(w / 2, h * 3 / 10, w / 2, h * 7 / 10)
            "left" -> swipe(w * 3 / 10, h / 2, w * 7 / 10, h / 2)
            "right" -> swipe(w * 7 / 10, h / 2, w * 3 / 10, h / 2)
            else -> swipe(w / 2, h * 7 / 10, w / 2, h * 3 / 10)
        }
    }

    fun typeText(text: String): String {
        val root = rootInActiveWindow ?: return "ERROR: no window"
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        val target: AccessibilityNodeInfo = (if (focused != null && focused.isEditable) focused else null)
            ?: collect().firstOrNull { it.node.isEditable }?.node
            ?: return "NO_INPUT: no text field visible; tap a field first"
        if (target.isPassword) return "BLOCKED: password field. Ask the user to type it himself."
        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val b = Bundle()
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        return if (target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)) "typed" else "ERROR: typing failed"
    }

    fun goBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)

    // ---------- اسکرین کی تصویر (Android 11+) ----------
    fun screenshotJpeg(cb: (ByteArray?) -> Unit) {
        if (Build.VERSION.SDK_INT < 30) { cb(null); return }
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, shotExec, object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(r: AccessibilityService.ScreenshotResult) {
                    var out: ByteArray? = null
                    try {
                        val hb = r.hardwareBuffer
                        val hw = Bitmap.wrapHardwareBuffer(hb, r.colorSpace)
                        val soft = hw?.copy(Bitmap.Config.ARGB_8888, false)
                        hw?.recycle()
                        hb.close()
                        if (soft != null) {
                            val s = 960f / maxOf(soft.width, soft.height)
                            val bmp = if (s < 1f)
                                Bitmap.createScaledBitmap(soft, (soft.width * s).toInt(), (soft.height * s).toInt(), true)
                            else soft
                            val bo = ByteArrayOutputStream()
                            bmp.compress(Bitmap.CompressFormat.JPEG, 70, bo)
                            out = bo.toByteArray()
                            if (bmp !== soft) bmp.recycle()
                            soft.recycle()
                        }
                    } catch (e: Exception) {
                    }
                    lastShotFail = if (out == null) -1 else 0
                    cb(out)
                }
                override fun onFailure(errorCode: Int) {
                    lastShotFail = errorCode
                    cb(null)
                }
            })
        } catch (e: Exception) {
            cb(null)
        }
    }
}
