package kr.ericssam.dalbit

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** "멈추기" on the progress notification: stops the running task (not exported; only our own PendingIntent reaches it). */
class StopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        AgentRunner.stop(context.applicationContext)
    }
}
