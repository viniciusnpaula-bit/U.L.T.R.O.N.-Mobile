package com.viniciusnpaula.ultron_vault

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import io.flutter.embedding.android.FlutterFragmentActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel

class MainActivity : FlutterFragmentActivity() {
    companion object {
        private const val CHANNEL = "com.viniciusnpaula.ultron_vault/native"
        private const val REQUEST_PICK_MEDIA = 4401
    }

    private lateinit var keystoreManager: VaultKeystoreManager
    private lateinit var dbManager: VaultDatabaseManager
    private lateinit var clipboardManager: VaultClipboardManager
    private lateinit var soundEngine: VaultSoundEngine
    private lateinit var mediaStore: VaultMediaStore
    private lateinit var biometricHelper: VaultBiometricHelper

    private var methodChannel: MethodChannel? = null
    private var launchConfig: VaultLaunchConfig = VaultIntentContract.defaultConfig()
    private var pendingPickResult: MethodChannel.Result? = null
    private var pendingPickSpaceId: String? = null

    @Volatile
    private var isBiometricInFlight: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enforceFlagSecure()
        super.onCreate(savedInstanceState)
        keystoreManager = VaultKeystoreManager(filesDir)
        dbManager = VaultDatabaseManager(this, keystoreManager)
        clipboardManager = VaultClipboardManager(AndroidClipboardSink(this))
        soundEngine = VaultSoundEngine(this)
        mediaStore = VaultMediaStore(this, keystoreManager)
        biometricHelper = VaultBiometricHelper(this)
        updateLaunchConfigFromIntent(intent)
    }

    override fun onResume() {
        enforceFlagSecure()
        super.onResume()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        updateLaunchConfigFromIntent(intent)
        methodChannel?.invokeMethod("onLaunchConfigUpdated", launchConfigToMap())
    }

    override fun onPause() {
        if (!isBiometricInFlight) {
            lockAndNotifyFlutter(playLockSfx = dbManager.unlockMode != VaultUnlockMode.LOCKED)
        }
        super.onPause()
    }

    override fun onStop() {
        if (!isBiometricInFlight) {
            lockAndNotifyFlutter(playLockSfx = false)
        }
        super.onStop()
    }

    override fun onDestroy() {
        dbManager.lockAndWipeRam()
        soundEngine.release()
        super.onDestroy()
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        enforceFlagSecure()
        val channel = MethodChannel(flutterEngine.dartExecutor.binaryMessenger, CHANNEL)
        methodChannel = channel
        channel.setMethodCallHandler { call, result ->
            handleMethodCall(call, result)
        }
    }

    private fun enforceFlagSecure() {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    private fun updateLaunchConfigFromIntent(intent: Intent?) {
        val callerPkg = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            launchedFromPackage ?: callingPackage
        } else {
            callingPackage
        }
        launchConfig = VaultIntentContract.validateIntent(
            context = this,
            intent = intent,
            callerPackage = callerPkg,
        )
    }

    private fun launchConfigToMap(): Map<String, Any?> = mapOf(
        "launchedFromCore" to launchConfig.launchedFromCore,
        "intentTrusted" to launchConfig.intentTrusted,
        "primaryHex" to launchConfig.primaryHex,
        "sfxBank" to launchConfig.sfxBank,
        "discreetMode" to launchConfig.discreetMode,
    )

    private fun lockAndNotifyFlutter(playLockSfx: Boolean) {
        val wasUnlocked = dbManager.unlockMode != VaultUnlockMode.LOCKED
        dbManager.lockAndWipeRam()
        if (playLockSfx && wasUnlocked) {
            soundEngine.play(
                VaultSfxEvent.VAULT_LOCK,
                launchConfig.sfxBank,
                launchConfig.discreetMode,
            )
        }
        runOnUiThread {
            methodChannel?.invokeMethod("onVaultLocked", null)
        }
    }

    private fun handleMethodCall(call: MethodCall, result: MethodChannel.Result) {
        try {
            when (call.method) {
                "getLaunchConfig" -> result.success(launchConfigToMap())
                "getBootState" -> {
                    val boot = dbManager.readBootState()
                    result.success(
                        mapOf(
                            "pinConfigured" to boot.pinConfigured,
                            "duressConfigured" to boot.duressConfigured,
                            "biometricEnabled" to boot.biometricEnabled,
                            "camouflageEnabled" to boot.camouflageEnabled,
                            "camouflageCode" to boot.camouflageCode,
                        ),
                    )
                }
                "setupPins" -> {
                    val primaryPin = call.argument<String>("primaryPin").orEmpty()
                    val duressPin = call.argument<String>("duressPin")
                    val bio = call.argument<Boolean>("biometricEnabled") ?: false
                    val camo = call.argument<Boolean>("camouflageEnabled") ?: false
                    val camoCode = call.argument<String>("camouflageCode")
                    val boot = dbManager.setupPins(primaryPin, duressPin, bio, camo, camoCode)
                    CamouflageAliasManager.setCamouflageEnabled(this, boot.camouflageEnabled)
                    soundEngine.play(
                        VaultSfxEvent.VAULT_UNLOCK,
                        launchConfig.sfxBank,
                        launchConfig.discreetMode,
                    )
                    result.success(
                        mapOf(
                            "pinConfigured" to boot.pinConfigured,
                            "duressConfigured" to boot.duressConfigured,
                            "biometricEnabled" to boot.biometricEnabled,
                            "camouflageEnabled" to boot.camouflageEnabled,
                            "camouflageCode" to boot.camouflageCode,
                        ),
                    )
                }
                "verifyPin" -> {
                    val pin = call.argument<String>("pin").orEmpty()
                    val verifyResult = dbManager.verifyAndUnlockPin(pin)
                    val status = verifyResult["status"]
                    if (status == "PRIMARY" || status == "DURESS") {
                        soundEngine.play(
                            VaultSfxEvent.VAULT_UNLOCK,
                            launchConfig.sfxBank,
                            launchConfig.discreetMode,
                        )
                    }
                    result.success(verifyResult)
                }
                "canUseBiometric" -> result.success(biometricHelper.canAuthenticate())
                "authenticateBiometric" -> {
                    biometricHelper.authenticate(
                        onStart = { isBiometricInFlight = true },
                        onFinish = { success, error ->
                            isBiometricInFlight = false
                            if (success && dbManager.unlockWithBiometric()) {
                                soundEngine.play(
                                    VaultSfxEvent.VAULT_UNLOCK,
                                    launchConfig.sfxBank,
                                    launchConfig.discreetMode,
                                )
                                result.success(mapOf("authenticated" to true))
                            } else {
                                result.success(mapOf("authenticated" to false, "error" to error))
                            }
                        },
                    )
                }
                "updateSecuritySettings" -> {
                    val bio = call.argument<Boolean>("biometricEnabled")
                    val camo = call.argument<Boolean>("camouflageEnabled")
                    val camoCode = call.argument<String>("camouflageCode")
                    dbManager.updateSecuritySettings(bio, camo, camoCode)
                    if (camo != null) {
                        CamouflageAliasManager.setCamouflageEnabled(this, camo)
                    }
                    result.success(true)
                }
                "lockAndWipe" -> {
                    val exitToCore = call.argument<Boolean>("exitToCore") ?: false
                    val wiped = dbManager.lockAndWipeRam()
                    soundEngine.play(
                        VaultSfxEvent.VAULT_LOCK,
                        launchConfig.sfxBank,
                        launchConfig.discreetMode,
                    )
                    result.success(wiped)
                    if (exitToCore) {
                        runOnUiThread {
                            if (launchConfig.launchedFromCore) {
                                finish()
                            } else {
                                moveTaskToBack(true)
                            }
                        }
                    }
                }
                "copySecure" -> {
                    val secret = call.argument<String>("secret").orEmpty()
                    val delayMs = clipboardManager.copySecret(secret) {
                        runOnUiThread {
                            methodChannel?.invokeMethod("onClipboardWiped", null)
                        }
                    }
                    soundEngine.play(
                        VaultSfxEvent.CLIPBOARD_SECURE_COPY,
                        launchConfig.sfxBank,
                        launchConfig.discreetMode,
                    )
                    result.success(delayMs)
                }
                "wipeClipboardNow" -> {
                    clipboardManager.wipeNow()
                    result.success(true)
                }
                "playSfx" -> {
                    val eventId = call.argument<String>("event")
                    val event = VaultSfxEvent.fromId(eventId)
                    val played = if (event != null) {
                        soundEngine.play(event, launchConfig.sfxBank, launchConfig.discreetMode)
                    } else {
                        false
                    }
                    result.success(played)
                }
                // Compartment 1: Dossiês
                "listDossiers" -> result.success(dbManager.listDossiers())
                "upsertDossier" -> result.success(
                    dbManager.upsertDossier(
                        id = call.argument("id"),
                        title = call.argument<String>("title").orEmpty(),
                        body = call.argument<String>("body").orEmpty(),
                        checklistJson = call.argument<String>("checklistJson") ?: "[]",
                        attachmentIdsJson = call.argument<String>("attachmentIdsJson") ?: "[]",
                        spaceId = call.argument("spaceId"),
                    ),
                )
                "deleteDossier" -> {
                    dbManager.deleteDossier(call.argument<String>("id").orEmpty())
                    result.success(true)
                }
                // Compartment 2: Chaves e Credenciais
                "listCredentials" -> result.success(dbManager.listCredentials())
                "upsertCredential" -> result.success(
                    dbManager.upsertCredential(
                        id = call.argument("id"),
                        label = call.argument<String>("label").orEmpty(),
                        service = call.argument<String>("service").orEmpty(),
                        username = call.argument<String>("username").orEmpty(),
                        secret = call.argument<String>("secret").orEmpty(),
                        notes = call.argument<String>("notes").orEmpty(),
                        spaceId = call.argument("spaceId"),
                    ),
                )
                "deleteCredential" -> {
                    dbManager.deleteCredential(call.argument<String>("id").orEmpty())
                    result.success(true)
                }
                // Compartment 3: Documentos e Mídia
                "listDocuments" -> result.success(dbManager.listDocuments())
                "pickAndImportMedia" -> {
                    if (pendingPickResult != null) {
                        result.error("PICK_IN_PROGRESS", "Seleção já em andamento.", null)
                        return
                    }
                    pendingPickResult = result
                    pendingPickSpaceId = call.argument("spaceId")
                    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                        putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "application/pdf"))
                    }
                    @Suppress("DEPRECATION")
                    startActivityForResult(intent, REQUEST_PICK_MEDIA)
                }
                "readDocumentBytes" -> {
                    val id = call.argument<String>("id").orEmpty()
                    val pageIndex = call.argument<Int>("pageIndex") ?: 0
                    val fileName = dbManager.findDocumentFileName(id)
                        ?: throw IllegalArgumentException("Documento não encontrado.")
                    val docs = dbManager.listDocuments()
                    val mime = docs.firstOrNull { it["id"] == id }?.get("mimeType") as? String ?: ""
                    val bytes = if (mime == "application/pdf") {
                        mediaStore.renderPdfPagePng(fileName, pageIndex)
                    } else {
                        mediaStore.readImageBytes(fileName)
                    }
                    try {
                        result.success(bytes)
                    } finally {
                        VaultRamWiper.zeroize(bytes)
                    }
                }
                "deleteDocument" -> {
                    val id = call.argument<String>("id").orEmpty()
                    val fileName = dbManager.deleteDocument(id)
                    if (fileName != null) {
                        mediaStore.deleteMediaFile(fileName)
                    }
                    result.success(true)
                }
                // Compartment 4: Espaços Customizáveis
                "listCustomSpaces" -> result.success(dbManager.listCustomSpaces())
                "upsertCustomSpace" -> result.success(
                    dbManager.upsertCustomSpace(
                        id = call.argument("id"),
                        name = call.argument<String>("name").orEmpty(),
                        shortCode = call.argument<String>("shortCode").orEmpty(),
                        monogramShape = call.argument<String>("monogramShape") ?: "hexagon",
                    ),
                )
                "deleteCustomSpace" -> {
                    dbManager.deleteCustomSpace(call.argument<String>("id").orEmpty())
                    result.success(true)
                }
                else -> result.notImplemented()
            }
        } catch (e: Throwable) {
            result.error("VAULT_ERROR", e.message ?: "Erro interno do cofre", null)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_PICK_MEDIA) {
            val pending = pendingPickResult
            val spaceId = pendingPickSpaceId
            pendingPickResult = null
            pendingPickSpaceId = null
            if (pending == null) return
            if (resultCode != Activity.RESULT_OK || data?.data == null) {
                pending.success(null)
                return
            }
            try {
                val imported = mediaStore.importFromUri(data.data!!)
                val record = dbManager.insertDocumentRecord(
                    id = imported.id,
                    title = imported.title,
                    mimeType = imported.mimeType,
                    fileName = imported.encryptedFileName,
                    sizeBytes = imported.sizeBytes,
                    pageCount = imported.pageCount,
                    spaceId = spaceId,
                )
                pending.success(record)
            } catch (e: Throwable) {
                pending.error("MEDIA_IMPORT_ERROR", e.message, null)
            }
        }
    }
}
