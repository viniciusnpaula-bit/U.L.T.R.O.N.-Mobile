package com.viniciusnpaula.ultron_mobile

import android.content.Context

data class NativeWorkflowRunResult(
    val status: String, // "EXECUTED" | "PARTIAL_ACTION_NEEDED" | "FAILED"
    val logs: List<String>,
    val needsBluetoothSettings: Boolean = false,
)

/**
 * Executor nativo Kotlin para fluxos agendados 100% seguros (whitelist local),
 * permitindo execução real em 2º plano pelo [WorkflowAlarmReceiver] mesmo com o app fechado.
 *
 * Qualquer fluxo contendo ações sensíveis, críticas, de rede, Desktop LAN, WhatsApp ou Skills
 * retorna `false` em [canExecuteFullyNatively], mantendo o bloqueio fail-closed via AuthGate.
 */
object WorkflowNativeExecutor {

    private val actionTagRegex = Regex(
        """\[(?:ACTION:((?:(?:\[\s*[xX ]?\s*\])|[^\]])+)|HTTP:(GET|POST|PUT|PATCH|DELETE):([^\]]+))\]""",
        RegexOption.IGNORE_CASE,
    )

    private val safeNativeWhitelist = setOf(
        "BLUETOOTH_OFF",
        "BLUETOOTH_ON",
        "BLUETOOTH_TOGGLE",
        "TORCH_ON",
        "TORCH_OFF",
        "TORCH_TOGGLE",
        "VOLUME_SET",
        "VOLUME_UP",
        "VOLUME_DOWN",
        "VOLUME_MUTE",
        "VOLUME_UNMUTE",
        "RINGER_SILENT",
        "RINGER_VIBRATE",
        "RINGER_NORMAL",
        "RINGER_MODE",
        "MEDIA_PLAY",
        "MEDIA_PAUSE",
        "MEDIA_PLAY_PAUSE",
        "MEDIA_NEXT",
        "MEDIA_PREVIOUS",
        "MEDIA_STOP",
        "OPEN_APP",
        "OPEN_CAMERA",
        "OPEN_SETTINGS",
        "VIBRATE",
        "NOTE",
        "INBOX",
    )

    fun extractActionTags(stepsPayload: String): List<String> =
        actionTagRegex.findAll(stepsPayload).map { it.value }.toList()

    fun canExecuteFullyNatively(stepsPayload: String): Boolean {
        val tags = extractActionTags(stepsPayload)
        if (tags.isEmpty()) return false
        for (tag in tags) {
            val match = actionTagRegex.find(tag) ?: return false
            if (match.groupValues[2].isNotEmpty()) {
                // Tag HTTP:* nunca executa nativamente em 2º plano sem AuthGate
                return false
            }
            val inner = match.groupValues[1].trim()
            val op = inner.split(':').firstOrNull()?.trim()?.uppercase().orEmpty()
            if (op !in safeNativeWhitelist) {
                return false
            }
        }
        return true
    }

    fun executeSteps(context: Context, stepsPayload: String): NativeWorkflowRunResult {
        val tags = extractActionTags(stepsPayload)
        if (tags.isEmpty()) {
            return NativeWorkflowRunResult(
                status = "FAILED",
                logs = listOf("Nenhuma ação válida encontrada no fluxo."),
            )
        }

        val logs = mutableListOf<String>()
        var anyFailed = false
        var needsBtSettings = false

        for (tag in tags) {
            val match = actionTagRegex.find(tag) ?: continue
            val inner = match.groupValues[1].trim()
            val parts = inner.split(':')
            val cmd = parts.firstOrNull()?.trim()?.uppercase().orEmpty()
            val arg1 = parts.getOrNull(1)?.trim().orEmpty()

            try {
                when (cmd) {
                    "BLUETOOTH_OFF", "BLUETOOTH_ON", "BLUETOOTH_TOGGLE" -> {
                        val res = when (cmd) {
                            "BLUETOOTH_OFF" -> DeviceHardwareHelper.setBluetoothState(context, false)
                            "BLUETOOTH_ON" -> DeviceHardwareHelper.setBluetoothState(context, true)
                            else -> DeviceHardwareHelper.toggleBluetooth(context)
                        }
                        if (res.confirmed) {
                            logs.add(
                                if (res.currentEnabled) "🦷 Bluetooth ligado (${res.method})"
                                else "🦷 Bluetooth desligado (${res.method})",
                            )
                        } else if (res.status == "needs_user_action") {
                            needsBtSettings = true
                            logs.add("⚠️ ${res.detail}")
                        } else {
                            anyFailed = true
                            logs.add("❌ ${res.detail}")
                        }
                    }

                    "TORCH_ON" -> {
                        DeviceHardwareHelper.setTorch(context, true)
                        logs.add("🔦 Lanterna ligada")
                    }

                    "TORCH_OFF" -> {
                        DeviceHardwareHelper.setTorch(context, false)
                        logs.add("🔦 Lanterna desligada")
                    }

                    "TORCH_TOGGLE" -> {
                        val on = DeviceHardwareHelper.toggleTorch(context)
                        logs.add("🔦 Lanterna: ${if (on) "ON" else "OFF"}")
                    }

                    "VOLUME_SET" -> {
                        val v = (arg1.toIntOrNull() ?: 50).coerceIn(0, 100)
                        val updated = DeviceHardwareHelper.setMediaVolumePercent(context, v, showUi = false)
                        logs.add("🔊 Volume: $updated%")
                    }

                    "VOLUME_UP" -> {
                        val updated = DeviceHardwareHelper.adjustMediaVolume(context, "up", showUi = false)
                        logs.add("🔊 Volume: $updated%")
                    }

                    "VOLUME_DOWN" -> {
                        val updated = DeviceHardwareHelper.adjustMediaVolume(context, "down", showUi = false)
                        logs.add("🔉 Volume: $updated%")
                    }

                    "VOLUME_MUTE" -> {
                        DeviceHardwareHelper.adjustMediaVolume(context, "mute", showUi = false)
                        logs.add("🔇 Áudio silenciado")
                    }

                    "VOLUME_UNMUTE" -> {
                        val updated = DeviceHardwareHelper.adjustMediaVolume(context, "unmute", showUi = false)
                        logs.add("🔊 Som reativado ($updated%)")
                    }

                    "RINGER_SILENT", "RINGER_VIBRATE", "RINGER_NORMAL", "RINGER_MODE" -> {
                        val modeArg = when (cmd) {
                            "RINGER_SILENT" -> "silent"
                            "RINGER_VIBRATE" -> "vibrate"
                            "RINGER_NORMAL" -> "normal"
                            else -> arg1.ifBlank { "silent" }
                        }
                        val res = DeviceHardwareHelper.setRingerMode(context, modeArg)
                        logs.add("🔕 ${res["detail"] ?: "Modo de som atualizado"}")
                    }

                    "MEDIA_PLAY", "MEDIA_PAUSE", "MEDIA_PLAY_PAUSE", "MEDIA_NEXT", "MEDIA_PREVIOUS", "MEDIA_STOP" -> {
                        val actionName = when (cmd) {
                            "MEDIA_PLAY" -> "play"
                            "MEDIA_PAUSE" -> "pause"
                            "MEDIA_PLAY_PAUSE" -> "play_pause"
                            "MEDIA_NEXT" -> "next"
                            "MEDIA_PREVIOUS" -> "previous"
                            else -> "stop"
                        }
                        val mRes = DeviceHardwareHelper.dispatchMediaControlVerified(
                            context,
                            actionName,
                            autoLaunchIfClosed = false,
                        )
                        logs.add(
                            when (mRes.status) {
                                "confirmed" -> "🎵 $cmd confirmado"
                                "no_active_session" -> "⚠️ $cmd: nenhuma mídia ativa"
                                else -> "❔ $cmd: ${mRes.detail}"
                            },
                        )
                    }

                    "OPEN_CAMERA" -> {
                        val launch = DeviceHardwareHelper.launchInstalledAppWithStatus(context, "camera")
                        logs.add(if (launch.openedImmediately) "📷 Câmera aberta" else "🔒 Atalho Câmera na notificação")
                    }

                    "OPEN_APP" -> if (arg1.isNotEmpty()) {
                        val launch = DeviceHardwareHelper.launchInstalledAppWithStatus(context, arg1)
                        logs.add(
                            if (launch.openedImmediately) "📱 App aberto: ${launch.label}"
                            else "🔒 Atalho ${launch.label} na notificação",
                        )
                    }

                    "OPEN_SETTINGS" -> {
                        val target = arg1.ifEmpty { "general" }
                        val ok = DeviceHardwareHelper.openSettingsPanel(context, target)
                        logs.add(if (ok) "⚙️ Configurações abertas ($target)" else "🔒 Atalho Configurações na notificação")
                    }

                    "VIBRATE" -> {
                        DeviceHardwareHelper.triggerVibration(context, 280L)
                        logs.add("📳 Vibração executada")
                    }

                    "NOTE" -> {
                        val body = parts.drop(1).joinToString(":").trim()
                        if (body.isNotEmpty()) {
                            DeviceHardwareHelper.appendObsidianEntry(context, "Diario", "", body)
                            logs.add("📝 Nota salva no Obsidian")
                        }
                    }

                    "INBOX" -> {
                        val body = parts.drop(1).joinToString(":").trim()
                        if (body.isNotEmpty()) {
                            DeviceHardwareHelper.appendObsidianEntry(context, "Inbox", "", body)
                            logs.add("💡 Ideia salva no Inbox")
                        }
                    }

                    else -> {
                        anyFailed = true
                        logs.add("🚫 Ação $cmd não suportada nativamente em 2º plano.")
                    }
                }
            } catch (e: Throwable) {
                anyFailed = true
                logs.add("❌ Falha em $cmd: ${e.message ?: e.javaClass.simpleName}")
            }
        }

        val status = when {
            needsBtSettings -> "PARTIAL_ACTION_NEEDED"
            anyFailed && logs.none { it.startsWith("🦷") || it.startsWith("🔦") || it.startsWith("🔊") || it.startsWith("🔕") || it.startsWith("🎵") || it.startsWith("📝") } -> "FAILED"
            anyFailed -> "PARTIAL_ACTION_NEEDED"
            else -> "EXECUTED"
        }

        return NativeWorkflowRunResult(
            status = status,
            logs = logs,
            needsBluetoothSettings = needsBtSettings,
        )
    }
}
