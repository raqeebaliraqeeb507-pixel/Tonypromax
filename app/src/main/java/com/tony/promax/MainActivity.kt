package com.tony.promax

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {
    private lateinit var statusText: TextView
    private val handler = Handler(Looper.getMainLooper())
    private val updater = object : Runnable {
        override fun run() {
            statusText.text = TonyService.liveStatus
            handler.postDelayed(this, 400)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!TonyShieldDefense.verifyAndGuard(this)) { finish(); return }
        try {
            com.startapp.sdk.adsbase.StartAppSDK.init(this, "211833984", false)
            com.startapp.sdk.adsbase.StartAppAd.disableSplash()
            val openAd = com.startapp.sdk.adsbase.StartAppAd(this)
            openAd.loadAd(object : com.startapp.sdk.adsbase.adlisteners.AdEventListener {
                override fun onReceiveAd(ad: com.startapp.sdk.adsbase.Ad) { openAd.showAd() }
                override fun onFailedToReceiveAd(ad: com.startapp.sdk.adsbase.Ad?) {
                    TonyDiagnostics.logIssue(this@MainActivity, "Start.io Open Ad", ad?.errorMessage ?: "No fill yet", "نئی App ID کو لائیو ہونے میں چند گھنٹے لگتے ہیں یا انٹرنیٹ چیک کریں")
                }
            })
        } catch (e: Exception) { TonyDiagnostics.logIssue(this, "Start.io Ads", e.message ?: "Init/Show error", "انٹرنیٹ چیک کریں") }
        Thread.setDefaultUncaughtExceptionHandler { _, e ->
            runOnUiThread {
                android.widget.Toast.makeText(this, "Error: ${e.javaClass.simpleName}: ${e.message}", android.widget.Toast.LENGTH_LONG).show()
            }
        }
        val prefs = getSharedPreferences("TonyPrefs", Context.MODE_PRIVATE)

        val scroll = android.widget.ScrollView(this).apply { isFillViewport = true }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(45, 60, 45, 180)
        }

        statusText = TextView(this).apply {
            text = TonyService.liveStatus
            textSize = 18f
            setPadding(0, 0, 0, 40)
        }

        val apiInput = EditText(this).apply {
            hint = "یہاں Gemini API Key پیسٹ کریں (اختیاری)"
            setText(prefs.getString("api_key", ""))
        }

        val saveBtn = Button(this).apply {
            text = "API Key محفوظ کریں"
            setOnClickListener {
                prefs.edit().putString("api_key", apiInput.text.toString().trim()).apply()
                Toast.makeText(this@MainActivity, "✅ دماغ کی چابی محفوظ ہو گئی!", Toast.LENGTH_SHORT).show()
            }
        }

        val startBtn = Button(this).apply {
            text = "اسسٹنٹ آن کریں (START TONY)"
            setOnClickListener { checkPermissionsAndStart() }
        }

        layout.addView(statusText)
        
        val userPrefs = getSharedPreferences("tony_prefs", MODE_PRIVATE)
        val userNameInput = android.widget.EditText(this).apply {
            hint = "اپنا نام لکھیں (خالی چھوڑنے پر ڈاکٹر رقیب علی)"
            setText(userPrefs.getString("user_name", ""))
        }
        val wakeInput = android.widget.EditText(this).apply {
            hint = "Assistant Wake Name (Default: Tony)"
            setText(userPrefs.getString("wake_name", "") ?: "")
        }
        val saveNameBtn = Button(this).apply {
            text = "نام محفوظ کریں (SAVE NAME)"
            setOnClickListener {
                val nm = userNameInput.text.toString().trim()
                userPrefs.edit().putString("user_name", nm).apply()
                val wn = wakeInput.text.toString().trim()
                userPrefs.edit().putString("wake_name", wn).apply()
                prefs.edit().putString("user_name", nm).putString("wake_name", wn).apply()
                android.widget.Toast.makeText(this@MainActivity, if (nm.isEmpty()) "نام ڈاکٹر رقیب علی سیٹ ہو گیا" else "نام $nm محفوظ ہو گیا", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
        layout.addView(userNameInput)
        wakeInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) { }
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) { }
            override fun afterTextChanged(e: android.text.Editable?) { prefs.edit().putString("wake_name", e?.toString()?.trim().orEmpty()).apply() }
        })
        layout.addView(wakeInput)
        val saveWakeBtn = Button(this).apply {
            text = "ٹونی کا نام محفوظ کریں (SAVE WAKE NAME)"
            setOnClickListener {
                val wn = wakeInput.text.toString().trim()
                userPrefs.edit().putString("wake_name", wn).apply()
                prefs.edit().putString("wake_name", wn).apply()
                val isFem = TonyVoiceStyle.autoSelectByName(this@MainActivity, wn)
                val vLabel = if (wn.isEmpty()) "مردانہ آواز" else if (isFem) "خاتون کی آواز" else "مردانہ آواز"
                Toast.makeText(this@MainActivity, if (wn.isEmpty()) "نام Tony سیٹ ہو گیا" else "نام $wn محفوظ ہو گیا ($vLabel لگ گئی)!", Toast.LENGTH_SHORT).show()
            }
        }
        layout.addView(saveWakeBtn)
        layout.addView(saveNameBtn)
        apiInputRef = apiInput
        val getKeyBtn = Button(this).apply {
            text = "Get Key (API Key حاصل کریں)"
            setOnClickListener { openKeyPage() }
        }
        layout.addView(apiInput)
        layout.addView(saveBtn)
        layout.addView(getKeyBtn)
        layout.addView(TonyMayra.buildOfflineBox(this))
        layout.addView(TonyVoiceprint.buildBox(this))
        layout.addView(TonyBubble.buildSwitch(this))
        layout.addView(TonyVoiceStyle.buildBox(this))
        layout.addView(TonySweet.buildBox(this))
        layout.addView(TonyMayra.buildLiveChartBox(this))
        layout.addView(startBtn)
        val offlineSwitch = android.widget.Switch(this).apply {
            text = "آف لائن موڈ (Offline Mode)"
            textSize = 16f
            setPadding(10, 20, 10, 20)
            val isOff = prefs.getBoolean("manual_offline", false)
            isChecked = isOff
            if (isOff) {
                TonyOffline.blockGoogle = true
                TonyOffline.offline = true
            }
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean("manual_offline", checked).apply()
                TonyOffline.setManualOffline(checked)
            }
        }
        layout.addView(offlineSwitch)


        scroll.addView(layout)
        setContentView(scroll)

        val keepViews = listOf<android.view.View>(
            userNameInput, saveNameBtn, wakeInput, saveWakeBtn,
            apiInput, saveBtn, getKeyBtn,
            offlineSwitch
        )
        layout.addView(TonyLive.buildBox(this), 0)
        layout.addView(TonyCallBox.buildBox(this), 1)
        layout.addView(TonyEleven.buildBox(this), 1)
        TonyHome.install(this, layout, statusText, keepViews, startBtn, true)
        try {
            val banner = com.startapp.sdk.ads.banner.Banner(this)
            layout.addView(banner)
            banner.loadAd()
        } catch (e: Exception) { TonyDiagnostics.logIssue(this, "Start.io Banner", e.message ?: "Banner error", "انٹرنیٹ چیک کریں") }

    }

    override fun onOptionsItemSelected(item: android.view.MenuItem): Boolean {
        if (item.itemId == android.R.id.home) { TonyHome.toggle(); return true }
        return super.onOptionsItemSelected(item)
    }

    override fun onResume() {
        TonySimMonitor.ensurePerms(this)
        super.onResume()
        TonyBubble.onResume(this)
        handler.post(updater)
        handler.postDelayed({ tryAutoKey() }, 500)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(updater)
    }

    private var apiInputRef: EditText? = null
    private var lastKeyPage = 0L

    private fun openKeyPage() {
        lastKeyPage = System.currentTimeMillis()
        Toast.makeText(this, "Tap 'Create API Key', copy it, and return here", Toast.LENGTH_LONG).show()
        try { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://aistudio.google.com/app/apikey"))) } catch (e: Exception) { }
    }

    private fun tryAutoKey() {
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            val clip = cm.primaryClip ?: return
            if (clip.itemCount == 0) return
            val txt = clip.getItemAt(0).coerceToText(this)?.toString()?.trim() ?: return
            if (!txt.startsWith("AIza") || txt.length <= 30) return
            val p = getSharedPreferences("TonyPrefs", Context.MODE_PRIVATE)
            if (p.getString("api_key", "") == txt) return
            p.edit().putString("api_key", txt).apply()
            apiInputRef?.setText(txt)
            Toast.makeText(this, "API Key Auto-Applied & Connected!", Toast.LENGTH_LONG).show()
            checkPermissionsAndStart()
        } catch (e: Exception) { }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) tryAutoKey()
    }

    private fun checkPermissionsAndStart() {
        val perms = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.CAMERA,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_CONTACTS, Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG, Manifest.permission.ANSWER_PHONE_CALLS
        )
        if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS)
        val missing = perms.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), 101)
            TonyService.liveStatus = "تمام اجازتیں (Permissions) دے کر دوبارہ بٹن دبائیں"
        } else {
            val i = Intent(this, TonyService::class.java)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
            try {
                com.startapp.sdk.adsbase.StartAppAd.showAd(this)
            } catch (e: Exception) { TonyDiagnostics.logIssue(this, "Start.io Ads", e.message ?: "Init/Show error", "انٹرنیٹ چیک کریں یا Start.io App ID تصدیق کریں") }
        }
    }
}