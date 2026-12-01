package com.viniciusnpaula.ultron_smart_island.model

enum class ActivityPriority(val rank: Int) {
    CRITICAL(100),
    ACTIVE_AI(80),
    EVENT(60),
    TIMER(50),
    CONTINUOUS(40),
    IDLE(0),
}

enum class ActivityKind {
    NONE,
    ULTRON_CRITICAL,
    ULTRON_ACTIVE,
    NOTIFICATION,
    TIMER,
    MEDIA,
}

data class ResolvedIslandSlots(
    val primary: ActivityKind,
    val secondary: ActivityKind,
)

data class LockscreenRenderDecision(
    val visible: Boolean,
    val title: String,
    val subtitle: String,
    val hideActions: Boolean,
)

object IslandPriorityQueue {

    /**
     * Resolve a hierarquia entre estados críticos do U.L.T.R.O.N., IA ativa, notificações e mídia,
     * retornando também a atividade secundária para exibição de indicador split na pílula.
     */
    fun resolveSlots(
        coreMode: IslandMode,
        hasNotification: Boolean,
        hasActiveMedia: Boolean,
        hasActiveTimer: Boolean = false,
    ): ResolvedIslandSlots {
        val candidates = mutableListOf<Pair<Int, ActivityKind>>()

        when (coreMode) {
            IslandMode.CONFIRM -> candidates.add(ActivityPriority.CRITICAL.rank to ActivityKind.ULTRON_CRITICAL)
            IslandMode.LISTENING,
            IslandMode.PROCESSING,
            IslandMode.TOOL,
            IslandMode.SPEAKING -> candidates.add(ActivityPriority.ACTIVE_AI.rank to ActivityKind.ULTRON_ACTIVE)
            IslandMode.NOTIFICATION,
            IslandMode.IDLE -> Unit
        }

        if (hasNotification || coreMode == IslandMode.NOTIFICATION) {
            candidates.add(ActivityPriority.EVENT.rank to ActivityKind.NOTIFICATION)
        }
        if (hasActiveTimer) {
            candidates.add(ActivityPriority.TIMER.rank to ActivityKind.TIMER)
        }
        if (hasActiveMedia) {
            candidates.add(ActivityPriority.CONTINUOUS.rank to ActivityKind.MEDIA)
        }

        if (candidates.isEmpty()) {
            return ResolvedIslandSlots(primary = ActivityKind.NONE, secondary = ActivityKind.NONE)
        }
        candidates.sortByDescending { it.first }
        val primary = candidates[0].second
        val secondary = if (candidates.size > 1) candidates[1].second else ActivityKind.NONE
        return ResolvedIslandSlots(primary = primary, secondary = secondary)
    }

    fun formatForLockscreen(
        title: String,
        subtitle: String,
        appLabel: String,
        isDeviceLocked: Boolean,
        privacy: LockscreenPrivacy,
        showOnLockscreen: Boolean,
    ): LockscreenRenderDecision {
        if (isDeviceLocked && (!showOnLockscreen || privacy == LockscreenPrivacy.DISABLED)) {
            return LockscreenRenderDecision(
                visible = false,
                title = "",
                subtitle = "",
                hideActions = true,
            )
        }
        if (isDeviceLocked && privacy == LockscreenPrivacy.ICONS_ONLY) {
            return LockscreenRenderDecision(
                visible = true,
                title = appLabel.ifBlank { "Notificação" },
                subtitle = "Conteúdo oculto na tela de bloqueio",
                hideActions = true,
            )
        }
        return LockscreenRenderDecision(
            visible = true,
            title = title,
            subtitle = subtitle,
            hideActions = false,
        )
    }

    fun formatMediaDuration(ms: Long): String {
        if (ms <= 0L) return "0:00"
        val totalSeconds = ms / 1000L
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return "$minutes:${seconds.toString().padStart(2, '0')}"
    }
}
