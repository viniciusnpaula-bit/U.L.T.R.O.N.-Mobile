package com.viniciusnpaula.ultron_smart_island.bridge

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.security.MessageDigest

data class CoreLinkStatus(
    val coreInstalled: Boolean,
    val sameSigningCert: Boolean,
    val coreVersionName: String?,
    val coreCertSha256: String?,
    val pluginCertSha256: String?,
)

object SignatureVerifier {
    const val CORE_PACKAGE_NAME = "com.viniciusnpaula.ultron_mobile"

    fun inspectCoreLink(context: Context): CoreLinkStatus {
        val coreInfo = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    CORE_PACKAGE_NAME,
                    PackageManager.PackageInfoFlags.of(0L),
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(CORE_PACKAGE_NAME, 0)
            }
        } catch (_: Throwable) {
            null
        }
        val pluginSig = readSigningSha256(context, context.packageName)
        val coreSig = if (coreInfo != null) {
            readSigningSha256(context, CORE_PACKAGE_NAME)
        } else {
            null
        }
        return CoreLinkStatus(
            coreInstalled = coreInfo != null,
            sameSigningCert = pluginSig != null && coreSig != null && pluginSig == coreSig,
            coreVersionName = coreInfo?.versionName,
            coreCertSha256 = coreSig,
            pluginCertSha256 = pluginSig,
        )
    }

    fun hasSameSigningCert(context: Context, targetPackage: String): Boolean {
        val pluginSig = readSigningSha256(context, context.packageName) ?: return false
        val targetSig = readSigningSha256(context, targetPackage) ?: return false
        return pluginSig == targetSig
    }

    fun readSigningSha256(context: Context, packageName: String): String? {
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
