package com.viniciusnpaula.ultron_smart_island.model

import kotlin.math.abs

enum class GestureDirection {
    TAP,
    LONG_PRESS,
    SWIPE_LEFT,
    SWIPE_RIGHT,
    SWIPE_UP,
    SWIPE_DOWN,
}

enum class GestureOutcome {
    NONE,
    TOGGLE_EXPAND,
    EXPAND_CARD,
    COLLAPSE,
    OPEN_NOTIFICATION_OR_CORE,
    PLAY_PAUSE,
    NEXT_TRACK,
    PREV_TRACK,
    DISMISS_NOTIFICATION,
    HIDE_TEMP,
    STOP_ULTRON,
    ACTIVATE_AI,
    OPEN_LAUNCHER,
    OPEN_HISTORY,
    OPEN_QUICK_REPLY,
    OPEN_NOTIFICATION_SHADE,
    LOCK_SCREEN,
    TAKE_SCREENSHOT,
    OPEN_QUICK_PANEL,
    TOGGLE_SLIDE_LOCK,
    START_QUICK_TIMER,
}

object GestureActionEngine {

    const val LONG_PRESS_CANCEL_DP = 10f
    const val LONG_PRESS_DURATION_MS = 430L
    const val SWIPE_THRESHOLD_X_DP = 36f
    const val SWIPE_THRESHOLD_Y_DP = 28f
    const val DRAG_PREVIEW_THRESHOLD_DP = 16f

    /** Lista das 12 ações configuráveis para cada entrada de gesto. */
    val allConfigurableActions: List<Pair<String, String>> = listOf(
        "NEXT_OR_DISMISS" to "Próxima faixa ou dispensar",
        "PREV_TRACK" to "Faixa anterior",
        "HIDE_TEMP" to "Ocultar temporariamente",
        "COLLAPSE_OR_STOP" to "Recolher ou parar voz",
        "EXPAND_CARD" to "Expandir cartão",
        "OPEN_LAUNCHER" to "Abrir atalhos de apps",
        "OPEN_HISTORY" to "Abrir histórico e ajustes",
        "ACTIVATE_AI" to "Ativar voz (ouvir ou interromper)",
        "DIRECT_OPEN_APP" to "Abrir aplicativo",
        "PLAY_PAUSE" to "Reproduzir ou pausar mídia",
        "TAKE_SCREENSHOT" to "Capturar tela",
        "NONE" to "Nenhuma",
    )

    val crestConfigurableActions: List<Pair<String, String>> = listOf(
        "OPEN_QUICK_PANEL" to "Abrir painel de controles",
        "TOGGLE_SLIDE_LOCK" to "Travar/destravar deslize",
        "START_QUICK_TIMER" to "Iniciar timer foco 25 min",
    )

    val allPickerActions: List<Pair<String, String>> =
        allConfigurableActions + crestConfigurableActions

    fun normalizeActionId(raw: String?): String {
        val clean = raw?.trim()?.uppercase().orEmpty()
        return when (clean) {
            "DISMISS_OR_NEXT" -> "NEXT_OR_DISMISS"
            "COLLAPSE_OR_STOP_TTS", "STOP_TTS" -> "COLLAPSE_OR_STOP"
            "EXPAND_OR_OPEN" -> "DIRECT_OPEN_APP"
            "OPEN_MEDIA" -> "PLAY_PAUSE"
            else -> clean.ifBlank { "NONE" }
        }
    }

    fun actionLabel(actionId: String?): String {
        val norm = normalizeActionId(actionId)
        return allPickerActions.firstOrNull { it.first == norm }?.second
            ?: when (norm) {
                "LOCK_SCREEN" -> "Travar Tela"
                "OPEN_NOTIFICATION_SHADE" -> "Painel de Notificações"
                "OPEN_QUICK_REPLY" -> "Resposta Rápida"
                else -> norm
            }
    }

    fun directionArrow(direction: GestureDirection): String = when (direction) {
        GestureDirection.SWIPE_LEFT -> "←"
        GestureDirection.SWIPE_RIGHT -> "→"
        GestureDirection.SWIPE_UP -> "↑"
        GestureDirection.SWIPE_DOWN -> "↓"
        GestureDirection.TAP -> "•"
        GestureDirection.LONG_PRESS -> "◉"
    }

    fun shouldCancelLongPress(dxDp: Float, dyDp: Float): Boolean =
        abs(dxDp) > LONG_PRESS_CANCEL_DP || abs(dyDp) > LONG_PRESS_CANCEL_DP

    fun previewDragDirection(dxDp: Float, dyDp: Float): GestureDirection? {
        if (abs(dxDp) < DRAG_PREVIEW_THRESHOLD_DP && abs(dyDp) < DRAG_PREVIEW_THRESHOLD_DP) {
            return null
        }
        return if (abs(dxDp) >= abs(dyDp)) {
            if (dxDp < 0f) GestureDirection.SWIPE_LEFT else GestureDirection.SWIPE_RIGHT
        } else {
            if (dyDp < 0f) GestureDirection.SWIPE_UP else GestureDirection.SWIPE_DOWN
        }
    }

    fun classifyDragDelta(
        dxDp: Float,
        dyDp: Float,
        longPressFired: Boolean,
    ): GestureDirection? {
        if (longPressFired) return null
        if (abs(dxDp) >= abs(dyDp) && abs(dxDp) > SWIPE_THRESHOLD_X_DP) {
            return if (dxDp < 0f) GestureDirection.SWIPE_LEFT else GestureDirection.SWIPE_RIGHT
        }
        if (abs(dyDp) > abs(dxDp) && abs(dyDp) > SWIPE_THRESHOLD_Y_DP) {
            return if (dyDp < 0f) GestureDirection.SWIPE_UP else GestureDirection.SWIPE_DOWN
        }
        return GestureDirection.TAP
    }

    fun actionIdForDirection(direction: GestureDirection, config: GesturesConfig): String {
        return when (direction) {
            GestureDirection.TAP -> config.singleTap
            GestureDirection.LONG_PRESS -> config.longPress
            GestureDirection.SWIPE_LEFT -> config.swipeLeft
            GestureDirection.SWIPE_RIGHT -> config.swipeRight
            GestureDirection.SWIPE_UP -> config.swipeUp
            GestureDirection.SWIPE_DOWN -> config.swipeDown
        }
    }

    fun resolveGesture(
        direction: GestureDirection,
        config: GesturesConfig,
        primaryKind: ActivityKind,
        isExpanded: Boolean,
        hasInlineReply: Boolean,
    ): GestureOutcome {
        val actionId = normalizeActionId(actionIdForDirection(direction, config))

        return when (actionId) {
            "NONE" -> GestureOutcome.NONE
            "TOGGLE_EXPAND" -> GestureOutcome.TOGGLE_EXPAND
            "EXPAND_CARD" -> GestureOutcome.EXPAND_CARD
            "OPEN_LAUNCHER" -> GestureOutcome.OPEN_LAUNCHER
            "OPEN_HISTORY" -> GestureOutcome.OPEN_HISTORY
            "ACTIVATE_AI" -> GestureOutcome.ACTIVATE_AI
            "TAKE_SCREENSHOT" -> GestureOutcome.TAKE_SCREENSHOT
            "OPEN_QUICK_PANEL" -> GestureOutcome.OPEN_QUICK_PANEL
            "TOGGLE_SLIDE_LOCK" -> GestureOutcome.TOGGLE_SLIDE_LOCK
            "START_QUICK_TIMER" -> GestureOutcome.START_QUICK_TIMER
            "OPEN_NOTIFICATION_SHADE" -> GestureOutcome.OPEN_NOTIFICATION_SHADE
            "LOCK_SCREEN" -> GestureOutcome.LOCK_SCREEN
            "HIDE_TEMP" -> GestureOutcome.HIDE_TEMP
            "PLAY_PAUSE" -> GestureOutcome.PLAY_PAUSE
            "NEXT_TRACK" -> GestureOutcome.NEXT_TRACK
            "PREV_TRACK" -> GestureOutcome.PREV_TRACK
            "OPEN_QUICK_REPLY" -> {
                if (primaryKind == ActivityKind.NOTIFICATION && hasInlineReply) {
                    GestureOutcome.OPEN_QUICK_REPLY
                } else {
                    GestureOutcome.EXPAND_CARD
                }
            }
            "DIRECT_OPEN_APP" -> {
                if (primaryKind == ActivityKind.NOTIFICATION) {
                    if (isExpanded) GestureOutcome.OPEN_NOTIFICATION_OR_CORE else GestureOutcome.EXPAND_CARD
                } else if (primaryKind == ActivityKind.ULTRON_ACTIVE ||
                    primaryKind == ActivityKind.ULTRON_CRITICAL
                ) {
                    GestureOutcome.EXPAND_CARD
                } else {
                    GestureOutcome.TOGGLE_EXPAND
                }
            }
            "NEXT_OR_DISMISS" -> when (primaryKind) {
                ActivityKind.NOTIFICATION -> GestureOutcome.DISMISS_NOTIFICATION
                ActivityKind.MEDIA -> GestureOutcome.NEXT_TRACK
                ActivityKind.TIMER -> GestureOutcome.EXPAND_CARD
                ActivityKind.ULTRON_ACTIVE, ActivityKind.ULTRON_CRITICAL -> GestureOutcome.STOP_ULTRON
                ActivityKind.NONE -> GestureOutcome.HIDE_TEMP
            }
            "COLLAPSE_OR_STOP" -> when {
                primaryKind == ActivityKind.ULTRON_ACTIVE ||
                    primaryKind == ActivityKind.ULTRON_CRITICAL -> GestureOutcome.STOP_ULTRON
                isExpanded -> GestureOutcome.COLLAPSE
                else -> GestureOutcome.HIDE_TEMP
            }
            else -> GestureOutcome.TOGGLE_EXPAND
        }
    }
}
