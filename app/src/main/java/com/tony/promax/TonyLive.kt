package com.tony.promax

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat

/** Drawer box: connect Tony to Live (or disconnect) from a button, and type to him instead of speaking. */
object TonyLive {
    const val ACT_CONNECT = "com.tony.promax.LIVE_CONNECT"
    const val ACT_DISCONNECT = "com.tony.promax.LIVE_DISCONNECT"

    fun send(c: Context, action: String, text: String) {
        val i = Intent(c, TonyService::class.java).setAction(action).putExtra("text", text)
        try { ContextCompat.startForegroundService(c, i) } catch (e: Exception) { try { c.startService(i) } catch (x: Exception) { } }
    }

    private fun bg(color: Int, dp: Float): GradientDrawable {
        val g = GradientDrawable()
        g.setColor(color)
        g.cornerRadius = 14f * dp
        g.setStroke((1.2f * dp).toInt(), Color.parseColor("#5500E5FF"))
        return g
    }

    fun buildBox(act: Activity): View {
        val d = act.resources.displayMetrics.density
        val box = LinearLayout(act)
        box.orientation = LinearLayout.VERTICAL
        val p = (12 * d).toInt()
        box.setPadding(p, p, p, p)
        box.background = bg(Color.parseColor("#22FFFFFF"), d)
        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.setMargins(0, (6 * d).toInt(), 0, (10 * d).toInt())
        box.layoutParams = lp

        val title = TextView(act)
        title.text = "لائیو چیٹ (بغیر بولے)"
        title.textSize = 16f
        title.setTextColor(Color.parseColor("#8DF7FF"))
        box.addView(title)

        val et = EditText(act)
        et.hint = "یہاں لکھیں، پھر Live Connect دبائیں"
        et.setHintTextColor(Color.parseColor("#8896B3"))
        et.setTextColor(Color.WHITE)
        et.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        et.minLines = 2
        et.background = bg(Color.parseColor("#33000000"), d)
        et.setPadding(p, p, p, p)
        val elp = LinearLayout.LayoutParams(-1, -2)
        elp.setMargins(0, (8 * d).toInt(), 0, (6 * d).toInt())
        box.addView(et, elp)

        val on = Button(act)
        on.text = "Live Connect / لکھا ہوا بھیجیں"
        on.setOnClickListener {
            val t = et.text.toString().trim()
            send(act, ACT_CONNECT, t)
            et.setText("")
        }
        box.addView(on, LinearLayout.LayoutParams(-1, -2))

        val off = Button(act)
        off.text = "Live بند کریں"
        off.setOnClickListener { send(act, ACT_DISCONNECT, "") }
        box.addView(off, LinearLayout.LayoutParams(-1, -2))

        val note = TextView(act)
        note.text = "ٹونی جواب آواز میں دے گا؛ رات کو فون کی آواز کم رکھیں۔"
        note.textSize = 12f
        note.setTextColor(Color.parseColor("#8896B3"))
        box.addView(note)
        return box
    }
}
