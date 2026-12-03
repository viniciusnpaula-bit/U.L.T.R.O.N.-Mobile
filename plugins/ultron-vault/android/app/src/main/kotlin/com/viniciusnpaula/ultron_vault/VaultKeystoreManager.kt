package com.viniciusnpaula.ultron_vault

import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Arrays
import java.util.Collections
import java.util.WeakHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object VaultRamWiper {
    private val trackedByteArrays = Collections.newSetFromMap(WeakHashMap<ByteArray, Boolean>())
    private val trackedCharArrays = Collections.newSetFromMap(WeakHashMap<CharArray, Boolean>())

    @Synchronized
    fun track(buffer: ByteArray): ByteArray {
        trackedByteArrays.add(buffer)
        return buffer
    }

    @Synchronized
    fun trackChars(buffer: CharArray): CharArray {
        trackedCharArrays.add(buffer)
        return buffer
    }

    @Synchronized
    fun zeroize(vararg buffers: ByteArray?) {
        for (buf in buffers) {
            if (buf != null) {
                Arrays.fill(buf, 0.toByte())
                trackedByteArrays.remove(buf)
            }
        }
    }

    @Synchronized
    fun zeroizeChars(vararg buffers: CharArray?) {
        for (buf in buffers) {
            if (buf != null) {
                Arrays.fill(buf, '\u0000')
                trackedCharArrays.remove(buf)
            }
        }
    }

    @Synchronized
    fun wipeAllTracked(): Int {
        var count = 0
        for (buf in trackedByteArrays.toList()) {
            Arrays.fill(buf, 0.toByte())
            count++
        }
        trackedByteArrays.clear()
        for (chars in trackedCharArrays.toList()) {
            Arrays.fill(chars, '\u0000')
            count++
        }
        trackedCharArrays.clear()
        return count
    }
}

interface MasterKeyProtector {
    fun encrypt(plaintext: ByteArray): ByteArray
    fun decrypt(blob: ByteArray): ByteArray
}

/**
 * Hardware-backed AES-256-GCM protector backed by AndroidKeyStore (StrongBox when supported).
 */
class AndroidKeystoreProtector(
    private val keyAlias: String = DEFAULT_KEY_ALIAS,
    private val useStrongBox: Boolean = true,
) : MasterKeyProtector {

    companion object {
        const val DEFAULT_KEY_ALIAS = "ultron_vault_master_aes256_v1"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val IV_LENGTH_BYTES = 12
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getKey(keyAlias, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val baseSpec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)

        if (useStrongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                val strongBoxSpec = KeyGenParameterSpec.Builder(
                    keyAlias,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setRandomizedEncryptionRequired(true)
                    .setIsStrongBoxBacked(true)
                    .build()
                generator.init(strongBoxSpec)
                return generator.generateKey()
            } catch (_: StrongBoxUnavailableException) {
                // Fall back cleanly to TEE hardware-backed Keystore.
            } catch (_: Throwable) {
                // Some OEMs throw ProviderException instead of StrongBoxUnavailableException.
            }
        }

        generator.init(baseSpec.build())
        return generator.generateKey()
    }

    override fun encrypt(plaintext: ByteArray): ByteArray {
        val secretKey = getOrCreateSecretKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext)
        val out = ByteArrayOutputStream(4 + iv.size + ciphertext.size)
        out.write(ByteBuffer.allocate(4).putInt(iv.size).array())
        out.write(iv)
        out.write(ciphertext)
        return out.toByteArray()
    }

    override fun decrypt(blob: ByteArray): ByteArray {
        require(blob.size > 4 + IV_LENGTH_BYTES) { "Encrypted blob truncated." }
        val ivLen = ByteBuffer.wrap(blob, 0, 4).int
        require(ivLen in 8..32 && blob.size > 4 + ivLen) { "Invalid IV length in blob." }
        val iv = blob.copyOfRange(4, 4 + ivLen)
        val ciphertext = blob.copyOfRange(4 + ivLen, blob.size)
        val secretKey = getOrCreateSecretKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(ciphertext)
    }
}

/**
 * Manages the wrapped 256-bit SQLCipher master key and local encrypted media payloads
 * inside private `Context.filesDir` storage.
 */
class VaultKeystoreManager(
    private val filesDir: File,
    private val protector: MasterKeyProtector = AndroidKeystoreProtector(),
    private val random: SecureRandom = SecureRandom(),
) {
    companion object {
        private val MAGIC_HEADER = byteArrayOf(0x55, 0x56, 0x4B, 0x01) // UVK\1
        private const val MASTER_KEY_BYTES = 32
    }

    private val storeDir: File = File(filesDir, "vault_store")
    private val wrappedKeyFile: File = File(storeDir, "master.key")

    @Synchronized
    fun hasWrappedMasterKey(): Boolean = wrappedKeyFile.exists() && wrappedKeyFile.length() > MAGIC_HEADER.size

    @Synchronized
    fun getOrCreateMasterKey(): ByteArray {
        if (!storeDir.exists()) {
            storeDir.mkdirs()
        }
        if (hasWrappedMasterKey()) {
            val raw = wrappedKeyFile.readBytes()
            val header = raw.copyOfRange(0, MAGIC_HEADER.size)
            require(header.contentEquals(MAGIC_HEADER)) { "Invalid wrapped master key header." }
            val wrapped = raw.copyOfRange(MAGIC_HEADER.size, raw.size)
            return VaultRamWiper.track(protector.decrypt(wrapped))
        }

        val masterKey = ByteArray(MASTER_KEY_BYTES)
        random.nextBytes(masterKey)
        val wrapped = protector.encrypt(masterKey)
        val tmpFile = File(storeDir, "master.key.tmp")
        tmpFile.writeBytes(MAGIC_HEADER + wrapped)
        if (!tmpFile.renameTo(wrappedKeyFile)) {
            wrappedKeyFile.writeBytes(MAGIC_HEADER + wrapped)
            tmpFile.delete()
        }
        return VaultRamWiper.track(masterKey)
    }

    fun encryptBlob(plainBytes: ByteArray): ByteArray = protector.encrypt(plainBytes)

    fun decryptBlob(encryptedBlob: ByteArray): ByteArray =
        VaultRamWiper.track(protector.decrypt(encryptedBlob))
}
