package com.viniciusnpaula.ultron_vault

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

class VaultBiometricHelper(
    private val activity: FragmentActivity,
) {
    fun canAuthenticate(): Boolean {
        val manager = BiometricManager.from(activity)
        val status = manager.canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.BIOMETRIC_WEAK,
        )
        return status == BiometricManager.BIOMETRIC_SUCCESS
    }

    fun authenticate(
        onStart: () -> Unit,
        onFinish: (Boolean, String?) -> Unit,
    ) {
        if (!canAuthenticate()) {
            onFinish(false, "Biometria indisponível neste dispositivo.")
            return
        }
        onStart()
        val executor = ContextCompat.getMainExecutor(activity)
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                super.onAuthenticationSucceeded(result)
                onFinish(true, null)
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                super.onAuthenticationError(errorCode, errString)
                onFinish(false, errString.toString())
            }

            override fun onAuthenticationFailed() {
                super.onAuthenticationFailed()
            }
        }
        val prompt = BiometricPrompt(activity, executor, callback)
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Autenticação do Cofre")
            .setSubtitle("Desbloqueio local criptografado")
            .setNegativeButtonText("Usar PIN")
            .setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.BIOMETRIC_WEAK,
            )
            .build()
        prompt.authenticate(info)
    }
}
