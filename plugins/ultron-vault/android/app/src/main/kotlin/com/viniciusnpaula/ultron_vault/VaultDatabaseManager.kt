package com.viniciusnpaula.ultron_vault

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.io.File
import java.util.UUID

enum class VaultUnlockMode(val compartment: String?) {
    LOCKED(null),
    PRIMARY("primary"),
    DURESS("duress"),
}

enum class PinVerifyResult {
    PRIMARY,
    DURESS,
    DENIED,
}

data class VaultBootState(
    val pinConfigured: Boolean,
    val duressConfigured: Boolean,
    val biometricEnabled: Boolean,
    val camouflageEnabled: Boolean,
    val camouflageCode: String,
)

/**
 * Pure PIN & Camouflage code policy evaluator (JVM unit-testable without native JNI).
 */
object VaultAuthPolicy {
    const val DEFAULT_CAMOUFLAGE_CODE = "133700"
    const val MIN_FAILURES_BEFORE_LOCKOUT = 5

    fun validatePrimaryAndDuress(primaryPin: String, duressPin: String?) {
        require(VaultPinHasher.isValidPinFormat(primaryPin)) {
            "PIN primário deve ter de 4 a 8 dígitos."
        }
        if (!duressPin.isNullOrEmpty()) {
            require(VaultPinHasher.isValidPinFormat(duressPin)) {
                "PIN de coação deve ter de 4 a 8 dígitos."
            }
            require(duressPin != primaryPin) {
                "PIN de coação não pode ser igual ao PIN primário."
            }
        }
    }

    fun evaluatePins(
        candidatePin: String,
        primarySalt: String?,
        primaryHash: String?,
        duressSalt: String?,
        duressHash: String?,
    ): PinVerifyResult {
        if (!VaultPinHasher.isValidPinFormat(candidatePin)) {
            return PinVerifyResult.DENIED
        }
        if (!primarySalt.isNullOrEmpty() && !primaryHash.isNullOrEmpty()) {
            if (VaultPinHasher.verifyPin(candidatePin, primarySalt, primaryHash)) {
                return PinVerifyResult.PRIMARY
            }
        }
        if (!duressSalt.isNullOrEmpty() && !duressHash.isNullOrEmpty()) {
            if (VaultPinHasher.verifyPin(candidatePin, duressSalt, duressHash)) {
                return PinVerifyResult.DURESS
            }
        }
        return PinVerifyResult.DENIED
    }

    fun lockoutDelayMs(consecutiveFailures: Int): Long {
        if (consecutiveFailures <= MIN_FAILURES_BEFORE_LOCKOUT) return 0L
        val exp = (consecutiveFailures - MIN_FAILURES_BEFORE_LOCKOUT - 1).coerceIn(0, 5)
        val seconds = 30L * (1L shl exp)
        return seconds.coerceAtMost(900L) * 1000L
    }
}

/**
 * Air-gapped SQLCipher AES-256 storage manager residing strictly in `Context.filesDir`.
 * Closes the SQLCipher handle and wipes tracked RAM buffers on lock/pause/stop.
 */
class VaultDatabaseManager(
    context: Context,
    private val keystoreManager: VaultKeystoreManager = VaultKeystoreManager(context.filesDir),
) {
    companion object {
        private const val DB_DIR = "vault_store"
        private const val DB_FILE = "ultron_vault.db"

        private const val META_PRIMARY_SALT = "primary_pin_salt"
        private const val META_PRIMARY_HASH = "primary_pin_hash"
        private const val META_DURESS_SALT = "duress_pin_salt"
        private const val META_DURESS_HASH = "duress_pin_hash"
        private const val META_BIOMETRIC_ENABLED = "biometric_enabled"
        private const val META_CAMOUFLAGE_ENABLED = "camouflage_enabled"
        private const val META_CAMOUFLAGE_CODE = "camouflage_code"

        @Volatile
        private var nativeLoaded = false

        @Synchronized
        private fun ensureSqlCipherLoaded() {
            if (!nativeLoaded) {
                System.loadLibrary("sqlcipher")
                nativeLoaded = true
            }
        }
    }

    private val dbFile: File = File(File(context.filesDir, DB_DIR), DB_FILE)

    @Volatile
    private var openDb: SQLiteDatabase? = null

    @Volatile
    var unlockMode: VaultUnlockMode = VaultUnlockMode.LOCKED
        private set

    private var consecutiveFailures: Int = 0
    private var lockedUntilEpochMs: Long = 0L

    @Synchronized
    private fun openSqlCipher(): SQLiteDatabase {
        openDb?.let { if (it.isOpen) return it }
        ensureSqlCipherLoaded()
        dbFile.parentFile?.mkdirs()
        val keyBytes = keystoreManager.getOrCreateMasterKey()
        return try {
            val db = SQLiteDatabase.openOrCreateDatabase(dbFile, keyBytes, null, null)
            db.rawExecSQL("PRAGMA cipher_memory_security = ON;")
            db.rawExecSQL("PRAGMA foreign_keys = ON;")
            ensureSchema(db)
            openDb = db
            db
        } finally {
            VaultRamWiper.zeroize(keyBytes)
        }
    }

    private fun ensureSchema(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS vault_meta (
                key TEXT PRIMARY KEY,
                value TEXT NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS custom_spaces (
                id TEXT PRIMARY KEY,
                compartment TEXT NOT NULL,
                name TEXT NOT NULL,
                short_code TEXT NOT NULL,
                monogram_shape TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS dossiers (
                id TEXT PRIMARY KEY,
                compartment TEXT NOT NULL,
                title TEXT NOT NULL,
                body TEXT NOT NULL,
                checklist_json TEXT NOT NULL,
                attachment_ids_json TEXT NOT NULL,
                space_id TEXT,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS credentials (
                id TEXT PRIMARY KEY,
                compartment TEXT NOT NULL,
                label TEXT NOT NULL,
                service TEXT NOT NULL,
                username TEXT NOT NULL,
                secret TEXT NOT NULL,
                notes TEXT NOT NULL,
                space_id TEXT,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS documents (
                id TEXT PRIMARY KEY,
                compartment TEXT NOT NULL,
                title TEXT NOT NULL,
                mime_type TEXT NOT NULL,
                file_name TEXT NOT NULL,
                size_bytes INTEGER NOT NULL,
                page_count INTEGER NOT NULL,
                space_id TEXT,
                created_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
    }

    @Synchronized
    fun lockAndWipeRam(): Int {
        unlockMode = VaultUnlockMode.LOCKED
        try {
            openDb?.let {
                if (it.isOpen) {
                    it.close()
                }
            }
        } catch (_: Throwable) {
        } finally {
            openDb = null
        }
        return VaultRamWiper.wipeAllTracked()
    }

    @Synchronized
    fun readBootState(): VaultBootState {
        val wasLocked = unlockMode == VaultUnlockMode.LOCKED
        val db = openSqlCipher()
        return try {
            val primaryHash = readMeta(db, META_PRIMARY_HASH)
            val duressHash = readMeta(db, META_DURESS_HASH)
            val bio = readMeta(db, META_BIOMETRIC_ENABLED) == "true"
            val camo = readMeta(db, META_CAMOUFLAGE_ENABLED) == "true"
            val camoCode = readMeta(db, META_CAMOUFLAGE_CODE) ?: VaultAuthPolicy.DEFAULT_CAMOUFLAGE_CODE
            VaultBootState(
                pinConfigured = !primaryHash.isNullOrEmpty(),
                duressConfigured = !duressHash.isNullOrEmpty(),
                biometricEnabled = bio,
                camouflageEnabled = camo,
                camouflageCode = camoCode,
            )
        } finally {
            if (wasLocked) {
                lockAndWipeRam()
            }
        }
    }

    @Synchronized
    fun setupPins(
        primaryPin: String,
        duressPin: String?,
        biometricEnabled: Boolean,
        camouflageEnabled: Boolean,
        camouflageCode: String?,
    ): VaultBootState {
        VaultAuthPolicy.validatePrimaryAndDuress(primaryPin, duressPin)
        val db = openSqlCipher()
        val pSalt = VaultPinHasher.generateSaltHex()
        val pHash = VaultPinHasher.deriveHashHex(primaryPin, pSalt)
        writeMeta(db, META_PRIMARY_SALT, pSalt)
        writeMeta(db, META_PRIMARY_HASH, pHash)

        if (!duressPin.isNullOrEmpty()) {
            val dSalt = VaultPinHasher.generateSaltHex()
            val dHash = VaultPinHasher.deriveHashHex(duressPin, dSalt)
            writeMeta(db, META_DURESS_SALT, dSalt)
            writeMeta(db, META_DURESS_HASH, dHash)
            seedDecoyIfEmpty(db)
        } else {
            db.delete("vault_meta", "key IN (?, ?)", arrayOf(META_DURESS_SALT, META_DURESS_HASH))
        }

        writeMeta(db, META_BIOMETRIC_ENABLED, biometricEnabled.toString())
        writeMeta(db, META_CAMOUFLAGE_ENABLED, camouflageEnabled.toString())
        val normalizedCode = camouflageCode?.trim()?.takeIf { it.isNotEmpty() }
            ?: VaultAuthPolicy.DEFAULT_CAMOUFLAGE_CODE
        writeMeta(db, META_CAMOUFLAGE_CODE, normalizedCode)

        unlockMode = VaultUnlockMode.PRIMARY
        consecutiveFailures = 0
        lockedUntilEpochMs = 0L
        return readBootState()
    }

    @Synchronized
    fun verifyAndUnlockPin(candidatePin: String): Map<String, Any?> {
        val now = System.currentTimeMillis()
        if (now < lockedUntilEpochMs) {
            return mapOf(
                "status" to "LOCKED_OUT",
                "retryAfterMs" to (lockedUntilEpochMs - now),
            )
        }

        val db = openSqlCipher()
        val result = VaultAuthPolicy.evaluatePins(
            candidatePin = candidatePin,
            primarySalt = readMeta(db, META_PRIMARY_SALT),
            primaryHash = readMeta(db, META_PRIMARY_HASH),
            duressSalt = readMeta(db, META_DURESS_SALT),
            duressHash = readMeta(db, META_DURESS_HASH),
        )
        return when (result) {
            PinVerifyResult.PRIMARY -> {
                consecutiveFailures = 0
                lockedUntilEpochMs = 0L
                unlockMode = VaultUnlockMode.PRIMARY
                mapOf("status" to "PRIMARY", "compartment" to "primary")
            }
            PinVerifyResult.DURESS -> {
                consecutiveFailures = 0
                lockedUntilEpochMs = 0L
                seedDecoyIfEmpty(db)
                unlockMode = VaultUnlockMode.DURESS
                mapOf("status" to "DURESS", "compartment" to "duress")
            }
            PinVerifyResult.DENIED -> {
                consecutiveFailures++
                val delay = VaultAuthPolicy.lockoutDelayMs(consecutiveFailures)
                if (delay > 0L) {
                    lockedUntilEpochMs = now + delay
                }
                lockAndWipeRam()
                mapOf(
                    "status" to "DENIED",
                    "retryAfterMs" to delay,
                )
            }
        }
    }

    @Synchronized
    fun unlockWithBiometric(): Boolean {
        val boot = readBootState()
        if (!boot.pinConfigured || !boot.biometricEnabled) return false
        openSqlCipher()
        unlockMode = VaultUnlockMode.PRIMARY
        consecutiveFailures = 0
        lockedUntilEpochMs = 0L
        return true
    }

    @Synchronized
    fun updateSecuritySettings(
        biometricEnabled: Boolean? = null,
        camouflageEnabled: Boolean? = null,
        camouflageCode: String? = null,
    ) {
        val db = requireUnlockedPrimaryDb()
        if (biometricEnabled != null) {
            writeMeta(db, META_BIOMETRIC_ENABLED, biometricEnabled.toString())
        }
        if (camouflageEnabled != null) {
            writeMeta(db, META_CAMOUFLAGE_ENABLED, camouflageEnabled.toString())
        }
        if (!camouflageCode.isNullOrBlank()) {
            writeMeta(db, META_CAMOUFLAGE_CODE, camouflageCode.trim())
        }
    }

    private fun seedDecoyIfEmpty(db: SQLiteDatabase) {
        val count = queryCount(db, "dossiers", "duress")
        if (count == 0) {
            val cv = ContentValues().apply {
                put("id", "decoy-note-1")
                put("compartment", "duress")
                put("title", "Lista de Mercado")
                put("body", "Itens simples para reposição semanal offline.")
                put(
                    "checklist_json",
                    """[{"id":"c1","text":"Café em grãos","done":true},{"id":"c2","text":"Água mineral","done":false}]""",
                )
                put("attachment_ids_json", "[]")
                putNull("space_id")
                put("updated_at", System.currentTimeMillis())
            }
            db.insert("dossiers", null, cv)
        }
    }

    private fun queryCount(db: SQLiteDatabase, table: String, compartment: String): Int {
        val cursor: Cursor = db.rawQuery(
            "SELECT COUNT(*) FROM $table WHERE compartment = ?",
            arrayOf(compartment),
        )
        return cursor.use {
            if (it.moveToFirst()) it.getInt(0) else 0
        }
    }

    private fun requireUnlockedDb(): Pair<SQLiteDatabase, String> {
        val comp = unlockMode.compartment
            ?: throw SecurityException("Cofre trancado.")
        val db = openSqlCipher()
        return db to comp
    }

    private fun requireUnlockedPrimaryDb(): SQLiteDatabase {
        if (unlockMode != VaultUnlockMode.PRIMARY) {
            throw SecurityException("Ação requer sessão primária desbloqueada.")
        }
        return openSqlCipher()
    }

    private fun readMeta(db: SQLiteDatabase, key: String): String? {
        val cursor = db.rawQuery("SELECT value FROM vault_meta WHERE key = ?", arrayOf(key))
        return cursor.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }

    private fun writeMeta(db: SQLiteDatabase, key: String, value: String) {
        val cv = ContentValues().apply {
            put("key", key)
            put("value", value)
        }
        db.insertWithOnConflict("vault_meta", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    // ---- Compartment 1: Dossiês ----

    @Synchronized
    fun listDossiers(): List<Map<String, Any?>> {
        val (db, comp) = requireUnlockedDb()
        val cursor = db.rawQuery(
            "SELECT id, title, body, checklist_json, attachment_ids_json, space_id, updated_at " +
                "FROM dossiers WHERE compartment = ? ORDER BY updated_at DESC",
            arrayOf(comp),
        )
        val out = mutableListOf<Map<String, Any?>>()
        cursor.use {
            while (it.moveToNext()) {
                out.add(
                    mapOf(
                        "id" to it.getString(0),
                        "title" to it.getString(1),
                        "body" to it.getString(2),
                        "checklistJson" to it.getString(3),
                        "attachmentIdsJson" to it.getString(4),
                        "spaceId" to it.getString(5),
                        "updatedAt" to it.getLong(6),
                    ),
                )
            }
        }
        return out
    }

    @Synchronized
    fun upsertDossier(
        id: String?,
        title: String,
        body: String,
        checklistJson: String,
        attachmentIdsJson: String,
        spaceId: String?,
    ): Map<String, Any?> {
        val (db, comp) = requireUnlockedDb()
        val resolvedId = id?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val cv = ContentValues().apply {
            put("id", resolvedId)
            put("compartment", comp)
            put("title", title)
            put("body", body)
            put("checklist_json", checklistJson)
            put("attachment_ids_json", attachmentIdsJson)
            if (spaceId.isNullOrBlank()) putNull("space_id") else put("space_id", spaceId)
            put("updated_at", now)
        }
        db.insertWithOnConflict("dossiers", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        return mapOf(
            "id" to resolvedId,
            "title" to title,
            "body" to body,
            "checklistJson" to checklistJson,
            "attachmentIdsJson" to attachmentIdsJson,
            "spaceId" to spaceId,
            "updatedAt" to now,
        )
    }

    @Synchronized
    fun deleteDossier(id: String) {
        val (db, comp) = requireUnlockedDb()
        db.delete("dossiers", "id = ? AND compartment = ?", arrayOf(id, comp))
    }

    // ---- Compartment 2: Chaves e Credenciais ----

    @Synchronized
    fun listCredentials(): List<Map<String, Any?>> {
        val (db, comp) = requireUnlockedDb()
        val cursor = db.rawQuery(
            "SELECT id, label, service, username, secret, notes, space_id, updated_at " +
                "FROM credentials WHERE compartment = ? ORDER BY updated_at DESC",
            arrayOf(comp),
        )
        val out = mutableListOf<Map<String, Any?>>()
        cursor.use {
            while (it.moveToNext()) {
                out.add(
                    mapOf(
                        "id" to it.getString(0),
                        "label" to it.getString(1),
                        "service" to it.getString(2),
                        "username" to it.getString(3),
                        "secret" to it.getString(4),
                        "notes" to it.getString(5),
                        "spaceId" to it.getString(6),
                        "updatedAt" to it.getLong(7),
                    ),
                )
            }
        }
        return out
    }

    @Synchronized
    fun upsertCredential(
        id: String?,
        label: String,
        service: String,
        username: String,
        secret: String,
        notes: String,
        spaceId: String?,
    ): Map<String, Any?> {
        val (db, comp) = requireUnlockedDb()
        val resolvedId = id?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val cv = ContentValues().apply {
            put("id", resolvedId)
            put("compartment", comp)
            put("label", label)
            put("service", service)
            put("username", username)
            put("secret", secret)
            put("notes", notes)
            if (spaceId.isNullOrBlank()) putNull("space_id") else put("space_id", spaceId)
            put("updated_at", now)
        }
        db.insertWithOnConflict("credentials", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        return mapOf(
            "id" to resolvedId,
            "label" to label,
            "service" to service,
            "username" to username,
            "secret" to secret,
            "notes" to notes,
            "spaceId" to spaceId,
            "updatedAt" to now,
        )
    }

    @Synchronized
    fun deleteCredential(id: String) {
        val (db, comp) = requireUnlockedDb()
        db.delete("credentials", "id = ? AND compartment = ?", arrayOf(id, comp))
    }

    // ---- Compartment 3: Documentos e Mídia ----

    @Synchronized
    fun listDocuments(): List<Map<String, Any?>> {
        val (db, comp) = requireUnlockedDb()
        val cursor = db.rawQuery(
            "SELECT id, title, mime_type, file_name, size_bytes, page_count, space_id, created_at " +
                "FROM documents WHERE compartment = ? ORDER BY created_at DESC",
            arrayOf(comp),
        )
        val out = mutableListOf<Map<String, Any?>>()
        cursor.use {
            while (it.moveToNext()) {
                out.add(
                    mapOf(
                        "id" to it.getString(0),
                        "title" to it.getString(1),
                        "mimeType" to it.getString(2),
                        "fileName" to it.getString(3),
                        "sizeBytes" to it.getLong(4),
                        "pageCount" to it.getInt(5),
                        "spaceId" to it.getString(6),
                        "createdAt" to it.getLong(7),
                    ),
                )
            }
        }
        return out
    }

    @Synchronized
    fun insertDocumentRecord(
        id: String,
        title: String,
        mimeType: String,
        fileName: String,
        sizeBytes: Long,
        pageCount: Int,
        spaceId: String?,
    ): Map<String, Any?> {
        val (db, comp) = requireUnlockedDb()
        val now = System.currentTimeMillis()
        val cv = ContentValues().apply {
            put("id", id)
            put("compartment", comp)
            put("title", title)
            put("mime_type", mimeType)
            put("file_name", fileName)
            put("size_bytes", sizeBytes)
            put("page_count", pageCount)
            if (spaceId.isNullOrBlank()) putNull("space_id") else put("space_id", spaceId)
            put("created_at", now)
        }
        db.insertWithOnConflict("documents", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        return mapOf(
            "id" to id,
            "title" to title,
            "mimeType" to mimeType,
            "fileName" to fileName,
            "sizeBytes" to sizeBytes,
            "pageCount" to pageCount,
            "spaceId" to spaceId,
            "createdAt" to now,
        )
    }

    @Synchronized
    fun findDocumentFileName(id: String): String? {
        val (db, comp) = requireUnlockedDb()
        val cursor = db.rawQuery(
            "SELECT file_name FROM documents WHERE id = ? AND compartment = ?",
            arrayOf(id, comp),
        )
        return cursor.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }

    @Synchronized
    fun deleteDocument(id: String): String? {
        val (db, comp) = requireUnlockedDb()
        val fileName = findDocumentFileName(id)
        db.delete("documents", "id = ? AND compartment = ?", arrayOf(id, comp))
        return fileName
    }

    // ---- Compartment 4: Espaços Customizáveis ----

    @Synchronized
    fun listCustomSpaces(): List<Map<String, Any?>> {
        val (db, comp) = requireUnlockedDb()
        val cursor = db.rawQuery(
            "SELECT id, name, short_code, monogram_shape, created_at " +
                "FROM custom_spaces WHERE compartment = ? ORDER BY created_at DESC",
            arrayOf(comp),
        )
        val out = mutableListOf<Map<String, Any?>>()
        cursor.use {
            while (it.moveToNext()) {
                out.add(
                    mapOf(
                        "id" to it.getString(0),
                        "name" to it.getString(1),
                        "shortCode" to it.getString(2),
                        "monogramShape" to it.getString(3),
                        "createdAt" to it.getLong(4),
                    ),
                )
            }
        }
        return out
    }

    @Synchronized
    fun upsertCustomSpace(
        id: String?,
        name: String,
        shortCode: String,
        monogramShape: String,
    ): Map<String, Any?> {
        val (db, comp) = requireUnlockedDb()
        val resolvedId = id?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val cleanCode = shortCode.trim().uppercase().take(4).ifEmpty { "VLT" }
        val cv = ContentValues().apply {
            put("id", resolvedId)
            put("compartment", comp)
            put("name", name)
            put("short_code", cleanCode)
            put("monogram_shape", monogramShape)
            put("created_at", now)
        }
        db.insertWithOnConflict("custom_spaces", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        return mapOf(
            "id" to resolvedId,
            "name" to name,
            "shortCode" to cleanCode,
            "monogramShape" to monogramShape,
            "createdAt" to now,
        )
    }

    @Synchronized
    fun deleteCustomSpace(id: String) {
        val (db, comp) = requireUnlockedDb()
        db.delete("custom_spaces", "id = ? AND compartment = ?", arrayOf(id, comp))
    }
}
