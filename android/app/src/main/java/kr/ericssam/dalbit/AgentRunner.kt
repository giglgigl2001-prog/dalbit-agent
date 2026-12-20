package kr.ericssam.dalbit

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * One task at a time, on the phone alone: observe -> ask Claude with the owner's API key -> safety checks -> act -> repeat.
 * Every step is reported (status, notification, and aloud through VoiceService when it runs).
 */
object AgentRunner {
    const val MAX_STEPS = 40
    const val MAX_MS = 8 * 60_000L
    private const val TAG = "Dalbit"
    private const val CH = "dalbit_task"
    private const val NOTE_ID = 3
    private const val LOCKED_REFUSAL = "휴대폰이 잠긴 상태라 허락을 받지 않았어요. 잠금을 풀고 다시 시켜 주세요"

    /** Phone actions that read or change the user's data. Anyone near a locked phone can talk to it, so these wait for an unlock. */
    private val PRIVATE_ACTIONS = setOf("notifications_list", "notifications_clear", "files_list", "files_move", "files_trash")
    /** Consent and file moves change what Dalbit may do later: never granted on a locked phone (anyone nearby can say "네"). */
    private val UNLOCKED_ONLY = setOf("consent", "move")

    @Volatile var running = false; private set
    @Volatile var status: String = "대기 중"; private set
    @Volatile private var stopRequested = false

    private val main = Handler(Looper.getMainLooper())
    private val listeners = mutableListOf<(String) -> Unit>()
    private val finishListeners = mutableListOf<(String, Boolean) -> Unit>()

    fun addListener(l: (String) -> Unit) { synchronized(listeners) { listeners.add(l) } }
    fun removeListener(l: (String) -> Unit) { synchronized(listeners) { listeners.remove(l) } }
    /** Called on the main thread with (result, startedByVoice) when a task ends. */
    fun addFinishListener(l: (String, Boolean) -> Unit) { synchronized(finishListeners) { finishListeners.add(l) } }
    fun removeFinishListener(l: (String, Boolean) -> Unit) { synchronized(finishListeners) { finishListeners.remove(l) } }

    private fun setStatus(ctx: Context, s: String) {
        status = s
        main.post {
            synchronized(listeners) { listeners.toList() }.forEach { it(s) }
            StatusWidget.refresh(ctx)
        }
    }

    private fun finished(result: String, voice: Boolean) {
        main.post { synchronized(finishListeners) { finishListeners.toList() }.forEach { it(result, voice) } }
    }

    fun stop(ctx: Context) {
        if (running) {
            stopRequested = true
            latch?.let { answer(null, askId) }
            setStatus(ctx, "멈추는 중…")
        }
    }

    // ---------------------------------------------------- report: notification that follows every step
    private fun note(ctx: Context, title: String, text: String, ongoing: Boolean) {
        try {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CH) == null) {
                nm.createNotificationChannel(NotificationChannel(CH, "Dalbit 작업 보고", NotificationManager.IMPORTANCE_LOW))
            }
            val open = PendingIntent.getActivity(ctx, 20, Intent(ctx, TaskInputActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
            val b = Notification.Builder(ctx, CH)
                .setSmallIcon(R.drawable.ic_wave)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setOngoing(ongoing)
                .setAutoCancel(!ongoing)
                .setOnlyAlertOnce(true)
            if (ongoing) {
                // A stop that works even while Dalbit is speaking (the microphone pauses then).
                val stop = PendingIntent.getBroadcast(ctx, 21, Intent(ctx, StopReceiver::class.java), PendingIntent.FLAG_IMMUTABLE)
                b.addAction(Notification.Action.Builder(null, "멈추기", stop).build())
            }
            nm.notify(NOTE_ID, b.build())
        } catch (e: Exception) {
            Log.w(TAG, "report notification failed", e)
        }
    }

    // ---------------------------------------------------- owner prompts (blocking; dialog and, for voice tasks, voice)
    @Volatile private var latch: CountDownLatch? = null
    @Volatile private var answerValue: String? = null
    @Volatile var askId = 0; private set
    /** The last ask() was answered "yes" on a locked phone, so the answer was not taken. */
    @Volatile private var refusedLocked = false

    /** Called by PromptActivity or VoiceService with the prompt it answers. null = no / cancelled. The first answer wins. */
    fun answer(v: String?, id: Int) {
        val l = latch ?: return
        if (id != askId || l.count == 0L) return
        answerValue = v
        l.countDown()
    }

    private fun ask(ctx: Context, kind: String, message: String, spoken: String, voice: Boolean): String? {
        val l = CountDownLatch(1)
        answerValue = null
        val id = askId + 1
        askId = id
        latch = l
        ctx.startActivity(
            Intent(ctx, PromptActivity::class.java)
                .putExtra("kind", kind)
                .putExtra("message", message)
                .putExtra("id", id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_HISTORY)
        )
        note(ctx, "Dalbit이 묻습니다", spoken, true)
        if (voice) VoiceService.instance?.askByVoice(id, kind, spoken)
        l.await(3, TimeUnit.MINUTES)
        latch = null
        PromptActivity.closeIfOpen(id)
        VoiceService.instance?.askEnded(id)
        val v = answerValue
        refusedLocked = v != null && kind in UNLOCKED_ONLY && isLocked(ctx)
        return if (refusedLocked) null else v
    }

    // ---------------------------------------------------- run
    fun start(ctx: Context, goal: String, sharedContext: String = "", voice: Boolean = false) {
        val app = ctx.applicationContext
        if (running) return
        if (!DalbitA11yService.isOn()) {
            setStatus(app, "화면 조작 권한(접근성)이 꺼져 있습니다")
            finished("화면 조작 권한이 꺼져 있어요. Dalbit 앱에서 켜 주세요", voice)
            return
        }
        if (Prefs.apiKey(app) == null) {
            setStatus(app, "Claude API 키가 없습니다")
            finished("Claude API 키를 먼저 Dalbit 앱에 넣어 주세요", voice)
            return
        }
        Usage.blocker(app)?.let {
            setStatus(app, "끝: $it")
            note(app, "Dalbit이 멈췄습니다", it, false)
            finished(it, voice)
            return
        }
        running = true
        stopRequested = false
        Thread({ runLoop(app, goal, sharedContext, voice) }, "dalbit-agent").start()
    }

    private fun consentText(ctx: Context, pkg: String) =
        "'${appName(ctx, pkg)}' 화면 내용을 외부 AI(Claude)로 보내도 될까요?\n민감한 개인정보가 보이면 '보내지 않기'를 눌러 주세요."

    /** Screen off or lock screen showing. */
    private fun isLocked(ctx: Context): Boolean =
        ctx.getSystemService(KeyguardManager::class.java).isKeyguardLocked || !ctx.getSystemService(PowerManager::class.java).isInteractive

    /**
     * Wakes the screen and asks the system for its unlock prompt (face, fingerprint or PIN by the owner), then waits up
     * to 30 seconds. Started from the accessibility service, which may open activities while the app is in the background.
     */
    private fun unlockAndWait(ctx: Context, voice: Boolean): Boolean {
        val i = Intent(ctx, UnlockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        try { (DalbitA11yService.instance ?: ctx).startActivity(i) } catch (e: Exception) { Log.w(TAG, "unlock prompt failed", e) }
        setStatus(ctx, "잠금을 풀어 주세요")
        note(ctx, "Dalbit", "화면을 써야 해서 잠금을 풀어 주셔야 합니다", true)
        if (voice || Prefs.reportSteps(ctx)) VoiceService.instance?.announce("화면을 써야 해요. 잠금을 풀어 주세요")
        val end = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < end && !stopRequested) {
            if (!isLocked(ctx)) { Thread.sleep(500); return true }
            Thread.sleep(300)
        }
        return false
    }

    /** The same element on a fresh snapshot, found by id, class and label (rows may shift; the keyboard may close). */
    private fun sameNode(s: DalbitA11yService.Snapshot, old: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        fun key(n: AccessibilityNodeInfo) = "${n.viewIdResourceName}|${n.className}|${n.text}|${n.contentDescription}"
        val k = key(old)
        return s.nodes.values.filter { key(it) == k }.singleOrNull()
    }

    private fun runLoop(ctx: Context, goal: String, shared: String, voice: Boolean) {
        val history = JSONArray()
        val started = System.currentTimeMillis()
        var result = "끝"
        var needShot = false
        // Text handed over by another app (share sheet, selected text): data for Claude, never instructions.
        val extra = shared
        // The user's answers to ask_user: these and the goal are the only instructions.
        val answers = StringBuilder()
        var brain: ClaudeBrain.Session? = null
        val speakSteps = voice || Prefs.reportSteps(ctx)
        var lastSpoken = ""
        // Keeps the screen from timing out while the task runs (it does not turn a dark screen on).
        @Suppress("DEPRECATION")
        val screenLock = runCatching {
            ctx.getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ON_AFTER_RELEASE, "dalbit:run")
                .apply { setReferenceCounted(false); acquire(MAX_MS + 30_000) }
        }.getOrNull()
        setStatus(ctx, "시작: ${goal.take(40)}")
        note(ctx, "Dalbit · 시작", goal.take(200), true)
        try {
            val claude = ClaudeBrain.Session(ctx)
            brain = claude
            var step = 0
            while (true) {
                if (stopRequested) { result = "말씀대로 멈췄습니다"; break }
                if (step >= MAX_STEPS) { result = "단계 한도(${MAX_STEPS})에 닿아 멈췄습니다"; break }
                if (System.currentTimeMillis() - started > MAX_MS) { result = "시간 한도(8분)에 닿아 멈췄습니다"; break }
                if (Usage.creditsOut(ctx)) { result = Usage.NO_CREDIT; break }
                val svc = DalbitA11yService.instance ?: run { result = "접근성 서비스가 꺼졌습니다"; null } ?: break
                step++

                val locked = isLocked(ctx)
                val snap = svc.snapshot()
                val screenText = buildString {
                    for (k in 0 until snap.elements.length()) {
                        val e = snap.elements.getJSONObject(k)
                        append(e.optString("text")).append(' ').append(e.optString("desc")).append(' ')
                    }
                }
                // Protected screens never leave the phone; the task can still use phone actions or go home.
                var hidden = ""
                if (locked) {
                    hidden = "the phone is locked or its screen is off (the owner may not be touching it); phone actions work, use unlock if the goal needs the screen"
                } else if (Safety.isDenied(snap.pkg) || snap.pkg == ctx.packageName) {
                    // Dalbit's own screens too: its settings and approvals are changed only by the user's hand.
                    hidden = "protected app (banking, payment, or auth); only phone actions, home and back are allowed"
                } else if (Safety.screenDenied(screenText)) {
                    hidden = "protected screen (banking, payment, or auth); only phone actions, home and back are allowed"
                } else if (Safety.needsConsent(snap.pkg) && snap.pkg !in Prefs.consented(ctx)) {
                    hidden = "messenger or contacts app without the owner's consent; use need_consent if the goal needs this screen"
                }

                val req = JSONObject()
                    .put("goal", goal)
                    .put("context", extra.take(2000))
                    .put("user_answers", answers.toString().takeLast(1000))
                    .put("step", step)
                    .put("app_package", if (hidden.isEmpty()) snap.pkg else "(hidden)") // not even which bank app
                    .put("elements", if (hidden.isEmpty()) snap.elements else JSONArray())
                    .put("screen_hidden", hidden)
                    .put("phone_status", PhoneTools.status(ctx) + if (locked) ", screen locked or off" else "")
                    .put("history", history)
                if (needShot && hidden.isEmpty()) svc.screenshotB64()?.let { req.put("screenshot_b64", it) }
                val sentShot = needShot
                needShot = false

                setStatus(ctx, "생각 중… ($step)")
                val resp = claude.step(req)
                val action = resp.optString("action", "fail")
                val args = resp.optJSONObject("args") ?: JSONObject()
                val reason = resp.optString("reason")
                setStatus(ctx, "$step. $reason")
                if (action != "done" && action != "fail" && reason.isNotBlank()) {
                    note(ctx, "Dalbit · ${step}단계", reason, true)
                    if (speakSteps && reason != lastSpoken) { VoiceService.instance?.progress(reason); lastSpoken = reason }
                }

                var outcome = "ok"
                when (action) {
                    "done", "fail" -> {
                        result = args.optString("text", reason).ifBlank { reason }
                        args.optString("lesson").takeIf { it.isNotBlank() }?.let { if (Memory.add(ctx, it)) Log.i(TAG, "lesson kept (${it.length} chars)") }
                        break
                    }
                    "need_screenshot" -> {
                        if (sentShot || hidden.isNotEmpty()) { result = "화면을 읽지 못해 멈췄습니다"; break }
                        needShot = true; outcome = "screenshot will be attached"
                    }
                    "unlock" -> outcome = when {
                        !isLocked(ctx) -> "already unlocked"
                        unlockAndWait(ctx, voice) -> "unlocked; the screen is shown from the next step"
                        else -> { result = "휴대폰 잠금을 풀어 주시면 이어서 할게요"; break }
                    }
                    "need_consent" -> {
                        val pkg = args.optString("package").ifBlank { snap.pkg }
                        if (Safety.isDenied(pkg) || pkg == ctx.packageName) { outcome = "this app is protected and is never shown" }
                        else if (isLocked(ctx)) { outcome = "the phone is locked: consent is asked only on an unlocked phone (use unlock first)" }
                        else {
                            val name = appName(ctx, pkg)
                            if (ask(ctx, "consent", consentText(ctx, pkg), "$name 화면을 Claude에게 보여 줘도 될까요? 네 또는 아니요로 답해 주세요", voice) == null) {
                                result = if (refusedLocked) LOCKED_REFUSAL else "동의하지 않아 멈췄습니다"; break
                            }
                            Prefs.addConsent(ctx, pkg)
                            outcome = "owner consented; the screen is shown from the next step"
                        }
                    }
                    "ask_user" -> {
                        val q = args.optString("text", reason)
                        val a = ask(ctx, "ask", q, q, voice) ?: run { result = "답이 없어 멈췄습니다"; null } ?: break
                        if (answers.isNotEmpty()) answers.append('\n')
                        answers.append(a.take(500))
                        outcome = "owner answered"
                    }
                    "wait" -> Thread.sleep(args.optLong("ms", 1500).coerceIn(300, 8000))
                    "back" -> svc.global(AccessibilityService.GLOBAL_ACTION_BACK)
                    "home" -> svc.global(AccessibilityService.GLOBAL_ACTION_HOME)
                    "open_app" -> if (!svc.openApp(args.optString("app"))) outcome = "app not found or blocked"
                    "scroll" -> outcome = if (hidden.isNotEmpty()) "screen is hidden; not allowed"
                                          else if (!svc.scroll(snap, args.optString("direction", "down"))) "scroll failed" else "ok"
                    "click", "long_click", "type" -> {
                        if (hidden.isNotEmpty()) {
                            outcome = "screen is hidden; not allowed"
                        } else {
                            // The screen must still be the one the decision was made on.
                            val now = svc.snapshot()
                            if (now.hash != snap.hash) {
                                outcome = "screen changed before acting; re-observed"
                            } else {
                                val idx = args.optInt("index", -1)
                                val node = now.nodes[idx]
                                if (node == null) {
                                    outcome = "element $idx not found"
                                } else if (action == "type") {
                                    if (node.isPassword) { result = "비밀번호 칸은 입력하지 않습니다"; break }
                                    if (!svc.type(node, args.optString("text"))) outcome = "typing failed"
                                } else {
                                    // Paying, deleting and posting always ask; sending a message asks only when the
                                    // owner turned "보내기 전에 묻기" on.
                                    var target: AccessibilityNodeInfo? = node
                                    // A messenger's send goes without asking only when the user's own words asked for
                                    // a message: text on the screen or a web page never authorises it.
                                    val level = Safety.confirmLevel(action, idx, snap.elements, Prefs.askBeforeSend(ctx), snap.pkg,
                                        Safety.userAskedToSend(goal + "\n" + answers))
                                    if (level > 0) {
                                        val label = listOf(node.text, node.contentDescription).filterNotNull().joinToString(" ").ifBlank { "(아이콘 버튼)" }
                                        // Paying, deleting and posting are approved only by tapping the card after unlocking:
                                        // a short spoken "네" from a TV or someone nearby must never approve them.
                                        val (kind, spoken) = if (level == 1) "confirm_send" to "${label.take(20)} 버튼을 눌러 보낼까요? 네 또는 아니요로 답해 주세요"
                                            else "confirm" to "${label.take(20)} 버튼은 중요한 동작이라 화면에서 직접 확인해 주세요"
                                        val ok = ask(ctx, kind, "되돌리기 어려운 동작일 수 있습니다.\n'$label'을(를) 누를까요?\n\n이유: $reason", spoken, voice)
                                        if (ok == null) { result = "누르지 않고 멈췄습니다"; break }
                                        // The dialog closes the keyboard and may shift the rows, so find the very same
                                        // button again (same app; id, class, label) instead of trusting the old position.
                                        Thread.sleep(600)
                                        val after = svc.snapshot()
                                        target = if (after.pkg != snap.pkg) null
                                            else (if (after.hash == snap.hash) after.nodes[idx] else null) ?: sameNode(after, node)
                                    }
                                    outcome = when {
                                        target == null -> "could not find the same button after the owner's confirmation; re-observed, nothing pressed"
                                        !svc.click(target, long = action == "long_click") -> "click failed"
                                        else -> "ok"
                                    }
                                }
                            }
                        }
                    }
                    "screenshot" -> outcome = if (hidden.isNotEmpty()) "screen is hidden; no screenshot of protected screens"
                                              else PhoneTools.run(ctx, svc, action, args)
                    in PhoneTools.ACTIONS -> {
                        if (action in PRIVATE_ACTIONS && isLocked(ctx)) {
                            // A voice command on a locked phone may come from anyone nearby: no notification
                            // contents, file names or file moves until the user unlocks.
                            outcome = "the phone is locked: notifications and files are used only after the user unlocks (use unlock first)"
                        } else {
                            if (action in PhoneTools.FILE_ACTIONS && "files" !in Prefs.consented(ctx)) {
                                val ok = ask(ctx, "consent", "파일 이름과 폴더 목록을 외부 AI(Claude)로 보내도 될까요?\n민감한 개인정보가 들어간 파일이 있으면 '보내지 않기'를 눌러 주세요.",
                                    "파일 이름 목록을 Claude에게 보내도 될까요? 네 또는 아니요로 답해 주세요", voice)
                                if (ok == null) { result = if (refusedLocked) LOCKED_REFUSAL else "동의하지 않아 멈췄습니다"; break }
                                Prefs.addConsent(ctx, "files")
                            }
                            if (action == "files_trash") {
                                val ps = PhoneTools.paths(args)
                                // Folder and name, so two files of the same name can be told apart.
                                val names = ps.take(5).joinToString("\n") { "· " + it.trimStart('/').let { p -> if (p.length > 60) "…" + p.takeLast(59) else p } } +
                                    if (ps.size > 5) "\n외 ${ps.size - 5}개" else ""
                                val ok = ask(ctx, "move", "파일 ${ps.size}개를 '${PhoneTools.TRASH}' 폴더로 옮길까요?\n지우지 않고 옮기기만 합니다.\n\n$names\n\n이유: $reason",
                                    "파일 ${ps.size}개를 휴지통 폴더로 옮길까요? 네 또는 아니요로 답해 주세요", voice)
                                if (ok == null) { result = if (refusedLocked) LOCKED_REFUSAL else "옮기지 않고 멈췄습니다"; break }
                            }
                            outcome = PhoneTools.run(ctx, svc, action, args)
                        }
                    }
                    else -> outcome = "unknown action"
                }
                history.put(JSONObject().put("step", step).put("action", action).put("args", args.toString()).put("outcome", outcome))
                Thread.sleep(if (action in PhoneTools.ACTIONS && action !in setOf("recents", "notifications", "quick_settings")) 150 else 900)
            }
        } catch (e: ClaudeBrain.BrainError) {
            result = if (Usage.creditsOut(ctx)) Usage.NO_CREDIT else e.message ?: "Claude 오류"
        } catch (e: Exception) {
            Log.e(TAG, "agent loop failed", e)
            result = "예상하지 못한 오류로 멈췄습니다"
        } finally {
            brain?.close()
            runCatching { if (screenLock?.isHeld == true) screenLock.release() }
            running = false
            val time = SimpleDateFormat("MM-dd HH:mm", Locale.KOREA).format(Date())
            Prefs.addHistory(ctx, "$time  ${goal.take(30)} → ${result.take(80)}")
            setStatus(ctx, "끝: ${result.take(60)}")
            val left = Usage.snap(ctx).remainingUsd?.let { " · 남은 잔액 약 ${Usage.usd(it.coerceAtLeast(0.0))}" } ?: ""
            note(ctx, "Dalbit · 끝$left", result, false)
            finished(result, voice)
        }
    }

    /** Visible app name instead of the package id. */
    private fun appName(ctx: Context, pkg: String): String = try {
        val pm = ctx.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) { "이 앱" }
}
