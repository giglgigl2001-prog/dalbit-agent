package kr.ericssam.dalbit

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/** Home widget: what Dalbit is doing now; tap to instruct, 정지 to stop. */
class StatusWidget : AppWidgetProvider() {
    companion object {
        private const val ACTION_STOP = "kr.ericssam.dalbit.STOP"

        fun refresh(c: Context) {
            val mgr = AppWidgetManager.getInstance(c)
            val ids = mgr.getAppWidgetIds(ComponentName(c, StatusWidget::class.java))
            if (ids.isEmpty()) return
            val v = RemoteViews(c.packageName, R.layout.widget)
            val (text, dot) = when {
                !DalbitA11yService.isOn() -> "화면 조작 권한이 꺼져 있습니다 · 눌러서 켜기" to Ui.WARN
                AgentRunner.running -> AgentRunner.status to Ui.ACCENT_TXT
                AgentRunner.status.startsWith("끝") -> AgentRunner.status.removePrefix("끝: ") to Ui.OK
                else -> "눌러서 시키기" to Ui.OK
            }
            v.setTextViewText(R.id.widget_status, text)
            v.setInt(R.id.widget_dot, "setColorFilter", dot)
            v.setViewVisibility(R.id.widget_stop, if (AgentRunner.running) android.view.View.VISIBLE else android.view.View.GONE)
            val tap = if (DalbitA11yService.isOn()) Intent(c, TaskInputActivity::class.java)
                      else Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
            v.setOnClickPendingIntent(R.id.widget_root,
                PendingIntent.getActivity(c, 1, tap.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            v.setOnClickPendingIntent(R.id.widget_stop,
                PendingIntent.getBroadcast(c, 2, Intent(c, StatusWidget::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE))
            mgr.updateAppWidget(ids, v)
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) = refresh(context)

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_STOP) AgentRunner.stop(context)
    }
}
