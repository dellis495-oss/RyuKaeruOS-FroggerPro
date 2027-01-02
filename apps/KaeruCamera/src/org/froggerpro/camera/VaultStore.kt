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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.nio.charset.StandardCharsets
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
import org.froggerpro.camera.core.CameraCaseBundle
import org.froggerpro.camera.core.CustodyReceipt
import org.froggerpro.camera.core.EvidenceReceipt
import org.froggerpro.camera.core.EvidenceVault
import org.froggerpro.camera.core.ForensicCustody
import org.froggerpro.camera.core.ReceiptVerificationResult
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.StatusPill
import org.froggerpro.common.VaultFiles
import org.json.JSONObject

/** All functions read or write files: call them off the main thread. */
internal object VaultStore {
    private const val ALIAS = "kaeru_camera_vault"
    private const val NONCE = 12

    data class Item(
        val id: String,
        val savedMs: Long,
        val bytes: Long,
        val hasCustody: Boolean = false,
        val exifScrubbed: Boolean? = null,
    )

    private fun dir(ctx: Context) = File(ctx.filesDir, "evidence_vault")
    private fun sealed(ctx: Context, id: String) = File(dir(ctx), "$id.kev1")
    private fun receipt(ctx: Context, id: String) = File(dir(ctx), "$id.receipt.json")
    private fun custody(ctx: Context, id: String) = File(dir(ctx), "$id.custody.json")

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

    fun save(
        ctx: Context,
        rawJpeg: ByteArray,
        rotationDegrees: Int,
        stripExif: Boolean,
        forensicMode: Boolean = false,
        lensLabel: String? = null,
        note: String? = null,
    ): Pair<EvidenceReceipt, CustodyReceipt?> {
        val photo = CameraHardware.prepareJpeg(
            rawJpeg = rawJpeg,
            rotationDegrees = rotationDegrees,
            stripExif = stripExif,
            strictMetadataScrub = forensicMode && stripExif,
        )
        val vaultKey = key(ctx)
        val evidence = EvidenceVault.seal(photo, vaultKey, exifStripped = stripExif)
        val id = evidence.receipt.id
        val custodyReceipt: CustodyReceipt? = if (forensicMode) {
            val rawKey = vaultKey.encoded
            val cr = try {
                ForensicCustody.generateReceipt(
                    captureBytes = photo,
                    mediaType = "image/jpeg",
                    timestampUtc = evidence.receipt.capturedUtc,
                    lens = lensLabel,
                    note = note,
                    hmacKey = rawKey,
                )
            } finally {
                rawKey?.fill(0)
            }
            VaultFiles.writeAtomic(
                custody(ctx, id),
                cr.toCanonicalJson().toByteArray(StandardCharsets.UTF_8),
            )
            cr
        } else null
        VaultFiles.writeAtomic(receipt(ctx, id), evidence.receipt.toJson().toByteArray(StandardCharsets.UTF_8))
        VaultFiles.writeAtomic(sealed(ctx, id), evidence.envelope)
        return evidence.receipt to custodyReceipt
    }

    fun list(ctx: Context): List<Item> = dir(ctx).listFiles { f -> f.name.endsWith(".kev1") && !f.name.startsWith(".") }.orEmpty()
        .map { f ->
            val id = f.name.removeSuffix(".kev1")
            val cf = custody(ctx, id)
            val parsed = if (cf.isFile) runCatching {
                ForensicCustody.parseReceiptJson(cf.readText(StandardCharsets.UTF_8))
            }.getOrNull() else null
            Item(
                id = id,
                savedMs = f.lastModified(),
                bytes = f.length(),
                hasCustody = cf.isFile,
                exifScrubbed = parsed?.exifScrubbed,
            )
        }
        .sortedByDescending { it.savedMs }

    fun loadCustodyReceipt(ctx: Context, item: Item): CustodyReceipt? {
        val cf = custody(ctx, item.id)
        if (!cf.isFile) return null
        return runCatching { ForensicCustody.parseReceiptJson(cf.readText(StandardCharsets.UTF_8)) }.getOrNull()
    }

    fun verifyItem(ctx: Context, item: Item): ReceiptVerificationResult? {
        val cr = loadCustodyReceipt(ctx, item) ?: return null
        val vaultKey = key(ctx)
        val photo = EvidenceVault.open(sealed(ctx, item.id).readBytes(), vaultKey)
        val rawKey = vaultKey.encoded
        return try {
            ForensicCustody.verifyReceipt(cr, photo, hmacKey = rawKey, requireSeal = cr.hmacSha256 != null)
        } finally {
            photo.fill(0)
            rawKey?.fill(0)
        }
    }

    /** The receipt made when the photo was sealed. Throws when it is missing or was changed. */
    private fun signedReceipt(ctx: Context, item: Item): EvidenceReceipt {
        val json = JSONObject(receipt(ctx, item.id).readText(StandardCharsets.UTF_8))
        val found = EvidenceReceipt(
            version = json.getInt("version"),
            id = json.getString("id"),
            capturedUtc = json.getString("captured_utc"),
            mimeType = json.getString("mime_type"),
            plaintextBytes = json.getInt("plaintext_bytes"),
            ciphertextBytes = json.getInt("ciphertext_bytes"),
            plaintextSha256 = json.getString("plaintext_sha256"),
            ciphertextSha256 = json.getString("ciphertext_sha256"),
            exifStripped = json.getBoolean("exif_stripped"),
            signatureHmacSha256 = json.getString("signature_hmac_sha256"),
        )
        check(found.id == item.id && EvidenceVault.verifyReceipt(key(ctx), found)) { "The receipt of this photo was changed" }
        return found
    }

    /** Packs a vaulted capture + its custody receipt (both `kind = "camera_receipt"`) into an encrypted `.kcase`. */
    fun exportKcase(ctx: Context, item: Item, passphrase: CharArray): ByteArray {
        val photo = open(ctx, item)
        return try {
            val cr = loadCustodyReceipt(ctx, item) ?: run {
                check(!item.hasCustody) { "The custody receipt of this photo is damaged" }
                // Sealed without forensic mode: take the time from the signed vault receipt, never the time of the export.
                ForensicCustody.generateReceipt(
                    captureBytes = photo,
                    mediaType = "image/jpeg",
                    timestampUtc = signedReceipt(ctx, item).capturedUtc,
                )
            }
            CameraCaseBundle.packCapture(
                caseId = "case-${item.id}",
                photoBytes = photo,
                receipt = cr,
                passphrase = passphrase,
                photoFileName = "${item.id}.jpg",
                receiptFileName = "${item.id}.receipt.json",
            )
        } finally {
            photo.fill(0)
            passphrase.fill('\u0000')
        }
    }

    fun open(ctx: Context, item: Item): ByteArray = EvidenceVault.open(sealed(ctx, item.id).readBytes(), key(ctx))

    fun delete(ctx: Context, item: Item) {
        check(sealed(ctx, item.id).delete()) { "Could not delete the photo" }
        receipt(ctx, item.id).delete()
        custody(ctx, item.id).delete()
    }
}

/** Masked passphrase prompt for encrypted `.kcase` export. Caller must zeroize the returned [CharArray]. */
@Composable
internal fun KcasePassphraseDialog(
    title: String = "Encrypt .kcase bundle",
    onDismiss: () -> Unit,
    onConfirm: (CharArray) -> Unit,
) {
    var pass by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    fun clearAndDismiss() {
        pass = ""
        confirm = ""
        error = null
        onDismiss()
    }

    AlertDialog(
        onDismissRequest = { clearAndDismiss() },
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Encrypted with AES-256-GCM (PBKDF2 210k). Compatible with KaeruOSINT and Ryu Linux kaeru-casebook.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = pass,
                    onValueChange = { pass = it; error = null },
                    label = { Text("Passphrase (min 8 chars)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = confirm,
                    onValueChange = { confirm = it; error = null },
                    label = { Text("Confirm passphrase") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let { Text(it, color = KaeruTokens.Crimson, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                when {
                    pass.length < 8 -> error = "Use at least 8 characters"
                    pass != confirm -> error = "Passphrases do not match"
                    else -> {
                        val chars = pass.toCharArray()
                        pass = ""
                        confirm = ""
                        error = null
                        onConfirm(chars)
                    }
                }
            }) { Text("Export", color = KaeruTokens.Emerald, fontWeight = FontWeight.Bold) }
        },
        dismissButton = { TextButton(onClick = { clearAndDismiss() }) { Text("Cancel") } },
    )
}

/** Lists sealed photos; shows, verifies custody receipts, exports .kcase, copies out or deletes one. */
@Composable
internal fun VaultScreen(decode: (ByteArray) -> Bitmap?, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<VaultStore.Item>?>(null) }
    var shown by remember { mutableStateOf<VaultStore.Item?>(null) }
    var picture by remember { mutableStateOf<Bitmap?>(null) }
    var verification by remember { mutableStateOf<ReceiptVerificationResult?>(null) }
    var custodyReceipt by remember { mutableStateOf<CustodyReceipt?>(null) }
    var deleting by remember { mutableStateOf<VaultStore.Item?>(null) }
    var pendingKcasePass by remember { mutableStateOf<CharArray?>(null) }
    var showKcasePrompt by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val locked = ctx.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true

    val createKcaseLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        val pw = pendingKcasePass
        pendingKcasePass = null
        val item = shown
        if (uri == null || pw == null || item == null) {
            pw?.fill('\u0000')
            return@rememberLauncherForActivityResult
        }
        if (busy) {
            pw.fill('\u0000')
            return@rememberLauncherForActivityResult
        }
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val blob = VaultStore.exportKcase(ctx, item, pw)
                    ctx.contentResolver.openOutputStream(uri)?.use { it.write(blob) }
                        ?: error("Could not write .kcase destination")
                }
            }
            pw.fill('\u0000')
            busy = false
            result.onSuccess {
                Toast.makeText(ctx, "Encrypted .kcase exported", Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                Toast.makeText(ctx, "Export failed: ${err.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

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
        verification = null
        custodyReceipt = null
        val item = shown ?: return@LaunchedEffect
        val opened = withContext(Dispatchers.Default) {
            runCatching {
                val bmp = decode(VaultStore.open(ctx, item)) ?: error("Not a photo")
                val cr = VaultStore.loadCustodyReceipt(ctx, item)
                val vr = VaultStore.verifyItem(ctx, item)
                Triple(bmp, cr, vr)
            }
        }
        opened.onSuccess { (bmp, cr, vr) ->
            picture = bmp
            custodyReceipt = cr
            verification = vr
        }.onFailure {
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
                val vr = verification
                val cr = custodyReceipt
                if (cr == null && open.hasCustody && picture != null) {
                    StatusPill("CHECK FAILED: RECEIPT DAMAGED", KaeruTokens.Crimson)
                }
                if (cr != null) {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = (if (vr?.valid == true) KaeruTokens.Emerald else KaeruTokens.Crimson).copy(alpha = 0.12f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                StatusPill(
                                    if (vr?.valid == true) "VERIFIED" else "CHECK FAILED",
                                    if (vr?.valid == true) KaeruTokens.Emerald else KaeruTokens.Crimson,
                                )
                                StatusPill(
                                    if (cr.exifScrubbed) "EXIF OK" else "EXIF PRESENT",
                                    if (cr.exifScrubbed) KaeruTokens.Emerald else KaeruTokens.Amber,
                                )
                                if (cr.sourceSha256 != null) {
                                    StatusPill("SRC ${cr.sourceSha256.take(8)}", KaeruTokens.EmeraldGlow)
                                }
                                if (vr?.sealChecked == true) {
                                    StatusPill(
                                        if (vr.sealValid == true) "SEAL OK" else "SEAL BAD",
                                        if (vr.sealValid == true) KaeruTokens.Cyan else KaeruTokens.Crimson,
                                    )
                                }
                            }
                            Text(
                                "SHA-256 ${cr.captureSha256.take(16)}… · ${cr.timestampUtc}",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    picture?.let { Image(it.asImageBitmap(), "Sealed photo", Modifier.fillMaxSize()) } ?: CircularProgressIndicator()
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { deleting = open }, enabled = !busy, modifier = Modifier.weight(1f)) { Text("Delete") }
                    OutlinedButton(onClick = { showKcasePrompt = true }, enabled = !busy, modifier = Modifier.weight(1f)) { Text("Export .kcase") }
                    Button(
                        onClick = {
                            run("An unencrypted copy is in DCIM/KaeruCamera") {
                                CameraHardware.insertPhoto(ctx, VaultStore.open(ctx, open))
                            }
                        },
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                    ) { Text("Gallery") }
                }
            } else {
                Text(
                    "These photos are encrypted and only this app on this phone can open them. They are lost if you uninstall the app, " +
                        "clear its data or wipe the phone, so copy out or export .kcase bundles for what you want to keep.",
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
                            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(item.savedMs)),
                                    Modifier.weight(1f),
                                )
                                if (item.hasCustody) {
                                    StatusPill(
                                        if (item.exifScrubbed == true) "FORENSIC" else "RECEIPT",
                                        if (item.exifScrubbed == true) KaeruTokens.Cyan else KaeruTokens.Amber,
                                    )
                                }
                                Text(Formatter.formatShortFileSize(ctx, item.bytes), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
    if (showKcasePrompt && shown != null) {
        KcasePassphraseDialog(
            onDismiss = { showKcasePrompt = false },
            onConfirm = { chars ->
                showKcasePrompt = false
                pendingKcasePass?.fill('\u0000')
                pendingKcasePass = chars
                val itemId = shown?.id ?: "capture"
                createKcaseLauncher.launch("kaeru-$itemId.kcase")
            },
        )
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
