package com.viniciusnpaula.ultron_mobile

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.os.Handler
import android.os.Looper
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.util.concurrent.ConcurrentHashMap

/**
 * Canal de efeitos sonoros (SFX) de baixa latência baseado em SoundPool.
 *
 * - Usa estritamente [AudioAttributes.USAGE_ASSISTANCE_SONIFICATION] +
 *   [AudioAttributes.CONTENT_TYPE_SONIFICATION], sem requisitar AudioFocus nem
 *   aplicar ducking/pausa em mídias em reprodução.
 * - Silencia automaticamente em Modo Discreto, toque Silencioso/Vibrar ou DND ativo.
 * - Modula timbre/altura via `sfxBank` (`ultron_crimson_pulse`, `jarvis_cobalt_chime`,
 *   `visao_mind_harmonic`).
 */
object SfxSoundPoolChannel : MethodChannel.MethodCallHandler {
    const val CHANNEL_NAME = "com.viniciusnpaula.ultron_mobile/sfx"

    const val BANK_ULTRON = "ultron_crimson_pulse"
    const val BANK_JARVIS = "jarvis_cobalt_chime"
    const val BANK_VISAO = "visao_mind_harmonic"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val sampleIds = ConcurrentHashMap<UltronSoundCue, Int>()
    private val loadedSampleIds = ConcurrentHashMap.newKeySet<Int>()

    @Volatile
    private var soundPool: SoundPool? = null

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var activeChannel: MethodChannel? = null

    @Volatile
    private var currentSfxBank: String? = null

    fun attach(messenger: BinaryMessenger, context: Context) {
        appContext = context.applicationContext
        ensurePreloaded(context.applicationContext)
        activeChannel?.setMethodCallHandler(null)
        activeChannel = MethodChannel(messenger, CHANNEL_NAME).apply {
            setMethodCallHandler(this@SfxSoundPoolChannel)
        }
    }

    fun detach() {
        activeChannel?.setMethodCallHandler(null)
        activeChannel = null
    }

    fun ensurePreloaded(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        val pool = getOrCreateSoundPool()
        for (cue in UltronSoundCue.entries) {
            if (sampleIds.containsKey(cue)) continue
            val resId = ctx.resources.getIdentifier(cue.rawResName, "raw", ctx.packageName)
            if (resId != 0) {
                val sid = pool.load(ctx, resId, 1)
                if (sid != 0) {
                    sampleIds[cue] = sid
                }
            }
        }
    }

    private fun getOrCreateSoundPool(): SoundPool {
        soundPool?.let { return it }
        synchronized(this) {
            soundPool?.let { return it }
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val created = SoundPool.Builder()
                .setMaxStreams(4)
                .setAudioAttributes(attrs)
                .build()
            created.setOnLoadCompleteListener { _, sampleId, status ->
                if (status == 0) {
                    loadedSampleIds.add(sampleId)
                }
            }
            soundPool = created
            return created
        }
    }

    fun isSilenced(context: Context): Boolean {
        if (DiscreetModeStore.evaluate(context).effectiveSilent) {
            return true
        }
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        if (audio != null && audio.ringerMode != AudioManager.RINGER_MODE_NORMAL) {
            return true
        }
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        if (nm != null) {
            val filter = nm.currentInterruptionFilter
            if (filter == NotificationManager.INTERRUPTION_FILTER_NONE ||
                filter == NotificationManager.INTERRUPTION_FILTER_PRIORITY ||
                filter == NotificationManager.INTERRUPTION_FILTER_ALARMS
            ) {
                return true
            }
        }
        return false
    }

    fun setSfxBank(bankId: String?) {
        currentSfxBank = normalizeBank(bankId)
    }

    private fun resolveEffectiveBank(context: Context, explicitBank: String?): String {
        explicitBank?.takeIf { it.isNotBlank() }?.let { return normalizeBank(it) }
        currentSfxBank?.takeIf { it.isNotBlank() }?.let { return it }
        val profileId = runCatching {
            UltronAudioService.loadStoredWakeProfile(context).id
        }.getOrDefault("ultron")
        return when (profileId.lowercase()) {
            "jarvis" -> BANK_JARVIS
            "visao" -> BANK_VISAO
            else -> BANK_ULTRON
        }
    }

    private fun normalizeBank(raw: String?): String {
        val clean = raw?.trim()?.lowercase().orEmpty()
        return when {
            clean.contains("jarvis") || clean.contains("cobalt") -> BANK_JARVIS
            clean.contains("visao") || clean.contains("vision") || clean.contains("mind") -> BANK_VISAO
            else -> BANK_ULTRON
        }
    }

    private fun modulationFor(cue: UltronSoundCue, bankId: String): Pair<Float, Float> {
        // Takeover e Fusion já possuem timbres próprios nos arquivos .wav dedicados.
        if (cue == UltronSoundCue.JARVIS_TAKEOVER || cue == UltronSoundCue.VISION_FUSION) {
            return 1.0f to 0.94f
        }
        return when (bankId) {
            BANK_JARVIS -> 0.7937f to 0.88f // 523.25 / 659.25 Hz
            BANK_VISAO -> 0.6674f to 0.85f  // 440.00 / 659.25 Hz
            else -> 1.0f to 0.92f           // 659.25 Hz (U.L.T.R.O.N.)
        }
    }

    /**
     * Tenta tocar imediatamente via SoundPool já pré-carregado.
     * Retorna `true` se disparou no SoundPool; `false` se silenciado ou ainda não carregado.
     */
    fun playIfLoaded(
        context: Context,
        cue: UltronSoundCue,
        sfxBank: String? = null,
        bypassDiscreet: Boolean = false,
        volume: Float = 1.0f,
    ): Boolean {
        if (!bypassDiscreet && isSilenced(context)) {
            return false
        }
        ensurePreloaded(context)
        val pool = soundPool ?: return false
        val sid = sampleIds[cue] ?: return false
        if (!loadedSampleIds.contains(sid)) {
            return false
        }
        val bank = resolveEffectiveBank(context, sfxBank)
        val (rate, bankGain) = modulationFor(cue, bank)
        val finalVol = (volume.coerceIn(0f, 1f) * bankGain).coerceIn(0f, 1f)
        val streamId = pool.play(sid, finalVol, finalVol, 1, 0, rate)
        return streamId != 0
    }

    fun playAsync(
        context: Context,
        cue: UltronSoundCue,
        sfxBank: String? = null,
        bypassDiscreet: Boolean = false,
        volume: Float = 1.0f,
        onComplete: ((Boolean) -> Unit)? = null,
    ) {
        if (!bypassDiscreet && isSilenced(context)) {
            if (onComplete != null) {
                mainHandler.post { onComplete(false) }
            }
            return
        }
        if (playIfLoaded(context, cue, sfxBank, bypassDiscreet, volume)) {
            if (onComplete != null) {
                mainHandler.post { onComplete(true) }
            }
            return
        }
        WakeConfirmationSound.playCueAsync(
            context = context,
            cue = cue,
            bypassDiscreet = bypassDiscreet,
            onComplete = onComplete,
        )
    }

    override fun onMethodCall(call: MethodCall, result: MethodChannel.Result) {
        val ctx = appContext
        if (ctx == null) {
            result.success(false)
            return
        }
        when (call.method) {
            "preload" -> {
                ensurePreloaded(ctx)
                result.success(true)
            }
            "setSfxBank" -> {
                setSfxBank(call.argument<String>("sfxBank"))
                result.success(true)
            }
            "isSilenced" -> {
                result.success(isSilenced(ctx))
            }
            "playSfx", "playSoundCue" -> {
                val rawEvent = call.argument<String>("event")
                    ?: call.argument<String>("cue")
                val cue = UltronSoundCue.fromId(rawEvent)
                val bank = call.argument<String>("sfxBank")
                val bypassDiscreet = call.argument<Boolean>("bypassDiscreet") ?: false
                val volume = (call.argument<Number>("volume")?.toFloat() ?: 1.0f).coerceIn(0f, 1f)
                playAsync(ctx, cue, bank, bypassDiscreet, volume) { ok ->
                    result.success(ok)
                }
            }
            else -> result.notImplemented()
        }
    }

    fun release() {
        soundPool?.release()
        soundPool = null
        sampleIds.clear()
        loadedSampleIds.clear()
    }
}
