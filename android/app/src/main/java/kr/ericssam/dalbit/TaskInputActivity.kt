package kr.ericssam.dalbit

import android.app.Activity
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.speech.RecognizerIntent
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kr.ericssam.dalbit.Ui.dp

/**
 * Bottom sheet where every entry point lands: floating button, tile, widget, share sheet (text/image),
 * and the text-selection menu (PROCESS_TEXT). Type or speak the instruction.
 */
class TaskInputActivity : Activity() {
    private lateinit var input: EditText
    private var shared = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        shared = readShared(intent)
        val c = this
        setFinishOnTouchOutside(true)

        val r = dp(c, 28).toFloat()
        val sheet = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(Ui.SURF); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f) }
            setPadding(dp(c, 20), dp(c, 10), dp(c, 20), dp(c, 20))
        }
        // grabber
        sheet.addView(View(c).apply { background = Ui.shape(Ui.LINE, dp(c, 2).toFloat()) },
            LinearLayout.LayoutParams(dp(c, 40), dp(c, 4)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(c, 18) })

        sheet.addView(Ui.text(c, if (AgentRunner.running) "Dalbit이 일하는 중" else "무엇을 시킬까요?", 22f, Ui.TEXT, bold = true))
        val modelName = when (Prefs.model(c)) { "claude-haiku-5-5" -> "Haiku"; "claude-opus-5-5" -> "Opus"; else -> "Sonnet" }
        val effortName = mapOf("fast" to "즉답", "low" to "가볍게", "medium" to "보통", "high" to "깊게", "xhigh" to "더 깊게", "max" to "최대")[Prefs.effort(c)] ?: "가볍게"
        val left = Usage.snap(c).remainingUsd?.let { " · 남은 잔액 약 ${Usage.usd(it.coerceAtLeast(0.0))}" } ?: ""
        sheet.addView(Ui.text(c, "$modelName · $effortName$left · 지금 보던 앱에서 이어서 합니다", 13f, Ui.TEXT2).apply { setPadding(0, dp(c, 6), 0, dp(c, 16)) })
        // Opening this sheet brings the app to the front, which may start the microphone service again.
        if (Prefs.wake(c) && !VoiceService.isRunning && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            VoiceService.start(c)
        }

        val blocked = if (Prefs.apiKey(c) == null) "Claude API 키를 먼저 넣어 주세요" else Usage.blocker(c)
        if (blocked != null && !AgentRunner.running) {
            sheet.addView(Ui.text(c, blocked, 15f, Ui.TEXT).apply {
                background = Ui.shape(Ui.SURF2, dp(c, 16).toFloat()); setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 14))
            })
            sheet.addView(Ui.button(c, "Dalbit 앱 열기", Ui.Kind.PRIMARY, R.drawable.ic_key) {
                startActivity(Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); finish()
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(c, 16) })
            setContentView(sheet); sheetWindow(); return
        }

        if (AgentRunner.running) {
            sheet.addView(Ui.text(c, AgentRunner.status, 15f, Ui.TEXT).apply {
                background = Ui.shape(Ui.SURF2, dp(c, 16).toFloat()); setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 14))
            })
            sheet.addView(Ui.button(c, "멈추기", Ui.Kind.DANGER, R.drawable.ic_stop) { AgentRunner.stop(c); finish() },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(c, 16) })
            setContentView(sheet); sheetWindow(); return
        }

        if (shared.isNotBlank()) {
            sheet.addView(LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = Ui.shape(Ui.alpha(Ui.ACCENT, 0x26), dp(c, 14).toFloat())
                setPadding(dp(c, 12), dp(c, 10), dp(c, 14), dp(c, 10))
                addView(Ui.icon(c, R.drawable.ic_share, Ui.ACCENT_TXT, 18))
                addView(Ui.text(c, shared.take(140) + if (shared.length > 140) "…" else "", 13f, Ui.TEXT).apply {
                    setPadding(dp(c, 10), 0, 0, 0); maxLines = 3
                })
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(c, 12) })
        }

        input = Ui.field(c, "예: 설정에서 화면 밝기를 최대로 해 줘").apply {
            isSingleLine = false; minLines = 3; maxLines = 6; gravity = Gravity.TOP or Gravity.START
            setPadding(dp(c, 18), dp(c, 16), dp(c, 18), dp(c, 16))
            background = Ui.shape(Ui.SURF2, dp(c, 20).toFloat())
        }
        sheet.addView(input)

        val actions = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val mic = FrameLayout(c).apply {
            val rr = dp(c, 26).toFloat()
            background = Ui.withRipple(Ui.shape(Ui.SURF2, rr), rr)
            contentDescription = "말로 시키기"; isClickable = true
            setOnClickListener { startMic() }
            addView(Ui.icon(c, R.drawable.ic_mic, Ui.TEXT, 24), FrameLayout.LayoutParams(dp(c, 24), dp(c, 24), Gravity.CENTER))
        }
        actions.addView(mic, LinearLayout.LayoutParams(dp(c, 52), dp(c, 52)))
        actions.addView(Ui.button(c, "시작", Ui.Kind.PRIMARY, R.drawable.ic_play) { go() },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(c, 12) })
        sheet.addView(actions, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(c, 16) })

        setContentView(sheet)
        sheetWindow()
        // Only this app's own buttons may open the microphone at once. Other apps arrive through the exported
        // ShareToDalbit alias: they can hand over text, but a spoken answer starts a task right away, so they
        // must never start listening (an app could play its own instructions aloud).
        val fromThisApp = intent.component?.className == TaskInputActivity::class.java.name
        if (fromThisApp && intent.getBooleanExtra("auto_mic", false)) input.post { startMic() } else input.requestFocus()
    }

    /** Full-width bottom sheet. Must run after setContentView, or the dialog theme resets the size. */
    private fun sheetWindow() {
        window.setBackgroundDrawable(ColorDrawable(0))
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        window.setGravity(Gravity.BOTTOM)
        window.setDimAmount(0.55f)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
    }

    private fun go() {
        val goal = input.text.toString().trim()
        if (goal.isEmpty()) { Toast.makeText(this, "할 일을 적거나 말해 주세요", Toast.LENGTH_SHORT).show(); return }
        // Close first so the agent sees the app underneath, not this sheet.
        val app = applicationContext
        finish()
        window.decorView.postDelayed({ AgentRunner.start(app, goal, shared) }, 450)
    }

    private fun startMic() {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "Dalbit에게 할 일을 말해 주세요")
        try { startActivityForResult(i, 7) } catch (_: Exception) {
            Toast.makeText(this, "이 휴대폰에서 음성 인식을 쓸 수 없습니다", Toast.LENGTH_SHORT).show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 7 && resultCode == RESULT_OK) {
            val said = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return
            input.setText(said); input.setSelection(said.length)
            // Spoken instructions start right away: no need to press 시작 (owner 12-20).
            if (said.isNotBlank()) input.postDelayed({ go() }, 250)
        }
    }

    private fun readShared(i: Intent?): String {
        if (i == null) return ""
        return when (i.action) {
            Intent.ACTION_PROCESS_TEXT -> i.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString().orEmpty()
            Intent.ACTION_SEND -> {
                val text = i.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
                val subject = i.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty()
                @Suppress("DEPRECATION")
                val img = i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                listOf(subject, text, if (img != null) "(공유된 이미지 1장)" else "").filter { it.isNotBlank() }.joinToString("\n")
            }
            else -> ""
        }
    }
}
