package com.shishir.modelbridge.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.content.ComponentName
import android.service.quicksettings.TileService
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import com.shishir.modelbridge.MainActivity
import com.shishir.modelbridge.R

class StopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        ServerService.stop(context)
    }
}

class ServerService : Service() {

    private var server: BridgeServer? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
    private var thermalListener: PowerManager.OnThermalStatusChangedListener? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Server", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Shows when the ModelBridge local API server is running"
            setShowBadge(false)
        })
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_RESTART) {
            runCatching { server?.stop() }
            server = null
            Store.log(LogEntry(type = LogType.INFO, message = "Restarting server (port change)"))
        }
        val desiredPort = Store.state.value.settings.port
        startForegroundCompat(buildNotification(urlFor(desiredPort)))
        if (server != null) return START_STICKY
        Store.setServerStarting(true)
        try {
            val (s, boundPort) = startWithPortFallback(desiredPort)
            server = s
            if (boundPort != desiredPort) {
                Store.updateSettings { it.copy(port = boundPort) }
                Store.log(LogEntry(type = LogType.SWITCH,
                    message = "Port $desiredPort is busy → automatically switched to $boundPort"))
            }
            Store.setServerRunning(true)
            Store.log(LogEntry(type = LogType.INFO, message = "Server started on port $boundPort"))
            getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(urlFor(boundPort)))
            acquireLocks()
            syncTile()
            if (Store.state.value.settings.mdns) Mdns.register(this, boundPort)
            startIdleWatch()
            registerThermal()
        } catch (e: Exception) {
            Store.log(LogEntry(type = LogType.ERROR, message = "Server failed to start: ${e.message}"))
            Store.setServerRunning(false)
            syncTile()
            stopSelf()
        }
        return START_STICKY
    }

    /** Try the desired port, then walk upward until one binds (fixes EADDRINUSE). */
    private fun startWithPortFallback(desired: Int): Pair<BridgeServer, Int> {
        var lastError: Exception? = null
        for (port in PortPicker.candidates(desired)) {
            val s = BridgeServer(port)
            try {
                // 30s socket read timeout: large IDE request bodies over Wi-Fi,
                // and clients that wait ~1s for "100 Continue" before sending.
                s.start(30_000, false)
                return s to port
            } catch (e: Exception) {
                runCatching { s.stop() }
                if (!PortPicker.isAddressInUse(e)) throw e
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("No free port found")
    }

    private fun urlFor(port: Int): String {
        val ip = Net.localIpv4()
        return if (ip.isNotEmpty()) "http://$ip:$port/v1" else "http://<phone-ip>:$port/v1"
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun acquireLocks() {
        if (wakeLock == null) {
            val pm = getSystemService(PowerManager::class.java)
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "modelbridge:server").apply { acquire() }
        }
        if (wifiLock == null) {
            val wm = applicationContext.getSystemService(WifiManager::class.java)
            val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wifiLock = wm.createWifiLock(mode, "modelbridge:wifi").apply { acquire() }
        }
    }

    private fun buildNotification(url: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getBroadcast(this, 1, Intent(this, StopReceiver::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_bridge)
            .setContentTitle("ModelBridge server active")
            .setContentText(url)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    /** Optional idle auto-stop: after N minutes without a request, stop to save battery. */
    private fun startIdleWatch() {
        scope.launch {
            while (server != null) {
                kotlinx.coroutines.delay(30_000)
                val mins = Store.state.value.settings.idleStopMinutes
                if (mins > 0 && System.currentTimeMillis() - BridgeServer.lastRequestAt > mins * 60_000L) {
                    Store.log(LogEntry(type = LogType.INFO, message = "Idle for $mins min → auto-stopping server"))
                    stopSelf()
                    break
                }
            }
        }
    }

    /** Pause serving while the phone is thermally throttled (battery + hardware protection). */
    private fun registerThermal() {
        if (Build.VERSION.SDK_INT < 29) return
        val pm = getSystemService(PowerManager::class.java)
        val l = PowerManager.OnThermalStatusChangedListener { status ->
            val hot = status >= PowerManager.THERMAL_STATUS_SEVERE
            if (hot != BridgeServer.thermalPaused) {
                BridgeServer.thermalPaused = hot
                Store.log(LogEntry(type = if (hot) LogType.INFO else LogType.SUCCESS,
                    message = if (hot) "Phone is hot → pausing requests until it cools" else "Phone cooled → resuming requests"))
            }
        }
        thermalListener = l
        runCatching { pm.addThermalStatusListener(mainExecutor, l) }
    }

    override fun onDestroy() {
        scope.cancel()
        thermalListener?.let { l ->
            if (Build.VERSION.SDK_INT >= 29) runCatching { getSystemService(PowerManager::class.java).removeThermalStatusListener(l) }
        }
        thermalListener = null
        BridgeServer.thermalPaused = false
        Mdns.unregister(this)
        runCatching { server?.stop() }
        server = null
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        wakeLock = null
        runCatching { wifiLock?.takeIf { it.isHeld }?.release() }
        wifiLock = null
        Store.setServerRunning(false)
        Store.log(LogEntry(type = LogType.INFO, message = "Server stopped"))
        syncTile()
        super.onDestroy()
    }

    /** Refresh the Quick Settings tile so it always shows the real server state. */
    private fun syncTile() {
        runCatching {
            TileService.requestListeningState(this, ComponentName(this, ServerTileService::class.java))
        }
    }

    companion object {
        const val CHANNEL = "server"
        const val NOTIF_ID = 42
        const val ACTION_STOP = "com.shishir.modelbridge.STOP"
        const val ACTION_RESTART = "com.shishir.modelbridge.RESTART"

        fun start(context: Context) {
            val i = Intent(context, ServerService::class.java)
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i) else context.startService(i)
        }

        /** Rebind on the (possibly new) configured port without losing foreground state. */
        fun restart(context: Context) {
            val i = Intent(context, ServerService::class.java).setAction(ACTION_RESTART)
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i) else context.startService(i)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, ServerService::class.java))
        }
    }
}