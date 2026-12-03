package com.viniciusnpaula.ultron_vault

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class VaultSecurityUnitTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun keystoreManagerWrapsMasterKeyAndZeroizesRamBuffers() {
        val fakeProtector = object : MasterKeyProtector {
            override fun encrypt(plaintext: ByteArray): ByteArray =
                plaintext.map { (it.toInt() xor 0x5A).toByte() }.toByteArray()

            override fun decrypt(blob: ByteArray): ByteArray =
                blob.map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
        }

        val manager = VaultKeystoreManager(tempFolder.root, protector = fakeProtector)
        assertFalse(manager.hasWrappedMasterKey())

        val key1 = manager.getOrCreateMasterKey()
        assertEquals(32, key1.size)
        assertTrue(manager.hasWrappedMasterKey())

        // Wrapped file on disk must never contain plaintext master key.
        val wrappedFile = File(tempFolder.root, "vault_store/master.key")
        assertTrue(wrappedFile.exists())
        val rawBytes = wrappedFile.readBytes()
        assertFalse(rawBytes.copyOfRange(4, rawBytes.size).contentEquals(key1))

        val key2 = manager.getOrCreateMasterKey()
        assertArrayEquals(key1, key2)

        val secretBuf = VaultRamWiper.track("segredo_ram".encodeToByteArray())
        val wipedCount = VaultRamWiper.wipeAllTracked()
        assertTrue(wipedCount >= 3)
        assertTrue(key1.all { it == 0.toByte() })
        assertTrue(key2.all { it == 0.toByte() })
        assertTrue(secretBuf.all { it == 0.toByte() })
    }

    @Test
    fun pinHasherAndDuressPolicyDistinguishPrimaryDuressAndDenied() {
        val primaryPin = "2468"
        val duressPin = "9753"

        VaultAuthPolicy.validatePrimaryAndDuress(primaryPin, duressPin)

        val pSalt = VaultPinHasher.generateSaltHex()
        val pHash = VaultPinHasher.deriveHashHex(primaryPin, pSalt)
        val dSalt = VaultPinHasher.generateSaltHex()
        val dHash = VaultPinHasher.deriveHashHex(duressPin, dSalt)

        assertEquals(
            PinVerifyResult.PRIMARY,
            VaultAuthPolicy.evaluatePins(primaryPin, pSalt, pHash, dSalt, dHash),
        )
        assertEquals(
            PinVerifyResult.DURESS,
            VaultAuthPolicy.evaluatePins(duressPin, pSalt, pHash, dSalt, dHash),
        )
        assertEquals(
            PinVerifyResult.DENIED,
            VaultAuthPolicy.evaluatePins("0000", pSalt, pHash, dSalt, dHash),
        )
        assertEquals(
            PinVerifyResult.DENIED,
            VaultAuthPolicy.evaluatePins("abc", pSalt, pHash, dSalt, dHash),
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun duressPinCannotMatchPrimaryPin() {
        VaultAuthPolicy.validatePrimaryAndDuress("1234", "1234")
    }

    @Test
    fun lockoutDelayEnforcesExponentialBackoffCappedAtFifteenMinutes() {
        assertEquals(0L, VaultAuthPolicy.lockoutDelayMs(5))
        assertEquals(30_000L, VaultAuthPolicy.lockoutDelayMs(6))
        assertEquals(60_000L, VaultAuthPolicy.lockoutDelayMs(7))
        assertEquals(120_000L, VaultAuthPolicy.lockoutDelayMs(8))
        assertEquals(900_000L, VaultAuthPolicy.lockoutDelayMs(20))
    }

    @Test
    fun clipboardManagerSchedules30sAutoWipeAndCancelsPreviousTimer() {
        var currentClip: String? = null
        var currentLabel: String? = null
        val sink = object : ClipboardSink {
            override fun setSensitiveText(label: String, text: String) {
                currentLabel = label
                currentClip = text
            }

            override fun clear() {
                currentLabel = null
                currentClip = null
            }
        }

        val scheduledTasks = mutableListOf<Pair<Long, Runnable>>()
        val cancelledFlags = mutableListOf<Boolean>()
        val scheduler = object : WipeScheduler {
            override fun schedule(delayMs: Long, task: Runnable): WipeHandle {
                val idx = cancelledFlags.size
                cancelledFlags.add(false)
                scheduledTasks.add(delayMs to task)
                return object : WipeHandle {
                    override fun cancel() {
                        cancelledFlags[idx] = true
                    }
                }
            }
        }

        val manager = VaultClipboardManager(sink = sink, scheduler = scheduler)
        val delay1 = manager.copySecret("TOKEN_ALFA")
        assertEquals(30_000L, delay1)
        assertEquals(VaultClipboardManager.CLIP_LABEL, currentLabel)
        assertEquals("TOKEN_ALFA", currentClip)
        assertEquals(1, scheduledTasks.size)

        // Copying a second secret cancels the first handle and arms a new 30s wipe.
        manager.copySecret("TOKEN_BETA")
        assertTrue(cancelledFlags[0])
        assertFalse(cancelledFlags[1])
        assertEquals("TOKEN_BETA", currentClip)

        // Firing the second scheduled wipe clears clipboard.
        scheduledTasks[1].second.run()
        assertNull(currentClip)
        assertNull(currentLabel)
        assertEquals(1, manager.wipeCount)
    }

    @Test
    fun intentContractValidatesSameSigningCertAndAllowlistsThreeExtrasOnly() {
        val matchingVerifier = object : SigningCertVerifier {
            override fun readSigningSha256(packageName: String): String? {
                return when (packageName) {
                    "com.viniciusnpaula.ultron_vault",
                    "com.viniciusnpaula.ultron_mobile",
                    -> "deadbeef0123456789"
                    else -> "intruder999"
                }
            }
        }

        val validConfig = VaultIntentContract.validateLaunch(
            action = VaultIntentContract.ACTION_OPEN_VAULT,
            callerPackage = VaultIntentContract.CORE_PACKAGE,
            selfPackage = "com.viniciusnpaula.ultron_vault",
            rawExtras = mapOf(
                "primaryHex" to "#3E8FBF",
                "sfxBank" to "jarvis_cobalt_chime",
                "discreetMode" to true,
                "injectedCommand" to "EXFILTRATE",
            ),
            verifier = matchingVerifier,
        )
        assertTrue(validConfig.launchedFromCore)
        assertTrue(validConfig.intentTrusted)
        assertEquals("#3E8FBF", validConfig.primaryHex)
        assertEquals("jarvis_cobalt_chime", validConfig.sfxBank)
        assertTrue(validConfig.discreetMode)

        // Mismatched caller package is rejected.
        val rogueCaller = VaultIntentContract.validateLaunch(
            action = VaultIntentContract.ACTION_OPEN_VAULT,
            callerPackage = "com.rogue.app",
            selfPackage = "com.viniciusnpaula.ultron_vault",
            rawExtras = mapOf("primaryHex" to "#F5A623"),
            verifier = matchingVerifier,
        )
        assertFalse(rogueCaller.intentTrusted)
        assertEquals(VaultIntentContract.DEFAULT_PRIMARY_HEX, rogueCaller.primaryHex)

        // Mismatched signing cert is rejected even if caller claims core package.
        val mismatchVerifier = object : SigningCertVerifier {
            override fun readSigningSha256(packageName: String): String? =
                if (packageName == "com.viniciusnpaula.ultron_vault") "aaa" else "bbb"
        }
        val forgedCert = VaultIntentContract.validateLaunch(
            action = VaultIntentContract.ACTION_OPEN_VAULT,
            callerPackage = VaultIntentContract.CORE_PACKAGE,
            selfPackage = "com.viniciusnpaula.ultron_vault",
            rawExtras = mapOf("primaryHex" to "#F5A623"),
            verifier = mismatchVerifier,
        )
        assertFalse(forgedCert.intentTrusted)
        assertEquals(VaultIntentContract.DEFAULT_PRIMARY_HEX, forgedCert.primaryHex)

        // Unrecognized hex / sfxBank fall back cleanly.
        val normalized = VaultIntentContract.validateLaunch(
            action = VaultIntentContract.ACTION_OPEN_VAULT,
            callerPackage = VaultIntentContract.CORE_PACKAGE,
            selfPackage = "com.viniciusnpaula.ultron_vault",
            rawExtras = mapOf(
                "primaryHex" to "#00FF00",
                "sfxBank" to "unknown_bank",
            ),
            verifier = matchingVerifier,
        )
        assertTrue(normalized.intentTrusted)
        assertEquals("#D92332", normalized.primaryHex)
        assertEquals("ultron_crimson_pulse", normalized.sfxBank)
    }

    @Test
    fun soundPolicySuppressesWhenDiscreetAndSelectsTimbreRate() {
        assertFalse(VaultSoundPolicy.shouldPlay(discreetMode = true))
        assertTrue(VaultSoundPolicy.shouldPlay(discreetMode = false))
        assertEquals(1.00f, VaultSoundPolicy.playbackRateForBank("ultron_crimson_pulse"), 0.001f)
        assertNotEquals(
            VaultSoundPolicy.playbackRateForBank("ultron_crimson_pulse"),
            VaultSoundPolicy.playbackRateForBank("jarvis_cobalt_chime"),
        )
        assertEquals(0.82f, VaultSoundPolicy.playbackRateForBank("visao_mind_harmonic"), 0.001f)
    }
}
