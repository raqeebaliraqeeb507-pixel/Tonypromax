package com.tony.promax

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Switch
import android.widget.Toast
import java.lang.ref.WeakReference
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sin

/** Glowing draggable floating bubble. Colour/animation follows Tony's status (idle, listening, thinking, speaking, off). */
object TonyBubble {
    private const val IDLE = 0
    private const val LISTEN = 1
    private const val THINK = 2
    private const val SPEAK = 3
    private const val OFF = 4

    private val ui = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var view: BubbleView? = null
    private var lp: WindowManager.LayoutParams? = null
    private var poll: Runnable? = null
    private var swRef: WeakReference<Switch>? = null
    private var guard = false

    private fun prefs(c: Context) = c.getSharedPreferences("TonyPrefs", Context.MODE_PRIVATE)
    fun wanted(c: Context) = prefs(c).getBoolean("bubble_on", false)
    fun canDraw(c: Context) = Settings.canDrawOverlays(c)

    fun sync(c: Context) {
        val app = c.applicationContext
        if (wanted(app) && canDraw(app)) show(app) else hide()
    }

    fun buildSwitch(act: Activity): Switch {
        val s = Switch(act)
        s.text = "Floating Bubble (چمکتا بلبلہ)"
        s.isChecked = wanted(act) && canDraw(act)
        s.setOnCheckedChangeListener { _, on ->
            if (guard) return@setOnCheckedChangeListener
            if (on && !canDraw(act)) {
                prefs(act).edit().putBoolean("bubble_pending", true).apply()
                Toast.makeText(act, "'دوسری ایپس کے اوپر دکھائیں' کی اجازت دے کر واپس آئیں", Toast.LENGTH_LONG).show()
                try { act.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + act.packageName))) } catch (e: Exception) { }
                guard = true; s.isChecked = false; guard = false
                return@setOnCheckedChangeListener
            }
            prefs(act).edit().putBoolean("bubble_on", on).putBoolean("bubble_pending", false).apply()
            sync(act)
        }
        swRef = WeakReference(s)
        return s
    }

    /** call from Activity.onResume: finishes a pending permission grant and refreshes the switch */
    fun onResume(act: Activity) {
        val p = prefs(act)
        if (p.getBoolean("bubble_pending", false) && canDraw(act)) p.edit().putBoolean("bubble_on", true).putBoolean("bubble_pending", false).apply()
        sync(act)
        val s = swRef?.get() ?: return
        val on = wanted(act) && canDraw(act)
        if (s.isChecked != on) { guard = true; s.isChecked = on; guard = false }
    }

    private fun show(app: Context) {
        if (Looper.myLooper() != Looper.getMainLooper()) { ui.post { show(app) }; return }
        if (view != null) return
        try {
            val w = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val d = app.resources.displayMetrics.density
            val size = (92 * d).toInt()
            val p = WindowManager.LayoutParams(size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT)
            p.gravity = Gravity.TOP or Gravity.START
            p.x = prefs(app).getInt("bubble_x", 0)
            p.y = prefs(app).getInt("bubble_y", (160 * d).toInt())
            val v = BubbleView(app)
            attachTouch(app, v, p, w)
            w.addView(v, p)
            wm = w; view = v; lp = p
            val r = object : Runnable {
                override fun run() {
                    val vv = view ?: return
                    vv.setStateFromText(TonyService.liveStatus)
                    ui.postDelayed(this, 350)
                }
            }
            poll = r
            ui.post(r)
        } catch (e: Exception) { view = null }
    }

    fun hide() {
        if (Looper.myLooper() != Looper.getMainLooper()) { ui.post { hide() }; return }
        poll?.let { ui.removeCallbacks(it) }; poll = null
        val v = view ?: return
        v.stopAnim()
        try { wm?.removeView(v) } catch (e: Exception) { }
        view = null; lp = null
    }

    private fun attachTouch(app: Context, v: View, p: WindowManager.LayoutParams, w: WindowManager) {
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var moved = false
        val slop = 10 * app.resources.displayMetrics.density
        v.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = p.x; oy = p.y; moved = false; true }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(e.rawX - sx) > slop || abs(e.rawY - sy) > slop) moved = true
                    if (moved) {
                        p.x = ox + (e.rawX - sx).toInt(); p.y = oy + (e.rawY - sy).toInt()
                        try { w.updateViewLayout(v, p) } catch (x: Exception) { }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        val dm = app.resources.displayMetrics
                        p.x = if (p.x + v.width / 2 < dm.widthPixels / 2) 0 else dm.widthPixels - v.width
                        try { w.updateViewLayout(v, p) } catch (x: Exception) { }
                        prefs(app).edit().putInt("bubble_x", p.x).putInt("bubble_y", p.y).apply()
                    } else {
                        try { app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)) } catch (x: Exception) { }
                    }
                    true
                }
                else -> false
            }
        }
    }

    private class BubbleView(c: Context) : View(c) {
        private var state = IDLE
        private var phase = 0f
        private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
        private val core = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
        private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2400; repeatCount = ValueAnimator.INFINITE
            interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener { phase = it.animatedValue as Float; invalidate() }
        }

        override fun onAttachedToWindow() { super.onAttachedToWindow(); if (!anim.isStarted) anim.start() }
        override fun onDetachedFromWindow() { stopAnim(); super.onDetachedFromWindow() }
        fun stopAnim() { try { anim.cancel() } catch (e: Exception) { } }

        fun setStateFromText(t: String) {
            val s = t.trim()
            val n = when {
                s.contains("بند ہے") -> OFF
                s.startsWith("ٹونی:") -> SPEAK
                s.contains("سوچ") -> THINK
                s.startsWith("آپ") || s.contains("بولیں") || s.contains("سنی جا رہی") -> LISTEN
                else -> IDLE
            }
            if (n != state) { state = n; invalidate() }
        }

        private fun color(): Int = when (state) {
            LISTEN -> Color.parseColor("#2ECC71")
            THINK -> Color.parseColor("#FFB300")
            SPEAK -> Color.parseColor("#E040FB")
            OFF -> Color.parseColor("#7A8190")
            else -> Color.parseColor("#3D8BFF")
        }

        private fun alpha(c: Int, a: Float) = Color.argb((255 * a.coerceIn(0f, 1f)).toInt(), Color.red(c), Color.green(c), Color.blue(c))
        private fun mix(c: Int, t: Int, f: Float) = Color.rgb(
            (Color.red(c) + (Color.red(t) - Color.red(c)) * f).toInt(),
            (Color.green(c) + (Color.green(t) - Color.green(c)) * f).toInt(),
            (Color.blue(c) + (Color.blue(t) - Color.blue(c)) * f).toInt())

        override fun onDraw(cv: Canvas) {
            val cx = width / 2f; val cy = height / 2f
            val r = min(width, height) / 2f
            val body = r * 0.50f
            val col = color()
            val cycles = when (state) { LISTEN -> 2; SPEAK -> 5; THINK -> 2; OFF -> 0; else -> 1 }
            val pulse = if (cycles == 0) 0.3f else (0.5f + 0.5f * sin(2 * PI * cycles * phase).toFloat())
            // glow
            val gr = r * (0.80f + 0.18f * pulse)
            glow.shader = RadialGradient(cx, cy, (gr).coerceAtLeast(1f), intArrayOf(alpha(col, 0.75f), alpha(col, 0.28f), alpha(col, 0f)), floatArrayOf(0.40f, 0.72f, 1f), Shader.TileMode.CLAMP)
            cv.drawCircle(cx, cy, gr, glow)
            // expanding ripples while listening / speaking
            if (state == LISTEN || state == SPEAK) {
                for (k in 0..1) {
                    val f = (phase * cycles + k * 0.5f) % 1f
                    ring.strokeWidth = r * 0.04f
                    ring.color = alpha(col, 0.8f * (1f - f))
                    cv.drawCircle(cx, cy, body + (r * 0.92f - body) * f, ring)
                }
            }
            // core
            core.shader = RadialGradient(cx - body * 0.30f, cy - body * 0.35f, (body * 1.4f).coerceAtLeast(1f),
                intArrayOf(mix(col, Color.WHITE, 0.65f), col, mix(col, Color.BLACK, 0.45f)), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            cv.drawCircle(cx, cy, body, core)
            // thinking spinner
            if (state == THINK) {
                ring.strokeWidth = r * 0.07f
                ring.color = Color.WHITE
                ring.strokeCap = Paint.Cap.ROUND
                val rr = RectF(cx - body * 1.22f, cy - body * 1.22f, cx + body * 1.22f, cy + body * 1.22f)
                cv.drawArc(rr, phase * 720f, 110f, false, ring)
            }
            txt.textSize = body * 0.95f
            cv.drawText("T", cx, cy + body * 0.33f, txt)
        }
    }
}
