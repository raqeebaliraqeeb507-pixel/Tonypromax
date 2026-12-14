package com.tony.promax

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.Toast

object TonyOneTapSetup {
    fun buildButton(act: Activity): View {
        return Button(act).apply {
            text = "⚡ تمام ضروری سیٹنگز ایک ساتھ آن کریں"
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(24, 22, 24, 22)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0D9488"))
                cornerRadius = 24f
            }
            setOnClickListener { runAll(act) }
        }
    }

    fun runAll(act: Activity) {
        val perms = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.SEND_SMS,
            Manifest.permission.READ_SMS,
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.CAMERA
        )
        if (Build.VERSION.SDK_INT >= 26) perms.add(Manifest.permission.ANSWER_PHONE_CALLS)
        if (Build.VERSION.SDK_INT >= 31) perms.add(Manifest.permission.BLUETOOTH_CONNECT)

        val missing = perms.filter { act.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) {
            act.requestPermissions(missing.toTypedArray(), 901)
            Toast.makeText(act, "پہلے تمام اجازتیں (Allow) دیں، پھر دوبارہ دبائیں", Toast.LENGTH_LONG).show()
            return
        }

        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(act)) {
            Toast.makeText(act, "براہِ کرم Display over other apps آن کریں", Toast.LENGTH_LONG).show()
            try {
                act.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + act.packageName)))
            } catch (_: Exception) {}
            return
        }

        val enabledAcc = Settings.Secure.getString(act.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        if (!enabledAcc.contains(act.packageName)) {
            Toast.makeText(act, "اب Tony Pro Max کی Accessibility آن کریں", Toast.LENGTH_LONG).show()
            try {
                act.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } catch (_: Exception) {}
            return
        }

        Toast.makeText(act, "ماشاءاللہ! تمام ضروری سیٹنگز پہلے سے 100% آن ہیں ✅", Toast.LENGTH_LONG).show()
    }
}
