package kr.ericssam.dalbit

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.MediaScannerConnection
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import android.provider.AlarmClock
import android.provider.Settings
import android.view.KeyEvent
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Phone functions the agent uses directly instead of navigating Settings. Each returns a short result for the model. */
object PhoneTools {
    val ACTIONS = setOf(
        "recents", "notifications", "quick_settings", "screenshot", "lock_screen",
        "device_info", "flashlight", "volume", "brightness", "set_alarm", "set_timer", "open_url", "media",
        "notifications_list", "notifications_clear", "files_list", "files_move", "files_trash",
    )
    /** These show file names (the owner's data) to the model: ask once, like messenger screens. */
    val FILE_ACTIONS = setOf("files_list", "files_move", "files_trash")
    const val TRASH = "Dalbit_휴지통"

    // ------------------------------------------------------------ status line sent with every step
    fun status(c: Context): String {
        val bm = c.getSystemService(BatteryManager::class.java)
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val am = c.getSystemService(AudioManager::class.java)
        val ringer = when (am.ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> "silent"
            AudioManager.RINGER_MODE_VIBRATE -> "vibrate"
            else -> "normal"
        }
        val time = SimpleDateFormat("yyyy-MM-dd EEE HH:mm", Locale.US).format(Date())
        return "battery $pct%${if (bm.isCharging) " (charging)" else ""}, time $time, network ${network(c)}, ringer $ringer, " +
            "media volume ${pctOf(am.getStreamVolume(AudioManager.STREAM_MUSIC), am.getStreamMaxVolume(AudioManager.STREAM_MUSIC))}%"
    }

    private fun pctOf(v: Int, max: Int) = if (max <= 0) 0 else (v * 100 + max / 2) / max

    private fun network(c: Context): String {
        val cm = c.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return "offline"
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile data"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            else -> "other"
        }
    }

    // ------------------------------------------------------------ run one action
    /** [svc] starts activities (accessibility services may start them from the background). */
    fun run(c: Context, svc: DalbitA11yService, action: String, a: JSONObject): String = try {
        when (action) {
            "recents" -> done(svc.global(AccessibilityService.GLOBAL_ACTION_RECENTS), "recent apps opened")
            "notifications" -> done(svc.global(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS), "notification shade opened")
            "quick_settings" -> done(svc.global(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS), "quick settings opened")
            "screenshot" -> done(svc.global(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT), "screenshot saved to the gallery")
            "lock_screen" -> done(svc.global(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN), "screen locked")
            "device_info" -> deviceInfo(c, a.optString("value", "all"))
            "flashlight" -> flashlight(c, !a.optString("value").equals("off", ignoreCase = true))
            "volume" -> volume(c, a.optString("target", "media"), a.optString("value"))
            "brightness" -> brightness(c, a.optString("value"))
            "set_alarm" -> alarm(svc, a.optString("value"), a.optString("text"))
            "set_timer" -> timer(svc, a.optString("value"), a.optString("text"))
            "open_url" -> openUrl(svc, a.optString("value"))
            "media" -> media(c, a.optString("value", "play_pause"))
            "notifications_list" -> NotifListener.list(c)
            "notifications_clear" -> NotifListener.clear(c, a.optString("target"))
            "files_list" -> filesList(a.optString("target", "Download"))
            "files_move" -> filesMove(c, paths(a), a.optString("target"))
            "files_trash" -> filesMove(c, paths(a), TRASH)
            else -> "unknown action"
        }
    } catch (e: SecurityException) {
        "not allowed: ${e.message?.take(100)}"
    } catch (e: Exception) {
        "failed: ${e.javaClass.simpleName} ${e.message?.take(80) ?: ""}"
    }

    fun paths(a: JSONObject): List<String> {
        val arr = a.optJSONArray("paths") ?: return a.optString("paths").split(',').map { it.trim() }.filter { it.isNotEmpty() }
        return (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
    }

    private fun done(ok: Boolean, what: String) = if (ok) what else "failed"

    private fun deviceInfo(c: Context, what: String): String {
        val w = what.lowercase()
        val parts = mutableListOf<String>()
        if (w == "all" || "battery" in w) {
            val i = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val lvl = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = (i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100).coerceAtLeast(1)
            val temp = (i?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0
            val status = when (i?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
                BatteryManager.BATTERY_STATUS_CHARGING -> "charging"
                BatteryManager.BATTERY_STATUS_FULL -> "full"
                BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "not charging (plugged in, paused)"
                else -> "on battery"
            }
            parts += "battery ${lvl * 100 / scale}%, $status, ${temp}°C"
        }
        if (w == "all" || "storage" in w) {
            val st = StatFs(Environment.getDataDirectory().path)
            parts += String.format(Locale.US, "storage free %.1f GB of %.1f GB", st.availableBytes / 1e9, st.totalBytes / 1e9)
        }
        if (w == "all" || "network" in w) {
            val airplane = Settings.Global.getInt(c.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
            parts += "network ${network(c)}, airplane mode ${if (airplane) "on" else "off"}"
        }
        if (w == "all" || "time" in w) parts += "time " + SimpleDateFormat("yyyy-MM-dd EEE HH:mm", Locale.US).format(Date())
        return parts.joinToString("; ").ifEmpty { "value must be battery, storage, network, time or all" }
    }

    private fun flashlight(c: Context, on: Boolean): String {
        val cm = c.getSystemService(CameraManager::class.java)
        val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
            ?: return "this phone has no flashlight"
        cm.setTorchMode(id, on)
        return if (on) "flashlight on" else "flashlight off"
    }

    private fun volume(c: Context, target: String, value: String): String {
        val am = c.getSystemService(AudioManager::class.java)
        val stream = when (target.lowercase()) {
            "ring" -> AudioManager.STREAM_RING
            "alarm" -> AudioManager.STREAM_ALARM
            "notification" -> AudioManager.STREAM_NOTIFICATION
            else -> AudioManager.STREAM_MUSIC
        }
        when (value.lowercase().trim()) {
            "up" -> am.adjustStreamVolume(stream, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
            "down" -> am.adjustStreamVolume(stream, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
            "mute" -> am.adjustStreamVolume(stream, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
            "unmute" -> am.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI)
            else -> {
                val p = value.filter { it.isDigit() }.toIntOrNull()?.coerceIn(0, 100) ?: return "volume value must be 0-100, up, down, mute or unmute"
                am.setStreamVolume(stream, (am.getStreamMaxVolume(stream) * p + 50) / 100, AudioManager.FLAG_SHOW_UI)
            }
        }
        return "${target.ifBlank { "media" }} volume now ${pctOf(am.getStreamVolume(stream), am.getStreamMaxVolume(stream))}%"
    }

    private fun brightness(c: Context, value: String): String {
        if (!Settings.System.canWrite(c)) return "not allowed: 'modify system settings' is off (the user can turn it on in the Dalbit app)"
        val cr = c.contentResolver
        if (value.trim().equals("auto", ignoreCase = true)) {
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC)
            return "brightness set to automatic"
        }
        val p = value.filter { it.isDigit() }.toIntOrNull()?.coerceIn(0, 100) ?: return "brightness value must be 0-100 or auto"
        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, maxOf(1, 255 * p / 100))
        return "brightness $p%"
    }

    private fun alarm(svc: Context, value: String, label: String): String {
        val m = Regex("(\\d{1,2})\\s*[:시]?\\s*(\\d{1,2})?").find(value) ?: return "time must be HH:MM (24h)"
        val h = m.groupValues[1].toInt()
        val min = m.groupValues[2].ifEmpty { "0" }.toInt()
        if (h !in 0..23 || min !in 0..59) return "time must be HH:MM (24h)"
        val i = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, h).putExtra(AlarmClock.EXTRA_MINUTES, min)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (label.isNotBlank()) i.putExtra(AlarmClock.EXTRA_MESSAGE, label.take(40))
        svc.startActivity(i)
        return String.format(Locale.US, "alarm set for %02d:%02d", h, min)
    }

    private fun timer(svc: Context, value: String, label: String): String {
        val v = value.trim().lowercase()
        val n = Regex("\\d+").find(v)?.value?.toIntOrNull() ?: return "timer needs a length in seconds"
        val secs = when {
            v.endsWith("h") || "시간" in v -> n * 3600
            v.endsWith("m") || "분" in v -> n * 60
            else -> n
        }.coerceIn(1, 86_399)
        val i = Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, secs)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (label.isNotBlank()) i.putExtra(AlarmClock.EXTRA_MESSAGE, label.take(40))
        svc.startActivity(i)
        return "timer set for $secs seconds"
    }

    private fun openUrl(svc: Context, url: String): String {
        val u = Uri.parse(url.trim())
        if (u.scheme != "https" && u.scheme != "http") return "only http or https links can be opened"
        if (Safety.urlDenied(url)) return "blocked: banking, payment, or sign-in site"
        svc.startActivity(Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return "opened $url"
    }

    private fun media(c: Context, cmd: String): String {
        val code = when (cmd.lowercase().trim()) {
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous", "prev" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        }
        val am = c.getSystemService(AudioManager::class.java)
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        return "media key $cmd sent"
    }

    // ------------------------------------------------------------ files (needs "all files access")
    private val root: File get() = Environment.getExternalStorageDirectory()

    /** A path inside shared storage, never under Android/ (other apps' data). */
    private fun resolve(rel: String): File? {
        val clean = rel.trim().removePrefix("/").removePrefix("sdcard/").removePrefix("storage/emulated/0/")
        if (clean.isEmpty() || ".." in clean) return null
        val base = root.canonicalFile
        val f = File(base, clean).canonicalFile
        if (!f.path.startsWith(base.path + File.separator)) return null
        // Shared storage ignores letter case, so "android/data" is the same folder as "Android/data".
        val androidDir = File(base, "Android").path
        if (f.path.equals(androidDir, ignoreCase = true) || f.path.startsWith(androidDir + File.separator, ignoreCase = true)) return null
        return f
    }

    private fun rel(f: File) = f.path.removePrefix(root.canonicalPath + File.separator)

    private fun size(b: Long) = when {
        b >= 1_000_000_000 -> String.format(Locale.US, "%.1f GB", b / 1e9)
        b >= 1_000_000 -> String.format(Locale.US, "%.1f MB", b / 1e6)
        else -> String.format(Locale.US, "%d KB", (b + 999) / 1000)
    }

    private fun filesList(target: String): String {
        if (!Environment.isExternalStorageManager()) return "not allowed: 'all files access' is off (the user can turn it on in the Dalbit app)"
        val dir = resolve(target.ifBlank { "Download" }) ?: return "bad folder"
        if (!dir.isDirectory) return "no such folder: $target"
        val items = dir.listFiles()?.sortedByDescending { it.lastModified() } ?: emptyList()
        val files = items.filter { it.isFile }
        val types = files.groupingBy { it.extension.lowercase().ifEmpty { "(none)" } }.eachCount()
            .entries.sortedByDescending { it.value }.take(8).joinToString { "${it.key} x${it.value}" }
        val fmt = SimpleDateFormat("yy-MM-dd", Locale.US)
        val sb = StringBuilder("${rel(dir)}: ${items.size} items, ${size(files.sumOf { it.length() })}; types: $types\n")
        items.take(50).forEach { f ->
            sb.append(if (f.isDirectory) "[folder] " else "").append(f.name.take(80))
            if (f.isFile) sb.append(" | ").append(size(f.length()))
            sb.append(" | ").append(fmt.format(Date(f.lastModified()))).append('\n')
        }
        if (items.size > 50) sb.append("... ${items.size - 50} more")
        return sb.toString()
    }

    private fun filesMove(c: Context, paths: List<String>, target: String): String {
        if (!Environment.isExternalStorageManager()) return "not allowed: 'all files access' is off"
        if (paths.isEmpty()) return "no paths given"
        if (target.isBlank()) return "no target folder"
        val dest = resolve(target) ?: return "bad target folder"
        dest.mkdirs()
        var moved = 0
        val failed = mutableListOf<String>()
        val scan = mutableListOf<String>()
        for (p in paths.take(200)) {
            val f = resolve(p)
            if (f == null || !f.exists() || f == dest || dest.path.startsWith(f.path + File.separator) || f.parentFile == dest) {
                failed += p; continue
            }
            var to = File(dest, f.name)
            var n = 1
            while (to.exists()) {
                to = File(dest, "${f.nameWithoutExtension} ($n)" + if (f.extension.isNotEmpty()) ".${f.extension}" else "")
                n++
            }
            if (f.renameTo(to)) { moved++; scan += f.path; scan += to.path } else failed += p
        }
        if (scan.isNotEmpty()) MediaScannerConnection.scanFile(c, scan.toTypedArray(), null, null)
        return "moved $moved to ${rel(dest)}" + if (failed.isNotEmpty()) "; could not move ${failed.size}: ${failed.take(5).joinToString()}" else ""
    }
}
