// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.calculator

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.io.File
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import org.froggerpro.calculator.core.DeviceKey
import org.froggerpro.calculator.core.VaultStore

/** HMAC key inside the security chip. It cannot be copied, and wiping the phone destroys it. */
internal object ChipKey : DeviceKey {
    private const val ALIAS = "display"
    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    fun createIfMissing() {
        if (store().containsAlias(ALIAS)) return
        try {
            generate(strongBox = true)
        } catch (_: StrongBoxUnavailableException) {
            generate(strongBox = false)
        }
    }

    private fun generate(strongBox: Boolean) {
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
            .setIsStrongBoxBacked(strongBox)
            .build()
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore").run {
            init(spec)
            generateKey()
        }
    }

    fun delete() = store().deleteEntry(ALIAS)

    override fun mix(code: ByteArray): ByteArray {
        val key = store().getKey(ALIAS, null) ?: throw IllegalArgumentException("No key")
        return Mac.getInstance("HmacSHA256").run { init(key); doFinal(code) }
    }
}

internal fun vaultStore(context: Context) = VaultStore(File(context.filesDir, "d"), ChipKey)

/** Wrong tries survive a restart of the app, so closing it does not reset the waiting time. */
internal class Tries(context: Context) {
    private val prefs = context.getSharedPreferences("display", Context.MODE_PRIVATE)
    var count: Int
        get() = prefs.getInt("n", 0)
        set(v) { prefs.edit().putInt("n", v).commit() }
}
