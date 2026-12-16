package com.tony.promax

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class TonyScreenService : AccessibilityService() {
    companion object {
        var instance: TonyScreenService? = null
        var isWatching: Boolean = false
        var autoSendWhatsApp: Boolean = false

        fun readScreenText(): String {
            if (!isWatching) return ""
            val root = instance?.rootInActiveWindow ?: return ""
            val sb = StringBuilder()
            fun traverse(node: AccessibilityNodeInfo?) {
                if (node == null) return
                val t = node.text?.toString()?.trim()
                val d = node.contentDescription?.toString()?.trim()
                if (!t.isNullOrEmpty()) sb.append(t).append(" | ")
                else if (!d.isNullOrEmpty()) sb.append(d).append(" | ")
                for (i in 0 until node.childCount) {
                    traverse(node.getChild(i))
                }
            }
            traverse(root)
            return sb.toString().take(2500)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!autoSendWhatsApp) return
        val pkg = event?.packageName?.toString() ?: return
        if (pkg == "com.whatsapp" || pkg == "com.whatsapp.w4b") {
            val root = rootInActiveWindow ?: return
            val nodes = root.findAccessibilityNodeInfosByViewId("com.whatsapp:id/send")
            val targetNode = if (!nodes.isNullOrEmpty()) nodes[0] else root.findAccessibilityNodeInfosByText("Send")?.firstOrNull()
            if (targetNode != null && targetNode.isClickable) {
                autoSendWhatsApp = false
                targetNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
        }
    }

    private var volCnt = 0
    private var volDownMs = 0L
    private var lastVolMs = 0L
    private var savedVol = -1
    private val vHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val vCommit = Runnable {
        val c = volCnt; volCnt = 0
        if (c == 2) {
            try {
                val am = getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager
                if (savedVol >= 0) am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, savedVol, 0)
            } catch (_: Exception) {}
            savedVol = -1
            try {
                val i = android.content.Intent(this, TonyService::class.java).apply { action = "com.tony.promax.VOL_DOUBLE_WAKE" }
                if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
            } catch (_: Exception) {}
        } else { savedVol = -1 }
    }

    override fun onKeyEvent(event: android.view.KeyEvent): Boolean {
        if (event.keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP) {
            val now = android.os.SystemClock.uptimeMillis()
            if (event.action == android.view.KeyEvent.ACTION_DOWN) {
                if (event.repeatCount > 0) { vHandler.removeCallbacks(vCommit); volCnt = 0; savedVol = -1; return false }
                volDownMs = now
                if (volCnt == 0) {
                    try { savedVol = (getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager).getStreamVolume(android.media.AudioManager.STREAM_MUSIC) } catch (_: Exception) {}
                }
                return false
            } else if (event.action == android.view.KeyEvent.ACTION_UP) {
                if (now - volDownMs >= 450L) { vHandler.removeCallbacks(vCommit); volCnt = 0; savedVol = -1; return false }
                if (now - lastVolMs > 650L) volCnt = 0
                volCnt++; lastVolMs = now; vHandler.removeCallbacks(vCommit)
                if (volCnt >= 3) { volCnt = 0; savedVol = -1; return false }
                vHandler.postDelayed(vCommit, 420L)
                return false
            }
        }
        return super.onKeyEvent(event)
    }

    fun performSwipeUpUnlock() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 24) {
                val dm = resources.displayMetrics; val x = dm.widthPixels / 2f
                val p = android.graphics.Path().apply { moveTo(x, dm.heightPixels * 0.82f); lineTo(x, dm.heightPixels * 0.25f) }
                val g = android.accessibilityservice.GestureDescription.Builder().addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(p, 0L, 260L)).build()
                dispatchGesture(g, null, null)
            }
        } catch (_: Exception) {}
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        super.onDestroy()
        if (instance == this) instance = null
    }
}
