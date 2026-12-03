package com.viniciusnpaula.ultron_mobile

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.ExifInterface
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.util.Base64
import android.view.KeyEvent
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.google.zxing.integration.android.IntentIntegrator
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import io.flutter.embedding.android.FlutterFragmentActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

class MainActivity : FlutterFragmentActivity(), SensorEventListener {
    companion object {
        private const val CHANNEL = "com.viniciusnpaula.ultron_mobile/device"
        private const val ACTIONS_CHANNEL = "com.viniciusnpaula.ultron_mobile/android_actions"
        private const val NFC_CHANNEL = "com.viniciusnpaula.ultron_mobile/nfc"

        @Volatile
        var isFaceDownGlobal: Boolean = false

        @Volatile
        var isUltronSpeakingGlobal: Boolean = false

        @Volatile
        var lastSpeechEndTimestampMs: Long = 0L

        @Volatile
        var isForegroundRecognizerActive: Boolean = false

        @Volatile
        var isForegroundCaptureActive: Boolean = false

        @Volatile
        var isActivityResumed: Boolean = false

        private const val PENDING_WAKE_TTL_MS = 90_000L
        private const val VISION_CAMERA_REQUEST_CODE = 9101
        private const val VISION_GALLERY_REQUEST_CODE = 9102
        private const val VISION_CAMERA_PERM_REQUEST_CODE = 9103
        private const val CALENDAR_PERM_REQUEST_CODE = 9104
        private const val PAIRING_QR_REQUEST_CODE = 9105
        private const val PAIRING_QR_CAMERA_PERM_REQUEST_CODE = 9106
        private const val SAF_PICK_DIR_REQUEST_CODE = 9107
        private const val SAF_PICK_FILES_REQUEST_CODE = 9108
        private const val VISION_FUSION_REQUEST_CODE = 9415
        private const val VISION_MAX_DIM_PX = 1024
        private const val VISION_JPEG_QUALITY = 82

        private var instance: MainActivity? = null

        @Volatile
        private var pendingWakeWord: String? = null

        @Volatile
        private var pendingWakeTimestampMs: Long = 0L

        /**
         * Registra a wake word como PENDENTE (nunca é descartada por Activity ausente) e tenta
         * entregá-la ao Flutter. Só é removida quando o Flutter a consome com sucesso.
         */
        fun notifyWakeWord(phrase: String) {
            pendingWakeWord = phrase
            pendingWakeTimestampMs = System.currentTimeMillis()
            instance?.runOnUiThread { instance?.deliverPendingWakeWord() }
        }

        /** Retorna e limpa a wake word pendente se ainda estiver fresca (30 s). */
        fun consumePendingWakeWord(): String? {
            val phrase = pendingWakeWord ?: return null
            val fresh = System.currentTimeMillis() - pendingWakeTimestampMs <= PENDING_WAKE_TTL_MS
            pendingWakeWord = null
            return if (fresh) phrase else null
        }

        /** Notifica o Flutter (se vivo em memória) que há novos turnos gravados em 2º plano. */
        fun notifyBackgroundTurn() {
            instance?.runOnUiThread {
                instance?.deviceChannel?.invokeMethod("onBackgroundTurnAvailable", null)
            }
        }

        /** Solicita ao Flutter que silencie a fala ativa (botão "Parar fala" na notificação). */
        fun notifyStopSpeakingRequested() {
            instance?.runOnUiThread {
                instance?.deviceChannel?.invokeMethod("onStopSpeakingRequested", null)
            }
        }

        fun notifyIslandQuickAction(action: String) {
            instance?.runOnUiThread {
                instance?.deviceChannel?.invokeMethod("onIslandQuickAction", action)
            }
        }

        fun notifyIslandConfirmationResult(confirmId: String, approved: Boolean) {
            instance?.runOnUiThread {
                instance?.deviceChannel?.invokeMethod(
                    "onIslandConfirmationResult",
                    mapOf("confirmId" to confirmId, "approved" to approved),
                )
            }
        }

        /** Notifica o Flutter que uma notificação urgente foi triada em tempo real. */
        fun notifyUrgentNotificationDetected() {
            instance?.runOnUiThread {
                instance?.deviceChannel?.invokeMethod("onUrgentNotificationDetected", null)
            }
        }

        /** Notifica o Flutter que a configuração de triagem mudou via ação de notificação. */
        fun notifyTriageConfigChanged() {
            instance?.runOnUiThread {
                instance?.deviceChannel?.invokeMethod("onTriageConfigChanged", null)
            }
        }

        private val pendingWorkflowIds = mutableListOf<Int>()

        fun notifyWorkflowTriggered(flowId: Int) {
            synchronized(pendingWorkflowIds) {
                if (!pendingWorkflowIds.contains(flowId)) {
                    pendingWorkflowIds.add(flowId)
                }
            }
            instance?.runOnUiThread {
                instance?.deviceChannel?.invokeMethod("onWorkflowTriggered", flowId)
            }
        }

        fun notifyWorkflowExecutedNatively(flowId: Int, summary: String) {
            instance?.runOnUiThread {
                instance?.deviceChannel?.invokeMethod(
                    "onWorkflowExecutedNatively",
                    mapOf(
                        "flowId" to flowId,
                        "summary" to summary,
                    ),
                )
            }
        }

        fun consumePendingWorkflowIds(): List<Int> {
            synchronized(pendingWorkflowIds) {
                val copy = pendingWorkflowIds.toList()
                pendingWorkflowIds.clear()
                return copy
            }
        }

        @Volatile
        private var pendingOrbTap: Boolean = false

        @Volatile
        private var pendingOrbRequireUnlock: Boolean = false

        @Volatile
        private var pendingIslandQuickAction: String? = null

        fun notifyFloatingOrbTap(requiresUnlock: Boolean) {
            pendingOrbTap = true
            pendingOrbRequireUnlock = requiresUnlock
            instance?.runOnUiThread {
                instance?.deliverPendingFloatingOrbTap()
            }
        }

        fun consumePendingOrbTap(): Map<String, Any>? {
            if (!pendingOrbTap) return null
            val req = pendingOrbRequireUnlock
            pendingOrbTap = false
            pendingOrbRequireUnlock = false
            return mapOf(
                "triggered" to true,
                "requiresUnlock" to req,
            )
        }
    }

    private fun deliverPendingFloatingOrbTap() {
        if (!isActivityResumed) return
        val channel = deviceChannel ?: return
        val payload = consumePendingOrbTap() ?: return
        channel.invokeMethod("onFloatingOrbTapped", payload)
    }

    private fun deliverPendingIslandQuickAction() {
        if (!isActivityResumed) return
        val channel = deviceChannel ?: return
        val action = pendingIslandQuickAction ?: return
        pendingIslandQuickAction = null
        channel.invokeMethod("onIslandQuickAction", action)
    }

    /** Entrega a wake word pendente ao Flutter; só consome quando a Activity está em 1º plano. */
    private fun deliverPendingWakeWord() {
        if (!isActivityResumed || isUltronSpeakingGlobal || isForegroundRecognizerActive) return
        val channel = deviceChannel ?: return
        val phrase = consumePendingWakeWord() ?: return
        channel.invokeMethod("onWakeWordDetected", phrase, object : MethodChannel.Result {
            override fun success(result: Any?) {}
            override fun error(code: String, message: String?, details: Any?) {
                restorePendingWakeWord(phrase)
            }
            override fun notImplemented() {
                // Dart ainda sem handler (engine subindo): mantém pendente para o consumo no init.
                restorePendingWakeWord(phrase)
            }
        })
    }

    private fun restorePendingWakeWord(phrase: String) {
        if (pendingWakeWord == null) {
            pendingWakeWord = phrase
            pendingWakeTimestampMs = System.currentTimeMillis()
        }
    }

    private fun startSentinelService() {
        try {
            ContextCompat.startForegroundService(this, Intent(this, UltronAudioService::class.java))
        } catch (e: Exception) {
            wakeLogW("não foi possível iniciar o sentinela: ${e.javaClass.simpleName}")
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        if (audioCaptureHandler?.onRequestPermissionsResult(requestCode, permissions, grantResults) == true) {
            return
        }
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 9044) {
            val micGranted = ContextCompat.checkSelfPermission(
                this, Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (micGranted && !UltronAudioService.isRunning) startSentinelService()
        } else if (requestCode == VISION_CAMERA_PERM_REQUEST_CODE) {
            val camGranted = ContextCompat.checkSelfPermission(
                this, Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED
            val pending = pendingVisionResult
            if (camGranted && pending != null) {
                startVisionCapture("camera", pending)
            } else {
                pendingVisionResult = null
                pending?.error("PERMISSION_DENIED", "Permissão de câmera negada para Visão Multimodal.", null)
            }
        } else if (requestCode == CALENDAR_PERM_REQUEST_CODE) {
            val readGranted = ContextCompat.checkSelfPermission(
                this, Manifest.permission.READ_CALENDAR
            ) == PackageManager.PERMISSION_GRANTED
            val op = pendingCalendarOperation
            val pending = pendingCalendarResult
            pendingCalendarOperation = null
            pendingCalendarResult = null
            if (readGranted && op != null) {
                op.invoke()
            } else {
                pending?.error("CALENDAR_PERMISSION_DENIED", "Permissão de Agenda (Calendário) negada.", null)
            }
        } else if (requestCode == 9045) {
            val pending = pendingCallResult
            val label = pendingCallLabel
            val dialTarget = pendingCallDial
            pendingCallResult = null
            pendingCallLabel = null
            pendingCallDial = null
            if (pending != null && !dialTarget.isNullOrEmpty()) {
                val callGranted = ContextCompat.checkSelfPermission(
                    this, Manifest.permission.CALL_PHONE
                ) == PackageManager.PERMISSION_GRANTED
                try {
                    if (callGranted) {
                        val callIntent = Intent(Intent.ACTION_CALL, Uri.parse("tel:$dialTarget")).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        startActivity(callIntent)
                        pending.success("Ligação telefônica iniciada para ${label ?: dialTarget} ($dialTarget).")
                    } else {
                        DeviceHardwareHelper.dialNumber(this, dialTarget)
                        pending.success(
                            "Permissão de ligação direta negada; discador aberto para ${label ?: dialTarget} ($dialTarget)."
                        )
                    }
                } catch (e: Exception) {
                    pending.error("CALL_ERROR", e.message ?: "Falha ao iniciar ligação.", null)
                }
            }
        } else if (requestCode == PAIRING_QR_CAMERA_PERM_REQUEST_CODE) {
            val camGranted = ContextCompat.checkSelfPermission(
                this, Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED
            val pending = pendingQrResult
            if (camGranted && pending != null) {
                launchPairingQrScanner(pending)
            } else {
                pendingQrResult = null
                pending?.error("PERMISSION_DENIED", "Permissão de câmera negada para ler QR Code.", null)
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == VISION_FUSION_REQUEST_CODE) {
            val pending = pendingVisionFusionResult ?: return
            pendingVisionFusionResult = null
            pending.success(resultCode == Activity.RESULT_OK)
            return
        }
        if (requestCode == SAF_PICK_DIR_REQUEST_CODE) {
            val pending = pendingSafDirResult ?: return
            pendingSafDirResult = null
            if (resultCode != Activity.RESULT_OK) {
                pending.success(null)
                return
            }
            val treeUri = data?.data
            val resolvedPath = resolveSafTreeUriToPath(treeUri)
            pending.success(resolvedPath)
            return
        }
        if (requestCode == SAF_PICK_FILES_REQUEST_CODE) {
            val pending = pendingSafFilesResult ?: return
            pendingSafFilesResult = null
            if (resultCode != Activity.RESULT_OK || data == null) {
                pending.success(emptyList<String>())
                return
            }
            val uris = mutableListOf<Uri>()
            val clip = data.clipData
            if (clip != null && clip.itemCount > 0) {
                for (i in 0 until clip.itemCount) {
                    clip.getItemAt(i)?.uri?.let { uris.add(it) }
                }
            } else {
                data.data?.let { uris.add(it) }
            }
            val copiedPaths = copySafUrisToBatchCache(uris)
            pending.success(copiedPaths)
            return
        }
        if (requestCode == PAIRING_QR_REQUEST_CODE) {
            val pending = pendingQrResult ?: return
            pendingQrResult = null
            if (resultCode != Activity.RESULT_OK) {
                pending.success(null)
                return
            }
            val direct = data?.getStringExtra(PairingQrScannerActivity.EXTRA_SCAN_RESULT)
            val contents = if (!direct.isNullOrBlank()) {
                direct
            } else {
                val parsed = IntentIntegrator.parseActivityResult(IntentIntegrator.REQUEST_CODE, resultCode, data)
                parsed?.contents ?: data?.getStringExtra("SCAN_RESULT")
            }
            pending.success(contents)
            return
        }
        if (requestCode != VISION_CAMERA_REQUEST_CODE && requestCode != VISION_GALLERY_REQUEST_CODE) {
            return
        }
        val pending = pendingVisionResult ?: return
        pendingVisionResult = null
        val source = if (requestCode == VISION_CAMERA_REQUEST_CODE) "camera" else "gallery"
        if (resultCode != Activity.RESULT_OK) {
            pendingVisionCameraUri = null
            pending.success(null)
            return
        }
        val uri = if (requestCode == VISION_CAMERA_REQUEST_CODE) {
            pendingVisionCameraUri
        } else {
            data?.data ?: data?.clipData?.let { clip ->
                if (clip.itemCount > 0) clip.getItemAt(0).uri else null
            }
        }
        pendingVisionCameraUri = null
        if (uri == null) {
            pending.success(null)
            return
        }
        Thread {
            try {
                val payload = decodeAndCompressVisionImage(uri, source)
                runOnUiThread {
                    if (payload == null) {
                        pending.error("VISION_DECODE_FAILED", "Não foi possível decodificar a imagem.", null)
                    } else {
                        pending.success(payload)
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    pending.error("VISION_ERROR", e.message ?: "Falha ao processar imagem.", null)
                }
            } finally {
                if (requestCode == VISION_CAMERA_REQUEST_CODE) {
                    safely("cleanupVisionTemp") {
                        File(cacheDir, "vision").listFiles()?.forEach { it.delete() }
                    }
                }
            }
        }.start()
    }

    /** Permite abrir sobre a tela de bloqueio quando a ativação por voz acorda o app. */
    private fun applyLockScreenMode(enable: Boolean) {
        safely("applyLockScreenMode") {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                setShowWhenLocked(enable)
                setTurnScreenOn(enable)
            }
        }
    }

    private fun handleWakeIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(UltronAudioService.EXTRA_WAKE_WORD, false) == true) {
            applyLockScreenMode(true)
            intent.removeExtra(UltronAudioService.EXTRA_WAKE_WORD)
        }
        if (intent?.getBooleanExtra(FloatingOrbService.EXTRA_ORB_VOICE_TRIGGER, false) == true) {
            val requireUnlock = intent.getBooleanExtra(FloatingOrbService.EXTRA_ORB_REQUIRE_UNLOCK, false)
            applyLockScreenMode(true)
            intent.removeExtra(FloatingOrbService.EXTRA_ORB_VOICE_TRIGGER)
            intent.removeExtra(FloatingOrbService.EXTRA_ORB_REQUIRE_UNLOCK)
            notifyFloatingOrbTap(requireUnlock)
        }
        if (intent?.getBooleanExtra(BootReceiver.EXTRA_REARM_SENTINEL, false) == true) {
            intent.removeExtra(BootReceiver.EXTRA_REARM_SENTINEL)
            val hasMic = ContextCompat.checkSelfPermission(
                this, Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (hasMic) {
                startSentinelService()
            }
        }
        val islandAction = intent?.getStringExtra(SmartIslandCoreBridge.EXTRA_ISLAND_QUICK_ACTION)
        if (!islandAction.isNullOrBlank()) {
            intent.removeExtra(SmartIslandCoreBridge.EXTRA_ISLAND_QUICK_ACTION)
            pendingIslandQuickAction = islandAction
            if (isActivityResumed) {
                deliverPendingIslandQuickAction()
            }
        }
    }

    private fun captureTileIntent(intent: Intent?) {
        if (intent?.action != UltronTileService.ACTION_TILE_LAUNCH) {
            pendingTileAction = null
            return
        }
        val action = intent.getStringExtra(UltronTileService.EXTRA_TILE_ACTION)
        if (!action.isNullOrBlank()) {
            pendingTileAction = action
        }
    }

    private fun capturePairingIntent(intent: Intent?, notifyChannel: Boolean = false) {
        val data = intent?.data ?: return
        if (!data.scheme.equals("ultron", ignoreCase = true)) {
            return
        }
        if (data.host.equals("pair", ignoreCase = true)) {
            val uriString = data.toString()
            pendingPairingUri = uriString
            if (notifyChannel) {
                deviceChannel?.invokeMethod("onPairingUriReceived", uriString)
            }
        } else if (data.host.equals("spotify-callback", ignoreCase = true)) {
            val uriString = data.toString()
            pendingSpotifyCallbackUri = uriString
            if (notifyChannel) {
                deviceChannel?.invokeMethod("onSpotifyCallbackUriReceived", uriString)
            }
        }
    }

    private fun captureNfcIntent(intent: Intent?, notifyChannel: Boolean = false) {
        val action = intent?.action ?: return
        if (action != NfcAdapter.ACTION_NDEF_DISCOVERED &&
            action != NfcAdapter.ACTION_TECH_DISCOVERED &&
            action != NfcAdapter.ACTION_TAG_DISCOVERED
        ) {
            return
        }
        val tag: Tag? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(NfcAdapter.EXTRA_TAG, Tag::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(NfcAdapter.EXTRA_TAG)
        }
        val rawId = tag?.id ?: return
        if (rawId.isEmpty()) return
        val uidHex = rawId.joinToString("") { b -> "%02X".format(b) }
        pendingNfcUnlockUid = uidHex
        if (notifyChannel) {
            nfcChannel?.invokeMethod("onNfcTagDetected", uidHex)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        SmartIslandCoreBridge.init(applicationContext)
        captureTileIntent(intent)
        capturePairingIntent(intent, notifyChannel = false)
        captureNfcIntent(intent, notifyChannel = false)
        handleWakeIntent(intent)
        super.onCreate(savedInstanceState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureTileIntent(intent)
        capturePairingIntent(intent, notifyChannel = true)
        captureNfcIntent(intent, notifyChannel = true)
        handleWakeIntent(intent)
    }

    private var audioCaptureHandler: AudioCaptureHandler? = null
    private var pcmStreamPlayerHandler: PcmStreamPlayerHandler? = null
    private var actionsChannel: MethodChannel? = null
    private var pendingTileAction: String? = null
    private var pendingPairingUri: String? = null
    private var pendingSpotifyCallbackUri: String? = null
    private var deviceChannel: MethodChannel? = null
    private var nfcChannel: MethodChannel? = null
    private var sensorManager: SensorManager? = null
    private var accelerometer: Sensor? = null
    private var isFaceDown: Boolean = false
    private var pendingVisionResult: MethodChannel.Result? = null
    private var pendingVisionCameraUri: Uri? = null
    private var pendingQrResult: MethodChannel.Result? = null
    private var pendingCallResult: MethodChannel.Result? = null
    private var pendingCallLabel: String? = null
    private var pendingCallDial: String? = null
    private var pendingSafDirResult: MethodChannel.Result? = null
    private var pendingSafFilesResult: MethodChannel.Result? = null
    private var pendingVisionFusionResult: MethodChannel.Result? = null
    private var pendingNfcUnlockUid: String? = null
    private var nfcAdapter: NfcAdapter? = null
    private var nfcReaderEnabled: Boolean = false
    private var nfcWriteUnlockOnTap: Boolean = false

    private fun writeUnlockUriToTag(tag: Tag): Pair<Boolean, String?> {
        val message = NdefMessage(arrayOf(NdefRecord.createUri("ultron://unlock")))
        val ndef = Ndef.get(tag)
        if (ndef != null) {
            return try {
                ndef.connect()
                if (!ndef.isWritable) {
                    false to "Tag NFC é somente leitura."
                } else if (ndef.maxSize < message.toByteArray().size) {
                    false to "Tag NFC sem espaço suficiente."
                } else {
                    ndef.writeNdefMessage(message)
                    true to null
                }
            } catch (e: Exception) {
                false to (e.message ?: "Falha ao gravar NDEF.")
            } finally {
                safely("closeNdef") { ndef.close() }
            }
        }
        val formatable = NdefFormatable.get(tag)
        if (formatable != null) {
            return try {
                formatable.connect()
                formatable.format(message)
                true to null
            } catch (e: Exception) {
                false to (e.message ?: "Falha ao formatar NDEF.")
            } finally {
                safely("closeNdefFormatable") { formatable.close() }
            }
        }
        return false to "Tag não suporta gravação NDEF."
    }

    private fun attachNfcReaderModeIfNeeded() {
        if (!nfcReaderEnabled || !isActivityResumed) return
        val adapter = nfcAdapter ?: NfcAdapter.getDefaultAdapter(this).also { nfcAdapter = it } ?: return
        if (!adapter.isEnabled) return
        safely("enableNfcReaderMode") {
            val flags = NfcAdapter.FLAG_READER_NFC_A or
                NfcAdapter.FLAG_READER_NFC_B or
                NfcAdapter.FLAG_READER_NFC_F or
                NfcAdapter.FLAG_READER_NFC_V or
                NfcAdapter.FLAG_READER_NFC_BARCODE or
                NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS
            adapter.enableReaderMode(this, { tag: Tag? ->
                val safeTag = tag ?: return@enableReaderMode
                val rawId = safeTag.id ?: return@enableReaderMode
                if (rawId.isEmpty()) return@enableReaderMode
                val uidHex = rawId.joinToString("") { b -> "%02X".format(b) }
                if (nfcWriteUnlockOnTap) {
                    val (written, err) = writeUnlockUriToTag(safeTag)
                    runOnUiThread {
                        nfcChannel?.invokeMethod(
                            "onNfcWriteResult",
                            mapOf(
                                "uid" to uidHex,
                                "written" to written,
                                "error" to err,
                            ),
                        )
                    }
                }
                runOnUiThread {
                    nfcChannel?.invokeMethod("onNfcTagDetected", uidHex)
                }
            }, flags, null)
        }
    }

    private fun detachNfcReaderMode() {
        safely("disableNfcReaderMode") {
            nfcAdapter?.disableReaderMode(this)
        }
    }
    private var pendingCalendarOperation: (() -> Unit)? = null
    private var pendingCalendarResult: MethodChannel.Result? = null

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        instance = this
        DeviceHardwareHelper.initTorch(this)
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        accelerometer = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

        val channel = MethodChannel(flutterEngine.dartExecutor.binaryMessenger, CHANNEL)
        deviceChannel = channel
        channel.setMethodCallHandler { call, result ->
            try {
                handleDeviceCall(call, result)
            } catch (e: Exception) {
                result.error("DEVICE_ERROR", e.message ?: "Falha na execução nativa Android", null)
            }
        }

        audioCaptureHandler?.release()
        audioCaptureHandler = AudioCaptureHandler(
            activity = this,
            messenger = flutterEngine.dartExecutor.binaryMessenger,
        )

        pcmStreamPlayerHandler?.release()
        pcmStreamPlayerHandler = PcmStreamPlayerHandler(
            context = this,
            messenger = flutterEngine.dartExecutor.binaryMessenger,
        )

        SfxSoundPoolChannel.attach(flutterEngine.dartExecutor.binaryMessenger, this)

        nfcChannel?.setMethodCallHandler(null)
        nfcChannel = MethodChannel(
            flutterEngine.dartExecutor.binaryMessenger,
            NFC_CHANNEL,
        ).apply {
            setMethodCallHandler { call, result ->
                when (call.method) {
                    "getNfcStatus" -> {
                        val adapter = nfcAdapter ?: NfcAdapter.getDefaultAdapter(this@MainActivity).also { nfcAdapter = it }
                        result.success(
                            mapOf(
                                "available" to (adapter != null),
                                "enabled" to (adapter?.isEnabled == true),
                            )
                        )
                    }
                    "openNfcSettings" -> {
                        val nfcIntent = Intent(Settings.ACTION_NFC_SETTINGS).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        try {
                            startActivity(nfcIntent)
                        } catch (_: Exception) {
                            safely("openWirelessSettings") {
                                startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }
                        }
                        result.success(true)
                    }
                    "startNfcReader" -> {
                        val adapter = nfcAdapter ?: NfcAdapter.getDefaultAdapter(this@MainActivity).also { nfcAdapter = it }
                        nfcWriteUnlockOnTap = call.argument<Boolean>("writeUnlockNdef") ?: false
                        nfcReaderEnabled = true
                        attachNfcReaderModeIfNeeded()
                        result.success(adapter != null && adapter.isEnabled)
                    }
                    "stopNfcReader" -> {
                        nfcWriteUnlockOnTap = false
                        nfcReaderEnabled = false
                        detachNfcReaderMode()
                        result.success(true)
                    }
                    "consumePendingNfcUnlock" -> {
                        val uid = pendingNfcUnlockUid
                        pendingNfcUnlockUid = null
                        result.success(uid)
                    }
                    else -> result.notImplemented()
                }
            }
        }

        actionsChannel?.setMethodCallHandler(null)
        actionsChannel = MethodChannel(
            flutterEngine.dartExecutor.binaryMessenger,
            ACTIONS_CHANNEL,
        ).apply {
            setMethodCallHandler { call, result ->
                when (call.method) {
                    "consumePendingTileAction" -> {
                        val action = pendingTileAction
                        pendingTileAction = null
                        result.success(action)
                    }
                    "isNotificationAccessGranted" -> {
                        result.success(isNotificationServiceEnabled())
                    }
                    "openNotificationAccessSettings" -> {
                        startActivity(
                            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                        result.success(null)
                    }
                    "readRecentNotifications" -> {
                        if (!isNotificationServiceEnabled()) {
                            result.success(emptyList<Map<String, Any?>>())
                        } else {
                            result.success(UltronNotificationService.getRecentMessages(20))
                        }
                    }
                    else -> result.notImplemented()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        isActivityResumed = true
        // Se o sentinela estava habilitado pelo operador, garante retomada ao reabrir o app.
        val sentinelPrefs = getSharedPreferences(UltronAudioService.PREFS_NAME, Context.MODE_PRIVATE)
        if (sentinelPrefs.getBoolean(UltronAudioService.PREF_ENABLED, false) &&
            !UltronAudioService.isRunning &&
            !isForegroundCaptureActive &&
            !isForegroundRecognizerActive &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            startSentinelService()
        }
        val bankSafeActive = BankSafeModeHelper.isActive(this)
        if (!bankSafeActive &&
            sentinelPrefs.getBoolean(FloatingOrbService.PREF_ORB_ENABLED, false) &&
            !FloatingOrbService.isRunning &&
            FloatingOrbService.canDraw(this)
        ) {
            FloatingOrbService.start(this)
        }
        DynamicIslandService.setAppInForeground(true)
        if (!bankSafeActive &&
            DynamicIslandService.isEnabledPref(this) &&
            !DynamicIslandService.isRunning &&
            DynamicIslandService.canDraw(this)
        ) {
            DynamicIslandService.start(this)
        }
        // Entrega com pequeno atraso para o Dart já ter registrado o handler (cold start).
        window?.decorView?.postDelayed({
            deliverPendingWakeWord()
            deliverPendingFloatingOrbTap()
            deliverPendingIslandQuickAction()
        }, 600L)
        try {
            accelerometer?.let {
                sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
            }
        } catch (_: Exception) {
        }
        attachNfcReaderModeIfNeeded()
    }

    override fun onPause() {
        isActivityResumed = false
        DynamicIslandService.setAppInForeground(false)
        detachNfcReaderMode()
        try {
            sensorManager?.unregisterListener(this)
        } catch (_: Exception) {
        }
        super.onPause()
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type != Sensor.TYPE_ACCELEROMETER) return
        val x = event.values[0]
        val y = event.values[1]
        val z = event.values[2]
        if (z < -8.5f && abs(x) < 3.5f && abs(y) < 3.5f) {
            if (!isFaceDown) {
                isFaceDown = true
                isFaceDownGlobal = true
                deviceChannel?.invokeMethod("onFlipToShush", null)
            }
        } else if (z > 2.5f) {
            isFaceDown = false
            isFaceDownGlobal = false
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onStop() {
        audioCaptureHandler?.stopCapture()
        pcmStreamPlayerHandler?.stopTrack()
        AudioFocusDucker.releaseTags(this, "fg_capture", "fg_tts")
        // Ao sair de cena, volta ao comportamento normal da tela de bloqueio.
        applyLockScreenMode(false)
        super.onStop()
    }

    override fun onDestroy() {
        isActivityResumed = false
        if (instance == this) instance = null
        actionsChannel?.setMethodCallHandler(null)
        actionsChannel = null
        SfxSoundPoolChannel.detach()
        audioCaptureHandler?.release()
        audioCaptureHandler = null
        pcmStreamPlayerHandler?.release()
        pcmStreamPlayerHandler = null
        AudioFocusDucker.releaseTags(this, "fg_capture", "fg_tts")
        try {
            sensorManager?.unregisterListener(this)
            DeviceHardwareHelper.releaseTorch()
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    private fun handleDeviceCall(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "setTorch" -> {
                val enabled = call.argument<Boolean>("enabled") ?: false
                result.success(DeviceHardwareHelper.setTorch(this, enabled))
            }
            "toggleTorch" -> {
                result.success(DeviceHardwareHelper.toggleTorch(this))
            }
            "setBluetooth" -> {
                val enabled = call.argument<Boolean>("enabled") ?: false
                Thread {
                    val res = DeviceHardwareHelper.setBluetoothState(this, enabled).toMap()
                    runOnUiThread { result.success(res) }
                }.start()
            }
            "toggleBluetooth" -> {
                Thread {
                    val res = DeviceHardwareHelper.toggleBluetooth(this).toMap()
                    runOnUiThread { result.success(res) }
                }.start()
            }
            "setRingerMode" -> {
                val mode = call.argument<String>("mode") ?: "normal"
                result.success(DeviceHardwareHelper.setRingerMode(this, mode))
            }
            "isAccessibilityAutomationEnabled" -> {
                result.success(UltronAccessibilityService.isEnabled(this))
            }
            "openAccessibilitySettings" -> {
                UltronAccessibilityService.openAccessibilitySettings(this)
                result.success(true)
            }
            "disableCoreAccessibility" -> {
                result.success(UltronAccessibilityService.disableService())
            }
            "getBankSafeStatus" -> {
                result.success(BankSafeModeHelper.inspectStatus(this))
            }
            "setBankSafeMode" -> {
                val enabled = call.argument<Boolean>("enabled") ?: true
                result.success(BankSafeModeHelper.setBankSafeMode(this, enabled))
            }
            "canScheduleExactAlarms" -> {
                val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val am = getSystemService(Context.ALARM_SERVICE) as? AlarmManager
                    am?.canScheduleExactAlarms() == true
                } else {
                    true
                }
                result.success(canExact)
            }
            "openExactAlarmSettings" -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    try {
                        val intent = Intent(
                            Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                            Uri.parse("package:$packageName"),
                        ).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        startActivity(intent)
                        result.success(true)
                    } catch (_: Throwable) {
                        result.success(false)
                    }
                } else {
                    result.success(true)
                }
            }
            "getInstalledPackageInfo" -> {
                val pkg = (call.argument<String>("packageName") ?: "").trim()
                if (pkg.isEmpty()) {
                    result.success(mapOf("installed" to false))
                } else {
                    result.success(readInstalledPackageInfo(pkg))
                }
            }
            "launchExternalPackage" -> {
                val pkg = (call.argument<String>("packageName") ?: "").trim()
                if (pkg.isEmpty()) {
                    result.success(false)
                } else {
                    result.success(launchExternalPackage(pkg))
                }
            }
            "getDeviceStatus" -> {
                result.success(DeviceHardwareHelper.readDeviceStatus(this))
            }
            "getBluetoothAudioDevices" -> {
                result.success(DeviceHardwareHelper.getConnectedBluetoothAudioDevices(this))
            }
            "waitForBluetoothAudioDevice" -> {
                val preferredName = call.argument<String>("preferredName") ?: ""
                val timeoutMs = ((call.argument<Number>("timeoutMs")?.toLong()) ?: 20000L)
                    .coerceIn(1000L, 60000L)
                val pollIntervalMs = ((call.argument<Number>("pollIntervalMs")?.toLong()) ?: 450L)
                    .coerceIn(150L, 2000L)
                Thread {
                    val res = DeviceHardwareHelper.waitForBluetoothAudioDevice(
                        this,
                        preferredName = preferredName,
                        timeoutMs = timeoutMs,
                        pollIntervalMs = pollIntervalMs,
                    )
                    runOnUiThread { result.success(res) }
                }.start()
            }
            "setVolume" -> {
                val percent = (call.argument<Int>("percent") ?: 50).coerceIn(0, 100)
                result.success(DeviceHardwareHelper.setMediaVolumePercent(this, percent, showUi = true))
            }
            "adjustVolume" -> {
                val direction = call.argument<String>("direction") ?: "up"
                result.success(DeviceHardwareHelper.adjustMediaVolume(this, direction, showUi = true))
            }
            "mediaControl" -> {
                val action = call.argument<String>("action") ?: "play_pause"
                val preferredApp = call.argument<String>("preferredApp") ?: ""
                Thread {
                    val res = DeviceHardwareHelper.dispatchMediaControlVerified(
                        this,
                        action,
                        preferredApp,
                    )
                    runOnUiThread { result.success(res.toMap()) }
                }.start()
            }
            "vibrate" -> {
                val durationMs = (call.argument<Int>("durationMs") ?: 180).coerceIn(20, 3000)
                DeviceHardwareHelper.triggerVibration(this, durationMs.toLong())
                result.success(true)
            }
            "openSystemSettings" -> {
                val target = call.argument<String>("target") ?: "general"
                result.success(DeviceHardwareHelper.openSettingsPanel(this, target))
            }
            "openApp" -> {
                val target = call.argument<String>("target") ?: ""
                result.success(DeviceHardwareHelper.launchInstalledApp(this, target))
            }
            "setAlarm" -> {
                val hour = (call.argument<Int>("hour") ?: 7).coerceIn(0, 23)
                val minute = (call.argument<Int>("minute") ?: 0).coerceIn(0, 59)
                val message = call.argument<String>("message") ?: "U.L.T.R.O.N."
                DeviceHardwareHelper.setAlarm(this, hour, minute, message)
                result.success(true)
            }
            "setTimer" -> {
                val seconds = (call.argument<Int>("seconds") ?: 60).coerceAtLeast(1)
                val message = call.argument<String>("message") ?: "U.L.T.R.O.N. Timer"
                DeviceHardwareHelper.setTimer(this, seconds, message)
                result.success(true)
            }
            "openUrl" -> {
                val rawUrl = call.argument<String>("url") ?: ""
                DeviceHardwareHelper.openUrl(this, rawUrl)
                result.success(true)
            }
            "dialNumber" -> {
                val number = call.argument<String>("number") ?: ""
                DeviceHardwareHelper.dialNumber(this, number)
                result.success(true)
            }
            "resolveContact" -> {
                val query = call.argument<String>("query") ?: ""
                val resolved = resolveContactPhone(query)
                if (resolved != null) {
                    result.success(
                        mapOf(
                            "found" to true,
                            "name" to resolved.first,
                            "phone" to resolved.second,
                        )
                    )
                } else {
                    result.success(mapOf("found" to false, "name" to "", "phone" to ""))
                }
            }
            "placePhoneCall" -> {
                val target = call.argument<String>("target") ?: ""
                placePhoneCallAsync(target, result)
            }
            "placeWhatsAppCall" -> {
                val target = call.argument<String>("target") ?: ""
                val video = call.argument<Boolean>("video") ?: false
                val statusMsg = placeWhatsAppCall(target, video)
                result.success(statusMsg)
            }
            "shareText" -> {
                val text = call.argument<String>("text") ?: ""
                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                val chooser = Intent.createChooser(sendIntent, "Compartilhar via U.L.T.R.O.N.").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(chooser)
                result.success(true)
            }
            "listenVoice" -> {
                result.error(
                    "google_stt_blocked",
                    "Reconhecimento Google desativado por regra do app. Use o microfone nativo AudioRecord.",
                    null
                )
            }
            "stopListeningVoice" -> {
                audioCaptureHandler?.stopCapture()
                result.success(true)
            }
            "setUltronSpeaking" -> {
                val speaking = call.argument<Boolean>("speaking") ?: false
                if (!speaking && isUltronSpeakingGlobal) {
                    lastSpeechEndTimestampMs = System.currentTimeMillis()
                }
                isUltronSpeakingGlobal = speaking
                if (speaking) {
                    AudioFocusDucker.acquire(this, "fg_tts")
                    FloatingOrbService.updateState(OrbState.SPEAKING)
                    DynamicIslandService.updateState("speaking")
                } else {
                    AudioFocusDucker.release(this, "fg_tts")
                    UltronTtsHelper.stopAll()
                    if (FloatingOrbService.currentState == OrbState.SPEAKING) {
                        FloatingOrbService.updateState(OrbState.IDLE)
                    }
                    if (DynamicIslandService.currentMode == IslandMode.SPEAKING) {
                        DynamicIslandService.updateState("idle")
                    }
                }
                result.success(true)
            }
            "setAudioDucking" -> {
                val active = call.argument<Boolean>("active") ?: false
                if (active) {
                    AudioFocusDucker.acquire(this, "fg_capture")
                } else {
                    AudioFocusDucker.release(this, "fg_capture")
                }
                result.success(true)
            }
            "setBackgroundResponseState" -> {
                val active = call.argument<Boolean>("active") ?: false
                val phase = call.argument<String>("phase") ?: "speaking"
                val preview = call.argument<String>("preview") ?: ""
                if (active) {
                    ResponseContinuityService.startOrUpdate(this, phase, preview)
                } else {
                    ResponseContinuityService.stop(this)
                }
                result.success(true)
            }
            "notifyBackgroundResponseReady" -> {
                val title = call.argument<String>("title") ?: "U.L.T.R.O.N."
                val body = call.argument<String>("body") ?: ""
                val silent = call.argument<Boolean>("silent") ?: false
                if (body.isNotBlank()) {
                    ResponseContinuityService.postBackgroundAnswerReady(this, title, body, silent = silent)
                }
                result.success(true)
            }
            "getDiscreetModeStatus" -> {
                result.success(DiscreetModeStore.evaluate(this).toMap())
            }
            "setDiscreetMode" -> {
                val mode = call.argument<String>("mode") ?: DiscreetModeStore.MODE_AUTO
                DiscreetModeStore.setMode(this, mode)
                result.success(DiscreetModeStore.evaluate(this).toMap())
            }
            "setTrustedHomeSsids" -> {
                val raw = call.argument<List<*>>("ssids") ?: emptyList<Any?>()
                val ssids = raw.mapNotNull { it?.toString() }
                DiscreetModeStore.setTrustedSsids(this, ssids)
                result.success(DiscreetModeStore.evaluate(this).toMap())
            }
            "triggerDeterministicHaptic" -> {
                val outcome = call.argument<String>("outcome") ?: "confirmed"
                DeviceHardwareHelper.triggerDeterministicHaptic(
                    this,
                    DeviceHardwareHelper.HapticOutcome.fromId(outcome),
                )
                result.success(true)
            }
            "postSilentDiscreetSummary" -> {
                val title = call.argument<String>("title") ?: "U.L.T.R.O.N. (Modo Discreto)"
                val body = call.argument<String>("body") ?: ""
                if (body.isNotBlank()) {
                    ResponseContinuityService.postSilentDiscreetSummary(this, title, body)
                }
                result.success(true)
            }
            "isIslandActive" -> {
                result.success(FloatingOrbService.isIslandActive)
            }
            "configureSmartNotificationTriage" -> {
                @Suppress("UNCHECKED_CAST")
                val cfg = call.arguments as? Map<String, Any?> ?: emptyMap()
                UltronNotificationService.saveTriageConfig(this, cfg)
                result.success(true)
            }
            "getSmartNotificationTriageConfig" -> {
                result.success(UltronNotificationService.loadTriageConfig(this))
            }
            "consumePendingUrgentNotifications" -> {
                result.success(UltronNotificationService.consumePendingUrgentEvents(this))
            }
            "isNotificationListenerEnabled" -> {
                result.success(isNotificationServiceEnabled())
            }
            "openNotificationListenerSettings" -> {
                val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(intent)
                result.success(true)
            }
            "getRecentMessages" -> {
                val limit = (call.argument<Int>("limit") ?: 20).coerceIn(1, 40)
                result.success(UltronNotificationService.getRecentMessages(limit))
            }
            "clearRecentMessages" -> {
                UltronNotificationService.clearMessages()
                result.success(true)
            }
            "replyNotification" -> {
                val target = call.argument<String>("target") ?: ""
                val text = call.argument<String>("text") ?: ""
                val statusMsg = UltronNotificationService.replyToMessage(this, target, text)
                result.success(statusMsg)
            }
            "sendWhatsApp" -> {
                val target = call.argument<String>("target") ?: ""
                val text = call.argument<String>("text") ?: ""
                val statusMsg = sendWhatsAppMessage(target, text)
                result.success(statusMsg)
            }
            "sendSms" -> {
                val target = call.argument<String>("target") ?: ""
                val text = call.argument<String>("text") ?: ""
                val statusMsg = sendSmsMessage(target, text)
                result.success(statusMsg)
            }
            "requestContactsPermission" -> {
                val granted = ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.READ_CONTACTS
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) {
                    ActivityCompat.requestPermissions(
                        this,
                        arrayOf(Manifest.permission.READ_CONTACTS),
                        9043
                    )
                }
                result.success(granted)
            }
            "isAudioSentinelRunning" -> {
                // Só afirma "ativo" com captura real confirmada (não apenas serviço vivo).
                result.success(UltronAudioService.isListeningForReal())
            }
            "consumePendingWakeWord" -> {
                result.success(consumePendingWakeWord())
            }
            "getWakeWordDiagnostics" -> {
                result.success(UltronAudioService.diagnostics(this))
            }
            "setBootAutostart" -> {
                val enabled = call.argument<Boolean>("enabled") ?: false
                getSharedPreferences(UltronAudioService.PREFS_NAME, Context.MODE_PRIVATE)
                    .edit().putBoolean(UltronAudioService.PREF_BOOT_AUTOSTART, enabled).apply()
                result.success(enabled)
            }
            "requestIgnoreBatteryOptimizations" -> {
                val pm = getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
                if (pm?.isIgnoringBatteryOptimizations(packageName) == true) {
                    result.success(true)
                } else {
                    try {
                        startActivity(
                            Intent(
                                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                Uri.parse("package:$packageName")
                            )
                        )
                    } catch (_: Exception) {
                        startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                    }
                    result.success(false)
                }
            }
            "setAudioSentinel" -> {
                val enable = call.argument<Boolean>("enabled") ?: false
                if (!enable) {
                    getSharedPreferences(UltronAudioService.PREFS_NAME, Context.MODE_PRIVATE)
                        .edit().putBoolean(UltronAudioService.PREF_ENABLED, false).apply()
                    stopService(Intent(this, UltronAudioService::class.java))
                    result.success(false)
                } else {
                    val hasMic = ContextCompat.checkSelfPermission(
                        this,
                        Manifest.permission.RECORD_AUDIO
                    ) == PackageManager.PERMISSION_GRANTED
                    val needsNotifPerm = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        ContextCompat.checkSelfPermission(
                            this,
                            Manifest.permission.POST_NOTIFICATIONS
                        ) != PackageManager.PERMISSION_GRANTED
                    val missing = buildList {
                        if (!hasMic) add(Manifest.permission.RECORD_AUDIO)
                        if (needsNotifPerm) add(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    if (missing.isNotEmpty()) {
                        ActivityCompat.requestPermissions(this, missing.toTypedArray(), 9044)
                    }
                    if (!hasMic) {
                        // O serviço sobe em onRequestPermissionsResult, se o usuário conceder.
                        result.success(false)
                    } else {
                        // Pedido de início (contexto permitido: Activity em primeiro plano).
                        // "true" = pedido aceito; o estado REAL vem de isAudioSentinelRunning.
                        startSentinelService()
                        result.success(true)
                    }
                }
            }
            "speakOfflineFishVoice" -> {
                val text = call.argument<String>("text") ?: ""
                val spoken = UltronTtsHelper.answerQuickOfflineQuery(this, text)
                result.success(spoken)
            }
            "configureTts" -> {
                val voiceName = call.argument<String>("voiceName")
                val pitch = (call.argument<Double>("pitch") ?: 0.55).toFloat()
                val rate = (call.argument<Double>("rate") ?: 0.45).toFloat()
                UltronTtsHelper.configure(voiceName, pitch, rate)
                result.success(true)
            }
            "playTtsAudioBytes" -> {
                val bytes = call.argument<ByteArray>("bytes")
                val volume = (call.argument<Double>("volume") ?: 1.0).toFloat()
                if (bytes == null || bytes.isEmpty()) {
                    result.success(false)
                } else {
                    UltronTtsHelper.playAudioBytes(this, bytes, volume, result)
                }
            }
            "playWakeConfirmationSound" -> {
                val bank = call.argument<String>("sfxBank")
                SfxSoundPoolChannel.playAsync(
                    context = this,
                    cue = UltronSoundCue.WAKE_DETECTED,
                    sfxBank = bank,
                ) { ok ->
                    result.success(ok)
                }
            }
            "playSoundCue" -> {
                val cue = UltronSoundCue.fromId(call.argument<String>("cue"))
                val bank = call.argument<String>("sfxBank")
                val bypassDiscreet = call.argument<Boolean>("bypassDiscreet") ?: false
                SfxSoundPoolChannel.playAsync(
                    context = this,
                    cue = cue,
                    sfxBank = bank,
                    bypassDiscreet = bypassDiscreet,
                ) { ok ->
                    result.success(ok)
                }
            }
            "setSfxBank" -> {
                SfxSoundPoolChannel.setSfxBank(call.argument<String>("sfxBank"))
                result.success(true)
            }
            "syncBackgroundVoiceConfig" -> {
                val wakeProfileArg = call.argument<String>("wakeWordProfile")
                    ?: UltronAudioService.loadStoredWakeProfile(this).id
                val rawProviders = call.argument<List<Map<String, Any?>>>("aiProviders")
                val parsedProviders = rawProviders?.mapNotNull { item ->
                    val baseUrl = (item["baseUrl"] as? String)?.trim().orEmpty()
                    if (baseUrl.isEmpty()) null else BackgroundAiProvider(
                        name = (item["name"] as? String)?.trim().orEmpty().ifEmpty { "IA" },
                        baseUrl = baseUrl,
                        apiKey = (item["apiKey"] as? String).orEmpty(),
                        model = (item["model"] as? String)?.trim().orEmpty(),
                    )
                }.orEmpty()
                val cfg = BackgroundVoiceConfig(
                    sttUrl = call.argument<String>("sttUrl") ?: "",
                    sttKey = call.argument<String>("sttKey") ?: "",
                    sttModel = call.argument<String>("sttModel") ?: "whisper-large-v3-turbo",
                    sttLanguage = call.argument<String>("sttLanguage") ?: "pt",
                    aiBaseUrl = call.argument<String>("aiBaseUrl") ?: "https://text.pollinations.ai/openai",
                    aiKey = call.argument<String>("aiKey") ?: "",
                    aiModel = call.argument<String>("aiModel") ?: "openai",
                    aiProviders = parsedProviders,
                    fishEnabled = call.argument<Boolean>("fishEnabled") ?: false,
                    fishKey = call.argument<String>("fishKey") ?: "",
                    fishRefId = call.argument<String>("fishRefId") ?: "",
                    fishLanguage = call.argument<String>("fishLanguage") ?: "pt",
                    fishModel = call.argument<String>("fishModel") ?: "s2.1-pro",
                    whisperMode = call.argument<Boolean>("whisperMode") ?: false,
                    wakeWordProfile = wakeProfileArg,
                )
                BackgroundVoiceConfigStore.save(this, cfg)
                UltronAudioService.setWakeWordProfile(this, wakeProfileArg)
                val historyRaw = call.argument<List<Map<String, Any?>>>("recentHistory")
                if (historyRaw != null) {
                    BackgroundChatStore.seedForegroundContext(this, historyRaw)
                }
                result.success(true)
            }
            "getWakeWordProfile" -> {
                val profile = UltronAudioService.loadStoredWakeProfile(this)
                result.success(profile.id)
            }
            "setWakeWordProfile" -> {
                val profileId = call.argument<String>("profile") ?: "ultron"
                val profile = UltronAudioService.setWakeWordProfile(this, profileId)
                result.success(
                    mapOf(
                        "id" to profile.id,
                        "label" to profile.displayName,
                        "hotSwapped" to UltronAudioService.isRunning,
                    ),
                )
            }
            "isFloatingOrbRunning" -> {
                result.success(FloatingOrbService.isRunning)
            }
            "setFloatingOrb" -> {
                val enabled = call.argument<Boolean>("enabled") ?: false
                if (!enabled) {
                    FloatingOrbService.stop(this)
                    result.success(false)
                } else {
                    val started = FloatingOrbService.start(this)
                    result.success(started)
                }
            }
            "updateFloatingOrbState" -> {
                val stateId = call.argument<String>("state") ?: "ocioso"
                FloatingOrbService.updateStateById(stateId)
                result.success(true)
            }
            "setFloatingOrbAuthState" -> {
                val locked = call.argument<Boolean>("locked") ?: true
                val accessLevel = call.argument<String>("accessLevel") ?: "locked"
                FloatingOrbService.updateAuthState(locked, accessLevel)
                DynamicIslandService.updateAuthState(locked)
                result.success(true)
            }
            "isDynamicIslandRunning" -> {
                result.success(DynamicIslandService.isRunning)
            }
            "setDynamicIsland" -> {
                val enabled = call.argument<Boolean>("enabled") ?: false
                if (!enabled) {
                    DynamicIslandService.stop(this)
                    result.success(false)
                } else {
                    val started = DynamicIslandService.start(this)
                    result.success(started)
                }
            }
            "updateDynamicIslandState" -> {
                val mode = call.argument<String>("mode") ?: "idle"
                val title = call.argument<String>("title") ?: ""
                val detail = call.argument<String>("detail") ?: ""
                val tool = call.argument<String>("tool") ?: ""
                val actionable = call.argument<Boolean>("actionable") ?: false
                DynamicIslandService.updateState(mode, title, detail, tool = tool, actionable = actionable)
                result.success(true)
            }
            "updateDynamicIslandRms" -> {
                val rms = (call.argument<Number>("rms")?.toFloat() ?: 0f).coerceIn(0f, 1f)
                DynamicIslandService.updateAudioRms(rms)
                SmartIslandCoreBridge.pushAudioLevel(rms)
                result.success(true)
            }
            "updateDynamicIslandTranscript" -> {
                val transcript = call.argument<String>("transcript") ?: ""
                DynamicIslandService.updateLiveTranscript(transcript)
                result.success(true)
            }
            "updateDynamicIslandMeta" -> {
                val lastReply = call.argument<String>("lastReply")
                val aiProvider = call.argument<String>("aiProvider")
                val pcStatus = call.argument<String>("pcStatus")
                DynamicIslandService.updateStatusMeta(lastReply, aiProvider, pcStatus)
                result.success(true)
            }
            "showDynamicIslandTool" -> {
                val kind = call.argument<String>("kind") ?: "cog"
                val title = call.argument<String>("title") ?: "Executando ação..."
                val detail = call.argument<String>("detail") ?: ""
                DynamicIslandService.showToolExecution(kind, title, detail)
                result.success(true)
            }
            "showDynamicIslandDone" -> {
                val title = call.argument<String>("title") ?: "Concluído"
                val detail = call.argument<String>("detail") ?: ""
                DynamicIslandService.showTaskCompleted(title, detail)
                result.success(true)
            }
            "showDynamicIslandBlocked" -> {
                val title = call.argument<String>("title") ?: "Bloqueado"
                val detail = call.argument<String>("detail") ?: "Restrição de segurança"
                DynamicIslandService.showSecurityBlocked(title, detail)
                result.success(true)
            }
            "requestDynamicIslandConfirmation" -> {
                val confirmId = call.argument<String>("confirmId") ?: ""
                val title = call.argument<String>("title") ?: "Confirmar ação"
                val detail = call.argument<String>("detail") ?: ""
                val critical = call.argument<Boolean>("critical") ?: false
                val requiresBiometric = call.argument<Boolean>("requiresBiometric") ?: false
                DynamicIslandService.requestConfirmation(confirmId, title, detail, critical, requiresBiometric)
                result.success(true)
            }
            "dismissDynamicIslandConfirmation" -> {
                val confirmId = call.argument<String>("confirmId")
                DynamicIslandService.dismissConfirmation(confirmId)
                result.success(true)
            }
            "setDynamicIslandAccent" -> {
                val colorArgb = call.argument<Number>("colorArgb")?.toInt()
                if (colorArgb != null) {
                    DynamicIslandService.setAccentColor(colorArgb)
                }
                result.success(true)
            }
            "openDynamicIslandConfigurator" -> {
                val opened = DynamicIslandService.openConfigurator(this)
                result.success(opened)
            }
            "syncFocusIsland" -> {
                val profileId = call.argument<String>("profileId") ?: "ultron"
                val accentColor = call.argument<Number>("accentColor")?.toInt()
                val state = call.argument<String>("state") ?: "idle"
                val activeLabel = call.argument<String>("activeLabel") ?: ""
                val title = profileId.uppercase()
                if (accentColor != null) {
                    DynamicIslandService.setAccentColor(accentColor)
                }
                DynamicIslandService.updateState(
                    modeId = state,
                    title = title,
                    detail = activeLabel,
                    actionable = state == "listening" || state == "speaking" || state == "thinking",
                )
                SmartIslandCoreBridge.pushState(
                    mode = state,
                    title = title,
                    subtitle = activeLabel,
                    accentColor = accentColor,
                    persona = profileId,
                )
                result.success(true)
            }
            "playVisionFusionCinematic" -> {
                if (pendingVisionFusionResult != null) {
                    result.success(false)
                } else {
                    pendingVisionFusionResult = result
                    @Suppress("DEPRECATION")
                    startActivityForResult(
                        Intent(this, VisionFusionActivity::class.java),
                        VISION_FUSION_REQUEST_CODE,
                    )
                }
            }
            "openVaultPlugin" -> {
                val vaultPkg = "com.viniciusnpaula.ultron_vault"
                if (!SmartIslandCoreBridge.hasSameSigningCert(this, vaultPkg)) {
                    result.success(false)
                } else {
                    val rawHex = call.argument<String>("primaryHex")?.trim()?.uppercase().orEmpty()
                    val safeHex = when (rawHex) {
                        "#3E8FBF", "#F5A623", "#D92332" -> rawHex
                        else -> "#D92332"
                    }
                    val rawBank = call.argument<String>("sfxBank")?.trim()?.lowercase().orEmpty()
                    val safeBank = when (rawBank) {
                        SfxSoundPoolChannel.BANK_JARVIS,
                        SfxSoundPoolChannel.BANK_VISAO,
                        SfxSoundPoolChannel.BANK_ULTRON -> rawBank
                        else -> SfxSoundPoolChannel.BANK_ULTRON
                    }
                    val discreet = call.argument<Boolean>("discreetMode")
                        ?: DiscreetModeStore.evaluate(this).effectiveSilent
                    val launchIntent = Intent("com.viniciusnpaula.ultron_vault.ACTION_OPEN_VAULT").apply {
                        setPackage(vaultPkg)
                        putExtra("primaryHex", safeHex)
                        putExtra("sfxBank", safeBank)
                        putExtra("discreetMode", discreet)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    val launched = runCatching {
                        startActivity(launchIntent)
                        true
                    }.getOrDefault(false)
                    result.success(launched)
                }
            }
            "setHeadsUpSuppressed" -> {
                val suppressed = call.argument<Boolean>("suppressed") ?: false
                SmartIslandCoreBridge.pushHeadsUpSuppression(suppressed)
                val notifGranted = isNotificationServiceEnabled()
                val shizukuReady = ShizukuCoreBridge.inspectStatus(this)["available"] == true
                var shizukuApplied = false
                if (shizukuReady) {
                    shizukuApplied = runCatching {
                        val method = rikka.shizuku.Shizuku::class.java.getDeclaredMethod(
                            "newProcess",
                            Array<String>::class.java,
                            Array<String>::class.java,
                            String::class.java,
                        ).apply { isAccessible = true }
                        val value = if (suppressed) "0" else "1"
                        val proc = method.invoke(
                            null,
                            arrayOf("settings", "put", "global", "heads_up_notifications_enabled", value),
                            null,
                            null,
                        ) as Process
                        proc.waitFor() == 0
                    }.getOrDefault(false)
                }
                result.success(
                    mapOf(
                        "suppressed" to suppressed,
                        "notificationListener" to notifGranted,
                        "shizukuApplied" to shizukuApplied,
                    ),
                )
            }
            "getShizukuStatus" -> {
                result.success(ShizukuCoreBridge.inspectStatus(this))
            }
            "requestShizukuPermission" -> {
                result.success(ShizukuCoreBridge.requestPermission())
            }
            "shizukuSetAppNotificationsMuted" -> {
                val pkg = call.argument<String>("packageName") ?: ""
                val muted = call.argument<Boolean>("muted") ?: true
                Thread {
                    val res = ShizukuCoreBridge.setAppNotificationsMuted(this, pkg, muted)
                    runOnUiThread { result.success(res) }
                }.start()
            }
            "shizukuSetWifiEnabled" -> {
                val enabled = call.argument<Boolean>("enabled") ?: true
                Thread {
                    val res = ShizukuCoreBridge.setWifiEnabled(this, enabled)
                    runOnUiThread { result.success(res) }
                }.start()
            }
            "shizukuSetBluetoothEnabled" -> {
                val enabled = call.argument<Boolean>("enabled") ?: true
                Thread {
                    val res = ShizukuCoreBridge.setBluetoothEnabled(this, enabled)
                    runOnUiThread { result.success(res) }
                }.start()
            }
            "shizukuSetRotationLocked" -> {
                val locked = call.argument<Boolean>("locked") ?: true
                Thread {
                    val res = ShizukuCoreBridge.setRotationLocked(this, locked)
                    runOnUiThread { result.success(res) }
                }.start()
            }
            "shizukuForceStopPackage" -> {
                val pkg = call.argument<String>("packageName") ?: ""
                Thread {
                    val res = ShizukuCoreBridge.forceStopPackage(this, pkg)
                    runOnUiThread { result.success(res) }
                }.start()
            }
            "getDynamicIslandConfig" -> {
                val cfg = DynamicIslandService.loadPlacement(this)
                result.success(cfg.toMap(DynamicIslandService.isRunning))
            }
            "resetDynamicIslandConfig" -> {
                val reset = DynamicIslandService.resetPlacement(this)
                result.success(reset.toMap(DynamicIslandService.isRunning))
            }
            "setDynamicIslandHideOnVideo" -> {
                val enabled = call.argument<Boolean>("enabled") ?: true
                val updated = DynamicIslandService.setHideOnVideo(this, enabled)
                result.success(updated.toMap(DynamicIslandService.isRunning))
            }
            "consumePendingFloatingOrbTap" -> {
                result.success(consumePendingOrbTap())
            }
            "consumePendingBackgroundTurns" -> {
                result.success(BackgroundChatStore.consumePendingTurns(this))
            }
            "canDrawOverlays" -> {
                result.success(DeviceHardwareHelper.canLaunchActivitiesFromBackground(this))
            }
            "requestOverlayPermission" -> {
                if (DeviceHardwareHelper.canLaunchActivitiesFromBackground(this)) {
                    result.success(true)
                } else {
                    try {
                        startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:$packageName"),
                            ),
                        )
                    } catch (_: Exception) {
                        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
                    }
                    result.success(false)
                }
            }
            "captureVisionImage" -> {
                val source = (call.argument<String>("source") ?: "camera").lowercase()
                if (pendingVisionResult != null) {
                    result.error("VISION_BUSY", "Já existe uma captura de imagem em andamento.", null)
                    return
                }
                startVisionCapture(source, result)
            }
            "scanPairingQr" -> {
                if (pendingQrResult != null) {
                    result.error("QR_BUSY", "Já existe uma leitura de QR Code em andamento.", null)
                    return
                }
                startPairingQrScanner(result)
            }
            "consumePendingPairingUri" -> {
                val uri = pendingPairingUri
                pendingPairingUri = null
                result.success(uri)
            }
            "consumePendingSpotifyCallbackUri" -> {
                val uri = pendingSpotifyCallbackUri
                pendingSpotifyCallbackUri = null
                result.success(uri)
            }
            "getCalendarEvents" -> {
                val nowMs = System.currentTimeMillis()
                val startMs = (call.argument<Number>("startMs")?.toLong()) ?: nowMs
                val endMs = (call.argument<Number>("endMs")?.toLong()) ?: (startMs + 86_400_000L)
                val limit = ((call.argument<Number>("limit")?.toInt()) ?: 20).coerceIn(1, 50)
                ensureCalendarPermissions(writeRequired = false, result = result) {
                    queryCalendarEvents(startMs, endMs, limit, result)
                }
            }
            "createCalendarEvent" -> {
                val title = (call.argument<String>("title") ?: "").trim()
                if (title.isEmpty()) {
                    result.error("INVALID_ARGUMENT", "Título do evento não pode ser vazio.", null)
                    return
                }
                val startMs = call.argument<Number>("startMs")?.toLong() ?: System.currentTimeMillis()
                val endMs = call.argument<Number>("endMs")?.toLong() ?: (startMs + 3_600_000L)
                val description = call.argument<String>("description") ?: ""
                val location = call.argument<String>("location") ?: ""
                val allDay = call.argument<Boolean>("allDay") ?: false
                ensureCalendarPermissions(writeRequired = true, result = result) {
                    insertOrOpenCalendarEvent(
                        title = title,
                        startMs = startMs,
                        endMs = endMs,
                        description = description,
                        location = location,
                        allDay = allDay,
                        result = result,
                    )
                }
            }
            "deleteCalendarEvent" -> {
                val eventId = (call.argument<String>("eventId") ?: "").trim()
                val title = (call.argument<String>("title") ?: "").trim()
                if (eventId.isEmpty() && title.isEmpty()) {
                    result.error("INVALID_ARGUMENT", "Informe o ID ou título do evento para cancelar.", null)
                    return
                }
                ensureCalendarPermissions(writeRequired = true, result = result) {
                    deleteCalendarEventByIdOrTitle(eventId = eventId, title = title, result = result)
                }
            }
            "scheduleReminderAlarm" -> {
                val id = call.argument<Number>("id")?.toInt() ?: 1
                val title = (call.argument<String>("title") ?: "Lembrete U.L.T.R.O.N.").trim()
                val triggerAtMs = call.argument<Number>("triggerAtMs")?.toLong()
                    ?: (System.currentTimeMillis() + 60_000L)
                result.success(scheduleLocalReminderAlarm(id, title, triggerAtMs))
            }
            "cancelReminderAlarm" -> {
                val id = call.argument<Number>("id")?.toInt() ?: 1
                result.success(cancelLocalReminderAlarm(id))
            }
            "scheduleWorkflowAlarm" -> {
                val id = call.argument<Number>("id")?.toInt() ?: 1
                val name = (call.argument<String>("name") ?: "Fluxo #$id").trim()
                val triggerAtMs = call.argument<Number>("triggerAtMs")?.toLong()
                    ?: (System.currentTimeMillis() + 60_000L)
                val intervalMinutes = call.argument<Number>("intervalMinutes")?.toInt() ?: 0
                result.success(scheduleLocalWorkflowAlarm(id, name, triggerAtMs, intervalMinutes))
            }
            "cancelWorkflowAlarm" -> {
                val id = call.argument<Number>("id")?.toInt() ?: 1
                result.success(cancelLocalWorkflowAlarm(id))
            }
            "consumePendingWorkflowIds" -> {
                result.success(consumePendingWorkflowIds())
            }
            "getDefaultDownloadsPath" -> {
                val dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                result.success(dl?.absolutePath)
            }
            "pickDirectorySaf" -> {
                if (pendingSafDirResult != null) {
                    result.error("SAF_BUSY", "Seleção de pasta SAF já em andamento.", null)
                    return
                }
                try {
                    pendingSafDirResult = result
                    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                        addFlags(
                            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
                        )
                    }
                    @Suppress("DEPRECATION")
                    startActivityForResult(intent, SAF_PICK_DIR_REQUEST_CODE)
                } catch (e: Exception) {
                    pendingSafDirResult = null
                    val dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                    result.success(dl?.absolutePath)
                }
            }
            "pickMultipleFilesSaf" -> {
                if (pendingSafFilesResult != null) {
                    result.error("SAF_BUSY", "Seleção múltipla de arquivos SAF já em andamento.", null)
                    return
                }
                try {
                    pendingSafFilesResult = result
                    val rawMimes = call.argument<List<String>>("mimeTypes")
                    val mimeArray = if (rawMimes != null && rawMimes.isNotEmpty()) {
                        rawMimes.toTypedArray()
                    } else {
                        arrayOf(
                            "application/pdf",
                            "text/plain",
                            "text/markdown",
                            "text/csv",
                            "image/*",
                        )
                    }
                    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                        type = "*/*"
                        putExtra(Intent.EXTRA_MIME_TYPES, mimeArray)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    @Suppress("DEPRECATION")
                    startActivityForResult(intent, SAF_PICK_FILES_REQUEST_CODE)
                } catch (e: Exception) {
                    pendingSafFilesResult = null
                    result.success(emptyList<String>())
                }
            }
            "convertImageFileNative" -> {
                val sourcePath = (call.argument<String>("sourcePath") ?: "").trim()
                val destPath = (call.argument<String>("destPath") ?: "").trim()
                val format = (call.argument<String>("format") ?: "jpg").trim().lowercase()
                if (sourcePath.isEmpty() || destPath.isEmpty()) {
                    result.success(false)
                    return
                }
                result.success(convertImageFileOnDisk(sourcePath, destPath, format))
            }
            "extractPdfTextNative" -> {
                val path = (call.argument<String>("path") ?: "").trim()
                if (path.isEmpty()) {
                    result.success("")
                    return
                }
                Thread {
                    val extracted = try {
                        PDFBoxResourceLoader.init(applicationContext)
                        val file = File(path)
                        if (!file.exists()) {
                            ""
                        } else {
                            PDDocument.load(file).use { doc ->
                                val stripper = PDFTextStripper().apply {
                                    sortByPosition = true
                                }
                                stripper.getText(doc) ?: ""
                            }
                        }
                    } catch (_: Exception) {
                        ""
                    }
                    runOnUiThread {
                        result.success(extracted)
                    }
                }.start()
            }
            else -> result.notImplemented()
        }
    }

    private fun resolveSafTreeUriToPath(treeUri: Uri?): String? {
        if (treeUri == null) return null
        return try {
            val seg = treeUri.lastPathSegment ?: return null
            if (seg.startsWith("primary:")) {
                val rel = seg.removePrefix("primary:")
                File(Environment.getExternalStorageDirectory(), rel).absolutePath
            } else if (seg.contains(":")) {
                val rel = seg.substringAfter(":")
                File(Environment.getExternalStorageDirectory(), rel).absolutePath
            } else {
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)?.absolutePath
            }
        } catch (_: Exception) {
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)?.absolutePath
        }
    }

    private fun convertImageFileOnDisk(sourcePath: String, destPath: String, format: String): Boolean {
        return try {
            val bmp = BitmapFactory.decodeFile(sourcePath) ?: return false
            val outFile = File(destPath)
            outFile.parentFile?.mkdirs()
            val compressFmt = if (format == "png") {
                Bitmap.CompressFormat.PNG
            } else {
                Bitmap.CompressFormat.JPEG
            }
            outFile.outputStream().use { out ->
                bmp.compress(compressFmt, 92, out)
            }
            bmp.recycle()
            outFile.exists() && outFile.length() > 0L
        } catch (_: Exception) {
            false
        }
    }

    private fun isNotificationServiceEnabled(): Boolean {
        return try {
            val flat = Settings.Secure.getString(
                contentResolver,
                "enabled_notification_listeners"
            ) ?: return false
            flat.contains(packageName)
        } catch (_: Exception) {
            false
        }
    }

    private fun resolveContactPhone(query: String): Pair<String, String>? {
        val clean = query.trim()
        if (clean.isEmpty()) return null

        // If the query already looks like a phone number
        val digitsOnly = clean.replace(Regex("[^0-9+]"), "")
        if (digitsOnly.length >= 8) {
            return Pair(clean, digitsOnly)
        }

        // Otherwise query Android Contacts if permission is granted
        val hasPerm = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPerm) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.READ_CONTACTS),
                9043
            )
            return null
        }

        val cursor = contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            ),
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
            arrayOf("%$clean%"),
            "${ContactsContract.CommonDataKinds.Phone.STARRED} DESC"
        )
        cursor?.use {
            if (it.moveToFirst()) {
                val name = it.getString(0) ?: clean
                val rawNum = it.getString(1) ?: ""
                val normalized = rawNum.replace(Regex("[^0-9+]"), "")
                if (normalized.isNotEmpty()) {
                    return Pair(name, normalized)
                }
            }
        }
        return null
    }

    private fun normalizeWhatsAppPhone(rawDigits: String): String {
        val digits = rawDigits.replace(Regex("[^0-9]"), "")
        // Default to Brazil (+55) when 10 or 11 digits are provided without country code
        return if (digits.length in 10..11 && !digits.startsWith("55")) {
            "55$digits"
        } else {
            digits
        }
    }

    private fun sendWhatsAppMessage(target: String, message: String): String {
        val cleanText = message.trim()
        if (cleanText.isEmpty()) {
            throw IllegalArgumentException("Informe o texto da mensagem.")
        }

        // 1. Try background inline reply if there is an active notification from this contact
        if (target.isNotBlank()) {
            try {
                return UltronNotificationService.replyToMessage(this, target, cleanText)
            } catch (_: Exception) {
                // Fall through to WhatsApp deep-link / intent
            }
        }

        // 2. Resolve phone number from target or Contacts
        val resolved = resolveContactPhone(target)
        if (resolved != null) {
            val (contactLabel, rawPhone) = resolved
            val waPhone = normalizeWhatsAppPhone(rawPhone)
            val encodedText = Uri.encode(cleanText)
            val uri = Uri.parse("https://api.whatsapp.com/send?phone=$waPhone&text=$encodedText")
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
            return "WhatsApp aberto diretamente para $contactLabel ($waPhone) com a mensagem pronta."
        }

        // 3. Fallback: Open WhatsApp share chooser with message pre-filled
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, cleanText)
            setPackage("com.whatsapp")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            startActivity(sendIntent)
            return "WhatsApp aberto com a mensagem: \"$cleanText\" (selecione o contato)."
        } catch (_: Exception) {
            val encodedText = Uri.encode(cleanText)
            val browserIntent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://api.whatsapp.com/send?text=$encodedText")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(browserIntent)
            return "Link do WhatsApp aberto com a mensagem: \"$cleanText\"."
        }
    }

    private fun placePhoneCallAsync(target: String, result: MethodChannel.Result) {
        val clean = target.trim()
        if (clean.isEmpty()) {
            throw IllegalArgumentException("Informe o contato ou número para ligar.")
        }
        val resolved = resolveContactPhone(clean)
            ?: throw IllegalStateException(
                "Contato ou número \"$clean\" não encontrado na agenda (verifique a permissão de Contatos)."
            )
        val (contactLabel, rawPhone) = resolved
        val dialTarget = rawPhone.replace(Regex("[^0-9+*#]"), "")
        if (dialTarget.isEmpty()) {
            throw IllegalArgumentException("Número de telefone inválido para \"$contactLabel\".")
        }

        val hasCallPerm = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CALL_PHONE
        ) == PackageManager.PERMISSION_GRANTED

        if (hasCallPerm) {
            val callIntent = Intent(Intent.ACTION_CALL, Uri.parse("tel:$dialTarget")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(callIntent)
            result.success("Ligação telefônica iniciada para $contactLabel ($dialTarget).")
            return
        }

        pendingCallResult?.error("CANCELLED", "Nova solicitação de ligação substituiu a anterior.", null)
        pendingCallResult = result
        pendingCallLabel = contactLabel
        pendingCallDial = dialTarget
        ActivityCompat.requestPermissions(
            this,
            arrayOf(Manifest.permission.CALL_PHONE),
            9045
        )
    }

    private fun placeWhatsAppCall(target: String, video: Boolean): String {
        val clean = target.trim()
        if (clean.isEmpty()) {
            throw IllegalArgumentException("Informe o contato ou número para ligar no WhatsApp.")
        }

        val resolved = resolveContactPhone(clean)
        val contactLabel = resolved?.first ?: clean
        val rawPhone = resolved?.second ?: clean.replace(Regex("[^0-9+]"), "")
        val waPhone = if (rawPhone.isNotEmpty()) normalizeWhatsAppPhone(rawPhone) else ""

        // 1. Consulta ContactsContract.Data pela linha VoIP/Vídeo oficial do WhatsApp
        val hasContactsPerm = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED

        if (hasContactsPerm) {
            val candidates = if (video) {
                listOf(
                    "vnd.android.cursor.item/vnd.com.whatsapp.video.call" to "com.whatsapp",
                    "vnd.android.cursor.item/vnd.com.whatsapp.w4b.video.call" to "com.whatsapp.w4b",
                )
            } else {
                listOf(
                    "vnd.android.cursor.item/vnd.com.whatsapp.voip.call" to "com.whatsapp",
                    "vnd.android.cursor.item/vnd.com.whatsapp.w4b.voip.call" to "com.whatsapp.w4b",
                )
            }
            val last8 = if (waPhone.length >= 8) waPhone.takeLast(8) else waPhone

            for ((mimeType, waPkg) in candidates) {
                val dataId = findWhatsAppCallDataId(mimeType, contactLabel, clean, last8)
                if (dataId != null) {
                    val callIntent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(
                            Uri.parse("content://com.android.contacts/data/$dataId"),
                            mimeType
                        )
                        setPackage(waPkg)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    try {
                        startActivity(callIntent)
                        val modeLabel = if (video) "chamada de vídeo" else "ligação"
                        return "WhatsApp: $modeLabel iniciada para $contactLabel."
                    } catch (_: Exception) {
                        // Tenta próximo pacote ou fallback de conversa
                    }
                }
            }
        }

        // 2. Fallback: abre diretamente a conversa do contato no WhatsApp se não houver linha VoIP sincronizada
        if (waPhone.length >= 8) {
            val uri = Uri.parse("https://api.whatsapp.com/send?phone=$waPhone")
            val fallbackIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(fallbackIntent)
            val modeLabel = if (video) "chamada de vídeo" else "ligação"
            return "Contato $contactLabel ($waPhone) aberto no WhatsApp para concluir a $modeLabel (sem linha VoIP direta sincronizada)."
        }

        throw IllegalStateException(
            "Contato \"$clean\" não encontrado para chamada no WhatsApp (verifique a agenda e o WhatsApp)."
        )
    }

    private fun findWhatsAppCallDataId(
        mimeType: String,
        contactLabel: String,
        rawQuery: String,
        last8Digits: String,
    ): Long? {
        try {
            val projection = arrayOf(
                ContactsContract.Data._ID,
                ContactsContract.Data.DISPLAY_NAME,
                ContactsContract.Data.DATA1,
            )
            val cursor = contentResolver.query(
                ContactsContract.Data.CONTENT_URI,
                projection,
                "${ContactsContract.Data.MIMETYPE} = ?",
                arrayOf(mimeType),
                "${ContactsContract.Data.STARRED} DESC"
            )
            cursor?.use {
                val labelLower = contactLabel.trim().lowercase()
                val queryLower = rawQuery.trim().lowercase()
                while (it.moveToNext()) {
                    val id = it.getLong(0)
                    val disp = (it.getString(1) ?: "").trim().lowercase()
                    val data1Digits = (it.getString(2) ?: "").replace(Regex("[^0-9]"), "")
                    val matchesPhone = last8Digits.length >= 8 && data1Digits.endsWith(last8Digits)
                    val matchesName = (labelLower.isNotEmpty() && disp.contains(labelLower)) ||
                        (queryLower.isNotEmpty() && disp.contains(queryLower))
                    if (matchesPhone || matchesName) {
                        return id
                    }
                }
            }
        } catch (_: Exception) {
        }
        return null
    }

    private fun sendSmsMessage(target: String, message: String): String {
        val cleanText = message.trim()
        val resolved = resolveContactPhone(target)
        val phone = resolved?.second ?: target.replace(Regex("[^0-9+]"), "")
        val label = resolved?.first ?: (phone.ifEmpty { "Destinatário" })
        val uri = Uri.parse("smsto:$phone")
        val intent = Intent(Intent.ACTION_SENDTO, uri).apply {
            putExtra("sms_body", cleanText)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(intent)
        return "App de SMS aberto para $label com a mensagem: \"$cleanText\"."
    }

    private fun startPairingQrScanner(result: MethodChannel.Result) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            pendingQrResult = result
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.CAMERA),
                PAIRING_QR_CAMERA_PERM_REQUEST_CODE,
            )
            return
        }
        launchPairingQrScanner(result)
    }

    @Suppress("DEPRECATION")
    private fun launchPairingQrScanner(result: MethodChannel.Result) {
        try {
            pendingQrResult = result
            val intent = Intent(this, PairingQrScannerActivity::class.java).apply {
                putExtra(PairingQrScannerActivity.EXTRA_ACCENT_COLOR, DynamicIslandService.accentColorArgb)
            }
            startActivityForResult(intent, PAIRING_QR_REQUEST_CODE)
        } catch (_: Exception) {
            try {
                val fallback = IntentIntegrator(this).apply {
                    setDesiredBarcodeFormats(IntentIntegrator.QR_CODE)
                    setPrompt("Aponte para o QR Code no U.L.T.R.O.N. Desktop")
                    setBeepEnabled(false)
                    setBarcodeImageEnabled(false)
                    setOrientationLocked(true)
                }.createScanIntent()
                startActivityForResult(fallback, PAIRING_QR_REQUEST_CODE)
            } catch (e: Exception) {
                pendingQrResult = null
                result.error("QR_SCANNER_UNAVAILABLE", e.message ?: "Leitor de QR Code indisponível.", null)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun startVisionCapture(source: String, result: MethodChannel.Result) {
        if (source == "gallery") {
            pendingVisionResult = result
            val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                type = "image/*"
                addCategory(Intent.CATEGORY_OPENABLE)
            }
            try {
                startActivityForResult(
                    Intent.createChooser(intent, "Selecionar imagem para Visão"),
                    VISION_GALLERY_REQUEST_CODE,
                )
            } catch (e: Exception) {
                pendingVisionResult = null
                result.error("GALLERY_UNAVAILABLE", e.message ?: "Galeria indisponível.", null)
            }
            return
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            pendingVisionResult = result
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.CAMERA),
                VISION_CAMERA_PERM_REQUEST_CODE,
            )
            return
        }

        try {
            val visionDir = File(cacheDir, "vision").apply { mkdirs() }
            val imageFile = File(visionDir, "capture_${System.currentTimeMillis()}.jpg")
            val photoUri = FileProvider.getUriForFile(
                this,
                "$packageName.fileprovider",
                imageFile,
            )
            pendingVisionCameraUri = photoUri
            pendingVisionResult = result
            val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                putExtra(MediaStore.EXTRA_OUTPUT, photoUri)
                addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivityForResult(intent, VISION_CAMERA_REQUEST_CODE)
        } catch (e: Exception) {
            pendingVisionResult = null
            pendingVisionCameraUri = null
            result.error("CAMERA_UNAVAILABLE", e.message ?: "Câmera indisponível.", null)
        }
    }

    private fun decodeAndCompressVisionImage(uri: Uri, source: String): Map<String, Any>? {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        // inJustDecodeBounds = true always returns null from decodeStream; return Boolean to check stream open.
        val boundsRead = contentResolver.openInputStream(uri)?.use { input ->
            BitmapFactory.decodeStream(input, null, boundsOpts)
            true
        } ?: false
        if (!boundsRead) return null

        val rawW = boundsOpts.outWidth
        val rawH = boundsOpts.outHeight
        if (rawW <= 0 || rawH <= 0) return null

        var sampleSize = 1
        while (max(rawW / sampleSize, rawH / sampleSize) > VISION_MAX_DIM_PX * 2) {
            sampleSize *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = contentResolver.openInputStream(uri)?.use { input ->
            BitmapFactory.decodeStream(input, null, decodeOpts)
        } ?: return null

        val rotated = applyExifOrientationIfNeeded(uri, decoded)
        val longest = max(rotated.width, rotated.height)
        val scaled = if (longest > VISION_MAX_DIM_PX) {
            val scale = VISION_MAX_DIM_PX.toFloat() / longest.toFloat()
            val targetW = max(1, (rotated.width * scale).roundToInt())
            val targetH = max(1, (rotated.height * scale).roundToInt())
            Bitmap.createScaledBitmap(rotated, targetW, targetH, true).also {
                if (it != rotated) rotated.recycle()
            }
        } else {
            rotated
        }

        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, VISION_JPEG_QUALITY, out)
        val finalW = scaled.width
        val finalH = scaled.height
        scaled.recycle()
        val bytes = out.toByteArray()
        val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
        return mapOf(
            "base64" to encoded,
            "mimeType" to "image/jpeg",
            "width" to finalW,
            "height" to finalH,
            "byteSize" to bytes.size,
            "source" to source,
        )
    }

    private fun applyExifOrientationIfNeeded(uri: Uri, bitmap: Bitmap): Bitmap {
        val orientation = try {
            contentResolver.openInputStream(uri)?.use { input ->
                ExifInterface(input).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
        val degrees = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        if (degrees == 0f) return bitmap
        val matrix = Matrix().apply { postRotate(degrees) }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true).also {
            if (it != bitmap) bitmap.recycle()
        }
    }

    private fun ensureCalendarPermissions(
        writeRequired: Boolean,
        result: MethodChannel.Result,
        onGranted: () -> Unit,
    ) {
        val readOk = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.READ_CALENDAR,
        ) == PackageManager.PERMISSION_GRANTED
        val writeOk = !writeRequired || ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.WRITE_CALENDAR,
        ) == PackageManager.PERMISSION_GRANTED

        if (readOk && writeOk) {
            onGranted()
            return
        }
        if (pendingCalendarResult != null) {
            result.error("CALENDAR_BUSY", "Já existe uma solicitação de agenda em andamento.", null)
            return
        }
        pendingCalendarResult = result
        pendingCalendarOperation = {
            val writeNowOk = !writeRequired || ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.WRITE_CALENDAR,
            ) == PackageManager.PERMISSION_GRANTED
            if (writeNowOk) {
                onGranted()
            } else {
                result.error("CALENDAR_PERMISSION_DENIED", "Permissão de escrita na Agenda negada.", null)
            }
        }
        ActivityCompat.requestPermissions(
            this,
            arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR),
            CALENDAR_PERM_REQUEST_CODE,
        )
    }

    private fun queryCalendarEvents(
        startMs: Long,
        endMs: Long,
        limit: Int,
        result: MethodChannel.Result,
    ) {
        try {
            val projection = arrayOf(
                CalendarContract.Instances.EVENT_ID,
                CalendarContract.Instances.TITLE,
                CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.END,
                CalendarContract.Instances.ALL_DAY,
                CalendarContract.Instances.EVENT_LOCATION,
                CalendarContract.Instances.CALENDAR_DISPLAY_NAME,
                CalendarContract.Instances.DESCRIPTION,
            )
            val items = mutableListOf<Map<String, Any?>>()
            CalendarContract.Instances.query(
                contentResolver,
                projection,
                startMs,
                endMs,
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(CalendarContract.Instances.EVENT_ID)
                val titleIdx = cursor.getColumnIndex(CalendarContract.Instances.TITLE)
                val beginIdx = cursor.getColumnIndex(CalendarContract.Instances.BEGIN)
                val endIdx = cursor.getColumnIndex(CalendarContract.Instances.END)
                val allDayIdx = cursor.getColumnIndex(CalendarContract.Instances.ALL_DAY)
                val locIdx = cursor.getColumnIndex(CalendarContract.Instances.EVENT_LOCATION)
                val calIdx = cursor.getColumnIndex(CalendarContract.Instances.CALENDAR_DISPLAY_NAME)
                val descIdx = cursor.getColumnIndex(CalendarContract.Instances.DESCRIPTION)

                while (cursor.moveToNext()) {
                    val title = if (titleIdx >= 0) cursor.getString(titleIdx) ?: "" else ""
                    if (title.isBlank()) continue
                    val begin = if (beginIdx >= 0) cursor.getLong(beginIdx) else startMs
                    val end = if (endIdx >= 0) cursor.getLong(endIdx) else begin
                    items.add(
                        mapOf(
                            "id" to (if (idIdx >= 0) cursor.getLong(idIdx).toString() else ""),
                            "title" to title.trim(),
                            "startMs" to begin,
                            "endMs" to end,
                            "allDay" to (if (allDayIdx >= 0) cursor.getInt(allDayIdx) == 1 else false),
                            "location" to (if (locIdx >= 0) cursor.getString(locIdx) ?: "" else ""),
                            "calendarName" to (if (calIdx >= 0) cursor.getString(calIdx) ?: "" else ""),
                            "description" to (if (descIdx >= 0) cursor.getString(descIdx) ?: "" else ""),
                        ),
                    )
                }
            }
            val sorted = items.sortedBy { (it["startMs"] as? Long) ?: 0L }.take(limit)
            result.success(sorted)
        } catch (e: Exception) {
            result.error("CALENDAR_READ_ERROR", e.message ?: "Falha ao ler eventos da Agenda.", null)
        }
    }

    private fun findPrimaryWritableCalendar(): Pair<Long, String>? {
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
            CalendarContract.Calendars.VISIBLE,
            CalendarContract.Calendars.IS_PRIMARY,
        )
        var fallback: Pair<Long, String>? = null
        contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            projection,
            null,
            null,
            null,
        )?.use { cursor ->
            val idIdx = cursor.getColumnIndex(CalendarContract.Calendars._ID)
            val nameIdx = cursor.getColumnIndex(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME)
            val accessIdx = cursor.getColumnIndex(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL)
            val visibleIdx = cursor.getColumnIndex(CalendarContract.Calendars.VISIBLE)
            val primaryIdx = cursor.getColumnIndex(CalendarContract.Calendars.IS_PRIMARY)

            while (cursor.moveToNext()) {
                val id = if (idIdx >= 0) cursor.getLong(idIdx) else continue
                val access = if (accessIdx >= 0) cursor.getInt(accessIdx) else 0
                if (access < CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR) continue
                val visible = if (visibleIdx >= 0) cursor.getInt(visibleIdx) == 1 else true
                val primary = if (primaryIdx >= 0) cursor.getInt(primaryIdx) == 1 else false
                val name = (if (nameIdx >= 0) cursor.getString(nameIdx) else null) ?: "Agenda"
                val pair = Pair(id, name)
                if (visible && primary) return pair
                if (fallback == null && visible) {
                    fallback = pair
                } else if (fallback == null) {
                    fallback = pair
                }
            }
        }
        return fallback
    }

    private fun insertOrOpenCalendarEvent(
        title: String,
        startMs: Long,
        endMs: Long,
        description: String,
        location: String,
        allDay: Boolean,
        result: MethodChannel.Result,
    ) {
        try {
            val writable = findPrimaryWritableCalendar()
            if (writable != null) {
                val values = ContentValues().apply {
                    put(CalendarContract.Events.DTSTART, startMs)
                    put(CalendarContract.Events.DTEND, if (endMs > startMs) endMs else startMs + 3_600_000L)
                    put(CalendarContract.Events.TITLE, title)
                    if (description.isNotBlank()) {
                        put(CalendarContract.Events.DESCRIPTION, description)
                    }
                    if (location.isNotBlank()) {
                        put(CalendarContract.Events.EVENT_LOCATION, location)
                    }
                    put(CalendarContract.Events.CALENDAR_ID, writable.first)
                    put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
                    put(CalendarContract.Events.ALL_DAY, if (allDay) 1 else 0)
                }
                val uri = contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
                if (uri != null) {
                    val eventId = ContentUris.parseId(uri)
                    result.success(
                        mapOf(
                            "created" to true,
                            "mode" to "direct",
                            "eventId" to eventId.toString(),
                            "calendarName" to writable.second,
                            "title" to title,
                        ),
                    )
                    return
                }
            }

            val intent = Intent(Intent.ACTION_INSERT).apply {
                data = CalendarContract.Events.CONTENT_URI
                putExtra(CalendarContract.Events.TITLE, title)
                putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMs)
                putExtra(CalendarContract.EXTRA_EVENT_END_TIME, if (endMs > startMs) endMs else startMs + 3_600_000L)
                putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, allDay)
                if (description.isNotBlank()) {
                    putExtra(CalendarContract.Events.DESCRIPTION, description)
                }
                if (location.isNotBlank()) {
                    putExtra(CalendarContract.Events.EVENT_LOCATION, location)
                }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
            result.success(
                mapOf(
                    "created" to true,
                    "mode" to "intent",
                    "eventId" to "",
                    "calendarName" to "App de Agenda",
                    "title" to title,
                ),
            )
        } catch (e: Exception) {
            result.error("CALENDAR_WRITE_ERROR", e.message ?: "Falha ao criar evento na Agenda.", null)
        }
    }

    private fun deleteCalendarEventByIdOrTitle(
        eventId: String,
        title: String,
        result: MethodChannel.Result,
    ) {
        try {
            val numericId = eventId.toLongOrNull()
            if (numericId != null && numericId > 0) {
                val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, numericId)
                val deletedRows = contentResolver.delete(uri, null, null)
                result.success(
                    mapOf(
                        "deleted" to (deletedRows > 0),
                        "deletedCount" to deletedRows,
                        "eventId" to numericId.toString(),
                        "title" to title,
                    ),
                )
                return
            }

            val queryTitle = title.ifEmpty { eventId }.trim()
            var targetId: Long? = null
            var matchedTitle = queryTitle
            contentResolver.query(
                CalendarContract.Events.CONTENT_URI,
                arrayOf(
                    CalendarContract.Events._ID,
                    CalendarContract.Events.TITLE,
                    CalendarContract.Events.DTSTART,
                ),
                "${CalendarContract.Events.DELETED} = 0 AND ${CalendarContract.Events.TITLE} LIKE ?",
                arrayOf("%$queryTitle%"),
                "${CalendarContract.Events.DTSTART} ASC",
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    targetId = cursor.getLong(0)
                    matchedTitle = cursor.getString(1) ?: queryTitle
                }
            }

            if (targetId == null) {
                result.success(
                    mapOf(
                        "deleted" to false,
                        "deletedCount" to 0,
                        "eventId" to "",
                        "title" to queryTitle,
                    ),
                )
                return
            }

            val deleteUri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, targetId!!)
            val deletedRows = contentResolver.delete(deleteUri, null, null)
            result.success(
                mapOf(
                    "deleted" to (deletedRows > 0),
                    "deletedCount" to deletedRows,
                    "eventId" to targetId.toString(),
                    "title" to matchedTitle,
                ),
            )
        } catch (e: Exception) {
            result.error("CALENDAR_DELETE_ERROR", e.message ?: "Falha ao remover evento da Agenda.", null)
        }
    }

    private fun copySafUrisToBatchCache(uris: List<Uri>): List<String> {
        if (uris.isEmpty()) return emptyList()
        val batchDir = File(cacheDir, "saf_batch_${System.currentTimeMillis()}").apply {
            mkdirs()
        }
        val out = mutableListOf<String>()
        for ((idx, uri) in uris.withIndex()) {
            try {
                var displayName = "doc_${idx + 1}"
                contentResolver.query(
                    uri,
                    arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val raw = cursor.getString(0)?.trim()
                        if (!raw.isNullOrEmpty()) {
                            displayName = raw.replace(Regex("[\\\\/:*?\"<>|]"), "_")
                        }
                    }
                }
                val target = File(batchDir, displayName)
                contentResolver.openInputStream(uri)?.use { input ->
                    target.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                if (target.exists()) {
                    out.add(target.absolutePath)
                }
            } catch (_: Exception) {
                // Ignora item inacessível e continua o lote.
            }
        }
        return out
    }

    private fun scheduleLocalReminderAlarm(
        reminderId: Int,
        title: String,
        triggerAtMs: Long,
    ): Boolean = ReminderAlarmReceiver.scheduleAlarm(this, reminderId, title, triggerAtMs)

    private fun cancelLocalReminderAlarm(reminderId: Int): Boolean =
        ReminderAlarmReceiver.cancelAlarm(this, reminderId)

    private fun scheduleLocalWorkflowAlarm(
        flowId: Int,
        name: String,
        triggerAtMs: Long,
        intervalMinutes: Int,
    ): Boolean = WorkflowAlarmReceiver.scheduleAlarm(this, flowId, name, triggerAtMs, intervalMinutes)

    private fun cancelLocalWorkflowAlarm(flowId: Int): Boolean =
        WorkflowAlarmReceiver.cancelAlarm(this, flowId)

    private fun readInstalledPackageInfo(targetPkg: String): Map<String, Any?> {
        return try {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.getPackageInfo(
                    targetPkg,
                    PackageManager.PackageInfoFlags.of(0L),
                )
            } else {
                @Suppress("DEPRECATION")
                packageManager.getPackageInfo(targetPkg, 0)
            }
            val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
            val targetSig = readPackageSigningSha256(targetPkg)
            val coreSig = readPackageSigningSha256(packageName)
            mapOf(
                "installed" to true,
                "packageName" to targetPkg,
                "versionName" to (info.versionName ?: ""),
                "versionCode" to versionCode,
                "signingSha256" to targetSig,
                "sameSignatureAsCore" to (targetSig != null && coreSig != null && targetSig == coreSig),
            )
        } catch (_: Throwable) {
            mapOf(
                "installed" to false,
                "packageName" to targetPkg,
            )
        }
    }

    private fun readPackageSigningSha256(targetPkg: String): String? {
        return try {
            val bytes: ByteArray? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    packageManager.getPackageInfo(
                        targetPkg,
                        PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
                    )
                } else {
                    @Suppress("DEPRECATION")
                    packageManager.getPackageInfo(targetPkg, PackageManager.GET_SIGNING_CERTIFICATES)
                }
                val signingInfo = pkgInfo.signingInfo
                val sigs = if (signingInfo?.hasMultipleSigners() == true) {
                    signingInfo.apkContentsSigners
                } else {
                    signingInfo?.signingCertificateHistory ?: signingInfo?.apkContentsSigners
                }
                sigs?.firstOrNull()?.toByteArray()
            } else {
                @Suppress("DEPRECATION")
                val pkgInfo = packageManager.getPackageInfo(targetPkg, PackageManager.GET_SIGNATURES)
                @Suppress("DEPRECATION")
                pkgInfo.signatures?.firstOrNull()?.toByteArray()
            }
            if (bytes == null) return null
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            digest.joinToString("") { "%02x".format(it) }
        } catch (_: Throwable) {
            null
        }
    }

    private fun launchExternalPackage(targetPkg: String): Boolean {
        return try {
            val launchIntent = packageManager.getLaunchIntentForPackage(targetPkg) ?: return false
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(launchIntent)
            true
        } catch (_: Throwable) {
            false
        }
    }
}
