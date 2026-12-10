package com.tony.promax

import android.content.ComponentName
import android.content.Context
import android.provider.Settings

object TonyA11yToggle {
    fun canWriteSecure(c: Context): Boolean =
        c.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    fun setEnabled(c: Context, serviceClass: Class<*>, enable: Boolean): Boolean {
        if (!canWriteSecure(c)) return false
        return try {
            val cr = c.contentResolver
            val full = ComponentName(c.packageName, serviceClass.name).flattenToString()
            val short = ComponentName(c.packageName, serviceClass.name).flattenToShortString()
            val cur = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            val list = cur.split(':').map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
            list.removeAll { it.equals(full, true) || it.equals(short, true) }
            if (enable) list.add(full)
            Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, list.joinToString(":"))
            if (enable) {
                Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            } else if (list.isEmpty()) {
                Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 0)
            }
            true
        } catch (_: Exception) {
            false
        }
    }
}
