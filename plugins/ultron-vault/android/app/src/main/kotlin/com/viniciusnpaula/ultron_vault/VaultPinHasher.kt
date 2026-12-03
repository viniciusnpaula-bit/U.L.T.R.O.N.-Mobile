package com.viniciusnpaula.ultron_vault

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * PBKDF2-HMAC-SHA256 PIN derivation & constant-time verification with automatic RAM zeroization.
 */
object VaultPinHasher {
    private const val ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val ITERATIONS = 100_000
    private const val KEY_LENGTH_BITS = 256
    private const val SALT_BYTES = 16
    private val PIN_REGEX = Regex("^[0-9]{4,8}$")

    fun isValidPinFormat(pin: String): Boolean = PIN_REGEX.matches(pin)

    fun generateSaltHex(random: SecureRandom = SecureRandom()): String {
        val salt = ByteArray(SALT_BYTES)
        random.nextBytes(salt)
        return try {
            salt.joinToString("") { "%02x".format(it) }
        } finally {
            VaultRamWiper.zeroize(salt)
        }
    }

    fun deriveHashHex(pin: String, saltHex: String, iterations: Int = ITERATIONS): String {
        require(isValidPinFormat(pin)) { "PIN deve conter entre 4 e 8 dígitos numéricos." }
        val pinChars = pin.toCharArray()
        val saltBytes = hexToBytes(saltHex)
        val spec = PBEKeySpec(pinChars, saltBytes, iterations, KEY_LENGTH_BITS)
        val factory = SecretKeyFactory.getInstance(ALGORITHM)
        val derived = factory.generateSecret(spec).encoded
        return try {
            derived.joinToString("") { "%02x".format(it) }
        } finally {
            spec.clearPassword()
            VaultRamWiper.zeroizeChars(pinChars)
            VaultRamWiper.zeroize(saltBytes, derived)
        }
    }

    fun verifyPin(candidatePin: String, saltHex: String, expectedHashHex: String): Boolean {
        if (!isValidPinFormat(candidatePin)) return false
        val actualHex = deriveHashHex(candidatePin, saltHex)
        val actualBytes = hexToBytes(actualHex)
        val expectedBytes = hexToBytes(expectedHashHex)
        return try {
            MessageDigest.isEqual(actualBytes, expectedBytes)
        } finally {
            VaultRamWiper.zeroize(actualBytes, expectedBytes)
        }
    }

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim()
        val out = ByteArray(clean.length / 2)
        for (i in out.indices) {
            out[i] = clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return out
    }
}
