package com.tony.promax

import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle

/** transparent window that only asks for runtime permissions and closes itself */
class TonyPermActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val want = intent.getStringArrayExtra("perms") ?: arrayOf()
        val need = want.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }.toTypedArray()
        if (need.isEmpty()) { finish(); return }
        try { requestPermissions(need, 77) } catch (e: Exception) { finish() }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        finish()
    }
}
