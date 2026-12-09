package app.aibrowser.browser

import android.app.Notification
import android.app.Activity
import android.app.ActivityManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.IBinder
import app.aibrowser.R

/** Keeps the process that owns the open Gecko session eligible for foreground execution. */
class BrowserSessionService : Service() {
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            promote()
            promoted = this
        } catch (_: RuntimeException) {
            BrowserActivity.activeHost?.serviceUnavailable()
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        if (BrowserActivity.activeHost?.closingOrFailed != false) stopSelfResult(startId)
        return START_NOT_STICKY
    }

    private fun promote() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = "browser_session"
        manager.createNotificationChannel(NotificationChannel(channel, "浏览会话", NotificationManager.IMPORTANCE_LOW))
        val notification = Notification.Builder(this, channel)
            .setSmallIcon(R.drawable.ic_browser_notification)
            .setContentTitle("浏览器正在运行")
            .setContentText("打开浏览器菜单，点「关闭」可结束会话")
            .setOngoing(true)
        notification.setContentIntent(PendingIntent.getActivity(
            this, 0, Intent(this, ResumeBrowserActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        ))
        startForeground(1, notification.build())
    }

    override fun onDestroy() {
        if (promoted === this) promoted = null
        super.onDestroy()
    }

    companion object {
        private var promoted: BrowserSessionService? = null

        // Android may suppress the original foreground notification while permission is pending.
        fun refreshNotification() {
            val service = promoted ?: return
            try {
                service.promote()
            } catch (_: RuntimeException) {
                BrowserActivity.activeHost?.serviceUnavailable()
            }
        }

        // A pending start must promote first, even when Close wins the race.
        fun stopWhenPromoted() { promoted?.stopSelf() }
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

/** Runs in a separate transient task so bringing the original task forward preserves any picker on top. */
class ResumeBrowserActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val host = BrowserActivity.activeHost
        if (host != null && !host.closingOrFailed) {
            val tasks = getSystemService(ActivityManager::class.java).appTasks
            val restored = tasks.any { task ->
                runCatching {
                    if (task.taskInfo?.taskId != host.taskId) false
                    else {
                        task.moveToFront()
                        true
                    }
                }.getOrDefault(false)
            }
            if (!restored) startActivity(host.reopenIntent())
        }
        finish()
    }
}
