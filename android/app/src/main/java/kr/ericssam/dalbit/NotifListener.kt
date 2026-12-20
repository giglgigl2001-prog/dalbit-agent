package kr.ericssam.dalbit

import android.app.Notification
import android.content.Context
import android.content.pm.PackageManager
import android.service.notification.NotificationListenerService
import java.util.concurrent.ConcurrentHashMap

/**
 * Notification access for "알림 정리": list and clear. Protected apps (banking, payment, auth) are never listed,
 * and messenger contents stay hidden unless the user consented for that app.
 */
class NotifListener : NotificationListenerService() {
    companion object {
        @Volatile var instance: NotifListener? = null
        fun isOn() = instance != null

        private val ids = ConcurrentHashMap<String, String>() // short id (n1, n2...) -> notification key

        private fun label(pm: PackageManager, pkg: String): String = try {
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (_: Exception) { pkg }

        fun list(c: Context): String {
            val s = instance ?: return "not allowed: notification access is off (the user can turn it on in the Dalbit app)"
            val all = try { s.activeNotifications } catch (_: Exception) { null } ?: return "could not read notifications"
            ids.clear()
            val pm = c.packageManager
            val consented = Prefs.consented(c)
            val sb = StringBuilder()
            var n = 0
            var hidden = 0
            for (sbn in all.sortedByDescending { it.postTime }) {
                if (sbn.packageName == c.packageName) continue
                if (Safety.isDenied(sbn.packageName)) { hidden++; continue }
                if (n >= 60) break
                n++
                val id = "n$n"
                ids[id] = sbn.key
                val ex = sbn.notification.extras
                val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().replace('\n', ' ')
                val text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty().replace('\n', ' ')
                val body = if (Safety.needsConsent(sbn.packageName) && sbn.packageName !in consented) "(content hidden: messenger)"
                           else "${title.take(40)} - ${text.take(60)}"
                sb.append(id).append(" | ").append(label(pm, sbn.packageName)).append(" | ").append(body).append(" | ")
                    .append(if (sbn.isClearable) "clearable" else "ongoing").append('\n')
            }
            if (n == 0 && hidden == 0) return "no notifications"
            if (hidden > 0) sb.append("($hidden notifications from protected apps not shown)")
            return sb.toString()
        }

        fun clear(c: Context, target: String): String {
            val s = instance ?: return "not allowed: notification access is off"
            val t = target.trim()
            if (t.isEmpty() || t.equals("all", ignoreCase = true)) {
                s.cancelAllNotifications()
                return "cleared all clearable notifications"
            }
            val keys = t.split(',', ' ').map { it.trim() }.filter { it.isNotEmpty() }.mapNotNull { ids[it] }
            if (keys.isNotEmpty()) {
                keys.forEach { s.cancelNotification(it) }
                return "cleared ${keys.size}"
            }
            val pm = c.packageManager
            val hit = s.activeNotifications.filter {
                it.isClearable && (label(pm, it.packageName).contains(t, ignoreCase = true) || it.packageName.contains(t, ignoreCase = true))
            }
            hit.forEach { s.cancelNotification(it.key) }
            return if (hit.isEmpty()) "no clearable notifications matched '$t'" else "cleared ${hit.size} from $t"
        }
    }

    override fun onListenerConnected() { instance = this }
    override fun onListenerDisconnected() { instance = null }
}
