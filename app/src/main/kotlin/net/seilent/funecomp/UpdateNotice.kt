package net.seilent.funecomp

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import net.seilent.funecomp.ui.UPDATE_APP

object UpdateNotice {
    const val CHANNEL = "update"
    const val ID = 5
    private const val REQUEST = 3

    fun post(c: Context, version: String): Boolean {
        val nm = manager(c) ?: return false
        nm.notify(ID, notice(c, version, UPDATE_APP).build())
        return true
    }

    fun progress(c: Context, version: String, text: String) {
        val nm = manager(c) ?: return
        nm.notify(ID, notice(c, version, text).setGroup(CHANNEL).setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY).build())
    }

    fun clear(c: Context) {
        c.getSystemService(NotificationManager::class.java)?.cancel(ID)
    }

    fun clearProgress(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java) ?: return
        if (nm.activeNotifications.any { it.id == ID && it.notification.group == CHANNEL }) nm.cancel(ID)
    }

    private fun manager(c: Context): NotificationManager? {
        val nm = c.getSystemService(NotificationManager::class.java) ?: return null
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "App update", NotificationManager.IMPORTANCE_DEFAULT))
        if (!nm.areNotificationsEnabled() || nm.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) return null
        return nm
    }

    private fun notice(c: Context, version: String, text: String): Notification.Builder {
        val intent = Intent(c, Main::class.java).setAction(Main.ACTION_UPDATE)
        val open = PendingIntent.getActivity(c, REQUEST, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(c, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("funeCOMP $version")
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
    }
}
