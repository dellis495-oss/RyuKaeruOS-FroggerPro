// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.gallery.core

import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.ZoneId
import javax.imageio.ImageIO

private fun seg(marker: Int, body: ByteArray) =
    byteArrayOf(0xFF.toByte(), marker.toByte(), ((body.size + 2) shr 8).toByte(), (body.size + 2).toByte()) + body

private fun has(b: ByteArray, text: String) = String(b, Charsets.ISO_8859_1).contains(text)

fun main() {
    val img = BufferedImage(64, 48, BufferedImage.TYPE_INT_RGB)
    for (x in 0 until 64) for (y in 0 until 48) img.setRGB(x, y, Color(x * 4, y * 5, (x * y) % 255).rgb)
    val plain = ByteArrayOutputStream().also { ImageIO.write(img, "jpg", it) }.toByteArray()
    val icc = java.awt.color.ICC_Profile.getInstance(java.awt.color.ColorSpace.CS_sRGB).data
    fun pixels(b: ByteArray) = ImageIO.read(b.inputStream()).run { getRGB(0, 0, width, height, null, 0, width) }

    for (little in listOf(true, false)) {
        // Exif with rotation 6 as second entry, plus a "location"
        val tiff = if (little) byteArrayOf(0x49, 0x49, 42, 0, 8, 0, 0, 0, 2, 0) + ByteArray(12) + byteArrayOf(0x12, 1, 3, 0, 1, 0, 0, 0, 6, 0, 0, 0)
            else byteArrayOf(0x4D, 0x4D, 0, 42, 0, 0, 0, 8, 0, 2) + ByteArray(12) + byteArrayOf(1, 0x12, 0, 3, 0, 0, 0, 1, 0, 6, 0, 0)
        val exif = seg(0xE1, "Exif\u0000\u0000".toByteArray() + tiff + "SECRETGPS".toByteArray())
        val dirty = plain.copyOf(2) + exif + seg(0xE1, "http://ns.adobe.com/xap/SECRETXMP".toByteArray()) +
            seg(0xE2, "MPF\u0000SECRETMPF".toByteArray()) + seg(0xE2, "ICC_PROFILE\u0000".toByteArray() + byteArrayOf(1, 1) + icc) +
            seg(0xFE, "SECRETNOTE".toByteArray()) + plain.copyOfRange(2, plain.size) + plain.copyOf(2) + "SECRETVIDEO".toByteArray()
        check(JpegCleaner.orientation(dirty) == 6) { "orientation in" }
        val clean = JpegCleaner.clean(dirty)!!
        check(!has(clean, "SECRET")) { "metadata left" }
        check(has(clean, "ICC_PROFILE")) { "colour profile lost" }
        check(JpegCleaner.orientation(clean) == 6) { "orientation out" }
        check(pixels(clean).contentEquals(pixels(plain))) { "pixels changed" }
        check(JpegCleaner.clean(clean)!!.contentEquals(clean)) { "cleaning twice" }
    }
    check(JpegCleaner.orientation(JpegCleaner.clean(plain)!!) == 1)
    // Repeated 0xFF fill bytes before APP1 Exif must still preserve orientation.
    val ffExif = byteArrayOf(0xFF.toByte(), 0xFF.toByte()) + seg(
        0xE1,
        "Exif\u0000\u0000".toByteArray() +
            byteArrayOf(0x4D, 0x4D, 0, 42, 0, 0, 0, 8, 0, 1, 1, 0x12, 0, 3, 0, 0, 0, 1, 0, 3, 0, 0, 0, 0, 0, 0),
    )
    check(JpegCleaner.orientation(plain.copyOf(2) + ffExif + plain.copyOfRange(2, plain.size)) == 3) { "FF fill orientation" }
    // Malformed TIFF magic must return orientation 1.
    val badTiff = seg(0xE1, "Exif\u0000\u0000".toByteArray() + byteArrayOf('X'.code.toByte(), 'X'.code.toByte(), 0, 42, 0, 0, 0, 8))
    check(JpegCleaner.orientation(plain.copyOf(2) + badTiff + plain.copyOfRange(2, plain.size)) == 1) { "bad TIFF magic" }
    // Embedded JFIF uncompressed thumbnail must be stripped while keeping density header and pixels intact.
    val jfifBody = "JFIF\u0000".toByteArray() + byteArrayOf(1, 2, 1, 0, 72, 0, 72, 2, 2) + "SECRETTHUMB!".toByteArray()
    val jfifDirty = plain.copyOf(2) + seg(0xE0, jfifBody) + plain.copyOfRange(2, plain.size)
    val jfifClean = JpegCleaner.clean(jfifDirty)!!
    check(!has(jfifClean, "SECRETTHUMB")) { "JFIF thumbnail left" }
    check(has(jfifClean, "JFIF\u0000")) { "JFIF header lost" }
    check(pixels(jfifClean).contentEquals(pixels(plain))) { "JFIF pixels changed" }
    check(JpegCleaner.clean(plain.copyOf(plain.size / 2)) == null) { "cut file" }
    check(JpegCleaner.clean(ByteArray(0)) == null && JpegCleaner.clean("not a jpeg".toByteArray()) == null)
    for (n in 2 until minOf(plain.size, 700)) JpegCleaner.clean(plain.copyOf(n)) // must never crash

    val utc = ZoneId.of("UTC")
    fun m(id: Long, t: Long, album: Long, name: String, albumName: String) =
        Media(id, false, name, "image/jpeg", 1, t, 0, album, albumName)
    val list = listOf(m(1, 86_400_000L * 2 + 5, 1, "IMG_1.jpg", "Pictures"), m(2, 86_400_000L * 2, 2, "IMG_2.jpg", "Camera"), m(3, 10, 1, "cat.jpg", "Pictures"))
    val days = Library.byDay(list, utc)
    check(days.map { it.first } == listOf(LocalDate.of(1970, 1, 3), LocalDate.of(1970, 1, 1)) && days[0].second.map { it.id } == listOf(1L, 2L))
    check(Library.byDay(list, ZoneId.of("America/New_York")).first().first == LocalDate.of(1970, 1, 2)) { "local day" }
    check(Library.albums(list).map { it.name to it.count } == listOf("Camera" to 1, "Pictures" to 2))
    check(Library.albums(list)[1].cover.id == 1L)
    check(Library.search(list, "pic CAT").map { it.id } == listOf(3L) && Library.search(list, " ").size == 3)
    check(Library.duration(61_000) == "1:01" && Library.duration(3_661_000) == "1:01:01" && Library.duration(900) == "0:00")
    check(Library.duration(-5000) == "0:00")
    println("GalleryCoreTest OK")
}
