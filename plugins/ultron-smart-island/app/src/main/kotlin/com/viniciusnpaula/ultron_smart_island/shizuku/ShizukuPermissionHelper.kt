package com.viniciusnpaula.ultron_smart_island.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.viniciusnpaula.ultron_smart_island.BuildConfig
import com.viniciusnpaula.ultron_smart_island.permissions.PermissionStatusChecker
import rikka.shizuku.Shizuku
import java.util.concurrent.Executors

enum class ShizukuStatus {
    NOT_INSTALLED,
    STOPPED,
    NEEDS_PERMISSION,
    READY,
}

class ShizukuPermissionHelper(
    private val context: Context,
    private val onStateChanged: () -> Unit,
) {
    companion object {
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        private const val REQUEST_CODE_SHIZUKU = 9401
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        mainHandler.post { onStateChanged() }
    }
    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        mainHandler.post { onStateChanged() }
    }
    private val permissionResultListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == REQUEST_CODE_SHIZUKU &&
                grantResult == PackageManager.PERMISSION_GRANTED
            ) {
                mainHandler.post { onStateChanged() }
            }
        }

    fun register() {
        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
        Shizuku.addBinderDeadListener(binderDeadListener)
        Shizuku.addRequestPermissionResultListener(permissionResultListener)
    }

    fun unregister() {
        Shizuku.removeBinderReceivedListener(binderReceivedListener)
        Shizuku.removeBinderDeadListener(binderDeadListener)
        Shizuku.removeRequestPermissionResultListener(permissionResultListener)
        executor.shutdownNow()
    }

    fun inspectStatus(): ShizukuStatus {
        if (!isShizukuInstalled()) return ShizukuStatus.NOT_INSTALLED
        val alive = try {
            Shizuku.pingBinder()
        } catch (_: Throwable) {
            false
        }
        if (!alive) return ShizukuStatus.STOPPED
        val granted = try {
            !Shizuku.isPreV11() &&
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
        return if (granted) ShizukuStatus.READY else ShizukuStatus.NEEDS_PERMISSION
    }

    fun requestPermission() {
        try {
            if (!Shizuku.isPreV11()) {
                Shizuku.requestPermission(REQUEST_CODE_SHIZUKU)
            }
        } catch (_: Throwable) {
        }
    }

    fun openShizukuApp(): Boolean {
        return try {
            val launch = context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
                ?: return false
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launch)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun applyAllPermissionsOneTap(
        onComplete: (success: Boolean, report: String) -> Unit,
    ) {
        val status = inspectStatus()
        if (status == ShizukuStatus.NEEDS_PERMISSION) {
            requestPermission()
            onComplete(false, "Autorize o acesso do ULTRON Dynamic islands no diálogo do Shizuku e toque novamente.")
            return
        }
        if (status != ShizukuStatus.READY) {
            onComplete(false, "Inicie o serviço Shizuku antes de usar o modo 1-toque.")
            return
        }

        val args = Shizuku.UserServiceArgs(
            ComponentName(context, ShizukuPermissionUserService::class.java),
        )
            .daemon(false)
            .processNameSuffix("shizuku_perms")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)

        val a11yComp = PermissionStatusChecker.accessibilityComponent(context).flattenToString()
        val notifComp =
            PermissionStatusChecker.notificationListenerComponent(context).flattenToString()
        val pkg = context.packageName

        lateinit var connection: ServiceConnection
        connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                if (binder == null || !binder.isBinderAlive) {
                    mainHandler.post {
                        onComplete(false, "Binder privilegiado do Shizuku indisponível.")
                    }
                    return
                }
                val service = IShizukuPermissionService.Stub.asInterface(binder)
                executor.execute {
                    val resultText = try {
                        service.grantAllPermissions(pkg, a11yComp, notifComp) ?: ""
                    } catch (t: Throwable) {
                        "EXEC_ERR=${t.message}"
                    } finally {
                        try {
                            Shizuku.unbindUserService(args, connection, true)
                        } catch (_: Throwable) {
                        }
                    }
                    val steps = ShizukuCommandBuilder.parseStepReport(resultText)
                    val ok = steps["NOTIFICATION_LISTENER"] == true ||
                        steps["ACCESSIBILITY"] == true ||
                        steps["OVERLAY_APPOP"] == true
                    mainHandler.post {
                        onComplete(ok, resultText)
                    }
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
            }
        }

        try {
            Shizuku.bindUserService(args, connection)
        } catch (t: Throwable) {
            onComplete(false, "Falha ao conectar UserService do Shizuku: ${t.message}")
        }
    }

    fun setHeadsUpSuppressed(
        suppressed: Boolean,
        onComplete: ((Boolean, String) -> Unit)? = null,
    ) {
        if (inspectStatus() != ShizukuStatus.READY) {
            onComplete?.invoke(false, "Shizuku não está pronto.")
            return
        }
        val args = Shizuku.UserServiceArgs(
            ComponentName(context, ShizukuPermissionUserService::class.java),
        )
            .daemon(false)
            .processNameSuffix("shizuku_perms")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)

        lateinit var connection: ServiceConnection
        connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                if (binder == null || !binder.isBinderAlive) {
                    mainHandler.post { onComplete?.invoke(false, "Binder indisponível.") }
                    return
                }
                val service = IShizukuPermissionService.Stub.asInterface(binder)
                executor.execute {
                    val resultText = try {
                        service.setHeadsUpEnabled(!suppressed) ?: ""
                    } catch (t: Throwable) {
                        "EXEC_ERR=${t.message}"
                    } finally {
                        try {
                            Shizuku.unbindUserService(args, connection, true)
                        } catch (_: Throwable) {
                        }
                    }
                    val ok = resultText.contains("=OK", ignoreCase = true)
                    mainHandler.post { onComplete?.invoke(ok, resultText) }
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {}
        }

        try {
            Shizuku.bindUserService(args, connection)
        } catch (t: Throwable) {
            onComplete?.invoke(false, t.message ?: "Erro ao conectar Shizuku")
        }
    }

    private fun isShizukuInstalled(): Boolean {
        return try {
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
        } catch (_: Throwable) {
            false
        }
    }
}
