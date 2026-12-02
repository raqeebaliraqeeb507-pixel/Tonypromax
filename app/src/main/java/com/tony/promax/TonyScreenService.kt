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

    override fun onInterrupt() {}

    override fun onDestroy() {
        super.onDestroy()
        if (instance == this) instance = null
    }
}
