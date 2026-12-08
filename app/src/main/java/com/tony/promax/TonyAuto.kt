package com.tony.promax

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * Tony does his own prerequisites:
 *  - screen tools: accessibility is switched ON by Tony (needs the one-time WRITE_SECURE_SETTINGS grant) and
 *    switched OFF again 45 s after the last screen task, but only if Tony himself turned it on.
 *  - ordinary permissions (SMS, contacts, calls): a small Allow window opens by itself; they stay on.
 */
object TonyAuto {
    private val ui = Handler(Looper.getMainLooper())
    private const val IDLE_MS = 45000L
    private const val PREFS = "TonyAuto"
    private val SCREEN = Regex("(?i)(screen|click|tap|swipe|scroll|type_text|read_ui|quick_toggle|press|global_action|wa_msg|whatsapp)")
    private var offRun: Runnable? = null

    val CORE = arrayOf(
        "android.permission.SEND_SMS", "android.permission.READ_CONTACTS", "android.permission.ANSWER_PHONE_CALLS",
        "android.permission.READ_PHONE_STATE", "android.permission.READ_CALL_LOG", "android.permission.RECEIVE_SMS", "android.permission.READ_SMS"
    )

    private fun flag(c: Context, v: Boolean? = null): Boolean {
        val p = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (v != null) p.edit().putBoolean("a11y_by_tony", v).apply()
        return p.getBoolean("a11y_by_tony", false)
    }

    /** call before any tool/action; does nothing unless the name looks like a screen task */
    fun beforeTool(c: Context, name: String) {
        try { if (SCREEN.containsMatchIn(name)) ensureA11y(c) } catch (e: Exception) { }
    }

    fun ensureA11y(c: Context): Boolean {
        val ctx = c.applicationContext
        if (TonyAccessService.instance != null) { touch(ctx); return true }
        if (!TonyAccessCtl.canWrite(ctx)) return false
        TonyAccessCtl.set(ctx, true)
        flag(ctx, true)
        val limit = if (Looper.myLooper() == Looper.getMainLooper()) 1500L else 3500L
        val t0 = SystemClock.uptimeMillis()
        while (TonyAccessService.instance == null && SystemClock.uptimeMillis() - t0 < limit) { try { Thread.sleep(120) } catch (e: Exception) { } }
        touch(ctx)
        return TonyAccessService.instance != null
    }

    /** restart the idle timer; when it fires Tony switches the screen access off again */
    fun touch(c: Context) {
        val ctx = c.applicationContext
        if (!flag(ctx)) return
        offRun?.let { ui.removeCallbacks(it) }
        val r = Runnable {
            Thread {
                try { if (flag(ctx) && TonyAccessCtl.canWrite(ctx)) { TonyAccessCtl.set(ctx, false); flag(ctx, false) } } catch (e: Exception) { }
            }.start()
        }
        offRun = r
        ui.postDelayed(r, IDLE_MS)
    }

    fun missing(c: Context, perms: Array<String>): Array<String> =
        perms.filter { c.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }.toTypedArray()

    /** opens a small Allow window for whatever is missing; true if a window was opened */
    fun askPerms(c: Context, perms: Array<String>): Boolean {
        val need = missing(c, perms)
        if (need.isEmpty()) return false
        return try {
            c.applicationContext.startActivity(Intent(c.applicationContext, TonyPermActivity::class.java)
                .putExtra("perms", need).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (e: Exception) { false }
    }
}
