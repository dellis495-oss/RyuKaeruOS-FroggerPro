// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant

import android.app.PendingIntent
import android.content.Intent
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.service.quicksettings.TileService
import androidx.activity.ComponentActivity
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class AssistantTile : TileService() {
    override fun onClick() {
        val intent = Intent(this, FloatingAssistant::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        unlockAndRun {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        }
    }
}

class FloatingAssistant : MainActivity()

// Test the per-operation Keystore path without touching any saved keys or records.
internal fun probeCipher(): Cipher {
    val alias = "kaeru.biometric.probe.v1"
    val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    val key = store.getKey(alias, null) as? SecretKey ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
        init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setUserAuthenticationRequired(true)
            .setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
            .build())
        generateKey()
    }
    return Cipher.getInstance("AES/GCM/NoPadding").apply {
        try {
            init(Cipher.ENCRYPT_MODE, key)
        } catch (e: android.security.keystore.KeyPermanentlyInvalidatedException) {
            store.deleteEntry(alias)
            throw e
        }
    }
}

internal fun ComponentActivity.authenticate(strongOnly: Boolean, cipher: Cipher? = null, result: (Boolean, String) -> Unit): CancellationSignal {
    val signal = CancellationSignal()
    val builder = BiometricPrompt.Builder(this)
        .setTitle(if (strongOnly) "Test strong biometrics" else "Unlock Kaeru Assistant")
    if (strongOnly) {
        builder.setAllowedAuthenticators(Authenticators.BIOMETRIC_STRONG)
            .setNegativeButton("Cancel", mainExecutor) { _, _ -> result(false, "Cancelled") }
    } else {
        builder.setAllowedAuthenticators(Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL)
    }
    val prompt = builder.build()
    val callback = object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(value: BiometricPrompt.AuthenticationResult) {
            if (cipher == null) result(true, "Authentication succeeded")
            else {
                val valid = runCatching {
                    requireNotNull(value.cryptoObject?.cipher).doFinal(ByteArray(16))
                }.isSuccess
                result(valid, if (valid) "Strong biometric and Keystore operation succeeded" else "Keystore operation failed")
            }
        }
        override fun onAuthenticationError(code: Int, message: CharSequence) {
            result(false, "Error $code · $message")
        }
        override fun onAuthenticationFailed() {
            result(false, "No match. Try again.")
        }
    }
    if (cipher == null) prompt.authenticate(signal, mainExecutor, callback)
    else prompt.authenticate(BiometricPrompt.CryptoObject(cipher), signal, mainExecutor, callback)
    return signal
}
