package com.tony.promax

import android.content.Context
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Base64
import java.io.File
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

object TonyShieldDefense {
    private const val PREF = "TonyShieldVault"
    private const val KEY_SIG = "trusted_sig_hash"
    private var watching = false

    fun startWatchdog(c: Context, onBreach: () -> Unit) {
        if (watching) return
        watching = true
        val h = Handler(Looper.getMainLooper())
        val r = object : Runnable {
            override fun run() {
                if (isExternalAttackDetected(c)) {
                    try {
                        c.applicationContext.getSharedPreferences("TonyPrefs", Context.MODE_PRIVATE)
                            .edit().remove("api_key").apply()
                    } catch (_: Exception) {}
                    onBreach()
                    return
                }
                h.postDelayed(this, 15000L)
            }
        }
        h.postDelayed(r, 15000L)
    }

    fun verifyAndGuard(c: Context): Boolean {
        return try {
            if (isExternalAttackDetected(c)) {
                TonyDiagnostics.logIssue(
                    c,
                    "External Attack Blocked",
                    "باہر سے ڈی بگر یا جعلی ترمیم کا حملہ روکا گیا",
                    "خفیہ والٹ محفوظ کر لیا گیا ہے"
                )
                return false
            }
            true
        } catch (_: Exception) {
            true
        }
    }

    fun isExternalAttackDetected(c: Context): Boolean {
        if (Debug.isDebuggerConnected() || Debug.waitingForDebugger()) return true
        val hookFiles = arrayOf(
            "/data/local/tmp/frida-server",
            "/data/local/tmp/re.frida.server"
        )
        for (path in hookFiles) {
            if (File(path).exists()) return true
        }
        try {
            for (el in Throwable().stackTrace) {
                val cls = el.className.lowercase()
                if (cls.contains("frida") || cls.contains("substrate")) return true
            }
        } catch (_: Exception) {}

        val sp = c.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val curHash = currentCertHash(c)
        if (curHash.isNotEmpty()) {
            val saved = sp.getString(KEY_SIG, "") ?: ""
            if (saved.isEmpty()) {
                sp.edit().putString(KEY_SIG, curHash).apply()
            } else if (saved != curHash) {
                return true
            }
        }
        return false
    }

    private fun currentCertHash(c: Context): String {
        return try {
            val pm = c.packageManager
            val info = if (android.os.Build.VERSION.SDK_INT >= 28) {
                pm.getPackageInfo(c.packageName, android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(c.packageName, android.content.pm.PackageManager.GET_SIGNATURES)
            }
            val bytes = if (android.os.Build.VERSION.SDK_INT >= 28) {
                info.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
            } else {
                @Suppress("DEPRECATION")
                info.signatures?.firstOrNull()?.toByteArray()
            } ?: return ""
            val md = MessageDigest.getInstance("SHA-256")
            Base64.encodeToString(md.digest(bytes), Base64.NO_WRAP)
        } catch (_: Exception) { "" }
    }

    fun encryptSecret(c: Context, plain: String): String {
        return try {
            val key = deriveKey(c)
            val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            Base64.encodeToString(cipher.doFinal(plain.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        } catch (_: Exception) { plain }
    }

    fun decryptSecret(c: Context, encoded: String): String {
        return try {
            val key = deriveKey(c)
            val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, key)
            String(cipher.doFinal(Base64.decode(encoded, Base64.NO_WRAP)), Charsets.UTF_8)
        } catch (_: Exception) { encoded }
    }

    private fun deriveKey(c: Context): SecretKeySpec {
        val aid = Settings.Secure.getString(c.contentResolver, Settings.Secure.ANDROID_ID) ?: "TonyProMaxKey"
        val md = MessageDigest.getInstance("SHA-256")
        val raw = md.digest((c.packageName + ":" + aid).toByteArray(Charsets.UTF_8))
        return SecretKeySpec(raw.copyOf(16), "AES")
    }
}
