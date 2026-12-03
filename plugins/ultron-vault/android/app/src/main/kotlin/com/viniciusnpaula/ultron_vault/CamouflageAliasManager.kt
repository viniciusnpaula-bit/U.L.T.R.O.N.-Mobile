package com.viniciusnpaula.ultron_vault

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * Switches between the standard U.L.T.R.O.N. Vault launcher entry and the
 * disguised Camouflage Calculator launcher alias.
 */
object CamouflageAliasManager {
    private const val VAULT_ALIAS = "com.viniciusnpaula.ultron_vault.UltronVaultLauncherAlias"
    private const val CALC_ALIAS = "com.viniciusnpaula.ultron_vault.CamouflageCalculatorLauncherAlias"

    fun setCamouflageEnabled(context: Context, enabled: Boolean) {
        val pm = context.applicationContext.packageManager
        val pkg = context.packageName
        val vaultComponent = ComponentName(pkg, VAULT_ALIAS)
        val calcComponent = ComponentName(pkg, CALC_ALIAS)

        pm.setComponentEnabledSetting(
            vaultComponent,
            if (enabled) PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            else PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            PackageManager.DONT_KILL_APP,
        )
        pm.setComponentEnabledSetting(
            calcComponent,
            if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )
    }

    fun isCamouflageAliasActive(context: Context): Boolean {
        val pm = context.applicationContext.packageManager
        val calcComponent = ComponentName(context.packageName, CALC_ALIAS)
        return pm.getComponentEnabledSetting(calcComponent) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    }
}
