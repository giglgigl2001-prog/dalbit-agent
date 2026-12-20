package kr.ericssam.dalbit

import android.Manifest
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.util.Locale

/**
 * Wake word "달빛" (Dalbit): listens continuously (also with the screen off or locked unless turned off),
 * runs the command, says each step while it works and reads the result. Right after an answer it listens once more
 * for a follow-up without the name, and prompts during a voice task can be answered aloud ("네" / "아니요").
 * Uses the phone's on-device recognizer when it has Korean, otherwise the regular one.
 */
class VoiceService : Service(), RecognitionListener {
    companion object {
        private const val CH = "dalbit_voice"
        private const val ACTION_OFF = "kr.ericssam.dalbit.VOICE_OFF"
        private const val TAG = "Dalbit"
        private const val NOTE_ID = 2

        @Volatile var isRunning = false; private set
        @Volatile var instance: VoiceService? = null; private set
        @Volatile var state = "꺼짐"; private set
        @Volatile var engine = ""; private set

        private val listeners = mutableListOf<(String) -> Unit>()
        fun addListener(l: (String) -> Unit) { synchronized(listeners) { listeners.add(l) } }
        fun removeListener(l: (String) -> Unit) { synchronized(listeners) { listeners.remove(l) } }

        private val WAKE: Regex = run {
            // Require a calling suffix in Korean ("달빛아" etc.) followed by space/punctuation/end
            // so phrases like "달빛 아래" or subject form "달빛이 비치는 밤" in songs/TV do not false-trigger.
            val words = listOf("달빛아", "달빛야", "달빗아", "달비야", "달비아")
            val ko = words.joinToString("|") { w -> w.toCharArray().joinToString("\\s?") + "(?=[\\s,.!?~]|$)" }
            Regex("$ko|\\bdalbit\\b", RegexOption.IGNORE_CASE)
        }
        private val STOP = Regex("^\\s*(그만|멈춰|멈추|정지|취소|스톱|stop)", RegexOption.IGNORE_CASE)
        private val LEAD = Regex("^[\\s,.!?~]*(야|아|님|씨)?(?=[\\s,.!?~]|$)[\\s,.!?~]*")
        private val NO = Regex("(아니|아뇨|싫어|하지 ?마|취소|그만|멈춰|안 ?돼|안 ?해|\\bno\\b)", RegexOption.IGNORE_CASE)
        // No bare "어"/"엉": too easily heard in other talk.
        private val YES = Regex("(^\\s*(네|넵|예|응|그래|좋아|오케이|ok|okay|yes)|눌러|보내|해 ?줘|해도 ?(돼|되)|확인|맞아)", RegexOption.IGNORE_CASE)

        fun start(c: Context) {
            try { c.startForegroundService(Intent(c, VoiceService::class.java)) } catch (e: Exception) { Log.w(TAG, "voice start refused", e) }
        }
        fun stop(c: Context) = c.stopService(Intent(c, VoiceService::class.java))

        /** Text after the wake word, without a calling particle (야/아/님) or punctuation. null = no wake word. */
        fun commandAfterWake(s: String): String? {
            val m = WAKE.findAll(s).lastOrNull() ?: return null
            return s.substring(m.range.last + 1).replace(LEAD, "").trim()
        }

        /** true = yes, false = no, null = unclear. "아니" wins over "네" ("아니, 보내지 마"). */
        fun yesNo(s: String): Boolean? = when {
            NO.containsMatchIn(s) -> false
            YES.containsMatchIn(s) -> true
            else -> null
        }
    }

    private enum class Mode { WAKE, COMMAND, FOLLOW, ANSWER }

    private val h = Handler(Looper.getMainLooper())
    private var sr: SpeechRecognizer? = null
    private var onDevice = true
    private var probed = false
    private var probe: SpeechRecognizer? = null
    private var listening = false
    private var listenStartedAt = 0L
    private var partialWake = false
    private var mode = Mode.WAKE
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var speaking = false
    private var speakSeq = 0
    private val pendingIds = mutableSetOf<String>()
    private var afterSpeak: (() -> Unit)? = null
    private var errors = 0
    private var registered = false
    private var cpu: PowerManager.WakeLock? = null
    private var askingId = 0
    private var askingKind = ""
    private var answerTries = 0
    private var pendingCommand: String? = null
    private val listenTask = Runnable { listen() }
    private val watchdog = object : Runnable {
        override fun run() { checkAlive(); h.postDelayed(this, 8000) }
    }
    private val finish: (String, Boolean) -> Unit = { result, voice -> onTaskEnd(result, voice) }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action == Intent.ACTION_SCREEN_OFF && !Prefs.listenScreenOff(c)) {
                cancelListening(); mode = Mode.WAKE; setState("화면이 꺼져 쉬는 중")
            } else schedule(500)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CH, "Dalbit 음성 호출", NotificationManager.IMPORTANCE_LOW))
        try {
            startForeground(NOTE_ID, buildNote(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } catch (e: Exception) {
            Log.w(TAG, "voice foreground refused", e)
            setState("마이크를 쓸 수 없습니다. 앱을 열고 다시 켜 주세요")
            stopSelf()
            return
        }
        if (Usage.creditsOut(this)) {
            // Out of credit: no listening until the user tops up and enters the new balance.
            setState("API 잔액이 없어 쉬는 중")
            stopSelf()
            return
        }
        isRunning = true
        instance = this
        tts = TextToSpeech(this) { s ->
            ttsReady = s == TextToSpeech.SUCCESS
            if (ttsReady) {
                tts?.language = Locale.KOREAN
                tts?.setAudioAttributes(
                    android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
            }
        }.apply {
            setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) { h.post { utteranceEnded(utteranceId) } }
                override fun onStop(utteranceId: String?, interrupted: Boolean) { h.post { utteranceEnded(utteranceId) } }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) { h.post { utteranceEnded(utteranceId) } }
            })
        }
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, f, RECEIVER_NOT_EXPORTED) else registerReceiver(receiver, f)
        registered = true
        // With the screen off the CPU would doze between recognizer sessions and the loop would stall.
        if (Prefs.listenScreenOff(this)) runCatching {
            cpu = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "dalbit:listen")
                .apply { setReferenceCounted(false); acquire(6 * 3600_000L) }
        }.onFailure { Log.w(TAG, "wake lock refused", it) }
        AgentRunner.addFinishListener(finish)
        h.postDelayed(watchdog, 8000)
        probeOnDevice { schedule(300) }
    }

    private fun buildNote(): Notification {
        val open = PendingIntent.getActivity(this, 10, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val off = PendingIntent.getService(this, 11, Intent(this, VoiceService::class.java).setAction(ACTION_OFF), PendingIntent.FLAG_IMMUTABLE)
        val left = Usage.snap(this).remainingUsd?.let { " · 남은 잔액 약 ${Usage.usd(it.coerceAtLeast(0.0))}" } ?: ""
        val where = if (Prefs.listenScreenOff(this)) "화면이 꺼져 있어도 듣습니다" else "화면이 켜져 있을 때 듣습니다"
        return Notification.Builder(this, CH)
            .setSmallIcon(R.drawable.ic_wave)
            .setContentTitle("'달빛아'라고 부르세요")
            .setContentText(where + left)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "끄기", off).build())
            .setOngoing(true)
            .build()
    }

    private fun refreshNote() = runCatching { getSystemService(NotificationManager::class.java).notify(NOTE_ID, buildNote()) }

    /**
     * Use the on-device recognizer only when its Korean model is installed (audio then never leaves the phone).
     * If Korean is supported but not yet downloaded, ask for the download and use the regular recognizer meanwhile.
     */
    private fun probeOnDevice(then: () -> Unit) {
        if (Build.VERSION.SDK_INT < 33 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) { onDevice = false; probed = true; then(); return }
        var settled = false
        fun settle(ok: Boolean) { if (!settled) { settled = true; onDevice = ok; probed = true; then() } }
        try {
            val p = SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
            probe = p
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
            p.checkRecognitionSupport(intent, mainExecutor, object : android.speech.RecognitionSupportCallback {
                override fun onSupportResult(s: android.speech.RecognitionSupport) {
                    val ko = { l: List<String> -> l.any { it.startsWith("ko") } }
                    Log.i(TAG, "on-device Korean: installed=${ko(s.installedOnDeviceLanguages)} pending=${ko(s.pendingOnDeviceLanguages)} supported=${ko(s.supportedOnDeviceLanguages)}")
                    if (!ko(s.installedOnDeviceLanguages) && ko(s.supportedOnDeviceLanguages) && !ko(s.pendingOnDeviceLanguages)) {
                        runCatching { p.triggerModelDownload(intent) }
                    }
                    settle(ko(s.installedOnDeviceLanguages))
                }
                override fun onError(error: Int) { Log.i(TAG, "on-device support check failed ($error)"); settle(false) }
            })
        } catch (e: Exception) {
            Log.w(TAG, "on-device support check failed", e)
            settle(false)
        }
        h.postDelayed({ settle(false) }, 4000)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_OFF) {
            Prefs.setWake(this, false)
            stopSelf()
            return START_NOT_STICKY
        }
        refreshNote()
        schedule(300)
        return START_NOT_STICKY // a background restart would be refused the microphone; the app restarts it when opened
    }

    override fun onDestroy() {
        isRunning = false
        instance = null
        h.removeCallbacksAndMessages(null)
        AgentRunner.removeFinishListener(finish)
        if (registered) runCatching { unregisterReceiver(receiver) }
        runCatching { sr?.destroy() }
        sr = null
        runCatching { probe?.destroy() }
        probe = null
        runCatching { tts?.shutdown() }
        tts = null
        runCatching { cpu?.let { if (it.isHeld) it.release() } }
        cpu = null
        if (state != "API 잔액이 없어 쉬는 중") setState("꺼짐")
        super.onDestroy()
    }

    private fun setState(s: String) {
        state = s
        h.post { synchronized(listeners) { listeners.toList() }.forEach { it(s) } }
    }

    private fun schedule(ms: Long) {
        h.removeCallbacks(listenTask)
        h.postDelayed(listenTask, ms)
    }

    /** Restarts the listening loop if a recognizer error or a lost callback left it stopped ("가끔 대답 안 함"). */
    private fun checkAlive() {
        if (!isRunning || !probed) return
        cpu?.let { if (!it.isHeld) runCatching { it.acquire(6 * 3600_000L) } }
        if (speaking) return
        if (listening && SystemClock.elapsedRealtime() - listenStartedAt > 30_000) {
            Log.i(TAG, "recognizer went quiet; restarting")
            recreate()
            schedule(100)
        } else if (!listening && !h.hasCallbacks(listenTask)) {
            Log.i(TAG, "listening loop had stopped; restarting")
            schedule(100)
        }
    }

    private fun canListen(): Boolean {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { setState("마이크 권한이 필요합니다"); return false }
        // Rest by itself when the battery is low or the phone is hot; the watchdog resumes when that passes.
        val bm = getSystemService(android.os.BatteryManager::class.java)
        if (!bm.isCharging && bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) in 1..15) {
            setState("배터리가 15% 이하라 쉬는 중 (충전하면 다시 듣습니다)"); return false
        }
        if (getSystemService(PowerManager::class.java).currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE) {
            setState("휴대폰이 뜨거워 잠시 쉬는 중"); return false
        }
        if (!Prefs.listenScreenOff(this)) {
            if (!getSystemService(PowerManager::class.java).isInteractive) { setState("화면이 꺼져 쉬는 중"); return false }
            if (getSystemService(KeyguardManager::class.java).isKeyguardLocked) { setState("잠금 화면에서는 듣지 않습니다"); return false }
        }
        return !speaking
    }

    private fun createRecognizer(): SpeechRecognizer? {
        val r = if (Build.VERSION.SDK_INT >= 31 && onDevice && SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
            engine = "휴대폰 안에서 인식"
            SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
        } else {
            if (!SpeechRecognizer.isRecognitionAvailable(this)) { setState("이 휴대폰에서는 음성 인식을 쓸 수 없습니다"); return null }
            engine = "구글 음성 인식"
            SpeechRecognizer.createSpeechRecognizer(this)
        }
        r.setRecognitionListener(this)
        sr = r
        return r
    }

    private fun recreate() {
        runCatching { sr?.destroy() }
        sr = null
        listening = false
    }

    private fun cancelListening() {
        h.removeCallbacks(listenTask)
        if (listening) runCatching { sr?.cancel() }
        listening = false
    }

    private fun listen() {
        if (!isRunning || !probed || listening || speaking) return
        if (!canListen()) { cancelListening(); return }
        val r = sr ?: createRecognizer() ?: return
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
        try {
            partialWake = false
            r.startListening(i)
            listening = true
            listenStartedAt = SystemClock.elapsedRealtime()
            Log.d(TAG, "listening ($mode, $engine)")
            setState(when (mode) {
                Mode.COMMAND -> "말씀하세요…"
                Mode.FOLLOW -> "이어서 말씀하셔도 됩니다…"
                Mode.ANSWER -> "답을 기다리는 중…"
                Mode.WAKE -> "'달빛아'를 기다리는 중 · $engine"
            })
        } catch (e: Exception) {
            Log.w(TAG, "startListening failed", e)
            recreate()
            schedule(2000)
        }
    }

    // ------------------------------------------------------------ RecognitionListener
    // Debug builds log what was heard and how loud it was, to tune the wake word; release builds never log words.
    private val debug by lazy { (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0 }
    private var maxRms = -100f

    override fun onReadyForSpeech(params: Bundle?) { errors = 0; maxRms = -100f }
    override fun onBeginningOfSpeech() { if (debug) Log.d(TAG, "speech begins") }
    override fun onRmsChanged(rmsdB: Float) { if (rmsdB > maxRms) maxRms = rmsdB }
    override fun onBufferReceived(buffer: ByteArray?) {}
    override fun onEndOfSpeech() {}
    override fun onEvent(eventType: Int, params: Bundle?) {}

    override fun onPartialResults(partialResults: Bundle?) {
        // The final transcript sometimes rewrites the name; remember that a partial one already had it.
        if (mode == Mode.WAKE && partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty().any { WAKE.containsMatchIn(it) }) {
            partialWake = true
        }
    }

    override fun onResults(results: Bundle?) {
        listening = false
        val texts = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
        lastConfidence = results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)?.firstOrNull() ?: -1f
        if (debug) Log.d(TAG, "heard $texts conf $lastConfidence (max rms $maxRms)")
        handle(texts)
    }

    /** Confidence of the top result, or -1 when the recognizer gives none. */
    private var lastConfidence = -1f

    override fun onError(error: Int) {
        listening = false
        if (debug) Log.d(TAG, "recognizer error $error (max rms $maxRms)")
        when (error) {
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> { setState("마이크 권한이 필요합니다"); return }
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> if (onDevice) {
                // the on-device recognizer has no Korean: switch to the regular recognizer
                Log.i(TAG, "on-device recognizer lacks Korean ($error); using the regular recognizer")
                onDevice = false; recreate(); schedule(300); return
            }
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_CLIENT, SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> recreate()
        }
        val quiet = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
        if (quiet) {
            when (mode) {
                Mode.COMMAND -> { mode = Mode.WAKE; say("잘 못 들었어요"); return }
                Mode.FOLLOW -> { mode = Mode.WAKE; schedule(100); return }
                Mode.ANSWER -> { retryAnswer(); return }
                Mode.WAKE -> {}
            }
        } else {
            errors++
            Log.i(TAG, "recognizer error $error")
        }
        schedule(if (quiet) 100L else minOf(15_000L, 600L * errors))
    }

    // ------------------------------------------------------------ what was said
    private fun handle(texts: List<String>) {
        when (mode) {
            Mode.ANSWER -> { handleAnswer(texts); return }
            Mode.COMMAND, Mode.FOLLOW -> {
                val follow = mode == Mode.FOLLOW
                mode = Mode.WAKE
                // the user may repeat the name ("달빛아, 손전등 켜") after the "네"
                val top = texts.firstOrNull().orEmpty()
                val cmd = (commandAfterWake(top) ?: top).trim()
                Log.i(TAG, "command heard (${cmd.length} chars)") // never the words themselves
                // A follow-up without the name must be clear speech, so TV or nearby talk is not taken as an order.
                val unclearFollow = follow && (cmd.length < 3 || (lastConfidence > 0f && lastConfidence < 0.5f))
                when {
                    cmd.length < 2 || unclearFollow -> schedule(100)
                    STOP.containsMatchIn(cmd) && cmd.length <= 8 -> if (follow) schedule(100) else say("알겠습니다")
                    else -> runCommand(cmd)
                }
                return
            }
            Mode.WAKE -> {}
        }
        val hit = texts.firstOrNull { WAKE.containsMatchIn(it) }
        if (hit == null && !partialWake) { schedule(100); return }
        Log.i(TAG, "wake word heard")
        onWake(if (hit != null) commandAfterWake(hit).orEmpty() else texts.firstOrNull().orEmpty().trim())
    }

    private fun onWake(cmd: String) {
        if (AgentRunner.running) {
            when {
                STOP.containsMatchIn(cmd) && cmd.length <= 10 -> { pendingCommand = null; AgentRunner.stop(this); say("멈출게요") }
                cmd.length >= 2 -> { pendingCommand = cmd; AgentRunner.stop(this); say("하던 일을 멈추고 새로 할게요") }
                else -> say("지금 하는 일이 있어요. 멈추려면 달빛아 그만, 바꾸려면 이름 다음에 바로 새로 말씀해 주세요")
            }
            return
        }
        Usage.blocker(this)?.let { say(it); return }
        if (cmd.length < 2) {
            mode = Mode.COMMAND
            say("네") { schedule(50) }
            return
        }
        runCommand(cmd)
    }

    private fun runCommand(cmd: String) {
        if (!DalbitA11yService.isOn()) { say("화면 조작 권한이 꺼져 있어요. 앱에서 켜 주세요"); return }
        if (Prefs.apiKey(this) == null) { say("Claude API 키를 먼저 앱에 넣어 주세요"); return }
        Usage.blocker(this)?.let { say(it); return }
        beep()
        setState("실행: ${cmd.take(30)}")
        AgentRunner.start(applicationContext, cmd, "", voice = true)
        schedule(1500) // keep listening so "달빛 그만" can stop it
    }

    private fun onTaskEnd(result: String, voice: Boolean) {
        refreshNote()
        pendingCommand?.let { next ->
            pendingCommand = null
            h.postDelayed({ runCommand(next) }, 600)
            return
        }
        when {
            Usage.creditsOut(this) -> say(result) { setState("API 잔액이 없어 쉬는 중"); stopSelf() }
            // A spoken request gets a spoken answer, then one listening turn for a follow-up without the name.
            voice -> say(result) { mode = Mode.FOLLOW; schedule(50) }
            Prefs.speak(this) -> say(result)
            else -> schedule(800)
        }
    }

    // ------------------------------------------------------------ prompts answered aloud
    /**
     * A card is on screen for prompt [id]; also ask aloud and take "네"/"아니요" (or a free answer for "ask").
     * Paying/deleting/posting ("confirm") is only announced: it is approved by a tap on the unlocked phone.
     */
    fun askByVoice(id: Int, kind: String, spoken: String) = h.post {
        if (kind == "confirm") { say(spoken); return@post }
        askingId = id
        askingKind = kind
        answerTries = 0
        mode = Mode.ANSWER
        say(spoken) { schedule(50) }
    }

    /** The prompt was answered (by voice or on the card) or timed out: stop asking aloud. */
    fun askEnded(id: Int) = h.post {
        if (askingId == id) {
            askingId = 0
            if (mode == Mode.ANSWER) {
                mode = Mode.WAKE
                if (speaking) runCatching { tts?.stop() } // drop a pending "네 또는 아니요로…"
            }
        }
    }

    private fun handleAnswer(texts: List<String>) {
        val id = askingId
        if (id == 0) { mode = Mode.WAKE; schedule(100); return }
        if (askingKind == "ask") {
            val top = texts.firstOrNull().orEmpty().trim()
            if (top.isNotEmpty()) {
                mode = Mode.WAKE; askingId = 0
                AgentRunner.answer(top, id)
                say("알겠습니다")
                return
            }
        } else {
            val yn = texts.asSequence().mapNotNull { yesNo(it) }.firstOrNull()
            if (yn != null) {
                mode = Mode.WAKE; askingId = 0
                AgentRunner.answer(if (yn) "yes" else null, id)
                say(if (yn) "네" else "알겠습니다")
                return
            }
        }
        retryAnswer()
    }

    private fun retryAnswer() {
        answerTries++
        if (askingId != 0 && answerTries < 3) {
            say(if (askingKind == "ask") "다시 말씀해 주세요" else "네 또는 아니요로 답해 주세요") { schedule(50) }
        } else {
            mode = Mode.WAKE // the card stays on screen
            schedule(300)
        }
    }

    private fun beep() {
        runCatching {
            val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 70)
            tg.startTone(ToneGenerator.TONE_PROP_ACK, 150)
            h.postDelayed({ runCatching { tg.release() } }, 500)
        }
    }

    // ------------------------------------------------------------ speaking (the microphone pauses meanwhile)
    /**
     * Progress report from the agent thread, no toast. A newer step replaces an older step still waiting, so the
     * microphone is off only briefly and "달빛 그만" can get through (the notification also has 멈추기).
     */
    fun progress(text: String) = h.post {
        val replace = lastWasProgress && speaking
        speakNow(text.take(60), flush = replace, then = null)
        lastWasProgress = true
    }

    /** Spoken notice from another thread (e.g. "잠금을 풀어 주세요"). */
    fun announce(text: String) = h.post { toast(text); speakNow(text, flush = false, then = null); lastWasProgress = false }

    private var lastWasProgress = false

    private fun say(text: String, then: (() -> Unit)? = null) {
        toast(text)
        speakNow(text, flush = true, then = then)
        lastWasProgress = false
    }

    private fun toast(text: String) {
        // Also on screen: the phone may be on silent or media volume 0.
        runCatching { android.widget.Toast.makeText(applicationContext, "Dalbit: " + text.take(200), android.widget.Toast.LENGTH_LONG).show() }
    }

    private fun speakNow(text: String, flush: Boolean, then: (() -> Unit)?) {
        val t = tts
        if (t == null || !ttsReady || !Prefs.speak(this)) {
            if (then != null) then() else if (!speaking) schedule(300)
            return
        }
        cancelListening() // so Dalbit never hears itself
        val id = "dalbit-${++speakSeq}"
        if (flush) { pendingIds.clear(); afterSpeak = then } else if (then != null) afterSpeak = then
        pendingIds += id
        speaking = true
        Log.i(TAG, "speaking ${text.length} chars")
        t.speak(text.take(300), if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, id)
        val token = speakSeq
        h.postDelayed({ if (speaking && speakSeq == token) { pendingIds.clear(); spoke() } }, 20_000) // never stay deaf if TTS goes quiet
    }

    private fun utteranceEnded(id: String?) {
        if (id != null && pendingIds.remove(id) && pendingIds.isEmpty()) spoke()
    }

    private fun spoke() {
        if (!speaking) return
        speaking = false
        val next = afterSpeak
        afterSpeak = null
        if (next != null) next() else schedule(250)
    }
}
