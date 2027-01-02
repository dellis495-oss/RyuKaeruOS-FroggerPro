// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Thin delegate to shared org.froggerpro.common.KaeruDuressEnvelope for KaeruNotes (KNV2).
package org.froggerpro.notes.core

import org.froggerpro.common.KaeruDuressEnvelope
import org.froggerpro.common.YubiKeyVaultHeader

data class NotesVaultOpenResult(
    val vault: NotesVault,
    val isDuress: Boolean,
    val hasDualSlots: Boolean,
    val format: String,
    val slotIndex: Int? = null,
)

internal data class NotesDualSlotOpenResult(
    val payload: ByteArray,
    val isDuress: Boolean,
    val slotIndex: Int,
    val role: Int,
    val iterations: Int,
    val yubikey: YubiKeyMeta?,
)

object NotesDuressEnvelope {
    const val VERSION_DUAL = KaeruDuressEnvelope.VERSION_DUAL
    const val ROLE_PRIMARY = KaeruDuressEnvelope.ROLE_PRIMARY
    const val ROLE_DECOY = KaeruDuressEnvelope.ROLE_DECOY
    const val SALT_LEN = KaeruDuressEnvelope.SALT_LEN
    const val NONCE_LEN = KaeruDuressEnvelope.NONCE_LEN
    const val TAG_LEN = KaeruDuressEnvelope.TAG_LEN
    const val INNER_HEADER_LEN = KaeruDuressEnvelope.INNER_HEADER_LEN
    const val SLOT_BLOCK_SIZE = KaeruDuressEnvelope.SLOT_BLOCK_SIZE
    const val MIN_SLOT_PLAINTEXT = KaeruDuressEnvelope.MIN_SLOT_PLAINTEXT
    const val MAX_HEADER_BYTES = KaeruDuressEnvelope.MAX_HEADER_BYTES
    const val MAX_SLOT_BYTES = KaeruDuressEnvelope.MAX_SLOT_BYTES
    const val DEFAULT_ITERATIONS = KaeruDuressEnvelope.DEFAULT_ITERATIONS
    const val MIN_ITERATIONS = KaeruDuressEnvelope.MIN_ITERATIONS
    const val MAX_ITERATIONS = KaeruDuressEnvelope.MAX_ITERATIONS

    private fun toCommonYk(meta: YubiKeyMeta?): YubiKeyVaultHeader? =
        meta?.normalized()?.let {
            YubiKeyVaultHeader(
                serial = it.serial?.toString().orEmpty(),
                slot = it.slot,
                challengeHex = it.challengeHex,
                mode = it.mode,
            )
        }

    private fun fromCommonYk(hdr: YubiKeyVaultHeader?): YubiKeyMeta? =
        hdr?.let {
            YubiKeyMeta(
                serial = it.serial.trim().toLongOrNull(),
                slot = it.slot,
                challengeHex = it.challengeHex,
                mode = it.mode,
            )
        }

    fun isDualSlot(blob: ByteArray, magic: ByteArray): Boolean =
        KaeruDuressEnvelope.isDualSlot(blob, magic)

    fun sealDualSlot(
        magic: ByteArray,
        primaryPayload: ByteArray,
        primaryPassphrase: String,
        decoyPayload: ByteArray,
        decoyPassphrase: String,
        iterations: Int = DEFAULT_ITERATIONS,
        yubikey: YubiKeyMeta? = null,
        hmacResponse: ByteArray? = null,
        swap: Boolean? = null,
        salt0: ByteArray? = null,
        nonce0: ByteArray? = null,
        salt1: ByteArray? = null,
        nonce1: ByteArray? = null,
    ): ByteArray = KaeruDuressEnvelope.sealDualSlot(
        magic = magic,
        primaryPayload = primaryPayload,
        primaryPassphrase = primaryPassphrase,
        decoyPayload = decoyPayload,
        decoyPassphrase = decoyPassphrase,
        iterations = iterations,
        yubikeyHeader = toCommonYk(yubikey),
        hmacResponse = hmacResponse,
        swap = swap,
        salt0 = salt0,
        nonce0 = nonce0,
        salt1 = salt1,
        nonce1 = nonce1,
    )

    fun sealChaffSlot(
        magic: ByteArray,
        primaryPayload: ByteArray,
        primaryPassphrase: String,
        iterations: Int = DEFAULT_ITERATIONS,
        yubikey: YubiKeyMeta? = null,
        hmacResponse: ByteArray? = null,
        swap: Boolean? = null,
        salt0: ByteArray? = null,
        nonce0: ByteArray? = null,
        salt1: ByteArray? = null,
        nonce1: ByteArray? = null,
        chaffBytes: ByteArray? = null,
    ): ByteArray = KaeruDuressEnvelope.sealChaffSlot(
        magic = magic,
        primaryPayload = primaryPayload,
        primaryPassphrase = primaryPassphrase,
        iterations = iterations,
        yubikeyHeader = toCommonYk(yubikey),
        hmacResponse = hmacResponse,
        swap = swap,
        salt0 = salt0,
        nonce0 = nonce0,
        salt1 = salt1,
        nonce1 = nonce1,
        chaffBytes = chaffBytes,
    )

    internal fun openDualSlot(
        blob: ByteArray,
        magic: ByteArray,
        passphrase: String,
        hmacResponse: ByteArray? = null,
    ): NotesDualSlotOpenResult {
        val r = KaeruDuressEnvelope.openDualSlot(blob, magic, passphrase, hmacResponse)
        return NotesDualSlotOpenResult(r.payload, r.isDuress, r.slotIndex, r.role, r.iterations, fromCommonYk(r.yubikey))
    }

    fun updateSlot(
        blob: ByteArray,
        magic: ByteArray,
        slotIndex: Int,
        role: Int,
        newPayload: ByteArray,
        passphrase: String,
        hmacResponse: ByteArray? = null,
        newNonce: ByteArray? = null,
    ): ByteArray = KaeruDuressEnvelope.updateSlot(
        blob = blob,
        magic = magic,
        slotIndex = slotIndex,
        role = role,
        newPayload = newPayload,
        passphrase = passphrase,
        hmacResponse = hmacResponse,
        newNonce = newNonce,
    )
}
