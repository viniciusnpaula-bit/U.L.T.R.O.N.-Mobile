package com.viniciusnpaula.ultron_smart_island.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import androidx.core.app.NotificationCompat
import com.viniciusnpaula.ultron_smart_island.MainActivity
import com.viniciusnpaula.ultron_smart_island.R

/**
 * Fallback de overlay com `SYSTEM_ALERT_WINDOW` quando o usuário ainda não habilitou
 * o Serviço de Acessibilidade.
 */
class SmartIslandOverlayService : Service() {

    companion object {
        private const val CHANNEL_ID = "smart_island_overlay_channel"
        private const val NOTIFICATION_ID = 4102
        const val ACTION_START = "com.viniciusnpaula.ultron_smart_island.START_OVERLAY"
        const val ACTION_STOP = "com.viniciusnpaula.ultron_smart_island.STOP_OVERLAY"

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        private var activeInstance: SmartIslandOverlayService? = null

        fun refreshOverlayConfig() {
            activeInstance?.overlayController?.refreshConfigAndRedraw()
        }

        fun openQuickPanelFromTile() {
            activeInstance?.overlayController?.openQuickPanelFromExternal()
        }

        fun start(context: Context) {
            val intent = Intent(context, SmartIslandOverlayService::class.java).apply {
                action = ACTION_START
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, SmartIslandOverlayService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }

    private var overlayController: SmartIslandOverlayController? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP || !Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }

        ensureNotificationChannel()
        val openPending = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_smart_island_launcher)
            .setContentTitle("ULTRON Dynamic islands")
            .setContentText("Overlay fallback ativo")
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openPending)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        activeInstance = this
        if (overlayController == null) {
            overlayController = SmartIslandOverlayController(
                context = this,
                useAccessibilityOverlay = false,
            ).also { it.attach() }
        } else {
            overlayController?.refreshConfigAndRedraw()
        }
        isRunning = true
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        overlayController?.refreshConfigAndRedraw()
    }

    override fun onDestroy() {
        isRunning = false
        if (activeInstance === this) {
            activeInstance = null
        }
        overlayController?.detach()
        overlayController = null
        super.onDestroy()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                "ULTRON Dynamic islands Overlay",
                NotificationManager.IMPORTANCE_LOW,
            )
            nm?.createNotificationChannel(channel)
        }
    }
}
