package com.viniciusnpaula.ultron_smart_island.service

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.viniciusnpaula.ultron_smart_island.MainActivity
import com.viniciusnpaula.ultron_smart_island.model.SmartIslandConfigStore

/**
 * Tile de Configurações Rápidas do Android (mapeamento de `taskbar_toggles` / `taskbar_reveal`).
 * Abre o Painel Rápido direto na Ilha quando ativa, ou inicia o overlay / tela principal.
 */
class SmartIslandQuickTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTileState()
    }

    override fun onClick() {
        super.onClick()
        when {
            SmartIslandAccessibilityService.isRunning -> {
                SmartIslandAccessibilityService.openQuickPanelFromTile()
            }
            SmartIslandOverlayService.isRunning -> {
                SmartIslandOverlayService.openQuickPanelFromTile()
            }
            Settings.canDrawOverlays(this) -> {
                SmartIslandOverlayService.start(this)
            }
            else -> {
                launchMainSettings()
            }
        }
        refreshTileState()
    }

    private fun refreshTileState() {
        val tile = qsTile ?: return
        val active = SmartIslandAccessibilityService.isRunning || SmartIslandOverlayService.isRunning
        val cfg = SmartIslandConfigStore.load(this)
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "ULTRON Island"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                !active -> "Tocar para abrir"
                cfg.gestures.slideBlocked -> "Deslize travado"
                else -> "Ativa"
            }
        }
        try {
            tile.updateTile()
        } catch (_: Throwable) {
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun launchMainSettings() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pending = PendingIntent.getActivity(
                    this,
                    4109,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                startActivityAndCollapse(pending)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        } catch (_: Throwable) {
            try {
                startActivity(intent)
            } catch (_: Throwable) {
            }
        }
    }
}
