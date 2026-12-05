package com.shishir.modelbridge.core

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.shishir.modelbridge.MainActivity
import com.shishir.modelbridge.R

/** Actionable notifications: key exhausted, build finished (Install), agent done / needs input. */
object Notify {
    const val CH_SERVER = "server"
    const val CH_EVENTS = "events"
    const val CH_AGENT = "agent"

    fun init(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_SERVER, "Local server", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_EVENTS, "Keys & builds", NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(CH_AGENT, "Agent tasks", NotificationManager.IMPORTANCE_DEFAULT))
    }

    private fun pi(context: Context, req: Int, intent: Intent): PendingIntent =
        PendingIntent.getActivity(context, req, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    fun openApp(context: Context, req: Int, route: String = "home"): PendingIntent =
        pi(context, req, Intent(context, MainActivity::class.java).putExtra("route", route).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))

    fun keyExhausted(context: Context, label: String, reason: String) {
        val n = NotificationCompat.Builder(context, CH_EVENTS)
            .setSmallIcon(R.drawable.ic_stat_bridge)
            .setContentTitle("Key cooling down: $label")
            .setContentText(reason)
            .setAutoCancel(true)
            .setContentIntent(openApp(context, 41, "keys"))
            .addAction(0, "View keys", openApp(context, 42, "keys"))
            .build()
        context.getSystemService(NotificationManager::class.java).notify(1001, n)
    }

    fun buildFinished(context: Context, repo: String, apkPath: String?, releaseUrl: String?) {
        val b = NotificationCompat.Builder(context, CH_EVENTS)
            .setSmallIcon(R.drawable.ic_stat_bridge)
            .setContentTitle("Build finished: $repo")
            .setContentText(if (apkPath != null) "Tap Install to install the APK" else "Tap to open the release")
            .setAutoCancel(true)
        if (apkPath != null) {
            val install = Intent(context, InstallReceiver::class.java).putExtra("path", apkPath)
            b.addAction(0, "Install", PendingIntent.getBroadcast(context, 43, install, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        }
        if (releaseUrl != null) {
            b.addAction(0, "Release page", pi(context, 44, Intent(Intent.ACTION_VIEW, android.net.Uri.parse(releaseUrl))))
        }
        b.setContentIntent(openApp(context, 45, "agent"))
        context.getSystemService(NotificationManager::class.java).notify(1002, b.build())
    }

    fun agentDone(context: Context, title: String, summary: String, sessionId: String) {
        val n = NotificationCompat.Builder(context, CH_AGENT)
            .setSmallIcon(R.drawable.ic_stat_bridge)
            .setContentTitle("Agent finished: $title")
            .setContentText(summary.take(120))
            .setStyle(NotificationCompat.BigTextStyle().bigText(summary.take(400)))
            .setAutoCancel(true)
            .setContentIntent(pi(context, 46, Intent(context, MainActivity::class.java)
                .putExtra("route", "agent").putExtra("session", sessionId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)))
            .build()
        context.getSystemService(NotificationManager::class.java).notify(1003, n)
    }

    fun agentRunning(context: Context, title: String): android.app.Notification {
        val stop = Intent(context, AgentStopReceiver::class.java)
        return NotificationCompat.Builder(context, CH_AGENT)
            .setSmallIcon(R.drawable.ic_stat_bridge)
            .setContentTitle("Agent working: $title")
            .setContentText("Runs in background — screen can be off")
            .setOngoing(true)
            .addAction(0, "Stop", PendingIntent.getBroadcast(context, 47, stop, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            .setContentIntent(openApp(context, 48, "agent"))
            .build()
    }
}

class InstallReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val path = intent.getStringExtra("path") ?: return
        Updater.install(context, java.io.File(path))
    }
}

class AgentStopReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        AgentRunner.cancelCurrent()
    }
}