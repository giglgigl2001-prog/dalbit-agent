package kr.ericssam.dalbit

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.util.Base64
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Reads the current screen as a numbered element list and performs actions on it. */
class DalbitA11yService : AccessibilityService() {

    companion object {
        @Volatile var instance: DalbitA11yService? = null
        fun isOn(): Boolean = instance != null
    }

    data class Snapshot(val pkg: String, val elements: JSONArray, val nodes: Map<Int, AccessibilityNodeInfo>, val hash: Int)

    private val exec = Executors.newSingleThreadExecutor()

    override fun onServiceConnected() {
        instance = this
        StatusWidget.refresh(this)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        StatusWidget.refresh(this)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    // ------------------------------------------------------------ observe
    fun snapshot(): Snapshot {
        val root = findAppRoot()
        val list = JSONArray()
        val map = HashMap<Int, AccessibilityNodeInfo>()
        var n = 0
        val sig = StringBuilder()
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 40 || n >= 250) return
            if (!node.isVisibleToUser) return
            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val interesting = text.isNotEmpty() || desc.isNotEmpty() || node.isClickable || node.isEditable || node.isScrollable || node.isCheckable
            if (interesting) {
                n++
                val r = Rect().also { node.getBoundsInScreen(it) }
                val o = JSONObject()
                    .put("i", n)
                    .put("cls", node.className?.toString() ?: "")
                    .put("text", if (node.isPassword) "" else text.take(160))
                    .put("desc", desc.take(100))
                    .put("id", node.viewIdResourceName ?: "")
                if (node.isClickable || node.isLongClickable) o.put("clickable", true)
                if (node.isEditable) o.put("editable", true)
                if (node.isScrollable) o.put("scrollable", true)
                if (node.isCheckable) o.put("checked", node.isChecked)
                if (node.isSelected) o.put("selected", true)
                if (node.isPassword) o.put("password", true)
                list.put(o)
                map[n] = node
                sig.append(n).append(node.className).append(if (node.isPassword) "" else text).append(desc).append(r.toShortString())
            }
            for (k in 0 until node.childCount) walk(node.getChild(k), depth + 1)
        }
        walk(root, 0)
        return Snapshot(root?.packageName?.toString() ?: "", list, map, sig.toString().hashCode())
    }

    /** Root of the app the owner is using (skips our own overlay window). */
    private fun findAppRoot(): AccessibilityNodeInfo? {
        val mine = packageName
        val active = rootInActiveWindow
        if (active != null && active.packageName?.toString() != mine) return active
        for (w in windows) {
            val r = w.root ?: continue
            if (r.packageName?.toString() != mine && w.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION) return r
        }
        return active
    }

    /** Low-res JPEG of the screen, base64. Null if unavailable. */
    fun screenshotB64(): String? {
        val latch = CountDownLatch(1)
        var out: String? = null
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, exec, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    try {
                        val hw = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                        if (hw != null) {
                            val sw = hw.copy(Bitmap.Config.ARGB_8888, false)
                            val w = 720
                            val h = (sw.height * (w.toFloat() / sw.width)).toInt()
                            val small = Bitmap.createScaledBitmap(sw, w, h, true)
                            val bos = ByteArrayOutputStream()
                            small.compress(Bitmap.CompressFormat.JPEG, 60, bos)
                            out = Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)
                        }
                        result.hardwareBuffer.close()
                    } finally {
                        latch.countDown()
                    }
                }
                override fun onFailure(errorCode: Int) { latch.countDown() }
            })
            latch.await(5, TimeUnit.SECONDS)
        } catch (_: Exception) {}
        return out
    }

    // ------------------------------------------------------------ act
    private fun clickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = node
        var hops = 0
        while (cur != null && hops < 6) {
            if (cur.isClickable) return cur
            cur = cur.parent; hops++
        }
        return null
    }

    fun click(node: AccessibilityNodeInfo, long: Boolean = false): Boolean {
        val action = if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
        val target = if (long) node else (clickableAncestor(node) ?: node)
        if (target.performAction(action)) return true
        val r = Rect().also { node.getBoundsInScreen(it) }
        return tap(r.exactCenterX(), r.exactCenterY(), if (long) 700 else 60)
    }

    fun tap(x: Float, y: Float, durationMs: Long): Boolean {
        val p = Path().apply { moveTo(x, y) }
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(p, 0, durationMs)).build()
        return dispatchGesture(g, null, null)
    }

    fun type(node: AccessibilityNodeInfo, text: String): Boolean {
        if (node.isPassword) return false
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    fun scroll(snapshot: Snapshot, direction: String): Boolean {
        val scrollable = snapshot.nodes.values.filter { it.isScrollable }
            .maxByOrNull { Rect().also { r -> it.getBoundsInScreen(r) }.let { r -> r.width() * r.height() } }
        if (scrollable != null) {
            val act = if (direction == "up" || direction == "left") AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                      else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            if (scrollable.performAction(act)) return true
        }
        val dm = resources.displayMetrics
        val cx = dm.widthPixels / 2f
        val cy = dm.heightPixels / 2f
        val d = dm.heightPixels / 3f
        val p = Path()
        when (direction) {
            "down" -> { p.moveTo(cx, cy + d / 2); p.lineTo(cx, cy - d / 2) }
            "up" -> { p.moveTo(cx, cy - d / 2); p.lineTo(cx, cy + d / 2) }
            "left" -> { p.moveTo(cx - d / 2, cy); p.lineTo(cx + d / 2, cy) }
            else -> { p.moveTo(cx + d / 2, cy); p.lineTo(cx - d / 2, cy) }
        }
        return dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(p, 0, 350)).build(), null, null)
    }

    fun global(action: Int): Boolean = performGlobalAction(action)

    /** Launch an app by (part of) its visible name or package. */
    fun openApp(name: String): Boolean {
        val pm = packageManager
        val q = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(q, 0)
        val needle = name.trim().lowercase()
        val hit = apps.firstOrNull { it.loadLabel(pm).toString().lowercase() == needle }
            ?: apps.firstOrNull { it.loadLabel(pm).toString().lowercase().contains(needle) }
            ?: apps.firstOrNull { it.activityInfo.packageName.lowercase().contains(needle) }
            ?: return false
        val pkg = hit.activityInfo.packageName
        if (Safety.isDenied(pkg)) return false
        val launch = pm.getLaunchIntentForPackage(pkg) ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(launch)
        return true
    }
}
