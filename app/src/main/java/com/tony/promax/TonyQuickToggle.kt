package com.tony.promax

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo

/** Turns Quick Settings tiles ON/OFF by really clicking them through the Accessibility service. */
object TonyQuickToggle {
    private val TILES = mapOf(
        "wifi" to listOf("wi-fi", "wifi", "internet", "وائی فائی", "वाई-फाई", "वाई फाई"),
        "bluetooth" to listOf("bluetooth", "بلوٹوتھ", "ब्लूटूथ"),
        "torch" to listOf("flashlight", "torch", "ٹارچ", "टॉर्च", "फ़्लैशलाइट"),
        "mobile_data" to listOf("mobile data", "cellular data", "mobile internet", "موبائل ڈیٹا"),
        "hotspot" to listOf("hotspot", "mobile hotspot", "ہاٹ اسپاٹ"),
        "airplane" to listOf("airplane", "flight mode", "ہوائی جہاز"),
        "rotation" to listOf("auto-rotate", "auto rotate", "rotate"),
        "data_saver" to listOf("data saver"),
        "battery_saver" to listOf("battery saver", "power saving")
    )

    private fun sleep(ms: Long) { try { Thread.sleep(ms) } catch (e: Exception) { } }

    private fun walk(n: AccessibilityNodeInfo?, out: MutableList<AccessibilityNodeInfo>, depth: Int = 0) {
        if (n == null || depth > 30) return
        out.add(n)
        for (i in 0 until n.childCount) walk(n.getChild(i), out, depth + 1)
    }

    private fun blob(n: AccessibilityNodeInfo): String {
        val l = ArrayList<AccessibilityNodeInfo>()
        walk(n, l)
        val sb = StringBuilder()
        for (x in l) {
            sb.append(x.text ?: "").append(' ').append(x.contentDescription ?: "").append(' ')
            if (Build.VERSION.SDK_INT >= 30) sb.append(x.stateDescription ?: "").append(' ')
        }
        return sb.toString().lowercase()
    }

    private fun stateOf(tile: AccessibilityNodeInfo): Boolean? {
        if (tile.isCheckable) return tile.isChecked
        val b = blob(tile)
        if (Regex("(\\boff\\b|بند|बंद)").containsMatchIn(b)) return false
        if (Regex("(\\bon\\b|آن|चालू)").containsMatchIn(b)) return true
        return null
    }

    private fun findTile(root: AccessibilityNodeInfo, labels: List<String>): AccessibilityNodeInfo? {
        val all = ArrayList<AccessibilityNodeInfo>()
        walk(root, all)
        for (l in labels) {
            for (n in all) {
                val s = ((n.text ?: "").toString() + " " + (n.contentDescription ?: "")).lowercase()
                if (s.contains(l)) {
                    var p: AccessibilityNodeInfo? = n
                    var d = 0
                    while (p != null && !p.isClickable && d < 6) { p = p.parent; d++ }
                    if (p != null && p.isClickable) return p
                }
            }
        }
        return null
    }

    fun toggle(name: String, value: String): String {
        val svc = TonyAccessService.instance
            ?: return "ERROR: Accessibility service بند ہے، سیٹنگز میں Tony کی Accessibility آن کریں"
        val key = name.trim().lowercase().replace(" ", "_").let { if (it == "bt") "bluetooth" else if (it == "data") "mobile_data" else it }
        val labels = TILES[key] ?: return "ERROR: '$name' کا کوئی کوئیک ٹائل معلوم نہیں"
        val want: Boolean? = when (value.trim().lowercase()) { "on", "true", "1" -> true; "off", "false", "0" -> false; else -> null }
        svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)
        var tile: AccessibilityNodeInfo? = null
        var tries = 0
        while (tries < 8 && tile == null) {
            sleep(450)
            val root = svc.rootInActiveWindow
            if (root != null) tile = findTile(root, labels)
            tries++
        }
        if (tile == null) {
            svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            return "NOT_FOUND: کوئیک سیٹنگز میں '$name' کا ٹائل نہیں ملا"
        }
        val before = stateOf(tile)
        if (want != null && before == want) {
            svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            return "$name پہلے سے " + (if (want) "آن" else "آف") + " ہے"
        }
        val ok = tile.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        sleep(700)
        val root2 = svc.rootInActiveWindow
        val after = if (root2 != null) findTile(root2, labels)?.let { stateOf(it) } else null
        svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        return when {
            !ok -> "ERROR: ٹائل پر کلک نہیں ہو سکا"
            after != null -> "$name اب " + (if (after) "آن" else "آف") + " ہے"
            else -> "$name کا ٹائل دبا دیا ہے"
        }
    }
}
