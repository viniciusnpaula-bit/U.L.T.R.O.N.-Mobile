package com.viniciusnpaula.ultron_vault

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import java.security.MessageDigest

/**
 * Result of validating an incoming launch intent against Contract 4.
 */
data class VaultLaunchConfig(
    val launchedFromCore: Boolean,
    val intentTrusted: Boolean,
    val primaryHex: String,
    val sfxBank: String,
    val discreetMode: Boolean,
)

interface SigningCertVerifier {
    fun readSigningSha256(packageName: String): String?

    fun hasSameSigningCert(selfPackage: String, targetPackage: String): Boolean {
        val selfSig = readSigningSha256(selfPackage) ?: return false
        val targetSig = readSigningSha256(targetPackage) ?: return false
        return selfSig == targetSig
    }
}

class AndroidSigningCertVerifier(
    private val context: Context,
) : SigningCertVerifier {
    override fun readSigningSha256(packageName: String): String? {
        return try {
            val certBytes: ByteArray? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.packageManager.getPackageInfo(
                        packageName,
                        PackageManager.PackageInfoFlags.of(
                            PackageManager.GET_SIGNING_CERTIFICATES.toLong(),
                        ),
                    )
                } else {
                    @Suppress("DEPRECATION")
                    context.packageManager.getPackageInfo(
                        packageName,
                        PackageManager.GET_SIGNING_CERTIFICATES,
                    )
                }
                val signingInfo = pkgInfo.signingInfo
                val signers = if (signingInfo?.hasMultipleSigners() == true) {
                    signingInfo.apkContentsSigners
                } else {
                    signingInfo?.signingCertificateHistory ?: signingInfo?.apkContentsSigners
                }
                signers?.firstOrNull()?.toByteArray()
            } else {
                @Suppress("DEPRECATION")
                val pkgInfo = context.packageManager.getPackageInfo(
                    packageName,
                    PackageManager.GET_SIGNATURES,
                )
                @Suppress("DEPRECATION")
                pkgInfo.signatures?.firstOrNull()?.toByteArray()
            }
            if (certBytes == null) return null
            MessageDigest.getInstance("SHA-256")
                .digest(certBytes)
                .joinToString("") { "%02x".format(it) }
        } catch (_: Throwable) {
            null
        }
    }
}

/**
 * Enforces Contract 4 unidirectional launch rules for `com.viniciusnpaula.ultron_vault.ACTION_OPEN_VAULT`:
 * - Caller signing certificate must match `com.viniciusnpaula.ultron_mobile`.
 * - Reads ONLY (`primaryHex`, `sfxBank`, `discreetMode`). Unrecognized extras are ignored.
 */
object VaultIntentContract {
    const val ACTION_OPEN_VAULT = "com.viniciusnpaula.ultron_vault.ACTION_OPEN_VAULT"
    const val CORE_PACKAGE = "com.viniciusnpaula.ultron_mobile"
    const val DEFAULT_PRIMARY_HEX = "#D92332"
    const val DEFAULT_SFX_BANK = "ultron_crimson_pulse"

    val ALLOWED_PRIMARY_HEX = setOf("#D92332", "#3E8FBF", "#F5A623")
    val ALLOWED_SFX_BANKS = setOf(
        "ultron_crimson_pulse",
        "jarvis_cobalt_chime",
        "visao_mind_harmonic",
    )
    val ALLOWED_EXTRA_KEYS = setOf("primaryHex", "sfxBank", "discreetMode")

    fun defaultConfig(
        launchedFromCore: Boolean = false,
        intentTrusted: Boolean = true,
    ): VaultLaunchConfig = VaultLaunchConfig(
        launchedFromCore = launchedFromCore,
        intentTrusted = intentTrusted,
        primaryHex = DEFAULT_PRIMARY_HEX,
        sfxBank = DEFAULT_SFX_BANK,
        discreetMode = false,
    )

    fun normalizePrimaryHex(raw: String?): String {
        val candidate = raw?.trim()?.uppercase().orEmpty()
        return if (candidate in ALLOWED_PRIMARY_HEX) candidate else DEFAULT_PRIMARY_HEX
    }

    fun normalizeSfxBank(raw: String?): String {
        val candidate = raw?.trim()?.lowercase().orEmpty()
        return if (candidate in ALLOWED_SFX_BANKS) candidate else DEFAULT_SFX_BANK
    }

    fun validateLaunch(
        action: String?,
        callerPackage: String?,
        selfPackage: String,
        rawExtras: Map<String, Any?>,
        verifier: SigningCertVerifier,
    ): VaultLaunchConfig {
        if (action != ACTION_OPEN_VAULT) {
            return defaultConfig(launchedFromCore = false, intentTrusted = true)
        }

        if (callerPackage != null && callerPackage != CORE_PACKAGE) {
            return defaultConfig(launchedFromCore = true, intentTrusted = false)
        }

        if (!verifier.hasSameSigningCert(selfPackage, CORE_PACKAGE)) {
            return defaultConfig(launchedFromCore = true, intentTrusted = false)
        }

        // Strict extra allowlist: only read primaryHex, sfxBank, discreetMode.
        val primaryHex = normalizePrimaryHex(rawExtras["primaryHex"] as? String)
        val sfxBank = normalizeSfxBank(rawExtras["sfxBank"] as? String)
        val discreetMode = (rawExtras["discreetMode"] as? Boolean) ?: false

        return VaultLaunchConfig(
            launchedFromCore = true,
            intentTrusted = true,
            primaryHex = primaryHex,
            sfxBank = sfxBank,
            discreetMode = discreetMode,
        )
    }

    fun validateIntent(
        context: Context,
        intent: Intent?,
        callerPackage: String?,
        verifier: SigningCertVerifier = AndroidSigningCertVerifier(context),
    ): VaultLaunchConfig {
        if (intent == null || intent.action != ACTION_OPEN_VAULT) {
            return defaultConfig(launchedFromCore = false, intentTrusted = true)
        }
        val bundle = intent.extras
        val filteredExtras = mutableMapOf<String, Any?>()
        if (bundle != null) {
            for (key in ALLOWED_EXTRA_KEYS) {
                if (bundle.containsKey(key)) {
                    @Suppress("DEPRECATION")
                    filteredExtras[key] = bundle.get(key)
                }
            }
        }
        return validateLaunch(
            action = intent.action,
            callerPackage = callerPackage,
            selfPackage = context.packageName,
            rawExtras = filteredExtras,
            verifier = verifier,
        )
    }
}
