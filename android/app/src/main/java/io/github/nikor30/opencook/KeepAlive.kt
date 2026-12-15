package io.github.nikor30.opencook

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.PowerManager

/**
 * Keeps the process, the CPU and the Wi-Fi awake, so a running programme stays supervised and
 * Home Assistant keeps reaching the API while the screen is off or another app is in front.
 */
class KeepAlive : Service() {
    private var cpu: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Steuerung", NotificationManager.IMPORTANCE_MIN))
        val notice = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.pot)
            .setContentTitle("OpenCook steuert den Kochroboter")
            .build()
        startForeground(1, notice)
        cpu = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "opencook:engine").apply { acquire() }
        @Suppress("DEPRECATION") // WIFI_MODE_FULL_LOW_LATENCY only works while the screen is on
        wifi = applicationContext.getSystemService(WifiManager::class.java)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "opencook:api").apply { acquire() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY

    override fun onDestroy() {
        cpu?.release()
        wifi?.release()
        super.onDestroy()
    }

    private companion object {
        const val CHANNEL = "engine"
    }
}
