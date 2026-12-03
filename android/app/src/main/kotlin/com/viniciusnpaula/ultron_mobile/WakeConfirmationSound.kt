package com.viniciusnpaula.ultron_mobile

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import kotlin.math.PI
import kotlin.math.sin

/**
 * Avisos sonoros táticos do sistema (100% offline, 24 kHz PCM / res/raw SoundPool).
 * Alinhado ao Contrato 2 (13 eventos SfxEvent).
 */
enum class UltronSoundCue(
    val id: String,
    val camelId: String,
    val rawResName: String,
) {
    /** Palavra de ativação reconhecida: dois tons ascendentes E5 -> B5 (~145 ms). */
    WAKE_DETECTED("wake_detected", "wakeDetected", "sfx_wake_detected"),

    /** Fim da fala do usuário detectado (VAD/silêncio): confirmação suave A5 -> F#5 (~100 ms). */
    SPEECH_END("speech_end", "speechEnd", "sfx_speech_end"),

    /** Núcleo começou a falar: abertura sutil D5 -> F#5 (~96 ms). */
    TTS_START("tts_start", "ttsStart", "sfx_tts_start"),

    /** Núcleo terminou de falar: fechamento simétrico F#5 -> D5 (~115 ms). */
    TTS_END("tts_end", "ttsEnd", "sfx_tts_end"),

    /** Ação executada concluída com sucesso: ping tático C6 -> E6 (~132 ms). */
    ACTION_DONE("action_done", "actionDone", "sfx_action_done"),

    /** Troca de núcleo ativo ou modo Tático/Focus. */
    MODE_SWITCH("mode_switch", "modeSwitch", "sfx_mode_switch"),

    /** Abertura de card, Smart Island ou módulo do palco. */
    CARD_OPEN("card_open", "cardOpen", "sfx_card_open"),

    /** Fechamento/descarte de card ou overlay. */
    CARD_DISMISS("card_dismiss", "cardDismiss", "sfx_card_dismiss"),

    /** Desbloqueio Nexus Backup do J.A.R.V.I.S. (3x provocação). */
    JARVIS_TAKEOVER("jarvis_takeover", "jarvisTakeover", "sfx_jarvis_takeover"),

    /** Despertar Synthesis Fusion do V.I.S.Ã.O. (4 atos). */
    VISION_FUSION("vision_fusion", "visionFusion", "sfx_vision_fusion"),

    /** Desbloqueio do Plugin Cofre (ultron-vault). */
    VAULT_UNLOCK("vault_unlock", "vaultUnlock", "sfx_vault_unlock"),

    /** Bloqueio ou limpeza de RAM do Plugin Cofre. */
    VAULT_LOCK("vault_lock", "vaultLock", "sfx_vault_lock"),

    /** Cópia segura de segredo com auto-limpeza de 30s armada. */
    CLIPBOARD_SECURE_COPY(
        "clipboard_secure_copy",
        "clipboardSecureCopy",
        "sfx_clipboard_secure_copy",
    );

    companion object {
        fun fromId(raw: String?): UltronSoundCue {
            val clean = raw?.trim().orEmpty()
            if (clean.isEmpty()) return WAKE_DETECTED
            return entries.firstOrNull {
                it.id.equals(clean, ignoreCase = true) ||
                    it.camelId.equals(clean, ignoreCase = true) ||
                    it.rawResName.equals(clean, ignoreCase = true)
            } ?: WAKE_DETECTED
        }
    }
}

/**
 * Reproduz os 13 avisos sonoros táticos (~92-520 ms) em 1º e 2º planos via [SfxSoundPoolChannel]
 * (ou fallback PCM 24 kHz sem AudioFocus ducking), respeitando Modo Discreto, Silencioso e DND.
 */
object WakeConfirmationSound {
    private const val SAMPLE_RATE = 24000
    private val mainHandler = Handler(Looper.getMainLooper())

    private data class ToneStep(
        val startMs: Int,
        val endMs: Int,
        val freqHz: Double,
        val amplitude: Double,
    )

    private val pcmByCue: Map<UltronSoundCue, ByteArray> by lazy {
        mapOf(
            UltronSoundCue.WAKE_DETECTED to buildToneSequencePcm(
                totalMs = 145,
                steps = listOf(
                    ToneStep(0, 58, 659.25, 0.26),
                    ToneStep(66, 145, 987.77, 0.30),
                ),
            ),
            UltronSoundCue.SPEECH_END to buildToneSequencePcm(
                totalMs = 100,
                steps = listOf(
                    ToneStep(0, 44, 880.00, 0.22),
                    ToneStep(50, 100, 739.99, 0.20),
                ),
            ),
            UltronSoundCue.TTS_START to buildToneSequencePcm(
                totalMs = 96,
                steps = listOf(
                    ToneStep(0, 42, 587.33, 0.19),
                    ToneStep(48, 96, 739.99, 0.21),
                ),
            ),
            UltronSoundCue.TTS_END to buildToneSequencePcm(
                totalMs = 115,
                steps = listOf(
                    ToneStep(0, 46, 739.99, 0.19),
                    ToneStep(54, 115, 587.33, 0.17),
                ),
            ),
            UltronSoundCue.ACTION_DONE to buildToneSequencePcm(
                totalMs = 132,
                steps = listOf(
                    ToneStep(0, 48, 1046.50, 0.23),
                    ToneStep(58, 132, 1318.51, 0.26),
                ),
            ),
            UltronSoundCue.MODE_SWITCH to buildToneSequencePcm(
                totalMs = 140,
                steps = listOf(
                    ToneStep(0, 52, 493.88, 0.20),
                    ToneStep(42, 95, 659.25, 0.22),
                    ToneStep(80, 140, 880.00, 0.24),
                ),
            ),
            UltronSoundCue.CARD_OPEN to buildToneSequencePcm(
                totalMs = 120,
                steps = listOf(
                    ToneStep(0, 50, 440.00, 0.16),
                    ToneStep(38, 120, 659.25, 0.22),
                ),
            ),
            UltronSoundCue.CARD_DISMISS to buildToneSequencePcm(
                totalMs = 110,
                steps = listOf(
                    ToneStep(0, 48, 659.25, 0.19),
                    ToneStep(42, 110, 392.00, 0.17),
                ),
            ),
            UltronSoundCue.JARVIS_TAKEOVER to buildToneSequencePcm(
                totalMs = 420,
                steps = listOf(
                    ToneStep(0, 120, 523.25, 0.20),
                    ToneStep(90, 220, 659.25, 0.22),
                    ToneStep(180, 330, 783.99, 0.24),
                    ToneStep(260, 420, 1046.50, 0.26),
                ),
            ),
            UltronSoundCue.VISION_FUSION to buildToneSequencePcm(
                totalMs = 520,
                steps = listOf(
                    ToneStep(0, 220, 440.00, 0.18),
                    ToneStep(110, 340, 587.33, 0.18),
                    ToneStep(200, 440, 659.25, 0.20),
                    ToneStep(280, 520, 880.00, 0.22),
                ),
            ),
            UltronSoundCue.VAULT_UNLOCK to buildToneSequencePcm(
                totalMs = 180,
                steps = listOf(
                    ToneStep(0, 45, 587.33, 0.24),
                    ToneStep(55, 115, 880.00, 0.24),
                    ToneStep(105, 180, 1174.66, 0.26),
                ),
            ),
            UltronSoundCue.VAULT_LOCK to buildToneSequencePcm(
                totalMs = 160,
                steps = listOf(
                    ToneStep(0, 50, 880.00, 0.22),
                    ToneStep(55, 160, 392.00, 0.26),
                ),
            ),
            UltronSoundCue.CLIPBOARD_SECURE_COPY to buildToneSequencePcm(
                totalMs = 92,
                steps = listOf(
                    ToneStep(0, 28, 1174.66, 0.22),
                    ToneStep(44, 92, 1567.98, 0.24),
                ),
            ),
        )
    }

    private fun buildToneSequencePcm(totalMs: Int, steps: List<ToneStep>): ByteArray {
        val totalSamples = (SAMPLE_RATE * totalMs) / 1000
        val out = ByteArray(totalSamples * 2)
        val sampleSteps = steps.map { step ->
            Triple(
                (SAMPLE_RATE * step.startMs) / 1000,
                (SAMPLE_RATE * step.endMs) / 1000,
                step,
            )
        }

        for (i in 0 until totalSamples) {
            var sampleFloat = 0.0
            for ((sStart, sEnd, step) in sampleSteps) {
                if (i in sStart until sEnd) {
                    val local = i - sStart
                    val len = sEnd - sStart
                    val env = envelope(local, len)
                    sampleFloat += step.amplitude * env * sin(2.0 * PI * step.freqHz * i / SAMPLE_RATE)
                }
            }
            val pcm16 = (sampleFloat * 32767.0).toInt().coerceIn(-32768, 32767)
            out[i * 2] = (pcm16 and 0xFF).toByte()
            out[i * 2 + 1] = ((pcm16 shr 8) and 0xFF).toByte()
        }
        return out
    }

    private fun envelope(index: Int, length: Int): Double {
        if (length <= 0) return 0.0
        val attackSamples = (length * 0.14).coerceAtLeast(1.0)
        val releaseSamples = (length * 0.35).coerceAtLeast(1.0)
        return when {
            index < attackSamples -> index / attackSamples
            index > length - releaseSamples -> ((length - index) / releaseSamples).coerceAtLeast(0.0)
            else -> 1.0
        }
    }

    /** Reproduz o chime clássico de wake-word de forma síncrona. */
    fun playBlocking(context: Context? = null): Boolean =
        playCueBlocking(context, UltronSoundCue.WAKE_DETECTED)

    /** Reproduz um dos 13 avisos sonoros de forma síncrona, sem ducking de música. */
    @JvmOverloads
    fun playCueBlocking(
        context: Context? = null,
        cue: UltronSoundCue,
        bypassDiscreet: Boolean = false,
    ): Boolean {
        if (context != null && !bypassDiscreet && SfxSoundPoolChannel.isSilenced(context)) {
            return false
        }
        if (context != null && SfxSoundPoolChannel.playIfLoaded(
                context = context,
                cue = cue,
                bypassDiscreet = bypassDiscreet,
            )
        ) {
            return true
        }
        val pcm = pcmByCue[cue] ?: pcmByCue.getValue(UltronSoundCue.WAKE_DETECTED)
        val durationMs = (((pcm.size / 2) * 1000L) / SAMPLE_RATE + 20L).coerceIn(80L, 560L)
        var track: AudioTrack? = null
        try {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val format = AudioFormat.Builder()
                .setSampleRate(SAMPLE_RATE)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()
            track = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setBufferSizeInBytes(pcm.size)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()

            if (track.state != AudioTrack.STATE_INITIALIZED) {
                throw IllegalStateException("AudioTrack state=${track.state}")
            }
            track.write(pcm, 0, pcm.size)
            track.play()
            Thread.sleep(durationMs)
            return true
        } catch (_: Throwable) {
            return playFallbackTone(cue)
        } finally {
            try {
                track?.stop()
            } catch (_: Throwable) {
            }
            try {
                track?.release()
            } catch (_: Throwable) {
            }
        }
    }

    private fun playFallbackTone(cue: UltronSoundCue): Boolean {
        var tg: ToneGenerator? = null
        return try {
            tg = ToneGenerator(AudioManager.STREAM_SYSTEM, 50)
            val toneType = when (cue) {
                UltronSoundCue.ACTION_DONE, UltronSoundCue.VAULT_UNLOCK -> ToneGenerator.TONE_PROP_ACK
                UltronSoundCue.SPEECH_END, UltronSoundCue.TTS_END, UltronSoundCue.VAULT_LOCK ->
                    ToneGenerator.TONE_PROP_BEEP
                else -> ToneGenerator.TONE_PROP_BEEP2
            }
            tg.startTone(toneType, 95)
            Thread.sleep(110L)
            true
        } catch (_: Throwable) {
            false
        } finally {
            try {
                tg?.release()
            } catch (_: Throwable) {
            }
        }
    }

    /** Reproduz o chime clássico de wake-word em thread separada. */
    fun playAsync(context: Context? = null, onComplete: (Boolean) -> Unit) {
        playCueAsync(context, UltronSoundCue.WAKE_DETECTED, onComplete = onComplete)
    }

    /** Reproduz qualquer um dos 13 avisos sonoros em thread separada. */
    @JvmOverloads
    fun playCueAsync(
        context: Context? = null,
        cue: UltronSoundCue,
        bypassDiscreet: Boolean = false,
        onComplete: ((Boolean) -> Unit)? = null,
    ) {
        Thread({
            val ok = playCueBlocking(context, cue, bypassDiscreet = bypassDiscreet)
            if (onComplete != null) {
                mainHandler.post { onComplete(ok) }
            }
        }, "UltronSoundCue-${cue.id}").apply {
            isDaemon = true
            start()
        }
    }
}
