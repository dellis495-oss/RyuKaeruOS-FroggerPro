// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Photos sealed inside the app: only encrypted files are written, and the key is wrapped by the Android Keystore.
package org.froggerpro.camera

import android.app.KeyguardManager
import android.content.Context
import android.graphics.Bitmap
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.io.File
import java.security.KeyStore
import java.text.DateFormat
import java.util.Date
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.camera.core.EvidenceReceipt
import org.froggerpro.camera.core.EvidenceVault
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.VaultFiles

/** All functions read or write files: call them off the main thread. */
internal object VaultStore {
    private const val ALIAS = "kaeru_camera_vault"
    private const val NONCE = 12

    data class Item(val id: String, val savedMs: Long, val bytes: Long)

    private fun dir(ctx: Context) = File(ctx.filesDir, "evidence_vault")
    private fun sealed(ctx: Context, id: String) = File(dir(ctx), "$id.kev1")
    private fun receipt(ctx: Context, id: String) = File(dir(ctx), "$id.receipt.json")

    /** Usable while the phone is locked, so the lock screen camera can seal photos. Reading them needs an unlocked phone. */
    private fun keystoreKey(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        check(create) { "The vault key is gone from this phone, so its photos cannot be opened" }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
        }.generateKey()
    }

    private fun unwrap(file: File): SecretKey {
        val raw = file.readBytes()
        check(raw.size > NONCE + 16) { "The stored vault key is damaged" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, keystoreKey(create = false), GCMParameterSpec(128, raw, 0, NONCE))
        return SecretKeySpec(cipher.doFinal(raw, NONCE, raw.size - NONCE), "AES")
    }

    /** Never makes a new key while photos sealed with another one exist: they could not be opened any more. */
    @Synchronized
    private fun key(ctx: Context): SecretKey {
        val wrapped = File(ctx.noBackupFilesDir, "evidence_vault.wrapped")
        val plain = File(ctx.noBackupFilesDir, "evidence_vault.key") // version 1.0.13 kept the key itself in this file
        if (wrapped.exists()) return unwrap(wrapped).also { plain.delete() }
        val key = when {
            plain.length() == 32L -> SecretKeySpec(plain.readBytes(), "AES")
            list(ctx).isNotEmpty() -> error("The vault key is missing, so nothing was saved")
            else -> EvidenceVault.generateKey()
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, keystoreKey(create = true)) }
        VaultFiles.writeAtomic(wrapped, cipher.iv + cipher.doFinal(key.encoded))
        check(unwrap(wrapped).encoded.contentEquals(key.encoded)) { "The vault key could not be stored" }
        plain.delete()
        return key
    }

    fun save(ctx: Context, rawJpeg: ByteArray, rotationDegrees: Int, stripExif: Boolean): EvidenceReceipt {
        val photo = CameraHardware.prepareJpeg(rawJpeg, rotationDegrees, stripExif)
        val evidence = EvidenceVault.seal(photo, key(ctx), exifStripped = stripExif)
        val id = evidence.receipt.id
        VaultFiles.writeAtomic(receipt(ctx, id), evidence.receipt.toJson().toByteArray())
        VaultFiles.writeAtomic(sealed(ctx, id), evidence.envelope)
        return evidence.receipt
    }

    fun list(ctx: Context): List<Item> = dir(ctx).listFiles { f -> f.name.endsWith(".kev1") && !f.name.startsWith(".") }.orEmpty()
        .map { Item(it.name.removeSuffix(".kev1"), it.lastModified(), it.length()) }
        .sortedByDescending { it.savedMs }

    fun open(ctx: Context, item: Item): ByteArray = EvidenceVault.open(sealed(ctx, item.id).readBytes(), key(ctx))

    fun delete(ctx: Context, item: Item) {
        check(sealed(ctx, item.id).delete()) { "Could not delete the photo" }
        receipt(ctx, item.id).delete()
    }
}

/** Lists sealed photos; shows, copies out or deletes one. Closes itself when the phone is locked. */
@Composable
internal fun VaultScreen(decode: (ByteArray) -> Bitmap?, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<VaultStore.Item>?>(null) }
    var shown by remember { mutableStateOf<VaultStore.Item?>(null) }
    var picture by remember { mutableStateOf<Bitmap?>(null) }
    var deleting by remember { mutableStateOf<VaultStore.Item?>(null) }
    var busy by remember { mutableStateOf(false) }
    val locked = ctx.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true

    fun run(message: String?, work: () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching(work) }
            busy = false
            val text = result.exceptionOrNull()?.let { it.message ?: "That did not work" } ?: message
            if (text != null) Toast.makeText(ctx, text, Toast.LENGTH_SHORT).show()
            items = withContext(Dispatchers.IO) { VaultStore.list(ctx) }
        }
    }

    LaunchedEffect(Unit) { if (locked) onClose() else items = withContext(Dispatchers.IO) { VaultStore.list(ctx) } }
    LaunchedEffect(shown) {
        picture = null
        val item = shown ?: return@LaunchedEffect
        val opened = withContext(Dispatchers.Default) { runCatching { decode(VaultStore.open(ctx, item)) ?: error("Not a photo") } }
        opened.onSuccess { picture = it }.onFailure {
            shown = null
            Toast.makeText(ctx, "Could not open it: ${it.message}", Toast.LENGTH_LONG).show()
        }
    }
    BackHandler { if (shown != null) shown = null else onClose() }
    if (locked) return

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.statusBarsPadding().navigationBarsPadding().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Vault", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                IconButton(onClick = { if (shown != null) shown = null else onClose() }) { Icon(Icons.Filled.Close, "Close") }
            }
            val open = shown
            if (open != null) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    picture?.let { Image(it.asImageBitmap(), "Sealed photo", Modifier.fillMaxSize()) } ?: CircularProgressIndicator()
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = { deleting = open }, enabled = !busy, modifier = Modifier.weight(1f)) { Text("Delete") }
                    Button(
                        onClick = {
                            run("An unencrypted copy is in DCIM/KaeruCamera") {
                                CameraHardware.insertPhoto(ctx, VaultStore.open(ctx, open))
                            }
                        },
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                    ) { Text("Copy to gallery") }
                }
            } else {
                Text(
                    "These photos are encrypted and only this app on this phone can open them. They are lost if you uninstall the app, " +
                        "clear its data or wipe the phone, so copy out what you want to keep.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (items?.isEmpty() == true) Text("No photos in the vault yet.")
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(items.orEmpty(), key = { it.id }) { item ->
                        Surface(
                            onClick = { shown = item },
                            shape = MaterialTheme.shapes.medium,
                            color = KaeruTokens.Emerald.copy(alpha = 0.10f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(Modifier.padding(14.dp)) {
                                Text(
                                    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(item.savedMs)),
                                    Modifier.weight(1f),
                                )
                                Text(Formatter.formatShortFileSize(ctx, item.bytes), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
    deleting?.let { item ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete this photo?") },
            text = { Text("It cannot be brought back.") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    shown = null
                    run(null) { VaultStore.delete(ctx, item) }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}
