package com.viniciusnpaula.ultron_smart_island.service

import android.accessibilityservice.AccessibilityService
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import com.viniciusnpaula.ultron_smart_island.MainActivity
import com.viniciusnpaula.ultron_smart_island.R
import com.viniciusnpaula.ultron_smart_island.bridge.SignatureVerifier
import com.viniciusnpaula.ultron_smart_island.data.DraftReplyStore
import com.viniciusnpaula.ultron_smart_island.data.IslandClipboardShelf
import com.viniciusnpaula.ultron_smart_island.model.ActivityKind
import com.viniciusnpaula.ultron_smart_island.model.CompanionSide
import com.viniciusnpaula.ultron_smart_island.model.CutoutPosition
import com.viniciusnpaula.ultron_smart_island.model.GestureActionEngine
import com.viniciusnpaula.ultron_smart_island.model.GestureDirection
import com.viniciusnpaula.ultron_smart_island.model.GestureOutcome
import com.viniciusnpaula.ultron_smart_island.model.IslandMode
import com.viniciusnpaula.ultron_smart_island.model.IslandPriorityQueue
import com.viniciusnpaula.ultron_smart_island.model.IslandSnapshot
import com.viniciusnpaula.ultron_smart_island.model.IslandStyle
import com.viniciusnpaula.ultron_smart_island.model.IslandThemePreset
import com.viniciusnpaula.ultron_smart_island.model.IslandTimerEngine
import com.viniciusnpaula.ultron_smart_island.model.LandscapeMode
import com.viniciusnpaula.ultron_smart_island.model.MediaActivity
import com.viniciusnpaula.ultron_smart_island.model.NotificationActivity
import com.viniciusnpaula.ultron_smart_island.model.SmartIslandConfig
import com.viniciusnpaula.ultron_smart_island.model.SmartIslandConfigStore
import com.viniciusnpaula.ultron_smart_island.model.SmartIslandStateStore
import com.viniciusnpaula.ultron_smart_island.model.SpringProfile
import com.viniciusnpaula.ultron_smart_island.ui.AppIconCache
import com.viniciusnpaula.ultron_smart_island.ui.ChargingRingView
import com.viniciusnpaula.ultron_smart_island.ui.CollectionGridHelper
import com.viniciusnpaula.ultron_smart_island.ui.IslandBackgroundDrawable
import com.viniciusnpaula.ultron_smart_island.ui.IslandDesignTokens
import com.viniciusnpaula.ultron_smart_island.ui.LedMatrixTickView
import com.viniciusnpaula.ultron_smart_island.ui.LiquidChargeBarView
import com.viniciusnpaula.ultron_smart_island.ui.MicroOrbView
import com.viniciusnpaula.ultron_smart_island.ui.PersonaConstellationView
import com.viniciusnpaula.ultron_smart_island.ui.UnlockScanView
import com.viniciusnpaula.ultron_smart_island.ui.WavySeekBarView
import java.util.Locale

/**
 * Controlador visual v2.1.0 da Smart Island:
 * - Linguagem OLED Obsidian + Ambient Glow + camuflagem orgânica do U-cutout via IslandBackgroundDrawable
 * - Ícones full-color em cache LRU (AppIconCache) + extração de paleta (MediaPaletteExtractor)
 * - Micro-telemetria viva no estado minimizado (capa, 5 barras, anel/matriz de energia, bolha dupla)
 * - Card de mídia em 3 faixas ergonômicas com WavySeekBarView, Output Chip e Constelação U.L.T.R.O.N.
 * - Morphing elástico com SpringAnimation por orientação + preservação determinística de FLAG_NOT_TOUCHABLE
 */
class SmartIslandOverlayController(
    private val context: Context,
    private val useAccessibilityOverlay: Boolean,
    private val onGlobalAction: ((Int) -> Unit)? = null,
) {
    private val windowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val keyguardManager =
        context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private val islandBackground = IslandBackgroundDrawable()
    private val pausedArtFilter = ColorMatrixColorFilter(
        ColorMatrix().apply { setSaturation(0.55f) },
    )

    private var rootFrame: FrameLayout? = null
    private var rootContainer: LinearLayout? = null
    private var unlockScanView: UnlockScanView? = null

    private var mediaTopStripView: LinearLayout? = null
    private var mediaTopAppIcon: ImageView? = null
    private var mediaTopAppName: TextView? = null
    private var personaConstellation: PersonaConstellationView? = null
    private var audioOutputChip: TextView? = null

    private var headerRowView: LinearLayout? = null
    private var companionLeftView: View? = null
    private var dotView: View? = null
    private var chargingRingView: ChargingRingView? = null
    private var micMutedBadge: ImageView? = null
    private var privacyDotView: View? = null
    private var leadingThumbFrame: FrameLayout? = null
    private var leadingThumbView: ImageView? = null
    private var thumbAppBadgeView: ImageView? = null
    private var textsColView: LinearLayout? = null
    private var titleView: TextView? = null
    private var subtitleView: TextView? = null
    private var notifGroupBadge: TextView? = null
    private var ledMatrixTickView: LedMatrixTickView? = null
    private var leftWaveformView: MiniWaveformView? = null
    private var waveformView: MiniWaveformView? = null
    private var microOrbView: MicroOrbView? = null
    private var companionRightView: View? = null
    private var dragPreviewBanner: TextView? = null

    private var mediaProgressContainer: LinearLayout? = null
    private var mediaTopTransportRow: LinearLayout? = null
    private var mediaDualDividerView: View? = null
    private var mediaDualBottomBox: LinearLayout? = null
    private var mediaQuickActionsRow: LinearLayout? = null
    private var mediaCollectionsGrid: LinearLayout? = null
    private var mediaLyricsText: TextView? = null
    private var wavySeekBar: WavySeekBarView? = null
    private var mediaElapsedText: TextView? = null
    private var mediaDurationText: TextView? = null

    private var chargingExpandedBox: LinearLayout? = null
    private var liquidChargeBar: LiquidChargeBarView? = null
    private var chargingWattsText: TextView? = null

    private var launcherContainer: LinearLayout? = null
    private var quickPanelContainer: LinearLayout? = null
    private var replyContainer: LinearLayout? = null
    private var replyEditText: EditText? = null
    private var actionsRow: LinearLayout? = null

    private var compactMediaShowAssistantStatus: Boolean = false

    private var springX: SpringAnimation? = null
    private var springY: SpringAnimation? = null
    private var springScaleX: SpringAnimation? = null
    private var springScaleY: SpringAnimation? = null
    private var breathingAnimator: ObjectAnimator? = null

    private var attached = false
    private var expanded = false
    private var lastRenderedExpanded = false
    private var launcherMode = false
    private var quickPanelMode = false
    private var inlineReplyMode = false
    private var activeLyrics: ParsedLyrics? = null
    private var lastLyricsKey = ""
    private var bindingDraftText = false
    private var activeDraftKey = ""
    private var screenInteractive = true
    private var hiddenByIdleTimer = false
    private var hiddenTemporarily = false
    private var autoHiddenInExcludedApp = false
    private var isSeekingMedia = false
    private var hardStopping = false
    private var lastNotificationTimestamp = 0L
    private var lastSystemEventTimestamp = 0L

    private var downRawX = 0f
    private var downRawY = 0f
    private var longPressFired = false
    private var isDragging = false

    private var config: SmartIslandConfig = SmartIslandConfigStore.load(context)
    private var currentSnapshot: IslandSnapshot = SmartIslandStateStore.currentSnapshot

    private val longPressRunnable = Runnable {
        if (!inlineReplyMode && isDragging) {
            longPressFired = true
            isDragging = false
            dragPreviewBanner?.visibility = View.GONE
            snapBackSpring()
            handleGestureDirection(GestureDirection.LONG_PRESS)
        }
    }

    private val autoShowResetRunnable = Runnable {
        if (!expanded &&
            !inlineReplyMode &&
            currentSnapshot.resolved.primary == ActivityKind.NOTIFICATION
        ) {
            SmartIslandStateStore.clearNotification()
        }
    }

    private val systemEventClearRunnable = Runnable {
        SmartIslandStateStore.clearSystemEvent()
    }

    private val hardStopCollapseRunnable = Runnable {
        hardStopping = false
        expanded = false
        launcherMode = false
        SmartIslandStateStore.resetToIdle()
        refreshLayoutAndRender()
    }

    private val idleHideRunnable = Runnable {
        if (!expanded &&
            !launcherMode &&
            !inlineReplyMode &&
            !hardStopping &&
            currentSnapshot.resolved.primary == ActivityKind.NONE &&
            config.privacyAndVisibility.hideWhenIdle
        ) {
            hiddenByIdleTimer = true
            rootFrame?.visibility = View.GONE
            stopStandbyBreathing()
            waveformView?.update(Color.GRAY, false)
        }
    }

    private val unhideTempRunnable = Runnable {
        if (hiddenTemporarily) {
            hiddenTemporarily = false
            refreshLayoutAndRender()
        }
    }

    private val mediaTickRunnable = object : Runnable {
        override fun run() {
            if (!attached || !screenInteractive || !expanded) return
            val media = currentSnapshot.media ?: return
            if (currentSnapshot.resolved.primary != ActivityKind.MEDIA || !media.isPlaying) return
            if (!isSeekingMedia) {
                updateMediaProgressViews(media.estimatedPositionMs(), media.durationMs, media)
            }
            mainHandler.postDelayed(this, 1000L)
        }
    }

    private val timerTickRunnable = object : Runnable {
        override fun run() {
            if (!attached || !screenInteractive) return
            val timer = currentSnapshot.timer ?: return
            if (!timer.isRunning) return
            val remaining = timer.effectiveRemainingMs()
            if (remaining <= 0L) {
                rootFrame?.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                SmartIslandStateStore.clearTimer()
                SmartIslandStateStore.updateSystemEvent(
                    "Timer concluído",
                    timer.label,
                    IslandDesignTokens.POWER_CHARGING,
                )
                return
            }
            refreshLayoutAndRender()
        }
    }

    private val snapshotListener: (IslandSnapshot) -> Unit = { snapshot ->
        mainHandler.post {
            val prevPrimary = currentSnapshot.resolved.primary
            currentSnapshot = snapshot
            hiddenByIdleTimer = false

            val sysEvt = snapshot.systemEvent
            if (sysEvt != null && sysEvt.timestampMs != lastSystemEventTimestamp) {
                lastSystemEventTimestamp = sysEvt.timestampMs
                hiddenTemporarily = false
                mainHandler.removeCallbacks(systemEventClearRunnable)
                mainHandler.postDelayed(systemEventClearRunnable, 3500L)
            }

            val notif = snapshot.notification
            if (snapshot.resolved.primary == ActivityKind.NOTIFICATION &&
                notif != null &&
                notif.timestampMs != lastNotificationTimestamp
            ) {
                lastNotificationTimestamp = notif.timestampMs
                hiddenTemporarily = false
                if (config.appearance.autoShowOnNotification && !inlineReplyMode) {
                    expanded = false
                    launcherMode = false
                    mainHandler.removeCallbacks(autoShowResetRunnable)
                    mainHandler.postDelayed(
                        autoShowResetRunnable,
                        config.appearance.autoShowDurationMs.coerceIn(1000L, 15000L),
                    )
                }
            } else if (snapshot.resolved.primary != ActivityKind.NOTIFICATION &&
                prevPrimary == ActivityKind.NOTIFICATION
            ) {
                mainHandler.removeCallbacks(autoShowResetRunnable)
                if (inlineReplyMode) {
                    exitInlineReplyMode(hideKeyboard = true)
                }
            }

            val media = snapshot.media
            if (config.tools.lyricsEnabled && media != null && media.title.isNotBlank()) {
                val trackKey = "${media.title.trim().lowercase()}|${media.artist.trim().lowercase()}"
                if (trackKey != lastLyricsKey) {
                    lastLyricsKey = trackKey
                    activeLyrics = null
                    LrclibLyricsClient.fetchAsync(media.title, media.artist, media.durationMs) { parsed ->
                        mainHandler.post {
                            if (lastLyricsKey == trackKey) {
                                activeLyrics = parsed
                                refreshLayoutAndRender()
                            }
                        }
                    }
                }
            } else {
                lastLyricsKey = ""
                activeLyrics = null
            }

            refreshLayoutAndRender()
        }
    }

    fun attach() {
        mainHandler.post {
            if (attached) return@post
            config = SmartIslandConfigStore.load(context)
            buildViews()
            val lp = buildLayoutParams(nonTouchable = false)
            try {
                windowManager.addView(rootFrame, lp)
                attached = true
                initSprings()
                SmartIslandStateStore.addSnapshotListener(snapshotListener)
                refreshLayoutAndRender()
            } catch (_: Throwable) {
                rootFrame = null
                rootContainer = null
                attached = false
            }
        }
    }

    fun detach() {
        mainHandler.post {
            mainHandler.removeCallbacks(longPressRunnable)
            mainHandler.removeCallbacks(autoShowResetRunnable)
            mainHandler.removeCallbacks(systemEventClearRunnable)
            mainHandler.removeCallbacks(hardStopCollapseRunnable)
            mainHandler.removeCallbacks(idleHideRunnable)
            mainHandler.removeCallbacks(unhideTempRunnable)
            mainHandler.removeCallbacks(mediaTickRunnable)
            mainHandler.removeCallbacks(timerTickRunnable)
            stopStandbyBreathing()
            unlockScanView?.cancelScan()
            springX?.cancel()
            springY?.cancel()
            springScaleX?.cancel()
            springScaleY?.cancel()
            if (inlineReplyMode) {
                hideSoftKeyboard()
                inlineReplyMode = false
            }
            SmartIslandStateStore.removeSnapshotListener(snapshotListener)
            val frame = rootFrame
            if (attached && frame != null) {
                try {
                    windowManager.removeViewImmediate(frame)
                } catch (_: Throwable) {
                }
            }
            rootFrame = null
            rootContainer = null
            unlockScanView = null
            mediaTopStripView = null
            mediaTopAppIcon = null
            mediaTopAppName = null
            personaConstellation = null
            audioOutputChip = null
            headerRowView = null
            companionLeftView = null
            dotView = null
            chargingRingView = null
            micMutedBadge = null
            privacyDotView = null
            leadingThumbFrame = null
            leadingThumbView = null
            thumbAppBadgeView = null
            textsColView = null
            titleView = null
            subtitleView = null
            notifGroupBadge = null
            ledMatrixTickView = null
            leftWaveformView = null
            waveformView = null
            microOrbView = null
            companionRightView = null
            dragPreviewBanner = null
            mediaProgressContainer = null
            mediaTopTransportRow = null
            mediaDualDividerView = null
            mediaDualBottomBox = null
            mediaQuickActionsRow = null
            mediaCollectionsGrid = null
            mediaLyricsText = null
            wavySeekBar = null
            mediaElapsedText = null
            mediaDurationText = null
            chargingExpandedBox = null
            liquidChargeBar = null
            chargingWattsText = null
            launcherContainer = null
            quickPanelContainer = null
            replyContainer = null
            replyEditText = null
            actionsRow = null
            quickPanelMode = false
            attached = false
        }
    }

    fun refreshConfigAndRedraw() {
        mainHandler.post {
            config = SmartIslandConfigStore.load(context)
            hiddenByIdleTimer = false
            hiddenTemporarily = false
            refreshLayoutAndRender()
        }
    }

    fun openQuickPanelFromExternal() {
        mainHandler.post {
            hiddenByIdleTimer = false
            hiddenTemporarily = false
            launcherMode = false
            inlineReplyMode = false
            quickPanelMode = true
            expanded = true
            refreshLayoutAndRender()
        }
    }

    fun setScreenInteractive(interactive: Boolean) {
        mainHandler.post {
            screenInteractive = interactive
            waveformView?.setScreenInteractive(interactive)
            if (!interactive) {
                stopStandbyBreathing()
                unlockScanView?.cancelScan()
                if (inlineReplyMode) exitInlineReplyMode(hideKeyboard = true)
            }
            refreshLayoutAndRender()
        }
    }

    fun triggerUnlockScan() {
        mainHandler.post {
            if (!attached || !screenInteractive || autoHiddenInExcludedApp) return@post
            val accent = IslandDesignTokens.personaColor(currentSnapshot.coreState.persona)
            unlockScanView?.triggerScan(accent)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildViews() {
        val density = context.resources.displayMetrics.density.coerceAtLeast(1f)

        val outerFrame = FrameLayout(context).apply {
            clipToPadding = false
            clipChildren = true
            background = islandBackground
        }

        val scanOverlay = UnlockScanView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
            visibility = View.GONE
        }

        val pill = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setOnTouchListener { _, event ->
                if (inlineReplyMode || autoHiddenInExcludedApp) return@setOnTouchListener false
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downRawX = event.rawX
                        downRawY = event.rawY
                        longPressFired = false
                        isDragging = true
                        springX?.cancel()
                        springY?.cancel()
                        mainHandler.removeCallbacks(longPressRunnable)
                        mainHandler.postDelayed(
                            longPressRunnable,
                            GestureActionEngine.LONG_PRESS_DURATION_MS,
                        )
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (!isDragging) return@setOnTouchListener false
                        val dxDp = (event.rawX - downRawX) / density
                        val dyDp = (event.rawY - downRawY) / density
                        if (GestureActionEngine.shouldCancelLongPress(dxDp, dyDp)) {
                            mainHandler.removeCallbacks(longPressRunnable)
                        }
                        if (!config.gestures.slideBlocked) {
                            val dampedX = (dxDp * 0.28f).coerceIn(-28f, 28f) * density
                            val dampedY = (dyDp * 0.28f).coerceIn(-22f, 28f) * density
                            outerFrame.translationX = dampedX
                            outerFrame.translationY = dampedY

                            if (config.animation.liveDragPreview) {
                                val dir = GestureActionEngine.previewDragDirection(dxDp, dyDp)
                                updateLiveDragPreview(dir)
                            }
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        mainHandler.removeCallbacks(longPressRunnable)
                        dragPreviewBanner?.visibility = View.GONE
                        val wasDragging = isDragging
                        isDragging = false
                        snapBackSpring()
                        if (!wasDragging) return@setOnTouchListener false
                        val dxDp = (event.rawX - downRawX) / density
                        val dyDp = (event.rawY - downRawY) / density
                        val dir = GestureActionEngine.classifyDragDelta(dxDp, dyDp, longPressFired)
                        if (dir != null) {
                            if (config.gestures.slideBlocked && dir != GestureDirection.TAP) {
                                Toast.makeText(
                                    context,
                                    "Deslize travado — toque para abrir controles",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            } else {
                                handleGestureDirection(dir)
                            }
                        }
                        true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        mainHandler.removeCallbacks(longPressRunnable)
                        dragPreviewBanner?.visibility = View.GONE
                        isDragging = false
                        snapBackSpring()
                        true
                    }
                    else -> false
                }
            }
        }

        // Faixa 1 do Card de Mídia Maximizado (Identidade do App + Constelação + Chip de Áudio)
        val mediaTopStrip = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(0, 0, 0, dp(8))
        }
        val topAppIcon = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(18), dp(18)).apply {
                marginEnd = dp(6)
            }
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
        }
        val topAppName = TextView(context).apply {
            setTextColor(Color.parseColor("#E4E4EA"))
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val constellation = PersonaConstellationView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = dp(4)
            }
            onConstellationClick = {
                if (config.audioAndAI.micMuted) {
                    Toast.makeText(
                        context,
                        "Microfone silenciado pela ilha.",
                        Toast.LENGTH_SHORT,
                    ).show()
                } else {
                    sendCoreVoiceIntent(ACTION_ISLAND_BARGE_IN)
                }
            }
        }
        val spacerTop = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(1), 1f)
        }
        val outputChip = TextView(context).apply {
            text = "Alto-falante"
            setTextColor(Color.parseColor("#F5F5F7"))
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(8), dp(3), dp(8), dp(3))
            background = GradientDrawable().apply {
                cornerRadius = dp(999).toFloat()
                setColor(Color.argb(38, 255, 255, 255))
                setStroke(dp(1), Color.argb(46, 255, 255, 255))
            }
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                MediaSessionTracker.openAudioOutputSwitcher(context)
            }
        }
        mediaTopStrip.addView(topAppIcon)
        mediaTopStrip.addView(topAppName)
        mediaTopStrip.addView(constellation)
        mediaTopStrip.addView(spacerTop)
        mediaTopStrip.addView(outputChip)

        // Faixa principal / cabeçalho
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val compLeft = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply {
                marginEnd = dp(6)
            }
            visibility = View.GONE
        }

        val dot = View(context).apply {
            val size = dp(10)
            layoutParams = LinearLayout.LayoutParams(size, size)
            setOnClickListener {
                val primary = currentSnapshot.resolved.primary
                if (primary == ActivityKind.ULTRON_ACTIVE || primary == ActivityKind.ULTRON_CRITICAL) {
                    if (config.audioAndAI.micMuted) {
                        Toast.makeText(
                            context,
                            "Microfone silenciado pela ilha.",
                            Toast.LENGTH_SHORT,
                        ).show()
                    } else {
                        it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        sendCoreVoiceIntent(ACTION_ISLAND_BARGE_IN)
                    }
                }
            }
        }

        val chargeRing = ChargingRingView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply {
                marginEnd = dp(6)
            }
            visibility = View.GONE
        }

        val micBadge = ImageView(context).apply {
            setImageResource(R.drawable.ic_island_mic_off)
            imageTintList = ColorStateList.valueOf(IslandDesignTokens.PERSONA_ULTRON)
            contentDescription = "Microfone silenciado"
            layoutParams = LinearLayout.LayoutParams(dp(13), dp(13)).apply {
                marginEnd = dp(5)
            }
            visibility = View.GONE
        }

        val privacyDot = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(5), dp(5)).apply {
                marginEnd = dp(5)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(IslandDesignTokens.POWER_CHARGING)
            }
            visibility = View.GONE
        }

        val thumbFrame = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply {
                marginEnd = dp(8)
            }
            visibility = View.GONE
        }
        val thumb = ImageView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
        }
        val thumbBadge = ImageView(context).apply {
            layoutParams = FrameLayout.LayoutParams(dp(8), dp(8), Gravity.BOTTOM or Gravity.END)
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
            clipToOutline = true
        }
        thumbFrame.addView(thumb)
        thumbFrame.addView(thumbBadge)

        val textsCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val titleTv = TextView(context).apply {
            setTextColor(Color.parseColor("#F5F5F7"))
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }

        val subtitleTv = TextView(context).apply {
            setTextColor(Color.parseColor("#B3F5F5F7"))
            textSize = 11.5f
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
        }

        val groupBadge = TextView(context).apply {
            setTextColor(Color.parseColor("#F5F5F7"))
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            fontFeatureSettings = "tnum"
            setPadding(dp(6), dp(2), dp(6), dp(2))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = dp(6)
            }
            background = GradientDrawable().apply {
                cornerRadius = dp(999).toFloat()
                setColor(Color.argb(42, 255, 255, 255))
            }
            visibility = View.GONE
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                SmartIslandStateStore.cycleActiveNotification()
            }
        }

        val ledMatrix = LedMatrixTickView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = dp(6)
            }
            visibility = View.GONE
        }

        val leftWaveform = MiniWaveformView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(22), dp(14)).apply {
                marginEnd = dp(7)
            }
            visibility = View.GONE
        }

        val waveform = MiniWaveformView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(26), dp(15)).apply {
                marginStart = dp(8)
            }
            visibility = View.GONE
        }

        val microOrb = MicroOrbView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(24), dp(24)).apply {
                marginStart = dp(6)
            }
            onSingleTap = {
                if (config.audioAndAI.micMuted) {
                    Toast.makeText(
                        context,
                        "Microfone silenciado pela ilha.",
                        Toast.LENGTH_SHORT,
                    ).show()
                } else {
                    sendCoreVoiceIntent(ACTION_ISLAND_BARGE_IN)
                }
            }
            onDoubleTap = {
                val coreModeNow = currentSnapshot.coreState.mode
                if (coreModeNow == IslandMode.SPEAKING || coreModeNow == IslandMode.LISTENING) {
                    performHardStop()
                    sendCoreVoiceIntent(ACTION_ISLAND_MUTE_TTS)
                } else {
                    MediaSessionTracker.togglePlayPause()
                }
            }
            onHorizontalSwipe = {
                if (!expanded && currentSnapshot.resolved.primary == ActivityKind.MEDIA) {
                    compactMediaShowAssistantStatus = !compactMediaShowAssistantStatus
                    refreshLayoutAndRender()
                }
            }
        }

        val compRight = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply {
                marginStart = dp(6)
            }
            visibility = View.GONE
        }

        val previewBanner = TextView(context).apply {
            setTextColor(Color.parseColor("#F5F5F7"))
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(dp(8), dp(3), dp(8), dp(3))
            background = GradientDrawable().apply {
                cornerRadius = dp(999).toFloat()
                setColor(Color.parseColor("#24242C"))
            }
        }

        textsCol.addView(titleTv)
        textsCol.addView(subtitleTv)
        headerRow.addView(compLeft)
        headerRow.addView(dot)
        headerRow.addView(chargeRing)
        headerRow.addView(micBadge)
        headerRow.addView(privacyDot)
        headerRow.addView(thumbFrame)
        headerRow.addView(leftWaveform)
        headerRow.addView(textsCol)
        headerRow.addView(groupBadge)
        headerRow.addView(ledMatrix)
        headerRow.addView(waveform)
        headerRow.addView(microOrb)
        headerRow.addView(compRight)

        // Faixa Inferior de Mídia (Letra sincronizada + Controles de transporte + WavySeekBarView + timestamps)
        val mediaProgBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(6), 0, dp(2))
        }
        val topTransportRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, dp(6))
        }
        val lyricsTv = TextView(context).apply {
            setTextColor(Color.parseColor("#E4E4EA"))
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER_HORIZONTAL
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
            setPadding(dp(4), 0, dp(4), dp(6))
        }
        val seek = WavySeekBarView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(24),
            )
            onSeekChanged = { frac ->
                isSeekingMedia = true
                val media = currentSnapshot.media
                if (media != null && media.durationMs > 0L) {
                    val targetMs = (media.durationMs * frac).toLong()
                    mediaElapsedText?.text = IslandPriorityQueue.formatMediaDuration(targetMs)
                }
            }
            onSeekCommitted = { frac ->
                isSeekingMedia = false
                val media = currentSnapshot.media
                if (media != null && media.durationMs > 0L) {
                    val targetMs = (media.durationMs * frac).toLong()
                    MediaSessionTracker.seekTo(targetMs)
                }
            }
        }
        val timeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), 0, dp(4), 0)
        }
        val elapsedTv = TextView(context).apply {
            text = "0:00"
            setTextColor(Color.parseColor("#9C9CA8"))
            textSize = 10.5f
            fontFeatureSettings = "tnum"
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val durationTv = TextView(context).apply {
            text = "0:00"
            setTextColor(Color.parseColor("#9C9CA8"))
            textSize = 10.5f
            fontFeatureSettings = "tnum"
        }
        timeRow.addView(elapsedTv)
        timeRow.addView(durationTv)
        mediaProgBox.addView(topTransportRow)
        mediaProgBox.addView(lyricsTv)
        mediaProgBox.addView(seek)
        mediaProgBox.addView(timeRow)

        val dualDivider = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                1, // 1px #BFC7CE (10%)
            ).apply {
                topMargin = dp(8)
                bottomMargin = dp(8)
            }
            setBackgroundColor(IslandDesignTokens.OBSIDIAN_HAIRLINE_10)
            visibility = View.GONE
        }

        val dualBottomBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val quickActionsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }
        val collectionsGrid = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        dualBottomBox.addView(quickActionsRow)
        dualBottomBox.addView(collectionsGrid)

        // Barra líquida de carregamento expandido + potência em Watts
        val chargeExpBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(8), 0, dp(2))
        }
        val chargeWattsTv = TextView(context).apply {
            setTextColor(Color.parseColor("#9C9CA8"))
            textSize = 11f
            fontFeatureSettings = "tnum"
            setPadding(0, 0, 0, dp(4))
        }
        val liquidBar = LiquidChargeBarView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(8),
            )
        }
        chargeExpBox.addView(chargeWattsTv)
        chargeExpBox.addView(liquidBar)

        val launcherBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(8), 0, 0)
        }

        val quickBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(8), 0, 0)
        }

        val replyBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(8), 0, 0)
        }
        val replyInput = EditText(context).apply {
            hint = "Digite sua resposta..."
            setTextColor(Color.parseColor("#F5F5F7"))
            setHintTextColor(Color.parseColor("#71717A"))
            textSize = 12.5f
            maxLines = 3
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#18181D"))
                setStroke(dp(1), Color.parseColor("#32323D"))
            }
            addTextChangedListener(
                object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                        if (!bindingDraftText && activeDraftKey.isNotEmpty()) {
                            DraftReplyStore.saveDraft(activeDraftKey, s?.toString().orEmpty(), context)
                        }
                    }

                    override fun afterTextChanged(s: Editable?) {}
                },
            )
        }
        val replyBtns = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(6), 0, 0)
        }
        val cancelReplyBtn = buildPillActionButton("Cancelar", Color.parseColor("#18181D")) {
            exitInlineReplyMode(hideKeyboard = true)
            refreshLayoutAndRender()
        }
        val sendReplyBtn = buildPillActionButton("Enviar", IslandDesignTokens.PERSONA_ULTRON) {
            submitInlineReply()
        }.withStartMargin(8)
        replyBtns.addView(cancelReplyBtn)
        replyBtns.addView(sendReplyBtn)
        replyBox.addView(replyInput)
        replyBox.addView(replyBtns)

        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            visibility = View.GONE
            setPadding(0, dp(8), 0, 0)
        }

        pill.addView(mediaTopStrip)
        pill.addView(headerRow)
        pill.addView(previewBanner)
        pill.addView(mediaProgBox)
        pill.addView(dualDivider)
        pill.addView(dualBottomBox)
        pill.addView(chargeExpBox)
        pill.addView(launcherBox)
        pill.addView(quickBox)
        pill.addView(replyBox)
        pill.addView(actions)

        outerFrame.addView(
            pill,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        outerFrame.addView(scanOverlay)

        rootFrame = outerFrame
        rootContainer = pill
        unlockScanView = scanOverlay
        mediaTopStripView = mediaTopStrip
        mediaTopAppIcon = topAppIcon
        mediaTopAppName = topAppName
        personaConstellation = constellation
        audioOutputChip = outputChip
        headerRowView = headerRow
        companionLeftView = compLeft
        dotView = dot
        chargingRingView = chargeRing
        micMutedBadge = micBadge
        privacyDotView = privacyDot
        leadingThumbFrame = thumbFrame
        leadingThumbView = thumb
        thumbAppBadgeView = thumbBadge
        textsColView = textsCol
        titleView = titleTv
        subtitleView = subtitleTv
        notifGroupBadge = groupBadge
        ledMatrixTickView = ledMatrix
        leftWaveformView = leftWaveform
        waveformView = waveform
        microOrbView = microOrb
        companionRightView = compRight
        dragPreviewBanner = previewBanner
        mediaProgressContainer = mediaProgBox
        mediaTopTransportRow = topTransportRow
        mediaDualDividerView = dualDivider
        mediaDualBottomBox = dualBottomBox
        mediaQuickActionsRow = quickActionsRow
        mediaCollectionsGrid = collectionsGrid
        mediaLyricsText = lyricsTv
        wavySeekBar = seek
        mediaElapsedText = elapsedTv
        mediaDurationText = durationTv
        chargingExpandedBox = chargeExpBox
        liquidChargeBar = liquidBar
        chargingWattsText = chargeWattsTv
        launcherContainer = launcherBox
        quickPanelContainer = quickBox
        replyContainer = replyBox
        replyEditText = replyInput
        actionsRow = actions
    }

    private fun activeSpringProfile(): SpringProfile {
        val isLandscape =
            context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        return if (isLandscape) {
            config.animation.springProfileLandscape
        } else {
            config.animation.springProfilePortrait
        }
    }

    private fun initSprings() {
        val view = rootFrame ?: return
        springX = SpringAnimation(view, DynamicAnimation.TRANSLATION_X, 0f).apply {
            spring = SpringForce(0f)
        }
        springY = SpringAnimation(view, DynamicAnimation.TRANSLATION_Y, 0f).apply {
            spring = SpringForce(0f)
        }
        springScaleX = SpringAnimation(view, DynamicAnimation.SCALE_X, 1f).apply {
            spring = SpringForce(1f)
        }
        springScaleY = SpringAnimation(view, DynamicAnimation.SCALE_Y, 1f).apply {
            spring = SpringForce(1f)
        }
    }

    private fun snapBackSpring() {
        val profile = activeSpringProfile()
        val stiffness = profile.stiffness.coerceIn(150f, 1000f)
        val damping = profile.dampingRatio.coerceIn(0.35f, 1.2f)
        springX?.apply {
            spring.stiffness = stiffness
            spring.dampingRatio = damping
            start()
        }
        springY?.apply {
            spring.stiffness = stiffness
            spring.dampingRatio = damping
            start()
        }
    }

    private fun triggerMorphSpring(opening: Boolean) {
        val frame = rootFrame ?: return
        val profile = activeSpringProfile()
        val startScale = if (opening) 0.92f else 1.04f
        frame.scaleX = startScale
        frame.scaleY = startScale
        springScaleX?.apply {
            spring.stiffness = profile.stiffness
            spring.dampingRatio = profile.dampingRatio
            start()
        }
        springScaleY?.apply {
            spring.stiffness = profile.stiffness
            spring.dampingRatio = profile.dampingRatio
            start()
        }
    }

    private fun updateLiveDragPreview(direction: GestureDirection?) {
        val banner = dragPreviewBanner ?: return
        if (direction == null) {
            banner.visibility = View.GONE
            return
        }
        val arrow = GestureActionEngine.directionArrow(direction)
        val actionId = GestureActionEngine.actionIdForDirection(direction, config.gestures)
        val label = GestureActionEngine.actionLabel(actionId)
        banner.text = "$arrow $label"
        banner.visibility = View.VISIBLE
    }

    private fun handleGestureDirection(direction: GestureDirection) {
        val primary = currentSnapshot.resolved.primary
        val hasInlineReply = currentSnapshot.notification?.hasInlineReply == true
        val outcome = GestureActionEngine.resolveGesture(
            direction = direction,
            config = config.gestures,
            primaryKind = primary,
            isExpanded = expanded,
            hasInlineReply = hasInlineReply,
        )
        if (outcome == GestureOutcome.NONE) return

        rootFrame?.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        hiddenByIdleTimer = false
        hiddenTemporarily = false

        when (outcome) {
            GestureOutcome.NONE -> Unit
            GestureOutcome.TOGGLE_EXPAND -> {
                expanded = !expanded
                if (!expanded) {
                    launcherMode = false
                    quickPanelMode = false
                }
                refreshLayoutAndRender()
            }
            GestureOutcome.EXPAND_CARD -> {
                expanded = true
                launcherMode = false
                quickPanelMode = false
                refreshLayoutAndRender()
            }
            GestureOutcome.COLLAPSE -> {
                expanded = false
                launcherMode = false
                quickPanelMode = false
                refreshLayoutAndRender()
            }
            GestureOutcome.OPEN_NOTIFICATION_OR_CORE -> {
                val notif = currentSnapshot.notification
                if (notif != null) {
                    openNotificationTarget(notif)
                } else {
                    launchCoreApp()
                }
            }
            GestureOutcome.PLAY_PAUSE -> MediaSessionTracker.togglePlayPause()
            GestureOutcome.NEXT_TRACK -> MediaSessionTracker.skipToNext()
            GestureOutcome.PREV_TRACK -> MediaSessionTracker.skipToPrevious()
            GestureOutcome.DISMISS_NOTIFICATION -> {
                expanded = false
                launcherMode = false
                SmartIslandStateStore.clearNotification(currentSnapshot.notification?.key)
                SmartIslandStateStore.clearSystemEvent()
                refreshLayoutAndRender()
            }
            GestureOutcome.HIDE_TEMP -> {
                expanded = false
                launcherMode = false
                hiddenTemporarily = true
                mainHandler.removeCallbacks(unhideTempRunnable)
                mainHandler.postDelayed(unhideTempRunnable, 15_000L)
                refreshLayoutAndRender()
            }
            GestureOutcome.STOP_ULTRON -> performHardStop()
            GestureOutcome.ACTIVATE_AI -> {
                if (config.audioAndAI.micMuted) {
                    Toast.makeText(
                        context,
                        "Microfone silenciado pela ilha.",
                        Toast.LENGTH_SHORT,
                    ).show()
                } else {
                    sendCoreVoiceIntent(ACTION_ISLAND_BARGE_IN)
                }
            }
            GestureOutcome.OPEN_LAUNCHER -> {
                expanded = true
                launcherMode = true
                quickPanelMode = false
                refreshLayoutAndRender()
            }
            GestureOutcome.OPEN_HISTORY -> openPluginTab("tools")
            GestureOutcome.OPEN_QUICK_REPLY -> enterInlineReplyMode()
            GestureOutcome.OPEN_NOTIFICATION_SHADE ->
                onGlobalAction?.invoke(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
            GestureOutcome.LOCK_SCREEN -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    onGlobalAction?.invoke(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
                }
            }
            GestureOutcome.TAKE_SCREENSHOT -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    onGlobalAction?.invoke(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT)
                }
            }
            GestureOutcome.OPEN_QUICK_PANEL -> {
                expanded = true
                launcherMode = false
                quickPanelMode = true
                refreshLayoutAndRender()
            }
            GestureOutcome.TOGGLE_SLIDE_LOCK -> {
                val nextLocked = !config.gestures.slideBlocked
                val updated = config.copy(gestures = config.gestures.copy(slideBlocked = nextLocked))
                config = updated
                SmartIslandConfigStore.save(context, updated)
                Toast.makeText(
                    context,
                    if (nextLocked) "Deslize travado" else "Deslize liberado",
                    Toast.LENGTH_SHORT,
                ).show()
                refreshLayoutAndRender()
            }
            GestureOutcome.START_QUICK_TIMER -> {
                SmartIslandStateStore.updateTimer(IslandTimerEngine.createTimer(25, "Foco"))
                expanded = false
                launcherMode = false
                quickPanelMode = false
                refreshLayoutAndRender()
            }
        }
    }

    private fun performHardStop() {
        hardStopping = true
        sendCoreVoiceIntent(ACTION_ISLAND_CANCEL)
        waveformView?.visibility = View.VISIBLE
        waveformView?.triggerFlatline(350L)
        titleView?.text = "Interrompido"
        mainHandler.removeCallbacks(hardStopCollapseRunnable)
        mainHandler.postDelayed(hardStopCollapseRunnable, 350L)
    }

    private fun refreshLayoutAndRender() {
        val frame = rootFrame ?: return
        val inExcludedApp = currentSnapshot.foregroundPackage.isNotEmpty() &&
            config.privacyAndVisibility.autoHidePackages.any {
                it.trim().equals(currentSnapshot.foregroundPackage, ignoreCase = true)
            }

        if (inExcludedApp && inlineReplyMode) {
            exitInlineReplyMode(hideKeyboard = true)
        }

        if (attached) {
            try {
                windowManager.updateViewLayout(frame, buildLayoutParams(nonTouchable = inExcludedApp))
            } catch (_: Throwable) {
            }
        }
        render(currentSnapshot, inExcludedApp)
        scheduleIdleHideIfNeeded()
        scheduleMediaTickIfNeeded()
        scheduleTimerTickIfNeeded()
    }

    private fun isMicroBubbleMode(): Boolean {
        val isLandscape =
            context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        return isLandscape &&
            !expanded &&
            !inlineReplyMode &&
            config.appearance.landscapeMode == LandscapeMode.MICRO_BUBBLE
    }

    private fun buildLayoutParams(nonTouchable: Boolean): WindowManager.LayoutParams {
        val type = if (useAccessibilityOverlay) {
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        }

        val microBubble = isMicroBubbleMode()
        val isNotch = config.layout.style == IslandStyle.NOTCH
        val baseCompactWidth = if (config.layout.cutoutPosition == CutoutPosition.WIDE) {
            maxOf(config.layout.widthDp, 196)
        } else {
            config.layout.widthDp
        }

        val screenW = context.resources.displayMetrics.widthPixels
        val expandedWidthPx = minOf(dp(340), (screenW - dp(24)).coerceAtLeast(dp(260)))

        val widthPx = when {
            microBubble -> dp(38)
            expanded || inlineReplyMode -> expandedWidthPx
            else -> dp(baseCompactWidth.coerceIn(112, 290))
        }

        val gravityResolved = when {
            microBubble -> Gravity.TOP or Gravity.END
            config.layout.cutoutPosition == CutoutPosition.LEFT -> Gravity.TOP or Gravity.START
            config.layout.cutoutPosition == CutoutPosition.RIGHT -> Gravity.TOP or Gravity.END
            else -> Gravity.TOP or Gravity.CENTER_HORIZONTAL
        }

        val xPx = when {
            microBubble -> dp(12)
            config.layout.cutoutPosition == CutoutPosition.LEFT ||
                config.layout.cutoutPosition == CutoutPosition.RIGHT ->
                dp(config.layout.offsetX.coerceAtLeast(0))
            else -> dp(config.layout.offsetX)
        }

        val yPx = when {
            microBubble -> dp(12)
            isNotch -> 0
            else -> dp(config.layout.offsetY)
        }

        var flags = if (inlineReplyMode) {
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        }
        if (nonTouchable) {
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }

        val params = WindowManager.LayoutParams(
            widthPx,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            flags,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = gravityResolved
            x = xPx
            y = yPx
            title = "UltronSmartIsland"
            if (inlineReplyMode) {
                softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            params.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        return params
    }

    private fun render(snapshot: IslandSnapshot, inExcludedApp: Boolean) {
        val frame = rootFrame ?: return
        val container = rootContainer ?: return
        val isLandscape =
            context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val isDeviceLocked = keyguardManager?.isKeyguardLocked == true

        val shouldHideForScreen = !screenInteractive && !config.privacyAndVisibility.showOnLockscreen
        val shouldHideForLandscape =
            isLandscape && config.appearance.landscapeMode == LandscapeMode.AUTO_HIDE

        val primaryKind = snapshot.resolved.primary
        val activeNotif = snapshot.notification
        val activeSysEvent = if (activeNotif == null) snapshot.systemEvent else null
        val charging = snapshot.charging
        val activeTimer = snapshot.timer

        val showChargingMiniForTitle = charging != null &&
            (charging.mode == PowerAlertMode.CHARGING ||
                charging.mode == PowerAlertMode.LOW_BATTERY ||
                charging.mode == PowerAlertMode.POWER_SAVER) &&
            (primaryKind == ActivityKind.NONE ||
                (primaryKind == ActivityKind.NOTIFICATION && activeNotif == null && activeSysEvent != null))
        val showLedNow = !expanded && showChargingMiniForTitle && config.appearance.ledMatrixStandbyEnabled

        val rawTitle = when {
            hardStopping -> "Interrompido"
            expanded && quickPanelMode -> "Painel de Controles"
            primaryKind == ActivityKind.ULTRON_CRITICAL || primaryKind == ActivityKind.ULTRON_ACTIVE ->
                snapshot.coreState.title
            primaryKind == ActivityKind.NOTIFICATION && activeNotif != null ->
                activeNotif.title.ifBlank { activeNotif.appLabel }
            primaryKind == ActivityKind.NOTIFICATION && activeSysEvent != null ->
                activeSysEvent.title
            primaryKind == ActivityKind.TIMER && activeTimer != null ->
                "${activeTimer.label} · ${IslandTimerEngine.formatRemaining(activeTimer.effectiveRemainingMs())}"
            primaryKind == ActivityKind.MEDIA -> snapshot.media?.title ?: "Mídia"
            charging != null && charging.mode == PowerAlertMode.CHARGING ->
                IslandDesignTokens.formatCompactChargingTitle(
                    batteryPct = charging.batteryPct,
                    watts = charging.watts,
                    ledMatrixEnabled = showLedNow,
                )
            charging != null && charging.mode == PowerAlertMode.LOW_BATTERY ->
                if (showLedNow) "Bateria baixa" else "Bateria ${charging.batteryPct}%"
            else -> snapshot.coreState.title
        }
        val rawSubtitle = when {
            expanded && quickPanelMode -> "Atalhos rápidos do dispositivo"
            primaryKind == ActivityKind.ULTRON_CRITICAL || primaryKind == ActivityKind.ULTRON_ACTIVE ->
                snapshot.coreState.subtitle
            primaryKind == ActivityKind.NOTIFICATION && activeNotif != null ->
                activeNotif.text.ifBlank { activeNotif.appLabel }
            primaryKind == ActivityKind.NOTIFICATION && activeSysEvent != null ->
                activeSysEvent.subtitle
            primaryKind == ActivityKind.TIMER && activeTimer != null ->
                if (activeTimer.isRunning) "Timer em andamento" else "Timer pausado"
            primaryKind == ActivityKind.MEDIA -> snapshot.media?.artist ?: ""
            charging != null && charging.mode == PowerAlertMode.CHARGING && charging.watts > 0.5f ->
                String.format(Locale.getDefault(), "%.1f W ativos", charging.watts)
            else -> snapshot.coreState.subtitle
        }
        val appLabel = when {
            expanded && quickPanelMode -> "Controles"
            primaryKind == ActivityKind.NOTIFICATION && activeNotif != null -> activeNotif.appLabel
            primaryKind == ActivityKind.NOTIFICATION && activeSysEvent != null -> "Sistema"
            primaryKind == ActivityKind.TIMER -> "Timer"
            primaryKind == ActivityKind.MEDIA -> "Mídia em reprodução"
            else -> "U.L.T.R.O.N."
        }

        val lockDecision = IslandPriorityQueue.formatForLockscreen(
            title = rawTitle,
            subtitle = rawSubtitle,
            appLabel = appLabel,
            isDeviceLocked = isDeviceLocked,
            privacy = config.privacyAndVisibility.lockscreenPrivacy,
            showOnLockscreen = config.privacyAndVisibility.showOnLockscreen,
        )

        if (inExcludedApp) {
            frame.animate().cancel()
            if (!autoHiddenInExcludedApp) {
                autoHiddenInExcludedApp = true
                expanded = false
                launcherMode = false
                stopStandbyBreathing()
                waveformView?.update(Color.GRAY, false)
                frame.animate()
                    .alpha(0f)
                    .scaleX(0.6f)
                    .scaleY(0.6f)
                    .setDuration(180L)
                    .withEndAction {
                        if (autoHiddenInExcludedApp) {
                            frame.visibility = View.INVISIBLE
                        }
                    }
                    .start()
            } else {
                frame.alpha = 0f
                frame.scaleX = 0.6f
                frame.scaleY = 0.6f
                frame.visibility = View.INVISIBLE
            }
            return
        }

        frame.animate().cancel()
        if (shouldHideForScreen ||
            shouldHideForLandscape ||
            hiddenByIdleTimer ||
            hiddenTemporarily ||
            !lockDecision.visible
        ) {
            autoHiddenInExcludedApp = false
            frame.visibility = View.GONE
            frame.alpha = 1f
            frame.scaleX = 1f
            frame.scaleY = 1f
            stopStandbyBreathing()
            waveformView?.update(Color.GRAY, false)
            return
        }

        frame.visibility = View.VISIBLE
        if (autoHiddenInExcludedApp) {
            autoHiddenInExcludedApp = false
            frame.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(180L)
                .withEndAction {
                    frame.alpha = 1f
                    frame.scaleX = 1f
                    frame.scaleY = 1f
                }
                .start()
        } else if (lastRenderedExpanded != expanded) {
            lastRenderedExpanded = expanded
            triggerMorphSpring(opening = expanded)
        } else {
            frame.alpha = 1f
            frame.scaleX = 1f
            frame.scaleY = 1f
        }

        val microBubble = isMicroBubbleMode()
        val isNotch = config.layout.style == IslandStyle.NOTCH && !microBubble
        val media = snapshot.media
        val mediaPaused = primaryKind == ActivityKind.MEDIA && media != null && !media.isPlaying

        val preset = config.appearance.themePreset
        val sysAccent = if (preset == IslandThemePreset.SYSTEM_ACCENT) {
            IslandDesignTokens.readAndroidSystemAccent(context)
        } else {
            null
        }
        val themePalette = IslandDesignTokens.resolveThemePalette(
            presetId = preset.name,
            persona = snapshot.coreState.persona,
            systemAccentColor = sysAccent,
        )
        val personaAccent = if (preset == IslandThemePreset.OBSIDIAN) {
            IslandDesignTokens.personaColor(snapshot.coreState.persona)
        } else {
            themePalette.primaryAccent
        }
        val accentColor = when {
            primaryKind == ActivityKind.MEDIA ->
                media?.dominantColor ?: personaAccent
            primaryKind == ActivityKind.NOTIFICATION && activeSysEvent != null ->
                activeSysEvent.accentColor
            primaryKind == ActivityKind.TIMER ->
                themePalette.primaryAccent
            charging != null && charging.mode == PowerAlertMode.CHARGING ->
                SystemEventMonitor.parseColorSafe(
                    config.tools.chargingColor,
                    IslandDesignTokens.POWER_CHARGING,
                )
            charging != null && charging.mode == PowerAlertMode.LOW_BATTERY ->
                SystemEventMonitor.parseColorSafe(
                    config.tools.lowBatteryColor,
                    IslandDesignTokens.POWER_LOW_BATTERY,
                )
            charging != null && charging.mode == PowerAlertMode.POWER_SAVER ->
                IslandDesignTokens.POWER_SAVER_AMBER
            else -> personaAccent
        }

        val rightGlowColor = when {
            primaryKind == ActivityKind.MEDIA && media != null -> media.secondaryColor
            preset != IslandThemePreset.OBSIDIAN -> themePalette.secondaryAccent
            else -> personaAccent
        }

        val surfaceColor = when {
            config.appearance.syncBackgroundWithUltronTheme ->
                blendColors(IslandDesignTokens.OBSIDIAN_SURFACE, personaAccent, 0.16f)
            preset != IslandThemePreset.OBSIDIAN ->
                themePalette.surfaceColor
            config.appearance.obsidianSurfaceEnabled ->
                IslandDesignTokens.OBSIDIAN_SURFACE
            else ->
                SystemEventMonitor.parseColorSafe(
                    config.appearance.backgroundColor,
                    IslandDesignTokens.OBSIDIAN_SURFACE,
                )
        }
        val surfaceAlpha = if (config.appearance.obsidianSurfaceEnabled) {
            (config.appearance.opacity * 0.95f).coerceIn(0.50f, 0.98f)
        } else {
            config.appearance.opacity.coerceIn(0.50f, 1.0f)
        }
        val hairlineColor = if (mediaPaused) IslandDesignTokens.GLASS_WHITE_NEUTRAL else accentColor
        val hairlineAlpha = when {
            mediaPaused -> IslandDesignTokens.HAIRLINE_ALPHA_PAUSED
            primaryKind == ActivityKind.NONE -> 0.18f
            else -> IslandDesignTokens.HAIRLINE_ALPHA_ACTIVE
        }
        val radiusPx = dp(config.layout.cornerRadiusDp).toFloat()
        val camouflageCutout = !expanded &&
            !microBubble &&
            !isNotch &&
            config.layout.cutoutPosition == CutoutPosition.CENTER &&
            config.appearance.obsidianSurfaceEnabled

        islandBackground.configure(
            surfaceColor = surfaceColor,
            surfaceAlphaFraction = surfaceAlpha,
            leftGlowColor = accentColor,
            rightGlowColor = rightGlowColor,
            glowEnabled = config.appearance.glowBorderEnabled && config.appearance.ambientGlowEnabled && !mediaPaused,
            hairlineColor = hairlineColor,
            hairlineAlphaFraction = hairlineAlpha,
            cornerRadiusPx = radiusPx,
            isNotch = isNotch,
            isOval = microBubble,
            camouflageCutout = camouflageCutout,
            density = context.resources.displayMetrics.density,
        )
        frame.elevation = dp(config.appearance.shadowElevationDp).toFloat()

        if (microBubble) {
            stopStandbyBreathing()
            container.minimumHeight = dp(38)
            container.setPadding(0, 0, 0, 0)
            mediaTopStripView?.visibility = View.GONE
            headerRowView?.gravity = Gravity.CENTER
            companionLeftView?.visibility = View.GONE
            dotView?.visibility = View.VISIBLE
            dotView?.layoutParams = LinearLayout.LayoutParams(dp(12), dp(12))
            chargingRingView?.visibility = View.GONE
            micMutedBadge?.visibility = View.GONE
            privacyDotView?.visibility = View.GONE
            leadingThumbFrame?.visibility = View.GONE
            textsColView?.visibility = View.GONE
            notifGroupBadge?.visibility = View.GONE
            ledMatrixTickView?.visibility = View.GONE
            leftWaveformView?.visibility = View.GONE
            leftWaveformView?.update(accentColor, false, 0f)
            waveformView?.visibility = View.GONE
            waveformView?.update(accentColor, false, 0f)
            microOrbView?.visibility = View.GONE
            companionRightView?.visibility = View.GONE
            mediaProgressContainer?.visibility = View.GONE
            mediaDualDividerView?.visibility = View.GONE
            mediaDualBottomBox?.visibility = View.GONE
            chargingExpandedBox?.visibility = View.GONE
            launcherContainer?.visibility = View.GONE
            quickPanelContainer?.visibility = View.GONE
            replyContainer?.visibility = View.GONE
            actionsRow?.visibility = View.GONE
            dotView?.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(accentColor)
            }
            return
        }

        val vertPad = dp(if (isNotch) 8 else if (expanded) 14 else 6)
        val horizPad = dp(if (expanded) 16 else 12)
        container.minimumHeight = dp(config.layout.heightDp)
        container.setPadding(
            horizPad,
            if (isNotch) dp(10) else vertPad,
            horizPad,
            vertPad,
        )

        // Faixa 1 do Card Maximizado de Mídia
        if (expanded &&
            !launcherMode &&
            !quickPanelMode &&
            !inlineReplyMode &&
            primaryKind == ActivityKind.MEDIA &&
            media != null &&
            !lockDecision.hideActions
        ) {
            mediaTopStripView?.visibility = View.VISIBLE
            mediaTopAppName?.text = resolveAppShortLabel(media.packageName)
            personaConstellation?.setActivePersona(snapshot.coreState.persona)
            audioOutputChip?.text = media.outputDeviceName
            val cachedIcon = AppIconCache.getCachedBitmap(media.packageName)
            if (cachedIcon != null) {
                mediaTopAppIcon?.setImageBitmap(cachedIcon)
                applyCircularOutline(mediaTopAppIcon, dp(5).toFloat())
            } else {
                AppIconCache.loadBitmapAsync(context, media.packageName, 48) { bmp ->
                    if (bmp != null) {
                        mediaTopAppIcon?.setImageBitmap(bmp)
                        applyCircularOutline(mediaTopAppIcon, dp(5).toFloat())
                    }
                }
            }
        } else {
            mediaTopStripView?.visibility = View.GONE
        }

        headerRowView?.gravity = Gravity.CENTER_VERTICAL
        textsColView?.visibility = View.VISIBLE

        val showChargingMini = charging != null &&
            (charging.mode == PowerAlertMode.CHARGING ||
                charging.mode == PowerAlertMode.LOW_BATTERY ||
                charging.mode == PowerAlertMode.POWER_SAVER) &&
            (primaryKind == ActivityKind.NONE ||
                (primaryKind == ActivityKind.NOTIFICATION && activeNotif == null && activeSysEvent != null))

        val thumbSizeDp = if (expanded && primaryKind == ActivityKind.MEDIA) 36 else if (expanded) 42 else 22
        val thumbCornerDp = if (expanded && primaryKind == ActivityKind.MEDIA) 8 else 6
        val thumbBitmap = when (primaryKind) {
            ActivityKind.MEDIA -> media?.albumArt
            ActivityKind.NOTIFICATION -> activeNotif?.appIcon
            else -> null
        }

        if (thumbBitmap != null && !thumbBitmap.isRecycled) {
            stopStandbyBreathing()
            dotView?.visibility = View.GONE
            chargingRingView?.visibility = View.GONE
            leadingThumbFrame?.apply {
                visibility = View.VISIBLE
                layoutParams = LinearLayout.LayoutParams(dp(thumbSizeDp), dp(thumbSizeDp)).apply {
                    marginEnd = dp(9)
                }
            }
            leadingThumbView?.apply {
                setImageBitmap(thumbBitmap)
                colorFilter = if (mediaPaused) pausedArtFilter else null
                applyCircularOutline(this, dp(thumbCornerDp).toFloat())
            }
            if (primaryKind == ActivityKind.MEDIA && media != null && !expanded) {
                val appBadgeBmp = AppIconCache.getCachedBitmap(media.packageName)
                if (appBadgeBmp != null) {
                    thumbAppBadgeView?.visibility = View.VISIBLE
                    thumbAppBadgeView?.setImageBitmap(appBadgeBmp)
                    applyCircularOutline(thumbAppBadgeView, dp(4).toFloat())
                } else {
                    thumbAppBadgeView?.visibility = View.GONE
                    AppIconCache.loadBitmapAsync(context, media.packageName, 36) { bmp ->
                        if (bmp != null && !expanded && currentSnapshot.resolved.primary == ActivityKind.MEDIA) {
                            thumbAppBadgeView?.visibility = View.VISIBLE
                            thumbAppBadgeView?.setImageBitmap(bmp)
                            applyCircularOutline(thumbAppBadgeView, dp(4).toFloat())
                        }
                    }
                }
            } else {
                thumbAppBadgeView?.visibility = View.GONE
            }
        } else if (showChargingMini) {
            stopStandbyBreathing()
            leadingThumbFrame?.visibility = View.GONE
            dotView?.visibility = View.GONE
            chargingRingView?.apply {
                visibility = View.VISIBLE
                update(
                    pct = charging!!.batteryPct,
                    accentColor = accentColor,
                    showBolt = charging.mode == PowerAlertMode.CHARGING,
                    lowBatteryPulse = charging.mode == PowerAlertMode.LOW_BATTERY,
                    screenInteractive = screenInteractive,
                )
            }
        } else {
            chargingRingView?.visibility = View.GONE
            leadingThumbFrame?.visibility = View.GONE
            dotView?.apply {
                visibility = View.VISIBLE
                val dotDp = if (primaryKind == ActivityKind.ULTRON_ACTIVE || primaryKind == ActivityKind.ULTRON_CRITICAL) 12 else 10
                layoutParams = LinearLayout.LayoutParams(dp(dotDp), dp(dotDp)).apply {
                    marginEnd = dp(8)
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(accentColor)
                }
            }
            if ((primaryKind == ActivityKind.NONE || primaryKind == ActivityKind.ULTRON_ACTIVE) && screenInteractive) {
                startStandbyBreathing()
            } else {
                stopStandbyBreathing()
            }
        }

        micMutedBadge?.visibility = if (config.audioAndAI.micMuted) View.VISIBLE else View.GONE
        val coreMode = snapshot.coreState.mode
        privacyDotView?.visibility =
            if (!config.audioAndAI.micMuted &&
                (primaryKind == ActivityKind.ULTRON_ACTIVE || primaryKind == ActivityKind.ULTRON_CRITICAL) &&
                coreMode == IslandMode.LISTENING
            ) {
                View.VISIBLE
            } else {
                View.GONE
            }

        val showCompactMediaAssistant =
            !expanded && primaryKind == ActivityKind.MEDIA && compactMediaShowAssistantStatus
        titleView?.apply {
            text = when {
                launcherMode -> "Coleções"
                showCompactMediaAssistant -> snapshot.coreState.title.ifBlank { snapshot.coreState.persona }
                else -> lockDecision.title
            }
            textSize = if (expanded && primaryKind == ActivityKind.MEDIA) 14f else 13f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        subtitleView?.apply {
            text = when {
                launcherMode -> "Toque para abrir · Segure para reordenar"
                showCompactMediaAssistant -> snapshot.coreState.subtitle
                else -> lockDecision.subtitle
            }
            textSize = if (expanded && primaryKind == ActivityKind.MEDIA) 12f else 11.5f
            visibility = if (expanded || primaryKind != ActivityKind.NONE) {
                View.VISIBLE
            } else {
                View.GONE
            }
        }

        // Badge de agrupamento de notificações (ex.: 1/3)
        val notifTotal = snapshot.activeNotifications.size
        if (primaryKind == ActivityKind.NOTIFICATION && activeNotif != null && notifTotal > 1 && !lockDecision.hideActions) {
            notifGroupBadge?.apply {
                visibility = View.VISIBLE
                text = "${snapshot.activeNotificationIndex + 1}/$notifTotal"
            }
        } else {
            notifGroupBadge?.visibility = View.GONE
        }

        // Matriz LED 5x7 em standby / carregamento
        if (!expanded && showChargingMini && config.appearance.ledMatrixStandbyEnabled) {
            ledMatrixTickView?.apply {
                visibility = View.VISIBLE
                update("${charging!!.batteryPct}%", accentColor)
            }
        } else {
            ledMatrixTickView?.visibility = View.GONE
        }

        // Espectro reativo uAudioLevel à esquerda (mídia compacta) e micro-orbe interativo à direita
        val aiAudioActive = primaryKind == ActivityKind.ULTRON_ACTIVE &&
            (coreMode == IslandMode.LISTENING || coreMode == IslandMode.SPEAKING)
        val showCompactMediaSpectrum = !hardStopping &&
            !launcherMode &&
            !lockDecision.hideActions &&
            primaryKind == ActivityKind.MEDIA &&
            media != null &&
            !expanded
        if (showCompactMediaSpectrum) {
            leftWaveformView?.visibility = View.VISIBLE
            leftWaveformView?.update(
                color = accentColor,
                isPlaying = media!!.isPlaying && screenInteractive,
                level = snapshot.audioLevel,
            )
            waveformView?.visibility = View.GONE
            waveformView?.update(accentColor, false, 0f)
        } else {
            leftWaveformView?.visibility = View.GONE
            leftWaveformView?.update(accentColor, false, 0f)
            if (!hardStopping && !launcherMode && !lockDecision.hideActions && aiAudioActive) {
                waveformView?.visibility = View.VISIBLE
                waveformView?.update(accentColor, screenInteractive, snapshot.audioLevel)
            } else if (!hardStopping) {
                waveformView?.visibility = View.GONE
                waveformView?.update(accentColor, false, 0f)
            }
        }

        // Micro-orbe sempre visível à direita no modo compacto
        if (!expanded && !inlineReplyMode && !lockDecision.hideActions) {
            microOrbView?.visibility = View.VISIBLE
            microOrbView?.update(
                accent = personaAccent,
                level = snapshot.audioLevel,
                listening = coreMode == IslandMode.LISTENING || coreMode == IslandMode.SPEAKING,
            )
        } else {
            microOrbView?.visibility = View.GONE
        }

        // Companion Bubble em Modo Split (posicionável Esquerda ou Direita)
        val secondary = snapshot.resolved.secondary
        if (config.audioAndAI.splitModeEnabled && secondary != ActivityKind.NONE && !expanded) {
            val secColor = when (secondary) {
                ActivityKind.MEDIA -> snapshot.media?.dominantColor ?: IslandDesignTokens.PERSONA_JARVIS
                ActivityKind.NOTIFICATION -> Color.rgb(245, 158, 11)
                else -> personaAccent
            }
            val secBg = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(secColor)
                setStroke(dp(1), Color.argb(120, 255, 255, 255))
            }
            if (config.layout.companionBubbleSide == CompanionSide.LEFT) {
                companionLeftView?.apply {
                    visibility = View.VISIBLE
                    background = secBg
                }
                companionRightView?.visibility = View.GONE
            } else {
                companionRightView?.apply {
                    visibility = View.VISIBLE
                    background = secBg
                }
                companionLeftView?.visibility = View.GONE
            }
        } else {
            companionLeftView?.visibility = View.GONE
            companionRightView?.visibility = View.GONE
        }

        // Camada dupla simultânea quando expandido com mídia tocando:
        // Topo: capa 36x36dp + título 1 linha + controles de transporte + seekbar
        // Divisor: 1px #BFC7CE (10%)
        // Base: ações rápidas (Voz, Nota .md, Telemetria, Shizuku) + grid de coleções
        val showExpandedDualMedia = expanded &&
            !launcherMode &&
            !quickPanelMode &&
            !inlineReplyMode &&
            primaryKind == ActivityKind.MEDIA &&
            media != null &&
            !lockDecision.hideActions
        if (showExpandedDualMedia) {
            mediaProgressContainer?.visibility = View.VISIBLE
            mediaDualDividerView?.visibility = View.VISIBLE
            mediaDualBottomBox?.visibility = View.VISIBLE
            populateMediaDualLayer(media!!, accentColor, personaAccent)
            updateMediaProgressViews(media.estimatedPositionMs(), media.durationMs, media)
        } else {
            mediaProgressContainer?.visibility = View.GONE
            mediaDualDividerView?.visibility = View.GONE
            mediaDualBottomBox?.visibility = View.GONE
        }

        // Cartão expandido de energia
        if (expanded &&
            !launcherMode &&
            !quickPanelMode &&
            !inlineReplyMode &&
            charging != null &&
            (primaryKind == ActivityKind.NONE || showChargingMini) &&
            charging.mode != PowerAlertMode.NORMAL
        ) {
            chargingExpandedBox?.visibility = View.VISIBLE
            val wattsPart = if (charging.watts > 0.5f) {
                String.format(Locale.getDefault(), " · %.1f W", charging.watts)
            } else {
                ""
            }
            chargingWattsText?.text = "Bateria em ${charging.batteryPct}%$wattsPart"
            liquidChargeBar?.update(
                pct = charging.batteryPct,
                accentColor = accentColor,
                charging = charging.isCharging,
                screenInteractive = screenInteractive,
            )
        } else {
            chargingExpandedBox?.visibility = View.GONE
        }

        val lBox = launcherContainer
        if (lBox != null) {
            lBox.removeAllViews()
            if (expanded && launcherMode && !quickPanelMode && !inlineReplyMode && !lockDecision.hideActions) {
                lBox.visibility = View.VISIBLE
                populateLauncherTray(lBox, snapshot)
            } else {
                lBox.visibility = View.GONE
            }
        }

        val qBox = quickPanelContainer
        if (qBox != null) {
            qBox.removeAllViews()
            if (expanded && quickPanelMode && !launcherMode && !inlineReplyMode && !lockDecision.hideActions) {
                qBox.visibility = View.VISIBLE
                populateQuickPanel(qBox, accentColor)
            } else {
                qBox.visibility = View.GONE
            }
        }

        replyContainer?.visibility = if (inlineReplyMode) View.VISIBLE else View.GONE

        val row = actionsRow
        if (row != null) {
            row.removeAllViews()
            if (expanded && !inlineReplyMode && !lockDecision.hideActions && !showExpandedDualMedia) {
                row.visibility = View.VISIBLE
                row.orientation = LinearLayout.HORIZONTAL
                row.gravity = Gravity.CENTER_VERTICAL
                if (quickPanelMode) {
                    row.addView(buildPillActionButton("Atalhos de apps", IslandDesignTokens.TILE_SURFACE_ELEVATED) {
                        quickPanelMode = false
                        launcherMode = true
                        refreshLayoutAndRender()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
                    })
                    row.addView(buildPillActionButton("Fechar", IslandDesignTokens.TILE_SURFACE) {
                        quickPanelMode = false
                        expanded = false
                        refreshLayoutAndRender()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                            marginStart = dp(8)
                        }
                    })
                } else if (launcherMode) {
                    row.addView(buildPillActionButton("Histórico", IslandDesignTokens.TILE_SURFACE_ELEVATED) {
                        openPluginTab("tools")
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
                    })
                    row.addView(buildPillActionButton("Voltar", IslandDesignTokens.TILE_SURFACE) {
                        launcherMode = false
                        refreshLayoutAndRender()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                            marginStart = dp(8)
                        }
                    })
                } else {
                    populateExpandedActions(row, snapshot, primaryKind, accentColor)
                }
            } else {
                row.visibility = View.GONE
            }
        }
    }

    private fun applyCircularOutline(view: View?, radiusPx: Float) {
        if (view == null) return
        view.clipToOutline = true
        view.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: Outline) {
                outline.setRoundRect(0, 0, v.width, v.height, radiusPx)
            }
        }
    }

    private fun startStandbyBreathing() {
        val target = dotView ?: return
        if (breathingAnimator?.isRunning == true) return
        breathingAnimator = ObjectAnimator.ofPropertyValuesHolder(
            target,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 0.88f, 1.18f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.88f, 1.18f),
            PropertyValuesHolder.ofFloat(View.ALPHA, 0.65f, 1.0f),
        ).apply {
            duration = 1600L
            repeatCount = ObjectAnimator.INFINITE
            repeatMode = ObjectAnimator.REVERSE
            start()
        }
    }

    private fun stopStandbyBreathing() {
        breathingAnimator?.cancel()
        breathingAnimator = null
        dotView?.apply {
            scaleX = 1f
            scaleY = 1f
            alpha = 1f
        }
    }

    private fun populateMediaDualLayer(
        media: MediaActivity,
        accentColor: Int,
        personaAccent: Int,
    ) {
        val transportRow = mediaTopTransportRow
        if (transportRow != null) {
            transportRow.removeAllViews()
            if (config.tools.quickPanelEnabled) {
                transportRow.addView(
                    buildPillIconButton(
                        R.drawable.ic_island_controls,
                        "Controles",
                        IslandDesignTokens.OBSIDIAN_STEEL_60,
                    ) {
                        quickPanelMode = true
                        launcherMode = false
                        refreshLayoutAndRender()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply {
                            marginEnd = dp(8)
                        }
                    },
                )
            }
            val customLabel = media.customActionLabel
            if (!customLabel.isNullOrBlank()) {
                transportRow.addView(
                    buildPillActionButton(customLabel, IslandDesignTokens.OBSIDIAN_STEEL_60) {
                        MediaSessionTracker.triggerPrimaryCustomAction()
                    }.apply {
                        minHeight = dp(32)
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            dp(32),
                        ).apply {
                            marginEnd = dp(8)
                        }
                    },
                )
            }
            transportRow.addView(
                buildPillIconButton(
                    R.drawable.ic_island_prev,
                    "Faixa anterior",
                    IslandDesignTokens.OBSIDIAN_STEEL_60,
                ) {
                    MediaSessionTracker.skipToPrevious()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
                },
            )
            transportRow.addView(
                buildCircularGlassPlayButton(
                    isPlaying = media.isPlaying,
                    accentColor = media.dominantColor,
                ) {
                    MediaSessionTracker.togglePlayPause()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply {
                        marginStart = dp(10)
                        marginEnd = dp(10)
                    }
                },
            )
            transportRow.addView(
                buildPillIconButton(
                    R.drawable.ic_island_next,
                    "Próxima faixa",
                    IslandDesignTokens.OBSIDIAN_STEEL_60,
                ) {
                    MediaSessionTracker.skipToNext()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
                },
            )
        }

        val quickRow = mediaQuickActionsRow
        if (quickRow != null) {
            quickRow.removeAllViews()
            val quickButtons = listOf(
                Triple("Voz", personaAccent) {
                    if (config.audioAndAI.micMuted) {
                        Toast.makeText(
                            context,
                            "Microfone silenciado pela ilha.",
                            Toast.LENGTH_SHORT,
                        ).show()
                    } else {
                        sendCoreVoiceIntent(ACTION_ISLAND_BARGE_IN)
                    }
                },
                Triple("Nota .md", IslandDesignTokens.OBSIDIAN_STEEL_60) {
                    triggerCoreQuickAction("quick_note")
                },
                Triple("Telemetria", IslandDesignTokens.OBSIDIAN_STEEL_60) {
                    triggerCoreQuickAction("open_telemetry")
                },
                Triple("Shizuku", IslandDesignTokens.OBSIDIAN_STEEL_60) {
                    triggerCoreQuickAction("open_shizuku")
                },
            )
            quickButtons.forEachIndexed { idx, (label, bgColor, action) ->
                val chip = buildDualQuickActionChip(label, bgColor, idx == 0, action)
                chip.layoutParams = LinearLayout.LayoutParams(
                    0,
                    dp(32),
                    1f,
                ).apply {
                    if (idx > 0) marginStart = dp(6)
                }
                quickRow.addView(chip)
            }
        }

        val grid = mediaCollectionsGrid
        if (grid != null) {
            CollectionGridHelper.populateGrid(
                context = context,
                container = grid,
                packages = config.tools.launcherApps.take(8),
                accentColor = personaAccent,
                columns = 5,
                onLaunchApp = { pkg -> launchAppPackage(pkg) },
                onUpdatePackages = { updatedPkgs ->
                    val next = config.copy(tools = config.tools.copy(launcherApps = updatedPkgs))
                    config = next
                    SmartIslandConfigStore.save(context, next)
                    refreshLayoutAndRender()
                },
                onAddClick = { openCollectionPickerInApp() },
            )
        }
    }

    private fun buildDualQuickActionChip(
        label: String,
        bgColor: Int,
        isPrimary: Boolean,
        onClick: () -> Unit,
    ): LinearLayout {
        val fgColor = if (isPrimary && IslandDesignTokens.relativeLuminance(bgColor) > 0.45f) {
            Color.rgb(12, 14, 18)
        } else {
            IslandDesignTokens.TEXT_PRIMARY
        }
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(4), dp(6), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(bgColor)
                if (!isPrimary) {
                    setStroke(1, IslandDesignTokens.OBSIDIAN_HAIRLINE_15)
                }
            }
            addView(TextView(context).apply {
                text = label
                setTextColor(fgColor)
                textSize = 10.5f
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onClick()
            }
            attachPressFeedback(this)
        }
    }

    private fun triggerCoreQuickAction(action: String) {
        expanded = false
        launcherMode = false
        refreshLayoutAndRender()
        try {
            val launch = context.packageManager.getLaunchIntentForPackage(
                SignatureVerifier.CORE_PACKAGE_NAME,
            )
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                launch.putExtra("ultron_island_quick_action", action)
                context.startActivity(launch)
            } else {
                Toast.makeText(context, "U.L.T.R.O.N. Core não encontrado.", Toast.LENGTH_SHORT).show()
            }
        } catch (_: Throwable) {
        }
    }

    private fun openCollectionPickerInApp() {
        expanded = false
        launcherMode = false
        refreshLayoutAndRender()
        try {
            val intent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra(MainActivity.EXTRA_OPEN_TAB, "tools")
                putExtra(MainActivity.EXTRA_OPEN_COLLECTION_PICKER, true)
            }
            context.startActivity(intent)
        } catch (_: Throwable) {
        }
    }

    private fun populateLauncherTray(box: LinearLayout, snapshot: IslandSnapshot) {
        val personaAccent = IslandDesignTokens.personaColor(snapshot.coreState.persona)
        CollectionGridHelper.populateGrid(
            context = context,
            container = box,
            packages = config.tools.launcherApps.take(8),
            accentColor = personaAccent,
            columns = 5,
            onLaunchApp = { pkg -> launchAppPackage(pkg) },
            onUpdatePackages = { updatedPkgs ->
                val next = config.copy(tools = config.tools.copy(launcherApps = updatedPkgs))
                config = next
                SmartIslandConfigStore.save(context, next)
                refreshLayoutAndRender()
            },
            onAddClick = { openCollectionPickerInApp() },
        )
    }

    private fun resolveAppShortLabel(pkg: String): String {
        return try {
            val ai = context.packageManager.getApplicationInfo(pkg, 0)
            context.packageManager.getApplicationLabel(ai).toString()
        } catch (_: Throwable) {
            pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
        }
    }

    private fun launchAppPackage(pkg: String) {
        expanded = false
        launcherMode = false
        SmartIslandStateStore.recordRecentApp(pkg)
        refreshLayoutAndRender()
        try {
            val launch = context.packageManager.getLaunchIntentForPackage(pkg)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launch)
            } else {
                Toast.makeText(context, "App $pkg não encontrado.", Toast.LENGTH_SHORT).show()
            }
        } catch (_: Throwable) {
        }
    }

    private fun populateQuickPanel(box: LinearLayout, accentColor: Int) {
        val status = CrestQuickPanelHelper.readSnapshot(context)

        // Bloco 1: Grid 2x3 de controles rápidos com ícones vetoriais e estado claro
        val row1 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        row1.addView(
            buildQuickControlTile(
                iconRes = R.drawable.ic_island_wifi,
                title = "Wi-Fi",
                statusText = if (status.wifiConnected) "Conectado" else "Ajustes",
                active = status.wifiConnected,
                accentColor = accentColor,
                startMarginDp = 0,
            ) {
                CrestQuickPanelHelper.openWifiPanel(context)
            },
        )
        row1.addView(
            buildQuickControlTile(
                iconRes = R.drawable.ic_island_bluetooth,
                title = "Bluetooth",
                statusText = if (status.bluetoothEnabled) "${status.bondedBtCount} pareados" else "Desligado",
                active = status.bluetoothEnabled,
                accentColor = accentColor,
                startMarginDp = 8,
            ) {
                CrestQuickPanelHelper.openBluetoothSettings(context)
            },
        )
        row1.addView(
            buildQuickControlTile(
                iconRes = R.drawable.ic_island_dnd,
                title = "Não Perturbe",
                statusText = if (status.dndEnabled) "Ativo" else "Inativo",
                active = status.dndEnabled,
                accentColor = accentColor,
                startMarginDp = 8,
            ) {
                CrestQuickPanelHelper.toggleOrOpenDnd(context)
                refreshLayoutAndRender()
            },
        )
        box.addView(row1)

        val row2 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        row2.addView(
            buildQuickControlTile(
                iconRes = R.drawable.ic_island_airplane,
                title = "Modo Avião",
                statusText = if (status.airplaneModeOn) "Ativo" else "Inativo",
                active = status.airplaneModeOn,
                accentColor = accentColor,
                startMarginDp = 0,
            ) {
                CrestQuickPanelHelper.openAirplaneSettings(context)
            },
        )
        row2.addView(
            buildQuickControlTile(
                iconRes = R.drawable.ic_island_night,
                title = "Luz Noturna",
                statusText = if (status.nightModeOn) "Ativa" else "Inativa",
                active = status.nightModeOn,
                accentColor = accentColor,
                startMarginDp = 8,
            ) {
                CrestQuickPanelHelper.openNightDisplaySettings(context)
            },
        )
        row2.addView(
            buildQuickControlTile(
                iconRes = R.drawable.ic_island_lock,
                title = "Deslize",
                statusText = if (config.gestures.slideBlocked) "Travado" else "Livre",
                active = config.gestures.slideBlocked,
                accentColor = accentColor,
                startMarginDp = 8,
            ) {
                val nextLocked = !config.gestures.slideBlocked
                val updated = config.copy(gestures = config.gestures.copy(slideBlocked = nextLocked))
                config = updated
                SmartIslandConfigStore.save(context, updated)
                refreshLayoutAndRender()
            },
        )
        box.addView(row2)

        // Bloco 2: Cápsula de Volume de Mídia (largura total)
        val volCapsule = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(12), 0)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(44),
            ).apply {
                topMargin = dp(8)
            }
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(IslandDesignTokens.TILE_SURFACE)
                setStroke(dp(1), IslandDesignTokens.TILE_BORDER_SUBTLE)
            }
        }
        val volIcon = ImageView(context).apply {
            setImageResource(R.drawable.ic_island_volume)
            imageTintList = ColorStateList.valueOf(IslandDesignTokens.TEXT_SECONDARY)
            layoutParams = LinearLayout.LayoutParams(dp(16), dp(16))
        }
        val volValueTv = TextView(context).apply {
            text = "${status.mediaVolumePct}%"
            setTextColor(IslandDesignTokens.TEXT_PRIMARY)
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            fontFeatureSettings = "tnum"
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(dp(38), LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val volSeek = SeekBar(context).apply {
            max = 100
            progress = status.mediaVolumePct
            progressTintList = ColorStateList.valueOf(accentColor)
            thumbTintList = ColorStateList.valueOf(IslandDesignTokens.TEXT_PRIMARY)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6)
                marginEnd = dp(4)
            }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        volValueTv.text = "$progress%"
                        CrestQuickPanelHelper.setStreamVolumePercent(
                            context,
                            AudioManager.STREAM_MUSIC,
                            progress,
                        )
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        volCapsule.addView(volIcon)
        volCapsule.addView(volSeek)
        volCapsule.addView(volValueTv)
        box.addView(volCapsule)

        // Bloco 3: Brilho + Arquivos/Armazenamento (50/50 simétrico)
        val utilRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        val compactStorage = status.storageSummary.substringBefore('/').trim()
        utilRow.addView(
            buildQuickUtilityChip(
                iconRes = R.drawable.ic_island_brightness,
                label = "Brilho · ${status.brightnessPct}%",
                startMarginDp = 0,
            ) {
                val next = if (status.brightnessPct >= 75) 35 else 80
                CrestQuickPanelHelper.setBrightnessOrOpenSettings(context, next)
                refreshLayoutAndRender()
            },
        )
        utilRow.addView(
            buildQuickUtilityChip(
                iconRes = R.drawable.ic_island_folder,
                label = compactStorage.ifBlank { "Arquivos" },
                startMarginDp = 8,
            ) {
                CrestQuickPanelHelper.openStorageExplorer(context)
            },
        )
        box.addView(utilRow)

        // Bloco 4: Barra segmentada de Timer de Foco
        box.addView(
            TextView(context).apply {
                text = "TIMER DE FOCO"
                setTextColor(IslandDesignTokens.TEXT_MUTED)
                textSize = 9.5f
                typeface = Typeface.DEFAULT_BOLD
                letterSpacing = 0.08f
                setPadding(dp(2), dp(10), dp(2), dp(4))
            },
        )
        val timerStrip = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(IslandDesignTokens.TILE_SURFACE)
                setStroke(dp(1), IslandDesignTokens.TILE_BORDER_SUBTLE)
            }
        }
        IslandTimerEngine.quickPresetsMinutes.forEachIndexed { idx, mins ->
            timerStrip.addView(
                buildPillActionButton("${mins}m", IslandDesignTokens.TILE_SURFACE_ELEVATED) {
                    SmartIslandStateStore.updateTimer(IslandTimerEngine.createTimer(mins, "Foco"))
                    quickPanelMode = false
                    expanded = false
                    refreshLayoutAndRender()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f).apply {
                        if (idx > 0) marginStart = dp(4)
                    }
                    minHeight = dp(36)
                    fontFeatureSettings = "tnum"
                },
            )
        }
        box.addView(timerStrip)

        // Bloco 5: Prateleira de Clipboard (opt-in, somente memória)
        if (config.tools.clipboardShelfEnabled) {
            val clips = IslandClipboardShelf.items().take(3)
            if (clips.isNotEmpty()) {
                val clipHeader = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(2), dp(10), dp(2), dp(4))
                }
                clipHeader.addView(TextView(context).apply {
                    text = "CLIPBOARD (RAM)"
                    setTextColor(IslandDesignTokens.TEXT_MUTED)
                    textSize = 9.5f
                    typeface = Typeface.DEFAULT_BOLD
                    letterSpacing = 0.08f
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                clipHeader.addView(TextView(context).apply {
                    text = "Limpar"
                    setTextColor(accentColor)
                    textSize = 10.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(dp(8), dp(2), dp(4), dp(2))
                    setOnClickListener {
                        it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        IslandClipboardShelf.clear()
                        refreshLayoutAndRender()
                    }
                })
                box.addView(clipHeader)

                clips.forEachIndexed { idx, item ->
                    val preview = item.text.replace('\n', ' ').trim()
                    box.addView(
                        buildPillActionButton(preview, IslandDesignTokens.TILE_SURFACE) {
                            IslandClipboardShelf.copyToSystemClipboard(context, item.text)
                            Toast.makeText(context, "Copiado da prateleira.", Toast.LENGTH_SHORT).show()
                        }.apply {
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                dp(38),
                            ).apply {
                                if (idx > 0) topMargin = dp(4)
                            }
                            gravity = Gravity.CENTER_VERTICAL or Gravity.START
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                        },
                    )
                }
            }
        }
    }

    private fun buildQuickControlTile(
        iconRes: Int,
        title: String,
        statusText: String,
        active: Boolean,
        accentColor: Int,
        startMarginDp: Int,
        onClick: () -> Unit,
    ): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, dp(56), 1f).apply {
                if (startMarginDp > 0) marginStart = dp(startMarginDp)
            }
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                if (active) {
                    setColor(IslandDesignTokens.withAlphaFraction(accentColor, 0.22f))
                    setStroke(dp(1), IslandDesignTokens.withAlphaFraction(accentColor, 0.55f))
                } else {
                    setColor(IslandDesignTokens.TILE_SURFACE)
                    setStroke(dp(1), IslandDesignTokens.TILE_BORDER_SUBTLE)
                }
            }
            addView(ImageView(context).apply {
                setImageResource(iconRes)
                imageTintList = ColorStateList.valueOf(
                    if (active) accentColor else IslandDesignTokens.TEXT_SECONDARY,
                )
                layoutParams = LinearLayout.LayoutParams(dp(16), dp(16))
            })
            addView(TextView(context).apply {
                text = title
                setTextColor(IslandDesignTokens.TEXT_PRIMARY)
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(4), 0, 0)
            })
            addView(TextView(context).apply {
                text = statusText
                setTextColor(if (active) IslandDesignTokens.TEXT_PRIMARY else IslandDesignTokens.TEXT_MUTED)
                textSize = 9.5f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onClick()
            }
            attachPressFeedback(this)
        }
    }

    private fun buildQuickUtilityChip(
        iconRes: Int,
        label: String,
        startMarginDp: Int,
        onClick: () -> Unit,
    ): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), 0, dp(10), 0)
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply {
                if (startMarginDp > 0) marginStart = dp(startMarginDp)
            }
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(IslandDesignTokens.TILE_SURFACE)
                setStroke(dp(1), IslandDesignTokens.TILE_BORDER_SUBTLE)
            }
            addView(ImageView(context).apply {
                setImageResource(iconRes)
                imageTintList = ColorStateList.valueOf(IslandDesignTokens.TEXT_SECONDARY)
                layoutParams = LinearLayout.LayoutParams(dp(15), dp(15)).apply {
                    marginEnd = dp(8)
                }
            })
            addView(TextView(context).apply {
                text = label
                setTextColor(IslandDesignTokens.TEXT_PRIMARY)
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                fontFeatureSettings = "tnum"
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onClick()
            }
            attachPressFeedback(this)
        }
    }

    private fun populateExpandedActions(
        row: LinearLayout,
        snapshot: IslandSnapshot,
        primaryKind: ActivityKind,
        accentColor: Int,
    ) {
        when (primaryKind) {
            ActivityKind.MEDIA -> {
                val media = snapshot.media
                val customLabel = media?.customActionLabel
                if (config.tools.quickPanelEnabled) {
                    row.addView(
                        buildPillIconButton(
                            R.drawable.ic_island_controls,
                            "Controles",
                            IslandDesignTokens.TILE_SURFACE,
                        ) {
                            quickPanelMode = true
                            launcherMode = false
                            refreshLayoutAndRender()
                        }.apply {
                            layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
                        },
                    )
                }
                val transportGroup = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                if (!customLabel.isNullOrBlank()) {
                    transportGroup.addView(
                        buildPillActionButton(customLabel, IslandDesignTokens.TILE_SURFACE) {
                            MediaSessionTracker.triggerPrimaryCustomAction()
                        }.apply {
                            minHeight = dp(36)
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                dp(36),
                            ).apply {
                                marginEnd = dp(8)
                            }
                        },
                    )
                }
                transportGroup.addView(
                    buildPillIconButton(
                        R.drawable.ic_island_prev,
                        "Faixa anterior",
                        IslandDesignTokens.TILE_SURFACE,
                    ) {
                        MediaSessionTracker.skipToPrevious()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
                    },
                )
                transportGroup.addView(
                    buildCircularGlassPlayButton(
                        isPlaying = media?.isPlaying == true,
                        accentColor = media?.dominantColor ?: accentColor,
                    ) {
                        MediaSessionTracker.togglePlayPause()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply {
                            marginStart = dp(10)
                            marginEnd = dp(10)
                        }
                    },
                )
                transportGroup.addView(
                    buildPillIconButton(
                        R.drawable.ic_island_next,
                        "Próxima faixa",
                        IslandDesignTokens.TILE_SURFACE,
                    ) {
                        MediaSessionTracker.skipToNext()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
                    },
                )
                row.addView(transportGroup)
                row.addView(
                    buildPillIconButton(
                        R.drawable.ic_island_apps,
                        "Apps",
                        IslandDesignTokens.TILE_SURFACE,
                    ) {
                        launcherMode = true
                        quickPanelMode = false
                        refreshLayoutAndRender()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
                    },
                )
            }
            ActivityKind.TIMER -> {
                val timer = snapshot.timer
                if (timer != null) {
                    row.addView(
                        buildPillActionButton(
                            if (timer.isRunning) "Pausar" else "Retomar",
                            accentColor,
                        ) {
                            val updated = if (timer.isRunning) {
                                IslandTimerEngine.pause(timer)
                            } else {
                                IslandTimerEngine.resume(timer)
                            }
                            SmartIslandStateStore.updateTimer(updated)
                        }.apply {
                            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
                        },
                    )
                    row.addView(buildPillActionButton("+1 min", IslandDesignTokens.TILE_SURFACE_ELEVATED) {
                        SmartIslandStateStore.updateTimer(IslandTimerEngine.addSeconds(timer, 60))
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                            marginStart = dp(8)
                        }
                    })
                    row.addView(buildPillActionButton("Encerrar", IslandDesignTokens.TILE_SURFACE) {
                        expanded = false
                        SmartIslandStateStore.clearTimer()
                        refreshLayoutAndRender()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                            marginStart = dp(8)
                        }
                    })
                }
            }
            ActivityKind.NOTIFICATION -> {
                val notif = snapshot.notification
                if (notif?.hasInlineReply == true) {
                    row.addView(
                        buildPillActionButton(
                            notif.replyLabel?.ifBlank { "Responder" } ?: "Responder",
                            IslandDesignTokens.PERSONA_ULTRON,
                        ) {
                            enterInlineReplyMode()
                        }.apply {
                            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
                        },
                    )
                }
                if (notif?.contentIntent != null) {
                    row.addView(
                        buildPillActionButton("Abrir", IslandDesignTokens.TILE_SURFACE_ELEVATED) {
                            openNotificationTarget(notif)
                        }.apply {
                            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                                if (row.childCount > 0) marginStart = dp(8)
                            }
                        },
                    )
                }
                row.addView(
                    buildPillActionButton("Dispensar", IslandDesignTokens.TILE_SURFACE) {
                        expanded = false
                        SmartIslandStateStore.clearNotification(notif?.key)
                        SmartIslandStateStore.clearSystemEvent()
                        refreshLayoutAndRender()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                            if (row.childCount > 0) marginStart = dp(8)
                        }
                    },
                )
            }
            ActivityKind.ULTRON_ACTIVE,
            ActivityKind.ULTRON_CRITICAL -> {
                row.addView(buildPillActionButton("Parar", Color.parseColor("#B91C1C")) {
                    performHardStop()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
                })
                if (snapshot.coreState.mode == IslandMode.SPEAKING) {
                    row.addView(buildPillActionButton("Silenciar", IslandDesignTokens.TILE_SURFACE_ELEVATED) {
                        sendCoreVoiceIntent(ACTION_ISLAND_MUTE_TTS)
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                            marginStart = dp(8)
                        }
                    })
                }
                row.addView(
                    buildPillActionButton(
                        if (config.audioAndAI.micMuted) "Ativar mic" else "Mutar mic",
                        IslandDesignTokens.TILE_SURFACE_ELEVATED,
                    ) {
                        toggleMicMute()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                            marginStart = dp(8)
                        }
                    },
                )
                row.addView(buildPillActionButton("Abrir", IslandDesignTokens.TILE_SURFACE) {
                    launchCoreApp()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                        marginStart = dp(8)
                    }
                })
            }
            ActivityKind.NONE -> {
                row.orientation = LinearLayout.VERTICAL
                val topRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                }
                if (config.tools.quickPanelEnabled) {
                    topRow.addView(buildPillActionButton("Controles", IslandDesignTokens.TILE_SURFACE_ELEVATED) {
                        quickPanelMode = true
                        launcherMode = false
                        refreshLayoutAndRender()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
                    })
                } else {
                    topRow.addView(buildPillActionButton("Histórico", IslandDesignTokens.TILE_SURFACE_ELEVATED) {
                        openPluginTab("tools")
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
                    })
                }
                topRow.addView(buildPillActionButton("Apps rápidos", IslandDesignTokens.TILE_SURFACE_ELEVATED) {
                    launcherMode = true
                    quickPanelMode = false
                    refreshLayoutAndRender()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                        marginStart = dp(8)
                    }
                })

                val bottomRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(8), 0, 0)
                }
                bottomRow.addView(
                    buildPillActionButton(
                        if (config.audioAndAI.micMuted) "Ativar mic" else "Silenciar mic",
                        IslandDesignTokens.TILE_SURFACE,
                    ) {
                        toggleMicMute()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
                    },
                )
                val activePersonaName = snapshot.coreState.persona
                val activeLabel = when {
                    activePersonaName.contains("JARVIS", ignoreCase = true) -> "J.A.R.V.I.S."
                    activePersonaName.contains("VIS", ignoreCase = true) -> "V.I.S.Ã.O."
                    else -> "U.L.T.R.O.N."
                }
                val activeBtnColor = IslandDesignTokens.personaColor(activePersonaName)
                bottomRow.addView(buildPillActionButton(activeLabel, activeBtnColor) {
                    launchCoreApp()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                        marginStart = dp(8)
                    }
                })

                row.addView(topRow)
                row.addView(bottomRow)
            }
        }
    }

    private fun toggleMicMute() {
        val nextMuted = !config.audioAndAI.micMuted
        val updated = config.copy(
            audioAndAI = config.audioAndAI.copy(micMuted = nextMuted),
        )
        config = updated
        SmartIslandConfigStore.save(context, updated)
        sendCoreVoiceIntent(ACTION_ISLAND_SET_MIC_MUTE, mutedExtra = nextMuted)
        Toast.makeText(
            context,
            if (nextMuted) "Microfone silenciado." else "Microfone ativo.",
            Toast.LENGTH_SHORT,
        ).show()
        refreshLayoutAndRender()
    }

    private fun openPluginTab(tabKey: String) {
        expanded = false
        launcherMode = false
        refreshLayoutAndRender()
        try {
            val intent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra(MainActivity.EXTRA_OPEN_TAB, tabKey)
            }
            context.startActivity(intent)
        } catch (_: Throwable) {
        }
    }

    private fun sendCoreVoiceIntent(action: String, mutedExtra: Boolean? = null) {
        try {
            val intent = Intent(action).apply {
                setPackage(SignatureVerifier.CORE_PACKAGE_NAME)
                if (mutedExtra != null) {
                    putExtra("muted", mutedExtra)
                }
            }
            context.sendBroadcast(intent)
        } catch (_: Throwable) {
        }
    }

    private fun openNotificationTarget(notif: NotificationActivity) {
        try {
            notif.contentIntent?.send()
        } catch (_: Throwable) {
            launchAppPackage(notif.packageName)
            return
        }
        expanded = false
        launcherMode = false
        SmartIslandStateStore.clearNotification(notif.key)
        SmartIslandStateStore.recordRecentApp(notif.packageName)
        refreshLayoutAndRender()
    }

    private fun draftKeyFor(notif: NotificationActivity?): String {
        if (notif == null) return ""
        return "${notif.packageName}:${notif.title}"
    }

    private fun enterInlineReplyMode() {
        val notif = currentSnapshot.notification
        activeDraftKey = draftKeyFor(notif)
        inlineReplyMode = true
        expanded = true
        launcherMode = false
        mainHandler.removeCallbacks(autoShowResetRunnable)
        refreshLayoutAndRender()
        val savedDraft = DraftReplyStore.getDraft(activeDraftKey, context)
        replyEditText?.apply {
            bindingDraftText = true
            setText(savedDraft)
            setSelection(savedDraft.length)
            bindingDraftText = false
            requestFocus()
            post {
                val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
            }
        }
    }

    private fun exitInlineReplyMode(hideKeyboard: Boolean) {
        if (hideKeyboard) hideSoftKeyboard()
        inlineReplyMode = false
        activeDraftKey = ""
        replyEditText?.clearFocus()
    }

    private fun submitInlineReply() {
        val notif = currentSnapshot.notification
        val remoteInput = notif?.remoteInput
        val actionIntent = notif?.replyActionIntent
        val replyText = replyEditText?.text?.toString()?.trim().orEmpty()

        if (replyText.isEmpty()) {
            Toast.makeText(context, "Digite uma mensagem para enviar.", Toast.LENGTH_SHORT).show()
            return
        }
        if (notif == null || remoteInput == null || actionIntent == null) {
            exitInlineReplyMode(hideKeyboard = true)
            expanded = false
            refreshLayoutAndRender()
            return
        }

        val sent = try {
            val fillIn = Intent()
            val bundle = Bundle().apply {
                putCharSequence(remoteInput.resultKey, replyText)
            }
            RemoteInput.addResultsToIntent(arrayOf(remoteInput), fillIn, bundle)
            actionIntent.send(context, 0, fillIn)
            true
        } catch (_: Throwable) {
            false
        }

        val sentKey = draftKeyFor(notif)
        exitInlineReplyMode(hideKeyboard = true)
        expanded = false
        if (sent) {
            DraftReplyStore.clearDraft(sentKey, context)
            SmartIslandStateStore.clearNotification(notif.key)
            Toast.makeText(context, "Resposta enviada para ${notif.appLabel}.", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(context, "Não foi possível enviar a resposta rápida.", Toast.LENGTH_SHORT).show()
        }
        refreshLayoutAndRender()
    }

    private fun hideSoftKeyboard() {
        try {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            val token = replyEditText?.windowToken ?: rootContainer?.windowToken
            if (token != null) {
                imm?.hideSoftInputFromWindow(token, 0)
            }
        } catch (_: Throwable) {
        }
    }

    private fun launchCoreApp() {
        expanded = false
        launcherMode = false
        refreshLayoutAndRender()
        try {
            val launch = context.packageManager
                .getLaunchIntentForPackage(SignatureVerifier.CORE_PACKAGE_NAME)
            launch?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (launch != null) {
                context.startActivity(launch)
            }
        } catch (_: Throwable) {
        }
    }

    private fun updateMediaProgressViews(positionMs: Long, durationMs: Long, media: MediaActivity) {
        val currentLyric = if (config.tools.lyricsEnabled) {
            val lyrics = activeLyrics
            val trackKey = "${media.title.trim().lowercase()}|${media.artist.trim().lowercase()}"
            if (lyrics != null && lyrics.trackKey == trackKey) {
                LrclibLyricsClient.activeLineAt(lyrics.syncedLines, positionMs)
            } else {
                null
            }
        } else {
            null
        }
        if (!currentLyric.isNullOrBlank()) {
            mediaLyricsText?.text = currentLyric
            mediaLyricsText?.visibility = View.VISIBLE
        } else {
            mediaLyricsText?.visibility = View.GONE
        }
        mediaElapsedText?.text = IslandPriorityQueue.formatMediaDuration(positionMs)
        mediaDurationText?.text = IslandPriorityQueue.formatMediaDuration(durationMs)
        val frac = if (durationMs > 0L) {
            (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
        wavySeekBar?.apply {
            isEnabled = durationMs > 0L
            updateState(
                progressFraction = frac,
                accentColor = media.dominantColor,
                isPlaying = media.isPlaying,
                screenInteractive = screenInteractive,
            )
        }
    }

    private fun scheduleIdleHideIfNeeded() {
        mainHandler.removeCallbacks(idleHideRunnable)
        if (!expanded &&
            !launcherMode &&
            !inlineReplyMode &&
            !hardStopping &&
            currentSnapshot.resolved.primary == ActivityKind.NONE &&
            config.privacyAndVisibility.hideWhenIdle
        ) {
            val delayMs = config.privacyAndVisibility.idleTimeoutSec.coerceIn(5, 300) * 1000L
            mainHandler.postDelayed(idleHideRunnable, delayMs)
        }
    }

    private fun scheduleMediaTickIfNeeded() {
        mainHandler.removeCallbacks(mediaTickRunnable)
        val media = currentSnapshot.media
        if (attached &&
            screenInteractive &&
            expanded &&
            !launcherMode &&
            !quickPanelMode &&
            !inlineReplyMode &&
            currentSnapshot.resolved.primary == ActivityKind.MEDIA &&
            media != null &&
            media.isPlaying
        ) {
            mainHandler.postDelayed(mediaTickRunnable, 1000L)
        }
    }

    private fun scheduleTimerTickIfNeeded() {
        mainHandler.removeCallbacks(timerTickRunnable)
        val timer = currentSnapshot.timer
        if (attached && screenInteractive && timer != null && timer.isRunning) {
            mainHandler.postDelayed(timerTickRunnable, 1000L)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachPressFeedback(view: View) {
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().scaleX(0.97f).scaleY(0.97f).setDuration(80L).start()
                }
                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(120L).start()
                }
            }
            false
        }
    }

    private fun buildCircularGlassPlayButton(
        isPlaying: Boolean,
        accentColor: Int,
        onClick: () -> Unit,
    ): ImageView {
        return ImageView(context).apply {
            setImageResource(if (isPlaying) R.drawable.ic_island_pause else R.drawable.ic_island_play)
            imageTintList = ColorStateList.valueOf(IslandDesignTokens.TEXT_PRIMARY)
            contentDescription = if (isPlaying) "Pausar" else "Reproduzir"
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(IslandDesignTokens.withAlphaFraction(accentColor, 0.85f))
                setStroke(dp(1), Color.argb(100, 255, 255, 255))
            }
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onClick()
            }
            attachPressFeedback(this)
        }
    }

    private fun buildPillIconButton(
        drawableRes: Int,
        contentDesc: String,
        bgColor: Int,
        onClick: () -> Unit,
    ): ImageView {
        return ImageView(context).apply {
            setImageResource(drawableRes)
            imageTintList = ColorStateList.valueOf(IslandDesignTokens.TEXT_PRIMARY)
            contentDescription = contentDesc
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
            setPadding(dp(9), dp(9), dp(9), dp(9))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(bgColor)
                setStroke(dp(1), IslandDesignTokens.TILE_BORDER_SUBTLE)
            }
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onClick()
            }
            attachPressFeedback(this)
        }
    }

    private fun buildPillActionButton(
        label: String,
        bgColor: Int,
        onClick: () -> Unit,
    ): TextView {
        return TextView(context).apply {
            text = label
            setTextColor(IslandDesignTokens.TEXT_PRIMARY)
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minHeight = dp(38)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(bgColor)
                if (bgColor == IslandDesignTokens.TILE_SURFACE ||
                    bgColor == IslandDesignTokens.TILE_SURFACE_ELEVATED ||
                    bgColor == Color.parseColor("#24242C") ||
                    bgColor == Color.parseColor("#18181D") ||
                    bgColor == Color.parseColor("#1E1E26")
                ) {
                    setStroke(dp(1), IslandDesignTokens.TILE_BORDER_SUBTLE)
                }
            }
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onClick()
            }
            attachPressFeedback(this)
        }
    }

    private fun <T : View> T.withStartMargin(marginDp: Int): T {
        if (marginDp > 0) {
            val lp = (layoutParams as? LinearLayout.LayoutParams) ?: LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
            lp.marginStart = dp(marginDp)
            layoutParams = lp
        }
        return this
    }

    private fun blendColors(baseColor: Int, overlayColor: Int, ratio: Float): Int {
        val inv = 1f - ratio
        val r = (Color.red(baseColor) * inv + Color.red(overlayColor) * ratio).toInt()
        val g = (Color.green(baseColor) * inv + Color.green(overlayColor) * ratio).toInt()
        val b = (Color.blue(baseColor) * inv + Color.blue(overlayColor) * ratio).toInt()
        return Color.rgb(r.coerceIn(0, 255), g.coerceIn(0, 255), b.coerceIn(0, 255))
    }

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    companion object {
        const val ACTION_ISLAND_CANCEL = "com.viniciusnpaula.ultron_mobile.ACTION_ISLAND_CANCEL"
        const val ACTION_ISLAND_BARGE_IN = "com.viniciusnpaula.ultron_mobile.ACTION_ISLAND_BARGE_IN"
        const val ACTION_ISLAND_MUTE_TTS = "com.viniciusnpaula.ultron_mobile.ACTION_ISLAND_MUTE_TTS"
        const val ACTION_ISLAND_SET_MIC_MUTE =
            "com.viniciusnpaula.ultron_mobile.ACTION_ISLAND_SET_MIC_MUTE"
    }
}
