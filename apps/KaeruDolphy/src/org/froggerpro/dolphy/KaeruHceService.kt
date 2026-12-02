// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// NFC Forum Type 4 NDEF Tag Host Card Emulation service (ISO 7816-4 APDU state machine).
package org.froggerpro.dolphy

import android.nfc.NdefMessage
import android.nfc.cardemulation.HostApduService
import android.os.Bundle
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class KaeruHceService : HostApduService() {

    private enum class SelectedFile { NONE, CC, NDEF }
    private var selected: SelectedFile = SelectedFile.NONE

    override fun processCommandApdu(commandApdu: ByteArray, extras: Bundle?): ByteArray {
        if (!enabled.get()) return SW_FILE_NOT_FOUND
        if (commandApdu.size < 4) return SW_WRONG_LENGTH

        val ins = commandApdu[1].toInt() and 0xFF
        val p1 = commandApdu[2].toInt() and 0xFF
        val p2 = commandApdu[3].toInt() and 0xFF

        return when (ins) {
            0xA4 -> handleSelect(commandApdu, p1, p2)
            0xB0 -> handleReadBinary(commandApdu, p1, p2)
            else -> SW_INS_NOT_SUPPORTED
        }
    }

    override fun onDeactivated(reason: Int) {
        selected = SelectedFile.NONE
    }

    private fun handleSelect(apdu: ByteArray, p1: Int, p2: Int): ByteArray {
        val lc = if (apdu.size > 4) apdu[4].toInt() and 0xFF else 0
        if (apdu.size < 5 + lc) return SW_WRONG_LENGTH
        val data = apdu.copyOfRange(5, 5 + lc)

        // SELECT by AID: D2760000850101 (NDEF Tag Application)
        if (p1 == 0x04 && data.contentEquals(NDEF_AID)) {
            selected = SelectedFile.NONE
            return SW_OK
        }
        // SELECT by File ID: E103 (Capability Container) or E104 (NDEF File)
        if (p1 == 0x00 && p2 == 0x0C && lc == 2) {
            val fid = ((data[0].toInt() and 0xFF) shl 8) or (data[1].toInt() and 0xFF)
            return when (fid) {
                0xE103 -> {
                    selected = SelectedFile.CC
                    SW_OK
                }
                0xE104 -> {
                    selected = SelectedFile.NDEF
                    SW_OK
                }
                else -> SW_FILE_NOT_FOUND
            }
        }
        return SW_FILE_NOT_FOUND
    }

    private fun handleReadBinary(apdu: ByteArray, p1: Int, p2: Int): ByteArray {
        val offset = (p1 shl 8) or p2
        val le = if (apdu.size >= 5) {
            val raw = apdu[4].toInt() and 0xFF
            if (raw == 0) 256 else raw
        } else 256

        val fileBytes = when (selected) {
            SelectedFile.CC -> CC_FILE
            SelectedFile.NDEF -> ndefFileBytes.get()
            SelectedFile.NONE -> return SW_FILE_NOT_FOUND
        }
        if (offset >= fileBytes.size) return SW_WRONG_OFFSET
        val end = minOf(fileBytes.size, offset + le)
        val chunk = fileBytes.copyOfRange(offset, end)
        return chunk + SW_OK
    }

    companion object {
        private val SW_OK = byteArrayOf(0x90.toByte(), 0x00.toByte())
        private val SW_FILE_NOT_FOUND = byteArrayOf(0x6A.toByte(), 0x82.toByte())
        private val SW_WRONG_LENGTH = byteArrayOf(0x67.toByte(), 0x00.toByte())
        private val SW_WRONG_OFFSET = byteArrayOf(0x6B.toByte(), 0x00.toByte())
        private val SW_INS_NOT_SUPPORTED = byteArrayOf(0x6D.toByte(), 0x00.toByte())

        private val NDEF_AID = byteArrayOf(
            0xD2.toByte(), 0x76, 0x00, 0x00, 0x85.toByte(), 0x01, 0x01
        )

        // Capability Container (15 bytes): Mapping v2.0, MLe=0x00FF, MLc=0x00FF, NDEF File E104 (max 4096 B, RO)
        private val CC_FILE = byteArrayOf(
            0x00, 0x0F,
            0x20,
            0x00, 0xFF.toByte(),
            0x00, 0xFF.toByte(),
            0x04, 0x06,
            0xE1.toByte(), 0x04,
            0x10, 0x00,
            0x00,
            0xFF.toByte(),
        )

        private val enabled = AtomicBoolean(false)
        private val ndefFileBytes = AtomicReference(buildNdefFile(NfcEngine.buildNdefMessage("URI", "https://kaeruos.local")))

        fun setEmulation(active: Boolean, message: NdefMessage? = null) {
            if (message != null) {
                ndefFileBytes.set(buildNdefFile(message))
            }
            enabled.set(active)
        }

        fun isEnabled(): Boolean = enabled.get()

        private fun buildNdefFile(msg: NdefMessage): ByteArray {
            val raw = msg.toByteArray()
            val len = raw.size
            val out = ByteArray(len + 2)
            out[0] = ((len ushr 8) and 0xFF).toByte()
            out[1] = (len and 0xFF).toByte()
            System.arraycopy(raw, 0, out, 2, len)
            return out
        }
    }
}
