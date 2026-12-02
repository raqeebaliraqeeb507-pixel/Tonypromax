package com.tony.promax

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class TonyScreenService : AccessibilityService() {
    companion object {
        var instance: TonyScreenService? = null
        var isWatching: Boolean = false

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

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onDestroy() {
        super.onDestroy()
        if (instance == this) instance = null
    }
}
