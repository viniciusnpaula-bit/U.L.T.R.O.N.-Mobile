package com.viniciusnpaula.ultron_smart_island.shizuku

import android.content.Context
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Executa comandos de concessão de permissões sob privilégios do Shizuku (ADB shell/root).
 */
class ShizukuPermissionUserService : IShizukuPermissionService.Stub {

    @Suppress("unused")
    constructor()

    @Suppress("unused")
    constructor(@Suppress("UNUSED_PARAMETER") context: Context)

    override fun destroy() {
        exitProcess(0)
    }

    override fun grantAllPermissions(
        packageName: String?,
        accessibilityComponent: String?,
        notificationListenerComponent: String?,
    ): String {
        val pkg = packageName?.trim().orEmpty()
        val a11y = accessibilityComponent?.trim().orEmpty()
        val notif = notificationListenerComponent?.trim().orEmpty()

        if (!ShizukuCommandBuilder.isValidPackageName(pkg) ||
            !ShizukuCommandBuilder.isValidComponentName(a11y) ||
            !ShizukuCommandBuilder.isValidComponentName(notif)
        ) {
            return "VALIDATION=ERR:invalid_package_or_component"
        }

        val log = StringBuilder()

        val notifRes = exec(listOf("cmd", "notification", "allow_listener", notif))
        log.appendLine("NOTIFICATION_LISTENER=${formatResult(notifRes)}")

        val currentA11y = exec(listOf("settings", "get", "secure", "enabled_accessibility_services"))
        val mergedA11y = ShizukuCommandBuilder.mergeAccessibilityServices(currentA11y.output, a11y)
        val putServices = exec(
            listOf("settings", "put", "secure", "enabled_accessibility_services", mergedA11y),
        )
        val enableMaster = exec(listOf("settings", "put", "secure", "accessibility_enabled", "1"))
        val a11yOk = putServices.exitCode == 0 && enableMaster.exitCode == 0
        log.appendLine(
            "ACCESSIBILITY=${if (a11yOk) "OK" else "WARN:put=${putServices.exitCode},master=${enableMaster.exitCode}"}",
        )

        val batteryRes = exec(listOf("dumpsys", "deviceidle", "whitelist", "+$pkg"))
        log.appendLine("BATTERY_WHITELIST=${formatResult(batteryRes)}")

        val overlayRes = exec(listOf("appops", "set", pkg, "SYSTEM_ALERT_WINDOW", "allow"))
        log.appendLine("OVERLAY_APPOP=${formatResult(overlayRes)}")

        // Em Android 13+, libera também configurações restritas caso aplicável ao sideloading.
        val restrictedRes = exec(listOf("appops", "set", pkg, "ACCESS_RESTRICTED_SETTINGS", "allow"))
        log.appendLine("RESTRICTED_SETTINGS=${formatResult(restrictedRes)}")

        return log.toString().trim()
    }

    override fun setHeadsUpEnabled(enabled: Boolean): String {
        val value = if (enabled) "1" else "0"
        val res = exec(listOf("settings", "put", "global", "heads_up_notifications_enabled", value))
        return "HEADS_UP=${formatResult(res)}"
    }

    private data class ExecResult(
        val exitCode: Int,
        val output: String,
    )

    private fun exec(command: List<String>): ExecResult {
        return try {
            val process = ProcessBuilder(command)
                .redirectErrorStream(true)
                .start()
            val out = StringBuilder()
            BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                var line = reader.readLine()
                while (line != null) {
                    if (out.isNotEmpty()) out.append('\n')
                    out.append(line)
                    line = reader.readLine()
                }
            }
            val finished = process.waitFor(8, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                return ExecResult(-1, "timeout")
            }
            ExecResult(process.exitValue(), out.toString().trim())
        } catch (t: Throwable) {
            ExecResult(-1, t.message ?: "error")
        }
    }

    private fun formatResult(res: ExecResult): String {
        return if (res.exitCode == 0) {
            "OK"
        } else {
            val clean = res.output.replace('\n', ' ').take(120)
            "WARN:code=${res.exitCode} $clean".trim()
        }
    }
}
