package com.viniciusnpaula.ultron_mobile

import android.app.KeyguardManager
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Executa um turno completo de voz em 2º plano quando o usuário chama "Ultron"
 * com o app fechado/minimizado ou tela bloqueada:
 * microfone nativo AudioRecord -> STT não-Google (Groq/Whisper) -> ações locais ou IA + [ACTION:...] ->
 * grava no histórico criptografado -> Fish Audio API (ou TTS offline Android).
 */
object BackgroundVoiceResponder {
    private const val SAMPLE_RATE_HZ = 16000
    private const val CHUNK_SAMPLES = 1600 // 100 ms
    private const val CHUNK_BYTES = CHUNK_SAMPLES * 2
    private const val MAX_WAIT_SPEECH_CHUNKS = 75 // 7.5 s esperando começar a falar
    private const val SILENCE_END_CHUNKS = 8 // 0.8 s de silêncio encerra comando com folga natural
    private const val MAX_SPEECH_CHUNKS = 100 // 10 s máx. por turno
    private const val PRE_SPEECH_CHUNKS = 4 // 400 ms pré-fala

    private data class BackgroundTurnResult(
        val speakText: String,
        val displayText: String,
        val senderLabel: String,
        val outcome: DeviceHardwareHelper.HapticOutcome = DeviceHardwareHelper.HapticOutcome.CONFIRMED,
        val fastLaneReceipt: String? = null,
        val hasExecutedAction: Boolean = false,
    )

    private data class AiQueryResult(
        val text: String,
        val providerLabel: String,
    )

    private val cancelRequested = AtomicBoolean(false)

    @Volatile
    private var activeAudioRecord: AudioRecord? = null

    fun wasCancelled(): Boolean = cancelRequested.get()

    fun cancelActiveTurn() {
        cancelRequested.set(true)
        try {
            activeAudioRecord?.stop()
        } catch (_: Throwable) {
        }
        try {
            UltronTtsHelper.stopAll()
        } catch (_: Throwable) {
        }
    }

    @JvmOverloads
    fun runBackgroundTurn(
        context: Context,
        onStatusUpdate: (String) -> Unit,
        onReplyNotification: (String, String) -> Unit,
        onRequireUnlock: (() -> Unit)? = null,
    ) {
        cancelRequested.set(false)
        val cfg = BackgroundVoiceConfigStore.load(context)
        AudioFocusDucker.acquire(context, "bg_turn")

        try {
            val discreetAtStart = DiscreetModeStore.evaluate(context)
            if (!discreetAtStart.effectiveSilent) {
                WakeConfirmationSound.playCueBlocking(context, UltronSoundCue.WAKE_DETECTED)
            } else {
                DeviceHardwareHelper.triggerDeterministicHaptic(
                    context,
                    DeviceHardwareHelper.HapticOutcome.CONFIRMED,
                )
            }
            if (cancelRequested.get()) return
            DynamicIslandService.performHaptic(context, IslandHapticKind.WAKE)
            FloatingOrbService.updateState(OrbState.LISTENING)
            onStatusUpdate("Ouvindo comando em segundo plano…")

            val pcm = captureCommandPcm(context)
            if (cancelRequested.get() || pcm == null || pcm.isEmpty()) {
                return
            }

            if (!DiscreetModeStore.evaluate(context).effectiveSilent) {
                WakeConfirmationSound.playCueAsync(context, UltronSoundCue.SPEECH_END)
            }

            if (!cfg.hasStt) {
                val msg = "Operador, configure uma chave Groq nas configurações de IA para comandos em segundo plano."
                DeviceHardwareHelper.triggerDeterministicHaptic(
                    context,
                    DeviceHardwareHelper.HapticOutcome.FAILED,
                )
                if (DiscreetModeStore.evaluate(context).effectiveSilent) {
                    ResponseContinuityService.postSilentDiscreetSummary(context, "Chave STT necessária", msg)
                } else {
                    if (!FloatingOrbService.isIslandActive) {
                        onReplyNotification("Chave STT necessária", msg)
                    }
                    FloatingOrbService.updateState(OrbState.SPEAKING)
                    WakeConfirmationSound.playCueBlocking(context, UltronSoundCue.TTS_START)
                    UltronTtsHelper.speakBlocking(context, msg)
                    if (!cancelRequested.get()) {
                        WakeConfirmationSound.playCueAsync(context, UltronSoundCue.TTS_END)
                    }
                }
                return
            }

            FloatingOrbService.updateState(OrbState.PROCESSING)
            onStatusUpdate("Transcrevendo comando…")
            val wav = buildWav(pcm, SAMPLE_RATE_HZ)
            val transcript = transcribeWhisper(cfg, wav)?.trim().orEmpty()
            if (cancelRequested.get() || transcript.length < 2) {
                return
            }

            val activeProfile = UltronAudioService.currentWakeProfile
            val activeName = activeProfile.canonicalDisplayName
            SfxSoundPoolChannel.setSfxBank(activeProfile.sfxBankId)
            val userTs = System.currentTimeMillis()
            var resolvedAiLabel = cfg.aiModel
            val result = tryLocalAction(context, transcript) ?: run {
                FloatingOrbService.updateState(OrbState.PROCESSING)
                onStatusUpdate("Consultando $activeName…")
                val aiRes = queryAi(context, cfg, transcript)
                if (cancelRequested.get()) return
                if (aiRes == null || aiRes.text.isBlank()) {
                    val fallback = "Não consegui consultar o provedor de inteligência artificial agora, operador."
                    BackgroundTurnResult(
                        speakText = fallback,
                        displayText = fallback,
                        senderLabel = "$activeName (2º plano)",
                        outcome = DeviceHardwareHelper.HapticOutcome.FAILED,
                    )
                } else {
                    resolvedAiLabel = aiRes.providerLabel
                    val sanitizedReply = WakeWordMatcher.sanitizeSubservience(aiRes.text, activeProfile)
                    executeAiActionTags(context, sanitizedReply, aiRes.providerLabel, onRequireUnlock)
                }
            }
            if (cancelRequested.get()) return

            val cleanSpeech = WakeWordMatcher.sanitizeSubservience(
                sanitizeForSpeech(result.speakText),
                activeProfile,
            )
            val replyTs = System.currentTimeMillis()
            val recordedDisplay = if (result.fastLaneReceipt != null) {
                "${result.displayText}\n[FastLane:${result.fastLaneReceipt}]"
            } else {
                result.displayText
            }
            if (recordedDisplay.isNotBlank()) {
                DynamicIslandService.updateStatusMeta(
                    lastReply = cleanSpeech.ifBlank { recordedDisplay },
                    aiProvider = resolvedAiLabel,
                )
                BackgroundChatStore.enqueueTurn(
                    context,
                    BackgroundChatTurn(
                        userText = transcript,
                        assistantText = recordedDisplay,
                        senderLabel = result.senderLabel,
                        userTimestampMs = userTs,
                        replyTimestampMs = replyTs,
                    ),
                )
                MainActivity.notifyBackgroundTurn()
            }

            DeviceHardwareHelper.triggerDeterministicHaptic(context, result.outcome)
            val discreetNow = DiscreetModeStore.evaluate(context)
            if (result.hasExecutedAction &&
                result.outcome == DeviceHardwareHelper.HapticOutcome.CONFIRMED &&
                !discreetNow.effectiveSilent
            ) {
                WakeConfirmationSound.playCueBlocking(context, UltronSoundCue.ACTION_DONE)
            }

            if (cleanSpeech.isEmpty()) {
                DynamicIslandService.showTaskCompleted("Ação executada", transcript.take(40))
                return
            }

            if (discreetNow.effectiveSilent) {
                ResponseContinuityService.postSilentDiscreetSummary(context, transcript, cleanSpeech)
                DynamicIslandService.showTaskCompleted("Discreto", cleanSpeech.take(36))
                return
            }

            if (!FloatingOrbService.isIslandActive) {
                onReplyNotification(transcript, cleanSpeech)
            }
            FloatingOrbService.updateState(OrbState.SPEAKING)
            onStatusUpdate("Respondendo…")
            WakeConfirmationSound.playCueBlocking(context, UltronSoundCue.TTS_START)
            speakReply(context, cfg, cleanSpeech)
            if (!cancelRequested.get()) {
                WakeConfirmationSound.playCueAsync(context, UltronSoundCue.TTS_END)
            }
            DynamicIslandService.showTaskCompleted("Respondido", "Pronto")
        } finally {
            AudioFocusDucker.release(context, "bg_turn")
            FloatingOrbService.updateState(OrbState.IDLE)
        }
    }

    private fun captureCommandPcm(context: Context): ByteArray? {
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuf <= 0) return null
        val bufSize = max(minBuf, CHUNK_BYTES * 4)

        val candidates = listOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.DEFAULT,
        )
        val opened = try {
            AudioInputRouter.openAudioRecord(
                context = context,
                sampleRate = SAMPLE_RATE_HZ,
                bufferSize = bufSize,
                defaultSources = candidates,
                enableBluetoothSco = true,
            )
        } catch (_: SecurityException) {
            null
        } ?: return null

        val activeRec = opened.record
        val routingCleanup = opened.cleanupRouting
        var aec: AcousticEchoCanceler? = null
        var ns: NoiseSuppressor? = null
        try {
            val sessionId = activeRec.audioSessionId
            if (AcousticEchoCanceler.isAvailable()) {
                aec = AcousticEchoCanceler.create(sessionId)?.apply { enabled = true }
            }
            if (NoiseSuppressor.isAvailable()) {
                ns = NoiseSuppressor.create(sessionId)?.apply { enabled = true }
            }
        } catch (_: Throwable) {
        }

        val out = ByteArrayOutputStream()
        val preRing = ArrayDeque<ByteArray>()
        val chunkBuf = ByteArray(CHUNK_BYTES)
        var speechStarted = false
        var silenceChunks = 0
        var speechChunks = 0
        var waitChunks = 0
        var noiseFloor = 160.0
        var noiseInitialized = false

        try {
            activeAudioRecord = activeRec
            while (true) {
                if (MainActivity.isActivityResumed || cancelRequested.get()) return null
                val read = activeRec.read(chunkBuf, 0, CHUNK_BYTES)
                if (read <= 0) break
                val chunk = chunkBuf.copyOf(read)
                val rms = computeRmsInt16(chunk)
                DynamicIslandService.updateAudioRms(((rms - 60.0) / 2800.0).toFloat().coerceIn(0f, 1f))

                if (!speechStarted) {
                    waitChunks++
                    val clampedRms = rms.coerceIn(20.0, 2200.0)
                    if (!noiseInitialized) {
                        noiseFloor = clampedRms
                        noiseInitialized = true
                    } else if (waitChunks <= 3) {
                        noiseFloor = noiseFloor * 0.6 + clampedRms * 0.4
                    }
                    preRing.addLast(chunk)
                    while (preRing.size > PRE_SPEECH_CHUNKS) {
                        preRing.removeFirst()
                    }
                    val startThreshold = max(180.0, noiseFloor * 2.25 + 65.0)
                    if (rms >= startThreshold) {
                        speechStarted = true
                        for (pre in preRing) {
                            out.write(pre)
                        }
                        preRing.clear()
                        speechChunks = 1
                    } else {
                        // EMA assimétrico contínuo durante espera de fala
                        val alpha = if (clampedRms < noiseFloor) 0.2 else 0.06
                        noiseFloor = (noiseFloor * (1.0 - alpha) + clampedRms * alpha)
                            .coerceIn(20.0, 2200.0)
                        if (waitChunks >= MAX_WAIT_SPEECH_CHUNKS) {
                            return null
                        }
                    }
                } else {
                    out.write(chunk)
                    speechChunks++
                    val keepThreshold = max(125.0, noiseFloor * 1.45 + 30.0)
                    if (rms < keepThreshold) {
                        silenceChunks++
                        val requiredSilence = if (speechChunks >= 35) 6 else SILENCE_END_CHUNKS
                        if (silenceChunks >= requiredSilence) break
                    } else {
                        silenceChunks = 0
                    }
                    if (speechChunks >= MAX_SPEECH_CHUNKS) break
                }
            }
            return if (speechStarted && speechChunks >= 2 && out.size() > CHUNK_BYTES) {
                out.toByteArray()
            } else {
                null
            }
        } catch (_: Throwable) {
            return null
        } finally {
            activeAudioRecord = null
            try {
                aec?.release()
            } catch (_: Throwable) {
            }
            try {
                ns?.release()
            } catch (_: Throwable) {
            }
            try {
                activeRec.stop()
            } catch (_: Throwable) {
            }
            try {
                activeRec.release()
            } catch (_: Throwable) {
            }
            try {
                routingCleanup()
            } catch (_: Throwable) {
            }
        }
    }

    private fun computeRmsInt16(pcm: ByteArray): Double {
        val count = pcm.size / 2
        if (count <= 0) return 0.0
        var sum = 0.0
        var i = 0
        while (i + 1 < pcm.size) {
            val lo = pcm[i].toInt() and 0xFF
            val hi = pcm[i + 1].toInt()
            sum += ((hi shl 8) or lo).toDouble()
            i += 2
        }
        val mean = sum / count
        var sumSq = 0.0
        i = 0
        while (i + 1 < pcm.size) {
            val lo = pcm[i].toInt() and 0xFF
            val hi = pcm[i + 1].toInt()
            val centered = ((hi shl 8) or lo).toDouble() - mean
            sumSq += centered * centered
            i += 2
        }
        return sqrt(sumSq / count)
    }

    private fun buildWav(pcm: ByteArray, sampleRate: Int): ByteArray {
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        val byteRate = sampleRate * 2
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(36 + pcm.size)
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16)
        header.putShort(1.toShort())
        header.putShort(1.toShort())
        header.putInt(sampleRate)
        header.putInt(byteRate)
        header.putShort(2.toShort())
        header.putShort(16.toShort())
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(pcm.size)
        val out = ByteArray(44 + pcm.size)
        System.arraycopy(header.array(), 0, out, 0, 44)
        System.arraycopy(pcm, 0, out, 44, pcm.size)
        return out
    }

    private fun transcribeWhisper(cfg: BackgroundVoiceConfig, wav: ByteArray): String? {
        val boundary = "----UltronVoice${System.currentTimeMillis()}"
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(cfg.sttUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 20_000
                doOutput = true
                setRequestProperty("Authorization", "Bearer ${cfg.sttKey}")
                setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            }
            DataOutputStream(conn.outputStream).use { out ->
                fun writeField(name: String, value: String) {
                    out.writeBytes("--$boundary\r\n")
                    out.writeBytes("Content-Disposition: form-data; name=\"$name\"\r\n\r\n")
                    out.write(value.toByteArray(Charsets.UTF_8))
                    out.writeBytes("\r\n")
                }
                writeField("model", cfg.sttModel)
                if (cfg.sttLanguage.isNotBlank()) {
                    writeField("language", cfg.sttLanguage)
                }
                writeField("response_format", "json")
                out.writeBytes("--$boundary\r\n")
                out.writeBytes("Content-Disposition: form-data; name=\"file\"; filename=\"command.wav\"\r\n")
                out.writeBytes("Content-Type: audio/wav\r\n\r\n")
                out.write(wav)
                out.writeBytes("\r\n--$boundary--\r\n")
                out.flush()
            }
            if (conn.responseCode !in 200..299) return null
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            JSONObject(body).optString("text", "").trim()
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun isDeviceLocked(context: Context): Boolean {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        return km?.isDeviceLocked == true
    }

    private fun stripConversationalFillers(text: String): String {
        var current = text.trim()
            .trimEnd('.', '!', '?', ',', ';', ':')
            .trim()
        val leadingPatterns = listOf(
            Regex("""^(?:(?:ei|oi|ol[aá]|ok|e\s*a[ií]|fala)\s+)?(?:ultron|jarvis|vis[aã]o|viz[aã]o|vision)[,\s]+""", RegexOption.IGNORE_CASE),
            Regex("""^(?:por\s+favor|pfv|por\s+gentileza)[,\s]+""", RegexOption.IGNORE_CASE),
            Regex("""^(?:voc[eê]|vc)\s+(?:pode|poderia|consegue)\s+""", RegexOption.IGNORE_CASE),
            Regex("""^(?:pode|poderia|consegue|tem\s+como|faz\s+o\s+favor\s+de|quero\s+que(?:\s+voc[eê]|\s+vc)?)\s+""", RegexOption.IGNORE_CASE),
        )
        val trailingPattern = Regex(
            """(?:\s+(?:para\s+mim|pra\s+mim|por\s+favor|por\s+gentileza|pfv|aqui|a[ií]|agora|r[aá]pido|logo|se\s+puder|se\s+conseguir|por\s+obs[eé]quio|ok|t[aá]|viu|ultron|jarvis|vis[aã]o))+$""",
            RegexOption.IGNORE_CASE,
        )
        var prev: String
        do {
            prev = current
            for (p in leadingPatterns) {
                current = p.replace(current, "").trim()
            }
            current = trailingPattern.replace(current, "").trim()
        } while (current != prev && current.isNotEmpty())
        if (WakeWordMatcher.hotwordIndex(current, anyProfile = true) == 0) {
            current = WakeWordMatcher.extractCommand(current, anyProfile = true)
        }
        return current
    }

    private fun tryLocalAction(context: Context, rawTranscript: String): BackgroundTurnResult? {
        val clean = stripConversationalFillers(rawTranscript)
        if (clean.isEmpty()) return null
        val lower = clean.lowercase(Locale("pt", "BR"))

        // Frases compostas / multi-intenção ("abra o whatsapp e veja...", "liga a lanterna depois...")
        // vão direto para a IA interpretar o pedido completo com todas as ações juntas.
        val hasMultiClause = Regex(
            """\b(?:e\s+(?:tamb[eé]m|depois|j[aá]|me|liga|desliga|abre|abra|aumenta|diminui|abaixa|pausa|toca|coloca|bota|manda|envia|v[eê]|veja|leia)|ent[aã]o|mas\s|antes\s+de|depois\s+de)\b""",
        ).containsMatchIn(lower)
        if (hasMultiClause) return null

        fun actionTurn(
            speak: String,
            log: String,
            outcome: DeviceHardwareHelper.HapticOutcome = DeviceHardwareHelper.HapticOutcome.CONFIRMED,
        ): BackgroundTurnResult = BackgroundTurnResult(
            speakText = speak,
            displayText = "$speak\n\n[Hardware: $log]",
            senderLabel = "Via Expressa Local (2º plano)",
            outcome = outcome,
            fastLaneReceipt = outcome.id.uppercase(Locale.US),
            hasExecutedAction = outcome == DeviceHardwareHelper.HapticOutcome.CONFIRMED,
        )

        // Se a frase indicar agendamento ("às 14 horas", "daqui 20 min", "todo dia", "amanhã", "agendar"),
        // não executa imediatamente: delega para a IA gerar [ACTION:FLOW_CREATE:...].
        val looksScheduled = Regex(
            """(?:\b(?:[aà]s|as)\s+\d{1,2}(?::\d{2}|\s*h(?:oras?)?)\b|\b(?:daqui(?:\s+a)?|em)\s+\d+\s*(?:m|min|minutos?|h|horas?)\b|\btodo\s+dia\b|\bdiariamente\b|\bamanh[aã]\b|\b(?:agendar|programe|programar)\b)""",
        ).containsMatchIn(lower)
        if (looksScheduled) return null

        val activeProfile = UltronAudioService.currentWakeProfile
        val activeName = activeProfile.canonicalDisplayName

        // 1. Horas / Data
        if (lower.contains("que horas") || lower.contains("horário") || lower.contains("hora atual")) {
            val now = SimpleDateFormat("HH:mm", Locale("pt", "BR")).format(Date())
            val speak = "Operador, agora são $now."
            return BackgroundTurnResult(speak, speak, "$activeName (2º plano)")
        }
        if (lower.contains("que dia") || lower.contains("qual a data") || lower.contains("data de hoje")) {
            val today = SimpleDateFormat("dd 'de' MMMM", Locale("pt", "BR")).format(Date())
            val speak = "Hoje é dia $today, operador."
            return BackgroundTurnResult(speak, speak, "$activeName (2º plano)")
        }

        // 2. Lanterna
        if (Regex("""\b(ligar|acender|ativar|liga|acende|ativa)\b.*\b(lanterna|flash|luz)\b|\b(lanterna|flash)\s+(on|ligar|acesa)\b""").containsMatchIn(lower)) {
            return try {
                val on = DeviceHardwareHelper.setTorch(context, true)
                actionTurn("Lanterna ligada.", "🔦 Lanterna: ${if (on) "ON" else "OFF"}")
            } catch (e: Throwable) {
                actionTurn("Não consegui ligar a lanterna.", "⚠️ Lanterna: ${e.message}")
            }
        }
        if (Regex("""\b(desligar|apagar|desativar|desliga|apaga|desativa)\b.*\b(lanterna|flash|luz)\b|\b(lanterna|flash)\s+(off|desligar|apagada)\b""").containsMatchIn(lower)) {
            return try {
                val on = DeviceHardwareHelper.setTorch(context, false)
                actionTurn("Lanterna desligada.", "🔦 Lanterna: ${if (on) "ON" else "OFF"}")
            } catch (e: Throwable) {
                actionTurn("Não consegui desligar a lanterna.", "⚠️ Lanterna: ${e.message}")
            }
        }
        if (lower == "lanterna" || lower == "alternar lanterna" || lower == "flash") {
            return try {
                val on = DeviceHardwareHelper.toggleTorch(context)
                actionTurn(if (on) "Lanterna ligada." else "Lanterna desligada.", "🔦 Lanterna: ${if (on) "ON" else "OFF"}")
            } catch (e: Throwable) {
                actionTurn("Não consegui alternar a lanterna.", "⚠️ Lanterna: ${e.message}")
            }
        }

        // 2B. Bluetooth & Modo de Som (imediato)
        if (Regex("""\b(ligar|ativar|liga|ativa)\b.*\bbluetooth\b|\bbluetooth\s+(on|ligar)\b""").containsMatchIn(lower)) {
            val res = DeviceHardwareHelper.setBluetoothState(context, true)
            return actionTurn(res.detail, if (res.confirmed) "🦷 Bluetooth ligado" else "⚠️ ${res.detail}")
        }
        if (Regex("""\b(desligar|desativar|desliga|desativa)\b.*\bbluetooth\b|\bbluetooth\s+(off|desligar)\b""").containsMatchIn(lower)) {
            val res = DeviceHardwareHelper.setBluetoothState(context, false)
            return actionTurn(res.detail, if (res.confirmed) "🦷 Bluetooth desligado" else "⚠️ ${res.detail}")
        }
        if (Regex("""\b(modo\s+silencioso|colocar\s+no\s+silencioso|silenciar\s+(?:o\s+)?celular)\b""").containsMatchIn(lower)) {
            val res = DeviceHardwareHelper.setRingerMode(context, "silent")
            val detail = res["detail"]?.toString() ?: "Modo silencioso aplicado."
            return actionTurn(detail, "🔕 $detail")
        }
        if (Regex("""\b(modo\s+vibrar|colocar\s+no\s+vibrar)\b""").containsMatchIn(lower)) {
            val res = DeviceHardwareHelper.setRingerMode(context, "vibrate")
            val detail = res["detail"]?.toString() ?: "Modo vibrar ativado."
            return actionTurn(detail, "📳 $detail")
        }
        if (Regex("""\b(modo\s+normal|som\s+normal|ativar\s+toque)\b""").containsMatchIn(lower)) {
            val res = DeviceHardwareHelper.setRingerMode(context, "normal")
            val detail = res["detail"]?.toString() ?: "Modo normal ativado."
            return actionTurn(detail, "🔔 $detail")
        }

        // 3. Volume
        Regex("""\bvolume\s*(?:em|para|no|na|a)?\s*(\d{1,3})\s*%?""").find(lower)?.let { m ->
            val target = (m.groupValues[1].toIntOrNull() ?: 50).coerceIn(0, 100)
            val updated = DeviceHardwareHelper.setMediaVolumePercent(context, target, showUi = true)
            return actionTurn("Volume em $updated por cento.", "🔊 Volume: $updated%")
        }
        if (Regex("""\b(aumentar|subir|aumenta|sobe|mais)\s+(?:o\s+)?volume\b""").containsMatchIn(lower)) {
            val updated = DeviceHardwareHelper.adjustMediaVolume(context, "up", showUi = true)
            return actionTurn("Volume aumentado para $updated por cento.", "🔊 Volume: $updated%")
        }
        if (Regex("""\b(diminuir|abaixar|baixar|reduzir|diminui|abaixa|baixa|menos)\s+(?:o\s+)?volume\b""").containsMatchIn(lower)) {
            val updated = DeviceHardwareHelper.adjustMediaVolume(context, "down", showUi = true)
            return actionTurn("Volume reduzido para $updated por cento.", "🔉 Volume: $updated%")
        }
        if (Regex("""\b(silenciar|mutar|mudo|deixar no mudo|tirar o som)\b""").containsMatchIn(lower)) {
            DeviceHardwareHelper.adjustMediaVolume(context, "mute", showUi = true)
            return actionTurn("Áudio silenciado.", "🔇 Áudio silenciado")
        }
        if (Regex("""\b(desmutar|ativar o som|ligar o som|tirar do mudo)\b""").containsMatchIn(lower)) {
            val updated = DeviceHardwareHelper.adjustMediaVolume(context, "unmute", showUi = true)
            return actionTurn("Som reativado em $updated por cento.", "🔊 Volume: $updated%")
        }

        // 4. Controle de Mídia
        val mediaAction = when {
            Regex("""\b(pr[oó]xima|avan[cç]ar|pular)\s+(?:a\s+)?(?:m[uú]sica|faixa|v[ií]deo|m[ií]dia)\b|^(?:pr[oó]xima|pular)$""").containsMatchIn(lower) ->
                Triple("next", "Próxima faixa.", "⏭️ Próxima faixa")
            Regex("""\b(?:m[uú]sica|faixa|v[ií]deo)\s+anterior\b|\bvoltar\s+(?:a\s+)?(?:m[uú]sica|faixa)\b""").containsMatchIn(lower) ->
                Triple("previous", "Faixa anterior.", "⏮️ Faixa anterior")
            Regex("""\b(pausar|pausa)\s+(?:a\s+)?(?:m[uú]sica|m[ií]dia|reprodu[cç][aã]o|v[ií]deo|spotify|player)\b|^(?:pausar|pausa|parar\s+m[uú]sica)$""").containsMatchIn(lower) ->
                Triple("pause", "Mídia pausada.", "⏸️ Mídia pausada")
            Regex("""\b(tocar|reproduzir|continuar|retomar|dar\s+play|play\s+na)\s+(?:a\s+)?(?:m[uú]sica|m[ií]dia|reprodu[cç][aã]o|v[ií]deo|spotify|player)\b|^(?:dar\s+)?play$|^(?:retomar|continuar)\s+m[uú]sica$""").containsMatchIn(lower) ->
                Triple("play", "Reproduzindo mídia.", "▶️ Reprodução retomada")
            else -> null
        }
        if (mediaAction != null) {
            val prefApp = when {
                lower.contains("spotify") -> "spotify"
                lower.contains("youtube") -> "youtube"
                else -> ""
            }
            val mediaRes = DeviceHardwareHelper.dispatchMediaControlVerified(
                context,
                mediaAction.first,
                prefApp,
            )
            return when (mediaRes.status) {
                "confirmed" -> if (mediaRes.launchedApp.isNotEmpty()) {
                    actionTurn(
                        "Abri o ${mediaRes.launchedApp} e retomei a reprodução.",
                        "▶️ ${mediaRes.launchedApp} aberto e tocando",
                    )
                } else {
                    actionTurn(mediaAction.second, mediaAction.third)
                }
                "opened_needs_play" -> {
                    val appName = mediaRes.launchedApp.ifEmpty { "aplicativo de música" }
                    actionTurn(
                        "O $appName estava fechado, então abri o aplicativo para você. Toque em play para continuar.",
                        "📱 $appName aberto (aguardando play)",
                    )
                }
                "no_active_session" -> {
                    val appHint = if (prefApp.isNotEmpty()) prefApp.replaceFirstChar { it.uppercase() } else "player de mídia"
                    actionTurn(
                        "Não há nenhuma reprodução ativa no $appHint.",
                        "⚠️ Sem sessão de mídia ativa ($appHint)",
                    )
                }
                else -> actionTurn(
                    "Enviei o comando de mídia, mas não consegui confirmar se o player respondeu.",
                    "❔ Comando de mídia enviado (efeito não confirmado)",
                )
            }
        }

        // 5. Bateria e status do aparelho
        if (Regex("""\b(bateria|quanta bateria|status do celular|status do sistema|mem[oó]ria ram)\b""").containsMatchIn(lower)) {
            val st = DeviceHardwareHelper.readDeviceStatus(context)
            val bat = st["batteryLevel"] as? Int ?: -1
            val charging = if (st["isCharging"] == true) " carregando" else ""
            val ramFree = st["ramFreeMb"] as? Int ?: 0
            val vol = st["volumePercent"] as? Int ?: 0
            val speak = "Bateria em $bat por cento$charging, volume em $vol por cento e $ramFree megabytes de RAM livres."
            return actionTurn(speak, "📊 Bateria: $bat% • RAM livre: $ramFree MB")
        }

        // 6. Vibração
        if (lower == "vibrar" || lower == "testar vibração" || lower == "vibracao") {
            DeviceHardwareHelper.triggerVibration(context, 350L)
            return actionTurn("Vibrando dispositivo.", "📳 Vibração executada")
        }

        // 7. Alarme e Timer
        Regex("""\b(?:alarme|despertador)\s+(?:para\s+|às\s+|as\s+)?(\d{1,2})[:h](\d{2})\b""").find(lower)?.let { m ->
            val h = (m.groupValues[1].toIntOrNull() ?: 7).coerceIn(0, 23)
            val min = (m.groupValues[2].toIntOrNull() ?: 0).coerceIn(0, 59)
            DeviceHardwareHelper.setAlarm(context, h, min, activeName, skipUi = true)
            val hh = h.toString().padStart(2, '0')
            val mm = min.toString().padStart(2, '0')
            return actionTurn("Alarme definido para $hh horas e $mm minutos.", "⏰ Alarme $hh:$mm")
        }
        Regex("""\b(?:timer|temporizador|cron[oô]metro)\s+(?:de\s+)?(\d+)\s*(seg|segundo|segundos|s|min|minuto|minutos|m)?\b""").find(lower)?.let { m ->
            val amount = (m.groupValues[1].toIntOrNull() ?: 1).coerceAtLeast(1)
            val unit = m.groupValues[2].ifBlank { "m" }
            val isSec = unit.startsWith("s")
            val secs = if (isSec) amount else amount * 60
            DeviceHardwareHelper.setTimer(context, secs, "$activeName Timer", skipUi = true)
            val unitLabel = if (isSec) "segundos" else "minutos"
            return actionTurn("Timer de $amount $unitLabel iniciado.", "⏱️ Timer (${secs}s)")
        }

        // 8. Nota rápida / Inbox Obsidian (Inbox/Notas_Rapidas.md)
        Regex("""^(?:(?:ultron|jarvis|vis[aã]o|viz[aã]o|vision)[,\s]+)?(?:anota|anote|anotar|nota\s+r[aá]pida|salvar\s+nota|captura\s+r[aá]pida)[:\s]+(.+)$""", RegexOption.IGNORE_CASE).find(clean)?.let { m ->
            val body = m.groupValues[1].trim()
            if (body.isNotEmpty()) {
                val fname = DeviceHardwareHelper.appendObsidianEntry(
                    context,
                    "Inbox",
                    "",
                    body,
                    fileNameOverride = "Notas_Rapidas.md",
                )
                return if (fname != null) {
                    actionTurn("Anotado em notas rápidas.", "📝 Inbox/$fname")
                } else {
                    actionTurn(
                        "Não consegui acessar a pasta do cofre para salvar a nota.",
                        "⚠️ Falha ao salvar em Inbox/Notas_Rapidas.md",
                        DeviceHardwareHelper.HapticOutcome.FAILED,
                    )
                }
            }
        }
        Regex("""^(?:capturar\s+ideia|anotar\s+ideia|ideia|inbox)[:\s]+(.+)$""", RegexOption.IGNORE_CASE).find(clean)?.let { m ->
            val body = m.groupValues[1].trim()
            if (body.isNotEmpty()) {
                val fname = DeviceHardwareHelper.appendObsidianEntry(context, "Inbox", "", body)
                val log = if (fname != null) "💡 Ideia salva ($fname)" else "💡 Ideia registrada"
                return actionTurn("Ideia salva no Inbox do seu segundo cérebro.", log)
            }
        }

        // 8b. Próximo evento da agenda local (CalendarContract, zero-desbloqueio)
        if (Regex("""(?:pr[oó]ximo\s+(?:compromisso|evento)|o\s+que\s+tenho\s+na\s+agenda|minha\s+agenda|tenho\s+algum\s+compromisso)""", RegexOption.IGNORE_CASE).containsMatchIn(lower)) {
            val ev = DeviceHardwareHelper.getNextCalendarEvent(context)
            return when {
                !ev.hasPermission -> actionTurn(
                    "Preciso da permissão de agenda para consultar seus compromissos.",
                    "🔒 Permissão READ_CALENDAR pendente",
                    DeviceHardwareHelper.HapticOutcome.UNCERTAIN,
                )
                ev.found -> {
                    val where = if (ev.location.isNotBlank()) ", em ${ev.location}" else ""
                    actionTurn(
                        "Seu próximo compromisso é ${ev.title}, ${ev.whenLabel}$where.",
                        "📅 Agenda: ${ev.title} (${ev.whenLabel})",
                    )
                }
                else -> actionTurn(
                    "Você não tem compromissos nos próximos 7 dias.",
                    "📅 Agenda livre (7 dias)",
                )
            }
        }

        // 8c. Conversões rápidas de unidades / elétrica (< 10ms offline)
        LocalUnitConverter.tryConvert(clean)?.let { conv ->
            return actionTurn(conv.spoken, conv.display)
        }

        // 8d. Ações privilegiadas locais via Shizuku (quando ativo e autorizado)
        tryShizukuLocalAction(context, lower)?.let { shizukuRes ->
            return shizukuRes
        }

        // 9. Pesquisa Web
        Regex("""^(?:pesquisar|buscar na web|procurar no google)\s+(.+)$""", RegexOption.IGNORE_CASE).find(clean)?.let { m ->
            val q = m.groupValues[1].trim()
            if (q.isNotEmpty()) {
                DeviceHardwareHelper.openUrl(context, "https://www.google.com/search?q=${Uri.encode(q)}")
                return actionTurn("Pesquisando $q.", "🌐 Busca: $q")
            }
        }

        // 10. Abrir aplicativos e configurações (se não achar app literal, deixa a IA entender o contexto)
        Regex("""^(?:(?:ei|ok|oi)\s+)?(?:(?:ultron|jarvis|vis[aã]o|viz[aã]o|vision)\s*[,\s]+)?(?:(?:aqui\s+)?no\s+(?:meu\s+)?celular\s*[,\s]+)?(?:(?:por\s+favor|pfv|pode|poderia|quero)\s+)*(?:abrir|iniciar|abre|abra|executar)\s+(.+)$""").find(lower)?.let { m ->
            val target = DeviceHardwareHelper.sanitizeAppQuery(m.groupValues[1])
            val wordCount = target.split(Regex("""\s+""")).count { it.isNotBlank() }
            if (target.isNotEmpty() && wordCount <= 3 && target != "palco" && target != "documento") {
                try {
                    val launch = DeviceHardwareHelper.launchInstalledAppWithStatus(context, target)
                    return if (launch.openedImmediately) {
                        actionTurn("Abrindo ${launch.label}.", "📱 App aberto: ${launch.label}")
                    } else {
                        actionTurn(
                            "Permissão Aparecer sobre outros apps necessária para abrir ${launch.label} em segundo plano. Deixei o atalho na notificação.",
                            "🔒 Permissão 'Aparecer sobre outros apps' pendente para abrir ${launch.label}",
                        )
                    }
                } catch (_: Throwable) {
                    // Cai para a IA responder ou escolher a melhor ação com base no contexto.
                }
            }
        }

        return null
    }

    private fun buildProviderChain(cfg: BackgroundVoiceConfig): List<BackgroundAiProvider> {
        val chain = ArrayList<BackgroundAiProvider>()
        val seen = HashSet<String>()

        fun addIfUsable(name: String, baseUrl: String, apiKey: String, model: String) {
            val cleanBase = baseUrl.trim().trimEnd('/')
            if (!cleanBase.startsWith("https://", ignoreCase = true)) return
            val isKeyless = cleanBase.contains("pollinations.ai", ignoreCase = true) ||
                apiKey.trim().equals("free", ignoreCase = true)
            if (!isKeyless && apiKey.trim().isEmpty()) return
            val sig = "${cleanBase.lowercase(Locale.US)}|${apiKey.trim()}"
            if (seen.add(sig)) {
                chain.add(
                    BackgroundAiProvider(
                        name = name.ifBlank { "IA" },
                        baseUrl = cleanBase,
                        apiKey = apiKey.trim(),
                        model = model.trim(),
                    ),
                )
            }
        }

        for (p in cfg.aiProviders) {
            addIfUsable(p.name, p.baseUrl, p.apiKey, p.model)
        }
        if (cfg.aiBaseUrl.isNotBlank()) {
            addIfUsable("Principal", cfg.aiBaseUrl, cfg.aiKey, cfg.aiModel)
        }
        val sttKey = cfg.sttKey.trim()
        if (sttKey.startsWith("gsk_") || (cfg.sttUrl.contains("groq.com", ignoreCase = true) && sttKey.isNotEmpty())) {
            addIfUsable("Groq Cloud", "https://api.groq.com/openai/v1", sttKey, "llama-3.3-70b-versatile")
        }
        addIfUsable("Pollinations AI", "https://text.pollinations.ai/openai", "", "openai")
        return chain
    }

    private fun fallbackModelsFor(baseUrl: String, primaryModel: String): List<String> {
        val lower = baseUrl.lowercase(Locale.US)
        val out = LinkedHashSet<String>()
        if (primaryModel.isNotBlank()) out.add(primaryModel.trim())
        when {
            lower.contains("groq.com") -> {
                out.add("llama-3.3-70b-versatile")
                out.add("openai/gpt-oss-20b")
                out.add("qwen/qwen3-32b")
                out.add("openai/gpt-oss-120b")
            }
            lower.contains("googleapis.com") -> {
                out.add("gemini-2.5-flash")
                out.add("gemini-2.0-flash")
            }
            lower.contains("pollinations.ai") -> {
                out.add("openai")
                out.add("mistral")
            }
            lower.contains("openrouter.ai") -> {
                out.add("meta-llama/llama-3.3-70b-instruct:free")
                out.add("google/gemini-2.0-flash-exp:free")
            }
        }
        if (out.isEmpty()) out.add("openai")
        return out.toList()
    }

    private fun extractChoiceContent(choiceObj: JSONObject): String {
        val msg = choiceObj.optJSONObject("message") ?: return ""
        val rawField = msg.opt("content")
        val rawText = when (rawField) {
            is String -> rawField
            is JSONArray -> buildString {
                for (i in 0 until rawField.length()) {
                    val part = rawField.optJSONObject(i) ?: continue
                    val t = part.optString("text", "")
                    if (t.isNotBlank()) append(t).append(' ')
                }
            }
            else -> ""
        }
        return rawText
            .replace(Regex("""<think>[\s\S]*?</think>""", RegexOption.IGNORE_CASE), "")
            .trim()
    }

    private fun queryAi(context: Context, cfg: BackgroundVoiceConfig, userPrompt: String): AiQueryResult? {
        val status = DeviceHardwareHelper.readDeviceStatus(context)
        val bat = status["batteryLevel"] as? Int ?: -1
        val charging = if (status["isCharging"] == true) "carregando" else "bateria"
        val torch = if (status["torchOn"] == true) "LIGADA" else "DESLIGADA"
        val vol = status["volumePercent"] as? Int ?: 0
        val locked = isDeviceLocked(context)
        val appsSample = DeviceHardwareHelper.listInstalledAppSample(context, 30)
        val appsHint = if (appsSample.isNotEmpty()) {
            " | Apps instalados: ${appsSample.joinToString(", ")}"
        } else {
            ""
        }

        val nowFmt = SimpleDateFormat("yyyy-MM-dd (EEEE) HH:mm:ss Z", Locale("pt", "BR")).format(Date())
        val activeProfile = UltronAudioService.currentWakeProfile
        val activeName = activeProfile.canonicalDisplayName
        val subservienceRule = if (activeProfile.forbiddenSubservienceWords.isNotEmpty()) {
            val banned = activeProfile.forbiddenSubservienceWords.joinToString(", ") { "'$it'" }
            "NUNCA utilize termos servis como $banned. "
        } else {
            ""
        }
        val systemPrompt = "Você é o $activeName, assistente pessoal tático Android em português do Brasil, respondendo em 2º plano (mãos-livres). " +
            subservienceRule +
            "Entenda linguagem natural, pedidos indiretos, gírias, ordens compostas e o contexto das mensagens anteriores da conversa. " +
            "Responda de forma natural em no máximo 2 ou 3 frases diretas, sem markdown ou emojis. " +
            "DATA/HORA ATUAL DO CELULAR: $nowFmt (use este horário real para calcular alarmes relativos, timers e datas sem perguntar a hora ao operador). " +
            "TELEMETRIA: Bateria $bat% ($charging) | Lanterna $torch | Volume $vol% | Tela ${if (locked) "BLOQUEADA" else "DESBLOQUEADA"}$appsHint. " +
            "Sempre que o operador pedir ou sugerir uma ação (mesmo de forma indireta, ex: 'tá escuro' -> ligar lanterna), inclua as tags exatas no final: " +
            "[ACTION:TORCH_ON], [ACTION:TORCH_OFF], [ACTION:TORCH_TOGGLE], " +
            "[ACTION:BLUETOOTH_ON], [ACTION:BLUETOOTH_OFF], [ACTION:BLUETOOTH_TOGGLE], " +
            "[ACTION:RINGER_SILENT], [ACTION:RINGER_VIBRATE], [ACTION:RINGER_NORMAL], " +
            "[ACTION:VOLUME_SET:N], [ACTION:VOLUME_UP], [ACTION:VOLUME_DOWN], [ACTION:VOLUME_MUTE], " +
            "[ACTION:MEDIA_PLAY], [ACTION:MEDIA_PAUSE], [ACTION:MEDIA_PLAY_PAUSE], [ACTION:MEDIA_NEXT], [ACTION:MEDIA_PREVIOUS], [ACTION:MEDIA_STOP], " +
            "[ACTION:OPEN_CAMERA], [ACTION:OPEN_APP:nome], [ACTION:OPEN_SETTINGS:wifi|bluetooth|display|sound|general], " +
            "[ACTION:ALARM:HH:MM:Motivo], [ACTION:TIMER:SEGUNDOS:Motivo], [ACTION:VIBRATE], [ACTION:SEARCH:termo], " +
            "[ACTION:FLOW_CREATE:nome_curto|[ACTION:BLUETOOTH_OFF]|HH:MM ou diario HH:MM ou daqui 15m] (use para agendar ações do aparelho para um horário futuro), " +
            "[ACTION:NOTE:texto], [ACTION:INBOX:texto], [ACTION:READ_MESSAGES], [ACTION:REPLY_MESSAGE:contato:texto]. " +
            "Ações sensíveis (ler/responder notificações, enviar WhatsApp/SMS, desligar PC) exigem tela desbloqueada."

        val messages = JSONArray().apply {
            put(JSONObject().apply {
                put("role", "system")
                put("content", systemPrompt)
            })
            for ((pastUser, pastAssistant) in BackgroundChatStore.recentHistoryPairs(context)) {
                put(JSONObject().apply {
                    put("role", "user")
                    put("content", pastUser)
                })
                put(JSONObject().apply {
                    put("role", "assistant")
                    put("content", pastAssistant)
                })
            }
            put(JSONObject().apply {
                put("role", "user")
                put("content", userPrompt)
            })
        }

        val providers = buildProviderChain(cfg)
        for (provider in providers) {
            if (cancelRequested.get()) return null
            val base = provider.baseUrl.trim().trimEnd('/')
            val chatUrl = if (base.endsWith("/chat/completions")) base else "$base/chat/completions"
            val effectiveToken = provider.apiKey.ifBlank { "free" }
            val models = fallbackModelsFor(base, provider.model)

            for (candidateModel in models) {
                if (cancelRequested.get()) return null
                var conn: HttpURLConnection? = null
                try {
                    val payload = JSONObject().apply {
                        put("model", candidateModel)
                        put("temperature", 0.4)
                        put("messages", messages)
                    }.toString()

                    conn = (URL(chatUrl).openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        connectTimeout = 12_000
                        readTimeout = 20_000
                        doOutput = true
                        setRequestProperty("Content-Type", "application/json; charset=utf-8")
                        setRequestProperty("Accept", "application/json")
                        setRequestProperty("Authorization", "Bearer $effectiveToken")
                        if (base.contains("openrouter.ai", ignoreCase = true)) {
                            setRequestProperty("HTTP-Referer", "https://ultron.local")
                            setRequestProperty("X-Title", "U.L.T.R.O.N. Mobile")
                        }
                    }
                    conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                    val code = conn.responseCode
                    if (code !in 200..299) {
                        val errSnippet = runCatching {
                            conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                                ?.take(160)
                                .orEmpty()
                        }.getOrDefault("")
                        wakeLogW("BG AI falha: ${provider.name} ($candidateModel) HTTP $code $errSnippet")
                        if (code == 401 || code == 403 || code == 429) {
                            break
                        }
                        continue
                    }
                    val raw = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val choices = JSONObject(raw).optJSONArray("choices")
                    if (choices == null || choices.length() == 0) {
                        wakeLogW("BG AI sem choices: ${provider.name} ($candidateModel)")
                        continue
                    }
                    val content = extractChoiceContent(choices.getJSONObject(0))
                    if (content.isNotEmpty()) {
                        return AiQueryResult(
                            text = content,
                            providerLabel = "${provider.name} ($candidateModel)",
                        )
                    }
                    wakeLogW("BG AI resposta vazia: ${provider.name} ($candidateModel)")
                } catch (e: Throwable) {
                    wakeLogW("BG AI erro ${provider.name} ($candidateModel): ${e.javaClass.simpleName}")
                } finally {
                    conn?.disconnect()
                }
            }
        }
        return null
    }

    private fun executeAiActionTags(
        context: Context,
        rawReply: String,
        aiModel: String,
        onRequireUnlock: (() -> Unit)? = null,
    ): BackgroundTurnResult {
        val activeProfile = UltronAudioService.currentWakeProfile
        val activeName = activeProfile.canonicalDisplayName
        val pattern = Regex("""\[ACTION:([^\]]+)\]""", RegexOption.IGNORE_CASE)
        val matches = pattern.findAll(rawReply).toList()
        val logs = mutableListOf<String>()
        val locked = isDeviceLocked(context) || FloatingOrbService.isSessionLocked
        var requestedUnlock = false

        for (match in matches) {
            val content = match.groupValues[1].trim()
            val parts = content.split(':')
            val cmd = parts.firstOrNull()?.trim()?.uppercase().orEmpty()
            val arg1 = parts.getOrNull(1)?.trim().orEmpty()
            val arg2 = parts.getOrNull(2)?.trim().orEmpty()
            val arg3 = if (parts.size > 3) parts.drop(3).joinToString(":").trim() else ""

            if (FloatingOrbService.requiresUnlockForBackgroundAction(context, cmd)) {
                logs.add("🔒 Desbloqueio AuthGate exigido para $cmd")
                DynamicIslandService.showSecurityBlocked("Bloqueado", "Desbloqueio necessário: $cmd")
                if (!requestedUnlock) {
                    requestedUnlock = true
                    onRequireUnlock?.invoke()
                }
                continue
            }
            val bgToolKind = when {
                cmd.startsWith("PC_") -> "pc"
                cmd.contains("CALL") || cmd == "DIAL" -> "call"
                cmd.contains("NOTE") || cmd.contains("OBSIDIAN") || cmd.contains("INBOX") -> "file"
                cmd.contains("MEDIA") || cmd.contains("VOLUME") -> "media"
                cmd.contains("ALARM") || cmd.contains("TIMER") -> "calendar"
                cmd.contains("SEARCH") -> "search"
                else -> "terminal"
            }
            DynamicIslandService.showToolExecution(bgToolKind, "Executando $cmd", arg1.ifBlank { "2º plano" })

            try {
                when (cmd) {
                    "TORCH_ON" -> {
                        DeviceHardwareHelper.setTorch(context, true)
                        logs.add("🔦 Lanterna ligada")
                    }
                    "TORCH_OFF" -> {
                        DeviceHardwareHelper.setTorch(context, false)
                        logs.add("🔦 Lanterna desligada")
                    }
                    "TORCH_TOGGLE" -> {
                        val on = DeviceHardwareHelper.toggleTorch(context)
                        logs.add("🔦 Lanterna: ${if (on) "ON" else "OFF"}")
                    }
                    "BLUETOOTH_ON", "BLUETOOTH_OFF", "BLUETOOTH_TOGGLE" -> {
                        val res = when (cmd) {
                            "BLUETOOTH_ON" -> DeviceHardwareHelper.setBluetoothState(context, true)
                            "BLUETOOTH_OFF" -> DeviceHardwareHelper.setBluetoothState(context, false)
                            else -> DeviceHardwareHelper.toggleBluetooth(context)
                        }
                        logs.add(
                            if (res.confirmed) {
                                if (res.currentEnabled) "🦷 Bluetooth ligado" else "🦷 Bluetooth desligado"
                            } else {
                                "⚠️ ${res.detail}"
                            },
                        )
                    }
                    "RINGER_SILENT", "RINGER_VIBRATE", "RINGER_NORMAL", "RINGER_MODE" -> {
                        val modeArg = when (cmd) {
                            "RINGER_SILENT" -> "silent"
                            "RINGER_VIBRATE" -> "vibrate"
                            "RINGER_NORMAL" -> "normal"
                            else -> arg1.ifBlank { "silent" }
                        }
                        val res = DeviceHardwareHelper.setRingerMode(context, modeArg)
                        logs.add("🔕 ${res["detail"] ?: "Modo de som ajustado"}")
                    }
                    "FLOW_CREATE" -> {
                        val rawPayload = parts.drop(1).joinToString(":").trim()
                        val segs = rawPayload.split('|')
                        val flowName = segs.getOrNull(0)?.trim().orEmpty()
                        val rawSteps = segs.getOrNull(1)?.trim().orEmpty()
                        val rawSched = segs.drop(2).joinToString("|").trim()
                        val normalizedSteps = normalizeNativeFlowSteps(rawSteps)
                        val parsedSched = parseNativeScheduleSpec(rawSched)
                        if (flowName.isEmpty() || normalizedSteps.isEmpty() || parsedSched == null) {
                            logs.add("⚠️ Agendamento inválido: informe nome, ação e horário.")
                        } else if (!WorkflowNativeExecutor.canExecuteFullyNatively(normalizedSteps)) {
                            logs.add("🔒 Agendamento sensível exige criação pelo aplicativo (AuthGate).")
                        } else {
                            val id = WorkflowAlarmReceiver.createNativeWorkflowFromBackground(
                                context = context,
                                name = flowName,
                                stepsPayload = normalizedSteps,
                                triggerAtMs = parsedSched.first,
                                scheduleLabel = parsedSched.second,
                                intervalMinutes = parsedSched.third,
                            )
                            if (id != null) {
                                logs.add("⏰ Agendado #$id ($flowName -> ${parsedSched.second})")
                            } else {
                                logs.add("❌ Não foi possível salvar o agendamento no banco.")
                            }
                        }
                    }
                    "VOLUME_SET" -> {
                        val updated = DeviceHardwareHelper.setMediaVolumePercent(context, arg1.toIntOrNull() ?: 50)
                        logs.add("🔊 Volume: $updated%")
                    }
                    "VOLUME_UP" -> {
                        val updated = DeviceHardwareHelper.adjustMediaVolume(context, "up")
                        logs.add("🔊 Volume: $updated%")
                    }
                    "VOLUME_DOWN" -> {
                        val updated = DeviceHardwareHelper.adjustMediaVolume(context, "down")
                        logs.add("🔉 Volume: $updated%")
                    }
                    "VOLUME_MUTE" -> {
                        DeviceHardwareHelper.adjustMediaVolume(context, "mute")
                        logs.add("🔇 Áudio silenciado")
                    }
                    "MEDIA_PLAY", "MEDIA_PAUSE", "MEDIA_PLAY_PAUSE", "MEDIA_NEXT", "MEDIA_PREVIOUS", "MEDIA_STOP" -> {
                        val actionName = when (cmd) {
                            "MEDIA_PLAY" -> "play"
                            "MEDIA_PAUSE" -> "pause"
                            "MEDIA_PLAY_PAUSE" -> "play_pause"
                            "MEDIA_NEXT" -> "next"
                            "MEDIA_PREVIOUS" -> "previous"
                            else -> "stop"
                        }
                        val okLabel = when (cmd) {
                            "MEDIA_PLAY" -> "▶️ Reprodução retomada"
                            "MEDIA_PAUSE" -> "⏸️ Mídia pausada"
                            "MEDIA_PLAY_PAUSE" -> "⏯️ Play/Pause confirmado"
                            "MEDIA_NEXT" -> "⏭️ Próxima faixa"
                            "MEDIA_PREVIOUS" -> "⏮️ Faixa anterior"
                            else -> "⏹️ Mídia parada"
                        }
                        val mRes = DeviceHardwareHelper.dispatchMediaControlVerified(context, actionName)
                        logs.add(
                            when (mRes.status) {
                                "confirmed" -> if (mRes.launchedApp.isNotEmpty()) {
                                    "▶️ ${mRes.launchedApp} aberto e reprodução retomada"
                                } else {
                                    okLabel
                                }
                                "opened_needs_play" -> "📱 ${mRes.launchedApp.ifEmpty { "Player" }} estava fechado e foi aberto (aguardando play)"
                                "no_active_session" -> "⚠️ Sem player/sessão de mídia ativa (ação não concluída)"
                                else -> "❔ Comando de mídia enviado (não confirmado)"
                            }
                        )
                    }
                    "OPEN_CAMERA" -> {
                        val res = DeviceHardwareHelper.launchInstalledAppWithStatus(context, "camera")
                        logs.add(if (res.openedImmediately) "📷 Câmera aberta" else "🔒 Atalho Câmera na notificação (sem permissão sobrepor apps)")
                    }
                    "OPEN_APP" -> if (arg1.isNotEmpty()) {
                        val res = DeviceHardwareHelper.launchInstalledAppWithStatus(context, arg1)
                        logs.add(
                            if (res.openedImmediately) "📱 App aberto: ${res.label}"
                            else "🔒 Atalho ${res.label} na notificação (ative Aparecer sobre outros apps)"
                        )
                    }
                    "OPEN_SETTINGS" -> {
                        val target = arg1.ifEmpty { "general" }
                        val ok = DeviceHardwareHelper.openSettingsPanel(context, target)
                        logs.add(if (ok) "⚙️ Configurações abertas ($target)" else "🔒 Atalho Configurações na notificação")
                    }
                    "ALARM" -> {
                        val h = (arg1.toIntOrNull() ?: 7).coerceIn(0, 23)
                        val m = (arg2.toIntOrNull() ?: 0).coerceIn(0, 59)
                        DeviceHardwareHelper.setAlarm(context, h, m, arg3.ifEmpty { activeName }, skipUi = true)
                        logs.add("⏰ Alarme ${h.toString().padStart(2, '0')}:${m.toString().padStart(2, '0')}")
                    }
                    "TIMER" -> {
                        val secs = (arg1.toIntOrNull() ?: 60).coerceAtLeast(1)
                        DeviceHardwareHelper.setTimer(context, secs, arg2.ifEmpty { "$activeName Timer" }, skipUi = true)
                        logs.add("⏱️ Timer (${secs}s)")
                    }
                    "VIBRATE" -> {
                        DeviceHardwareHelper.triggerVibration(context, 280L)
                        logs.add("📳 Vibração")
                    }
                    "SEARCH" -> {
                        val q = parts.drop(1).joinToString(":").trim()
                        if (q.isNotEmpty()) {
                            DeviceHardwareHelper.openUrl(context, "https://www.google.com/search?q=${Uri.encode(q)}")
                            logs.add("🌐 Busca: $q")
                        }
                    }
                    "NOTE" -> {
                        val body = parts.drop(1).joinToString(":").trim()
                        if (body.isNotEmpty()) {
                            DeviceHardwareHelper.appendObsidianEntry(context, "Diario", "", body)
                            logs.add("📝 Nota salva no Obsidian")
                        }
                    }
                    "INBOX" -> {
                        val body = parts.drop(1).joinToString(":").trim()
                        if (body.isNotEmpty()) {
                            DeviceHardwareHelper.appendObsidianEntry(context, "Inbox", "", body)
                            logs.add("💡 Ideia salva no Inbox")
                        }
                    }
                    "READ_MESSAGES" -> {
                        if (locked) {
                            logs.add("🔒 Desbloqueie para ler notificações")
                        } else {
                            val msgs = UltronNotificationService.getRecentMessages(3)
                            logs.add(
                                if (msgs.isEmpty()) "📭 Sem novas mensagens"
                                else "📨 ${msgs.size} mensagens recentes"
                            )
                        }
                    }
                    "REPLY_MESSAGE" -> {
                        if (locked) {
                            logs.add("🔒 Desbloqueie para responder mensagens")
                        } else {
                            val target = if (arg1.equals("ultimo", true) || arg1.equals("último", true)) "" else arg1
                            val body = parts.drop(2).joinToString(":").trim()
                            if (body.isNotEmpty()) {
                                val res = UltronNotificationService.replyToMessage(context, target, body)
                                logs.add("↩️ $res")
                            }
                        }
                    }
                }
            } catch (e: Throwable) {
                logs.add("⚠️ Falha em $cmd: ${e.message}")
            }
        }

        val clean = pattern.replace(rawReply, "").trim().ifEmpty {
            if (logs.isNotEmpty()) "Comando executado no dispositivo." else rawReply.trim()
        }
        val display = if (logs.isEmpty()) {
            clean
        } else {
            "$clean\n\n[Hardware: ${logs.joinToString(" • ")}]"
        }
        val outcome = when {
            requestedUnlock || logs.any { it.startsWith("⚠️") || it.startsWith("❌") } ->
                DeviceHardwareHelper.HapticOutcome.FAILED
            logs.any { it.startsWith("❔") || it.startsWith("🔒") } ->
                DeviceHardwareHelper.HapticOutcome.UNCERTAIN
            else -> DeviceHardwareHelper.HapticOutcome.CONFIRMED
        }
        val sanitizedClean = WakeWordMatcher.sanitizeSubservience(clean, activeProfile)
        return BackgroundTurnResult(
            speakText = sanitizedClean,
            displayText = if (logs.isEmpty()) sanitizedClean else "$sanitizedClean\n\n[Hardware: ${logs.joinToString(" • ")}]",
            senderLabel = if (aiModel.isNotBlank()) "$activeName ($aiModel)" else "$activeName (2º plano)",
            outcome = outcome,
            hasExecutedAction = matches.isNotEmpty() && outcome == DeviceHardwareHelper.HapticOutcome.CONFIRMED,
        )
    }

    private fun tryShizukuLocalAction(
        context: Context,
        lower: String,
    ): BackgroundTurnResult? {
        val knownPackages = mapOf(
            "whatsapp" to "com.whatsapp",
            "instagram" to "com.instagram.android",
            "telegram" to "org.telegram.messenger",
            "chrome" to "com.android.chrome",
            "youtube" to "com.google.android.youtube",
            "spotify" to "com.spotify.music",
            "discord" to "com.discord",
        )
        fun resolvePkg(raw: String): String? {
            val clean = raw.trim().lowercase(Locale.US)
            knownPackages[clean]?.let { return it }
            if (Regex("""^[a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z0-9_]+)+$""").matches(clean)) {
                return clean
            }
            return knownPackages.entries.firstOrNull { clean.contains(it.key) }?.value
        }

        fun wrapShizukuResult(res: Map<String, Any>): BackgroundTurnResult {
            val ok = res["success"] == true
            val msg = res["message"]?.toString() ?: "Ação Shizuku executada."
            return BackgroundTurnResult(
                speakText = msg,
                displayText = "$msg\n\n[Hardware: ${if (ok) "⚡ $msg" else "⚠️ $msg"}]",
                senderLabel = "Via Expressa Shizuku (2º plano)",
                outcome = if (ok) DeviceHardwareHelper.HapticOutcome.CONFIRMED else DeviceHardwareHelper.HapticOutcome.FAILED,
                fastLaneReceipt = if (ok) "SHIZUKU_OK" else "SHIZUKU_ERR",
                hasExecutedAction = ok,
            )
        }

        if (Regex("""\b(travar|bloquear)\s+(a\s+)?rota[cç][aã]o\b""").containsMatchIn(lower)) {
            return wrapShizukuResult(ShizukuCoreBridge.setRotationLocked(context, true))
        }
        if (Regex("""\b(destravar|liberar|desbloquear)\s+(a\s+)?rota[cç][aã]o\b""").containsMatchIn(lower)) {
            return wrapShizukuResult(ShizukuCoreBridge.setRotationLocked(context, false))
        }
        Regex("""\b(silenciar|mutar|reativar|desmutar)\s+notifica[cç][oõ]es\s+(?:do|da|de)\s+([a-z0-9._-]+)""").find(lower)?.let { m ->
            val verb = m.groupValues[1]
            val target = m.groupValues[2]
            val pkg = resolvePkg(target) ?: return null
            val muted = verb == "silenciar" || verb == "mutar"
            return wrapShizukuResult(ShizukuCoreBridge.setAppNotificationsMuted(context, pkg, muted))
        }
        Regex("""\b(?:encerrar|matar|fechar)\s+(?:processo\s+(?:do|da)\s+)?([a-z0-9._-]+)(?:\s+em\s+segundo\s+plano)?\b""").find(lower)?.let { m ->
            if (lower.contains("segundo plano") || lower.contains("processo") || lower.contains("shizuku")) {
                val pkg = resolvePkg(m.groupValues[1]) ?: return null
                return wrapShizukuResult(ShizukuCoreBridge.forceStopPackage(context, pkg))
            }
        }
        if (lower.contains("shizuku") && lower.contains("wi-fi")) {
            val enable = lower.contains("ligar") || lower.contains("ativar")
            return wrapShizukuResult(ShizukuCoreBridge.setWifiEnabled(context, enable))
        }
        if (lower.contains("shizuku") && lower.contains("bluetooth")) {
            val enable = lower.contains("ligar") || lower.contains("ativar")
            return wrapShizukuResult(ShizukuCoreBridge.setBluetoothEnabled(context, enable))
        }
        return null
    }

    private fun normalizeNativeFlowSteps(rawSteps: String): String {
        val trimmed = rawSteps.trim()
        if (trimmed.isEmpty()) return ""
        if (Regex("""\[ACTION:""", RegexOption.IGNORE_CASE).containsMatchIn(trimmed)) {
            return trimmed
        }
        return trimmed.split(Regex("""\s*(?:->|;|,|\+)\s*"""))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" ") { tok ->
                if (tok.startsWith("[") && tok.endsWith("]")) tok else "[ACTION:$tok]"
            }
    }

    /**
     * Faz parse de horários simples para agendamento em 2º plano:
     * retorna Triple(triggerAtMs, label, intervalMinutes).
     */
    private fun parseNativeScheduleSpec(rawSpec: String): Triple<Long, String, Int>? {
        val clean = rawSpec.trim()
        if (clean.isEmpty()) return null
        val cal = java.util.Calendar.getInstance()
        val nowMs = cal.timeInMillis

        // "daqui 15m" / "em 2 horas"
        Regex("""^(?:(?:daqui(?:\s+a)?|em|in)\s+)?(\d+)\s*(m|min|minutos?|h|horas?)$""", RegexOption.IGNORE_CASE)
            .find(clean)?.let { m ->
                val amount = m.groupValues[1].toIntOrNull() ?: return null
                val mins = if (m.groupValues[2].lowercase().startsWith("h")) amount * 60 else amount
                if (mins > 0) {
                    return Triple(nowMs + mins * 60_000L, "daqui ${mins}m", 0)
                }
            }

        // "diario 14:00" / "todo dia 14h" / "14:00" / "14h" / "14 horas"
        Regex("""^(?:(di[aá]rio|daily|todo\s+dia|todos\s+os\s+dias|diariamente)\s+)?(?:(?:[aà]s|as)\s+)?(\d{1,2})(?:[:h](\d{2})|\s*h(?:oras?)?)?$""", RegexOption.IGNORE_CASE)
            .find(clean)?.let { m ->
                val isDaily = m.groupValues[1].isNotBlank()
                val hh = (m.groupValues[2].toIntOrNull() ?: return null).coerceIn(0, 23)
                val mm = (m.groupValues[3].toIntOrNull() ?: 0).coerceIn(0, 59)
                val target = java.util.Calendar.getInstance().apply {
                    set(java.util.Calendar.HOUR_OF_DAY, hh)
                    set(java.util.Calendar.MINUTE, mm)
                    set(java.util.Calendar.SECOND, 0)
                    set(java.util.Calendar.MILLISECOND, 0)
                    if (timeInMillis <= nowMs) {
                        add(java.util.Calendar.DAY_OF_MONTH, 1)
                    }
                }
                val labelTime = "${hh.toString().padStart(2, '0')}:${mm.toString().padStart(2, '0')}"
                val label = if (isDaily) "diário $labelTime" else labelTime
                return Triple(target.timeInMillis, label, if (isDaily) 1440 else 0)
            }

        // "YYYY-MM-DD HH:MM"
        Regex("""^(\d{4})-(\d{1,2})-(\d{1,2})\s+(\d{1,2}):(\d{2})$""").find(clean)?.let { m ->
            val y = m.groupValues[1].toInt()
            val mon = m.groupValues[2].toInt() - 1
            val d = m.groupValues[3].toInt()
            val hh = m.groupValues[4].toInt().coerceIn(0, 23)
            val mm = m.groupValues[5].toInt().coerceIn(0, 59)
            val target = java.util.Calendar.getInstance().apply {
                set(y, mon, d, hh, mm, 0)
                set(java.util.Calendar.MILLISECOND, 0)
            }
            return Triple(target.timeInMillis, clean, 0)
        }

        return null
    }

    private fun sanitizeForSpeech(text: String): String {
        return text
            .replace(Regex("\\[(?:ACTION|Hardware)[^\\]]*\\]", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("[*_`#>]"), " ")
            .replace(Regex("\\s{2,}"), " ")
            .trim()
    }

    private fun speakReply(context: Context, cfg: BackgroundVoiceConfig, reply: String) {
        if (cfg.hasFish) {
            val mp3 = synthesizeFishAudio(cfg, reply)
            if (mp3 != null && mp3.isNotEmpty()) {
                val vol = if (cfg.whisperMode) 0.28f else 1.0f
                val played = UltronTtsHelper.playAudioBytesBlocking(context, mp3, vol)
                if (played) return
            }
        }
        UltronTtsHelper.speakBlocking(context, reply)
    }

    private fun synthesizeFishAudio(cfg: BackgroundVoiceConfig, text: String): ByteArray? {
        var conn: HttpURLConnection? = null
        return try {
            val body = JSONObject().apply {
                put("text", text)
                put("reference_id", cfg.fishRefId)
                put("format", "mp3")
                if (cfg.fishLanguage.isNotBlank() && !cfg.fishLanguage.equals("auto", ignoreCase = true)) {
                    put("language", cfg.fishLanguage)
                }
            }.toString()
            conn = (URL("https://api.fish.audio/v1/tts").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 20_000
                doOutput = true
                setRequestProperty("Authorization", "Bearer ${cfg.fishKey}")
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("model", cfg.fishModel.ifBlank { "s2.1-pro" })
            }
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.use { it.readBytes() }
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}
