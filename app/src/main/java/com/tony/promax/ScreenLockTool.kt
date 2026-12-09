package com.tony.promax

import android.accessibilityservice.AccessibilityService
import android.os.Build

/** Locks the phone screen through the Tony accessibility service (GLOBAL_ACTION_LOCK_SCREEN, Android 9+). */
object ScreenLockTool {
    fun lock(): String {
        if (Build.VERSION.SDK_INT < 28) return "NEED: screen lock ke liye Android 9 ya upar chahiye"
        val s = TonyAccessService.instance ?: return "NEED: accessibility band hai, screen access on karni hogi"
        return try {
            if (s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)) "OK: screen lock ho gayi" else "ERROR: screen lock nahi ho saki"
        } catch (e: Exception) { "ERROR: " + e.message }
    }
}
