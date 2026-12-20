package org.scrctl.android.gui.session

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import org.scrctl.android.gui.R

/** Keep the active HP transport alive only while DocumentsUI covers the session. */
class HpPickerService : Service() {
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val channel = "hp-picker"
        val title = getString(R.string.session_send_file)
        getSystemService(NotificationManager::class.java)!!.createNotificationChannel(
            NotificationChannel(channel, title, NotificationManager.IMPORTANCE_LOW)
        )
        startForeground(209, Notification.Builder(this, channel)
            .setContentTitle(title)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setOngoing(true).build())
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int) { stopSelf(startId) }
}
