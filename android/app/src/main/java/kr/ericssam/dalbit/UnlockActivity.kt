package kr.ericssam.dalbit

import android.app.Activity
import android.app.KeyguardManager
import android.os.Bundle

/**
 * Turns the screen on over the lock screen and asks the system to dismiss the keyguard. With a secure lock the
 * system shows its own unlock prompt (face, fingerprint or PIN) — Dalbit never enters a PIN itself.
 */
class UnlockActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        val km = getSystemService(KeyguardManager::class.java)
        if (!km.isKeyguardLocked) { finish(); return }
        km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() = finish()
            override fun onDismissCancelled() = finish()
            override fun onDismissError() = finish()
        })
    }
}
