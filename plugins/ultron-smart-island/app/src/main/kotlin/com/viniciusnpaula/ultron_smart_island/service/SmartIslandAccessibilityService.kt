package com.viniciusnpaula.ultron_smart_island.service

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import com.viniciusnpaula.ultron_smart_island.data.IslandClipboardShelf
import com.viniciusnpaula.ultron_smart_island.model.SmartIslandConfigStore
import com.viniciusnpaula.ultron_smart_island.model.SmartIslandStateStore
import com.viniciusnpaula.ultron_smart_island.ui.ChargingEdgeSurgeOverlay

class SmartIslandAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        private var activeInstance: SmartIslandAccessibilityService? = null

        fun refreshOverlayConfig() {
            activeInstance?.overlayController?.refreshConfigAndRedraw()
        }

        fun openQuickPanelFromTile() {
            activeInstance?.overlayController?.openQuickPanelFromExternal()
        }
    }

    private var overlayController: SmartIslandOverlayController? = null
    private var systemEventMonitor: SystemEventMonitor? = null
    private var chargingStateMonitor: ChargingStateMonitor? = null
    private var edgeSurgeOverlay: ChargingEdgeSurgeOverlay? = null
    private var clipboardManager: ClipboardManager? = null

    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener {
        try {
            val cfg = SmartIslandConfigStore.load(this)
            if (!cfg.tools.clipboardShelfEnabled) return@OnPrimaryClipChangedListener
            val clip = clipboardManager?.primaryClip ?: return@OnPrimaryClipChangedListener
            if (clip.itemCount <= 0) return@OnPrimaryClipChangedListener
            val text = clip.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
            if (text.isNotBlank()) {
                IslandClipboardShelf.recordIfAllowed(
                    text = text,
                    enabled = cfg.tools.clipboardShelfEnabled,
                    foregroundPackage = SmartIslandStateStore.currentSnapshot.foregroundPackage,
                    blockedPackages = cfg.privacyAndVisibility.blockedNotificationPackages,
                )
            }
        } catch (_: Throwable) {
        }
    }

    private val ignoredSystemOverlays = listOf(
        "com.android.systemui",
        "com.samsung.android.honeyboard",
        "com.google.android.inputmethod",
        "com.touchtype.swiftkey",
        "inputmethod",
    )

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> overlayController?.setScreenInteractive(false)
                Intent.ACTION_SCREEN_ON -> overlayController?.setScreenInteractive(true)
                Intent.ACTION_USER_PRESENT -> {
                    overlayController?.setScreenInteractive(true)
                    overlayController?.triggerUnlockScan()
                }
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        isRunning = true
        activeInstance = this

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(screenReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(screenReceiver, filter)
        }

        val controller = SmartIslandOverlayController(
            context = this,
            useAccessibilityOverlay = true,
            onGlobalAction = { actionId -> performGlobalAction(actionId) },
        )
        overlayController = controller
        controller.attach()

        systemEventMonitor = SystemEventMonitor(this).also { it.start() }
        val surge = ChargingEdgeSurgeOverlay(this, useAccessibilityOverlay = true)
        edgeSurgeOverlay = surge
        chargingStateMonitor = ChargingStateMonitor(this) { accentColor ->
            surge.trigger(accentColor)
        }.also { it.start() }

        try {
            clipboardManager = (getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.also {
                it.addPrimaryClipChangedListener(clipListener)
            }
        } catch (_: Throwable) {
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString()?.trim().orEmpty()
        if (pkg.isEmpty() || pkg == packageName) return
        val pkgLower = pkg.lowercase()
        if (ignoredSystemOverlays.any { pkgLower.contains(it) }) return
        SmartIslandStateStore.updateForegroundPackage(pkg)
    }

    override fun onInterrupt() {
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
        try {
            unregisterReceiver(screenReceiver)
        } catch (_: Throwable) {
        }
        try {
            clipboardManager?.removePrimaryClipChangedListener(clipListener)
        } catch (_: Throwable) {
        }
        clipboardManager = null
        systemEventMonitor?.stop()
        systemEventMonitor = null
        chargingStateMonitor?.stop()
        chargingStateMonitor = null
        edgeSurgeOverlay?.dismissNow()
        edgeSurgeOverlay = null
        overlayController?.detach()
        overlayController = null
        super.onDestroy()
    }
}
