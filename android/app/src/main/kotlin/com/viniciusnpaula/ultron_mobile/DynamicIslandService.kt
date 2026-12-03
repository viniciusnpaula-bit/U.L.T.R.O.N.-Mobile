package com.viniciusnpaula.ultron_mobile

import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.Toast
import androidx.core.content.ContextCompat
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

enum class IslandMode(val id: String) {
    IDLE("idle"),
    LISTENING("listening"),
    PROCESSING("processing"),
    TOOL("tool"),
    CONFIRM("confirm"),
    SPEAKING("speaking"),
    DONE("done"),
    MEDIA("media"),
    NOTIFICATION("notification"),
    CHARGING("charging");

    companion object {
        fun fromId(raw: String?): IslandMode = when (raw?.trim()?.lowercase()) {
            "listening", "ouvindo" -> LISTENING
            "processing", "thinking", "processando" -> PROCESSING
            "tool", "executing_tool", "ferramenta", "acao", "ação" -> TOOL
            "confirm", "awaiting_confirmation", "confirmacao", "confirmação" -> CONFIRM
            "speaking", "falando" -> SPEAKING
            "done", "completed", "concluido", "concluído" -> DONE
            "media", "musica", "spotify" -> MEDIA
            "notification", "notificacao", "urgente" -> NOTIFICATION
            "charging", "carregando" -> CHARGING
            else -> IDLE
        }
    }
}

enum class IslandCardViewMode {
    DEFAULT,
    SUMMARY,
    CONFIRM,
}

enum class IslandHapticKind {
    WAKE,
    SUCCESS,
    SECURITY_OR_ERROR,
}

enum class IslandOrientation(val id: String) {
    AUTO("auto"),
    HORIZONTAL("horizontal"),
    VERTICAL("vertical");

    companion object {
        fun fromId(raw: String?): IslandOrientation = when (raw?.trim()?.lowercase()) {
            "horizontal", "deitada", "topo" -> HORIZONTAL
            "vertical", "em_pe", "empe", "lateral" -> VERTICAL
            else -> AUTO
        }
    }
}

data class IslandPlacement(
    val customPosition: Boolean = false,
    val posX: Float = 0.5f,
    val posY: Float = 0.04f,
    val orientation: IslandOrientation = IslandOrientation.AUTO,
    val scale: Float = 1.0f,
    val hideOnVideo: Boolean = true,
) {
    fun isEffectivelyVertical(): Boolean = when (orientation) {
        IslandOrientation.VERTICAL -> true
        IslandOrientation.HORIZONTAL -> false
        IslandOrientation.AUTO -> customPosition && (posX <= 0.16f || posX >= 0.84f)
    }

    fun zoneLabel(): String {
        if (!customPosition) return "Topo (Abaixo da barra)"
        val vertical = isEffectivelyVertical()
        return when {
            posX <= 0.16f && vertical -> "Esquerda (Em pé)"
            posX >= 0.84f && vertical -> "Direita (Em pé)"
            posY <= 0.12f && abs(posX - 0.5f) <= 0.14f && !vertical -> "Topo (Abaixo da barra)"
            vertical -> "Livre (Em pé)"
            else -> "Livre (Horizontal)"
        }
    }

    fun toMap(enabled: Boolean): Map<String, Any> = mapOf(
        "enabled" to enabled,
        "customPosition" to customPosition,
        "posX" to posX.toDouble(),
        "posY" to posY.toDouble(),
        "orientation" to orientation.id,
        "scale" to scale.toDouble(),
        "hideOnVideo" to hideOnVideo,
        "zoneLabel" to zoneLabel(),
    )
}

/**
 * Ilha Dinâmica Expressiva nativa inspirada no EvanKoe/expressive-cutout:
 * - Suporta ancoragem padrão no recorte da câmera frontal (`DisplayCutout`),
 *   posicionamento livre em qualquer lugar da tela e modo vertical ("em pé")
 *   nas bordas esquerda/direita ou livre.
 * - Modo interativo "Configurar ilha dinâmica" com tela escurecida, guias de
 *   alinhamento, arrastar livre, presets rápidos e controle de tamanho.
 */
class DynamicIslandService : Service() {

    companion object {
        const val PREF_ISLAND_ENABLED = "dynamic_island_enabled"
        const val PREF_ISLAND_CUSTOM = "dynamic_island_custom_pos"
        const val PREF_ISLAND_POS_X = "dynamic_island_pos_x"
        const val PREF_ISLAND_POS_Y = "dynamic_island_pos_y"
        const val PREF_ISLAND_ORIENTATION = "dynamic_island_orientation"
        const val PREF_ISLAND_SCALE = "dynamic_island_scale"
        const val PREF_ISLAND_HIDE_ON_VIDEO = "dynamic_island_hide_on_video"

        private val videoAppPackagePrefixes = listOf(
            "com.google.android.youtube",
            "app.revanced.android.youtube",
            "com.vanced.android.youtube",
            "com.netflix.mediaclient",
            "com.amazon.avod",
            "com.disney.disneyplus",
            "com.hbo.",
            "com.wbd.stream",
            "com.max.",
            "tv.twitch.",
            "com.zhiliaoapp.musically",
            "com.ss.android.ugc.trill",
            "com.kwai.",
            "com.instagram.android",
            "com.facebook.katana",
            "org.videolan.vlc",
            "com.mxtech.videoplayer",
            "com.sec.android.app.videoplayer",
            "com.samsung.android.video",
            "com.miui.videoplayer",
            "tv.pluto.android",
            "com.globo.globotv",
            "com.crunchyroll.",
            "com.plexapp.android",
            "com.stremio.",
            "org.jellyfin.",
            "org.xbmc.kodi",
            "com.dailymotion.",
            "com.vimeo.",
        )

        const val ACTION_STOP = "com.viniciusnpaula.ultron_mobile.STOP_DYNAMIC_ISLAND"
        const val ACTION_CONFIGURE = "com.viniciusnpaula.ultron_mobile.CONFIGURE_DYNAMIC_ISLAND"

        private val mainHandler = Handler(Looper.getMainLooper())

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var isConfiguring: Boolean = false
            private set

        @Volatile
        var currentMode: IslandMode = IslandMode.IDLE
            private set

        @Volatile
        var cardViewMode: IslandCardViewMode = IslandCardViewMode.DEFAULT
            private set

        @Volatile
        var accentColorArgb: Int = Color.rgb(241, 13, 40)
            private set

        @Volatile
        var headline: String = "U.L.T.R.O.N."
            private set

        @Volatile
        var subtitle: String = "Pronto"
            private set

        @Volatile
        var toolKind: String = "cog"
            private set

        @Volatile
        var liveAudioRms: Float = 0f
            private set

        @Volatile
        var listeningStartedAtMs: Long = 0L
            private set

        @Volatile
        var liveTranscript: String = ""
            private set

        @Volatile
        var hasActionableReply: Boolean = false
            private set

        @Volatile
        var lastResponseText: String = "Nenhuma resposta recente nesta sessão."
            private set

        @Volatile
        var aiProviderLabel: String = "Failover Pronto"
            private set

        @Volatile
        var pcStatusLabel: String = "PC desconectado"
            private set

        @Volatile
        var pendingConfirmId: String = ""
            private set

        @Volatile
        var pendingConfirmCritical: Boolean = false
            private set

        @Volatile
        var pendingConfirmRequiresBiometric: Boolean = false
            private set

        @Volatile
        var mediaTitle: String = ""
            private set

        @Volatile
        var mediaArtist: String = ""
            private set

        @Volatile
        var mediaPlaying: Boolean = false
            private set

        @Volatile
        var compactMediaShowAssistantStatus: Boolean = false
            private set

        @Volatile
        var mediaProgressFraction: Float = 0.35f
            private set

        private fun activePersonaDisplayName(): String = when (accentColorArgb) {
            0xFF3E8FBF.toInt() -> "J.A.R.V.I.S."
            0xFFF5A623.toInt() -> "V.I.S.Ã.O."
            else -> "U.L.T.R.O.N."
        }

        @Volatile
        var isSessionLocked: Boolean = true
            private set

        @Volatile
        var isAppInForeground: Boolean = false
            private set

        @Volatile
        private var notifVideoHintPlaying: Boolean = false

        @Volatile
        private var notifVideoHintPkg: String = ""

        @Volatile
        private var instance: DynamicIslandService? = null

        private val autoResetRunnable = Runnable {
            val svc = instance ?: return@Runnable
            if (currentMode == IslandMode.NOTIFICATION ||
                currentMode == IslandMode.CHARGING ||
                currentMode == IslandMode.DONE
            ) {
                settleToIdleOrMedia(svc)
            }
        }

        private val autoCollapseExpandedRunnable = Runnable {
            val svc = instance ?: return@Runnable
            if (currentMode != IslandMode.CONFIRM) {
                cardViewMode = IslandCardViewMode.DEFAULT
                svc.morphToTarget(expanded = false)
            }
        }

        private val toolAutoCollapseRunnable = Runnable {
            val svc = instance ?: return@Runnable
            if (currentMode == IslandMode.TOOL && svc.isExpanded) {
                cardViewMode = IslandCardViewMode.DEFAULT
                svc.morphToTarget(expanded = false)
            }
        }

        private val longProcessingExpandRunnable = Runnable {
            val svc = instance ?: return@Runnable
            if (currentMode == IslandMode.PROCESSING && !svc.isExpanded && !isAppInForeground) {
                cardViewMode = IslandCardViewMode.DEFAULT
                svc.morphToTarget(expanded = true, autoCollapseMs = 0L)
            }
        }

        private fun settleToIdleOrMedia(svc: DynamicIslandService? = instance) {
            cardViewMode = IslandCardViewMode.DEFAULT
            liveTranscript = ""
            liveAudioRms = 0f
            hasActionableReply = false
            if (mediaPlaying && mediaTitle.isNotBlank()) {
                currentMode = IslandMode.MEDIA
                headline = mediaTitle
                subtitle = mediaArtist.ifBlank { "Tocando agora" }
            } else {
                currentMode = IslandMode.IDLE
                headline = "U.L.T.R.O.N."
                subtitle = "Pronto"
            }
            svc?.morphToTarget(expanded = false)
        }

        fun canDraw(context: Context): Boolean =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)

        fun isEnabledPref(context: Context): Boolean =
            context.getSharedPreferences(UltronAudioService.PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(PREF_ISLAND_ENABLED, false)

        fun isMusicOnlyPackage(pkg: String?): Boolean {
            val p = pkg?.trim()?.lowercase().orEmpty()
            if (p.isEmpty()) return false
            return p == "com.google.android.apps.youtube.music" ||
                p.contains("spotify") ||
                p.contains("deezer") ||
                p.contains("tidal") ||
                p.contains("apple.android.music") ||
                p.contains("amazon.mp3") ||
                p.contains("soundcloud") ||
                p.contains("maxmpz.audioplayer") ||
                p.contains("algoriddim") ||
                p.contains("edjing") ||
                p.contains("mixvibes") ||
                p.contains("rekordbox") ||
                p.contains("traktor")
        }

        fun isVideoPackage(pkg: String?): Boolean {
            val p = pkg?.trim()?.lowercase().orEmpty()
            if (p.isEmpty() || isMusicOnlyPackage(p)) return false
            return videoAppPackagePrefixes.any { p.startsWith(it) || p.contains(it) }
        }

        fun notifyMediaPlaybackHint(pkg: String?, isPlaying: Boolean) {
            if (!isVideoPackage(pkg)) return
            notifVideoHintPkg = pkg?.trim().orEmpty()
            notifVideoHintPlaying = isPlaying
            mainHandler.post {
                instance?.scheduleVideoEvaluation(debounceShow = !isPlaying)
            }
        }

        fun loadPlacement(context: Context): IslandPlacement {
            val prefs = context.getSharedPreferences(UltronAudioService.PREFS_NAME, Context.MODE_PRIVATE)
            return IslandPlacement(
                customPosition = prefs.getBoolean(PREF_ISLAND_CUSTOM, false),
                posX = prefs.getFloat(PREF_ISLAND_POS_X, 0.5f).coerceIn(0.02f, 0.98f),
                posY = prefs.getFloat(PREF_ISLAND_POS_Y, 0.04f).coerceIn(0.01f, 0.96f),
                orientation = IslandOrientation.fromId(prefs.getString(PREF_ISLAND_ORIENTATION, "auto")),
                scale = prefs.getFloat(PREF_ISLAND_SCALE, 1.0f).coerceIn(0.85f, 1.25f),
                hideOnVideo = prefs.getBoolean(PREF_ISLAND_HIDE_ON_VIDEO, true),
            )
        }

        fun savePlacement(context: Context, placement: IslandPlacement) {
            context.getSharedPreferences(UltronAudioService.PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(PREF_ISLAND_CUSTOM, placement.customPosition)
                .putFloat(PREF_ISLAND_POS_X, placement.posX.coerceIn(0.02f, 0.98f))
                .putFloat(PREF_ISLAND_POS_Y, placement.posY.coerceIn(0.01f, 0.96f))
                .putString(PREF_ISLAND_ORIENTATION, placement.orientation.id)
                .putFloat(PREF_ISLAND_SCALE, placement.scale.coerceIn(0.85f, 1.25f))
                .putBoolean(PREF_ISLAND_HIDE_ON_VIDEO, placement.hideOnVideo)
                .apply()
        }

        fun setHideOnVideo(context: Context, enabled: Boolean): IslandPlacement {
            val updated = loadPlacement(context).copy(hideOnVideo = enabled)
            savePlacement(context, updated)
            mainHandler.post {
                val svc = instance ?: return@post
                svc.placement = updated
                svc.updateOverlayVisibility(animate = true)
            }
            return updated
        }

        fun resetPlacement(context: Context): IslandPlacement {
            val currentHide = loadPlacement(context).hideOnVideo
            val def = IslandPlacement(hideOnVideo = currentHide)
            savePlacement(context, def)
            mainHandler.post {
                instance?.applyPlacement(def, animate = true)
            }
            return def
        }

        fun start(context: Context): Boolean {
            if (!canDraw(context)) return false
            return try {
                context.getSharedPreferences(UltronAudioService.PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(PREF_ISLAND_ENABLED, true)
                    .apply()
                context.startService(Intent(context, DynamicIslandService::class.java))
                true
            } catch (_: Exception) {
                false
            }
        }

        fun openConfigurator(context: Context): Boolean {
            if (!canDraw(context)) return false
            return try {
                context.getSharedPreferences(UltronAudioService.PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(PREF_ISLAND_ENABLED, true)
                    .apply()
                val intent = Intent(context, DynamicIslandService::class.java).apply {
                    action = ACTION_CONFIGURE
                }
                context.startService(intent)
                true
            } catch (_: Exception) {
                false
            }
        }

        fun stop(context: Context) {
            try {
                context.getSharedPreferences(UltronAudioService.PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(PREF_ISLAND_ENABLED, false)
                    .apply()
                context.stopService(Intent(context, DynamicIslandService::class.java))
            } catch (_: Exception) {
            }
        }

        fun setAccentColor(argb: Int) {
            accentColorArgb = argb
            mainHandler.post {
                instance?.islandView?.invalidate()
                instance?.configOverlayView?.invalidate()
            }
        }

        fun setAppInForeground(inForeground: Boolean) {
            isAppInForeground = inForeground
            mainHandler.post {
                val svc = instance ?: return@post
                if (isConfiguring) return@post
                if (inForeground) {
                    svc.morphToTarget(expanded = false)
                }
                svc.updateOverlayVisibility(animate = true)
            }
        }

        fun updateAuthState(locked: Boolean) {
            isSessionLocked = locked
            mainHandler.post { instance?.islandView?.invalidate() }
        }

        fun performHaptic(context: Context, kind: IslandHapticKind) {
            try {
                val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                    vm?.defaultVibrator
                } else {
                    @Suppress("DEPRECATION")
                    context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                } ?: return
                if (!vibrator.hasVibrator()) return
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val effect = when (kind) {
                        IslandHapticKind.WAKE -> VibrationEffect.createOneShot(22L, 155)
                        IslandHapticKind.SUCCESS -> VibrationEffect.createOneShot(32L, 95)
                        IslandHapticKind.SECURITY_OR_ERROR -> VibrationEffect.createWaveform(
                            longArrayOf(0L, 26L, 55L, 34L),
                            intArrayOf(0, 220, 0, 240),
                            -1,
                        )
                    }
                    vibrator.vibrate(effect)
                } else {
                    @Suppress("DEPRECATION")
                    when (kind) {
                        IslandHapticKind.WAKE -> vibrator.vibrate(22L)
                        IslandHapticKind.SUCCESS -> vibrator.vibrate(32L)
                        IslandHapticKind.SECURITY_OR_ERROR -> vibrator.vibrate(longArrayOf(0L, 26L, 55L, 34L), -1)
                    }
                }
            } catch (_: Exception) {
            }
        }

        @JvmOverloads
        fun updateState(
            modeId: String,
            title: String = "",
            detail: String = "",
            tool: String = "",
            actionable: Boolean = false,
        ) {
            val mode = IslandMode.fromId(modeId)
            mainHandler.post {
                mainHandler.removeCallbacks(autoResetRunnable)
                mainHandler.removeCallbacks(toolAutoCollapseRunnable)
                mainHandler.removeCallbacks(longProcessingExpandRunnable)
                if (mode == IslandMode.IDLE && mediaPlaying && mediaTitle.isNotBlank()) {
                    settleToIdleOrMedia()
                    return@post
                }
                if (mode == IslandMode.DONE) {
                    showTaskCompleted(title.ifBlank { "Concluído" }, detail)
                    return@post
                }
                cardViewMode = IslandCardViewMode.DEFAULT
                currentMode = mode
                if (tool.isNotBlank()) {
                    toolKind = tool.trim().lowercase()
                }
                hasActionableReply = actionable
                if (mode == IslandMode.LISTENING) {
                    if (listeningStartedAtMs == 0L) {
                        listeningStartedAtMs = System.currentTimeMillis()
                    }
                } else {
                    listeningStartedAtMs = 0L
                    if (mode != IslandMode.PROCESSING) {
                        liveTranscript = ""
                    }
                }
                val profileTitle = when (UltronAudioService.currentWakeProfile) {
                    WakeWordProfile.JARVIS -> "J.A.R.V.I.S."
                    WakeWordProfile.VISAO -> "V.I.S.Ã.O."
                    WakeWordProfile.ULTRON -> "U.L.T.R.O.N."
                }
                val speakingCaption = when (UltronAudioService.currentWakeProfile) {
                    WakeWordProfile.JARVIS -> "J.A.R.V.I.S. está falando."
                    WakeWordProfile.VISAO -> "V.I.S.Ã.O. está respondendo."
                    WakeWordProfile.ULTRON -> "U.L.T.R.O.N. está respondendo."
                }
                headline = title.ifBlank {
                    when (mode) {
                        IslandMode.LISTENING -> "Ouvindo..."
                        IslandMode.PROCESSING -> "Processando..."
                        IslandMode.TOOL -> "Executando ferramenta..."
                        IslandMode.CONFIRM -> "Aprovação necessária"
                        IslandMode.SPEAKING -> speakingCaption
                        IslandMode.DONE -> "Concluído"
                        IslandMode.MEDIA -> mediaTitle.ifBlank { "Mídia" }
                        IslandMode.NOTIFICATION -> "Alerta"
                        IslandMode.CHARGING -> "Carregando"
                        IslandMode.IDLE -> profileTitle
                    }
                }
                subtitle = detail.ifBlank {
                    when (mode) {
                        IslandMode.LISTENING -> "Toque ou arraste para parar"
                        IslandMode.PROCESSING -> "Analisando pedido"
                        IslandMode.TOOL -> "Encadeando ação"
                        IslandMode.CONFIRM -> "Toque para aprovar ou negar"
                        IslandMode.SPEAKING -> "Toque para silenciar"
                        IslandMode.DONE -> "Finalizado"
                        IslandMode.MEDIA -> mediaArtist.ifBlank { "Reprodução ativa" }
                        IslandMode.NOTIFICATION -> "Toque para abrir"
                        IslandMode.CHARGING -> "Energia conectada"
                        IslandMode.IDLE -> "Pronto"
                    }
                }
                when (mode) {
                    IslandMode.TOOL -> {
                        instance?.morphToTarget(expanded = true, autoCollapseMs = 0L)
                        mainHandler.postDelayed(toolAutoCollapseRunnable, 2100L)
                    }
                    IslandMode.CONFIRM -> {
                        cardViewMode = IslandCardViewMode.CONFIRM
                        instance?.let { performHaptic(it, IslandHapticKind.SECURITY_OR_ERROR) }
                        instance?.morphToTarget(expanded = true, autoCollapseMs = 0L)
                    }
                    IslandMode.SPEAKING -> {
                        instance?.morphToTarget(expanded = actionable, autoCollapseMs = if (actionable) 7500L else 0L)
                    }
                    IslandMode.PROCESSING -> {
                        instance?.morphToTarget(expanded = false)
                        mainHandler.postDelayed(longProcessingExpandRunnable, 8000L)
                    }
                    else -> {
                        instance?.morphToTarget(expanded = false)
                    }
                }
                SmartIslandCoreBridge.pushState(
                    mode = mode.name.lowercase(),
                    title = headline,
                    subtitle = subtitle,
                    accentColor = accentColorArgb,
                    persona = UltronAudioService.currentWakeProfile.displayName,
                )
            }
        }

        fun updateAudioRms(rms: Float) {
            liveAudioRms = rms.coerceIn(0f, 1f)
            mainHandler.post {
                val view = instance?.islandView ?: return@post
                if (view.visibility == View.VISIBLE &&
                    (currentMode == IslandMode.LISTENING || currentMode == IslandMode.SPEAKING)
                ) {
                    view.invalidate()
                }
            }
        }

        fun updateLiveTranscript(text: String) {
            val clean = text.trim()
            if (clean.isEmpty()) return
            liveTranscript = clean
            mainHandler.post {
                val svc = instance ?: return@post
                if (currentMode != IslandMode.LISTENING) return@post
                headline = clean
                subtitle = "Transcrição ao vivo"
                val elapsed = if (listeningStartedAtMs > 0L) System.currentTimeMillis() - listeningStartedAtMs else 0L
                if (elapsed >= 2000L && !svc.isExpanded) {
                    cardViewMode = IslandCardViewMode.DEFAULT
                    svc.morphToTarget(expanded = true, autoCollapseMs = 5500L)
                } else {
                    svc.islandView?.invalidate()
                }
            }
        }

        fun updateStatusMeta(
            lastReply: String? = null,
            aiProvider: String? = null,
            pcStatus: String? = null,
        ) {
            if (!lastReply.isNullOrBlank()) {
                lastResponseText = lastReply.trim().take(260)
            }
            if (!aiProvider.isNullOrBlank()) {
                aiProviderLabel = aiProvider.trim().take(34)
            }
            if (!pcStatus.isNullOrBlank()) {
                pcStatusLabel = pcStatus.trim().take(36)
            }
            mainHandler.post {
                instance?.islandView?.invalidate()
            }
        }

        fun showToolExecution(kind: String, title: String, detail: String = "") {
            updateState(
                modeId = "tool",
                title = title.ifBlank { "Executando ação..." },
                detail = detail.ifBlank { "Ferramenta ativa" },
                tool = kind,
            )
        }

        fun showTaskCompleted(title: String = "Concluído", detail: String = "") {
            mainHandler.post {
                mainHandler.removeCallbacks(autoResetRunnable)
                mainHandler.removeCallbacks(toolAutoCollapseRunnable)
                mainHandler.removeCallbacks(longProcessingExpandRunnable)
                cardViewMode = IslandCardViewMode.DEFAULT
                currentMode = IslandMode.DONE
                headline = title.ifBlank { "Concluído" }
                subtitle = detail.ifBlank { "Ação finalizada" }
                instance?.let { performHaptic(it, IslandHapticKind.SUCCESS) }
                instance?.morphToTarget(expanded = false)
                mainHandler.postDelayed(autoResetRunnable, 1500L)
            }
        }

        fun showSecurityBlocked(title: String = "Bloqueado", detail: String = "Restrição de segurança") {
            mainHandler.post {
                mainHandler.removeCallbacks(autoResetRunnable)
                mainHandler.removeCallbacks(toolAutoCollapseRunnable)
                mainHandler.removeCallbacks(longProcessingExpandRunnable)
                cardViewMode = IslandCardViewMode.DEFAULT
                currentMode = IslandMode.NOTIFICATION
                headline = title.ifBlank { "Bloqueado" }
                subtitle = detail
                instance?.let { performHaptic(it, IslandHapticKind.SECURITY_OR_ERROR) }
                instance?.morphToTarget(expanded = false)
                mainHandler.postDelayed(autoResetRunnable, 2200L)
            }
        }

        fun requestConfirmation(
            confirmId: String,
            title: String,
            detail: String,
            critical: Boolean = false,
            requiresBiometric: Boolean = false,
        ) {
            mainHandler.post {
                mainHandler.removeCallbacks(autoResetRunnable)
                mainHandler.removeCallbacks(toolAutoCollapseRunnable)
                mainHandler.removeCallbacks(longProcessingExpandRunnable)
                pendingConfirmId = confirmId
                pendingConfirmCritical = critical
                pendingConfirmRequiresBiometric = requiresBiometric
                cardViewMode = IslandCardViewMode.CONFIRM
                currentMode = IslandMode.CONFIRM
                headline = title.ifBlank { "Confirmar ação" }
                subtitle = detail.ifBlank { "Aguardando sua permissão" }
                instance?.let { performHaptic(it, IslandHapticKind.SECURITY_OR_ERROR) }
                instance?.morphToTarget(expanded = true, autoCollapseMs = 0L)
            }
        }

        fun dismissConfirmation(confirmId: String? = null) {
            mainHandler.post {
                if (!confirmId.isNullOrEmpty() && pendingConfirmId != confirmId) return@post
                pendingConfirmId = ""
                pendingConfirmCritical = false
                pendingConfirmRequiresBiometric = false
                if (currentMode == IslandMode.CONFIRM) {
                    settleToIdleOrMedia()
                }
            }
        }

        fun resolvePendingConfirmation(confirmId: String, approved: Boolean) {
            mainHandler.post {
                if (pendingConfirmId == confirmId) {
                    pendingConfirmId = ""
                    pendingConfirmCritical = false
                    pendingConfirmRequiresBiometric = false
                }
                MainActivity.notifyIslandConfirmationResult(confirmId, approved)
                if (approved) {
                    showTaskCompleted("Aprovado", "Executando ação autorizada")
                } else {
                    showSecurityBlocked("Negado", "Ação cancelada pelo operador")
                }
            }
        }

        fun updateMediaState(title: String, artist: String, isPlaying: Boolean) {
            mediaTitle = title.trim()
            mediaArtist = artist.trim()
            mediaPlaying = isPlaying && mediaTitle.isNotBlank()
            mainHandler.post {
                if (currentMode == IslandMode.IDLE || currentMode == IslandMode.MEDIA) {
                    if (mediaPlaying) {
                        currentMode = IslandMode.MEDIA
                        headline = mediaTitle
                        subtitle = mediaArtist.ifBlank { "Tocando agora" }
                    } else {
                        currentMode = IslandMode.IDLE
                        headline = "U.L.T.R.O.N."
                        subtitle = "Pronto"
                    }
                    instance?.morphToTarget(expanded = false)
                }
            }
        }

        fun showNotificationAlert(sender: String, preview: String, appLabel: String = "") {
            if (!isRunning) return
            mainHandler.post {
                mainHandler.removeCallbacks(autoResetRunnable)
                currentMode = IslandMode.NOTIFICATION
                headline = if (appLabel.isNotBlank()) "$sender ($appLabel)" else sender
                subtitle = preview.trim().take(80)
                instance?.morphToTarget(expanded = false)
                mainHandler.postDelayed(autoResetRunnable, 6500L)
            }
        }

        fun showChargingPulse(batteryPercent: Int) {
            if (!isRunning) return
            mainHandler.post {
                mainHandler.removeCallbacks(autoResetRunnable)
                currentMode = IslandMode.CHARGING
                headline = "Carregando · $batteryPercent%"
                subtitle = "Energia conectada"
                instance?.morphToTarget(expanded = false)
                mainHandler.postDelayed(autoResetRunnable, 4200L)
            }
        }
    }

    private var windowManager: WindowManager? = null
    private var islandView: ExpressiveCutoutView? = null
    private var configOverlayView: IslandCalibrationOverlayView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var waveAnimator: ValueAnimator? = null
    private var morphAnimator: ValueAnimator? = null
    private var powerReceiver: BroadcastReceiver? = null

    private var placement: IslandPlacement = IslandPlacement()
    private var isExpanded = false
    private var currentWidthPx = 0
    private var currentHeightPx = 0
    private var currentCornerPx = 0f
    private var statusBarBandPx = 0
    private var safeTopPx = 0
    private var safeBottomPx = 0

    private var audioPlaybackCallback: AudioManager.AudioPlaybackCallback? = null
    private var activeSessionsListener: MediaSessionManager.OnActiveSessionsChangedListener? = null
    private val trackedMediaControllers = mutableListOf<MediaController>()
    private var lastInsetsStatusBarHidden = false
    private var isHiddenByVideoOrFullscreen = false
    private val pendingVideoShowRunnable = Runnable { updateOverlayVisibility(animate = true) }
    private val videoSafetyRecheckRunnable = object : Runnable {
        override fun run() {
            if (!isRunning) return
            updateOverlayVisibility(animate = true)
            if (isHiddenByVideoOrFullscreen && !isAppInForeground) {
                mainHandler.postDelayed(this, 1500L)
            }
        }
    }
    private val mediaControllerCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            val playing = state?.state == PlaybackState.STATE_PLAYING ||
                state?.state == PlaybackState.STATE_BUFFERING
            mainHandler.post { scheduleVideoEvaluation(debounceShow = !playing) }
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        if (!canDraw(this)) {
            stopSelf()
            return
        }
        placement = loadPlacement(this)
        registerPowerReceiver()
        setupVideoMonitors()
        setupOverlay()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        mainHandler.post {
            refreshSafeVerticalBounds()
            if (newConfig.orientation == Configuration.ORIENTATION_PORTRAIT) {
                applyPlacement(placement, animate = false)
            }
            updateOverlayVisibility(animate = true)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!canDraw(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (islandView == null) {
            placement = loadPlacement(this)
            setupOverlay()
        }
        if (intent?.action == ACTION_CONFIGURE) {
            mainHandler.post { enterConfigMode() }
        }
        return START_STICKY
    }

    private fun registerPowerReceiver() {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == Intent.ACTION_POWER_CONNECTED) {
                    val bm = getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
                    val pct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 0
                    showChargingPulse(pct.coerceIn(0, 100))
                }
            }
        }
        powerReceiver = receiver
        try {
            ContextCompat.registerReceiver(
                this,
                receiver,
                IntentFilter(Intent.ACTION_POWER_CONNECTED),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        } catch (_: Exception) {
        }
    }

    private fun resolveScreenSize(): Pair<Int, Int> {
        val wm = windowManager
        if (wm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val b = wm.currentWindowMetrics.bounds
                if (b.width() > 0 && b.height() > 0) {
                    return b.width() to b.height()
                }
            } catch (_: Exception) {
            }
        }
        val dm = resources.displayMetrics
        return dm.widthPixels to dm.heightPixels
    }

    /**
     * Calcula a faixa superior protegida (barra de status + câmera frontal + hora + bateria)
     * e a margem inferior (barra de navegação/gestos), garantindo que a Ilha Dinâmica
     * NUNCA entre em conflito ou sobreponha elementos do sistema.
     */
    private fun refreshSafeVerticalBounds(wm: WindowManager? = windowManager) {
        var topSystemPx = 0
        var bottomSystemPx = 0

        val statusResId = resources.getIdentifier("status_bar_height", "dimen", "android")
        if (statusResId > 0) {
            topSystemPx = maxOf(topSystemPx, resources.getDimensionPixelSize(statusResId))
        }
        val navResId = resources.getIdentifier("navigation_bar_height", "dimen", "android")
        if (navResId > 0) {
            bottomSystemPx = maxOf(bottomSystemPx, resources.getDimensionPixelSize(navResId))
        }

        if (wm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val insets = wm.currentWindowMetrics.windowInsets
                val statusTop = insets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top
                val cutoutTop = insets.getInsetsIgnoringVisibility(WindowInsets.Type.displayCutout()).top
                val cutoutBottom = insets.displayCutout?.boundingRects
                    ?.filter { it.top <= statusTop + dpToPx(24f) }
                    ?.maxOfOrNull { it.bottom }
                    ?: 0
                val navBottom = insets.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars()).bottom
                topSystemPx = maxOf(topSystemPx, statusTop, cutoutTop, cutoutBottom)
                bottomSystemPx = maxOf(bottomSystemPx, navBottom)
            } catch (_: Exception) {
            }
        }

        statusBarBandPx = topSystemPx.coerceAtLeast(dpToPx(34f))
        safeTopPx = statusBarBandPx + dpToPx(8f)
        safeBottomPx = bottomSystemPx.coerceAtLeast(dpToPx(16f)) + dpToPx(8f)
    }

    private fun overlayWindowType(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    } else {
        @Suppress("DEPRECATION")
        WindowManager.LayoutParams.TYPE_PHONE
    }

    private fun computeOriginForSize(w: Int, h: Int, targetPlacement: IslandPlacement = placement): Pair<Int, Int> {
        refreshSafeVerticalBounds()
        val (screenW, screenH) = resolveScreenSize()
        val marginX = dpToPx(8f)
        val minTop = safeTopPx
        val maxLeft = (screenW - w - marginX).coerceAtLeast(marginX)
        val maxTop = (screenH - h - safeBottomPx).coerceAtLeast(minTop)

        if (!targetPlacement.customPosition) {
            val cx = ((screenW - w) / 2f).roundToInt().coerceIn(marginX, maxLeft)
            return cx to minTop
        }
        val desiredCx = (targetPlacement.posX * screenW).roundToInt()
        val desiredCy = (targetPlacement.posY * screenH).roundToInt()
        val left = (desiredCx - w / 2).coerceIn(marginX, maxLeft)
        val top = (desiredCy - h / 2).coerceIn(minTop, maxTop)
        return left to top
    }

    private fun baseWindowFlags(): Int =
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN

    private fun setupVideoMonitors() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (am != null && audioPlaybackCallback == null) {
                val cb = object : AudioManager.AudioPlaybackCallback() {
                    override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
                        val hasMovieOrGame = configs?.any { cfg ->
                            val attr = cfg.audioAttributes
                            attr.contentType == AudioAttributes.CONTENT_TYPE_MOVIE ||
                                attr.usage == AudioAttributes.USAGE_GAME
                        } == true
                        mainHandler.post {
                            scheduleVideoEvaluation(debounceShow = !hasMovieOrGame)
                        }
                    }
                }
                audioPlaybackCallback = cb
                try {
                    am.registerAudioPlaybackCallback(cb, mainHandler)
                } catch (_: Exception) {
                    audioPlaybackCallback = null
                }
            }
        }

        val msm = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
        if (msm != null && activeSessionsListener == null) {
            val comp = ComponentName(this, UltronNotificationService::class.java)
            val listener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
                mainHandler.post {
                    rebindMediaControllers(controllers)
                    scheduleVideoEvaluation(debounceShow = true)
                }
            }
            try {
                val current = msm.getActiveSessions(comp)
                rebindMediaControllers(current)
                msm.addOnActiveSessionsChangedListener(listener, comp, mainHandler)
                activeSessionsListener = listener
            } catch (_: SecurityException) {
                // NotificationListenerService ainda não habilitado; seguimos com orientação, insets e AudioPlaybackCallback.
            } catch (_: Exception) {
            }
        }
    }

    private fun teardownVideoMonitors() {
        mainHandler.removeCallbacks(pendingVideoShowRunnable)
        mainHandler.removeCallbacks(videoSafetyRecheckRunnable)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioPlaybackCallback?.let { cb ->
                val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                try {
                    am?.unregisterAudioPlaybackCallback(cb)
                } catch (_: Exception) {
                }
            }
        }
        audioPlaybackCallback = null

        activeSessionsListener?.let { listener ->
            val msm = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
            try {
                msm?.removeOnActiveSessionsChangedListener(listener)
            } catch (_: Exception) {
            }
        }
        activeSessionsListener = null
        clearTrackedControllers()
    }

    private fun clearTrackedControllers() {
        for (ctrl in trackedMediaControllers) {
            try {
                ctrl.unregisterCallback(mediaControllerCallback)
            } catch (_: Exception) {
            }
        }
        trackedMediaControllers.clear()
    }

    private fun rebindMediaControllers(controllers: List<MediaController>?) {
        clearTrackedControllers()
        if (controllers == null) return
        for (ctrl in controllers) {
            if (isVideoPackage(ctrl.packageName)) {
                try {
                    ctrl.registerCallback(mediaControllerCallback, mainHandler)
                    trackedMediaControllers.add(ctrl)
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun isStatusBarHiddenFullscreen(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val viewInsets = islandView?.rootWindowInsets
            if (viewInsets != null && !viewInsets.isVisible(WindowInsets.Type.statusBars())) {
                return true
            }
            val wmInsets = try {
                windowManager?.currentWindowMetrics?.windowInsets
            } catch (_: Exception) {
                null
            }
            if (wmInsets != null && !wmInsets.isVisible(WindowInsets.Type.statusBars())) {
                return true
            }
        }
        return lastInsetsStatusBarHidden
    }

    private fun hasActivePlayingVideoSession(): Boolean {
        val msm = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
        val comp = ComponentName(this, UltronNotificationService::class.java)
        val liveSessions = try {
            msm?.getActiveSessions(comp)
        } catch (_: SecurityException) {
            null
        } catch (_: Exception) {
            null
        }

        if (liveSessions != null) {
            val playingVideo = liveSessions.any { ctrl ->
                val st = ctrl.playbackState?.state
                isVideoPackage(ctrl.packageName) &&
                    (st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING)
            }
            if (playingVideo) return true
            // Se conseguimos consultar MediaSessionManager e nenhuma sessão de vídeo está ativa,
            // garantimos que uma dica antiga de notificação não mantenha a ilha presa oculta.
            if (notifVideoHintPlaying && liveSessions.none { it.packageName.equals(notifVideoHintPkg, ignoreCase = true) }) {
                notifVideoHintPlaying = false
            }
            return false
        }

        val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        return notifVideoHintPlaying && (am?.isMusicActive == true)
    }

    private fun hasActiveVideoAudioStream(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        val configs = try {
            am.activePlaybackConfigurations
        } catch (_: Exception) {
            null
        } ?: return false

        val hasGameAudio = configs.any { it.audioAttributes.usage == AudioAttributes.USAGE_GAME }
        if (hasGameAudio && am.isMusicActive) return true

        val hasMovieAudio = configs.any { it.audioAttributes.contentType == AudioAttributes.CONTENT_TYPE_MOVIE }
        return hasMovieAudio && am.isMusicActive
    }

    private fun isVideoOrFullscreenActive(): Boolean {
        if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            return true
        }
        if (isStatusBarHiddenFullscreen()) {
            return true
        }
        if (hasActivePlayingVideoSession()) {
            return true
        }
        if (hasActiveVideoAudioStream()) {
            return true
        }
        return false
    }

    internal fun scheduleVideoEvaluation(debounceShow: Boolean) {
        mainHandler.removeCallbacks(pendingVideoShowRunnable)
        val shouldHideNow = placement.hideOnVideo && isVideoOrFullscreenActive()
        if (shouldHideNow || !debounceShow) {
            updateOverlayVisibility(animate = true)
        } else {
            // Pequeno atraso ao reaparecer evita piscadas entre Shorts/Reels ou anúncios.
            mainHandler.postDelayed(pendingVideoShowRunnable, 420L)
        }
    }

    private fun setWindowTouchable(touchable: Boolean) {
        val wm = windowManager ?: return
        val view = islandView ?: return
        val params = layoutParams ?: return
        val desiredFlags = if (touchable) {
            baseWindowFlags()
        } else {
            baseWindowFlags() or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        if (params.flags != desiredFlags) {
            params.flags = desiredFlags
            try {
                wm.updateViewLayout(view, params)
            } catch (_: Exception) {
            }
        }
    }

    internal fun updateOverlayVisibility(animate: Boolean = true) {
        val view = islandView ?: return
        if (isConfiguring) {
            view.visibility = View.INVISIBLE
            return
        }
        if (isAppInForeground) {
            isHiddenByVideoOrFullscreen = false
            mainHandler.removeCallbacks(videoSafetyRecheckRunnable)
            setWindowTouchable(true)
            view.animate().cancel()
            view.visibility = View.GONE
            return
        }

        val hideForVideo = placement.hideOnVideo && isVideoOrFullscreenActive()
        if (hideForVideo) {
            isHiddenByVideoOrFullscreen = true
            isExpanded = false
            mainHandler.removeCallbacks(autoCollapseExpandedRunnable)
            mainHandler.removeCallbacks(pendingVideoShowRunnable)
            setWindowTouchable(false)
            view.animate().cancel()
            // View.INVISIBLE + FLAG_NOT_TOUCHABLE oculta 100% e deixa toques passarem para o vídeo,
            // mantendo OnApplyWindowInsetsListener ativo para detectar saída do modo tela cheia.
            view.visibility = View.INVISIBLE
            mainHandler.removeCallbacks(videoSafetyRecheckRunnable)
            mainHandler.postDelayed(videoSafetyRecheckRunnable, 1500L)
            return
        }

        isHiddenByVideoOrFullscreen = false
        mainHandler.removeCallbacks(videoSafetyRecheckRunnable)
        setWindowTouchable(true)
        if (view.visibility != View.VISIBLE) {
            applyPlacement(placement, animate = false)
            view.animate().cancel()
            if (animate) {
                view.alpha = 0f
                view.scaleX = 0.88f
                view.scaleY = 0.88f
                view.visibility = View.VISIBLE
                view.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(220L)
                    .setInterpolator(OvershootInterpolator(1.12f))
                    .start()
            } else {
                view.alpha = 1f
                view.scaleX = 1f
                view.scaleY = 1f
                view.visibility = View.VISIBLE
            }
        }
    }

    private fun setupOverlay() {
        val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: run {
            stopSelf()
            return
        }
        windowManager = wm
        refreshSafeVerticalBounds(wm)

        val (targetW, targetH, targetCorner) = targetDimensions(expanded = false)
        currentWidthPx = targetW
        currentHeightPx = targetH
        currentCornerPx = targetCorner

        val (originX, originY) = computeOriginForSize(targetW, targetH)
        val params = WindowManager.LayoutParams(
            targetW,
            targetH,
            overlayWindowType(),
            baseWindowFlags(),
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = originX
            y = originY
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        layoutParams = params

        val view = ExpressiveCutoutView(this).apply {
            setOnApplyWindowInsetsListener { v, insets ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val hidden = !insets.isVisible(WindowInsets.Type.statusBars())
                    if (lastInsetsStatusBarHidden != hidden) {
                        lastInsetsStatusBarHidden = hidden
                        mainHandler.post { scheduleVideoEvaluation(debounceShow = !hidden) }
                    }
                }
                v.onApplyWindowInsets(insets)
            }
        }
        islandView = view

        try {
            wm.addView(view, params)
            isRunning = true
            startWaveLoop()
            updateOverlayVisibility(animate = false)
        } catch (_: Exception) {
            islandView = null
            isRunning = false
            stopSelf()
        }
    }

    private fun targetDimensions(
        expanded: Boolean,
        targetPlacement: IslandPlacement = placement,
    ): Triple<Int, Int, Float> {
        val scale = targetPlacement.scale.coerceIn(0.85f, 1.25f)
        val (screenW, _) = resolveScreenSize()
        if (expanded) {
            val maxW = (screenW - dpToPx(20f)).coerceAtLeast(dpToPx(286f))
            val w = dpToPx(342f).coerceAtMost(maxW)
            val h = when {
                cardViewMode == IslandCardViewMode.SUMMARY -> dpToPx(176f)
                currentMode == IslandMode.CONFIRM || cardViewMode == IslandCardViewMode.CONFIRM -> dpToPx(156f)
                currentMode == IslandMode.MEDIA -> dpToPx(206f)
                else -> dpToPx(138f)
            }
            return Triple(w, h, dpToPx(28f).toFloat())
        }
        if (targetPlacement.isEffectivelyVertical()) {
            return when (currentMode) {
                IslandMode.IDLE -> Triple(
                    dpToPx(32f * scale),
                    dpToPx(110f * scale),
                    dpToPx(16f * scale).toFloat(),
                )
                IslandMode.DONE -> Triple(
                    dpToPx(36f * scale),
                    dpToPx(116f * scale),
                    dpToPx(18f * scale).toFloat(),
                )
                IslandMode.NOTIFICATION, IslandMode.CONFIRM -> Triple(
                    dpToPx(46f * scale),
                    dpToPx(176f * scale),
                    dpToPx(23f * scale).toFloat(),
                )
                else -> Triple(
                    dpToPx(42f * scale),
                    dpToPx(156f * scale),
                    dpToPx(21f * scale).toFloat(),
                )
            }
        }
        return when (currentMode) {
            IslandMode.IDLE -> Triple(
                dpToPx(118f * scale),
                dpToPx(30f * scale),
                dpToPx(16f * scale).toFloat(),
            )
            IslandMode.DONE -> Triple(
                dpToPx(164f * scale).coerceAtMost(screenW - dpToPx(24f)),
                dpToPx(36f * scale),
                dpToPx(18f * scale).toFloat(),
            )
            IslandMode.LISTENING,
            IslandMode.PROCESSING,
            IslandMode.TOOL,
            IslandMode.SPEAKING,
            IslandMode.MEDIA,
            IslandMode.CHARGING -> Triple(
                dpToPx(238f * scale).coerceAtMost(screenW - dpToPx(24f)),
                dpToPx(40f * scale),
                dpToPx(22f * scale).toFloat(),
            )
            IslandMode.NOTIFICATION,
            IslandMode.CONFIRM -> Triple(
                dpToPx(278f * scale).coerceAtMost(screenW - dpToPx(20f)),
                dpToPx(46f * scale),
                dpToPx(24f * scale).toFloat(),
            )
        }
    }

    internal fun applyPlacement(newPlacement: IslandPlacement, animate: Boolean = true) {
        placement = newPlacement
        if (!animate) {
            val wm = windowManager ?: return
            val view = islandView ?: return
            val params = layoutParams ?: return
            val (w, h, corner) = targetDimensions(expanded = false, targetPlacement = newPlacement)
            val (nx, ny) = computeOriginForSize(w, h, newPlacement)
            currentWidthPx = w
            currentHeightPx = h
            currentCornerPx = corner
            params.width = w
            params.height = h
            params.x = nx
            params.y = ny
            try {
                wm.updateViewLayout(view, params)
            } catch (_: Exception) {
            }
            view.invalidate()
        } else {
            morphToTarget(expanded = false)
        }
    }

    internal fun morphToTarget(expanded: Boolean, autoCollapseMs: Long = 8500L) {
        val wm = windowManager ?: return
        val view = islandView ?: return
        val params = layoutParams ?: return
        isExpanded = expanded
        mainHandler.removeCallbacks(autoCollapseExpandedRunnable)
        if (expanded && autoCollapseMs > 0L) {
            mainHandler.postDelayed(autoCollapseExpandedRunnable, autoCollapseMs)
        }

        val (targetW, targetH, targetCorner) = targetDimensions(expanded)
        val (targetX, targetY) = computeOriginForSize(targetW, targetH)
        val startW = currentWidthPx
        val startH = currentHeightPx
        val startCorner = currentCornerPx
        val startX = params.x
        val startY = params.y

        morphAnimator?.cancel()
        morphAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (expanded) 340L else 260L
            interpolator = if (expanded || currentMode != IslandMode.IDLE) {
                OvershootInterpolator(1.06f)
            } else {
                DecelerateInterpolator()
            }
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                currentWidthPx = (startW + (targetW - startW) * f).toInt().coerceAtLeast(dpToPx(30f))
                currentHeightPx = (startH + (targetH - startH) * f).toInt().coerceAtLeast(dpToPx(28f))
                currentCornerPx = (startCorner + (targetCorner - startCorner) * f).coerceAtLeast(dpToPx(14f).toFloat())
                params.width = currentWidthPx
                params.height = currentHeightPx
                params.x = (startX + (targetX - startX) * f).roundToInt()
                params.y = (startY + (targetY - startY) * f).roundToInt()
                try {
                    wm.updateViewLayout(view, params)
                } catch (_: Exception) {
                }
                view.invalidate()
            }
            start()
        }
    }

    private fun enterConfigMode() {
        val wm = windowManager ?: return
        if (configOverlayView != null) return
        isConfiguring = true
        islandView?.visibility = View.INVISIBLE

        val cfgView = IslandCalibrationOverlayView(
            context = this,
            initialPlacement = placement,
            onSave = { chosen ->
                savePlacement(this, chosen)
                exitConfigMode()
                applyPlacement(chosen, animate = true)
            },
            onCancel = {
                exitConfigMode()
            },
        )
        configOverlayView = cfgView

        val cfgParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        try {
            wm.addView(cfgView, cfgParams)
        } catch (_: Exception) {
            configOverlayView = null
            isConfiguring = false
            islandView?.visibility = View.VISIBLE
        }
    }

    private fun exitConfigMode() {
        val wm = windowManager
        val cfg = configOverlayView
        configOverlayView = null
        isConfiguring = false
        if (wm != null && cfg != null) {
            try {
                wm.removeView(cfg)
            } catch (_: Exception) {
            }
        }
        updateOverlayVisibility(animate = false)
    }

    private fun startWaveLoop() {
        waveAnimator?.cancel()
        waveAnimator = ValueAnimator.ofFloat(0f, 1000f).apply {
            duration = 1_000_000L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                islandView?.tick(it.animatedValue as Float)
            }
            start()
        }
    }

    private fun dispatchMediaKey(keyCode: Int) {
        val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val now = android.os.SystemClock.uptimeMillis()
        am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
        am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
    }

    private fun triggerVoiceAction() {
        morphToTarget(expanded = false)
        if (!MainActivity.isActivityResumed) {
            UltronAudioService.triggerBackgroundVoiceTurn(this)
            return
        }
        val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        val locked = isSessionLocked || km?.isDeviceLocked == true
        MainActivity.notifyFloatingOrbTap(requiresUnlock = locked)
        launchMainActivity(voiceTrigger = true, requireUnlock = locked)
    }

    private fun triggerStopSpeaking() {
        UltronTtsHelper.stopAll()
        MainActivity.notifyStopSpeakingRequested()
        settleToIdleOrMedia(this)
    }

    private fun triggerCancelListening() {
        UltronAudioService.cancelActiveVoiceTurn()
        UltronTtsHelper.stopAll()
        MainActivity.notifyStopSpeakingRequested()
        MainActivity.notifyIslandQuickAction("cancel_listen")
        cardViewMode = IslandCardViewMode.DEFAULT
        morphToTarget(expanded = false)
        settleToIdleOrMedia(this)
    }

    private fun triggerCancelTurn() {
        UltronAudioService.cancelActiveVoiceTurn()
        UltronTtsHelper.stopAll()
        MainActivity.notifyStopSpeakingRequested()
        MainActivity.notifyIslandQuickAction("cancel")
        cardViewMode = IslandCardViewMode.DEFAULT
        morphToTarget(expanded = false)
        settleToIdleOrMedia(this)
    }

    private fun triggerToggleSentinelPause() {
        val paused = UltronAudioService.toggleSentinelPause(this)
        MainActivity.notifyIslandQuickAction(if (paused) "pause_sentinel" else "resume_sentinel")
        cardViewMode = IslandCardViewMode.DEFAULT
        morphToTarget(expanded = false)
        showTaskCompleted(
            if (paused) "Escuta pausada" else "Escuta ativa",
            if (paused) "Microfone liberado" else "Diga \"${UltronAudioService.currentWakeProfile.displayName}\"",
        )
        Toast.makeText(
            this,
            if (paused) "Escuta contínua pausada" else "Escuta contínua retomada",
            Toast.LENGTH_SHORT,
        ).show()
    }

    private fun copyLastReplyToClipboard() {
        try {
            val cb = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
            cb.setPrimaryClip(ClipData.newPlainText("U.L.T.R.O.N.", lastResponseText))
            Toast.makeText(this, "Resposta copiada", Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
        }
        showTaskCompleted("Copiado", "Última resposta na área de transferência")
    }

    private fun triggerConfirmAction(approved: Boolean) {
        val cid = pendingConfirmId
        if (!approved) {
            resolvePendingConfirmation(cid, approved = false)
            return
        }
        if (pendingConfirmRequiresBiometric && cid.isNotEmpty()) {
            morphToTarget(expanded = false)
            try {
                IslandBiometricActivity.launch(
                    context = this,
                    confirmId = cid,
                    title = headline.ifBlank { "Autenticação U.L.T.R.O.N." },
                    subtitle = subtitle.ifBlank { "Confirme sua identidade para prosseguir" },
                )
                return
            } catch (_: Exception) {
            }
        }
        resolvePendingConfirmation(cid, approved = true)
    }

    private fun launchMainActivity(
        voiceTrigger: Boolean = false,
        requireUnlock: Boolean = false,
        quickAction: String? = null,
    ) {
        try {
            val openIntent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(FloatingOrbService.EXTRA_ORB_VOICE_TRIGGER, voiceTrigger)
                putExtra(FloatingOrbService.EXTRA_ORB_REQUIRE_UNLOCK, requireUnlock)
                if (!quickAction.isNullOrBlank()) {
                    putExtra(SmartIslandCoreBridge.EXTRA_ISLAND_QUICK_ACTION, quickAction)
                }
            }
            startActivity(openIntent)
        } catch (_: Exception) {
        }
    }

    private fun dpToPx(dp: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, resources.displayMetrics).toInt()

    private fun spToPx(sp: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics)

    private fun isLightColor(color: Int): Boolean {
        val r = Color.red(color) / 255f
        val g = Color.green(color) / 255f
        val b = Color.blue(color) / 255f
        return (0.2126f * r + 0.7152f * g + 0.0722f * b) > 0.52f
    }

    override fun onDestroy() {
        exitConfigMode()
        teardownVideoMonitors()
        isRunning = false
        mainHandler.removeCallbacks(autoResetRunnable)
        mainHandler.removeCallbacks(autoCollapseExpandedRunnable)
        mainHandler.removeCallbacks(toolAutoCollapseRunnable)
        mainHandler.removeCallbacks(longProcessingExpandRunnable)
        waveAnimator?.cancel()
        waveAnimator = null
        morphAnimator?.cancel()
        morphAnimator = null
        powerReceiver?.let {
            try {
                unregisterReceiver(it)
            } catch (_: Exception) {
            }
        }
        powerReceiver = null
        val wm = windowManager
        val view = islandView
        if (wm != null && view != null) {
            try {
                wm.removeView(view)
            } catch (_: Exception) {
            }
        }
        islandView = null
        windowManager = null
        if (instance == this) instance = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private data class ActionButtonHit(val id: String, val label: String, val rect: RectF)

    /**
     * Tela escurecida interativa de calibração da Ilha Dinâmica:
     * permite arrastar livremente, encaixar no topo (câmera) ou em pé nas laterais
     * esquerda/direita, escolher orientação (Auto / Horizontal / Em pé) e tamanho.
     */
    private inner class IslandCalibrationOverlayView(
        context: Context,
        initialPlacement: IslandPlacement,
        private val onSave: (IslandPlacement) -> Unit,
        private val onCancel: () -> Unit,
    ) : View(context) {

        private var draft: IslandPlacement = initialPlacement
        private var draggingIsland = false
        private var dragOffsetX = 0f
        private var dragOffsetY = 0f
        private var lastSnapZone = ""
        private val hitButtons = mutableListOf<ActionButtonHit>()
        private val islandPreviewRect = RectF()
        private val dockRect = RectF()

        private val scrimPaint = Paint().apply {
            color = Color.argb(208, 6, 6, 10)
            style = Paint.Style.FILL
        }
        private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(58, 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = dpToPx(1f).toFloat()
            pathEffect = DashPathEffect(floatArrayOf(dpToPx(6f).toFloat(), dpToPx(6f).toFloat()), 0f)
        }
        private val zoneBoxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dpToPx(1.2f).toFloat()
        }
        private val zoneFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val previewBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(248, 12, 12, 16)
            style = Paint.Style.FILL
        }
        private val previewBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dpToPx(1.8f).toFloat()
        }
        private val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val dockBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(244, 17, 17, 22)
            style = Paint.Style.FILL
        }
        private val dockBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(42, 42, 52)
            style = Paint.Style.STROKE
            strokeWidth = dpToPx(1f).toFloat()
        }
        private val chipBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(28, 28, 36)
            style = Paint.Style.FILL
        }
        private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(242, 242, 246)
            textSize = spToPx(14f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(160, 160, 174)
            textSize = spToPx(11.5f)
            typeface = Typeface.SANS_SERIF
        }
        private val zoneTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(150, 220, 220, 232)
            textSize = spToPx(10.5f)
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        private val chipTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(238, 238, 242)
            textSize = spToPx(11.5f)
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }

        init {
            isFocusable = true
            isFocusableInTouchMode = true
        }

        private fun previewDimensions(): Pair<Float, Float> {
            val scale = draft.scale.coerceIn(0.85f, 1.25f)
            return if (draft.isEffectivelyVertical()) {
                dpToPx(40f * scale).toFloat() to dpToPx(136f * scale).toFloat()
            } else {
                dpToPx(168f * scale).toFloat() to dpToPx(36f * scale).toFloat()
            }
        }

        private fun computePreviewRect(w: Float, h: Float) {
            refreshSafeVerticalBounds()
            val (pw, ph) = previewDimensions()
            val padX = dpToPx(8f).toFloat()
            val minCy = safeTopPx + ph / 2f
            val maxCy = (h - safeBottomPx - ph / 2f).coerceAtLeast(minCy)
            val cx = if (!draft.customPosition) {
                w / 2f
            } else {
                (draft.posX * w).coerceIn(padX + pw / 2f, (w - padX - pw / 2f).coerceAtLeast(padX + pw / 2f))
            }
            val cy = if (!draft.customPosition) {
                minCy
            } else {
                (draft.posY * h).coerceIn(minCy, maxCy)
            }
            islandPreviewRect.set(cx - pw / 2f, cy - ph / 2f, cx + pw / 2f, cy + ph / 2f)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            refreshSafeVerticalBounds()

            // 1. Fundo escurecido
            canvas.drawRect(0f, 0f, w, h, scrimPaint)

            // 1B. Faixa superior protegida (barra de status, câmera, hora, notificações e bateria)
            val protectedRect = RectF(0f, 0f, w, statusBarBandPx.toFloat())
            zoneFillPaint.color = Color.argb(120, 42, 16, 20)
            canvas.drawRect(protectedRect, zoneFillPaint)
            zoneBoxPaint.color = Color.argb(135, 241, 13, 40)
            canvas.drawLine(0f, statusBarBandPx.toFloat(), w, statusBarBandPx.toFloat(), zoneBoxPaint)
            zoneTextPaint.color = Color.argb(190, 245, 200, 206)
            val protTy = (statusBarBandPx * 0.62f) - (zoneTextPaint.descent() + zoneTextPaint.ascent()) / 2f
            canvas.drawText("ÁREA PROTEGIDA · CÂMERA · HORA · BATERIA", w / 2f, protTy, zoneTextPaint)

            // 2. Guias de alinhamento (sempre abaixo da barra de status)
            canvas.drawLine(w / 2f, safeTopPx.toFloat(), w / 2f, h - dpToPx(240f).toFloat(), guidePaint)
            canvas.drawLine(dpToPx(18f).toFloat(), h * 0.44f, w - dpToPx(18f).toFloat(), h * 0.44f, guidePaint)

            val tint = accentColorArgb
            val activeZone = draft.zoneLabel()

            // 3. Zonas magnéticas sugeridas (sempre abaixo de safeTopPx)
            val topZone = RectF(
                w / 2f - dpToPx(96f),
                safeTopPx.toFloat(),
                w / 2f + dpToPx(96f),
                safeTopPx + dpToPx(46f).toFloat(),
            )
            val sideTop = maxOf(h * 0.24f, safeTopPx + dpToPx(20f).toFloat())
            val leftZone = RectF(dpToPx(6f).toFloat(), sideTop, dpToPx(60f).toFloat(), h * 0.58f)
            val rightZone = RectF(w - dpToPx(60f).toFloat(), sideTop, w - dpToPx(6f).toFloat(), h * 0.58f)

            drawDropZone(canvas, topZone, "TOPO", activeZone == "Topo (Abaixo da barra)", tint)
            drawDropZone(canvas, leftZone, "ESQ", activeZone == "Esquerda (Em pé)", tint)
            drawDropZone(canvas, rightZone, "DIR", activeZone == "Direita (Em pé)", tint)

            // 4. Preview interativo da Ilha Dinâmica arrastável
            computePreviewRect(w, h)
            val corner = (minOf(islandPreviewRect.width(), islandPreviewRect.height()) / 2f)
            canvas.drawRoundRect(islandPreviewRect, corner, corner, previewBgPaint)
            previewBorderPaint.color = tint
            canvas.drawRoundRect(islandPreviewRect, corner, corner, previewBorderPaint)

            accentPaint.color = tint
            if (draft.isEffectivelyVertical()) {
                val cx = islandPreviewRect.centerX()
                canvas.drawCircle(cx, islandPreviewRect.top + dpToPx(16f), dpToPx(4.5f).toFloat(), accentPaint)
                accentPaint.color = Color.argb(130, 255, 255, 255)
                val barW = dpToPx(12f).toFloat()
                val barH = dpToPx(2.5f).toFloat()
                for (i in -1..1) {
                    val y = islandPreviewRect.centerY() + i * dpToPx(8f)
                    canvas.drawRoundRect(cx - barW / 2f, y - barH / 2f, cx + barW / 2f, y + barH / 2f, barH / 2f, barH / 2f, accentPaint)
                }
                accentPaint.color = Color.rgb(34, 197, 94)
                canvas.drawCircle(cx, islandPreviewRect.bottom - dpToPx(16f), dpToPx(3.6f).toFloat(), accentPaint)
            } else {
                val cy = islandPreviewRect.centerY()
                canvas.drawCircle(islandPreviewRect.left + dpToPx(16f), cy, dpToPx(4.5f).toFloat(), accentPaint)
                zoneTextPaint.color = Color.rgb(236, 236, 242)
                val ty = cy - (zoneTextPaint.descent() + zoneTextPaint.ascent()) / 2f
                canvas.drawText("ARRASTE AQUI", islandPreviewRect.centerX(), ty, zoneTextPaint)
                accentPaint.color = Color.rgb(34, 197, 94)
                canvas.drawCircle(islandPreviewRect.right - dpToPx(16f), cy, dpToPx(3.6f).toFloat(), accentPaint)
            }

            // 5. Painel inferior de controles
            hitButtons.clear()
            val dockMargin = dpToPx(14f).toFloat()
            val dockHeight = dpToPx(216f).toFloat()
            val bottomInset = dpToPx(28f).toFloat()
            dockRect.set(dockMargin, h - dockHeight - bottomInset, w - dockMargin, h - bottomInset)
            val dockRadius = dpToPx(22f).toFloat()
            canvas.drawRoundRect(dockRect, dockRadius, dockRadius, dockBgPaint)
            canvas.drawRoundRect(dockRect, dockRadius, dockRadius, dockBorderPaint)

            val pad = dpToPx(16f).toFloat()
            var cursorY = dockRect.top + dpToPx(24f)
            canvas.drawText("Configurar Ilha Dinâmica", dockRect.left + pad, cursorY, titlePaint)
            cursorY += dpToPx(18f)
            canvas.drawText(
                "Arraste para qualquer ponto · ${draft.zoneLabel()}",
                dockRect.left + pad,
                cursorY,
                subPaint,
            )

            // Linha 1: Orientação (Auto / Horizontal / Em pé)
            cursorY += dpToPx(14f)
            drawChipRow(
                canvas = canvas,
                top = cursorY,
                height = dpToPx(34f).toFloat(),
                left = dockRect.left + pad,
                right = dockRect.right - pad,
                items = listOf(
                    Triple("ori_auto", "Auto", draft.orientation == IslandOrientation.AUTO),
                    Triple("ori_h", "Horizontal", draft.orientation == IslandOrientation.HORIZONTAL),
                    Triple("ori_v", "Em pé", draft.orientation == IslandOrientation.VERTICAL),
                ),
                tint = tint,
            )

            // Linha 2: Presets rápidos + Tamanho
            cursorY += dpToPx(42f)
            drawChipRow(
                canvas = canvas,
                top = cursorY,
                height = dpToPx(34f).toFloat(),
                left = dockRect.left + pad,
                right = dockRect.right - pad,
                items = listOf(
                    Triple("pos_top", "Topo", !draft.customPosition),
                    Triple("pos_left", "Esq. em pé", draft.customPosition && draft.posX <= 0.16f),
                    Triple("pos_right", "Dir. em pé", draft.customPosition && draft.posX >= 0.84f),
                    Triple("size_cycle", sizeLabel(draft.scale), false),
                ),
                tint = tint,
            )

            // Linha 3: Cancelar / Salvar posição
            cursorY += dpToPx(44f)
            drawChipRow(
                canvas = canvas,
                top = cursorY,
                height = dpToPx(40f).toFloat(),
                left = dockRect.left + pad,
                right = dockRect.right - pad,
                items = listOf(
                    Triple("cancel", "Cancelar", false),
                    Triple("save", "Salvar posição", true),
                ),
                tint = tint,
            )
        }

        private fun sizeLabel(scale: Float): String = when {
            scale < 0.93f -> "Tam: P"
            scale > 1.09f -> "Tam: G"
            else -> "Tam: M"
        }

        private fun drawDropZone(canvas: Canvas, rect: RectF, label: String, active: Boolean, tint: Int) {
            val r = dpToPx(16f).toFloat()
            zoneFillPaint.color = if (active) {
                Color.argb(45, Color.red(tint), Color.green(tint), Color.blue(tint))
            } else {
                Color.argb(22, 255, 255, 255)
            }
            zoneBoxPaint.color = if (active) tint else Color.argb(72, 255, 255, 255)
            canvas.drawRoundRect(rect, r, r, zoneFillPaint)
            canvas.drawRoundRect(rect, r, r, zoneBoxPaint)
            zoneTextPaint.color = if (active) tint else Color.argb(140, 220, 220, 232)
            val ty = rect.centerY() - (zoneTextPaint.descent() + zoneTextPaint.ascent()) / 2f
            canvas.drawText(label, rect.centerX(), ty, zoneTextPaint)
        }

        private fun drawChipRow(
            canvas: Canvas,
            top: Float,
            height: Float,
            left: Float,
            right: Float,
            items: List<Triple<String, String, Boolean>>,
            tint: Int,
        ) {
            val gap = dpToPx(8f).toFloat()
            val btnW = (right - left - gap * (items.size - 1)) / items.size
            val r = height / 2f
            items.forEachIndexed { idx, (id, label, selected) ->
                val x0 = left + idx * (btnW + gap)
                val rect = RectF(x0, top, x0 + btnW, top + height)
                hitButtons.add(ActionButtonHit(id, label, rect))
                if (selected) {
                    accentPaint.color = if (id == "save") {
                        tint
                    } else {
                        Color.argb(70, Color.red(tint), Color.green(tint), Color.blue(tint))
                    }
                    canvas.drawRoundRect(rect, r, r, accentPaint)
                    previewBorderPaint.color = tint
                    val oldW = previewBorderPaint.strokeWidth
                    previewBorderPaint.strokeWidth = dpToPx(1.1f).toFloat()
                    canvas.drawRoundRect(rect, r, r, previewBorderPaint)
                    previewBorderPaint.strokeWidth = oldW
                } else {
                    canvas.drawRoundRect(rect, r, r, chipBgPaint)
                }
                chipTextPaint.color = if (id == "save" && isLightColor(tint)) {
                    Color.rgb(12, 12, 16)
                } else {
                    Color.rgb(242, 242, 246)
                }
                val ty = rect.centerY() - (chipTextPaint.descent() + chipTextPaint.ascent()) / 2f
                canvas.drawText(label, rect.centerX(), ty, chipTextPaint)
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val w = width.toFloat().coerceAtLeast(1f)
            val h = height.toFloat().coerceAtLeast(1f)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val hit = hitButtons.firstOrNull { it.rect.contains(event.x, event.y) }
                    if (hit != null) {
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        handleDockAction(hit.id)
                        return true
                    }
                    if (!dockRect.contains(event.x, event.y)) {
                        draggingIsland = true
                        if (islandPreviewRect.contains(event.x, event.y)) {
                            dragOffsetX = event.x - islandPreviewRect.centerX()
                            dragOffsetY = event.y - islandPreviewRect.centerY()
                        } else {
                            dragOffsetX = 0f
                            dragOffsetY = 0f
                            updateDraftPosition(event.x, event.y, w, h)
                        }
                        return true
                    }
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (draggingIsland) {
                        val targetX = event.x - dragOffsetX
                        val targetY = (event.y - dragOffsetY).coerceAtMost(dockRect.top - dpToPx(24f))
                        updateDraftPosition(targetX, targetY, w, h)
                        return true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    draggingIsland = false
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        private fun updateDraftPosition(px: Float, py: Float, w: Float, h: Float) {
            refreshSafeVerticalBounds()
            val (_, ph) = previewDimensions()
            val minCyPx = safeTopPx + ph / 2f
            val maxCyPx = (dockRect.top - dpToPx(16f) - ph / 2f).coerceAtLeast(minCyPx)
            val clampedPy = py.coerceIn(minCyPx, maxCyPx)

            var nx = (px / w).coerceIn(0.03f, 0.97f)
            var ny = (clampedPy / h).coerceIn((minCyPx / h).coerceIn(0.05f, 0.25f), 0.78f)
            var custom = true

            // Encaixe magnético suave nas zonas principais (sempre abaixo da barra de status)
            val nearSafeTop = clampedPy <= (minCyPx + dpToPx(24f))
            if (nearSafeTop && abs(nx - 0.5f) <= 0.13f && draft.orientation != IslandOrientation.VERTICAL) {
                nx = 0.5f
                ny = (minCyPx / h).coerceIn(0.05f, 0.25f)
                custom = false
            } else if (nx <= 0.11f) {
                nx = 0.06f
            } else if (nx >= 0.89f) {
                nx = 0.94f
            }

            draft = draft.copy(customPosition = custom, posX = nx, posY = ny)
            val zone = draft.zoneLabel()
            if (zone != lastSnapZone) {
                lastSnapZone = zone
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
            invalidate()
        }

        private fun handleDockAction(id: String) {
            when (id) {
                "ori_auto" -> draft = draft.copy(orientation = IslandOrientation.AUTO)
                "ori_h" -> draft = draft.copy(orientation = IslandOrientation.HORIZONTAL)
                "ori_v" -> draft = draft.copy(
                    customPosition = true,
                    orientation = IslandOrientation.VERTICAL,
                    posY = if (!draft.customPosition) 0.34f else draft.posY,
                )
                "pos_top" -> draft = draft.copy(
                    customPosition = false,
                    posX = 0.5f,
                    posY = 0.04f,
                    orientation = IslandOrientation.AUTO,
                )
                "pos_left" -> draft = draft.copy(
                    customPosition = true,
                    posX = 0.06f,
                    posY = if (draft.posY < 0.15f) 0.36f else draft.posY,
                    orientation = IslandOrientation.AUTO,
                )
                "pos_right" -> draft = draft.copy(
                    customPosition = true,
                    posX = 0.94f,
                    posY = if (draft.posY < 0.15f) 0.36f else draft.posY,
                    orientation = IslandOrientation.AUTO,
                )
                "size_cycle" -> {
                    val nextScale = when {
                        draft.scale < 0.93f -> 1.0f
                        draft.scale > 1.09f -> 0.86f
                        else -> 1.16f
                    }
                    draft = draft.copy(scale = nextScale)
                }
                "save" -> {
                    onSave(draft)
                    return
                }
                "cancel" -> {
                    onCancel()
                    return
                }
            }
            invalidate()
        }
    }

    private inner class ExpressiveCutoutView(context: Context) : View(context) {
        private var animTime = 0f
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        private var downX = 0f
        private var downY = 0f
        private var downTime = 0L
        private var lastOrbTapAtMs = 0L
        private var pendingOrbSingleTapRunnable: Runnable? = null
        private val actionHits = mutableListOf<ActionButtonHit>()

        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val innerGlassPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dpToPx(0.9f).toFloat()
        }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dpToPx(1.25f).toFloat()
        }
        private val auraBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dpToPx(2.8f).toFloat()
        }
        private val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val eqPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(24, 25, 33)
            style = Paint.Style.FILL
        }
        private val pillStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(65, 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = dpToPx(0.8f).toFloat()
        }
        private val primaryPillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val tagBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val tagTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = spToPx(8.5f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            letterSpacing = 0.08f
        }
        private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val iconStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = dpToPx(1.4f).toFloat()
        }
        private val iconPath = Path()
        private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(245, 245, 247)
            textSize = spToPx(12.5f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(160, 160, 170)
            textSize = spToPx(10.5f)
            typeface = Typeface.SANS_SERIF
        }
        private val buttonTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(245, 245, 247)
            textSize = spToPx(10.8f)
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        private val bgRect = RectF()
        private val innerRect = RectF()
        private val tagRect = RectF()
        private val shimmerMatrix = Matrix()
        private val shimmerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dpToPx(2.0f).toFloat()
        }
        private val toolArcRect = RectF()
        private var cachedTint = 0
        private var smoothedRms = 0f
        private var tickParity = 0

        fun tick(t: Float) {
            animTime = t
            tickParity++
            val targetRms = when (currentMode) {
                IslandMode.LISTENING -> liveAudioRms.coerceIn(0f, 1f)
                IslandMode.SPEAKING -> if (liveAudioRms > 0.02f) {
                    liveAudioRms.coerceIn(0f, 1f)
                } else {
                    (0.32f + 0.42f * abs(sin(t * 7.2f) * cos(t * 3.1f))).coerceIn(0f, 1f)
                }
                else -> 0f
            }
            smoothedRms += (targetRms - smoothedRms) * 0.36f
            if (visibility == View.VISIBLE) {
                val isIdle = currentMode == IslandMode.IDLE && !isExpanded
                if (!isIdle || tickParity % 2 == 0) {
                    invalidate()
                }
            }
        }

        private fun activeTint(): Int = when (currentMode) {
            IslandMode.CHARGING, IslandMode.DONE -> Color.rgb(34, 197, 94)
            IslandMode.CONFIRM -> if (pendingConfirmCritical) Color.rgb(239, 68, 68) else Color.rgb(245, 158, 11)
            IslandMode.TOOL -> Color.rgb(56, 189, 248)
            IslandMode.MEDIA -> Color.rgb(56, 189, 248)
            else -> accentColorArgb
        }

        private fun blendWithWhite(argb: Int, ratio: Float): Int {
            val t = ratio.coerceIn(0f, 1f)
            val r = (Color.red(argb) + (255 - Color.red(argb)) * t).roundToInt()
            val g = (Color.green(argb) + (255 - Color.green(argb)) * t).roundToInt()
            val b = (Color.blue(argb) + (255 - Color.blue(argb)) * t).roundToInt()
            return Color.rgb(r, g, b)
        }

        private fun modeBadgeLabel(): String = when (currentMode) {
            IslandMode.LISTENING -> "VOZ"
            IslandMode.PROCESSING -> "IA"
            IslandMode.TOOL -> "AÇÃO"
            IslandMode.CONFIRM -> if (pendingConfirmCritical) "CRÍTICO" else "APROVAR"
            IslandMode.SPEAKING -> "FALA"
            IslandMode.DONE -> "OK"
            IslandMode.MEDIA -> "SOM"
            IslandMode.NOTIFICATION -> "MSG"
            IslandMode.CHARGING -> "CARGA"
            IslandMode.IDLE -> "ATIVO"
        }

        private fun ensureShaders(tint: Int) {
            // Fundo preto absoluto (#000000) para fundir com o recorte da câmera em telas AMOLED.
            bgPaint.shader = null
            bgPaint.color = Color.BLACK
            if (cachedTint != tint) {
                cachedTint = tint
                val r = Color.red(tint)
                val g = Color.green(tint)
                val b = Color.blue(tint)
                innerGlassPaint.shader = null
                innerGlassPaint.color = Color.argb(26, r, g, b)
                shimmerPaint.shader = SweepGradient(
                    0f,
                    0f,
                    intArrayOf(
                        Color.TRANSPARENT,
                        Color.argb(60, r, g, b),
                        blendWithWhite(tint, 0.55f),
                        Color.argb(60, r, g, b),
                        Color.TRANSPARENT,
                    ),
                    floatArrayOf(0f, 0.18f, 0.30f, 0.42f, 1f),
                )
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val pad = dpToPx(2f).toFloat()
            bgRect.set(pad, pad, w - pad, h - pad)
            val radius = currentCornerPx.coerceAtMost(minOf(w, h) / 2f)

            val tint = activeTint()
            ensureShaders(tint)

            val isIdleCollapsed = currentMode == IslandMode.IDLE && !isExpanded
            if (!isIdleCollapsed) {
                val pulseAlpha = if (currentMode == IslandMode.CONFIRM) {
                    (55 + 65 * abs(sin(animTime * 4.5f))).toInt()
                } else {
                    44
                }
                auraBorderPaint.color = Color.argb(
                    pulseAlpha,
                    Color.red(tint),
                    Color.green(tint),
                    Color.blue(tint),
                )
                canvas.drawRoundRect(bgRect, radius, radius, auraBorderPaint)
            }

            canvas.drawRoundRect(bgRect, radius, radius, bgPaint)

            innerRect.set(
                bgRect.left + dpToPx(1.1f),
                bgRect.top + dpToPx(1.1f),
                bgRect.right - dpToPx(1.1f),
                bgRect.bottom - dpToPx(1.1f),
            )
            val innerR = (radius - dpToPx(1f)).coerceAtLeast(4f)
            canvas.drawRoundRect(innerRect, innerR, innerR, innerGlassPaint)

            borderPaint.color = when {
                currentMode == IslandMode.CONFIRM -> Color.argb(
                    (150 + 100 * abs(sin(animTime * 5f))).toInt(),
                    Color.red(tint),
                    Color.green(tint),
                    Color.blue(tint),
                )
                isIdleCollapsed -> Color.argb(95, Color.red(tint), Color.green(tint), Color.blue(tint))
                else -> Color.argb(175, Color.red(tint), Color.green(tint), Color.blue(tint))
            }
            canvas.drawRoundRect(bgRect, radius, radius, borderPaint)

            if (currentMode == IslandMode.PROCESSING) {
                shimmerMatrix.setRotate((animTime * 210f) % 360f, 0f, 0f)
                shimmerMatrix.postTranslate(w / 2f, h / 2f)
                shimmerPaint.shader?.setLocalMatrix(shimmerMatrix)
                canvas.drawRoundRect(bgRect, radius, radius, shimmerPaint)
            }

            actionHits.clear()
            if (isExpanded) {
                drawExpandedCard(canvas, w, h, tint)
            } else if (placement.isEffectivelyVertical()) {
                if (currentMode == IslandMode.IDLE) {
                    drawCompactIdleVertical(canvas, w, h, tint)
                } else {
                    drawActivePillVertical(canvas, w, h, tint)
                }
            } else if (currentMode == IslandMode.IDLE) {
                drawCompactIdle(canvas, w, h, tint)
            } else {
                drawActivePill(canvas, w, h, tint)
            }
        }

        private fun drawCompactIdle(canvas: Canvas, w: Float, h: Float, tint: Int) {
            val cy = h / 2f
            val breath = 0.85f + 0.15f * sin(animTime * 1.4f)
            val dotX = dpToPx(14f).toFloat()
            val glowR = dpToPx(7.0f).toFloat() * breath
            haloPaint.shader = RadialGradient(
                dotX,
                cy,
                glowR,
                Color.argb((80 * breath).toInt(), Color.red(tint), Color.green(tint), Color.blue(tint)),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(dotX, cy, glowR, haloPaint)

            accentPaint.color = tint
            canvas.drawCircle(dotX, cy, dpToPx(3.4f) * breath, accentPaint)

            // Traço discreto AMOLED central
            accentPaint.color = Color.argb(34, 255, 255, 255)
            val barW = dpToPx(14f).toFloat().coerceAtMost(w * 0.24f)
            val barH = dpToPx(2.0f).toFloat()
            canvas.drawRoundRect(
                w / 2f - barW / 2f,
                cy - barH / 2f,
                w / 2f + barW / 2f,
                cy + barH / 2f,
                barH / 2f,
                barH / 2f,
                accentPaint,
            )

            val orbCx = w - dpToPx(15f).toFloat()
            drawInteractiveMicroOrb(canvas, orbCx, cy, accentColorArgb)
        }

        private fun drawInteractiveMicroOrb(canvas: Canvas, cx: Float, cy: Float, orbTint: Int) {
            val hitR = dpToPx(13f).toFloat()
            actionHits.add(
                ActionButtonHit(
                    id = "micro_orb",
                    label = "Orbe",
                    rect = RectF(cx - hitR, cy - hitR, cx + hitR, cy + hitR),
                ),
            )
            val pulse = 1.0f + (smoothedRms * 0.22f)
            val glowR = dpToPx(9.5f).toFloat() * pulse
            haloPaint.shader = RadialGradient(
                cx,
                cy,
                glowR,
                Color.argb(120, Color.red(orbTint), Color.green(orbTint), Color.blue(orbTint)),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(cx, cy, glowR, haloPaint)
            accentPaint.color = orbTint
            canvas.drawCircle(cx, cy, dpToPx(5.2f).toFloat(), accentPaint)
            accentPaint.color = Color.argb(215, 255, 255, 255)
            canvas.drawCircle(cx - dpToPx(1.3f), cy - dpToPx(1.3f), dpToPx(1.5f).toFloat(), accentPaint)
        }

        private fun drawCompactIdleVertical(canvas: Canvas, w: Float, h: Float, tint: Int) {
            val cx = w / 2f
            val topDotY = dpToPx(16f).toFloat()
            val glowR = dpToPx(8f).toFloat()
            haloPaint.shader = RadialGradient(
                cx,
                topDotY,
                glowR,
                Color.argb(95, Color.red(tint), Color.green(tint), Color.blue(tint)),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(cx, topDotY, glowR, haloPaint)

            accentPaint.color = tint
            canvas.drawCircle(cx, topDotY, dpToPx(4f).toFloat(), accentPaint)

            accentPaint.color = Color.argb(72, Color.red(tint), Color.green(tint), Color.blue(tint))
            val spineW = dpToPx(2.4f).toFloat()
            canvas.drawRoundRect(
                cx - spineW / 2f,
                h * 0.34f,
                cx + spineW / 2f,
                h * 0.66f,
                spineW / 2f,
                spineW / 2f,
                accentPaint,
            )

            accentPaint.color = if (UltronAudioService.isListeningForReal()) {
                Color.rgb(34, 197, 94)
            } else {
                Color.rgb(120, 122, 136)
            }
            canvas.drawCircle(cx, h - dpToPx(16f).toFloat(), dpToPx(3.2f).toFloat(), accentPaint)
        }

        private fun drawActivePillVertical(canvas: Canvas, w: Float, h: Float, tint: Int) {
            val cx = w / 2f
            drawExpressiveGlyph(canvas, cx, dpToPx(22f).toFloat(), tint)

            eqPaint.shader = LinearGradient(
                0f,
                h * 0.35f,
                w,
                h * 0.65f,
                tint,
                blendWithWhite(tint, 0.48f),
                Shader.TileMode.CLAMP,
            )
            val barH = dpToPx(2.8f).toFloat()
            val gap = dpToPx(6.5f).toFloat()
            val startY = h * 0.5f - gap * 1.5f
            for (i in 0 until 4) {
                val wave = abs(sin(animTime * 5.2f + i * 0.9f))
                val barW = dpToPx(8f + 15f * wave).toFloat().coerceAtMost(w - dpToPx(12f))
                val y = startY + i * gap
                canvas.drawRoundRect(
                    cx - barW / 2f,
                    y - barH / 2f,
                    cx + barW / 2f,
                    y + barH / 2f,
                    barH / 2f,
                    barH / 2f,
                    eqPaint,
                )
            }

            accentPaint.color = Color.argb(140, 235, 235, 245)
            canvas.drawCircle(cx, h - dpToPx(16f).toFloat(), dpToPx(3f).toFloat(), accentPaint)
        }

        private fun drawActivePill(canvas: Canvas, w: Float, h: Float, tint: Int) {
            val cy = h / 2f
            val orbCx = w - dpToPx(15f).toFloat()
            if (currentMode == IslandMode.MEDIA) {
                // Capa 22x22dp (radius 6dp) + espectro reativo uAudioLevel à esquerda; micro-orbe à direita
                val coverSize = dpToPx(22f).toFloat()
                val coverLeft = dpToPx(10f).toFloat()
                val coverTop = cy - coverSize / 2f
                val coverRect = RectF(coverLeft, coverTop, coverLeft + coverSize, coverTop + coverSize)
                primaryPillPaint.color = Color.argb(220, Color.red(tint), Color.green(tint), Color.blue(tint))
                canvas.drawRoundRect(coverRect, dpToPx(6f).toFloat(), dpToPx(6f).toFloat(), primaryPillPaint)
                drawActionButtonIcon(canvas, "play_pause", coverRect.centerX(), coverRect.centerY(), Color.WHITE)

                val eqStartX = coverRect.right + dpToPx(6f)
                drawMiniEqualizer(canvas, eqStartX, cy, tint)

                val textStart = eqStartX + dpToPx(22f)
                val maxTextW = (orbCx - dpToPx(14f) - textStart).coerceAtLeast(32f)
                val displayLabel = if (compactMediaShowAssistantStatus) {
                    "${activePersonaDisplayName()} · ${if (UltronAudioService.isListeningForReal()) "Pronto" else "Ativo"}"
                } else {
                    headline
                }
                titlePaint.textSize = spToPx(11.5f)
                val truncated = truncateText(displayLabel, titlePaint, maxTextW)
                val textY = cy - (titlePaint.descent() + titlePaint.ascent()) / 2f
                canvas.drawText(truncated, textStart, textY, titlePaint)
                drawInteractiveMicroOrb(canvas, orbCx, cy, accentColorArgb)
                return
            }

            val leftX = dpToPx(17f).toFloat()
            drawModeLeftGlyph(canvas, leftX, cy, tint)

            val textStart = dpToPx(34f).toFloat()
            val badgeText = modeBadgeLabel()
            val badgeW = tagTextPaint.measureText(badgeText) + dpToPx(10f)
            val rightReserved = when (currentMode) {
                IslandMode.LISTENING, IslandMode.SPEAKING -> dpToPx(48f)
                IslandMode.PROCESSING, IslandMode.TOOL -> dpToPx(42f)
                else -> dpToPx(32f)
            }
            val badgeRight = w - rightReserved
            val maxTextW = (badgeRight - textStart - dpToPx(6f)).coerceAtLeast(36f)
            titlePaint.textSize = spToPx(11.5f)
            val truncated = truncateText(headline, titlePaint, maxTextW)
            val textY = cy - (titlePaint.descent() + titlePaint.ascent()) / 2f
            canvas.drawText(truncated, textStart, textY, titlePaint)

            if (currentMode != IslandMode.DONE && maxTextW >= dpToPx(56f)) {
                val tagLeft = badgeRight - badgeW - dpToPx(2f)
                val tagH = dpToPx(15f).toFloat()
                tagRect.set(tagLeft, cy - tagH / 2f, tagLeft + badgeW, cy + tagH / 2f)
                tagBgPaint.color = Color.argb(36, Color.red(tint), Color.green(tint), Color.blue(tint))
                canvas.drawRoundRect(tagRect, tagH / 2f, tagH / 2f, tagBgPaint)
                tagTextPaint.color = blendWithWhite(tint, 0.35f)
                val ty = tagRect.centerY() - (tagTextPaint.descent() + tagTextPaint.ascent()) / 2f
                canvas.drawText(badgeText, tagLeft + dpToPx(5f), ty, tagTextPaint)
            }

            when (currentMode) {
                IslandMode.LISTENING, IslandMode.SPEAKING -> {
                    drawMiniEqualizer(canvas, orbCx - dpToPx(30f).toFloat(), cy, tint)
                }
                IslandMode.PROCESSING, IslandMode.TOOL -> {
                    drawMiniSpinner(canvas, orbCx - dpToPx(19f).toFloat(), cy, tint)
                }
                else -> Unit
            }
            drawInteractiveMicroOrb(canvas, orbCx, cy, accentColorArgb)
        }

        private fun drawExpandedCard(canvas: Canvas, w: Float, h: Float, tint: Int) {
            if (cardViewMode == IslandCardViewMode.SUMMARY) {
                drawSummaryExpandedCard(canvas, w, h, tint)
                return
            }
            if (currentMode == IslandMode.MEDIA) {
                drawMediaDualExpandedCard(canvas, w, h, tint)
                return
            }
            val headerY = dpToPx(25f).toFloat()
            drawModeLeftGlyph(canvas, dpToPx(24f).toFloat(), headerY, tint)

            val badgeText = modeBadgeLabel()
            val badgePadX = dpToPx(8f).toFloat()
            val badgeW = tagTextPaint.measureText(badgeText) + badgePadX * 2f
            val badgeH = dpToPx(17f).toFloat()
            val badgeRight = w - dpToPx(14f).toFloat()
            tagRect.set(badgeRight - badgeW, headerY - dpToPx(11f), badgeRight, headerY - dpToPx(11f) + badgeH)
            tagBgPaint.color = Color.argb(42, Color.red(tint), Color.green(tint), Color.blue(tint))
            canvas.drawRoundRect(tagRect, badgeH / 2f, badgeH / 2f, tagBgPaint)
            pillStrokePaint.color = Color.argb(120, Color.red(tint), Color.green(tint), Color.blue(tint))
            canvas.drawRoundRect(tagRect, badgeH / 2f, badgeH / 2f, pillStrokePaint)
            tagTextPaint.color = blendWithWhite(tint, 0.45f)
            val badgeTy = tagRect.centerY() - (tagTextPaint.descent() + tagTextPaint.ascent()) / 2f
            canvas.drawText(badgeText, tagRect.left + badgePadX, badgeTy, tagTextPaint)

            val textX = dpToPx(44f).toFloat()
            val maxTitleW = (tagRect.left - textX - dpToPx(8f)).coerceAtLeast(70f)
            val maxSubW = (w - textX - dpToPx(16f)).coerceAtLeast(90f)
            titlePaint.textSize = spToPx(13.2f)
            canvas.drawText(truncateText(headline, titlePaint, maxTitleW), textX, headerY - dpToPx(1f), titlePaint)
            canvas.drawText(truncateText(subtitle, subPaint, maxSubW), textX, headerY + dpToPx(15f), subPaint)

            if (currentMode == IslandMode.CONFIRM || cardViewMode == IslandCardViewMode.CONFIRM) {
                subPaint.color = blendWithWhite(tint, 0.4f)
                val hint = if (pendingConfirmRequiresBiometric) {
                    "Requer autenticação biométrica / PIN"
                } else {
                    "Ação aguardando sua confirmação"
                }
                canvas.drawText(truncateText(hint, subPaint, maxSubW), textX, headerY + dpToPx(31f), subPaint)
                subPaint.color = Color.rgb(160, 160, 170)
            }

            val buttons: List<Pair<String, String>> = when {
                currentMode == IslandMode.CONFIRM || cardViewMode == IslandCardViewMode.CONFIRM -> listOf(
                    "confirm_deny" to "Negar",
                    "confirm_approve" to "Aprovar",
                )
                currentMode == IslandMode.MEDIA -> listOf(
                    "prev" to "Ant",
                    "play_pause" to "Play",
                    "next" to "Prox",
                    "voice" to "Falar",
                )
                currentMode == IslandMode.SPEAKING -> listOf(
                    "stop_speak" to "Calar",
                    "copy_reply" to "Copiar",
                    "open" to "Abrir",
                )
                currentMode == IslandMode.LISTENING -> listOf(
                    "cancel_listen" to "Parar escuta",
                    "open" to "Abrir App",
                )
                currentMode == IslandMode.PROCESSING -> listOf(
                    "cancel_turn" to "Cancelar",
                    "open" to "Abrir App",
                )
                else -> {
                    val secondAction = when {
                        !UltronAudioService.isRunning -> "play_pause" to "Mídia"
                        UltronAudioService.userPaused -> "toggle_sentinel" to "Retomar"
                        else -> "toggle_sentinel" to "Parar voz"
                    }
                    listOf(
                        "voice" to "Falar",
                        secondAction,
                        "open" to "Abrir App",
                    )
                }
            }

            drawActionButtonsRow(canvas, w, h, tint, buttons)
        }

        private fun drawMediaDualExpandedCard(canvas: Canvas, w: Float, h: Float, tint: Int) {
            val padH = dpToPx(14f).toFloat()
            val topY = dpToPx(14f).toFloat()
            val coverSize = dpToPx(36f).toFloat()
            val coverRect = RectF(padH, topY, padH + coverSize, topY + coverSize)
            primaryPillPaint.color = Color.argb(215, Color.red(tint), Color.green(tint), Color.blue(tint))
            canvas.drawRoundRect(coverRect, dpToPx(8f).toFloat(), dpToPx(8f).toFloat(), primaryPillPaint)
            drawActionButtonIcon(canvas, "play_pause", coverRect.centerX(), coverRect.centerY(), Color.WHITE)

            // Controles de transporte compactos à direita da faixa superior
            val ctrlSize = dpToPx(28f).toFloat()
            val ctrlGap = dpToPx(6f).toFloat()
            val nextRect = RectF(w - padH - ctrlSize, topY + dpToPx(4f), w - padH, topY + dpToPx(4f) + ctrlSize)
            val playRect = RectF(nextRect.left - ctrlGap - ctrlSize, nextRect.top, nextRect.left - ctrlGap, nextRect.bottom)
            val prevRect = RectF(playRect.left - ctrlGap - ctrlSize, nextRect.top, playRect.left - ctrlGap, nextRect.bottom)
            listOf(
                Triple("prev", prevRect, false),
                Triple("play_pause", playRect, true),
                Triple("next", nextRect, false),
            ).forEach { (id, rect, primary) ->
                actionHits.add(ActionButtonHit(id, id, rect))
                val r = rect.height() / 2f
                if (primary) {
                    primaryPillPaint.color = accentColorArgb
                    canvas.drawRoundRect(rect, r, r, primaryPillPaint)
                    drawActionButtonIcon(canvas, id, rect.centerX(), rect.centerY(), Color.WHITE)
                } else {
                    canvas.drawRoundRect(rect, r, r, pillPaint)
                    canvas.drawRoundRect(rect, r, r, pillStrokePaint)
                    drawActionButtonIcon(canvas, id, rect.centerX(), rect.centerY(), Color.rgb(235, 235, 244))
                }
            }

            // Título truncado em 1 linha + subtítulo
            val textX = coverRect.right + dpToPx(10f)
            val maxTitleW = (prevRect.left - textX - dpToPx(8f)).coerceAtLeast(56f)
            titlePaint.textSize = spToPx(13f)
            canvas.drawText(truncateText(headline, titlePaint, maxTitleW), textX, topY + dpToPx(15f), titlePaint)
            canvas.drawText(truncateText(subtitle, subPaint, maxTitleW), textX, topY + dpToPx(31f), subPaint)

            // Barra de progresso seekável na faixa superior
            val barY = coverRect.bottom + dpToPx(12f)
            val barLeft = padH
            val barRight = w - padH
            val barH = dpToPx(4f).toFloat()
            val seekHitRect = RectF(barLeft, barY - dpToPx(10f), barRight, barY + dpToPx(10f))
            actionHits.add(ActionButtonHit("media_seek", "Progresso", seekHitRect))
            accentPaint.color = Color.argb(46, 191, 199, 206)
            canvas.drawRoundRect(barLeft, barY, barRight, barY + barH, barH / 2f, barH / 2f, accentPaint)
            val fillRight = barLeft + (barRight - barLeft) * mediaProgressFraction.coerceIn(0.05f, 1f)
            primaryPillPaint.color = tint
            canvas.drawRoundRect(barLeft, barY, fillRight, barY + barH, barH / 2f, barH / 2f, primaryPillPaint)

            // Separador 1px #BFC7CE (10%)
            val dividerY = barY + dpToPx(14f)
            accentPaint.color = Color.argb(26, 0xBF, 0xC7, 0xCE)
            canvas.drawRect(padH, dividerY, w - padH, dividerY + 1f, accentPaint)

            // Camada inferior: Ações rápidas (Voz, Nota .md, Telemetria, Shizuku) + Coleções com '+' por último
            val quickTop = dividerY + dpToPx(10f)
            val quickH = dpToPx(30f).toFloat()
            val quickGap = dpToPx(6f).toFloat()
            val quickItems = listOf(
                "voice" to "Voz",
                "quick_note" to "Nota .md",
                "open_telemetry" to "Telemetria",
                "open_shizuku" to "Shizuku",
            )
            val quickW = ((w - padH * 2f) - quickGap * (quickItems.size - 1)) / quickItems.size
            quickItems.forEachIndexed { idx, (id, label) ->
                val left = padH + idx * (quickW + quickGap)
                val rect = RectF(left, quickTop, left + quickW, quickTop + quickH)
                actionHits.add(ActionButtonHit(id, label, rect))
                val cr = dpToPx(9f).toFloat()
                if (idx == 0) {
                    primaryPillPaint.color = accentColorArgb
                    canvas.drawRoundRect(rect, cr, cr, primaryPillPaint)
                    buttonTextPaint.color = if (isLightColor(accentColorArgb)) Color.rgb(12, 14, 18) else Color.WHITE
                } else {
                    primaryPillPaint.color = Color.argb(153, 0x25, 0x2A, 0x30) // #252A30 60%
                    canvas.drawRoundRect(rect, cr, cr, primaryPillPaint)
                    pillStrokePaint.color = Color.argb(38, 0xBF, 0xC7, 0xCE)
                    canvas.drawRoundRect(rect, cr, cr, pillStrokePaint)
                    buttonTextPaint.color = Color.rgb(240, 242, 245)
                }
                val ty = rect.centerY() - (buttonTextPaint.descent() + buttonTextPaint.ascent()) / 2f
                canvas.drawText(label, rect.centerX(), ty, buttonTextPaint)
            }

            // Grid de coleções (gap 10dp, tiles 38x38dp, '+' sempre por último)
            val gridTop = quickTop + quickH + dpToPx(10f)
            val tileSize = dpToPx(38f).toFloat()
            val tileGap = dpToPx(10f).toFloat()
            val tileRadius = dpToPx(10f).toFloat()
            val addRect = RectF(padH, gridTop, padH + tileSize, gridTop + tileSize)
            actionHits.add(ActionButtonHit("open_collection", "Adicionar à coleção", addRect))
            primaryPillPaint.color = Color.argb(153, 0x25, 0x2A, 0x30) // #252A30 60%
            canvas.drawRoundRect(addRect, tileRadius, tileRadius, primaryPillPaint)
            pillStrokePaint.color = Color.argb(38, 0xBF, 0xC7, 0xCE) // #BFC7CE 15%
            pillStrokePaint.strokeWidth = 1f
            canvas.drawRoundRect(addRect, tileRadius, tileRadius, pillStrokePaint)
            pillStrokePaint.strokeWidth = dpToPx(0.8f).toFloat()

            // '+' centrado 18dp stroke 1.75dp #BFC7CE
            iconStrokePaint.color = Color.rgb(0xBF, 0xC7, 0xCE)
            iconStrokePaint.strokeWidth = dpToPx(1.75f).toFloat()
            val arm = dpToPx(9f).toFloat()
            val acx = addRect.centerX()
            val acy = addRect.centerY()
            canvas.drawLine(acx - arm, acy, acx + arm, acy, iconStrokePaint)
            canvas.drawLine(acx, acy - arm, acx, acy + arm, iconStrokePaint)

            // Indicador auxiliar ao lado do '+'
            subPaint.color = Color.argb(175, 0xBF, 0xC7, 0xCE)
            val hintY = addRect.centerY() - (subPaint.descent() + subPaint.ascent()) / 2f
            canvas.drawText("Coleção rápida (${tileGap.toInt()}px gap)", addRect.right + tileGap, hintY, subPaint)
            subPaint.color = Color.rgb(160, 160, 170)
        }

        private fun drawSummaryExpandedCard(canvas: Canvas, w: Float, h: Float, tint: Int) {
            val headerY = dpToPx(24f).toFloat()
            drawExpressiveGlyph(canvas, dpToPx(22f).toFloat(), headerY, tint)

            // Botão discreto de calibrar posição no canto superior direito do cartão
            val gearSize = dpToPx(24f).toFloat()
            val gearRect = RectF(w - dpToPx(14f) - gearSize, headerY - gearSize / 2f, w - dpToPx(14f).toFloat(), headerY + gearSize / 2f)
            actionHits.add(ActionButtonHit("calibrate", "Posição", gearRect))
            canvas.drawRoundRect(gearRect, gearSize / 2f, gearSize / 2f, pillPaint)
            canvas.drawRoundRect(gearRect, gearSize / 2f, gearSize / 2f, pillStrokePaint)
            drawActionButtonIcon(canvas, "calibrate", gearRect.centerX(), gearRect.centerY(), Color.rgb(220, 220, 232))

            val textX = dpToPx(42f).toFloat()
            val maxTitleW = (gearRect.left - textX - dpToPx(8f)).coerceAtLeast(80f)
            titlePaint.textSize = spToPx(12.8f)
            canvas.drawText(truncateText("${activePersonaDisplayName()} · $aiProviderLabel", titlePaint, maxTitleW), textX, headerY - dpToPx(1f), titlePaint)
            subPaint.color = blendWithWhite(tint, 0.35f)
            canvas.drawText(truncateText(pcStatusLabel, subPaint, maxTitleW), textX, headerY + dpToPx(14f), subPaint)
            subPaint.color = Color.rgb(188, 188, 200)

            // Prévia em até 2 linhas da última resposta
            val bodyW = w - dpToPx(32f).toFloat()
            val lines = wrapUpToTwoLines(lastResponseText, subPaint, bodyW)
            var ly = headerY + dpToPx(36f)
            for (line in lines) {
                canvas.drawText(line, dpToPx(16f).toFloat(), ly, subPaint)
                ly += dpToPx(15f)
            }
            subPaint.color = Color.rgb(160, 160, 170)

            val summaryButtons = if (UltronAudioService.isRunning) {
                val sentinelBtn = if (UltronAudioService.userPaused) {
                    "toggle_sentinel" to "Retomar"
                } else {
                    "toggle_sentinel" to "Parar voz"
                }
                listOf(
                    sentinelBtn,
                    "copy_reply" to "Copiar",
                    "undo" to "Desfazer",
                    "open" to "Chat",
                )
            } else {
                listOf(
                    "copy_reply" to "Copiar",
                    "undo" to "Desfazer",
                    "open" to "Chat",
                )
            }
            drawActionButtonsRow(
                canvas,
                w,
                h,
                tint,
                summaryButtons,
            )
        }

        private fun wrapUpToTwoLines(text: String, paint: Paint, maxW: Float): List<String> {
            val clean = text.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
            if (clean.isEmpty()) return listOf("Nenhuma resposta recente.")
            if (paint.measureText(clean) <= maxW) return listOf(clean)
            val words = clean.split(' ')
            val line1 = StringBuilder()
            var idx = 0
            while (idx < words.size) {
                val candidate = if (line1.isEmpty()) words[idx] else "$line1 ${words[idx]}"
                if (paint.measureText(candidate) > maxW) break
                if (line1.isNotEmpty()) line1.append(' ')
                line1.append(words[idx])
                idx++
            }
            if (idx == 0) {
                return listOf(truncateText(clean, paint, maxW))
            }
            val rest = words.drop(idx).joinToString(" ")
            return if (rest.isEmpty()) {
                listOf(line1.toString())
            } else {
                listOf(line1.toString(), truncateText(rest, paint, maxW))
            }
        }

        private fun drawActionButtonsRow(
            canvas: Canvas,
            w: Float,
            h: Float,
            tint: Int,
            buttons: List<Pair<String, String>>,
        ) {
            val btnTop = h - dpToPx(48f).toFloat()
            val btnBottom = h - dpToPx(12f).toFloat()
            val btnGap = dpToPx(7f).toFloat()
            val sidePad = dpToPx(14f).toFloat()

            val availW = w - sidePad * 2f - btnGap * (buttons.size - 1)
            val btnW = availW / buttons.size
            val btnCorner = (btnBottom - btnTop) / 2f

            buttons.forEachIndexed { idx, (id, label) ->
                val left = sidePad + idx * (btnW + btnGap)
                val rect = RectF(left, btnTop, left + btnW, btnBottom)
                actionHits.add(ActionButtonHit(id, label, rect))

                val isPrimary = id == "voice" ||
                    id == "stop_speak" ||
                    id == "confirm_approve" ||
                    (id == "toggle_sentinel" && UltronAudioService.userPaused)
                val isDanger = id == "confirm_deny" ||
                    id == "cancel_turn" ||
                    id == "cancel_listen" ||
                    (id == "toggle_sentinel" && !UltronAudioService.userPaused)
                val fgColor: Int
                if (isPrimary) {
                    primaryPillPaint.color = if (id == "confirm_approve") {
                        Color.rgb(34, 197, 94)
                    } else {
                        Color.argb(236, Color.red(tint), Color.green(tint), Color.blue(tint))
                    }
                    canvas.drawRoundRect(rect, btnCorner, btnCorner, primaryPillPaint)
                    val bgUsed = primaryPillPaint.color
                    fgColor = if (isLightColor(bgUsed)) Color.rgb(12, 12, 16) else Color.rgb(245, 245, 247)
                } else {
                    canvas.drawRoundRect(rect, btnCorner, btnCorner, pillPaint)
                    pillStrokePaint.color = if (isDanger) {
                        Color.argb(130, 239, 68, 68)
                    } else {
                        Color.argb(58, 255, 255, 255)
                    }
                    canvas.drawRoundRect(rect, btnCorner, btnCorner, pillStrokePaint)
                    fgColor = if (isDanger) Color.rgb(252, 165, 165) else Color.rgb(240, 240, 246)
                }

                buttonTextPaint.color = fgColor
                val iconGap = dpToPx(14f).toFloat()
                val textWidth = buttonTextPaint.measureText(label)
                val totalContentW = iconGap + textWidth
                val iconCx = rect.centerX() - totalContentW / 2f + dpToPx(5f)
                drawActionButtonIcon(canvas, id, iconCx, rect.centerY(), fgColor)
                val ty = rect.centerY() - (buttonTextPaint.descent() + buttonTextPaint.ascent()) / 2f
                canvas.drawText(label, iconCx + dpToPx(9f) + textWidth / 2f, ty, buttonTextPaint)
            }
        }

        private fun drawActionButtonIcon(canvas: Canvas, id: String, cx: Float, cy: Float, color: Int) {
            iconPaint.color = color
            iconStrokePaint.color = color
            val s = dpToPx(4.2f).toFloat()
            when (id) {
                "voice" -> {
                    canvas.drawRoundRect(cx - s * 0.42f, cy - s * 0.85f, cx + s * 0.42f, cy + s * 0.25f, s * 0.42f, s * 0.42f, iconPaint)
                    canvas.drawArc(cx - s * 0.72f, cy - s * 0.35f, cx + s * 0.72f, cy + s * 0.6f, 0f, 180f, false, iconStrokePaint)
                    canvas.drawLine(cx, cy + s * 0.6f, cx, cy + s * 0.95f, iconStrokePaint)
                }
                "cancel_listen", "toggle_sentinel" -> {
                    canvas.drawRoundRect(cx - s * 0.42f, cy - s * 0.85f, cx + s * 0.42f, cy + s * 0.25f, s * 0.42f, s * 0.42f, iconPaint)
                    canvas.drawArc(cx - s * 0.72f, cy - s * 0.35f, cx + s * 0.72f, cy + s * 0.6f, 0f, 180f, false, iconStrokePaint)
                    canvas.drawLine(cx, cy + s * 0.6f, cx, cy + s * 0.95f, iconStrokePaint)
                    if (id == "cancel_listen" || !UltronAudioService.userPaused) {
                        canvas.drawLine(cx - s * 0.75f, cy - s * 0.75f, cx + s * 0.75f, cy + s * 0.85f, iconStrokePaint)
                    }
                }
                "stop_speak", "cancel_turn" -> {
                    canvas.drawRoundRect(cx - s * 0.7f, cy - s * 0.7f, cx + s * 0.7f, cy + s * 0.7f, dpToPx(1.2f).toFloat(), dpToPx(1.2f).toFloat(), iconPaint)
                }
                "confirm_approve" -> {
                    iconPath.reset()
                    iconPath.moveTo(cx - s * 0.75f, cy + s * 0.05f)
                    iconPath.lineTo(cx - s * 0.15f, cy + s * 0.65f)
                    iconPath.lineTo(cx + s * 0.8f, cy - s * 0.55f)
                    canvas.drawPath(iconPath, iconStrokePaint)
                }
                "confirm_deny" -> {
                    canvas.drawLine(cx - s * 0.6f, cy - s * 0.6f, cx + s * 0.6f, cy + s * 0.6f, iconStrokePaint)
                    canvas.drawLine(cx + s * 0.6f, cy - s * 0.6f, cx - s * 0.6f, cy + s * 0.6f, iconStrokePaint)
                }
                "copy_reply" -> {
                    canvas.drawRoundRect(cx - s * 0.65f, cy - s * 0.35f, cx + s * 0.35f, cy + s * 0.75f, dpToPx(1.2f).toFloat(), dpToPx(1.2f).toFloat(), iconStrokePaint)
                    canvas.drawLine(cx - s * 0.2f, cy - s * 0.75f, cx + s * 0.7f, cy - s * 0.75f, iconStrokePaint)
                    canvas.drawLine(cx + s * 0.7f, cy - s * 0.75f, cx + s * 0.7f, cy + s * 0.3f, iconStrokePaint)
                }
                "undo" -> {
                    canvas.drawArc(cx - s * 0.75f, cy - s * 0.6f, cx + s * 0.75f, cy + s * 0.8f, 190f, 190f, false, iconStrokePaint)
                    canvas.drawLine(cx - s * 0.75f, cy - s * 0.15f, cx - s * 0.95f, cy - s * 0.65f, iconStrokePaint)
                    canvas.drawLine(cx - s * 0.75f, cy - s * 0.15f, cx - s * 0.25f, cy - s * 0.3f, iconStrokePaint)
                }
                "calibrate" -> {
                    canvas.drawCircle(cx, cy, s * 0.55f, iconStrokePaint)
                    canvas.drawCircle(cx, cy, s * 0.18f, iconPaint)
                }
                "play_pause" -> {
                    iconPath.reset()
                    iconPath.moveTo(cx - s * 0.55f, cy - s * 0.75f)
                    iconPath.lineTo(cx + s * 0.75f, cy)
                    iconPath.lineTo(cx - s * 0.55f, cy + s * 0.75f)
                    iconPath.close()
                    canvas.drawPath(iconPath, iconPaint)
                }
                "prev" -> {
                    canvas.drawRect(cx - s * 0.75f, cy - s * 0.65f, cx - s * 0.4f, cy + s * 0.65f, iconPaint)
                    iconPath.reset()
                    iconPath.moveTo(cx + s * 0.7f, cy - s * 0.7f)
                    iconPath.lineTo(cx - s * 0.25f, cy)
                    iconPath.lineTo(cx + s * 0.7f, cy + s * 0.7f)
                    iconPath.close()
                    canvas.drawPath(iconPath, iconPaint)
                }
                "next" -> {
                    iconPath.reset()
                    iconPath.moveTo(cx - s * 0.7f, cy - s * 0.7f)
                    iconPath.lineTo(cx + s * 0.25f, cy)
                    iconPath.lineTo(cx - s * 0.7f, cy + s * 0.7f)
                    iconPath.close()
                    canvas.drawPath(iconPath, iconPaint)
                    canvas.drawRect(cx + s * 0.4f, cy - s * 0.65f, cx + s * 0.75f, cy + s * 0.65f, iconPaint)
                }
                else -> {
                    canvas.drawLine(cx - s * 0.55f, cy + s * 0.55f, cx + s * 0.55f, cy - s * 0.55f, iconStrokePaint)
                    canvas.drawLine(cx - s * 0.1f, cy - s * 0.55f, cx + s * 0.55f, cy - s * 0.55f, iconStrokePaint)
                    canvas.drawLine(cx + s * 0.55f, cy - s * 0.55f, cx + s * 0.55f, cy + s * 0.1f, iconStrokePaint)
                }
            }
        }

        private fun drawModeLeftGlyph(canvas: Canvas, cx: Float, cy: Float, tint: Int) {
            when (currentMode) {
                IslandMode.DONE -> {
                    accentPaint.color = Color.argb(46, 34, 197, 94)
                    canvas.drawCircle(cx, cy, dpToPx(9.5f).toFloat(), accentPaint)
                    iconStrokePaint.color = Color.rgb(34, 197, 94)
                    val s = dpToPx(4.8f).toFloat()
                    iconPath.reset()
                    iconPath.moveTo(cx - s * 0.75f, cy + s * 0.05f)
                    iconPath.lineTo(cx - s * 0.15f, cy + s * 0.65f)
                    iconPath.lineTo(cx + s * 0.85f, cy - s * 0.55f)
                    canvas.drawPath(iconPath, iconStrokePaint)
                }
                IslandMode.CONFIRM -> {
                    val pulse = 1f + 0.15f * abs(sin(animTime * 4.8f))
                    accentPaint.color = Color.argb(65, Color.red(tint), Color.green(tint), Color.blue(tint))
                    canvas.drawCircle(cx, cy, dpToPx(9.5f) * pulse, accentPaint)
                    iconStrokePaint.color = blendWithWhite(tint, 0.3f)
                    val s = dpToPx(4.5f).toFloat()
                    // Escudo/cadeado
                    canvas.drawRoundRect(cx - s * 0.75f, cy - s * 0.15f, cx + s * 0.75f, cy + s * 0.85f, dpToPx(1.5f).toFloat(), dpToPx(1.5f).toFloat(), iconStrokePaint)
                    canvas.drawArc(cx - s * 0.48f, cy - s * 0.85f, cx + s * 0.48f, cy + s * 0.1f, 180f, 180f, false, iconStrokePaint)
                }
                IslandMode.TOOL -> {
                    accentPaint.color = Color.argb(40, Color.red(tint), Color.green(tint), Color.blue(tint))
                    canvas.drawCircle(cx, cy, dpToPx(9.5f).toFloat(), accentPaint)
                    iconStrokePaint.color = blendWithWhite(tint, 0.3f)
                    val s = dpToPx(4.4f).toFloat()
                    when (toolKind) {
                        "terminal", "shell", "code" -> {
                            canvas.drawLine(cx - s * 0.65f, cy - s * 0.45f, cx - s * 0.05f, cy, iconStrokePaint)
                            canvas.drawLine(cx - s * 0.05f, cy, cx - s * 0.65f, cy + s * 0.45f, iconStrokePaint)
                            canvas.drawLine(cx + s * 0.15f, cy + s * 0.45f, cx + s * 0.7f, cy + s * 0.45f, iconStrokePaint)
                        }
                        "calendar", "agenda", "reminder" -> {
                            canvas.drawRoundRect(cx - s * 0.7f, cy - s * 0.55f, cx + s * 0.7f, cy + s * 0.7f, dpToPx(1.5f).toFloat(), dpToPx(1.5f).toFloat(), iconStrokePaint)
                            canvas.drawLine(cx - s * 0.7f, cy - s * 0.1f, cx + s * 0.7f, cy - s * 0.1f, iconStrokePaint)
                        }
                        "pc", "desktop" -> {
                            canvas.drawRoundRect(cx - s * 0.8f, cy - s * 0.65f, cx + s * 0.8f, cy + s * 0.35f, dpToPx(1.4f).toFloat(), dpToPx(1.4f).toFloat(), iconStrokePaint)
                            canvas.drawLine(cx - s * 0.35f, cy + s * 0.7f, cx + s * 0.35f, cy + s * 0.7f, iconStrokePaint)
                        }
                        "file", "obsidian", "note" -> {
                            canvas.drawRoundRect(cx - s * 0.55f, cy - s * 0.75f, cx + s * 0.55f, cy + s * 0.75f, dpToPx(1.2f).toFloat(), dpToPx(1.2f).toFloat(), iconStrokePaint)
                            canvas.drawLine(cx - s * 0.25f, cy - s * 0.2f, cx + s * 0.25f, cy - s * 0.2f, iconStrokePaint)
                            canvas.drawLine(cx - s * 0.25f, cy + s * 0.2f, cx + s * 0.25f, cy + s * 0.2f, iconStrokePaint)
                        }
                        "call", "phone", "whatsapp" -> {
                            canvas.drawArc(cx - s * 0.7f, cy - s * 0.7f, cx + s * 0.7f, cy + s * 0.7f, 200f, 140f, false, iconStrokePaint)
                            canvas.drawCircle(cx, cy + s * 0.15f, s * 0.28f, iconStrokePaint)
                        }
                        else -> {
                            canvas.drawCircle(cx, cy, s * 0.55f, iconStrokePaint)
                            canvas.drawCircle(cx, cy, s * 0.2f, iconPaint)
                        }
                    }
                }
                else -> drawExpressiveGlyph(canvas, cx, cy, tint)
            }
        }

        private fun drawMiniSpinner(canvas: Canvas, cx: Float, cy: Float, tint: Int) {
            val r = dpToPx(6.2f).toFloat()
            toolArcRect.set(cx - r, cy - r, cx + r, cy + r)
            iconStrokePaint.color = Color.argb(55, 255, 255, 255)
            canvas.drawCircle(cx, cy, r, iconStrokePaint)
            iconStrokePaint.color = blendWithWhite(tint, 0.35f)
            val startAngle = (animTime * 280f) % 360f
            canvas.drawArc(toolArcRect, startAngle, 125f, false, iconStrokePaint)
        }

        private fun drawExpressiveGlyph(canvas: Canvas, cx: Float, cy: Float, tint: Int) {
            val energy = if (currentMode == IslandMode.LISTENING || currentMode == IslandMode.SPEAKING) smoothedRms else 0f
            val pulse = 1f + 0.14f * sin(animTime * 4.2f) + 0.22f * energy
            val haloR = dpToPx(12.5f).toFloat() * pulse
            haloPaint.shader = RadialGradient(
                cx,
                cy,
                haloR,
                Color.argb(115, Color.red(tint), Color.green(tint), Color.blue(tint)),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(cx, cy, haloR, haloPaint)

            accentPaint.color = Color.argb(85, Color.red(tint), Color.green(tint), Color.blue(tint))
            canvas.drawCircle(cx, cy, dpToPx(8.0f) * pulse, accentPaint)
            accentPaint.color = tint
            canvas.drawCircle(cx, cy, dpToPx(5.0f).toFloat(), accentPaint)
            accentPaint.color = Color.argb(210, 255, 255, 255)
            canvas.drawCircle(cx - dpToPx(1.2f), cy - dpToPx(1.2f), dpToPx(1.5f).toFloat(), accentPaint)
        }

        private fun drawMiniEqualizer(canvas: Canvas, startX: Float, cy: Float, tint: Int) {
            val barHMax = dpToPx(16f).toFloat()
            eqPaint.shader = LinearGradient(
                startX,
                cy - barHMax / 2f,
                startX,
                cy + barHMax / 2f,
                blendWithWhite(tint, 0.5f),
                tint,
                Shader.TileMode.CLAMP,
            )
            val barW = dpToPx(2.4f).toFloat()
            val gap = dpToPx(4.2f).toFloat()
            val liveLevel = if (currentMode == IslandMode.LISTENING || currentMode == IslandMode.SPEAKING) {
                (0.18f + smoothedRms * 0.82f).coerceIn(0.15f, 1.0f)
            } else {
                0.75f
            }
            for (i in 0 until 4) {
                val harmonic = abs(sin(animTime * 6.4f + i * 0.95f))
                val amp = (0.35f + 0.65f * harmonic) * liveLevel
                val barH = dpToPx(3.2f + 13.0f * amp).toFloat()
                val x = startX + i * gap
                canvas.drawRoundRect(
                    x,
                    cy - barH / 2f,
                    x + barW,
                    cy + barH / 2f,
                    barW / 2f,
                    barW / 2f,
                    eqPaint,
                )
            }
        }

        private fun truncateText(text: String, paint: Paint, maxWidth: Float): String {
            if (paint.measureText(text) <= maxWidth) return text
            var end = text.length
            while (end > 1 && paint.measureText(text.substring(0, end) + "...") > maxWidth) {
                end--
            }
            return if (end <= 1) text.take(1) else text.substring(0, end) + "..."
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    downTime = System.currentTimeMillis()
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    val dx = event.x - downX
                    val dy = event.y - downY
                    val elapsed = System.currentTimeMillis() - downTime

                    // Arrastar para o lado ou para cima:
                    // - No modo compacto de mídia, swipe horizontal alterna título da faixa vs status do assistente
                    // - Nos demais estados, silencia e recolhe sem matar o processo em 2º plano
                    val horizontalSwipe = abs(dx) > touchSlop * 2f && abs(dx) > abs(dy)
                    val upSwipe = dy < -touchSlop * 2f && abs(dy) > abs(dx)
                    if (horizontalSwipe && !isExpanded && currentMode == IslandMode.MEDIA) {
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        compactMediaShowAssistantStatus = !compactMediaShowAssistantStatus
                        invalidate()
                        return true
                    }
                    if (horizontalSwipe || upSwipe) {
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        if (currentMode == IslandMode.SPEAKING) {
                            triggerStopSpeaking()
                            return true
                        }
                        if (currentMode == IslandMode.LISTENING) {
                            triggerCancelListening()
                            return true
                        }
                        if (currentMode == IslandMode.PROCESSING) {
                            triggerCancelTurn()
                            return true
                        }
                        if (isExpanded && currentMode != IslandMode.CONFIRM) {
                            cardViewMode = IslandCardViewMode.DEFAULT
                            morphToTarget(expanded = false)
                        } else if (currentMode == IslandMode.NOTIFICATION ||
                            currentMode == IslandMode.CHARGING ||
                            currentMode == IslandMode.DONE
                        ) {
                            mainHandler.removeCallbacks(autoResetRunnable)
                            mainHandler.post(autoResetRunnable)
                        }
                        return true
                    }

                    if (hypot(dx.toDouble(), dy.toDouble()) <= touchSlop * 2f) {
                        if (elapsed >= 480L) {
                            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            cardViewMode = IslandCardViewMode.SUMMARY
                            morphToTarget(expanded = true, autoCollapseMs = 11000L)
                            return true
                        }
                        if (isExpanded) {
                            val hit = actionHits.firstOrNull { it.rect.contains(event.x, event.y) }
                            if (hit != null) {
                                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                when (hit.id) {
                                    "voice" -> triggerVoiceAction()
                                    "quick_note", "open_telemetry", "open_shizuku" -> {
                                        cardViewMode = IslandCardViewMode.DEFAULT
                                        morphToTarget(expanded = false)
                                        launchMainActivity(
                                            voiceTrigger = false,
                                            requireUnlock = isSessionLocked,
                                            quickAction = hit.id,
                                        )
                                    }
                                    "open_collection" -> {
                                        cardViewMode = IslandCardViewMode.DEFAULT
                                        morphToTarget(expanded = false)
                                        launchMainActivity(voiceTrigger = false, requireUnlock = isSessionLocked)
                                    }
                                    "media_seek" -> {
                                        val frac = ((event.x - hit.rect.left) / hit.rect.width().coerceAtLeast(1f)).coerceIn(0f, 1f)
                                        mediaProgressFraction = frac
                                        invalidate()
                                    }
                                    "stop_speak" -> triggerStopSpeaking()
                                    "cancel_listen" -> triggerCancelListening()
                                    "cancel_turn" -> triggerCancelTurn()
                                    "toggle_sentinel" -> triggerToggleSentinelPause()
                                    "copy_reply" -> copyLastReplyToClipboard()
                                    "undo" -> {
                                        cardViewMode = IslandCardViewMode.DEFAULT
                                        morphToTarget(expanded = false)
                                        MainActivity.notifyIslandQuickAction("undo")
                                    }
                                    "calibrate" -> {
                                        cardViewMode = IslandCardViewMode.DEFAULT
                                        morphToTarget(expanded = false)
                                        enterConfigMode()
                                    }
                                    "confirm_approve" -> triggerConfirmAction(true)
                                    "confirm_deny" -> triggerConfirmAction(false)
                                    "prev" -> dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                                    "play_pause" -> dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                                    "next" -> dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
                                    "open" -> {
                                        cardViewMode = IslandCardViewMode.DEFAULT
                                        morphToTarget(expanded = false)
                                        launchMainActivity(voiceTrigger = false, requireUnlock = isSessionLocked)
                                    }
                                }
                                return true
                            }
                            if (currentMode != IslandMode.CONFIRM) {
                                cardViewMode = IslandCardViewMode.DEFAULT
                                morphToTarget(expanded = false)
                            }
                            return true
                        } else {
                            // Micro-orbe interativo à direita:
                            // - 1 toque: escuta / barge-in
                            // - 2 toques: pause/resume mídia ou hard-stop TTS
                            val orbHit = actionHits.firstOrNull {
                                it.id == "micro_orb" && it.rect.contains(event.x, event.y)
                            }
                            if (orbHit != null) {
                                val now = System.currentTimeMillis()
                                val pending = pendingOrbSingleTapRunnable
                                if (pending != null && now - lastOrbTapAtMs <= 240L) {
                                    mainHandler.removeCallbacks(pending)
                                    pendingOrbSingleTapRunnable = null
                                    lastOrbTapAtMs = 0L
                                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                    when (currentMode) {
                                        IslandMode.SPEAKING -> triggerStopSpeaking()
                                        IslandMode.LISTENING -> triggerCancelListening()
                                        else -> dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                                    }
                                } else {
                                    lastOrbTapAtMs = now
                                    val r = Runnable {
                                        pendingOrbSingleTapRunnable = null
                                        triggerVoiceAction()
                                    }
                                    pendingOrbSingleTapRunnable = r
                                    mainHandler.postDelayed(r, 230L)
                                }
                                return true
                            }

                            // Toque curto contextual:
                            // - SPEAKING -> barge-in / silenciar fala
                            // - IDLE / DONE -> ativar microfone imediatamente
                            // - Demais estados -> expandir cartão
                            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            when (currentMode) {
                                IslandMode.SPEAKING -> triggerStopSpeaking()
                                IslandMode.IDLE, IslandMode.DONE -> triggerVoiceAction()
                                IslandMode.LISTENING -> {
                                    cardViewMode = IslandCardViewMode.DEFAULT
                                    morphToTarget(expanded = true, autoCollapseMs = 0L)
                                }
                                else -> {
                                    cardViewMode = if (currentMode == IslandMode.CONFIRM) {
                                        IslandCardViewMode.CONFIRM
                                    } else {
                                        IslandCardViewMode.DEFAULT
                                    }
                                    morphToTarget(expanded = true)
                                }
                            }
                            return true
                        }
                    }
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }
}
