package kr.ericssam.dalbit

import android.app.PendingIntent
import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Quick-settings tile: tap = give an instruction, or stop the running task. */
class QsTile : TileService() {
    override fun onStartListening() {
        val t = qsTile ?: return
        t.state = if (AgentRunner.running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.subtitle = if (AgentRunner.running) "실행 중 · 눌러 정지" else "눌러서 지시"
        t.updateTile()
    }

    override fun onClick() {
        if (AgentRunner.running) {
            AgentRunner.stop(this)
            onStartListening()
            return
        }
        val i = Intent(this, TaskInputActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(i)
        }
    }
}
