package com.viniciusnpaula.ultron_smart_island.service

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import com.viniciusnpaula.ultron_smart_island.model.MediaActivity
import com.viniciusnpaula.ultron_smart_island.model.SmartIslandStateStore
import com.viniciusnpaula.ultron_smart_island.ui.IslandDesignTokens
import com.viniciusnpaula.ultron_smart_island.ui.MediaPaletteExtractor

/**
 * Conecta-se às sessões ativas de mídia via MediaSessionManager, extrai metadados,
 * dispositivo de saída ativo, ações customizadas e paleta com cache fora da main thread.
 */
object MediaSessionTracker {

    private val mainHandler = Handler(Looper.getMainLooper())

    private var appContext: Context? = null
    private var sessionManager: MediaSessionManager? = null
    private var listenerComponent: ComponentName? = null
    private var activeController: MediaController? = null
    private var activeCustomAction: PlaybackState.CustomAction? = null
    private var lastArtHash: Int = 0
    private var lastDominantColor: Int = IslandDesignTokens.PERSONA_JARVIS
    private var lastSecondaryColor: Int = IslandDesignTokens.PERSONA_JARVIS
    private var started = false

    private val controllerCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            publishFromController(activeController)
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            publishFromController(activeController)
        }

        override fun onSessionDestroyed() {
            activeController = null
            activeCustomAction = null
            SmartIslandStateStore.updateMedia(null)
            refreshSessions()
        }
    }

    private val sessionsChangedListener =
        MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            bindBestController(controllers.orEmpty())
        }

    fun start(context: Context) {
        if (started) return
        val appCtx = context.applicationContext
        appContext = appCtx
        val mgr = appCtx.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
            ?: return
        val comp = ComponentName(appCtx, SmartIslandNotificationService::class.java)
        sessionManager = mgr
        listenerComponent = comp
        try {
            mgr.addOnActiveSessionsChangedListener(sessionsChangedListener, comp, mainHandler)
            started = true
            refreshSessions()
        } catch (_: SecurityException) {
            started = false
        } catch (_: Throwable) {
            started = false
        }
    }

    fun stop() {
        started = false
        try {
            sessionManager?.removeOnActiveSessionsChangedListener(sessionsChangedListener)
        } catch (_: Throwable) {
        }
        try {
            activeController?.unregisterCallback(controllerCallback)
        } catch (_: Throwable) {
        }
        activeController = null
        activeCustomAction = null
        sessionManager = null
        listenerComponent = null
        SmartIslandStateStore.updateMedia(null)
    }

    fun skipToPrevious() {
        try {
            activeController?.transportControls?.skipToPrevious()
        } catch (_: Throwable) {
        }
    }

    fun togglePlayPause() {
        val ctrl = activeController ?: return
        val playing = ctrl.playbackState?.state == PlaybackState.STATE_PLAYING
        try {
            if (playing) {
                ctrl.transportControls.pause()
            } else {
                ctrl.transportControls.play()
            }
        } catch (_: Throwable) {
        }
    }

    fun skipToNext() {
        try {
            activeController?.transportControls?.skipToNext()
        } catch (_: Throwable) {
        }
    }

    fun seekTo(positionMs: Long) {
        try {
            activeController?.transportControls?.seekTo(positionMs.coerceAtLeast(0L))
        } catch (_: Throwable) {
        }
    }

    fun triggerPrimaryCustomAction() {
        val action = activeCustomAction ?: return
        try {
            activeController?.transportControls?.sendCustomAction(action, action.extras)
        } catch (_: Throwable) {
        }
    }

    fun openAudioOutputSwitcher(context: Context) {
        try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            am.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                AudioManager.ADJUST_SAME,
                AudioManager.FLAG_SHOW_UI,
            )
        } catch (_: Throwable) {
        }
    }

    fun resolveAudioOutputLabel(context: Context?): String {
        val ctx = context ?: appContext ?: return "Alto-falante"
        return try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                ?: return "Alto-falante"
            val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            val bt = outputs.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER ||
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
            }
            if (bt != null) {
                return bt.productName?.toString()?.trim()?.ifBlank { "Bluetooth" } ?: "Bluetooth"
            }
            val wired = outputs.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET
            }
            if (wired != null) {
                return wired.productName?.toString()?.trim()?.ifBlank { "Fone com fio" }
                    ?: "Fone com fio"
            }
            "Alto-falante"
        } catch (_: Throwable) {
            "Alto-falante"
        }
    }

    private fun refreshSessions() {
        val mgr = sessionManager ?: return
        val comp = listenerComponent ?: return
        try {
            bindBestController(mgr.getActiveSessions(comp))
        } catch (_: Throwable) {
        }
    }

    private fun bindBestController(controllers: List<MediaController>) {
        val chosen = controllers.firstOrNull {
            it.playbackState?.state == PlaybackState.STATE_PLAYING
        } ?: controllers.firstOrNull { ctrl ->
            val title = ctrl.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
            !title.isNullOrBlank()
        } ?: controllers.firstOrNull()

        if (chosen?.sessionToken != activeController?.sessionToken) {
            try {
                activeController?.unregisterCallback(controllerCallback)
            } catch (_: Throwable) {
            }
            activeController = chosen
            if (chosen != null) {
                try {
                    chosen.registerCallback(controllerCallback, mainHandler)
                } catch (_: Throwable) {
                }
            }
        }
        publishFromController(chosen)
    }

    private fun publishFromController(controller: MediaController?) {
        if (controller == null) {
            activeCustomAction = null
            SmartIslandStateStore.updateMedia(null)
            return
        }
        val state = controller.playbackState
        val stateCode = state?.state ?: PlaybackState.STATE_NONE
        if (stateCode == PlaybackState.STATE_NONE || stateCode == PlaybackState.STATE_STOPPED) {
            activeCustomAction = null
            SmartIslandStateStore.updateMedia(null)
            return
        }

        val meta = controller.metadata
        val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim().orEmpty()
        val artist = (meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)).orEmpty().trim()
        if (title.isEmpty()) {
            activeCustomAction = null
            SmartIslandStateStore.updateMedia(null)
            return
        }

        val customList = state?.customActions.orEmpty()
        val pickedCustom = customList.firstOrNull { act ->
            val name = act.name?.toString()?.lowercase().orEmpty()
            name.contains("like") || name.contains("fav") || name.contains("curtir") ||
                name.contains("heart") || name.contains("save")
        } ?: customList.firstOrNull()
        activeCustomAction = pickedCustom

        val rawArt = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
        val scaledArt = scaleBitmap(rawArt, maxPx = 128)
        val durationMs = (meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L).coerceAtLeast(0L)
        val positionMs = (state?.position ?: 0L).coerceAtLeast(0L)
        val isPlaying = stateCode == PlaybackState.STATE_PLAYING
        val outputLabel = resolveAudioOutputLabel(appContext)
        val artHash = if (scaledArt != null) {
            scaledArt.width * 31 + scaledArt.height + title.hashCode()
        } else {
            0
        }
        val cacheKey = "${controller.packageName}|$title|$artHash"
        MediaPaletteExtractor.getCached(cacheKey)?.let { cached ->
            lastDominantColor = cached.primary
            lastSecondaryColor = cached.lightAccent
        }

        val activity = MediaActivity(
            packageName = controller.packageName,
            title = title,
            artist = artist.ifBlank { "Reprodução ativa" },
            albumArt = scaledArt,
            dominantColor = lastDominantColor,
            secondaryColor = lastSecondaryColor,
            isPlaying = isPlaying,
            positionMs = positionMs,
            durationMs = durationMs,
            positionUpdatedAtMs = System.currentTimeMillis(),
            customActionLabel = pickedCustom?.name?.toString()?.trim()?.take(18),
            outputDeviceName = outputLabel,
        )
        SmartIslandStateStore.updateMedia(activity)

        if (scaledArt != null && artHash != lastArtHash) {
            lastArtHash = artHash
            MediaPaletteExtractor.extractAsync(
                art = scaledArt,
                cacheKey = cacheKey,
                fallback = Color.rgb(56, 189, 248),
            ) { palette ->
                lastDominantColor = palette.primary
                lastSecondaryColor = palette.lightAccent
                val current = SmartIslandStateStore.currentSnapshot.media ?: return@extractAsync
                if (current.packageName == controller.packageName && current.title == title) {
                    SmartIslandStateStore.updateMedia(
                        current.copy(
                            dominantColor = palette.primary,
                            secondaryColor = palette.lightAccent,
                        ),
                    )
                }
            }
        }
    }

    private fun scaleBitmap(source: Bitmap?, maxPx: Int): Bitmap? {
        if (source == null || source.isRecycled) return null
        if (source.width <= maxPx && source.height <= maxPx) return source
        val ratio = minOf(maxPx.toFloat() / source.width, maxPx.toFloat() / source.height)
        val w = (source.width * ratio).toInt().coerceAtLeast(1)
        val h = (source.height * ratio).toInt().coerceAtLeast(1)
        return try {
            Bitmap.createScaledBitmap(source, w, h, true)
        } catch (_: Throwable) {
            source
        }
    }
}
