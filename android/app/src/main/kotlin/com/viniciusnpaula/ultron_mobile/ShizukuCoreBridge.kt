package com.viniciusnpaula.ultron_mobile

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

/**
 * Bridge fail-closed do U.L.T.R.O.N. Mobile Core para ações privilegiadas via Shizuku.
 *
 * Aceita exclusivamente comandos estritos em allowlist (notificações por app,
 * Wi-Fi, Bluetooth, trava de rotação e force-stop) após validar que o binder
 * do Shizuku está ativo e autorizado.
 */
object ShizukuCoreBridge {
    private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    private const val REQUEST_CODE = 9411
    private val PACKAGE_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$")

    fun inspectStatus(context: Context): Map<String, Any> {
        val installed = isShizukuInstalled(context)
        if (!installed) {
            return mapOf(
                "status" to "not_installed",
                "available" to false,
                "detail" to "App Shizuku não encontrado no dispositivo.",
            )
        }
        val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!alive) {
            return mapOf(
                "status" to "stopped",
                "available" to false,
                "detail" to "Shizuku instalado, mas o serviço não está rodando.",
            )
        }
        val granted = runCatching {
            !Shizuku.isPreV11() &&
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        if (!granted) {
            return mapOf(
                "status" to "needs_permission",
                "available" to false,
                "detail" to "Autorize o acesso do U.L.T.R.O.N. no app Shizuku.",
            )
        }
        return mapOf(
            "status" to "ready",
            "available" to true,
            "detail" to "Shizuku ativo e autorizado.",
        )
    }

    fun requestPermission(): Boolean {
        return runCatching {
            if (Shizuku.pingBinder() && !Shizuku.isPreV11()) {
                if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                    return true
                }
                Shizuku.requestPermission(REQUEST_CODE)
                true
            } else {
                false
            }
        }.getOrDefault(false)
    }

    fun setAppNotificationsMuted(
        context: Context,
        packageName: String,
        muted: Boolean,
    ): Map<String, Any> {
        val pkg = packageName.trim()
        if (!PACKAGE_REGEX.matches(pkg)) {
            return mapOf("success" to false, "message" to "Nome de pacote inválido.")
        }
        val opValue = if (muted) "ignore" else "allow"
        val res = runShizukuCommand(
            context,
            listOf("cmd", "appops", "set", pkg, "POST_NOTIFICATION", opValue),
        )
        return if (res.first) {
            mapOf(
                "success" to true,
                "message" to if (muted) {
                    "Notificações de $pkg silenciadas via Shizuku."
                } else {
                    "Notificações de $pkg reativadas via Shizuku."
                },
            )
        } else {
            mapOf("success" to false, "message" to res.second)
        }
    }

    fun setWifiEnabled(context: Context, enabled: Boolean): Map<String, Any> {
        val arg = if (enabled) "enable" else "disable"
        val res = runShizukuCommand(context, listOf("svc", "wifi", arg))
        return if (res.first) {
            mapOf(
                "success" to true,
                "message" to "Wi-Fi ${if (enabled) "ligado" else "desligado"} via Shizuku.",
            )
        } else {
            mapOf("success" to false, "message" to res.second)
        }
    }

    fun setBluetoothEnabled(context: Context, enabled: Boolean): Map<String, Any> {
        val arg = if (enabled) "enable" else "disable"
        val res = runShizukuCommand(context, listOf("svc", "bluetooth", arg))
        return if (res.first) {
            mapOf(
                "success" to true,
                "message" to "Bluetooth ${if (enabled) "ligado" else "desligado"} via Shizuku.",
            )
        } else {
            mapOf("success" to false, "message" to res.second)
        }
    }

    fun setRotationLocked(context: Context, locked: Boolean): Map<String, Any> {
        val value = if (locked) "0" else "1"
        val res = runShizukuCommand(
            context,
            listOf("settings", "put", "system", "accelerometer_rotation", value),
        )
        return if (res.first) {
            mapOf(
                "success" to true,
                "message" to if (locked) {
                    "Rotação de tela travada via Shizuku."
                } else {
                    "Rotação automática liberada via Shizuku."
                },
            )
        } else {
            mapOf("success" to false, "message" to res.second)
        }
    }

    fun forceStopPackage(context: Context, packageName: String): Map<String, Any> {
        val pkg = packageName.trim()
        if (!PACKAGE_REGEX.matches(pkg)) {
            return mapOf("success" to false, "message" to "Nome de pacote inválido.")
        }
        val res = runShizukuCommand(context, listOf("am", "force-stop", pkg))
        return if (res.first) {
            mapOf(
                "success" to true,
                "message" to "Processo $pkg encerrado em segundo plano via Shizuku.",
            )
        } else {
            mapOf("success" to false, "message" to res.second)
        }
    }

    private fun runShizukuCommand(
        context: Context,
        command: List<String>,
    ): Pair<Boolean, String> {
        val status = inspectStatus(context)
        if (status["available"] != true) {
            return false to (status["detail"]?.toString() ?: "Shizuku indisponível.")
        }

        return try {
            val method = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java,
            ).apply { isAccessible = true }

            val proc = method.invoke(null, command.toTypedArray(), null, null) as Process
            val out = StringBuilder()
            BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                var line = reader.readLine()
                while (line != null) {
                    if (out.isNotEmpty()) out.append('\n')
                    out.append(line)
                    line = reader.readLine()
                }
            }
            val finished = proc.waitFor(6, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroy()
                return false to "Timeout ao executar comando no Shizuku."
            }
            val code = proc.exitValue()
            if (code == 0) {
                true to (out.toString().ifBlank { "OK" })
            } else {
                false to "Shizuku retornou código $code: ${out.toString().trim()}"
            }
        } catch (t: Throwable) {
            false to "Falha segura ao executar via Shizuku: ${t.message ?: t.javaClass.simpleName}"
        }
    }

    private fun isShizukuInstalled(context: Context): Boolean {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    SHIZUKU_PACKAGE,
                    PackageManager.PackageInfoFlags.of(0L),
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
            }
            true
        }.getOrDefault(false)
    }
}
