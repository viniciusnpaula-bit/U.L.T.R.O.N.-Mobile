package com.viniciusnpaula.ultron_vault

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import java.util.concurrent.ConcurrentHashMap

enum class VaultSfxEvent(val id: String, val rawName: String) {
    VAULT_UNLOCK("vaultUnlock", "sfx_vault_unlock"),
    VAULT_LOCK("vaultLock", "sfx_vault_lock"),
    CLIPBOARD_SECURE_COPY("clipboardSecureCopy", "sfx_clipboard_secure_copy");

    companion object {
        fun fromId(raw: String?): VaultSfxEvent? {
            val clean = raw?.trim().orEmpty()
            return entries.firstOrNull {
                it.id.equals(clean, ignoreCase = true) ||
                    it.rawName.equals(clean, ignoreCase = true)
            }
        }
    }
}

/**
 * Pure playback policy helper for `VaultSoundEngine` (JVM testable).
 */
object VaultSoundPolicy {
    fun playbackRateForBank(sfxBank: String): Float {
        return when (VaultIntentContract.normalizeSfxBank(sfxBank)) {
            "jarvis_cobalt_chime" -> 0.90f
            "visao_mind_harmonic" -> 0.82f
            else -> 1.00f
        }
    }

    fun shouldPlay(discreetMode: Boolean): Boolean = !discreetMode
}

/**
 * Offline acoustic feedback via `SoundPool` (`USAGE_ASSISTANCE_SONIFICATION`),
 * using canonical 24 kHz 16-bit mono WAV assets in `res/raw/` and silently
 * suppressed when `discreetMode == true`.
 */
class VaultSoundEngine(context: Context) {
    private val soundPool: SoundPool
    private val sampleIds = mutableMapOf<VaultSfxEvent, Int>()
    private val loadedIds = ConcurrentHashMap.newKeySet<Int>()
    private val pendingPlayRate = ConcurrentHashMap<Int, Float>()

    init {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        soundPool = SoundPool.Builder()
            .setMaxStreams(3)
            .setAudioAttributes(attrs)
            .build()

        soundPool.setOnLoadCompleteListener { _, sampleId, status ->
            if (status == 0) {
                loadedIds.add(sampleId)
                val deferredRate = pendingPlayRate.remove(sampleId)
                if (deferredRate != null) {
                    soundPool.play(sampleId, 0.85f, 0.85f, 1, 0, deferredRate)
                }
            }
        }

        sampleIds[VaultSfxEvent.VAULT_UNLOCK] = soundPool.load(context, R.raw.sfx_vault_unlock, 1)
        sampleIds[VaultSfxEvent.VAULT_LOCK] = soundPool.load(context, R.raw.sfx_vault_lock, 1)
        sampleIds[VaultSfxEvent.CLIPBOARD_SECURE_COPY] =
            soundPool.load(context, R.raw.sfx_clipboard_secure_copy, 1)
    }

    fun play(event: VaultSfxEvent, sfxBank: String, discreetMode: Boolean): Boolean {
        if (!VaultSoundPolicy.shouldPlay(discreetMode)) return false
        val sampleId = sampleIds[event] ?: return false
        val rate = VaultSoundPolicy.playbackRateForBank(sfxBank)
        return if (loadedIds.contains(sampleId)) {
            soundPool.play(sampleId, 0.85f, 0.85f, 1, 0, rate) != 0
        } else {
            pendingPlayRate[sampleId] = rate
            true
        }
    }

    fun release() {
        pendingPlayRate.clear()
        loadedIds.clear()
        soundPool.release()
    }
}
