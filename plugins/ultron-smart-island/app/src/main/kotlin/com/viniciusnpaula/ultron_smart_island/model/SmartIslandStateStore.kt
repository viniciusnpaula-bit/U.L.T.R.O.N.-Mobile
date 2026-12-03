package com.viniciusnpaula.ultron_smart_island.model

import android.app.PendingIntent
import android.app.RemoteInput
import android.graphics.Bitmap
import com.viniciusnpaula.ultron_smart_island.service.ChargingTelemetry
import java.util.concurrent.CopyOnWriteArrayList

enum class IslandMode {
    IDLE,
    LISTENING,
    PROCESSING,
    TOOL,
    CONFIRM,
    SPEAKING,
    NOTIFICATION,
}

data class IslandVisualState(
    val mode: IslandMode = IslandMode.IDLE,
    val title: String = "U.L.T.R.O.N.",
    val subtitle: String = "ULTRON Dynamic islands ativa",
    val accentColor: Int = 0xFFEF233C.toInt(),
    val persona: String = "ULTRON",
    val packageName: String = "",
    val hasInlineReply: Boolean = false,
    val updatedAtMs: Long = System.currentTimeMillis(),
)

data class NotificationActivity(
    val key: String,
    val packageName: String,
    val appLabel: String,
    val title: String,
    val text: String,
    val contentIntent: PendingIntent?,
    val replyActionIntent: PendingIntent?,
    val remoteInput: RemoteInput?,
    val replyLabel: String?,
    val appIcon: Bitmap?,
    val timestampMs: Long,
) {
    val hasInlineReply: Boolean
        get() = replyActionIntent != null && remoteInput != null
}

data class MediaActivity(
    val packageName: String,
    val title: String,
    val artist: String,
    val albumArt: Bitmap?,
    val dominantColor: Int,
    val isPlaying: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val positionUpdatedAtMs: Long,
    val secondaryColor: Int = dominantColor,
    val customActionLabel: String? = null,
    val outputDeviceName: String = "Alto-falante",
) {
    fun estimatedPositionMs(nowMs: Long = System.currentTimeMillis()): Long {
        if (!isPlaying) return positionMs.coerceAtLeast(0L)
        val delta = (nowMs - positionUpdatedAtMs).coerceAtLeast(0L)
        val est = (positionMs + delta).coerceAtLeast(0L)
        return if (durationMs > 0L) est.coerceAtMost(durationMs) else est
    }
}

data class SystemEventActivity(
    val title: String,
    val subtitle: String,
    val accentColor: Int,
    val timestampMs: Long,
)

data class IslandSnapshot(
    val coreState: IslandVisualState = IslandVisualState(),
    val notification: NotificationActivity? = null,
    val systemEvent: SystemEventActivity? = null,
    val media: MediaActivity? = null,
    val timer: TimerActivity? = null,
    val resolved: ResolvedIslandSlots = ResolvedIslandSlots(ActivityKind.NONE, ActivityKind.NONE),
    val foregroundPackage: String = "",
    val recentApps: List<String> = emptyList(),
    val activeNotifications: List<NotificationActivity> = emptyList(),
    val activeNotificationIndex: Int = 0,
    val charging: ChargingTelemetry? = null,
    val audioLevel: Float = 0f,
    val suppressHeadsUp: Boolean = false,
)

object SmartIslandStateStore {
    private val listeners = CopyOnWriteArrayList<(IslandVisualState) -> Unit>()
    private val snapshotListeners = CopyOnWriteArrayList<(IslandSnapshot) -> Unit>()

    @Volatile
    var currentState: IslandVisualState = IslandVisualState()
        private set

    @Volatile
    var currentSnapshot: IslandSnapshot = IslandSnapshot()
        private set

    fun addListener(listener: (IslandVisualState) -> Unit) {
        listeners.addIfAbsent(listener)
        listener(currentState)
    }

    fun removeListener(listener: (IslandVisualState) -> Unit) {
        listeners.remove(listener)
    }

    fun addSnapshotListener(listener: (IslandSnapshot) -> Unit) {
        snapshotListeners.addIfAbsent(listener)
        listener(currentSnapshot)
    }

    fun removeSnapshotListener(listener: (IslandSnapshot) -> Unit) {
        snapshotListeners.remove(listener)
    }

    @Synchronized
    fun updateFromCore(
        modeName: String,
        title: String,
        subtitle: String,
        accentColor: Int?,
        persona: String?,
    ) {
        val resolvedMode = when (modeName.trim().lowercase()) {
            "listening" -> IslandMode.LISTENING
            "processing" -> IslandMode.PROCESSING
            "tool" -> IslandMode.TOOL
            "confirm" -> IslandMode.CONFIRM
            "speaking" -> IslandMode.SPEAKING
            "notification" -> IslandMode.NOTIFICATION
            else -> IslandMode.IDLE
        }
        val prevCore = currentSnapshot.coreState
        val resolvedTitle = title.ifBlank {
            when (resolvedMode) {
                IslandMode.LISTENING -> "Ouvindo..."
                IslandMode.PROCESSING -> "Pensando..."
                IslandMode.TOOL -> "Executando..."
                IslandMode.CONFIRM -> "Confirmação"
                IslandMode.SPEAKING -> "Respondendo"
                IslandMode.NOTIFICATION -> "Notificação"
                IslandMode.IDLE -> "U.L.T.R.O.N."
            }
        }
        val resolvedSub = subtitle.ifBlank {
            when (resolvedMode) {
                IslandMode.IDLE -> "ULTRON Dynamic islands pronta"
                else -> prevCore.subtitle
            }
        }
        val nextCore = prevCore.copy(
            mode = resolvedMode,
            title = resolvedTitle.take(48),
            subtitle = resolvedSub.take(72),
            accentColor = accentColor ?: prevCore.accentColor,
            persona = persona?.ifBlank { prevCore.persona } ?: prevCore.persona,
            packageName = "",
            hasInlineReply = false,
            updatedAtMs = System.currentTimeMillis(),
        )
        publish(currentSnapshot.copy(coreState = nextCore))
    }

    @Synchronized
    fun updateFromNotification(activity: NotificationActivity) {
        val updatedList = (listOf(activity) +
            currentSnapshot.activeNotifications.filter { it.key != activity.key }).take(12)
        publish(
            currentSnapshot.copy(
                notification = activity,
                activeNotifications = updatedList,
                activeNotificationIndex = 0,
            ),
        )
    }

    @Synchronized
    fun updateFromNotification(
        packageName: String,
        appLabel: String,
        title: String,
        text: String,
        hasInlineReply: Boolean,
    ) {
        val activity = NotificationActivity(
            key = "$packageName:${System.currentTimeMillis()}",
            packageName = packageName,
            appLabel = appLabel,
            title = title,
            text = text,
            contentIntent = null,
            replyActionIntent = null,
            remoteInput = null,
            replyLabel = if (hasInlineReply) "Responder" else null,
            appIcon = null,
            timestampMs = System.currentTimeMillis(),
        )
        updateFromNotification(activity)
    }

    @Synchronized
    fun clearNotification(key: String? = null) {
        if (key == null) {
            if (currentSnapshot.notification == null && currentSnapshot.activeNotifications.isEmpty()) {
                return
            }
            publish(
                currentSnapshot.copy(
                    notification = null,
                    activeNotifications = emptyList(),
                    activeNotificationIndex = 0,
                ),
            )
            return
        }
        val remaining = currentSnapshot.activeNotifications.filter { it.key != key }
        if (remaining.size == currentSnapshot.activeNotifications.size &&
            currentSnapshot.notification?.key != key
        ) {
            return
        }
        val nextNotif = if (currentSnapshot.notification?.key == key) {
            remaining.firstOrNull()
        } else {
            currentSnapshot.notification
        }
        val nextIdx = if (nextNotif != null) {
            remaining.indexOfFirst { it.key == nextNotif.key }.coerceAtLeast(0)
        } else {
            0
        }
        publish(
            currentSnapshot.copy(
                notification = nextNotif,
                activeNotifications = remaining,
                activeNotificationIndex = nextIdx,
            ),
        )
    }

    @Synchronized
    fun cycleActiveNotification() {
        val list = currentSnapshot.activeNotifications
        if (list.size <= 1) return
        val nextIdx = (currentSnapshot.activeNotificationIndex + 1) % list.size
        publish(
            currentSnapshot.copy(
                notification = list[nextIdx],
                activeNotificationIndex = nextIdx,
            ),
        )
    }

    @Synchronized
    fun updateCharging(telemetry: ChargingTelemetry?) {
        publish(currentSnapshot.copy(charging = telemetry))
    }

    @Synchronized
    fun updateAudioLevel(level: Float) {
        val clamped = level.coerceIn(0f, 1f)
        if (kotlin.math.abs(currentSnapshot.audioLevel - clamped) < 0.01f) return
        publish(currentSnapshot.copy(audioLevel = clamped))
    }

    @Synchronized
    fun updateHeadsUpSuppression(suppressed: Boolean) {
        if (currentSnapshot.suppressHeadsUp == suppressed) return
        publish(currentSnapshot.copy(suppressHeadsUp = suppressed))
    }

    @Synchronized
    fun updateMedia(media: MediaActivity?) {
        publish(currentSnapshot.copy(media = media))
    }

    @Synchronized
    fun updateTimer(timer: TimerActivity?) {
        publish(currentSnapshot.copy(timer = timer))
    }

    @Synchronized
    fun clearTimer() {
        if (currentSnapshot.timer == null) return
        publish(currentSnapshot.copy(timer = null))
    }

    @Synchronized
    fun updateForegroundPackage(packageName: String) {
        val pkg = packageName.trim()
        val updatedRecent = if (pkg.isNotEmpty() && !pkg.contains("launcher", ignoreCase = true)) {
            (listOf(pkg) + currentSnapshot.recentApps.filter { it != pkg }).take(6)
        } else {
            currentSnapshot.recentApps
        }
        if (currentSnapshot.foregroundPackage == pkg && updatedRecent == currentSnapshot.recentApps) {
            return
        }
        publish(currentSnapshot.copy(foregroundPackage = pkg, recentApps = updatedRecent))
    }

    @Synchronized
    fun recordRecentApp(packageName: String) {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return
        val updatedRecent = (listOf(pkg) + currentSnapshot.recentApps.filter { it != pkg }).take(6)
        publish(currentSnapshot.copy(recentApps = updatedRecent))
    }

    @Synchronized
    fun updateSystemEvent(title: String, subtitle: String, accentColor: Int) {
        publish(
            currentSnapshot.copy(
                systemEvent = SystemEventActivity(
                    title = title.take(48),
                    subtitle = subtitle.take(72),
                    accentColor = accentColor,
                    timestampMs = System.currentTimeMillis(),
                ),
            ),
        )
    }

    @Synchronized
    fun clearSystemEvent(timestampMs: Long? = null) {
        val currentEvent = currentSnapshot.systemEvent ?: return
        if (timestampMs != null && currentEvent.timestampMs != timestampMs) return
        publish(currentSnapshot.copy(systemEvent = null))
    }

    @Synchronized
    fun resetToIdle() {
        val prevCore = currentSnapshot.coreState
        val idleCore = prevCore.copy(
            mode = IslandMode.IDLE,
            title = "U.L.T.R.O.N.",
            subtitle = "ULTRON Dynamic islands ativa",
            packageName = "",
            hasInlineReply = false,
            updatedAtMs = System.currentTimeMillis(),
        )
        publish(
            currentSnapshot.copy(
                coreState = idleCore,
                notification = null,
                systemEvent = null,
            ),
        )
    }

    private fun publish(candidate: IslandSnapshot) {
        val mediaActive = candidate.media != null && candidate.media.title.isNotBlank()
        val hasEvent = candidate.notification != null || candidate.systemEvent != null
        val hasActiveTimer = candidate.timer != null && candidate.timer.totalDurationMs > 0L
        val slots = IslandPriorityQueue.resolveSlots(
            coreMode = candidate.coreState.mode,
            hasNotification = hasEvent,
            hasActiveMedia = mediaActive,
            hasActiveTimer = hasActiveTimer,
        )
        val snapshot = candidate.copy(resolved = slots)
        currentSnapshot = snapshot

        val legacyState = when (slots.primary) {
            ActivityKind.ULTRON_CRITICAL,
            ActivityKind.ULTRON_ACTIVE -> snapshot.coreState
            ActivityKind.NOTIFICATION -> {
                val n = snapshot.notification
                snapshot.coreState.copy(
                    mode = IslandMode.NOTIFICATION,
                    title = (n?.title?.ifBlank { n.appLabel } ?: "Notificação").take(48),
                    subtitle = (n?.text?.ifBlank { n.appLabel } ?: "").take(72),
                    packageName = n?.packageName.orEmpty(),
                    hasInlineReply = n?.hasInlineReply == true,
                    updatedAtMs = n?.timestampMs ?: System.currentTimeMillis(),
                )
            }
            ActivityKind.TIMER -> {
                val t = snapshot.timer
                val formatted = if (t != null) {
                    IslandTimerEngine.formatRemaining(t.effectiveRemainingMs())
                } else {
                    "00:00"
                }
                snapshot.coreState.copy(
                    mode = IslandMode.IDLE,
                    title = "${t?.label ?: "Foco"} · $formatted".take(48),
                    subtitle = if (t?.isRunning == true) "Timer em andamento" else "Timer pausado",
                    updatedAtMs = System.currentTimeMillis(),
                )
            }
            ActivityKind.MEDIA -> {
                val m = snapshot.media
                snapshot.coreState.copy(
                    mode = IslandMode.IDLE,
                    title = (m?.title ?: "Mídia").take(48),
                    subtitle = (m?.artist ?: "").take(72),
                    accentColor = m?.dominantColor ?: snapshot.coreState.accentColor,
                    packageName = m?.packageName.orEmpty(),
                    updatedAtMs = m?.positionUpdatedAtMs ?: System.currentTimeMillis(),
                )
            }
            ActivityKind.NONE -> snapshot.coreState
        }
        currentState = legacyState

        for (listener in listeners) {
            try {
                listener(legacyState)
            } catch (_: Throwable) {
            }
        }
        for (listener in snapshotListeners) {
            try {
                listener(snapshot)
            } catch (_: Throwable) {
            }
        }
    }
}
