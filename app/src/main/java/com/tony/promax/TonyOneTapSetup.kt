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
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

object TonyOneTapSetup {
    fun buildPermissionsFolder(act: Activity): View {
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 20, 24, 20)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1E293B"))
                cornerRadius = 24f
                setStroke(2, Color.parseColor("#38BDF8"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 12, 0, 16) }
        }

        val inner = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, 16, 0, 0)
        }

        val header = TextView(act).apply {
            text = "▸ Tony Pro Max Permissions"
            setTextColor(Color.parseColor("#38BDF8"))
            textSize = 15f
            setOnClickListener {
                val show = inner.visibility != View.VISIBLE
                inner.visibility = if (show) View.VISIBLE else View.GONE
                text = if (show) "▾ Tony Pro Max Permissions" else "▸ Tony Pro Max Permissions"
            }
        }

        fun makeBtn(title: String, action: () -> Unit): Button = Button(act).apply {
            text = title
            setTextColor(Color.WHITE)
            textSize = 13f
            setPadding(20, 16, 20, 16)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0F766E"))
                cornerRadius = 18f
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 10, 0, 0) }
            setOnClickListener { action() }
        }

        inner.addView(makeBtn("⚡ تمام بنیادی پرمیشنز Allow کریں") {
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
            act.requestPermissions(perms.toTypedArray(), 901)
        })

        inner.addView(makeBtn("📱 Display Over Other Apps (اوپر دکھائیں)") {
            try {
                act.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + act.packageName)))
            } catch (_: Exception) {}
        })

        inner.addView(makeBtn("♿ Accessibility (اسکرین کنٹرول آن کریں)") {
            try {
                act.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } catch (_: Exception) {}
        })

        box.addView(header)
        box.addView(inner)
        return box
    }
}
