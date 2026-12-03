package com.viniciusnpaula.ultron_mobile

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import androidx.core.content.ContextCompat

/**
 * Activity transparente que dispara o prompt nativo de Biometria/PIN
 * diretamente sobre o aplicativo atual quando o usuário toca em "Aprovar"
 * em uma ação crítica da Ilha Dinâmica.
 */
class IslandBiometricActivity : Activity() {

    companion object {
        const val EXTRA_CONFIRM_ID = "confirm_id"
        const val EXTRA_TITLE = "title"
        const val EXTRA_SUBTITLE = "subtitle"
        private const val REQ_CONFIRM_DEVICE_CREDENTIAL = 9412

        fun launch(context: Context, confirmId: String, title: String, subtitle: String) {
            val intent = Intent(context, IslandBiometricActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                putExtra(EXTRA_CONFIRM_ID, confirmId)
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_SUBTITLE, subtitle)
            }
            context.startActivity(intent)
        }
    }

    private var confirmId: String = ""
    private var cancellationSignal: CancellationSignal? = null
    private var resolved = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        confirmId = intent.getStringExtra(EXTRA_CONFIRM_ID).orEmpty()
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "Confirmação U.L.T.R.O.N." }
        val subtitle = intent.getStringExtra(EXTRA_SUBTITLE).orEmpty().ifBlank { "Autentique para autorizar a ação" }

        if (confirmId.isEmpty()) {
            finish()
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                val builder = BiometricPrompt.Builder(this)
                    .setTitle(title)
                    .setSubtitle(subtitle)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    builder.setAllowedAuthenticators(
                        BiometricManager.Authenticators.BIOMETRIC_STRONG or
                            BiometricManager.Authenticators.DEVICE_CREDENTIAL,
                    )
                } else {
                    builder.setNegativeButton("Cancelar", ContextCompat.getMainExecutor(this)) { _, _ ->
                        finishWithResult(false)
                    }
                }
                val prompt = builder.build()
                val signal = CancellationSignal().also { cancellationSignal = it }
                prompt.authenticate(
                    signal,
                    ContextCompat.getMainExecutor(this),
                    object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                            finishWithResult(true)
                        }

                        override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                            finishWithResult(false)
                        }

                        override fun onAuthenticationFailed() {
                            // Usuário pode tentar novamente até exceder ou cancelar.
                        }
                    },
                )
                return
            } catch (_: Exception) {
            }
        }

        // Fallback via credencial do aparelho para APIs sem BiometricPrompt
        val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        @Suppress("DEPRECATION")
        val credIntent = km?.createConfirmDeviceCredentialIntent(title, subtitle)
        if (credIntent != null) {
            try {
                @Suppress("DEPRECATION")
                startActivityForResult(credIntent, REQ_CONFIRM_DEVICE_CREDENTIAL)
                return
            } catch (_: Exception) {
            }
        }
        finishWithResult(false)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_CONFIRM_DEVICE_CREDENTIAL) {
            finishWithResult(resultCode == RESULT_OK)
        }
    }

    override fun onDestroy() {
        cancellationSignal?.cancel()
        cancellationSignal = null
        if (!resolved && confirmId.isNotEmpty()) {
            DynamicIslandService.resolvePendingConfirmation(confirmId, approved = false)
        }
        super.onDestroy()
    }

    private fun finishWithResult(approved: Boolean) {
        if (resolved) return
        resolved = true
        DynamicIslandService.resolvePendingConfirmation(confirmId, approved = approved)
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
