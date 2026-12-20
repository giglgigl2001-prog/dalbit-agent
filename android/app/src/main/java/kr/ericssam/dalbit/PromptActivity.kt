package kr.ericssam.dalbit

import android.app.Activity
import android.app.KeyguardManager
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import kr.ericssam.dalbit.Ui.dp
import java.lang.ref.WeakReference

/**
 * Confirm / consent / question card shown while a task runs, also over the lock screen. Answers AgentRunner; for voice
 * tasks the owner may answer aloud instead, and the card then closes by itself.
 */
class PromptActivity : Activity() {
    companion object {
        @Volatile private var current: WeakReference<PromptActivity>? = null

        /** Closes the card for prompt [id] if it is still open (it was answered by voice or timed out). */
        fun closeIfOpen(id: Int) {
            Handler(Looper.getMainLooper()).post {
                current?.get()?.takeIf { it.promptId == id && !it.isFinishing }?.let { it.answered = true; it.finish() }
            }
        }
    }

    private var answered = false
    private var promptId = 0

    private var yesButton: View? = null
    private var lockNote: View? = null
    /** Paying, deleting, posting, installing: approved only by a tap on an unlocked phone (never by voice). */
    private var highRisk = false
    /** These need the phone unlocked: the high-risk ones, consent and file moves (anyone near a locked phone could answer). */
    private var needsUnlock = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Shown over the lock screen so the user notices; approvals that need an unlock stay disabled until then.
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        setFinishOnTouchOutside(false)
        // Another app's overlay must never cover this card and trick a tap (tapjacking).
        if (Build.VERSION.SDK_INT >= 31) window.setHideOverlayWindows(true)
        val c = this
        val kind = intent.getStringExtra("kind") ?: "confirm"
        val message = intent.getStringExtra("message") ?: ""
        promptId = intent.getIntExtra("id", 0)
        highRisk = kind == "confirm"
        needsUnlock = highRisk || kind == "consent" || kind == "move"
        current = WeakReference(this)

        val (iconRes, tint, title) = when (kind) {
            "ask" -> Triple(R.drawable.ic_help, Ui.ACCENT_TXT, "Dalbit이 묻습니다")
            "consent" -> Triple(R.drawable.ic_shield, Ui.ACCENT_TXT, "외부 AI로 보내도 될까요?")
            "move" -> Triple(R.drawable.ic_folder, Ui.WARN, "옮기기 전에 확인해 주세요")
            "confirm_send" -> Triple(R.drawable.ic_warning, Ui.ACCENT_TXT, "보내기 전에 확인해 주세요")
            else -> Triple(R.drawable.ic_warning, Ui.WARN, "누르기 전에 확인해 주세요")
        }
        val card = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.shape(Ui.SURF, dp(c, 28).toFloat())
            setPadding(dp(c, 24), dp(c, 26), dp(c, 24), dp(c, 20))
        }
        card.addView(Ui.iconBadge(c, iconRes, tint, 48))
        card.addView(Ui.text(c, title, 20f, Ui.TEXT, bold = true).apply { setPadding(0, dp(c, 16), 0, dp(c, 8)) })
        card.addView(Ui.text(c, message, 15f, Ui.TEXT2))
        if (highRisk) {
            card.addView(Ui.text(c, "중요한 동작이라 말로는 승인할 수 없습니다. 직접 눌러 주세요.", 13f, Ui.WARN).apply { setPadding(0, dp(c, 10), 0, 0) })
        } else if (VoiceService.isRunning) {
            card.addView(Ui.text(c, if (kind == "ask") "말로 답해도 됩니다" else "\"네\" 또는 \"아니요\"라고 말해도 됩니다", 13f, Ui.ACCENT_TXT).apply {
                setPadding(0, dp(c, 10), 0, 0)
            })
        }

        val input = Ui.field(c, "답을 적어 주세요").apply { inputType = InputType.TYPE_CLASS_TEXT }
        if (kind == "ask") card.addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(c, 16) })

        val (noLabel, yesLabel, yesKind) = when (kind) {
            "ask" -> Triple("멈추기", "보내기", Ui.Kind.PRIMARY)
            "consent" -> Triple("보내지 않기", "보내기", Ui.Kind.PRIMARY)
            "move" -> Triple("취소", "옮기기", Ui.Kind.WARN)
            "confirm_send" -> Triple("취소", "보내기", Ui.Kind.PRIMARY)
            else -> Triple("취소", "누르기", Ui.Kind.WARN)
        }
        val km = getSystemService(KeyguardManager::class.java)
        if (needsUnlock) {
            lockNote = Ui.text(c, "잠금을 풀어야 누를 수 있습니다. 얼굴·지문으로 풀어 주세요.", 13f, Ui.TEXT2).apply { setPadding(0, dp(c, 10), 0, 0) }
            card.addView(lockNote)
        }
        val row = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row.addView(Ui.button(c, noLabel, Ui.Kind.SECONDARY) { reply(null) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val yes = Ui.button(c, yesLabel, yesKind) {
            if (needsUnlock && km.isKeyguardLocked) { askUnlock(); return@button }
            if (kind == "ask") {
                val t = input.text.toString().trim()
                if (t.isNotEmpty()) reply(t)
            } else reply("yes")
        }
        yesButton = yes
        row.addView(yes, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(c, 10) })
        card.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(c, 24) })
        // Touches that pass through another window on top are dropped as well.
        card.filterTouchesWhenObscured = true
        setContentView(card)
        syncLock()
        if (needsUnlock && km.isKeyguardLocked) askUnlock()
        // after setContentView, or the dialog theme resets the size
        window.setBackgroundDrawable(ColorDrawable(0))
        window.setLayout((resources.displayMetrics.widthPixels * 0.9f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        window.setDimAmount(0.6f)
    }

    /** Approvals that need an unlock wait for the system unlock (face, fingerprint or PIN by the user). */
    private fun syncLock() {
        val locked = needsUnlock && getSystemService(KeyguardManager::class.java).isKeyguardLocked
        yesButton?.apply { isEnabled = !locked; alpha = if (locked) 0.4f else 1f }
        lockNote?.visibility = if (locked) View.VISIBLE else View.GONE
    }

    private fun askUnlock() {
        getSystemService(KeyguardManager::class.java).requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() { runOnUiThread { syncLock() } }
        })
    }

    override fun onResume() {
        super.onResume()
        syncLock()
    }

    private fun reply(v: String?) {
        if (answered) return
        answered = true
        AgentRunner.answer(v, promptId)
        finish()
    }

    override fun onDestroy() {
        if (!answered) AgentRunner.answer(null, promptId)
        if (current?.get() === this) current = null
        super.onDestroy()
    }
}
