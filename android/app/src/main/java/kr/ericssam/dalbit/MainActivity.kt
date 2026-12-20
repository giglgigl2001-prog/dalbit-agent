package kr.ericssam.dalbit

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import kr.ericssam.dalbit.Ui.dp
import java.util.Locale

/** Home: command bar, Claude key, API spend, voice call, AI settings, permissions, PC relay, ways to call, history. */
class MainActivity : Activity() {
    private lateinit var statusDot: View
    private lateinit var statusText: TextView
    private lateinit var stopBtn: View
    private lateinit var rowKey: Ui.Row
    private lateinit var keyBox: LinearLayout
    private lateinit var keyField: EditText
    private lateinit var wsBox: LinearLayout
    private lateinit var wsField: EditText
    private lateinit var keyClear: View
    private lateinit var rowToday: Ui.Row
    private lateinit var rowMonth: Ui.Row
    private lateinit var rowBalance: Ui.Row
    private lateinit var rowBudget: Ui.Row
    private lateinit var rowWake: Ui.Row
    private lateinit var wakeSwitch: Switch
    private lateinit var rowMic: Ui.Row
    private lateinit var speakSwitch: Switch
    private lateinit var rowA11y: Ui.Row
    private lateinit var rowOverlayPerm: Ui.Row
    private lateinit var rowBattery: Ui.Row
    private lateinit var rowNotif: Ui.Row
    private lateinit var rowNotifAccess: Ui.Row
    private lateinit var rowFiles: Ui.Row
    private lateinit var rowWriteSettings: Ui.Row
    private lateinit var rowConsent: Ui.Row
    private lateinit var rowAllPerms: Ui.Row
    private lateinit var bubbleSwitch: Switch
    private lateinit var listenOffSwitch: Switch
    private lateinit var reportSwitch: Switch
    private lateinit var askSendSwitch: Switch
    private lateinit var memoryGroup: Ui.Group
    private lateinit var historyGroup: Ui.Group
    private lateinit var modelGroup: Segmented
    private lateinit var effortGroup: Segmented
    private lateinit var costHint: TextView
    private var hasKey = false
    private var syncing = false
    /** "필요한 권한 모두 받기": opens the next missing permission screen each time the owner comes back. */
    private var permWalk = false
    private val listener: (String) -> Unit = { refresh(); refreshUsage() }
    private val voiceListener: (String) -> Unit = { refreshVoice() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Ui.BG
        window.navigationBarColor = Ui.BG
        val c = this
        Prefs.forgetRelay(c) // Dalbit 2.0 runs on the phone alone
        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(c, 16), 0, dp(c, 16), dp(c, 32)) }

        // ---------- header
        col.addView(LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(c, 8), dp(c, 28), dp(c, 4), dp(c, 6))
            addView(Ui.icon(c, R.drawable.ic_app, 0xFFFFFFFF.toInt(), 40).apply { imageTintList = null })
            addView(Ui.text(c, "Dalbit", 30f, Ui.TEXT, bold = true).apply { setPadding(dp(c, 12), 0, 0, 0) })
        })
        col.addView(LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(c, 10), 0, dp(c, 8), dp(c, 20))
            statusDot = View(c).apply { background = Ui.shape(Ui.TEXT2, dp(c, 4).toFloat()) }
            addView(statusDot, LinearLayout.LayoutParams(dp(c, 8), dp(c, 8)))
            statusText = Ui.text(c, "", 14f, Ui.TEXT2).apply { setPadding(dp(c, 8), 0, 0, 0); maxLines = 2 }
            addView(statusText)
        })

        // ---------- command bar (primary action)
        val bar = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(c, 68)
            setPadding(dp(c, 22), dp(c, 8), dp(c, 8), dp(c, 8))
            val r = dp(c, 34).toFloat()
            background = Ui.withRipple(Ui.shape(Ui.SURF2, r, Ui.LINE, dp(c, 1)), r)
            isClickable = true
            setOnClickListener { openInput(false) }
            addView(Ui.text(c, "무엇을 시킬까요?", 17f, Ui.TEXT2), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(FrameLayout(c).apply {
                val rr = dp(c, 26).toFloat()
                background = Ui.withRipple(Ui.shape(Ui.ACCENT, rr), rr)
                contentDescription = "말로 시키기"
                isClickable = true
                setOnClickListener { openInput(true) }
                addView(Ui.icon(c, R.drawable.ic_mic, 0xFFFFFFFF.toInt(), 24), FrameLayout.LayoutParams(dp(c, 24), dp(c, 24), Gravity.CENTER))
            }, LinearLayout.LayoutParams(dp(c, 52), dp(c, 52)))
        }
        col.addView(bar)
        stopBtn = Ui.button(c, "지금 하는 일 멈추기", Ui.Kind.DANGER, R.drawable.ic_stop) { AgentRunner.stop(c) }
        col.addView(stopBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(c, 12) })

        // ---------- Claude (phone-direct)
        val cl = Ui.Group(c, "Claude 연결", col)
        rowKey = cl.row(R.drawable.ic_key, Ui.ACCENT_TXT, "휴대폰에서 바로 Claude 쓰기", "") {
            keyBox.visibility = if (keyBox.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        keyBox = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(c, 18), dp(c, 4), dp(c, 18), dp(c, 18)) }
        keyBox.addView(Ui.text(c, "Claude API 키", 13f, Ui.TEXT2).apply { setPadding(dp(c, 4), 0, 0, dp(c, 6)) })
        keyField = Ui.field(c, "sk-ant-…").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        }
        keyBox.addView(keyField)
        wsBox = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        wsBox.addView(Ui.text(c, "작업 공간 ID (사용자 키 sk-ant-usr…에만 필요)", 13f, Ui.TEXT2).apply { setPadding(dp(c, 4), dp(c, 14), 0, dp(c, 6)) })
        wsField = Ui.field(c, "wrkspc_…").apply { setText(Prefs.workspaceId(c)) }
        wsBox.addView(wsField)
        keyBox.addView(wsBox)
        keyField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
            override fun afterTextChanged(s: Editable?) {
                wsBox.visibility = if (s.toString().trim().startsWith("sk-ant-usr")) View.VISIBLE else View.GONE
            }
        })
        val keyButtons = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
        keyButtons.addView(Ui.button(c, "붙여넣기", Ui.Kind.SECONDARY) { pasteKey() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        keyButtons.addView(Ui.button(c, "확인하고 저장", Ui.Kind.PRIMARY) { saveKey() },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f).apply { marginStart = dp(c, 10) })
        keyBox.addView(keyButtons, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(c, 14) })
        keyBox.addView(Ui.text(c, "키는 이 휴대폰 보안 저장소에 암호화해 두고 Claude API에만 보냅니다. 콘솔에서 휴대폰 전용 키를 따로 만들고 월 사용 한도를 걸어 두면 더 안전합니다.", 12.5f, Ui.TEXT2).apply {
            setPadding(dp(c, 4), dp(c, 12), dp(c, 4), 0)
        })
        keyClear = Ui.button(c, "이 휴대폰에서 키 지우기", Ui.Kind.SECONDARY) {
            AlertDialog.Builder(c, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("키를 지울까요?")
                .setMessage("지우면 키를 다시 넣을 때까지 Dalbit이 일하지 않습니다.")
                .setPositiveButton("지우기") { _, _ -> Prefs.clearApiKey(c); refreshKey(); refresh() }
                .setNegativeButton("취소", null)
                .show()
        }
        keyBox.addView(keyClear, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(c, 12) })
        cl.add(keyBox)

        // ---------- API spend
        val use = Ui.Group(c, "API 사용량", col)
        rowToday = use.row(R.drawable.ic_today, Ui.ACCENT_TXT, "오늘", "")
        rowMonth = use.row(R.drawable.ic_chart, Ui.ACCENT_TXT, "이번 달", "")
        rowBalance = use.row(R.drawable.ic_wallet, Ui.ACCENT_TXT, "남은 잔액 (추정)", "") {
            val u = Usage.snap(c)
            askNumber("콘솔에 보이는 잔액 (달러)", "예: 18.50", u.remainingUsd) { v -> Usage.setBalance(c, v); refreshUsage(); startVoiceIfWanted(); refresh() }
        }
        rowBudget = use.row(R.drawable.ic_shield, Ui.ACCENT_TXT, "월 예산", "넘으면 새 일을 시작하지 않습니다") {
            askNumber("한 달 예산 (달러)", "예: 10", Usage.snap(c).budgetUsd) { v -> Usage.setBudget(c, v); refreshUsage() }
        }
        use.row(R.drawable.ic_external, Ui.TEXT2, "콘솔에서 실제 잔액 보기", "platform.claude.com 결제 화면을 엽니다") {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://platform.claude.com/settings/billing")))
        }
        col.addView(Ui.text(c, "Claude API에는 잔액을 알려 주는 기능이 없어, 콘솔 잔액을 한 번 넣으면 이 휴대폰이 쓴 만큼 빼서 보여 줍니다(다른 기기·PC 사용분은 빠짐). 잔액이 0이 되거나 API가 잔액 부족을 알리면 새 일을 받지 않고 음성 호출도 멈춥니다.", 12.5f, Ui.TEXT2).apply {
            setPadding(dp(c, 20), dp(c, 10), dp(c, 20), 0)
        })

        // ---------- voice
        val voice = Ui.Group(c, "음성 호출", col)
        wakeSwitch = makeSwitch()
        rowWake = voice.row(R.drawable.ic_wave, Ui.ACCENT_TXT, "'달빛아'로 부르기", "", wakeSwitch) { wakeSwitch.toggle() }
        wakeSwitch.setOnCheckedChangeListener { _, on ->
            if (syncing) return@setOnCheckedChangeListener
            Prefs.setWake(c, on)
            if (on) {
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 2)
                } else VoiceService.start(c)
            } else VoiceService.stop(c)
            wakeSwitch.postDelayed({ refreshVoice(); refresh() }, 500)
        }
        rowMic = voice.row(R.drawable.ic_mic, Ui.ACCENT_TXT, "마이크", "음성 호출에 필요합니다") {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 2)
        }
        listenOffSwitch = makeSwitch().apply { isChecked = Prefs.listenScreenOff(c) }
        voice.row(R.drawable.ic_wave, Ui.ACCENT_TXT, "화면이 꺼져 있어도 듣기", "휴대폰을 만지지 않아도 부르면 답합니다. 배터리를 더 씁니다", listenOffSwitch) { listenOffSwitch.toggle() }
        listenOffSwitch.setOnCheckedChangeListener { _, on ->
            Prefs.setListenScreenOff(c, on)
            if (VoiceService.isRunning) { VoiceService.stop(c); listenOffSwitch.postDelayed({ startVoiceIfWanted() }, 600) }
        }
        speakSwitch = makeSwitch().apply { isChecked = Prefs.speak(c) }
        voice.row(R.drawable.ic_speaker, Ui.ACCENT_TXT, "소리로 답하기", "결과와 질문을 소리로 읽어 줍니다", speakSwitch) { speakSwitch.toggle() }
        speakSwitch.setOnCheckedChangeListener { _, on -> Prefs.setSpeak(c, on) }
        reportSwitch = makeSwitch().apply { isChecked = Prefs.reportSteps(c) }
        voice.row(R.drawable.ic_history, Ui.ACCENT_TXT, "하는 일을 하나하나 말하기", "단계마다 \"카카오톡을 엽니다\"처럼 알려 줍니다. 알림에도 남습니다", reportSwitch) { reportSwitch.toggle() }
        reportSwitch.setOnCheckedChangeListener { _, on -> Prefs.setReportSteps(c, on) }

        // ---------- how it works
        val how = Ui.Group(c, "일하는 방식", col)
        askSendSwitch = makeSwitch().apply { isChecked = Prefs.askBeforeSend(c) }
        how.row(R.drawable.ic_shield, Ui.ACCENT_TXT, "메시지 보내기 전에 묻기", "켜 두면 메시지를 보내기 전에 묻습니다. 이메일·결제·삭제·게시는 늘 묻습니다", askSendSwitch) { askSendSwitch.toggle() }
        askSendSwitch.setOnCheckedChangeListener { _, on -> Prefs.setAskBeforeSend(c, on) }

        // ---------- AI settings
        val ai = Ui.Group(c, "AI 설정", col)
        val aiBox = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(c, 18), dp(c, 16), dp(c, 18), dp(c, 18)) }
        aiBox.addView(Ui.text(c, "모델", 14f, Ui.TEXT, bold = true))
        modelGroup = Segmented(c, listOf(
            "claude-haiku-5-5" to "Haiku", "claude-sonnet-5-5" to "Sonnet", "claude-opus-5-5" to "Opus"),
            Prefs.model(c)) { Prefs.setModel(c, it); updateCost() }
        aiBox.addView(modelGroup.view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(c, 10) })
        aiBox.addView(Ui.text(c, "추론 정도", 14f, Ui.TEXT, bold = true).apply { setPadding(0, dp(c, 20), 0, 0) })
        effortGroup = Segmented(c, listOf(
            "fast" to "즉답", "low" to "가볍게", "medium" to "보통", "high" to "깊게", "xhigh" to "더 깊게", "max" to "최대"),
            Prefs.effort(c), columns = 3) { Prefs.setEffort(c, it); updateCost() }
        aiBox.addView(effortGroup.view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(c, 10) })
        costHint = Ui.text(c, "", 13f, Ui.TEXT2).apply { setPadding(0, dp(c, 14), 0, 0) }
        aiBox.addView(costHint)
        ai.add(aiBox)

        // ---------- readiness
        val ready = Ui.Group(c, "준비 상태", col)
        rowAllPerms = ready.row(R.drawable.ic_shield, Ui.ACCENT_TXT, "필요한 권한 모두 받기", "빠진 권한 화면을 차례로 엽니다. 허용하고 돌아오면 다음 화면이 열립니다") {
            permWalk = true
            val runtime = mutableListOf<String>()
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) runtime += Manifest.permission.RECORD_AUDIO
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) runtime += Manifest.permission.POST_NOTIFICATIONS
            if (runtime.isNotEmpty()) requestPermissions(runtime.toTypedArray(), 3) else nextPermission()
        }
        rowA11y = ready.row(R.drawable.ic_touch, Ui.ACCENT_TXT, "화면 조작", "접근성 권한으로 화면을 읽고 누릅니다") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        rowOverlayPerm = ready.row(R.drawable.ic_layers, Ui.ACCENT_TXT, "다른 앱 위에 표시", "떠 있는 버튼에 필요합니다") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        rowBattery = ready.row(R.drawable.ic_battery, Ui.ACCENT_TXT, "배터리 제한 없음", "휴대폰이 앱을 꺼 버리지 않게 합니다") {
            @Suppress("BatteryLife")
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        }
        rowNotif = ready.row(R.drawable.ic_bell, Ui.ACCENT_TXT, "알림 보내기", "진행 상황을 알림으로 보여 줍니다") {
            if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        rowNotifAccess = ready.row(R.drawable.ic_bell, Ui.ACCENT_TXT, "알림 읽기", "'알림 정리해 줘'에 필요합니다") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        rowFiles = ready.row(R.drawable.ic_folder, Ui.ACCENT_TXT, "모든 파일 접근", "'다운로드 폴더 정리해 줘'에 필요합니다") {
            startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
        }
        rowWriteSettings = ready.row(R.drawable.ic_sun, Ui.ACCENT_TXT, "시스템 설정 변경", "화면 밝기 조절에 필요합니다") {
            startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")))
        }
        bubbleSwitch = makeSwitch()
        ready.row(R.drawable.ic_bubble, Ui.ACCENT_TXT, "떠 있는 버튼", "모든 앱 위에서 바로 시키기", bubbleSwitch) { bubbleSwitch.toggle() }
        bubbleSwitch.setOnCheckedChangeListener { _, on ->
            if (syncing || on == OverlayService.isRunning) return@setOnCheckedChangeListener
            if (on) {
                if (!Settings.canDrawOverlays(c)) { toast("먼저 '다른 앱 위에 표시'를 허용해 주세요"); bubbleSwitch.isChecked = false }
                else OverlayService.start(c)
            } else OverlayService.stop(c)
            bubbleSwitch.postDelayed({ refresh() }, 300)
        }
        rowConsent = ready.row(R.drawable.ic_shield, Ui.ACCENT_TXT, "외부 전송 동의", "") {
            if (Prefs.consented(c).isEmpty()) { toast("아직 동의한 것이 없습니다"); return@row }
            AlertDialog.Builder(c, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("동의를 모두 취소할까요?")
                .setMessage("메신저·연락처 화면과 파일 목록을 다시 보내야 할 때 먼저 묻습니다.")
                .setPositiveButton("모두 취소") { _, _ -> Prefs.clearConsents(c); refresh() }
                .setNegativeButton("닫기", null)
                .show()
        }

        // ---------- ways to call
        val ways = Ui.Group(c, "어디서든 부르기", col)
        ways.row(R.drawable.ic_wave, Ui.TEXT2, "음성", "\"달빛아, 배터리 알려 줘\"처럼 부르기")
        ways.row(R.drawable.ic_bubble, Ui.TEXT2, "떠 있는 버튼", "누르면 지시, 실행 중엔 누르면 멈춤")
        ways.row(R.drawable.ic_share, Ui.TEXT2, "공유 메뉴", "공유 → 'Dalbit에게 시키기'")
        ways.row(R.drawable.ic_text, Ui.TEXT2, "글자 선택", "글자를 길게 눌러 선택 메뉴에서 고르기")
        ways.row(R.drawable.ic_tile, Ui.TEXT2, "빠른 설정 타일", "알림창 편집에서 Dalbit 타일 추가")
        ways.row(R.drawable.ic_widgets, Ui.TEXT2, "홈 위젯", "홈 화면 길게 눌러 위젯에서 추가")

        // ---------- what it learned
        memoryGroup = Ui.Group(c, "스스로 배운 것", col)

        // ---------- history
        historyGroup = Ui.Group(c, "최근 기록", col)

        // ---------- safety note
        col.addView(LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(c, 12), dp(c, 28), dp(c, 12), 0)
            addView(Ui.icon(c, R.drawable.ic_shield, Ui.TEXT2, 18))
            addView(Ui.text(c, "은행·결제·인증 앱의 화면은 밖으로 보내지 않고, 비밀번호 칸과 잠금 해제는 다루지 않습니다(잠금은 직접 얼굴·지문으로 풉니다). 결제·삭제·게시·이메일 전송은 누르기 전에 묻고, 파일은 지우지 않고 '${PhoneTools.TRASH}'로만 옮깁니다. 화면 내용은 Anthropic Claude API로 전송되며 사용 요금은 본인 계정에 청구됩니다. 한 번에 최대 ${AgentRunner.MAX_STEPS}단계·8분까지 합니다.", 12.5f, Ui.TEXT2).apply {
                setPadding(dp(c, 10), 0, 0, 0)
            })
        })

        setContentView(ScrollView(c).apply {
            setBackgroundColor(Ui.BG); isFillViewport = true
            addView(col, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            setOnApplyWindowInsetsListener { v, insets ->
                val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars())
                v.setPadding(0, bars.top, 0, bars.bottom); insets
            }
        })
        updateCost()
    }

    override fun onResume() {
        super.onResume()
        AgentRunner.addListener(listener)
        VoiceService.addListener(voiceListener)
        if (Settings.canDrawOverlays(this) && !OverlayService.isRunning) OverlayService.start(this)
        startVoiceIfWanted()
        refreshKey()
        refresh()
        refreshUsage()
        refreshVoice()
        refreshMemory()
        updateCost()
        if (permWalk) window.decorView.postDelayed({ if (permWalk) nextPermission() }, 500)
    }

    /** Starts the microphone service while the app is in front (Android allows the microphone only then). */
    private fun startVoiceIfWanted() {
        if (Prefs.wake(this) && !VoiceService.isRunning && !Usage.creditsOut(this) &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) VoiceService.start(this)
    }

    /** The next missing special permission screen, one at a time; stops when everything is allowed. */
    private fun nextPermission() {
        val pm = getSystemService(PowerManager::class.java)
        val listeners = Settings.Secure.getString(contentResolver, "enabled_notification_listeners").orEmpty()
        val next: Intent? = when {
            !DalbitA11yService.isOn() -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            !Settings.canDrawOverlays(this) -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            !pm.isIgnoringBatteryOptimizations(packageName) ->
                @Suppress("BatteryLife") Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
            !listeners.contains(packageName) -> Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            !Environment.isExternalStorageManager() -> Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))
            !Settings.System.canWrite(this) -> Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName"))
            else -> null
        }
        if (next == null) {
            permWalk = false
            toast("필요한 권한이 모두 준비됐습니다")
            refresh()
            return
        }
        try { startActivity(next) } catch (_: Exception) { permWalk = false; toast("설정 화면을 열지 못했습니다. 아래 항목을 하나씩 눌러 주세요") }
    }

    private fun refreshMemory() {
        memoryGroup.box.removeAllViews()
        val notes = Memory.all(this)
        if (notes.isEmpty()) {
            memoryGroup.box.addView(Ui.text(this, "일을 하면서 이 휴대폰에 맞는 요령을 스스로 적어 둡니다. \"달빛아, ~를 기억해\"라고 해도 됩니다.", 14f, Ui.TEXT2).apply {
                setPadding(dp(this@MainActivity, 20), dp(this@MainActivity, 20), dp(this@MainActivity, 20), dp(this@MainActivity, 20))
            })
            return
        }
        val g = Ui.Group(this, null, LinearLayout(this))
        notes.take(20).forEach { n ->
            val r = g.row(R.drawable.ic_text, Ui.ACCENT_TXT, n.text, "${n.at} · 누르면 지웁니다") {
                AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle("이 내용을 잊을까요?")
                    .setMessage(n.text)
                    .setPositiveButton("지우기") { _, _ -> Memory.remove(this, n.text); refreshMemory() }
                    .setNegativeButton("취소", null)
                    .show()
            }
            r.title.maxLines = 3
        }
        g.row(R.drawable.ic_stop, Ui.TEXT2, "모두 잊기", "배운 것 ${notes.size}개를 모두 지웁니다") {
            AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("배운 것을 모두 지울까요?")
                .setPositiveButton("모두 지우기") { _, _ -> Memory.clear(this); refreshMemory() }
                .setNegativeButton("취소", null)
                .show()
        }
        (g.box.parent as? ViewGroup)?.removeView(g.box)
        memoryGroup.box.addView(g.box)
    }

    override fun onPause() {
        AgentRunner.removeListener(listener)
        VoiceService.removeListener(voiceListener)
        super.onPause()
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 2 && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED && Prefs.wake(this)) VoiceService.start(this)
        if (requestCode == 3) { startVoiceIfWanted(); if (permWalk) window.decorView.postDelayed({ nextPermission() }, 300) }
        window.decorView.postDelayed({ refresh(); refreshVoice() }, 400)
    }

    private fun openInput(mic: Boolean) =
        startActivity(Intent(this, TaskInputActivity::class.java).putExtra("auto_mic", mic))

    private fun on(ok: Boolean, offLabel: String = "꺼짐") = if (ok) Ui.chip(this, "켜짐", Ui.OK) else Ui.chip(this, offLabel, Ui.WARN)

    private fun makeSwitch() = Switch(this).apply {
        thumbTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(0xFFFFFFFF.toInt(), Ui.TEXT2))
        trackTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(Ui.ACCENT, Ui.LINE))
    }

    // ------------------------------------------------------------ Claude key
    private fun pasteKey() {
        val cm = getSystemService(ClipboardManager::class.java)
        val t = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()?.trim()
        if (t.isNullOrEmpty()) toast("클립보드가 비어 있습니다") else { keyField.setText(t); keyField.setSelection(t.length) }
    }

    private fun saveKey() {
        val k = keyField.text.toString().trim()
        if (!k.startsWith("sk-ant-")) { toast("sk-ant-로 시작하는 Claude API 키를 넣어 주세요"); return }
        val ws = wsField.text.toString().trim()
        if (k.startsWith("sk-ant-usr") && ws.isBlank()) {
            wsBox.visibility = View.VISIBLE
            toast("사용자 키(sk-ant-usr…)는 작업 공간 ID(wrkspc_…)를 함께 넣어 주세요")
            return
        }
        rowKey.setSubtitle("키 확인 중…")
        Thread {
            val err = ClaudeBrain.validate(k, ws)
            runOnUiThread {
                if (err == null) {
                    Prefs.setApiKey(this, k)
                    Prefs.setWorkspaceId(this, ws)
                    keyField.setText("")
                    // The key was most likely pasted: take it off the clipboard too.
                    runCatching {
                        val cm = getSystemService(ClipboardManager::class.java)
                        if (cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.trim() == k) cm.clearPrimaryClip()
                    }
                    toast("키를 확인하고 이 휴대폰에 암호화해 저장했습니다")
                    startVoiceIfWanted()
                } else toast(err)
                refreshKey(); refresh()
            }
        }.start()
    }

    private fun refreshKey() {
        val k = Prefs.apiKey(this)
        hasKey = k != null
        if (k != null) {
            rowKey.setSubtitle("키 …${k.takeLast(4)} · 휴대폰이 직접 Claude를 부릅니다")
            rowKey.setTrailing(Ui.chip(this, "연결됨", Ui.OK))
            keyBox.visibility = View.GONE
            keyClear.visibility = View.VISIBLE
        } else {
            rowKey.setSubtitle("API 키를 넣어야 일합니다. PC는 필요 없습니다")
            rowKey.setTrailing(Ui.chip(this, "키 필요", Ui.WARN))
            keyBox.visibility = View.VISIBLE
            keyClear.visibility = View.GONE
        }
    }

    // ------------------------------------------------------------ spend
    private fun refreshUsage() {
        val u = Usage.snap(this)
        rowToday.setSubtitle("${u.daySteps}/${Usage.DAY_STEPS}단계 · ${Usage.usd(u.dayUsd)}")
        rowMonth.setSubtitle(Usage.usd(u.monthUsd) + (u.budgetUsd?.let { " · 예산 ${Usage.usd(it)}의 ${(u.monthUsd / it * 100).toInt()}%" } ?: ""))
        if (u.remainingUsd != null && u.balanceUsd != null) {
            rowBalance.setSubtitle("${u.balanceSetAt}에 넣은 ${Usage.usd(u.balanceUsd)}에서 이 휴대폰이 쓴 만큼 뺐습니다 · 눌러서 고치기")
            rowBalance.setTrailing(Ui.chip(this, Usage.usd(u.remainingUsd), if (u.remainingUsd < 1.0) Ui.WARN else Ui.OK))
        } else {
            rowBalance.setSubtitle("콘솔의 잔액을 한 번 넣어 두면 쓴 만큼 빼서 보여 줍니다 · 눌러서 넣기")
            rowBalance.setTrailing(null)
        }
        rowBudget.setTrailing(Ui.text(this, u.budgetUsd?.let { Usage.usd(it) } ?: "없음", 15f, Ui.TEXT2))
    }

    private fun askNumber(title: String, hint: String, current: Double?, onValue: (Double?) -> Unit) {
        val f = Ui.field(this, hint).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            current?.let { setText(String.format(Locale.US, "%.2f", it)) }
        }
        val box = FrameLayout(this).apply { setPadding(dp(this@MainActivity, 24), dp(this@MainActivity, 8), dp(this@MainActivity, 24), 0); addView(f) }
        val b = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(title)
            .setView(box)
            .setPositiveButton("저장") { _, _ ->
                val v = f.text.toString().replace(",", "").replace("$", "").trim().toDoubleOrNull()
                if (v == null || v < 0) toast("숫자를 넣어 주세요") else onValue(v)
            }
            .setNegativeButton("취소", null)
        if (current != null) b.setNeutralButton("지우기") { _, _ -> onValue(null) }
        b.show()
    }

    // ------------------------------------------------------------ voice
    private fun refreshVoice() {
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        rowMic.setTrailing(on(mic, "허용 필요"))
        syncing = true
        wakeSwitch.isChecked = Prefs.wake(this)
        syncing = false
        rowWake.setSubtitle(when {
            !Prefs.wake(this) -> "켜 두면 '달빛아'라고 부를 때 바로 답합니다"
            Usage.creditsOut(this) -> "API 잔액이 없어 쉬는 중입니다. 충전 후 '남은 잔액'에 새 금액을 넣어 주세요"
            !mic -> "마이크 권한을 허용해 주세요"
            VoiceService.isRunning -> VoiceService.state
            else -> VoiceService.state.takeIf { it != "꺼짐" } ?: "시작하는 중…"
        })
    }

    // ------------------------------------------------------------ readiness and status
    private fun refresh() {
        val pm = getSystemService(PowerManager::class.java)
        val a11y = DalbitA11yService.isOn()
        rowA11y.setTrailing(on(a11y))
        // Sideloaded apps on Android 13+ need "restricted settings" allowed before accessibility can be turned on.
        rowA11y.setSubtitle(if (a11y) "접근성 권한으로 화면을 읽고 누릅니다"
            else "누르면 설정이 열립니다. 회색으로 막혀 있으면 앱 정보 → 오른쪽 위 ⋮ → '제한된 설정 허용' 후 다시 켜 주세요")
        rowOverlayPerm.setTrailing(on(Settings.canDrawOverlays(this), "허용 필요"))
        rowBattery.setTrailing(on(pm.isIgnoringBatteryOptimizations(packageName), "제한됨"))
        val notif = Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        rowNotif.setTrailing(on(notif, "허용 필요"))
        val listeners = Settings.Secure.getString(contentResolver, "enabled_notification_listeners").orEmpty()
        rowNotifAccess.setTrailing(on(listeners.contains(packageName), "허용 필요"))
        rowFiles.setTrailing(on(Environment.isExternalStorageManager(), "허용 필요"))
        rowWriteSettings.setTrailing(on(Settings.System.canWrite(this), "허용 필요"))
        val cons = Prefs.consented(this)
        rowConsent.setSubtitle(if (cons.isEmpty()) "메신저·연락처 화면과 파일 목록은 보내기 전에 한 번 묻습니다"
            else "동의 ${cons.size}건" + (if ("files" in cons) "(파일 목록 포함)" else "") + " · 눌러서 모두 취소")
        syncing = true
        bubbleSwitch.isChecked = OverlayService.isRunning
        syncing = false

        val (dot, line) = when {
            AgentRunner.running -> Ui.ACCENT_TXT to AgentRunner.status
            !a11y -> Ui.WARN to "화면 조작 권한을 켜야 쓸 수 있습니다"
            !hasKey -> Ui.WARN to "Claude API 키를 넣어 주세요"
            Usage.creditsOut(this) -> Ui.WARN to "API 잔액을 다 썼습니다. 충전 후 '남은 잔액'에 새 금액을 넣어 주세요"
            VoiceService.isRunning -> Ui.OK to "준비됨 · '달빛아'라고 부르거나 어느 앱에서든 시킬 수 있습니다"
            else -> Ui.OK to "준비됨 · 어느 앱에서든 시킬 수 있습니다"
        }
        statusDot.background = Ui.shape(dot, dp(this, 4).toFloat())
        statusText.text = line
        stopBtn.visibility = if (AgentRunner.running) View.VISIBLE else View.GONE

        historyGroup.box.removeAllViews()
        val hist = Prefs.history(this)
        if (hist.isEmpty()) {
            historyGroup.box.addView(Ui.text(this, "아직 시킨 일이 없습니다. 위 입력창에서 시작해 보세요.", 14f, Ui.TEXT2).apply {
                setPadding(dp(this@MainActivity, 20), dp(this@MainActivity, 20), dp(this@MainActivity, 20), dp(this@MainActivity, 20))
            })
        } else {
            val g = Ui.Group(this, null, LinearLayout(this))
            hist.take(8).forEach { h ->
                val time = h.take(11).trim()
                val rest = h.drop(11).trim()
                val parts = rest.split(" → ", limit = 2)
                val ok = parts.getOrNull(1)?.let { !(it.contains("멈") || it.contains("오류") || it.contains("못")) } ?: true
                val r = g.row(R.drawable.ic_history, if (ok) Ui.OK else Ui.WARN, parts[0], (parts.getOrNull(1) ?: "") + "  ·  " + time)
                r.subtitle.maxLines = 2
            }
            (g.box.parent as? ViewGroup)?.removeView(g.box)
            historyGroup.box.addView(g.box)
        }
    }

    private fun updateCost() {
        val m = Prefs.model(this); val e = Prefs.effort(this)
        val base = when (m) { "claude-haiku-5-5" -> "단계당 약 \$0.0005"; "claude-opus-5-5" -> "단계당 약 \$0.015부터"; else -> "단계당 약 \$0.006부터" }
        val avg = Usage.stepAverage(this)?.let { " (오늘 평균 ${Usage.usd(it)})" } ?: ""
        val depth = when (e) {
            "fast" -> "따로 생각하지 않고 바로 판단합니다. 쉬운 일에 알맞습니다."
            "low" -> "짧게 생각합니다. 대부분의 일에 알맞습니다."
            "medium" -> "한 번 더 따져 봅니다."
            "high" -> "복잡한 화면에서 신중하게 고릅니다. 느려집니다."
            "xhigh" -> "아주 꼼꼼히 생각합니다. 비용과 시간이 늘어납니다."
            else -> "가장 깊게 생각합니다. 한 단계가 오래 걸릴 수 있습니다."
        }
        costHint.text = "$base$avg · $depth" + if (e == "fast" && m == "claude-opus-5-5") "\nOpus는 즉답을 지원하지 않아 '가볍게'로 처리합니다." else ""
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    /** Pill segmented choice. */
    class Segmented(c: android.content.Context, items: List<Pair<String, String>>, selected: String, columns: Int = items.size, onPick: (String) -> Unit) {
        val view = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        private val cells = mutableMapOf<String, TextView>()
        private var current = selected

        init {
            items.chunked(columns).forEachIndexed { ri, rowItems ->
                val row = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
                rowItems.forEachIndexed { i, (key, label) ->
                    val cell = TextView(c).apply {
                        text = label; textSize = 15f; gravity = Gravity.CENTER
                        minHeight = dp(c, 46)
                        isClickable = true
                        setOnClickListener { current = key; paint(c); onPick(key) }
                    }
                    cells[key] = cell
                    row.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (i > 0) marginStart = dp(c, 8)
                    })
                }
                view.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (ri > 0) topMargin = dp(c, 8)
                })
            }
            paint(c)
        }

        private fun paint(c: android.content.Context) {
            val r = dp(c, 23).toFloat()
            cells.forEach { (k, v) ->
                val on = k == current
                v.background = Ui.withRipple(Ui.shape(if (on) Ui.ACCENT else Ui.SURF2, r), r)
                v.setTextColor(if (on) 0xFFFFFFFF.toInt() else Ui.TEXT2)
                v.typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, if (on) 600 else 400, false)
                v.isSelected = on
                v.contentDescription = v.text.toString() + if (on) " 선택됨" else ""
            }
        }
    }
}
