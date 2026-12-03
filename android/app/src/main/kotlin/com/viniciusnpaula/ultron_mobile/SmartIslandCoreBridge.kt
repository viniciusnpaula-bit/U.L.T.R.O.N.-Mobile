package com.viniciusnpaula.ultron_mobile

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.security.MessageDigest

/**
 * Ponte IPC bidirecional entre o U.L.T.R.O.N. Core e o Companion APK Smart Island.
 * Protegida por validação de assinatura SHA-256 entre os dois pacotes.
 */
object SmartIslandCoreBridge {
    const val SMART_ISLAND_PACKAGE = "com.viniciusnpaula.ultron_smart_island"
    const val ACTION_CORE_STATE_UPDATE =
        "com.viniciusnpaula.ultron_smart_island.ACTION_CORE_STATE_UPDATE"
    const val ACTION_ISLAND_CANCEL =
        "com.viniciusnpaula.ultron_mobile.ACTION_ISLAND_CANCEL"
    const val ACTION_ISLAND_BARGE_IN =
        "com.viniciusnpaula.ultron_mobile.ACTION_ISLAND_BARGE_IN"
    const val ACTION_ISLAND_MUTE_TTS =
        "com.viniciusnpaula.ultron_mobile.ACTION_ISLAND_MUTE_TTS"
    const val ACTION_ISLAND_SET_MIC_MUTE =
        "com.viniciusnpaula.ultron_mobile.ACTION_ISLAND_SET_MIC_MUTE"
    const val EXTRA_ISLAND_QUICK_ACTION = "ultron_island_quick_action"
    const val EXTRA_AUDIO_LEVEL = "audioLevel"
    const val EXTRA_SUPPRESS_HEADS_UP = "suppressHeadsUp"

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var lastAudioBroadcastAtMs: Long = 0L

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun pushState(
        mode: String,
        title: String,
        subtitle: String,
        accentColor: Int? = null,
        persona: String? = null,
        audioLevel: Float? = null,
        suppressHeadsUp: Boolean? = null,
    ) {
        val ctx = appContext ?: return
        try {
            val intent = Intent(ACTION_CORE_STATE_UPDATE).apply {
                setPackage(SMART_ISLAND_PACKAGE)
                putExtra("mode", mode)
                putExtra("title", title)
                putExtra("subtitle", subtitle)
                if (accentColor != null) {
                    putExtra("accentColor", accentColor)
                }
                if (!persona.isNullOrBlank()) {
                    putExtra("persona", persona)
                }
                if (audioLevel != null) {
                    putExtra(EXTRA_AUDIO_LEVEL, audioLevel.coerceIn(0f, 1f))
                }
                if (suppressHeadsUp != null) {
                    putExtra(EXTRA_SUPPRESS_HEADS_UP, suppressHeadsUp)
                }
            }
            ctx.sendBroadcast(intent)
        } catch (_: Throwable) {
        }
    }

    fun pushAudioLevel(audioLevel: Float) {
        val now = System.currentTimeMillis()
        val level = audioLevel.coerceIn(0f, 1f)
        if (level > 0.02f && now - lastAudioBroadcastAtMs < 55L) return
        lastAudioBroadcastAtMs = now
        val ctx = appContext ?: return
        try {
            val intent = Intent(ACTION_CORE_STATE_UPDATE).apply {
                setPackage(SMART_ISLAND_PACKAGE)
                putExtra(EXTRA_AUDIO_LEVEL, level)
            }
            ctx.sendBroadcast(intent)
        } catch (_: Throwable) {
        }
    }

    fun pushHeadsUpSuppression(suppressed: Boolean) {
        val ctx = appContext ?: return
        try {
            val intent = Intent(ACTION_CORE_STATE_UPDATE).apply {
                setPackage(SMART_ISLAND_PACKAGE)
                putExtra(EXTRA_SUPPRESS_HEADS_UP, suppressed)
            }
            ctx.sendBroadcast(intent)
        } catch (_: Throwable) {
        }
    }

    fun hasSameSigningCert(context: Context, targetPackage: String): Boolean {
        val coreSig = readSigningSha256(context, context.packageName) ?: return false
        val targetSig = readSigningSha256(context, targetPackage) ?: return false
        return coreSig == targetSig
    }

    private fun readSigningSha256(context: Context, packageName: String): String? {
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

class SmartIslandCancelReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val supported = action == SmartIslandCoreBridge.ACTION_ISLAND_CANCEL ||
            action == SmartIslandCoreBridge.ACTION_ISLAND_BARGE_IN ||
            action == SmartIslandCoreBridge.ACTION_ISLAND_MUTE_TTS ||
            action == SmartIslandCoreBridge.ACTION_ISLAND_SET_MIC_MUTE
        if (!supported) return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val sender = sentFromPackage
            if (sender != null && sender != SmartIslandCoreBridge.SMART_ISLAND_PACKAGE) {
                return
            }
        }
        if (!SmartIslandCoreBridge.hasSameSigningCert(
                context,
                SmartIslandCoreBridge.SMART_ISLAND_PACKAGE,
            )
        ) {
            return
        }

        when (action) {
            SmartIslandCoreBridge.ACTION_ISLAND_CANCEL -> {
                UltronAudioService.cancelActiveVoiceTurn()
                UltronTtsHelper.stopAll()
                MainActivity.notifyStopSpeakingRequested()
                MainActivity.notifyIslandQuickAction("cancel_listen")
            }
            SmartIslandCoreBridge.ACTION_ISLAND_BARGE_IN -> {
                UltronAudioService.cancelActiveVoiceTurn()
                MainActivity.notifyStopSpeakingRequested()
                if (!UltronAudioService.userPaused) {
                    val pendingResult = goAsync()
                    val appCtx = context.applicationContext
                    Handler(Looper.getMainLooper()).postDelayed(
                        {
                            try {
                                if (!UltronAudioService.userPaused) {
                                    UltronAudioService.triggerBackgroundVoiceTurn(appCtx)
                                }
                            } finally {
                                pendingResult.finish()
                            }
                        },
                        200L,
                    )
                }
            }
            SmartIslandCoreBridge.ACTION_ISLAND_MUTE_TTS -> {
                UltronTtsHelper.stopAll()
                MainActivity.notifyStopSpeakingRequested()
            }
            SmartIslandCoreBridge.ACTION_ISLAND_SET_MIC_MUTE -> {
                val muted = intent.getBooleanExtra("muted", false)
                if (UltronAudioService.userPaused != muted) {
                    UltronAudioService.toggleSentinelPause(context)
                }
                MainActivity.notifyIslandQuickAction(
                    if (muted) "pause_sentinel" else "resume_sentinel",
                )
            }
        }
    }
}
