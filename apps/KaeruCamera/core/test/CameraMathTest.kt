// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.camera.core

fun main() {
    // 1. Lossless JPEG EXIF/IPTC/COM stripping preserves JFIF + ICC + image payload
    val app0 = byteArrayOf(0xFF.toByte(), 0xE0.toByte(), 0x00, 0x04, 0x4A, 0x46)
    val app1Exif = byteArrayOf(0xFF.toByte(), 0xE1.toByte(), 0x00, 0x06, 0x45, 0x78, 0x69, 0x66)
    val app2Icc = byteArrayOf(0xFF.toByte(), 0xE2.toByte(), 0x00, 0x04, 0x49, 0x43)
    val app13Iptc = byteArrayOf(0xFF.toByte(), 0xED.toByte(), 0x00, 0x04, 0x50, 0x53)
    val com = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x00, 0x04, 0x41, 0x42)
    val sos = byteArrayOf(0xFF.toByte(), 0xDA.toByte(), 0x00, 0x02, 0x11, 0x22, 0x33, 0xFF.toByte(), 0xD9.toByte())
    val rawJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte()) + app0 + app1Exif + app2Icc + app13Iptc + com + sos
    val expected = byteArrayOf(0xFF.toByte(), 0xD8.toByte()) + app0 + app2Icc + sos

    val stripped = CameraMath.stripJpegMetadata(rawJpeg)
    check(stripped != null && stripped.contentEquals(expected)) { "JPEG strip mismatch" }
    // Orientation goes back in alone: after JFIF when there is one, and it is all a second strip removes.
    val upright = CameraMath.withOrientation(stripped!!, 6)
    check(upright.size == stripped.size + 36)
    check(CameraMath.stripJpegMetadata(upright)!!.contentEquals(stripped))
    val jfif = byteArrayOf(-1, 0xD8.toByte(), -1, 0xE0.toByte(), 0, 4, 1, 1, -1, 0xD9.toByte())
    val withJfif = CameraMath.withOrientation(jfif, 8)
    check(withJfif[8] == (-1).toByte() && withJfif[9] == 0xE1.toByte() && withJfif[8 + 29] == 8.toByte())
    check(CameraMath.stripJpegMetadata(withJfif)!!.contentEquals(jfif))
    check(CameraMath.stripJpegMetadata(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)) == null)
    // Truncated APP0 segment length must not throw ArrayIndexOutOfBoundsException.
    val badApp0 = byteArrayOf(-1, 0xD8.toByte(), -1, 0xE0.toByte(), 0x7F, 0xFF.toByte(), 1, 2)
    val safeBad = CameraMath.withOrientation(badApp0, 6)
    check(safeBad.size == badApp0.size + 36)

    // 2. FroggerPro 5-camera classification (logical main + UW + 3.5x tele + dup physical main + front)
    val froggerLenses = listOf(
        RawLensSpec("0", LensFacing.BACK, focalLengthMm = 5.56f, sensorWidthMm = 8.16f, isLogicalMultiCam = true),
        RawLensSpec("1", LensFacing.FRONT, focalLengthMm = 2.68f, sensorWidthMm = 4.6f),
        RawLensSpec("2", LensFacing.BACK, focalLengthMm = 1.64f, sensorWidthMm = 4.0f),
        RawLensSpec("3", LensFacing.BACK, focalLengthMm = 12.19f, sensorWidthMm = 5.12f),
        RawLensSpec("4", LensFacing.BACK, focalLengthMm = 5.56f, sensorWidthMm = 8.16f),
    )
    val classified = CameraMath.classifyLenses(froggerLenses)
    val back = classified.filter { it.facing == LensFacing.BACK }
    check(back.size == 3) { "Expected 3 unique back lenses, got $back" }
    check(back[0].cameraId == "2" && back[0].label == "0.6×") { "got ${back[0]}" }
    check(back[1].cameraId == "0" && back[1].label == "1×" && back[1].isDefaultMain) { "got ${back[1]}" }
    check(back[2].cameraId == "3" && back[2].label == "3.5×") { "got ${back[2]}" }
    check(classified.any { it.facing == LensFacing.FRONT && it.cameraId == "1" })

    // 3. EV, duration, horizon level helpers
    check(CameraMath.formatEv(0, 1f / 3f) == "0.0 EV")
    check(CameraMath.formatEv(3, 1f / 3f) == "+1.0 EV")
    check(CameraMath.formatEv(-6, 1f / 3f) == "-2.0 EV")
    check(CameraMath.formatDurationSec(125) == "02:05")
    check(CameraMath.isLevelAngle(0.8f))
    check(CameraMath.isLevelAngle(89.2f))
    check(!CameraMath.isLevelAngle(12.0f))

    // 4. EXIF orientation: (x, y) of the stored image, y down, must land where EXIF says it belongs
    val expectedPoint = mapOf<Int, (Int, Int) -> Pair<Int, Int>>(
        1 to { x, y -> x to y },
        2 to { x, y -> -x to y },
        3 to { x, y -> -x to -y },
        4 to { x, y -> x to -y },
        5 to { x, y -> y to x },
        6 to { x, y -> -y to x },
        7 to { x, y -> -y to -x },
        8 to { x, y -> y to -x },
    )
    for ((orientation, expect) in expectedPoint) {
        val t = CameraMath.uprightTransform(orientation, 0)
        var p = (if (t.mirror) -2 else 2) to 1
        repeat(t.rotationDegrees / 90) { p = -p.second to p.first }
        check(p == expect(2, 1)) { "orientation $orientation gave $p" }
    }
    check(CameraMath.uprightTransform(0, 90) == UprightTransform(90, mirror = false))
    check(CameraMath.uprightTransform(1, -90) == UprightTransform(270, mirror = false))
    check(CameraMath.uprightTransform(6, 90) == UprightTransform(90, mirror = false))

    // 5. Decode sample size
    check(CameraMath.sampleSizeFor(4096, 3072, 1024) == 4)
    check(CameraMath.sampleSizeFor(3072, 4096, 320) == 16)
    check(CameraMath.sampleSizeFor(300, 200, 320) == 1)
    check(CameraMath.sampleSizeFor(-1, -1, 320) == 1)
}
