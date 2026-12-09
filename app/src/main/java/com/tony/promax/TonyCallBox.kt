package com.tony.promax

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView

/** Drawer switch for the call announcer (pref call_announce, read by TonyCall.enabled). */
object TonyCallBox {
    fun buildBox(act: Activity): View {
        val d = act.resources.displayMetrics.density
        val prefs = act.getSharedPreferences("TonyPrefs", android.content.Context.MODE_PRIVATE)
        val box = LinearLayout(act)
        box.orientation = LinearLayout.VERTICAL
        val pd = (12 * d).toInt()
        box.setPadding(pd, pd, pd, pd)
        val g = GradientDrawable()
        g.setColor(Color.parseColor("#22FFFFFF"))
        g.cornerRadius = 14f * d
        g.setStroke((1.2f * d).toInt(), Color.parseColor("#5500E5FF"))
        box.background = g
        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.setMargins(0, (6 * d).toInt(), 0, (10 * d).toInt())
        box.layoutParams = lp

        val sw = Switch(act)
        sw.text = "کال کا اعلان"
        sw.textSize = 16f
        sw.setTextColor(Color.WHITE)
        sw.isChecked = prefs.getBoolean("call_announce", true)
        box.addView(sw, LinearLayout.LayoutParams(-1, -2))

        val st = TextView(act)
        st.textSize = 12f
        st.setTextColor(Color.parseColor("#8896B3"))
        box.addView(st)

        fun refresh() {
            val pr = TonyHealth.callProblems(act)
            st.text = if (!sw.isChecked) "بند ہے" else if (pr.isEmpty()) "آن ہے؛ کال آنے پر ٹونی نام بتائے گا" else "آن ہے مگر: " + pr.joinToString("، ")
        }
        sw.setOnCheckedChangeListener { _, on ->
            prefs.edit().putBoolean("call_announce", on).apply()
            if (on) {
                val need = TonyHealth.callMissingPerms(act)
                if (need.isNotEmpty()) { try { act.requestPermissions(need, 78) } catch (e: Exception) { } }
            }
            refresh()
        }
        box.setOnClickListener { refresh() }
        refresh()
        return box
    }
}
