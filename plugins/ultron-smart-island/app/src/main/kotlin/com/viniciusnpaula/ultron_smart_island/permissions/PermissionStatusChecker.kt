package com.viniciusnpaula.ultron_smart_island.permissions

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import com.viniciusnpaula.ultron_smart_island.service.SmartIslandAccessibilityService
import com.viniciusnpaula.ultron_smart_island.service.SmartIslandNotificationService

data class PermissionSnapshot(
    val accessibilityEnabled: Boolean,
    val notificationListenerEnabled: Boolean,
    val ignoringBatteryOptimizations: Boolean,
    val canDrawOverlays: Boolean,
    val queryAllPackagesGranted: Boolean,
    val needsRestrictedSettingsHint: Boolean,
) {
    val allCoreGranted: Boolean
        get() = accessibilityEnabled &&
            notificationListenerEnabled &&
            ignoringBatteryOptimizations &&
            canDrawOverlays &&
            queryAllPackagesGranted
}

object PermissionStatusChecker {
    fun inspect(context: Context): PermissionSnapshot {
        val accessibility = isAccessibilityServiceEnabled(context)
        val notifications = isNotificationListenerEnabled(context)
        val battery = isIgnoringBatteryOptimizations(context)
        val overlay = Settings.canDrawOverlays(context)
        val queryPackages = hasQueryAllPackagesDeclared(context)
        val needsRestrictedHint = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !accessibility
        return PermissionSnapshot(
            accessibilityEnabled = accessibility,
            notificationListenerEnabled = notifications,
            ignoringBatteryOptimizations = battery,
            canDrawOverlays = overlay,
            queryAllPackagesGranted = queryPackages,
            needsRestrictedSettingsHint = needsRestrictedHint,
        )
    }

    fun accessibilityComponent(context: Context): ComponentName =
        ComponentName(context.packageName, SmartIslandAccessibilityService::class.java.name)

    fun notificationListenerComponent(context: Context): ComponentName =
        ComponentName(context.packageName, SmartIslandNotificationService::class.java.name)

    fun isAccessibilityServiceEnabled(context: Context): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        )
        return isComponentEnabledInSetting(
            enabledSetting = enabled,
            packageName = context.packageName,
            className = SmartIslandAccessibilityService::class.java.name,
        )
    }

    fun isNotificationListenerEnabled(context: Context): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners",
        )
        return isComponentEnabledInSetting(
            enabledSetting = enabled,
            packageName = context.packageName,
            className = SmartIslandNotificationService::class.java.name,
        )
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun hasQueryAllPackagesDeclared(context: Context): Boolean {
        return try {
            val flags = PackageManager.GET_PERMISSIONS
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(flags.toLong()),
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, flags)
            }
            info.requestedPermissions?.contains(Manifest.permission.QUERY_ALL_PACKAGES) == true
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Comparação pura de componente flattened (`pkg/pkg.Cls` ou `pkg/.Cls`) dentro da lista
     * separada por `:` armazenada em `Settings.Secure`.
     */
    fun isComponentEnabledInSetting(
        enabledSetting: String?,
        packageName: String,
        className: String,
    ): Boolean {
        if (enabledSetting.isNullOrBlank()) return false
        val expectedFull = "$packageName/$className"
        val shortName = if (className.startsWith("$packageName.")) {
            className.removePrefix(packageName)
        } else {
            className
        }
        val expectedShort = "$packageName/$shortName"
        return enabledSetting
            .split(':')
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .any { item ->
                item.equals(expectedFull, ignoreCase = true) ||
                    item.equals(expectedShort, ignoreCase = true)
            }
    }

    fun buildAccessibilitySettingsIntent(): Intent =
        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun buildNotificationListenerSettingsIntent(): Intent =
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    @SuppressLint("BatteryLife")
    fun buildBatteryOptimizationIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun buildOverlayPermissionIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun buildAppDetailsSettingsIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
