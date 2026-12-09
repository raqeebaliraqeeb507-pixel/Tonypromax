package com.tony.promax

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import org.json.JSONObject

/**
 * lock_app_timer: blocks an app for N minutes. Every time it comes to the front Tony presses HOME and shows a message.
 * No PIN, fingerprint or voice unlock exists; the lock ends only when the time is over.
 */
object AppLockTool {
    private const val PREFS = "TonyAppLock"
    private const val MAX_MIN = 1440.0
    private val ui = Handler(Looper.getMainLooper())
    private val NEVER = setOf(
        "com.android.settings", "com.android.systemui", "com.android.phone", "com.android.dialer", "com.google.android.dialer",
        "com.samsung.android.dialer", "com.android.emergency"
    )

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** returns null when the tool name is not ours */
    fun handle(c: Context, name: String, a: JSONObject): String? = when (name) {
        "lock_screen" -> ScreenLockTool.lock()
        "lock_app_timer" -> lockApp(c, a.optString("package_or_name", ""), a.optDouble("minutes", 0.0))
        else -> null
    }

    private fun fmt(ms: Long): String =
        if (ms < 60000L) "" + Math.ceil(ms / 1000.0).toLong() + " sec" else "" + Math.ceil(ms / 60000.0).toLong() + " min"

    private fun launcherApps(c: Context): List<Pair<String, String>> {
        val pm = c.packageManager
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return try { pm.queryIntentActivities(i, 0).map { it.loadLabel(pm).toString() to it.activityInfo.packageName } } catch (e: Exception) { emptyList() }
    }

    private fun homePkg(c: Context): String? = try {
        c.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName
    } catch (e: Exception) { null }

    private fun resolve(c: Context, q: String): Pair<String, String>? {
        val s = q.trim()
        if (s.isEmpty()) return null
        val apps = launcherApps(c)
        apps.firstOrNull { it.second.equals(s, true) }?.let { return it }
        val l = s.lowercase()
        apps.firstOrNull { it.first.lowercase() == l }?.let { return it }
        return apps.firstOrNull { val n = it.first.lowercase(); n.contains(l) || (n.length > 2 && l.contains(n)) }
    }

    fun lockApp(c: Context, q: String, minutes: Double): String {
        if (minutes <= 0.0) return "ERROR: minutes batayen, kitni der ke liye lock karna hai"
        val found = resolve(c, q) ?: return "NOT_FOUND: '" + q + "' naam ki app phone mein nahi mili"
        val pkg = found.second
        if (pkg == c.packageName || pkg in NEVER || pkg == homePkg(c))
            return "REFUSED: " + found.first + " lock nahi ho sakti (Tony, Settings, Phone/Emergency aur Home screen safety ke liye khuli rehti hain)"
        val m = if (minutes > MAX_MIN) MAX_MIN else minutes
        val ms = (m * 60000.0).toLong()
        prefs(c).edit().putLong("end_" + pkg, System.currentTimeMillis() + ms).apply()
        var r = "OK: " + found.first + " " + fmt(ms) + " ke liye lock. Jab bhi khulegi Tony Home par bhej dega; koi PIN, fingerprint ya voice unlock nahi hai."
        if (minutes > MAX_MIN) r += " (zyada se zyada 24 ghante)."
        if (TonyAccessService.instance == null) r += " NOTE: accessibility abhi band hai, lock tabhi chalega jab accessibility on ho."
        return r
    }

    /** called from TonyAccessService on every window change */
    fun onForeground(svc: AccessibilityService, pkg: String?) {
        if (pkg == null || pkg == svc.packageName) return
        val p = prefs(svc)
        val key = "end_" + pkg
        val end = p.getLong(key, 0L)
        if (end == 0L) return
        val left = end - System.currentTimeMillis()
        if (left <= 0L) { p.edit().remove(key).apply(); return }
        try { svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME) } catch (e: Exception) { }
        ui.post {
            try { Toast.makeText(svc.applicationContext, "Tony Assistant ne lock kiya hai, " + fmt(left) + " baad khulega", Toast.LENGTH_LONG).show() } catch (e: Exception) { }
        }
    }
}
