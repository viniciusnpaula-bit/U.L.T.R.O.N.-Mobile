package com.viniciusnpaula.ultron_mobile

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Sentinela de wake word com sherpa-onnx Zipformer KWS.
 * O modelo roda localmente/offline e recebe PCM16 mono a 16 kHz em frames de 100 ms.
 * O AudioRecord só é liberado para o reconhecimento de comando depois da detecção KWS.
 * Half-duplex anti-eco, serviço em primeiro plano, watchdog, backoff e notificação
 * de falha são mantidos. Energia de áudio nunca é usada como gatilho de ativação.
 */
class UltronAudioService : Service() {

    companion object {
        private const val CHANNEL_ID = "ultron_eco_voice_channel"
        private const val WAKE_CHANNEL_ID = "ultron_wake_alert_channel"
        private const val NOTIFICATION_ID = 2049
        private const val WAKE_NOTIFICATION_ID = 2050
        const val ACTION_STOP = "com.viniciusnpaula.ultron_mobile.STOP_AUDIO_SERVICE"
        const val ACTION_SAY_TIME = "com.viniciusnpaula.ultron_mobile.SAY_TIME_OFFLINE"
        const val ACTION_TOGGLE_PAUSE = "com.viniciusnpaula.ultron_mobile.TOGGLE_PAUSE_AUDIO_SERVICE"
        const val ACTION_RELOAD_WAKE_WORD = "com.viniciusnpaula.ultron_mobile.RELOAD_WAKE_WORD"
        const val ACTION_TRIGGER_BG_VOICE = "com.viniciusnpaula.ultron_mobile.TRIGGER_BG_VOICE"

        const val ENGINE_DESCRIPTION = "sherpa-onnx Zipformer KWS (offline / CPU)"
        const val ENGINE_IS_DEDICATED_KWS = true
        private const val MODEL_DIR = "sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01"
        const val EXTRA_WAKE_WORD = "ultron_wake_word_trigger"
        const val EXTRA_WAKE_WORD_PROFILE = "wake_word_profile"

        const val PREFS_NAME = "ultron_sentinel_prefs"
        const val PREF_ENABLED = "sentinel_enabled"
        const val PREF_BOOT_AUTOSTART = "boot_autostart"
        const val PREF_WAKE_WORD_PROFILE = "wake_word_profile"

        @Volatile
        var currentWakeProfile: WakeWordProfile = WakeWordProfile.ULTRON
            private set

        private val pendingKeywordHotSwap = AtomicBoolean(false)
        private val pendingMicReload = AtomicBoolean(false)
        private val pendingManualBgVoice = AtomicBoolean(false)

        fun requestMicReload() {
            if (isRunning) {
                pendingMicReload.set(true)
            }
        }

        fun triggerBackgroundVoiceTurn(context: Context) {
            val intent = Intent(context, UltronAudioService::class.java).apply {
                action = ACTION_TRIGGER_BG_VOICE
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Exception) {
            }
        }

        fun cancelActiveVoiceTurn() {
            BackgroundVoiceResponder.cancelActiveTurn()
        }

        fun toggleSentinelPause(context: Context): Boolean {
            val nextPaused = !userPaused
            if (!isRunning) {
                userPaused = nextPaused
                if (nextPaused) captureHealthy = false
                return nextPaused
            }
            val intent = Intent(context, UltronAudioService::class.java).apply {
                action = ACTION_TOGGLE_PAUSE
            }
            try {
                context.startService(intent)
            } catch (_: Exception) {
                userPaused = nextPaused
                if (nextPaused) captureHealthy = false
            }
            return nextPaused
        }

        /**
         * Troca o perfil de wake-word ativo em memória e solicita hot-swap do stream
         * KWS sem reiniciar o serviço em segundo plano quando já estiver rodando.
         */
        fun setWakeWordProfile(context: Context, profileId: String?): WakeWordProfile {
            val resolved = BackgroundVoiceConfigStore.saveWakeWordProfileOnly(
                context,
                profileId ?: WakeWordProfile.ULTRON.id,
            )
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(PREF_WAKE_WORD_PROFILE, resolved.id)
                .apply()
            val changed = currentWakeProfile != resolved
            currentWakeProfile = resolved
            SfxSoundPoolChannel.setSfxBank(resolved.sfxBankId)
            if (changed && isRunning) {
                pendingKeywordHotSwap.set(true)
            }
            return resolved
        }

        fun loadStoredWakeProfile(context: Context): WakeWordProfile {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val saved = prefs.getString(PREF_WAKE_WORD_PROFILE, null)
            val resolved = if (!saved.isNullOrBlank()) {
                WakeWordMatcher.setActiveProfileById(saved)
            } else {
                BackgroundVoiceConfigStore.loadWakeWordProfile(context)
            }
            currentWakeProfile = resolved
            SfxSoundPoolChannel.setSfxBank(resolved.sfxBankId)
            return resolved
        }

        private const val SAMPLE_RATE_HZ = 16000
        private const val WINDOW_MS = 100

        private const val SLEEP_SPEAKER_GUARD_MS = 120L
        private const val SLEEP_PAUSED_STATE_MS = 1200L
        private const val SLEEP_LOW_BATTERY_MS = 10000L
        private const val SLEEP_DOZE_IDLE_MS = 3000L
        private const val POST_SPEECH_ECHO_GUARD_MS = 550L
        private const val BATTERY_CHECK_INTERVAL_MS = 30_000L

        private const val INITIAL_NOISE_FLOOR = 300.0
        private const val WAKE_HANDOFF_GUARD_MS = 1500L

        private const val SILENT_FRAMES_BEFORE_RESTART = 300 // 30 s de zeros = mic silenciado
        private const val MAX_CONSECUTIVE_ZERO_READS = 20
        private const val MAX_RESTART_BACKOFF_MS = 30_000L
        private const val MAX_CONSECUTIVE_FAILURES = 8

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var lastTriggerTimestamp: String = "Nenhum"
            private set

        /** true somente após uma leitura real de áudio; false em falha, silêncio forçado ou pausa. */
        @Volatile
        var captureHealthy: Boolean = false
            private set

        @Volatile
        var modelLoaded: Boolean = false
            private set

        /** Pausa escolhida pelo usuário na notificação (não persiste entre execuções). */
        @Volatile
        var userPaused: Boolean = false
            private set

        @Volatile
        var isRecorderOpen: Boolean = false
            private set

        /** O que a UI pode afirmar: serviço vivo, capturando de verdade e não pausado. */
        fun isListeningForReal(): Boolean = isRunning && modelLoaded && captureHealthy && !userPaused

        /** Contadores e estado para o painel de diagnóstico no Flutter. */
        object Stats {
            @Volatile var voiceTriggers = 0
            @Volatile var detections = 0
            @Volatile var recognizerMisses = 0
            @Volatile var recognizerErrors = 0
            @Volatile var kwsErrors = 0
            @Volatile var kwsFrames = 0
            @Volatile var kwsDecodes = 0
            @Volatile var captureRestarts = 0
            @Volatile var micSilencedEvents = 0
            @Volatile var lastError = "nenhum"
            @Volatile var lastPhrase = ""
            @Volatile var noiseFloor = INITIAL_NOISE_FLOOR
            @Volatile var threshold = 0.0
            @Volatile var economyMode = false
        }

        fun diagnostics(context: Context): Map<String, Any> {
            val hasMic = ContextCompat.checkSelfPermission(
                context, Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            val hasMicHardware = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                (am?.getDevices(AudioManager.GET_DEVICES_INPUTS)?.isNotEmpty() == true) ||
                    context.packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE)
            } else {
                context.packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE)
            }
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            val ignoringBattery = pm?.isIgnoringBatteryOptimizations(context.packageName) ?: false
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val profile = loadStoredWakeProfile(context)
            return mapOf(
                "running" to isRunning,
                "capturing" to isListeningForReal(),
                "modelLoaded" to modelLoaded,
                "paused" to userPaused,
                "engine" to ENGINE_DESCRIPTION,
                "dedicatedKws" to (ENGINE_IS_DEDICATED_KWS && modelLoaded),
                "wakeWordProfile" to profile.id,
                "wakeWordLabel" to profile.displayName,
                "sdk" to Build.VERSION.SDK_INT,
                "notificationsPermission" to (
                    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                        ContextCompat.checkSelfPermission(
                            context, Manifest.permission.POST_NOTIFICATIONS
                        ) == PackageManager.PERMISSION_GRANTED
                    ),
                "micPermission" to hasMic,
                "overlayPermission" to DeviceHardwareHelper.canLaunchActivitiesFromBackground(context),
                "ignoringBatteryOptimizations" to ignoringBattery,
                "bootAutostart" to prefs.getBoolean(PREF_BOOT_AUTOSTART, false),
                "recognitionAvailable" to (hasMic && hasMicHardware),
                "lastTrigger" to lastTriggerTimestamp,
                "voiceTriggers" to Stats.voiceTriggers,
                "detections" to Stats.detections,
                "recognizerMisses" to Stats.recognizerMisses,
                "recognizerErrors" to Stats.recognizerErrors,
                "kwsErrors" to Stats.kwsErrors,
                "kwsFrames" to Stats.kwsFrames,
                "kwsDecodes" to Stats.kwsDecodes,
                "captureRestarts" to Stats.captureRestarts,
                "micSilencedEvents" to Stats.micSilencedEvents,
                "lastError" to Stats.lastError,
                "lastPhrase" to Stats.lastPhrase,
                "noiseFloor" to Stats.noiseFloor.toInt(),
                "threshold" to Stats.threshold.toInt(),
                "economyMode" to Stats.economyMode
            )
        }
    }

    private val workerActive = AtomicBoolean(false)
    private var vadThread: Thread? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var gainControl: AutomaticGainControl? = null
    private var routingCleanup: (() -> Unit)? = null
    @Volatile
    private var keywordSpotter: KeywordSpotter? = null

    @Volatile
    private var wakeHandoffUntilMs: Long = 0L

    private var lastBatteryCheckMs = 0L
    private var batteryCritical = false
    @Volatile
    private var deepDozeActive: Boolean = false
    private var dozeReceiver: BroadcastReceiver? = null
    @Volatile
    private var consecutiveFailures = 0

    override fun onCreate() {
        super.onCreate()
        SmartIslandCoreBridge.init(applicationContext)
        loadStoredWakeProfile(this)
        createNotificationChannels()
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Ultron::EcoVadWakeLock").apply {
            setReferenceCounted(false)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            deepDozeActive = pm.isDeviceIdleMode
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    val power = getSystemService(POWER_SERVICE) as? PowerManager
                    deepDozeActive = power?.isDeviceIdleMode == true
                }
            }
            dozeReceiver = receiver
            safely("registerDozeReceiver") {
                ContextCompat.registerReceiver(
                    this,
                    receiver,
                    IntentFilter(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED),
                    ContextCompat.RECEIVER_NOT_EXPORTED
                )
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit().putBoolean(PREF_ENABLED, false).apply()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_SAY_TIME -> {
                UltronTtsHelper.answerQuickOfflineQuery(this, "que horas são")
                return START_STICKY
            }
            ACTION_TOGGLE_PAUSE -> {
                userPaused = !userPaused
                if (userPaused) captureHealthy = false
                updateNotification(
                    if (userPaused) "Escuta PAUSADA — microfone liberado"
                    else "Escuta contínua ativa — diga \"${currentWakeProfile.displayName}\""
                )
                return START_STICKY
            }
            ACTION_RELOAD_WAKE_WORD -> {
                val requested = intent.getStringExtra(EXTRA_WAKE_WORD_PROFILE)
                val profile = setWakeWordProfile(this, requested)
                if (isRunning && !userPaused) {
                    updateNotification("sherpa-onnx KWS carregado — diga \"${profile.displayName}\"")
                }
                return START_STICKY
            }
            ACTION_TRIGGER_BG_VOICE -> {
                if (workerActive.get()) {
                    pendingManualBgVoice.set(true)
                    return START_STICKY
                }
                val hasMicPerm = ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                if (!hasMicPerm) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                try {
                    val notification = buildNotification("Ouvindo comando em segundo plano…")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        startForeground(
                            NOTIFICATION_ID,
                            notification,
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                        )
                    } else {
                        startForeground(NOTIFICATION_ID, notification)
                    }
                } catch (_: Exception) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                Thread({
                    try {
                        handleBackgroundHandsFreeCommand()
                    } finally {
                        stopSelf()
                    }
                }, "UltronBgVoiceTurn").apply {
                    isDaemon = true
                    start()
                }
                return START_NOT_STICKY
            }
        }

        loadStoredWakeProfile(this)

        val hasMicPerm = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMicPerm) {
            Stats.lastError = "RECORD_AUDIO negada"
            stopSelf()
            return START_NOT_STICKY
        }

        // O sistema pode recusar um serviço de microfone iniciado fora de contexto permitido
        // (Android 12+ em segundo plano / 14+). Não há contorno: registra e encerra com segurança.
        try {
            val notification = buildNotification("Preparando motor KWS offline…")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            Stats.lastError = "startForeground recusado: ${e.javaClass.simpleName}"
            wakeLogW("startForeground recusado pelo sistema: ${e.javaClass.simpleName}")
            stopSelf()
            return START_NOT_STICKY
        }

        userPaused = false
        isRunning = true
        startEcoVadLoop()
        return START_STICKY
    }

    private fun isSpeakerOrRecognizerBusy(audioManager: AudioManager?): Boolean {
        val now = System.currentTimeMillis()
        if (MainActivity.isForegroundRecognizerActive) return true
        if (MainActivity.isForegroundCaptureActive) return true
        if (MainActivity.isUltronSpeakingGlobal || UltronTtsHelper.isSpeaking) return true
        if (now < wakeHandoffUntilMs) return true
        if (now - MainActivity.lastSpeechEndTimestampMs < POST_SPEECH_ECHO_GUARD_MS) return true
        if (now - UltronTtsHelper.lastSpeechEndTimestampMs < POST_SPEECH_ECHO_GUARD_MS) return true
        return false
    }

    /** Inicializa o modelo real e recupera falhas de captura/decodificação com backoff. */
    private fun startEcoVadLoop() {
        if (!workerActive.compareAndSet(false, true)) return
        vadThread = Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            var backoffMs = 1000L
            try {
                try {
                    if (keywordSpotter == null) keywordSpotter = createKeywordSpotter(currentWakeProfile)
                    modelLoaded = keywordSpotter != null
                    if (!modelLoaded) throw IllegalStateException("KeywordSpotter nulo")
                    getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        .edit().putBoolean(PREF_ENABLED, true).apply()
                    Stats.lastError = "nenhum"
                    acquireWakeLockSafely()
                    updateNotification("sherpa-onnx KWS carregado — diga \"${currentWakeProfile.displayName}\"")
                } catch (e: Exception) {
                    modelLoaded = false
                    captureHealthy = false
                    Stats.kwsErrors++
                    Stats.lastError = "Falha ao carregar modelo sherpa-onnx: ${e.javaClass.simpleName}: ${e.message}"
                    getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean(PREF_ENABLED, false).apply()
                    updateNotification("KWS indisponível — modelo não carregado")
                    notifyKwsFailure(Stats.lastError)
                    stopSelf()
                    return@Thread
                }
                while (workerActive.get()) {
                    try {
                        runCaptureSession()
                        backoffMs = 1000L
                    } catch (e: InterruptedException) {
                        break
                    } catch (e: Exception) {
                        captureHealthy = false
                        Stats.lastError = "${e.javaClass.simpleName}: ${e.message}"
                        Stats.kwsErrors++
                        Stats.captureRestarts++
                        val stillHasMicPerm = ContextCompat.checkSelfPermission(
                            this,
                            Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                        if (!stillHasMicPerm) {
                            giveUpAfterPersistentFailure()
                            break
                        }
                        val nextAttempt = (++consecutiveFailures).coerceAtMost(MAX_CONSECUTIVE_FAILURES)
                        updateNotification("Reconectando microfone/KWS… ($nextAttempt/$MAX_CONSECUTIVE_FAILURES)")
                        Thread.sleep(backoffMs)
                        backoffMs = (backoffMs * 2).coerceAtMost(MAX_RESTART_BACKOFF_MS)
                    }
                }
            } catch (_: InterruptedException) {
                // Encerramento solicitado pelo onDestroy.
            } finally {
                captureHealthy = false
                releaseWakeLockSafely()
                safely("KeywordSpotter.release") { keywordSpotter?.release() }
                keywordSpotter = null
                modelLoaded = false
                isRunning = false
                workerActive.set(false)
            }
        }, "UltronSherpaKwsThread").also { it.start() }
    }

    private fun notifyKwsFailure(message: String) {
        safely("notificar falha KWS") {
            val manager = getSystemService(NOTIFICATION_SERVICE) as? NotificationManager
            val open = PendingIntent.getActivity(
                this, 31, Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            manager?.notify(
                WAKE_NOTIFICATION_ID,
                NotificationCompat.Builder(this, WAKE_CHANNEL_ID)
                    .setContentTitle("${currentWakeProfile.canonicalDisplayName} sem detecção de ativação")
                    .setContentText(message.take(180))
                    .setSmallIcon(android.R.drawable.ic_dialog_alert)
                    .setAutoCancel(true)
                    .setContentIntent(open)
                    .build()
            )
        }
    }

    /** Falha persistente: para o serviço, desliga o estado "ligado" e avisa o usuário. */
    private fun giveUpAfterPersistentFailure() {
        wakeLogW("captura falhou $MAX_CONSECUTIVE_FAILURES vezes seguidas; encerrando sentinela")
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(PREF_ENABLED, false).apply()
        safely("notificar falha persistente") {
            val nm = getSystemService(NOTIFICATION_SERVICE) as? NotificationManager
            val open = PendingIntent.getActivity(
                this, 30, Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            nm?.notify(
                WAKE_NOTIFICATION_ID,
                NotificationCompat.Builder(this, WAKE_CHANNEL_ID)
                    .setContentTitle("${currentWakeProfile.canonicalDisplayName} parou de escutar")
                    .setContentText("Não foi possível acessar o microfone. Toque para reativar.")
                    .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                    .setAutoCancel(true)
                    .setContentIntent(open)
                    .build()
            )
        }
        stopSelf()
    }

    /**
     * O JNI do sherpa-onnx lê os backing fields da data class por nome exato.
     * Esta validação produz um erro claro antes de entrar no código nativo.
     */
    private fun validateSherpaJniConfigFields() {
        val requiredFields = listOf(
            "maxActivePaths",
            "keywordsFile",
            "keywordsScore",
            "keywordsThreshold",
            "numTrailingBlanks",
            "featConfig",
            "modelConfig"
        )
        val configClass = KeywordSpotterConfig::class.java
        requiredFields.forEach { fieldName ->
            try {
                configClass.getDeclaredField(fieldName)
            } catch (e: NoSuchFieldException) {
                throw IllegalStateException(
                    "API Kotlin/JNI sherpa-onnx incompatível: campo '$fieldName' ausente " +
                        "em ${configClass.name}. Verifique se classes Kotlin e libsherpa-onnx-jni.so " +
                        "vieram do mesmo AAR.",
                    e
                )
            }
        }
    }

    private fun assetExists(assetPath: String): Boolean {
        return try {
            assets.open(assetPath).use { stream ->
                stream.read() != -1
            }
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Valida em Kotlin se o arquivo de keywords existe nos assets e se todos os tokens
     * estão presentes em tokens.txt ANTES de chamar o JNI do sherpa-onnx (que encerra
     * o processo nativo com exit(-1) caso algum arquivo/token falte).
     */
    private fun validateKeywordsAsset(keywordsAssetPath: String, tokensAssetPath: String): Boolean {
        if (!assetExists(keywordsAssetPath) || !assetExists(tokensAssetPath)) {
            return false
        }
        return try {
            val vocab = assets.open(tokensAssetPath).bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.mapNotNull { line ->
                    val token = line.trim().split(Regex("\\s+"), limit = 2).firstOrNull()
                    if (token.isNullOrEmpty()) null else token
                }.toHashSet()
            }
            if (vocab.isEmpty()) return false
            var validLines = 0
            assets.open(keywordsAssetPath).bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (raw in lines) {
                    val trimmed = raw.trim()
                    if (trimmed.isEmpty()) continue
                    val tokens = trimmed.split(Regex("\\s+")).filter { part ->
                        part.isNotEmpty() &&
                            !part.startsWith(":") &&
                            !part.startsWith("#") &&
                            !part.startsWith("@")
                    }
                    if (tokens.isEmpty() || tokens.any { it !in vocab || it == "<unk>" }) {
                        return false
                    }
                    validLines++
                }
            }
            validLines > 0
        } catch (_: Exception) {
            false
        }
    }

    private fun createKeywordSpotter(profile: WakeWordProfile = currentWakeProfile): KeywordSpotter {
        validateSherpaJniConfigFields()
        val encoderAsset = "$MODEL_DIR/encoder-epoch-12-avg-2-chunk-16-left-64.onnx"
        val decoderAsset = "$MODEL_DIR/decoder-epoch-12-avg-2-chunk-16-left-64.onnx"
        val joinerAsset = "$MODEL_DIR/joiner-epoch-12-avg-2-chunk-16-left-64.onnx"
        val tokensAsset = "$MODEL_DIR/tokens.txt"
        val missingModelFiles = listOf(encoderAsset, decoderAsset, joinerAsset, tokensAsset)
            .filterNot { assetExists(it) }
        if (missingModelFiles.isNotEmpty()) {
            throw IllegalStateException(
                "Arquivos do modelo sherpa-onnx ausentes nos assets: ${missingModelFiles.joinToString(", ")}"
            )
        }

        val preferredKeywords = "$MODEL_DIR/${profile.keywordsAssetFile}"
        val fallbackKeywords = "$MODEL_DIR/keywords.txt"
        val resolvedKeywordsFile = when {
            validateKeywordsAsset(preferredKeywords, tokensAsset) -> preferredKeywords
            validateKeywordsAsset(fallbackKeywords, tokensAsset) -> fallbackKeywords
            else -> throw IllegalStateException(
                "Nenhum arquivo de keywords válido encontrado em $MODEL_DIR (${profile.keywordsAssetFile} / keywords.txt)"
            )
        }

        val modelConfig = OnlineModelConfig(
            transducer = OnlineTransducerModelConfig(
                encoder = encoderAsset,
                decoder = decoderAsset,
                joiner = joinerAsset,
            ),
            tokens = tokensAsset,
            numThreads = 2,
            provider = "cpu",
            modelType = "zipformer2",
        )
        val config = KeywordSpotterConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE_HZ, featureDim = 80),
            modelConfig = modelConfig,
            keywordsFile = resolvedKeywordsFile,
            maxActivePaths = 8,
            keywordsScore = 2.0f,
            keywordsThreshold = 0.08f,
            numTrailingBlanks = 1,
        )
        return KeywordSpotter(assetManager = assets, config = config)
    }

    /**
     * Cria o stream KWS usando o keywordsFile já validado e carregado no KeywordSpotter.
     * Evita passar strings inline ao JNI (cujo parser C++ pode encerrar o processo em caso de erro).
     */
    private fun createProfileStream(spotter: KeywordSpotter, @Suppress("UNUSED_PARAMETER") profile: WakeWordProfile): OnlineStream {
        return spotter.createStream()
    }

    private fun createRecorder(): AudioRecord {
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE_HZ, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) throw IllegalStateException("getMinBufferSize=$minBuf")
        val frameBytes = (SAMPLE_RATE_HZ * WINDOW_MS / 1000) * 2
        val bufSize = minBuf.coerceAtLeast(frameBytes * 2)
        // MIC prioriza sensibilidade real de hardware para tons variados/distância;
        // VOICE_RECOGNITION e DEFAULT ficam como fallbacks.
        val candidates = listOf(
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.DEFAULT,
        )
        val opened = AudioInputRouter.openAudioRecord(
            context = this,
            sampleRate = SAMPLE_RATE_HZ,
            bufferSize = bufSize,
            defaultSources = candidates,
            enableBluetoothSco = false,
        ) ?: throw IllegalStateException("AudioRecord não inicializou para o sentinela")

        val rec = opened.record
        routingCleanup = opened.cleanupRouting
        val sessionId = rec.audioSessionId
        safely("NoiseSuppressor.create") {
            if (NoiseSuppressor.isAvailable()) {
                noiseSuppressor = NoiseSuppressor.create(sessionId)?.apply { enabled = true }
            }
        }
        safely("AutomaticGainControl.create") {
            if (AutomaticGainControl.isAvailable()) {
                gainControl = AutomaticGainControl.create(sessionId)?.apply { enabled = true }
            }
        }
        isRecorderOpen = true
        return rec
    }

    private fun releaseRecorder(recorder: AudioRecord?) {
        safely("NoiseSuppressor.release") { noiseSuppressor?.release() }
        noiseSuppressor = null
        safely("AutomaticGainControl.release") { gainControl?.release() }
        gainControl = null
        safely("AudioRecord.stop") { recorder?.stop() }
        safely("AudioRecord.release") { recorder?.release() }
        safely("AudioInputRouter.cleanup") { routingCleanup?.invoke() }
        routingCleanup = null
        isRecorderOpen = false
    }

    /**
     * Captura PCM16 mono a 16 kHz e alimenta exclusivamente o sherpa-onnx KWS.
     * Amostras zeradas são apenas um diagnóstico de falha do microfone, nunca um gatilho.
     */
    private fun runCaptureSession() {
        var spotter = keywordSpotter ?: throw IllegalStateException("Motor sherpa-onnx não inicializado")
        val windowSamples = (SAMPLE_RATE_HZ * WINDOW_MS) / 1000
        val pcmBuffer = ShortArray(windowSamples)
        val floatBuffer = FloatArray(windowSamples)
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        var recorder: AudioRecord? = null
        var silentFrames = 0
        var zeroReads = 0
        var dozePausedNotified = false
        var stream = createProfileStream(spotter, currentWakeProfile)
        if (stream.ptr == 0L) {
            stream.release()
            throw IllegalStateException("sherpa-onnx não criou o stream KWS")
        }

        try {
            while (workerActive.get()) {
                if (pendingKeywordHotSwap.compareAndSet(true, false)) {
                    val targetProfile = currentWakeProfile
                    try {
                        val rebuilt = createKeywordSpotter(targetProfile)
                        val nextStream = createProfileStream(rebuilt, targetProfile)
                        if (nextStream.ptr != 0L) {
                            val oldStream = stream
                            val oldSpotter = spotter
                            stream = nextStream
                            keywordSpotter = rebuilt
                            spotter = rebuilt
                            safely("oldStream.release") { oldStream.release() }
                            safely("oldSpotter.release") { oldSpotter.release() }
                            if (!userPaused) {
                                updateNotification("sherpa-onnx KWS carregado — diga \"${targetProfile.displayName}\"")
                            }
                        } else {
                            safely("nextStream.release") { nextStream.release() }
                            safely("rebuilt.release") { rebuilt.release() }
                        }
                    } catch (e: Exception) {
                        Stats.lastError = "hot-swap KWS falhou: ${e.message}"
                    }
                }

                if (pendingMicReload.compareAndSet(true, false)) {
                    releaseRecorder(recorder)
                    recorder = null
                    captureHealthy = false
                }

                if (pendingManualBgVoice.compareAndSet(true, false)) {
                    releaseRecorder(recorder)
                    recorder = null
                    captureHealthy = false
                    handleBackgroundHandsFreeCommand()
                    return
                }

                if (isBatteryCriticalUnplugged()) {
                    releaseWakeLockSafely()
                    if (!Stats.economyMode) {
                        Stats.economyMode = true
                        updateNotification("Bateria crítica — escuta em pausa")
                    }
                    releaseRecorder(recorder)
                    recorder = null
                    captureHealthy = false
                    Thread.sleep(SLEEP_LOW_BATTERY_MS)
                    continue
                }
                if (Stats.economyMode) {
                    Stats.economyMode = false
                    updateNotification("sherpa-onnx KWS carregado — diga \"${currentWakeProfile.displayName}\"")
                }

                if (isDeepDozeUnplugged()) {
                    releaseWakeLockSafely()
                    releaseRecorder(recorder)
                    recorder = null
                    captureHealthy = false
                    if (!dozePausedNotified) {
                        dozePausedNotified = true
                        updateNotification("Modo Doze — escuta em standby econômico")
                    }
                    Thread.sleep(SLEEP_DOZE_IDLE_MS)
                    continue
                }
                if (dozePausedNotified) {
                    dozePausedNotified = false
                    updateNotification("sherpa-onnx KWS carregado — diga \"${currentWakeProfile.displayName}\"")
                }

                val inCall = audioManager != null && audioManager.mode != AudioManager.MODE_NORMAL
                if (userPaused || inCall || MainActivity.isFaceDownGlobal) {
                    releaseWakeLockSafely()
                    releaseRecorder(recorder)
                    recorder = null
                    captureHealthy = false
                    Thread.sleep(SLEEP_PAUSED_STATE_MS)
                    continue
                }

                // Half-duplex: libera o microfone durante comandos, TTS e transferência do evento.
                if (isSpeakerOrRecognizerBusy(audioManager)) {
                    releaseWakeLockSafely()
                    releaseRecorder(recorder)
                    recorder = null
                    captureHealthy = false
                    Thread.sleep(SLEEP_SPEAKER_GUARD_MS)
                    continue
                }

                acquireWakeLockSafely()
                if (recorder == null) recorder = createRecorder()
                val readCount = recorder.read(pcmBuffer, 0, windowSamples)
                if (readCount < 0) throw IllegalStateException("AudioRecord.read=$readCount")
                if (readCount == 0) {
                    if (++zeroReads >= MAX_CONSECUTIVE_ZERO_READS) {
                        zeroReads = 0
                        Thread.sleep(250L)
                    }
                    continue
                }
                zeroReads = 0

                var hasNonZeroSample = false
                for (i in 0 until readCount) {
                    val sample = pcmBuffer[i].toInt()
                    if (sample != 0) hasNonZeroSample = true
                    floatBuffer[i] = sample / 32768.0f
                }
                if (hasNonZeroSample) {
                    silentFrames = 0
                    captureHealthy = true
                } else {
                    captureHealthy = false
                    if (++silentFrames >= SILENT_FRAMES_BEFORE_RESTART) {
                        Stats.micSilencedEvents++
                        silentFrames = 0
                        releaseRecorder(recorder)
                        recorder = null
                        updateNotification("Microfone ocupado por outro app — aguardando liberar")
                        Thread.sleep(5_000L)
                        continue
                    }
                }

                // O nível de volume não participa da detecção: somente o decoder KWS decide.
                val samples = if (readCount == windowSamples) floatBuffer else floatBuffer.copyOf(readCount)
                stream.acceptWaveform(samples, sampleRate = SAMPLE_RATE_HZ)
                Stats.kwsFrames++

                var detectedKeyword = ""
                while (spotter.isReady(stream)) {
                    spotter.decode(stream)
                    Stats.kwsDecodes++
                    val result = spotter.getResult(stream)
                    if (result.keyword.isNotBlank()) {
                        spotter.reset(stream)
                        detectedKeyword = result.keyword
                        break
                    }
                }
                // Só zera o backoff depois de uma iteração completa do pipeline KWS.
                consecutiveFailures = 0

                if (detectedKeyword.isNotBlank()) {
                    // O microfone KWS é liberado antes do reconhecimento do comando no fluxo Flutter/2º plano.
                    releaseRecorder(recorder)
                    recorder = null
                    captureHealthy = false
                    Stats.detections++
                    Stats.voiceTriggers++
                    lastTriggerTimestamp = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
                    Stats.lastPhrase = detectedKeyword
                    wakeHandoffUntilMs = System.currentTimeMillis() + WAKE_HANDOFF_GUARD_MS
                    val activeLabel = currentWakeProfile.displayName
                    if (MainActivity.isActivityResumed && !FloatingOrbService.isSessionLocked) {
                        updateNotification("Palavra \"$activeLabel\" detectada — aguardando comando")
                        onWakeConfirmed(activeLabel)
                    } else {
                        handleBackgroundHandsFreeCommand()
                    }
                    return
                }
            }
        } finally {
            releaseRecorder(recorder)
            captureHealthy = false
            stream.release()
        }
    }

    private fun handleBackgroundHandsFreeCommand() {
        val pm = getSystemService(POWER_SERVICE) as? PowerManager
        val turnLock = try {
            pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Ultron::BgVoiceTurn")?.apply {
                setReferenceCounted(false)
                acquire(90_000L)
            }
        } catch (_: Throwable) {
            null
        }
        DynamicIslandService.updateState("listening", "Ouvindo...", "Toque ou arraste para parar")
        try {
            BackgroundVoiceResponder.runBackgroundTurn(
                context = this,
                onStatusUpdate = { status ->
                    updateNotification(status)
                    if (status.contains("Processando", ignoreCase = true) ||
                        status.contains("Pensando", ignoreCase = true)
                    ) {
                        DynamicIslandService.updateState("processing", "Processando...", status)
                    } else if (status.contains("Falando", ignoreCase = true) ||
                        status.contains("Respondendo", ignoreCase = true)
                    ) {
                        DynamicIslandService.updateState("speaking", "Respondendo", status)
                    }
                },
                onReplyNotification = { heard, reply ->
                    showBackgroundReplyNotification(heard, reply)
                },
            )
            if (!BackgroundVoiceResponder.wasCancelled()) {
                // Aguarda dissipação de eco após responder antes de reabrir o KWS.
                wakeHandoffUntilMs = System.currentTimeMillis() + POST_SPEECH_ECHO_GUARD_MS
                Thread.sleep(POST_SPEECH_ECHO_GUARD_MS)
            }
        } catch (_: InterruptedException) {
        } catch (e: Exception) {
            Stats.lastError = "bg voice: ${e.message}"
        } finally {
            try {
                if (turnLock?.isHeld == true) {
                    turnLock.release()
                }
            } catch (_: Throwable) {
            }
            if (DynamicIslandService.currentMode != IslandMode.DONE) {
                DynamicIslandService.updateState("idle")
            }
            if (workerActive.get() && !userPaused) {
                updateNotification("sherpa-onnx KWS carregado — diga \"${currentWakeProfile.displayName}\"")
            }
        }
    }

    private fun showBackgroundReplyNotification(heard: String, reply: String) {
        try {
            val nm = getSystemService(NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val openIntent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pending = PendingIntent.getActivity(
                this, 11, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("Você: ${heard.take(60)}")
                .setContentText(reply)
                .setStyle(NotificationCompat.BigTextStyle().bigText(reply))
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setAutoCancel(true)
                .setContentIntent(pending)
                .build()
            nm.notify(WAKE_NOTIFICATION_ID, notification)
        } catch (_: Exception) {
        }
    }

    /**
     * Wake word confirmada com app aberto: entrega o evento ao Flutter.
     */
    private fun onWakeConfirmed(phrase: String) {
        wakeHandoffUntilMs = System.currentTimeMillis() + WAKE_HANDOFF_GUARD_MS
        DynamicIslandService.performHaptic(this, IslandHapticKind.WAKE)
        DynamicIslandService.updateState("listening", "Ouvindo...", "Palavra \"$phrase\" detectada")
        MainActivity.notifyWakeWord(phrase)
        if (!MainActivity.isActivityResumed) {
            showWakeAlert()
        }
    }

    private fun showWakeAlert() {
        try {
            val nm = getSystemService(NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val openIntent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_WAKE_WORD, true)
            }
            val pending = PendingIntent.getActivity(
                this, 10, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val builder = NotificationCompat.Builder(this, WAKE_CHANNEL_ID)
                .setContentTitle("${currentWakeProfile.canonicalDisplayName} ouviu você")
                .setContentText("Toque para falar o comando")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setTimeoutAfter(15_000L)
                .setContentIntent(pending)
            val canFullScreen = Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
                nm.canUseFullScreenIntent()
            if (canFullScreen) {
                builder.setFullScreenIntent(pending, true)
            }
            nm.notify(WAKE_NOTIFICATION_ID, builder.build())
        } catch (e: Exception) {
            Stats.lastError = "wake alert: ${e.message}"
        }
    }

    private fun isDeviceChargingOrPlugged(): Boolean {
        val intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val plugged = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        return plugged != 0 ||
            status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
    }

    // Sentinela contínua mantém a escuta ativa mesmo com a tela apagada/Doze;
    // apenas bateria crítica desconectada (<= 15%) coloca o microfone em pausa.
    private fun isDeepDozeUnplugged(): Boolean = false

    /** Verifica a bateria no máximo a cada 30 s (antes era a cada frame). */
    private fun isBatteryCriticalUnplugged(): Boolean {
        val now = System.currentTimeMillis()
        if (now - lastBatteryCheckMs < BATTERY_CHECK_INTERVAL_MS) return batteryCritical
        lastBatteryCheckMs = now
        batteryCritical = try {
            val bm = getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            val level = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 50
            level in 1..15 && !isDeviceChargingOrPlugged()
        } catch (e: Exception) {
            wakeLogW("falha ao ler status de bateria: ${e.javaClass.simpleName}")
            false
        }
        return batteryCritical
    }

    private fun updateNotification(subtitle: String) {
        val manager = getSystemService(NOTIFICATION_SERVICE) as? NotificationManager ?: return
        manager.notify(NOTIFICATION_ID, buildNotification(subtitle))
    }

    private fun buildNotification(subtitle: String): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingOpen = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, UltronAudioService::class.java).apply {
            action = ACTION_STOP
        }
        val pendingStop = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val timeIntent = Intent(this, UltronAudioService::class.java).apply {
            action = ACTION_SAY_TIME
        }
        val pendingTime = PendingIntent.getService(
            this,
            2,
            timeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val pauseIntent = Intent(this, UltronAudioService::class.java).apply {
            action = ACTION_TOGGLE_PAUSE
        }
        val pendingPause = PendingIntent.getService(
            this,
            3,
            pauseIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("${currentWakeProfile.canonicalDisplayName} Sentinela de Voz")
            .setContentText(subtitle)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pendingOpen)
            .addAction(
                android.R.drawable.ic_media_pause,
                if (userPaused) "Retomar" else "Pausar",
                pendingPause
            )
            .addAction(android.R.drawable.ic_lock_idle_alarm, "Que horas são?", pendingTime)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Parar Escuta", pendingStop)
            .build()
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "U.L.T.R.O.N. Sentinela de Voz",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Escuta contínua da palavra de ativação com bloqueio Anti-Eco"
                    setShowBadge(false)
                }
            )
            manager.createNotificationChannel(
                NotificationChannel(
                    WAKE_CHANNEL_ID,
                    "U.L.T.R.O.N. Ativação por voz",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Abre o U.L.T.R.O.N. quando você diz a palavra de ativação"
                    setShowBadge(false)
                }
            )
        }
    }

    private fun acquireWakeLockSafely() {
        safely("WakeLock.acquire") {
            if (wakeLock?.isHeld != true) wakeLock?.acquire()
        }
    }

    private fun releaseWakeLockSafely() {
        safely("WakeLock.release") {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // O foreground service sobrevive ao swipe do app; apenas registra para diagnóstico.
        Stats.lastError = "app removido dos recentes (serviço mantido)"
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        workerActive.set(false)
        isRunning = false
        vadThread?.interrupt()
        safely("unregisterDozeReceiver") {
            dozeReceiver?.let { unregisterReceiver(it) }
        }
        dozeReceiver = null
        // O worker libera o KeywordSpotter no finally, depois de soltar o stream nativo.
        releaseWakeLockSafely()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
