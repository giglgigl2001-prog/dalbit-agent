package kr.ericssam.dalbit

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * App settings. The Claude API key is encrypted with an Android Keystore key, which never leaves the phone;
 * backups are off in the manifest. Dalbit runs on the phone alone: no PC relay.
 */
object Prefs {
    private const val FILE = "dalbit"
    private const val KEY_ALIAS = "dalbit_token_key"

    private fun sp(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    // AI model and reasoning depth
    fun model(c: Context): String = sp(c).getString("model", "claude-sonnet-5-5") ?: "claude-sonnet-5-5"
    fun setModel(c: Context, v: String) = sp(c).edit().putString("model", v).apply()
    fun effort(c: Context): String = sp(c).getString("effort", "low") ?: "low"
    fun setEffort(c: Context, v: String) = sp(c).edit().putString("effort", v).apply()

    // Wake word ("달빛") and reading results aloud
    fun wake(c: Context): Boolean = sp(c).getBoolean("wake", false)
    fun setWake(c: Context, v: Boolean) = sp(c).edit().putBoolean("wake", v).apply()
    fun speak(c: Context): Boolean = sp(c).getBoolean("speak", true)
    fun setSpeak(c: Context, v: Boolean) = sp(c).edit().putBoolean("speak", v).apply()
    /** Keep listening for the wake word while the screen is off or locked. */
    fun listenScreenOff(c: Context): Boolean = sp(c).getBoolean("listen_off", true)
    fun setListenScreenOff(c: Context, v: Boolean) = sp(c).edit().putBoolean("listen_off", v).apply()
    /** Say each step aloud while working. */
    fun reportSteps(c: Context): Boolean = sp(c).getBoolean("report_steps", true)
    fun setReportSteps(c: Context, v: Boolean) = sp(c).edit().putBoolean("report_steps", v).apply()

    /** Ask before pressing a message "보내기/전송" button. On by default for safety; paying/deleting/posting always ask. */
    fun askBeforeSend(c: Context): Boolean = sp(c).getBoolean("ask_send", true)
    fun setAskBeforeSend(c: Context, v: Boolean) = sp(c).edit().putBoolean("ask_send", v).apply()

    fun consented(c: Context): Set<String> = sp(c).getStringSet("consented", emptySet()) ?: emptySet()
    fun addConsent(c: Context, pkg: String) =
        sp(c).edit().putStringSet("consented", consented(c) + pkg).apply()
    fun clearConsents(c: Context) = sp(c).edit().remove("consented").apply()

    fun history(c: Context): List<String> =
        (sp(c).getString("history", "") ?: "").split('\n').filter { it.isNotBlank() }
    fun addHistory(c: Context, line: String) {
        val list = (listOf(line) + history(c)).take(30)
        sp(c).edit().putString("history", list.joinToString("\n")).apply()
    }

    // ---- Claude API key
    fun apiKey(c: Context): String? = dec(c, "ak")
    fun setApiKey(c: Context, key: String) = enc(c, "ak", key.trim())
    fun clearApiKey(c: Context) = sp(c).edit().remove("ak").remove("ak_iv").apply()
    /** Workspace for user-scoped keys (sk-ant-usr...). Other keys ignore it. */
    fun workspaceId(c: Context): String = sp(c).getString("ws", ClaudeBrain.DEFAULT_WORKSPACE) ?: ""
    fun setWorkspaceId(c: Context, v: String) = sp(c).edit().putString("ws", v.trim()).apply()

    /** Drops what the removed PC relay left behind (address and its token). */
    fun forgetRelay(c: Context) = sp(c).edit().remove("relay").remove("tok").remove("tok_iv").apply()

    // ---- Keystore AES-GCM
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return gen.generateKey()
    }

    private fun enc(c: Context, name: String, value: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val out = cipher.doFinal(value.toByteArray())
        sp(c).edit()
            .putString("${name}_iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putString(name, Base64.encodeToString(out, Base64.NO_WRAP))
            .apply()
    }

    private fun dec(c: Context, name: String): String? {
        val iv = sp(c).getString("${name}_iv", null) ?: return null
        val data = sp(c).getString(name, null) ?: return null
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
            String(cipher.doFinal(Base64.decode(data, Base64.NO_WRAP)))
        } catch (e: Exception) {
            null
        }
    }
}
