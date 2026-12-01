package com.viniciusnpaula.ultron_smart_island.service

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.media.AudioManager
import android.os.Build
import com.viniciusnpaula.ultron_smart_island.model.SmartIslandConfigStore
import com.viniciusnpaula.ultron_smart_island.model.SmartIslandStateStore

/**
 * Monitora eventos de sistema (carregamento, bateria fraca, modo silencioso/vibração,
 * fones/Bluetooth) e aplica a tabela de cores configurável pelo usuário na pílula.
 */
class SystemEventMonitor(private val context: Context) {

    companion object {
        fun resolvePersonaColorHex(persona: String?): String {
            val clean = persona?.trim()?.uppercase().orEmpty()
            return when {
                clean.contains("JARVIS") -> "#38BDF8"
                clean.contains("VISAO") || clean.contains("VISÃO") -> "#F59E0B"
                clean.contains("EDITH") -> "#22C55E"
                else -> "#F10D28"
            }
        }

        fun parseColorSafe(hex: String?, fallback: Int): Int {
            if (hex.isNullOrBlank()) return fallback
            return try {
                Color.parseColor(hex.trim())
            } catch (_: Throwable) {
                fallback
            }
        }
    }

    private var registered = false
    private var lastChargingState: Boolean? = null
    private var lastLowBatteryAlerted = false
    private var lastRingerMode: Int? = null
    private var lastHeadsetState: Int? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            val tools = SmartIslandConfigStore.load(context).tools

            when (action) {
                AudioManager.RINGER_MODE_CHANGED_ACTION -> {
                    val mode = intent.getIntExtra(AudioManager.EXTRA_RINGER_MODE, -1)
                    if (lastRingerMode != null && lastRingerMode != mode) {
                        val color = parseColorSafe(tools.systemAlertColor, Color.parseColor("#F59E0B"))
                        val label = when (mode) {
                            AudioManager.RINGER_MODE_SILENT -> "Modo Silencioso"
                            AudioManager.RINGER_MODE_VIBRATE -> "Modo Vibração"
                            AudioManager.RINGER_MODE_NORMAL -> "Som Ativado"
                            else -> return
                        }
                        SmartIslandStateStore.updateSystemEvent(label, "Perfil de áudio alterado", color)
                    }
                    lastRingerMode = mode
                }

                Intent.ACTION_HEADSET_PLUG -> {
                    val state = intent.getIntExtra("state", -1)
                    if (lastHeadsetState != null && lastHeadsetState != state && state == 1) {
                        val color = parseColorSafe(tools.bluetoothColor, Color.parseColor("#38BDF8"))
                        SmartIslandStateStore.updateSystemEvent(
                            "Fones Conectados",
                            "Áudio roteado para fone",
                            color,
                        )
                    }
                    lastHeadsetState = state
                }

                BluetoothDevice.ACTION_ACL_CONNECTED -> {
                    val color = parseColorSafe(tools.bluetoothColor, Color.parseColor("#38BDF8"))
                    SmartIslandStateStore.updateSystemEvent(
                        "Dispositivo Bluetooth",
                        "Conexão pareada",
                        color,
                    )
                }
            }
        }
    }

    fun start() {
        if (registered) return
        val filter = IntentFilter().apply {
            addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
            addAction(Intent.ACTION_HEADSET_PLUG)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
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
        if (!registered) return
        registered = false
        try {
            context.unregisterReceiver(receiver)
        } catch (_: Throwable) {
        }
    }
}
