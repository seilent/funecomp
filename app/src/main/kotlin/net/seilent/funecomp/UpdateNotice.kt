package net.seilent.funecomp

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import net.seilent.funecomp.ui.UPDATE_APP
import net.seilent.funecomp.ui.UPDATE_FIRMWARE

object UpdateNotice {
    const val CHANNEL = "update"
    const val ID = 5
    private const val REQUEST = 3
    private const val FIRMWARE_CHANNEL = "firmware"
    private const val FIRMWARE_ID = 7
    private const val FIRMWARE_REQUEST = 4
    private const val PLAYER_ID = 8
    private const val PLAYER_REQUEST = 5
    private const val PLAYER_UPDATE = "player update"

    fun post(c: Context, version: String): Boolean {
        val nm = manager(c) ?: return false
        nm.notify(ID, notice(c, "funeCOMP $version", UPDATE_APP).build())
        return true
    }

    fun firmware(c: Context, board: String, tag: String): Boolean {
        val nm = manager(c, FIRMWARE_CHANNEL, "Firmware update") ?: return false
        nm.notify(board, FIRMWARE_ID, notice(c, "funeOS $tag for ${board.uppercase()}", UPDATE_FIRMWARE, FIRMWARE_CHANNEL, Main.ACTION_FIRMWARE, FIRMWARE_REQUEST).build())
        return true
    }

    fun player(c: Context, unit: String, version: String, board: String): Boolean {
        val nm = manager(c, FIRMWARE_CHANNEL, "Firmware update") ?: return false
        nm.notify(unit, PLAYER_ID, notice(c, "funeOS $version for ${board.uppercase()}", PLAYER_UPDATE, FIRMWARE_CHANNEL, Main.ACTION_FIRMWARE, PLAYER_REQUEST).build())
        return true
    }

    fun progress(c: Context, version: String, text: String) {
        val nm = manager(c) ?: return
        nm.notify(ID, notice(c, "funeCOMP $version", text).setGroup(CHANNEL).setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY).build())
    }

    fun clear(c: Context) {
        c.getSystemService(NotificationManager::class.java)?.cancel(ID)
    }

    fun clearFirmware(c: Context, board: String) {
        c.getSystemService(NotificationManager::class.java)?.cancel(board, FIRMWARE_ID)
    }

    fun clearPlayer(c: Context, unit: String) {
        c.getSystemService(NotificationManager::class.java)?.cancel(unit, PLAYER_ID)
    }

    fun clearProgress(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java) ?: return
        if (nm.activeNotifications.any { it.id == ID && it.notification.group == CHANNEL }) nm.cancel(ID)
    }

    private fun manager(c: Context, channel: String = CHANNEL, name: String = "App update"): NotificationManager? {
        val nm = c.getSystemService(NotificationManager::class.java) ?: return null
        nm.createNotificationChannel(NotificationChannel(channel, name, NotificationManager.IMPORTANCE_DEFAULT))
        if (!nm.areNotificationsEnabled() || nm.getNotificationChannel(channel)?.importance == NotificationManager.IMPORTANCE_NONE) return null
        return nm
    }

    private fun notice(c: Context, title: String, text: String, channel: String = CHANNEL, action: String = Main.ACTION_UPDATE, request: Int = REQUEST): Notification.Builder {
        val intent = Intent(c, Main::class.java).setAction(action)
        val open = PendingIntent.getActivity(c, request, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(c, channel)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
    }
}
