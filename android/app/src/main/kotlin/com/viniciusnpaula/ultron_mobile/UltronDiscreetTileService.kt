package com.viniciusnpaula.ultron_mobile

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * Tile rápido na barra do Android para alternar o Modo Público / Discreto
 * (Auto -> Silencioso -> Voz Ativa) sem abrir o aplicativo (Fase 1.2).
 */
class UltronDiscreetTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        DiscreetModeStore.cycleMode(this)
        DeviceHardwareHelper.triggerDeterministicHaptic(
            this,
            DeviceHardwareHelper.HapticOutcome.CONFIRMED,
        )
        refreshTile()
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val status = DiscreetModeStore.evaluate(this)
        tile.label = "ULTRON Discreto"
        tile.state = if (status.effectiveSilent) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when (status.mode) {
                DiscreetModeStore.MODE_MANUAL_ON -> "Silencioso (Manual)"
                DiscreetModeStore.MODE_MANUAL_OFF -> "Voz Ativa (Manual)"
                else -> if (status.effectiveSilent) "Auto (Silencioso)" else "Auto (Voz)"
            }
        }
        tile.updateTile()
    }
}
