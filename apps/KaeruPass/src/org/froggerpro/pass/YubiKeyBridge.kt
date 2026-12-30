// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Android NFC IsoDep & USB-C YubiKey (VID 0x1050) bridge for KaeruPass.
package org.froggerpro.pass

import android.content.Context
import android.hardware.usb.UsbManager
import android.nfc.Tag
import android.nfc.tech.IsoDep
import org.froggerpro.common.YubiKeyApdu
import org.froggerpro.common.YubiKeyOathCode
import java.nio.ByteBuffer
import java.nio.ByteOrder

object YubiKeyBridge {
    /** Returns serial/name summary of any attached USB-C YubiKey (VID 0x1050), or null if absent. */
    fun attachedUsbYubiKey(ctx: Context): String? = runCatching {
        val mgr = ctx.getSystemService(UsbManager::class.java) ?: return@runCatching null
        val dev = mgr.deviceList.values.firstOrNull { it.vendorId == YubiKeyApdu.YUBICO_VID } ?: return@runCatching null
        val label = dev.productName?.takeIf { it.isNotBlank() } ?: "YubiKey"
        val pidHex = "%04x".format(dev.productId)
        "$label (1050:$pidHex)"
    }.getOrNull()

    /** Reads hardware OATH TOTP codes from a tapped NFC YubiKey using ISO-7816 CALCULATE ALL. */
    fun readNfcOathCodes(tag: Tag, epochSec: Long = System.currentTimeMillis() / 1000L): Result<List<YubiKeyOathCode>> =
        runCatching {
            val iso = IsoDep.get(tag) ?: error("NFC tag does not support IsoDep")
            iso.connect()
            try {
                iso.timeout = 5000
                val sel = YubiKeyApdu.transceiveAll(YubiKeyApdu.selectAid(YubiKeyApdu.AID_OATH)) { iso.transceive(it) }
                check(sel.isOk) { "OATH applet not available (SW=${sel.swHex})" }
                val step = Math.floorDiv(epochSec, 30L)
                val challenge = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(step).array()
                val resp = YubiKeyApdu.transceiveAll(YubiKeyApdu.oathCalculateAll(challenge)) { iso.transceive(it) }
                check(resp.isOk) { "OATH CALCULATE ALL failed (SW=${resp.swHex})" }
                YubiKeyApdu.parseOathCalculateAll(resp.data)
            } finally {
                runCatching { iso.close() }
            }
        }

    /** Executes OTP HMAC-SHA1 challenge-response (slot 1 or 2) over NFC IsoDep. Caller must zeroize returned bytes. */
    fun challengeNfcHmacSha1(tag: Tag, slot: Int, challenge: ByteArray): Result<ByteArray> = runCatching {
        val iso = IsoDep.get(tag) ?: error("NFC tag does not support IsoDep")
        iso.connect()
        try {
            iso.timeout = 5000
            val sel = YubiKeyApdu.transceiveAll(YubiKeyApdu.selectAid(YubiKeyApdu.AID_OTP)) { iso.transceive(it) }
            check(sel.isOk) { "OTP applet not available (SW=${sel.swHex})" }
            val resp = YubiKeyApdu.transceiveAll(YubiKeyApdu.otpChallengeHmacSha1(slot, challenge)) { iso.transceive(it) }
            YubiKeyApdu.parseHmacResponse(resp)
        } finally {
            runCatching { iso.close() }
        }
    }
}
