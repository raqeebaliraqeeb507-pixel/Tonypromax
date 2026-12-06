package com.tony.promax

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.CompoundButton
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import java.lang.ref.WeakReference
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/** Futuristic home screen: cyber background, spinning neon AI orb, glass inputs, hamburger drawer with every other setting. */
object TonyHome {
    private var drawerRef: WeakReference<DrawerLayout>? = null
    private var actRef: WeakReference<AppCompatActivity>? = null
    private var density = 1f
    var badge = false
    private var pm = 1f
    private var rm = 1f

    fun loadTune(c: Context) {
        val p = c.getSharedPreferences("TonyPrefs", Context.MODE_PRIVATE)
        pm = p.getInt("tune_pitch", 100) / 100f
        rm = p.getInt("tune_rate", 100) / 100f
    }
    fun pitchMul(): Float = pm
    fun rateMul(): Float = rm
    fun tuneKey(): String = "$pm/$rm"

    fun toggle() {
        val d = drawerRef?.get() ?: return
        if (d.isDrawerOpen(GravityCompat.START)) d.closeDrawer(GravityCompat.START) else d.openDrawer(GravityCompat.START)
    }

    /** red dot on the ☰ icon (used by the updater) */
    fun updateBadgeState(on: Boolean) {
        badge = on
        val a = actRef?.get() ?: return
        a.runOnUiThread { a.supportActionBar?.setHomeAsUpIndicator(HamburgerDrawable(density, badge)) }
    }

    private fun dp(x: Int) = (x * density).toInt()

    fun install(act: AppCompatActivity, layout: LinearLayout, status: TextView, keep: List<View>, startBtn: View, tune: Boolean) {
        density = act.resources.displayMetrics.density
        actRef = WeakReference(act)
        loadTune(act)
        val all = ArrayList<View>()
        for (i in 0 until layout.childCount) all.add(layout.getChildAt(i))
        layout.removeAllViews()
        val home = HashSet<View>(keep); home.add(status)
        val drawerItems = all.filter { it !in home && it !== startBtn }

        act.window.statusBarColor = Color.parseColor("#05080F")
        act.window.navigationBarColor = Color.parseColor("#05080F")
        act.window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        val root = DrawerLayout(act)
        val content = FrameLayout(act)
        content.addView(CyberBgView(act), FrameLayout.LayoutParams(-1, -1))

        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(18), dp(8), dp(18), dp(10))

        status.setTextColor(Color.parseColor("#8DF7FF"))
        status.textSize = 18f
        status.gravity = Gravity.CENTER
        status.setPadding(0, dp(10), 0, dp(4))
        status.setShadowLayer(18f, 0f, 0f, Color.parseColor("#00E5FF"))
        col.addView(status, LinearLayout.LayoutParams(-1, -2))

        val orb = OrbView(act)
        orb.minimumHeight = dp(170)
        orb.setOnClickListener { startBtn.performClick() }
        col.addView(orb, LinearLayout.LayoutParams(-1, 0, 1f))

        val hint = TextView(act)
        hint.text = "دائرے کو دبائیں = اسسٹنٹ آن   •   ☰ = سیٹنگز"
        hint.textSize = 12f
        hint.gravity = Gravity.CENTER
        hint.setTextColor(Color.parseColor("#7F93B8"))
        hint.setPadding(0, 0, 0, dp(8))
        col.addView(hint, LinearLayout.LayoutParams(-1, -2))

        val inner = LinearLayout(act)
        inner.orientation = LinearLayout.VERTICAL
        for (v in keep) {
            glass(v)
            val lp = LinearLayout.LayoutParams(-1, -2)
            lp.setMargins(0, dp(5), 0, dp(5))
            inner.addView(v, lp)
        }
        val sc = ScrollView(act)
        sc.isFillViewport = false
        sc.addView(inner)
        col.addView(sc, LinearLayout.LayoutParams(-1, -2))
        content.addView(col, FrameLayout.LayoutParams(-1, -1))

        // ---- drawer ----
        val dcol = LinearLayout(act)
        dcol.orientation = LinearLayout.VERTICAL
        dcol.setPadding(dp(16), dp(24), dp(16), dp(24))
        val head = TextView(act)
        head.text = "☰  Tony Pro Max — سیٹنگز"
        head.textSize = 20f
        head.setTextColor(Color.parseColor("#8DF7FF"))
        head.typeface = Typeface.DEFAULT_BOLD
        head.setPadding(0, 0, 0, dp(14))
        dcol.addView(head)
        glass(startBtn)
        dcol.addView(startBtn, LinearLayout.LayoutParams(-1, -2))
        for (v in drawerItems) { restyle(v); dcol.addView(v) }
        if (tune) dcol.addView(buildTune(act))
        val ds = ScrollView(act)
        ds.setBackgroundColor(Color.parseColor("#F2070C18"))
        ds.addView(dcol)

        root.addView(content, DrawerLayout.LayoutParams(-1, -1))
        root.addView(ds, DrawerLayout.LayoutParams(dp(310), -1, Gravity.START))
        root.setScrimColor(Color.parseColor("#99000000"))
        drawerRef = WeakReference(root)
        act.setContentView(root)

        val ab = act.supportActionBar
        if (ab != null) {
            ab.setBackgroundDrawable(ColorDrawable(Color.parseColor("#0A0F1E")))
            ab.setDisplayHomeAsUpEnabled(true)
            ab.setHomeAsUpIndicator(HamburgerDrawable(density, badge))
        } else {
            val b = TextView(act)
            b.text = "☰"
            b.textSize = 26f
            b.setTextColor(Color.WHITE)
            b.setPadding(dp(14), dp(10), dp(14), dp(10))
            b.setOnClickListener { toggle() }
            content.addView(b, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START))
        }
    }

    // ---------- glass styling ----------
    private fun glassBg(): GradientDrawable {
        val g = GradientDrawable()
        g.cornerRadius = 16 * density
        g.setColor(Color.parseColor("#59101A30"))
        g.setStroke((1.2f * density).toInt().coerceAtLeast(1), Color.parseColor("#6600E5FF"))
        return g
    }

    private fun glass(v: View) {
        val bg = glassBg()
        v.background = if (v is Button) RippleDrawable(ColorStateList.valueOf(Color.parseColor("#3300E5FF")), bg, null) else bg
        if (v is TextView) {
            v.setTextColor(Color.WHITE)
            v.setHintTextColor(Color.parseColor("#9AA9CC"))
            v.setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        if (v is Button) { v.isAllCaps = false; v.stateListAnimator = null }
    }

    private fun restyle(v: View) {
        if (v is ViewGroup) { for (i in 0 until v.childCount) restyle(v.getChildAt(i)); return }
        if (v is CompoundButton) { v.setTextColor(Color.WHITE); return }
        if (v is Button) {
            glass(v)
            val lp = v.layoutParams
            if (lp is ViewGroup.MarginLayoutParams) lp.setMargins(0, dp(4), 0, dp(4))
            return
        }
        if (v is TextView) v.setTextColor(Color.parseColor("#C9D6F2"))
    }

    // ---------- voice tuning sliders ----------
    private fun buildTune(act: AppCompatActivity): View {
        val box = LinearLayout(act)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(0, dp(18), 0, dp(10))
        val t = TextView(act)
        t.text = "🎚 آواز کی رفتار اور پچ (Voice Tuning)"
        t.textSize = 16f
        t.setTextColor(Color.parseColor("#8DF7FF"))
        box.addView(t)
        val p = act.getSharedPreferences("TonyPrefs", Context.MODE_PRIVATE)
        fun slider(title: String, key: String, def: Int, apply: (Float) -> Unit) {
            val lab = TextView(act)
            val cur = p.getInt(key, def)
            lab.text = title + ": " + cur + "%"
            lab.setTextColor(Color.WHITE)
            lab.setPadding(0, dp(8), 0, 0)
            val sb = SeekBar(act)
            sb.max = 100
            sb.progress = cur - 50
            sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, v: Int, fromUser: Boolean) {
                    val pct = 50 + v
                    lab.text = title + ": " + pct + "%"
                    if (fromUser) { p.edit().putInt(key, pct).apply(); apply(pct / 100f) }
                }
                override fun onStartTrackingTouch(s: SeekBar?) { }
                override fun onStopTrackingTouch(s: SeekBar?) { }
            })
            box.addView(lab); box.addView(sb)
        }
        slider("پچ (Pitch)", "tune_pitch", 100) { pm = it }
        slider("رفتار (Speed)", "tune_rate", 100) { rm = it }
        return box
    }

    // ---------- ☰ icon with optional red badge ----------
    private class HamburgerDrawable(private val d: Float, private val badge: Boolean) : Drawable() {
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; strokeCap = Paint.Cap.ROUND; strokeWidth = 2.4f * d }
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FF1744") }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0A0F1E") }
        override fun getIntrinsicWidth() = (28 * d).toInt()
        override fun getIntrinsicHeight() = (28 * d).toInt()
        override fun draw(c: Canvas) {
            val b = bounds
            val w = b.width() * 0.62f
            val x0 = b.exactCenterX() - w / 2f
            val cy = b.exactCenterY()
            val gap = b.height() * 0.22f
            for (i in -1..1) c.drawLine(x0, cy + i * gap, x0 + w, cy + i * gap, line)
            if (badge) {
                val cx = b.right - 5f * d
                val cyy = b.top + 6f * d
                c.drawCircle(cx, cyy, 6f * d, ring)
                c.drawCircle(cx, cyy, 4.6f * d, dot)
            }
        }
        override fun setAlpha(a: Int) { }
        override fun setColorFilter(cf: android.graphics.ColorFilter?) { }
        @Suppress("OVERRIDE_DEPRECATION")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    // ---------- cyber background ----------
    private class CyberBgView(c: Context) : View(c) {
        private val d = c.resources.displayMetrics.density
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rnd = Random(7)
        private val px = FloatArray(40) { rnd.nextFloat() }
        private val py = FloatArray(40) { rnd.nextFloat() }
        private val ps = FloatArray(40) { 0.015f + rnd.nextFloat() * 0.04f }
        private var bg: LinearGradient? = null
        private var vig: RadialGradient? = null
        private var vis = true
        private val t0 = System.nanoTime()

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            bg = LinearGradient(0f, 0f, 0f, h.toFloat(), intArrayOf(Color.parseColor("#02040A"), Color.parseColor("#0A1230"), Color.parseColor("#031018")), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
            vig = RadialGradient(w / 2f, h / 2f, (Math.max(w).coerceAtLeast(1f), h) * 0.75f, intArrayOf(0x00000000, 0x00000000, 0xCC000000.toInt()), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        }

        override fun onWindowVisibilityChanged(v: Int) { super.onWindowVisibilityChanged(v); vis = v == VISIBLE; if (vis) postInvalidateOnAnimation() }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            val t = (System.nanoTime() - t0) / 1e9f
            p.shader = bg; p.style = Paint.Style.FILL
            c.drawRect(0f, 0f, w, h, p)
            p.shader = null
            // grid
            val sp = 38f * d
            p.color = Color.argb(26, 0, 229, 255); p.strokeWidth = 1f
            var x = 0f
            while (x < w) { c.drawLine(x, 0f, x, h, p); x += sp }
            var y = (t * 10f * d) % sp
            while (y < h) { c.drawLine(0f, y, w, y, p); y += sp }
            // scan line
            val sy = ((t / 6f) % 1f) * (h + 160f * d) - 80f * d
            p.shader = LinearGradient(0f, sy - 60f * d, 0f, sy + 60f * d, intArrayOf(0x0000E5FF, 0x3300E5FF, 0x0000E5FF), null, Shader.TileMode.CLAMP)
            c.drawRect(0f, sy - 60f * d, w, sy + 60f * d, p)
            p.shader = null
            // particles
            for (i in px.indices) {
                val yy = ((py[i] - t * ps[i]) % 1f + 1f) % 1f
                val tw = 0.5f + 0.5f * sin(t * 2f + i).toFloat()
                p.color = Color.argb((40 + 120 * tw).toInt(), 120, 240, 255)
                c.drawCircle(px[i] * w, yy * h, (1.2f + (i % 3)) * d, p)
            }
            // HUD corners
            p.color = Color.argb(150, 0, 229, 255); p.strokeWidth = 2f * d; p.style = Paint.Style.STROKE
            val m = 14f * d; val l = 26f * d
            c.drawLine(m, m, m + l, m, p); c.drawLine(m, m, m, m + l, p)
            c.drawLine(w - m, m, w - m - l, m, p); c.drawLine(w - m, m, w - m, m + l, p)
            c.drawLine(m, h - m, m + l, h - m, p); c.drawLine(m, h - m, m, h - m - l, p)
            c.drawLine(w - m, h - m, w - m - l, h - m, p); c.drawLine(w - m, h - m, w - m, h - m - l, p)
            p.style = Paint.Style.FILL
            p.shader = vig
            c.drawRect(0f, 0f, w, h, p)
            p.shader = null
            if (vis) postInvalidateDelayed(40)
        }
    }

    // ---------- the rotating neon AI orb ----------
    private class OrbView(c: Context) : View(c) {
        private val d = c.resources.displayMetrics.density
        private val colors = intArrayOf(Color.parseColor("#00E5FF"), Color.parseColor("#2979FF"), Color.parseColor("#7C4DFF"),
            Color.parseColor("#FF4081"), Color.parseColor("#FF9100"), Color.parseColor("#00E676"), Color.parseColor("#00E5FF"))
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
        private var sweep: SweepGradient? = null
        private var last = System.nanoTime()
        private var a1 = 0f; private var a2 = 0f; private var a3 = 0f; private var ph = 0f
        private var speed = 30f
        private var state = 0
        private var stateAt = 0L
        private var vis = true

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { sweep = SweepGradient(w / 2f, h / 2f, colors, null) }
        override fun onWindowVisibilityChanged(v: Int) { super.onWindowVisibilityChanged(v); vis = v == VISIBLE; if (vis) postInvalidateOnAnimation() }

        private fun stateOf(): Int {
            val s = TonyService.liveStatus.trim()
            return when {
                s.contains("بند ہے") -> 4
                s.startsWith("ٹونی:") -> 3
                s.contains("سوچ") -> 2
                s.startsWith("آپ") || s.contains("بولیں") || s.contains("سنی جا رہی") -> 1
                else -> 0
            }
        }

        override fun onDraw(cv: Canvas) {
            val now = System.nanoTime()
            val dt = min(0.05f, (now - last) / 1e9f)
            last = now
            if (now - stateAt > 250_000_000L) { state = stateOf(); stateAt = now }
            val target = when (state) { 1 -> 110f; 2 -> 150f; 3 -> 210f; 4 -> 8f; else -> 32f }
            val amp = when (state) { 1 -> 0.07f; 2 -> 0.05f; 3 -> 0.11f; 4 -> 0.015f; else -> 0.035f }
            val freq = when (state) { 1 -> 1.6f; 2 -> 1.2f; 3 -> 3.2f; 4 -> 0.3f; else -> 0.55f }
            speed += (target - speed) * min(1f, dt * 3f)
            a1 += speed * dt; a2 -= speed * 0.7f * dt; a3 += speed * 1.7f * dt
            ph += dt * freq * (2f * PI.toFloat())
            val pulse = 1f + amp * sin(ph)
            val dim = if (state == 4) 0.35f else 1f
            val cx = width / 2f; val cy = height / 2f
            val R = min(width, height) / 2f * 0.94f
            // ambient glow
            fill.shader = RadialGradient(cx, cy, (R * 1.12f).coerceAtLeast(1f), intArrayOf(Color.argb((110 * dim).toInt(), 0, 229, 255), Color.argb((60 * dim).toInt(), 124, 77, 255), 0), floatArrayOf(0.55f, 0.82f, 1f), Shader.TileMode.CLAMP)
            cv.drawCircle(cx, cy, R * 1.12f, fill)
            fill.shader = null
            ring.shader = sweep
            ring.alpha = (255 * dim).toInt()
            // outer segmented ring
            ring.strokeWidth = 5f * d
            ring.pathEffect = DashPathEffect(floatArrayOf(34f * d, 12f * d), 0f)
            cv.save(); cv.rotate(a1, cx, cy)
            cv.drawCircle(cx, cy, R * 0.96f * pulse, ring)
            cv.restore()
            // middle ring, opposite direction
            ring.strokeWidth = 3.2f * d
            ring.pathEffect = DashPathEffect(floatArrayOf(90f * d, 18f * d, 8f * d, 18f * d), 0f)
            cv.save(); cv.rotate(a2, cx, cy)
            cv.drawCircle(cx, cy, R * 0.80f, ring)
            cv.restore()
            // inner fast ring
            ring.strokeWidth = 2f * d
            ring.pathEffect = DashPathEffect(floatArrayOf(10f * d, 8f * d), 0f)
            cv.save(); cv.rotate(a3, cx, cy)
            cv.drawCircle(cx, cy, R * 0.64f, ring)
            cv.restore()
            // thinking spinner arc
            if (state == 2) {
                ring.pathEffect = null; ring.strokeWidth = 6f * d
                cv.save(); cv.rotate(a3 * 1.4f, cx, cy)
                cv.drawArc(RectF(cx - R * 0.52f, cy - R * 0.52f, cx + R * 0.52f, cy + R * 0.52f), 0f, 110f, false, ring)
                cv.restore()
            }
            ring.pathEffect = null; ring.shader = null
            // tick marks
            ring.color = Color.argb((110 * dim).toInt(), 140, 240, 255); ring.strokeWidth = 1.6f * d
            cv.save(); cv.rotate(a1 * 0.25f, cx, cy)
            for (i in 0 until 60) {
                val len = if (i % 5 == 0) 9f * d else 4f * d
                cv.drawLine(cx, cy - R * 0.90f, cx, cy - R * 0.90f + len, ring)
                cv.rotate(6f, cx, cy)
            }
            cv.restore()
            // glowing core
            val cr = R * 0.46f * pulse
            fill.shader = RadialGradient(cx, cy, (cr).coerceAtLeast(1f), intArrayOf(Color.argb((250 * dim).toInt(), 255, 255, 255), Color.argb((190 * dim).toInt(), 0, 229, 255), Color.argb((60 * dim).toInt(), 41, 121, 255), 0), floatArrayOf(0f, 0.35f, 0.75f, 1f), Shader.TileMode.CLAMP)
            cv.drawCircle(cx, cy, cr, fill)
            fill.shader = null
            txt.textSize = R * 0.26f
            txt.alpha = (255 * dim).toInt()
            txt.setShadowLayer(14f, 0f, 0f, Color.parseColor("#00E5FF"))
            cv.drawText("TONY", cx, cy + R * 0.09f, txt)
            if (vis) postInvalidateOnAnimation()
        }
    }
}
