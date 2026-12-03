package com.viniciusnpaula.ultron_smart_island.service

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.viniciusnpaula.ultron_smart_island.data.NotificationHistoryDb
import com.viniciusnpaula.ultron_smart_island.model.NotificationActivity
import com.viniciusnpaula.ultron_smart_island.model.SmartIslandConfigStore
import com.viniciusnpaula.ultron_smart_island.model.SmartIslandStateStore
import com.viniciusnpaula.ultron_smart_island.ui.AppIconCache
import java.util.concurrent.Executors

class SmartIslandNotificationService : NotificationListenerService() {

    companion object {
        @Volatile
        var isConnected: Boolean = false
            private set

        fun isSilentSyncNotification(
            flags: Int,
            category: String?,
            title: String,
            text: String,
        ): Boolean {
            if ((flags and Notification.FLAG_GROUP_SUMMARY) != 0) return true
            if (category == Notification.CATEGORY_PROGRESS) return true
            val combined = "${title.lowercase()} ${text.lowercase()}"
            return combined.contains("sincronizando") ||
                combined.contains("verificando novas mensagens") ||
                combined.contains("fazendo backup") ||
                combined.contains("syncing messages") ||
                combined.contains("checking for new messages")
        }
    }

    private val historyExecutor = Executors.newSingleThreadExecutor()
    private var lastPurgeAtMs = 0L

    override fun onListenerConnected() {
        super.onListenerConnected()
        isConnected = true
        MediaSessionTracker.start(this)
    }

    override fun onListenerDisconnected() {
        isConnected = false
        MediaSessionTracker.stop()
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        isConnected = false
        MediaSessionTracker.stop()
        historyExecutor.shutdown()
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val item = sbn ?: return
        val pkg = item.packageName ?: return
        if (pkg == packageName || item.isOngoing) return

        val currentCfg = SmartIslandConfigStore.load(this)
        // Regra 1 de privacidade (v2.0): descarte imediato antes de extrair qualquer dado.
        if (currentCfg.privacyAndVisibility.blockedNotificationPackages.any {
                it.trim().equals(pkg, ignoreCase = true)
            }
        ) {
            return
        }

        val notification = item.notification ?: return
        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()?.trim().orEmpty()
        if (title.isEmpty() && text.isEmpty()) return
        if (isSilentSyncNotification(notification.flags, notification.category, title, text)) {
            return
        }

        val appLabel = try {
            val ai = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(ai).toString()
        } catch (_: Throwable) {
            pkg
        }

        val notifKey = item.key ?: "$pkg:${item.id}"
        val postTime = item.postTime

        // Gravação assíncrona no histórico local SQLite respeitando lista de privacidade.
        val toolsCfg = currentCfg.tools
        if (NotificationHistoryDb.shouldRecordNotification(
                toolsCfg.historyEnabled,
                pkg,
                currentCfg.privacyAndVisibility.blockedNotificationPackages +
                    toolsCfg.historyExcludedApps,
            )
        ) {
            historyExecutor.execute {
                try {
                    val db = NotificationHistoryDb.getInstance(applicationContext)
                    db.insert(
                        notifKey = notifKey,
                        packageName = pkg,
                        appName = appLabel,
                        title = title.ifBlank { appLabel },
                        text = text,
                        timestampMs = postTime,
                    )
                    val now = System.currentTimeMillis()
                    if (now - lastPurgeAtMs > 6 * 3600_000L) {
                        lastPurgeAtMs = now
                        db.purgeOlderThanDays(toolsCfg.historyRetentionDays, now)
                    }
                } catch (_: Throwable) {
                }
            }
        }

        var replyIntent: PendingIntent? = null
        var replyInput: RemoteInput? = null
        var replyTitle: String? = null
        val actions = notification.actions
        if (actions != null) {
            for (action in actions) {
                val inputs = action.remoteInputs
                if (inputs != null && inputs.isNotEmpty() && action.actionIntent != null) {
                    replyIntent = action.actionIntent
                    replyInput = inputs[0]
                    replyTitle = action.title?.toString()?.trim()
                    break
                }
            }
        }

        val appIconBitmap = AppIconCache.loadBitmapSync(applicationContext, pkg, sizePx = 72)
            ?: try {
                val drawable = packageManager.getApplicationIcon(pkg)
                drawableToBitmap(drawable, sizePx = 72)
            } catch (_: Throwable) {
                null
            }

        SmartIslandStateStore.updateFromNotification(
            NotificationActivity(
                key = notifKey,
                packageName = pkg,
                appLabel = appLabel,
                title = title,
                text = text,
                contentIntent = notification.contentIntent,
                replyActionIntent = replyIntent,
                remoteInput = replyInput,
                replyLabel = replyTitle,
                appIcon = appIconBitmap,
                timestampMs = postTime,
            ),
        )

        val shouldSuppressHeadsUp = currentCfg.privacyAndVisibility.suppressNativeHeadsUp ||
            SmartIslandStateStore.currentSnapshot.suppressHeadsUp
        val isCallOrAlarm = notification.category == Notification.CATEGORY_CALL ||
            notification.category == Notification.CATEGORY_ALARM
        if (shouldSuppressHeadsUp && !isCallOrAlarm) {
            try {
                setNotificationsShown(arrayOf(notifKey))
            } catch (_: Throwable) {
            }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        val key = sbn?.key
        SmartIslandStateStore.clearNotification(key)
        if (!key.isNullOrBlank()) {
            historyExecutor.execute {
                try {
                    NotificationHistoryDb.getInstance(applicationContext).markDismissedByKey(key)
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun drawableToBitmap(drawable: Drawable, sizePx: Int): Bitmap? {
        return try {
            val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            drawable.setBounds(0, 0, canvas.width, canvas.height)
            drawable.draw(canvas)
            bmp
        } catch (_: Throwable) {
            null
        }
    }
}
