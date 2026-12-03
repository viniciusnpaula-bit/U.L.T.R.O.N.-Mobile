package com.viniciusnpaula.ultron_mobile

import android.content.Context
import android.provider.Settings
import java.util.Locale

/**
 * Modo Banco / Blindagem Antifraude:
 * Desliga temporariamente todas as janelas flutuantes (Orbe e Ilha Dinâmica) e o serviço de
 * Acessibilidade do Core durante o uso de aplicativos bancários (sem desligar o sentinela
 * Eco-VAD), restaurando os overlays ao desativar.
 */
object BankSafeModeHelper {
    private const val PREFS_NAME = "ultron_bank_safe_prefs"
    private const val KEY_ACTIVE = "bank_safe_active"
    private const val KEY_RESTORE_ORB = "restore_orb"
    private const val KEY_RESTORE_ISLAND = "restore_island"
    private const val COMPANION_ISLAND_PKG = "com.viniciusnpaula.ultron_smart_island"

    fun isActive(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ACTIVE, false)
    }

    fun isCompanionIslandAccessibilityEnabled(context: Context): Boolean {
        return try {
            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ) ?: return false
            enabledServices.split(':').any { token ->
                token.trim().lowercase(Locale.ROOT).startsWith(COMPANION_ISLAND_PKG)
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun inspectStatus(context: Context): Map<String, Any> {
        return mapOf(
            "active" to isActive(context),
            "coreAccessibilityEnabled" to UltronAccessibilityService.isEnabled(context),
            "companionAccessibilityEnabled" to isCompanionIslandAccessibilityEnabled(context),
            "floatingOrbActive" to FloatingOrbService.isRunning,
            "dynamicIslandActive" to DynamicIslandService.isRunning,
        )
    }

    fun setBankSafeMode(context: Context, enabled: Boolean): Map<String, Any> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (enabled) {
            val wasOrbRunning = FloatingOrbService.isRunning
            val wasIslandRunning = DynamicIslandService.isRunning
            prefs.edit()
                .putBoolean(KEY_ACTIVE, true)
                .putBoolean(KEY_RESTORE_ORB, wasOrbRunning)
                .putBoolean(KEY_RESTORE_ISLAND, wasIslandRunning)
                .apply()
            FloatingOrbService.stop(context)
            DynamicIslandService.stop(context)
            if (UltronAccessibilityService.isEnabled(context)) {
                UltronAccessibilityService.disableService()
            }
        } else {
            val restoreOrb = prefs.getBoolean(KEY_RESTORE_ORB, false)
            val restoreIsland = prefs.getBoolean(KEY_RESTORE_ISLAND, false)
            prefs.edit()
                .putBoolean(KEY_ACTIVE, false)
                .putBoolean(KEY_RESTORE_ORB, false)
                .putBoolean(KEY_RESTORE_ISLAND, false)
                .apply()
            if (restoreOrb && FloatingOrbService.canDraw(context)) {
                FloatingOrbService.start(context)
            }
            if (restoreIsland && DynamicIslandService.canDraw(context)) {
                DynamicIslandService.start(context)
            }
        }
        return inspectStatus(context)
    }
}
