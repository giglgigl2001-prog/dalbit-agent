package kr.ericssam.dalbit

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/** Floating button over every app. Tap = give an instruction; while running it shows progress and 정지. */
class OverlayService : Service() {
    companion object {
        private const val CH = "dalbit_overlay"
        fun start(c: Context) {
            if (!Settings.canDrawOverlays(c)) return
            c.startForegroundService(Intent(c, OverlayService::class.java))
        }
        fun stop(c: Context) = c.stopService(Intent(c, OverlayService::class.java))
        @Volatile var isRunning = false
    }

    private lateinit var wm: WindowManager
    private var bubble: View? = null
    private var statusView: TextView? = null
    private var stopView: View? = null
    private val listener: (String) -> Unit = { s -> updateBubble(s) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "Dalbit 떠 있는 버튼", NotificationManager.IMPORTANCE_MIN))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, CH)
            .setSmallIcon(R.drawable.ic_app)
            .setContentTitle("Dalbit 대기 중")
            .setContentText("떠 있는 버튼을 눌러 지시하세요")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        addBubble()
        AgentRunner.addListener(listener)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun addBubble() {
        val d = resources.displayMetrics.density
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply { cornerRadius = 30 * d; setColor(Ui.SURF); setStroke((1 * d).toInt(), Ui.LINE) }
            setPadding((5 * d).toInt(), (5 * d).toInt(), (5 * d).toInt(), (5 * d).toInt())
            elevation = 10 * d
            contentDescription = "Dalbit 떠 있는 버튼"
        }
        box.addView(ImageView(this).apply { setImageResource(R.drawable.ic_app) }, LinearLayout.LayoutParams((48 * d).toInt(), (48 * d).toInt()))
        statusView = TextView(this).apply {
            setTextColor(Ui.TEXT); textSize = 13f; maxWidth = (200 * d).toInt(); maxLines = 2
            visibility = View.GONE; setPadding((10 * d).toInt(), 0, (8 * d).toInt(), 0)
        }
        box.addView(statusView)
        stopView = android.widget.FrameLayout(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Ui.DANGER_FILL) }
            visibility = View.GONE
            addView(Ui.icon(this@OverlayService, R.drawable.ic_stop, 0xFFFFFFFF.toInt(), 20),
                android.widget.FrameLayout.LayoutParams((20 * d).toInt(), (20 * d).toInt(), Gravity.CENTER))
        }
        box.addView(stopView, LinearLayout.LayoutParams((40 * d).toInt(), (40 * d).toInt()))

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = 0; y = (300 * d).toInt() }

        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moved = false
        box.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y; moved = false; true }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (abs(dx) > 12 || abs(dy) > 12) moved = true
                    lp.x = startX + dx.toInt(); lp.y = startY + dy.toInt(); wm.updateViewLayout(v, lp); true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        if (AgentRunner.running) AgentRunner.stop(this)
                        else startActivity(Intent(this, TaskInputActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                    true
                }
                else -> false
            }
        }
        wm.addView(box, lp)
        bubble = box
        updateBubble(AgentRunner.status)
    }

    private fun updateBubble(s: String) {
        val v = statusView ?: return
        stopView?.visibility = if (AgentRunner.running) View.VISIBLE else View.GONE
        if (AgentRunner.running) {
            v.visibility = View.VISIBLE
            v.text = s
        } else {
            v.visibility = if (s.startsWith("끝")) View.VISIBLE else View.GONE
            v.text = s.removePrefix("끝: ")
            if (s.startsWith("끝")) v.postDelayed({ if (!AgentRunner.running) v.visibility = View.GONE }, 8000)
        }
    }

    override fun onDestroy() {
        isRunning = false
        AgentRunner.removeListener(listener)
        bubble?.let { runCatching { wm.removeView(it) } }
        bubble = null
        super.onDestroy()
    }
}
