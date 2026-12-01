package com.viniciusnpaula.ultron_smart_island.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import com.viniciusnpaula.ultron_smart_island.model.SmartIslandConfigStore
import com.viniciusnpaula.ultron_smart_island.model.SmartIslandStateStore
import com.viniciusnpaula.ultron_smart_island.ui.IslandDesignTokens
import kotlin.math.abs

enum class PowerAlertMode {
    NORMAL,
    CHARGING,
    LOW_BATTERY,
    POWER_SAVER,
}

data class ChargingTelemetry(
    val isCharging: Boolean = false,
    val batteryPct: Int = 100,
    val watts: Float = 0f,
    val mode: PowerAlertMode = PowerAlertMode.NORMAL,
    val isPowerSave: Boolean = false,
    val updatedAtMs: Long = System.currentTimeMillis(),
)

/**
 * Monitora energia em 3 modos (Carregando, Bateria Fraca <= 20% e Economia de Bateria),
 * calcula potência após handshake USB-PD de 500ms, aplica debounce de 1.2s e aciona
 * a onda transitória na borda USB-C ao plugar o cabo.
 */
class ChargingStateMonitor(
    private val context: Context,
    private val onUsbPlugged: ((accentColor: Int) -> Unit)? = null,
) {
    companion object {
        const val DEBOUNCE_MS = 1200L
        const val USB_PD_HANDSHAKE_MS = 500L

        fun calculatePowerWatts(voltageMv: Int, currentMicroAmps: Long): Float {
            if (voltageMv <= 0 || currentMicroAmps == 0L) return 0f
            val watts = (voltageMv.toDouble() * abs(currentMicroAmps).toDouble()) / 1_000_000_000.0
            return watts.toFloat().coerceIn(0f, 240f)
        }

        fun resolvePowerAlertMode(
            isCharging: Boolean,
            batteryPct: Int,
            isPowerSaveMode: Boolean,
        ): PowerAlertMode {
            return when {
                isCharging -> PowerAlertMode.CHARGING
                batteryPct in 1..20 -> PowerAlertMode.LOW_BATTERY
                isPowerSaveMode -> PowerAlertMode.POWER_SAVER
                else -> PowerAlertMode.NORMAL
            }
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val batteryManager =
        context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
    private val powerManager =
        context.getSystemService(Context.POWER_SERVICE) as? PowerManager

    private var registered = false
    private var lastChargingState: Boolean? = null
    private var lastPlugTransitionMs = 0L
    private var lastVoltageMv = 0
    private var lastPct = 100
    private var lastMode: PowerAlertMode = PowerAlertMode.NORMAL

    private val handshakeRunnable = Runnable {
        val currentUa = readCurrentMicroAmps()
        val watts = calculatePowerWatts(lastVoltageMv, currentUa)
        val powerSave = powerManager?.isPowerSaveMode == true
        val mode = resolvePowerAlertMode(lastChargingState == true, lastPct, powerSave)
        SmartIslandStateStore.updateCharging(
            ChargingTelemetry(
                isCharging = lastChargingState == true,
                batteryPct = lastPct,
                watts = watts,
                mode = mode,
                isPowerSave = powerSave,
                updatedAtMs = System.currentTimeMillis(),
            ),
        )
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            val cfg = SmartIslandConfigStore.load(context)
            when (action) {
                Intent.ACTION_BATTERY_CHANGED -> {
                    val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                    val voltage = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)
                    val pct = ((level * 100) / scale).coerceIn(0, 100)
                    val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                        status == BatteryManager.BATTERY_STATUS_FULL
                    val powerSave = powerManager?.isPowerSaveMode == true

                    lastVoltageMv = voltage
                    lastPct = pct
                    val now = System.currentTimeMillis()
                    val prevCharging = lastChargingState
                    val plugEdge = prevCharging != null && prevCharging != charging &&
                        (now - lastPlugTransitionMs) >= DEBOUNCE_MS

                    if (prevCharging == null || prevCharging != charging) {
                        lastChargingState = charging
                        if (plugEdge) {
                            lastPlugTransitionMs = now
                            if (charging) {
                                val accent = SystemEventMonitor.parseColorSafe(
                                    cfg.tools.chargingColor,
                                    IslandDesignTokens.POWER_CHARGING,
                                )
                                SmartIslandStateStore.updateSystemEvent(
                                    if (status == BatteryManager.BATTERY_STATUS_FULL) {
                                        "Bateria cheia ($pct%)"
                                    } else {
                                        "Carregando ($pct%)"
                                    },
                                    "Energia conectada",
                                    accent,
                                )
                                if (cfg.appearance.chargingEdgeSurgeEnabled) {
                                    onUsbPlugged?.invoke(accent)
                                }
                                mainHandler.removeCallbacks(handshakeRunnable)
                                mainHandler.postDelayed(handshakeRunnable, USB_PD_HANDSHAKE_MS)
                            }
                        }
                    }

                    val mode = resolvePowerAlertMode(charging, pct, powerSave)
                    if (mode != lastMode && mode == PowerAlertMode.LOW_BATTERY) {
                        val lowColor = SystemEventMonitor.parseColorSafe(
                            cfg.tools.lowBatteryColor,
                            IslandDesignTokens.POWER_LOW_BATTERY,
                        )
                        SmartIslandStateStore.updateSystemEvent(
                            "Bateria fraca ($pct%)",
                            "Conecte o carregador",
                            lowColor,
                        )
                    } else if (mode != lastMode && mode == PowerAlertMode.POWER_SAVER) {
                        SmartIslandStateStore.updateSystemEvent(
                            "Economia de energia ($pct%)",
                            "Modo econômico ativo",
                            IslandDesignTokens.POWER_SAVER_AMBER,
                        )
                    }
                    lastMode = mode

                    val currentUa = readCurrentMicroAmps()
                    val watts = if (charging) calculatePowerWatts(voltage, currentUa) else 0f
                    SmartIslandStateStore.updateCharging(
                        ChargingTelemetry(
                            isCharging = charging,
                            batteryPct = pct,
                            watts = watts,
                            mode = mode,
                            isPowerSave = powerSave,
                            updatedAtMs = now,
                        ),
                    )
                }

                PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> {
                    val powerSave = powerManager?.isPowerSaveMode == true
                    val charging = lastChargingState == true
                    val mode = resolvePowerAlertMode(charging, lastPct, powerSave)
                    if (mode == PowerAlertMode.POWER_SAVER && lastMode != PowerAlertMode.POWER_SAVER) {
                        SmartIslandStateStore.updateSystemEvent(
                            "Economia de energia ($lastPct%)",
                            "Modo econômico ativo",
                            IslandDesignTokens.POWER_SAVER_AMBER,
                        )
                    }
                    lastMode = mode
                    SmartIslandStateStore.updateCharging(
                        ChargingTelemetry(
                            isCharging = charging,
                            batteryPct = lastPct,
                            watts = if (charging) calculatePowerWatts(lastVoltageMv, readCurrentMicroAmps()) else 0f,
                            mode = mode,
                            isPowerSave = powerSave,
                            updatedAtMs = System.currentTimeMillis(),
                        ),
                    )
                }
            }
        }
    }

    private fun readCurrentMicroAmps(): Long {
        return try {
            val bm = batteryManager ?: return 0L
            val nowVal = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
            if (nowVal != Long.MIN_VALUE && nowVal != 0L) {
                nowVal
            } else {
                val avgVal = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE)
                if (avgVal == Long.MIN_VALUE) 0L else avgVal
            }
        } catch (_: Throwable) {
            0L
        }
    }

    fun start() {
        if (registered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                context.registerReceiver(receiver, filter)
            }
            registered = true
        } catch (_: Throwable) {
            registered = false
        }
    }

    fun stop() {
        mainHandler.removeCallbacks(handshakeRunnable)
        if (!registered) return
        registered = false
        try {
            context.unregisterReceiver(receiver)
        } catch (_: Throwable) {
        }
    }
}
