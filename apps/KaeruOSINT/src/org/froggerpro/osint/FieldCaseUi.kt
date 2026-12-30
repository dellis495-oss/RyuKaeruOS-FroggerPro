// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Compose dialogs for encrypted .kcase FieldCaseBundle export, import, and verified manifest inspection.
package org.froggerpro.osint

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindowProvider
import java.util.Locale
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KaeruWindow
import org.froggerpro.common.KvRow
import org.froggerpro.common.StatusPill

@Composable
private fun HardenDialogWindow() {
    val view = LocalView.current
    SideEffect {
        var p = view.parent
        while (p != null) {
            if (p is DialogWindowProvider) {
                KaeruWindow.hardenWindow(p.window)
                break
            }
            p = p.parent
        }
    }
}

@Composable
internal fun FieldCaseExportDialog(
    initialCaseId: String,
    itemCount: Int,
    onDismiss: () -> Unit,
    onConfirm: (caseId: String, passphrase: CharArray) -> Unit,
) {
    var caseId by remember(initialCaseId) { mutableStateOf(initialCaseId) }
    var passphrase by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    val mismatch = confirm.isNotEmpty() && confirm != passphrase
    val valid = caseId.isNotBlank() && passphrase.isNotEmpty() && passphrase == confirm && itemCount > 0

    fun clearSecrets() {
        passphrase = ""
        confirm = ""
    }

    AlertDialog(
        onDismissRequest = {
            clearSecrets()
            onDismiss()
        },
        containerColor = Color(0xFF16161C),
        shape = RoundedCornerShape(14.dp),
        title = { Text(stringResource(R.string.kcase_export_title), fontWeight = FontWeight.Bold) },
        text = {
            HardenDialogWindow()
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    stringResource(R.string.kcase_export_body),
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = caseId,
                    onValueChange = { caseId = it.take(64) },
                    label = { Text(stringResource(R.string.kcase_case_id)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it.take(256) },
                    label = { Text(stringResource(R.string.kcase_passphrase)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = confirm,
                    onValueChange = { confirm = it.take(256) },
                    label = { Text(stringResource(R.string.kcase_confirm_passphrase)) },
                    singleLine = true,
                    isError = mismatch,
                    shape = RoundedCornerShape(12.dp),
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (mismatch) {
                    Text(
                        stringResource(R.string.kcase_passphrase_mismatch),
                        fontSize = 12.sp,
                        color = KaeruTokens.Crimson,
                    )
                }
            }
        },
        confirmButton = {
            FilledTonalButton(
                enabled = valid,
                onClick = {
                    val chars = passphrase.toCharArray()
                    val cleanId = FieldCaseHelper.sanitizeCaseId(caseId)
                    clearSecrets()
                    onConfirm(cleanId, chars)
                },
            ) {
                Text(stringResource(R.string.kcase_export_action))
            }
        },
        dismissButton = {
            TextButton(onClick = {
                clearSecrets()
                onDismiss()
            }) { Text(stringResource(R.string.kcase_cancel)) }
        },
    )
}

@Composable
internal fun FieldCaseImportPassphraseDialog(
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onUnlock: (CharArray) -> Unit,
) {
    var passphrase by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = {
            if (!busy) {
                passphrase = ""
                onDismiss()
            }
        },
        containerColor = Color(0xFF16161C),
        shape = RoundedCornerShape(14.dp),
        title = { Text(stringResource(R.string.kcase_import_title), fontWeight = FontWeight.Bold) },
        text = {
            HardenDialogWindow()
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    stringResource(R.string.kcase_import_body),
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it.take(256) },
                    enabled = !busy,
                    label = { Text(stringResource(R.string.kcase_passphrase)) },
                    singleLine = true,
                    isError = !error.isNullOrBlank(),
                    shape = RoundedCornerShape(12.dp),
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!error.isNullOrBlank()) {
                    Text(error, fontSize = 12.sp, color = KaeruTokens.Crimson)
                }
            }
        },
        confirmButton = {
            FilledTonalButton(
                enabled = !busy && passphrase.isNotEmpty(),
                onClick = {
                    val chars = passphrase.toCharArray()
                    passphrase = ""
                    onUnlock(chars)
                },
            ) {
                Text(if (busy) stringResource(R.string.kcase_verifying) else stringResource(R.string.kcase_unlock_verify))
            }
        },
        dismissButton = {
            TextButton(
                enabled = !busy,
                onClick = {
                    passphrase = ""
                    onDismiss()
                },
            ) { Text(stringResource(R.string.kcase_cancel)) }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FieldCaseInspectDialog(
    bundle: UnpackedCaseBundle,
    osintImportCount: Int,
    onCopySummary: () -> Unit,
    onImportOsint: () -> Unit,
    onDismiss: () -> Unit,
) {
    val manifest = bundle.manifest
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF16161C),
        shape = RoundedCornerShape(14.dp),
        title = {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.kcase_manifest_title), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                StatusPill(stringResource(R.string.kcase_verified_badge), KaeruTokens.Emerald)
            }
        },
        text = {
            HardenDialogWindow()
            Column(
                Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                KvRow(stringResource(R.string.kcase_case_id), manifest.caseId)
                KvRow(stringResource(R.string.kcase_created_at), manifest.createdAt)
                KvRow(stringResource(R.string.kcase_origin), manifest.origin)
                KvRow(stringResource(R.string.kcase_item_count), "${manifest.items.size}")
                HorizontalDivider(color = KaeruTokens.BorderSubtle)
                for (item in manifest.items) {
                    val shape = RoundedCornerShape(10.dp)
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .background(Color(0xFF101015))
                            .border(1.dp, KaeruTokens.BorderSubtle, shape)
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            StatusPill(item.kind.uppercase(Locale.US), KaeruTokens.Cyan)
                            StatusPill(stringResource(R.string.kcase_sha_ok), KaeruTokens.Emerald)
                        }
                        Text(
                            item.path,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "SHA-256: ${item.sha256.take(24)}…",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (item.lat != null && item.lon != null) {
                            Text(
                                String.format(Locale.US, "GPS: %.5f, %.5f", item.lat, item.lon),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.5.sp,
                                color = KaeruTokens.Amber,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(2.dp))
                TextButton(onClick = onCopySummary) {
                    Text(stringResource(R.string.kcase_copy_manifest))
                }
            }
        },
        confirmButton = {
            FilledTonalButton(
                enabled = osintImportCount > 0,
                onClick = onImportOsint,
            ) {
                Text(stringResource(R.string.kcase_import_osint_count, osintImportCount))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.kcase_close)) }
        },
    )
}
