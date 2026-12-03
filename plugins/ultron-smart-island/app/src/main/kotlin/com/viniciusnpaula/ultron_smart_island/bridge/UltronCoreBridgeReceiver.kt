package com.viniciusnpaula.ultron_smart_island.bridge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.viniciusnpaula.ultron_smart_island.model.SmartIslandStateStore

/**
 * Ponte de estado enviada pelo U.L.T.R.O.N. Core via Broadcast com validação
 * criptográfica da assinatura do APK remetente.
 */
class UltronCoreBridgeReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_CORE_STATE_UPDATE =
            "com.viniciusnpaula.ultron_smart_island.ACTION_CORE_STATE_UPDATE"
        const val EXTRA_MODE = "mode"
        const val EXTRA_TITLE = "title"
        const val EXTRA_SUBTITLE = "subtitle"
        const val EXTRA_ACCENT_COLOR = "accentColor"
        const val EXTRA_PERSONA = "persona"
        const val EXTRA_AUDIO_LEVEL = "audioLevel"
        const val EXTRA_SUPPRESS_HEADS_UP = "suppressHeadsUp"
    }

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_CORE_STATE_UPDATE) return

        // Fail-closed: exige que o U.L.T.R.O.N. Core tenha a mesma assinatura criptográfica.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val sender = sentFromPackage
            if (sender != null && sender != SignatureVerifier.CORE_PACKAGE_NAME) {
                return
            }
        }
        if (!SignatureVerifier.hasSameSigningCert(context, SignatureVerifier.CORE_PACKAGE_NAME)) {
            return
        }

        if (intent.hasExtra(EXTRA_AUDIO_LEVEL)) {
            val audio = intent.getFloatExtra(EXTRA_AUDIO_LEVEL, 0f)
            SmartIslandStateStore.updateAudioLevel(audio)
        }

        if (intent.hasExtra(EXTRA_SUPPRESS_HEADS_UP)) {
            val suppressed = intent.getBooleanExtra(EXTRA_SUPPRESS_HEADS_UP, false)
            SmartIslandStateStore.updateHeadsUpSuppression(suppressed)
        }

        if (intent.hasExtra(EXTRA_MODE) || intent.hasExtra(EXTRA_TITLE) || intent.hasExtra(EXTRA_PERSONA)) {
            val mode = intent.getStringExtra(EXTRA_MODE) ?: "idle"
            val title = intent.getStringExtra(EXTRA_TITLE) ?: ""
            val subtitle = intent.getStringExtra(EXTRA_SUBTITLE) ?: ""
            val persona = intent.getStringExtra(EXTRA_PERSONA)
            val accentColor = if (intent.hasExtra(EXTRA_ACCENT_COLOR)) {
                intent.getIntExtra(EXTRA_ACCENT_COLOR, 0)
            } else {
                null
            }

            SmartIslandStateStore.updateFromCore(
                modeName = mode,
                title = title,
                subtitle = subtitle,
                accentColor = accentColor,
                persona = persona,
            )
        }
    }
}
