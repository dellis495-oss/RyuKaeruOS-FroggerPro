// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Zero-dependency pure-Kotlin QR Code encoder (ISO/IEC 18004 Byte mode, EC Levels L/M/Q/H, Versions 1-9)
// plus structured payload builders (Wi-Fi, vCard, Geo, TOTP/OTPAuth).
package org.froggerpro.dolphy

import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

data class QrMatrix(val size: Int, val modules: BooleanArray) {
    fun get(x: Int, y: Int): Boolean = modules[y * size + x]
}

enum class QrEcLevel(val label: String, val formatBits: Int) {
    L("L (7%)", 0b01),
    M("M (15%)", 0b00),
    Q("Q (25%)", 0b11),
    H("H (30%)", 0b10),
}

enum class QrPayloadMode(val label: String) {
    PLAIN("Plain / URL"),
    WIFI("Wi-Fi Config"),
    VCARD("vCard"),
    GEO("Geo Coords"),
    TOTP("TOTP / OTPAuth"),
}

object QrEncoder {
    private data class EcBlockSpec(
        val ecPerBlock: Int,
        val g1Blocks: Int,
        val g1DataCw: Int,
        val g2Blocks: Int = 0,
        val g2DataCw: Int = 0,
    ) {
        val totalDataCw: Int get() = g1Blocks * g1DataCw + g2Blocks * g2DataCw
    }

    private val ALIGN_POSITIONS: Map<Int, IntArray> = mapOf(
        1 to intArrayOf(),
        2 to intArrayOf(6, 18),
        3 to intArrayOf(6, 22),
        4 to intArrayOf(6, 26),
        5 to intArrayOf(6, 30),
        6 to intArrayOf(6, 34),
        7 to intArrayOf(6, 22, 38),
        8 to intArrayOf(6, 24, 42),
        9 to intArrayOf(6, 26, 46),
    )

    private val BLOCK_SPECS: Map<Pair<Int, QrEcLevel>, EcBlockSpec> = mapOf(
        (1 to QrEcLevel.L) to EcBlockSpec(7, 1, 19),
        (1 to QrEcLevel.M) to EcBlockSpec(10, 1, 16),
        (1 to QrEcLevel.Q) to EcBlockSpec(13, 1, 13),
        (1 to QrEcLevel.H) to EcBlockSpec(17, 1, 9),

        (2 to QrEcLevel.L) to EcBlockSpec(10, 1, 34),
        (2 to QrEcLevel.M) to EcBlockSpec(16, 1, 28),
        (2 to QrEcLevel.Q) to EcBlockSpec(22, 1, 22),
        (2 to QrEcLevel.H) to EcBlockSpec(28, 1, 16),

        (3 to QrEcLevel.L) to EcBlockSpec(15, 1, 55),
        (3 to QrEcLevel.M) to EcBlockSpec(26, 1, 44),
        (3 to QrEcLevel.Q) to EcBlockSpec(18, 2, 17),
        (3 to QrEcLevel.H) to EcBlockSpec(22, 2, 13),

        (4 to QrEcLevel.L) to EcBlockSpec(20, 1, 80),
        (4 to QrEcLevel.M) to EcBlockSpec(18, 2, 32),
        (4 to QrEcLevel.Q) to EcBlockSpec(26, 2, 24),
        (4 to QrEcLevel.H) to EcBlockSpec(16, 4, 9),

        (5 to QrEcLevel.L) to EcBlockSpec(26, 1, 108),
        (5 to QrEcLevel.M) to EcBlockSpec(24, 2, 43),
        (5 to QrEcLevel.Q) to EcBlockSpec(18, 2, 15, 2, 16),
        (5 to QrEcLevel.H) to EcBlockSpec(22, 2, 11, 2, 12),

        (6 to QrEcLevel.L) to EcBlockSpec(18, 2, 68),
        (6 to QrEcLevel.M) to EcBlockSpec(16, 4, 27),
        (6 to QrEcLevel.Q) to EcBlockSpec(24, 4, 19),
        (6 to QrEcLevel.H) to EcBlockSpec(28, 4, 15),

        (7 to QrEcLevel.L) to EcBlockSpec(20, 2, 78),
        (7 to QrEcLevel.M) to EcBlockSpec(18, 4, 31),
        (7 to QrEcLevel.Q) to EcBlockSpec(18, 2, 14, 4, 15),
        (7 to QrEcLevel.H) to EcBlockSpec(26, 4, 13, 1, 14),

        (8 to QrEcLevel.L) to EcBlockSpec(24, 2, 97),
        (8 to QrEcLevel.M) to EcBlockSpec(22, 2, 38, 2, 39),
        (8 to QrEcLevel.Q) to EcBlockSpec(22, 4, 18, 2, 19),
        (8 to QrEcLevel.H) to EcBlockSpec(26, 4, 14, 2, 15),

        (9 to QrEcLevel.L) to EcBlockSpec(30, 2, 116),
        (9 to QrEcLevel.M) to EcBlockSpec(22, 3, 36, 2, 37),
        (9 to QrEcLevel.Q) to EcBlockSpec(20, 4, 16, 4, 17),
        (9 to QrEcLevel.H) to EcBlockSpec(24, 4, 12, 4, 13),
    )

    // ---- Structured Payload Builders ----

    private fun escapeWifiField(s: String): String = buildString(s.length) {
        for (ch in s) {
            if (ch == '\\' || ch == ';' || ch == ',' || ch == ':' || ch == '"') append('\\')
            append(ch)
        }
    }

    fun buildWifiPayload(
        ssid: String,
        auth: WifiAuthType,
        password: String,
        hidden: Boolean = false,
    ): String {
        val t = auth.qrToken
        val s = escapeWifiField(ssid)
        val p = if (auth == WifiAuthType.OPEN) "" else escapeWifiField(password)
        val h = if (hidden) "true" else "false"
        return "WIFI:T:$t;S:$s;P:$p;H:$h;;"
    }

    fun buildVcardPayload(
        fullName: String,
        phone: String,
        email: String,
        org: String = "",
    ): String = NfcEngine.buildVcardPayload(fullName, phone, email, org)

    fun buildGeoPayload(lat: String, lon: String, label: String = ""): String {
        val cleanLat = lat.trim()
        val cleanLon = lon.trim()
        val cleanLabel = label.trim()
        return if (cleanLabel.isEmpty()) {
            "geo:$cleanLat,$cleanLon"
        } else {
            val enc = URLEncoder.encode(cleanLabel, "UTF-8").replace("+", "%20")
            "geo:$cleanLat,$cleanLon?q=$cleanLat,$cleanLon($enc)"
        }
    }

    fun buildTotpPayload(
        issuer: String,
        account: String,
        secretBase32: String,
        digits: Int = 6,
        period: Int = 30,
    ): String {
        val cleanIssuer = issuer.trim().ifEmpty { "KaeruOS" }
        val cleanAccount = account.trim().ifEmpty { "user" }
        val cleanSecret = secretBase32.uppercase(Locale.US).replace(Regex("[^A-Z2-7]"), "")
        val encIssuer = URLEncoder.encode(cleanIssuer, "UTF-8").replace("+", "%20")
        val encAccount = URLEncoder.encode(cleanAccount, "UTF-8").replace("+", "%20")
        val safeDigits = if (digits == 8) 8 else 6
        val safePeriod = period.coerceIn(10, 120)
        return "otpauth://totp/$encIssuer:$encAccount?secret=$cleanSecret&issuer=$encIssuer&digits=$safeDigits&period=$safePeriod"
    }

    fun maxBytesFor(ecLevel: QrEcLevel): Int =
        (BLOCK_SPECS[9 to ecLevel]?.totalDataCw ?: 136) - 2

    fun encode(text: String): QrMatrix? = encode(text, QrEcLevel.L)

    fun encode(text: String, ecLevel: QrEcLevel): QrMatrix? {
        val data = text.toByteArray(StandardCharsets.UTF_8)
        // Byte mode header = 4 bits mode + 8 bits len (V1..V9) = 12 bits -> need data.size + 2 codewords.
        var chosenVer = -1
        var chosenSpec: EcBlockSpec? = null
        for (v in 1..9) {
            val spec = BLOCK_SPECS[v to ecLevel] ?: continue
            if (data.size + 2 <= spec.totalDataCw) {
                chosenVer = v
                chosenSpec = spec
                break
            }
        }
        val spec = chosenSpec ?: return null
        val ver = chosenVer
        val size = 17 + 4 * ver

        // 1. Build bit buffer
        val bits = mutableListOf<Int>()
        fun appendBits(value: Int, count: Int) {
            for (i in count - 1 downTo 0) bits += (value ushr i) and 1
        }
        appendBits(0b0100, 4) // Byte mode
        appendBits(data.size, 8)
        for (b in data) appendBits(b.toInt() and 0xFF, 8)
        val maxBits = spec.totalDataCw * 8
        appendBits(0, minOf(4, maxBits - bits.size))
        while (bits.size % 8 != 0) bits += 0
        var padToggle = false
        while (bits.size < maxBits) {
            appendBits(if (padToggle) 0x11 else 0xEC, 8)
            padToggle = !padToggle
        }

        val dataCw = ByteArray(spec.totalDataCw) { i ->
            var v = 0
            for (b in 0..7) v = (v shl 1) or bits[i * 8 + b]
            v.toByte()
        }

        // 2. Reed-Solomon ECC & block interleaving across Group 1 and Group 2
        val dataBlocks = mutableListOf<ByteArray>()
        val ecBlocks = mutableListOf<ByteArray>()
        var offset = 0
        repeat(spec.g1Blocks) {
            val blk = dataCw.copyOfRange(offset, offset + spec.g1DataCw)
            offset += spec.g1DataCw
            dataBlocks += blk
            ecBlocks += rsEncode(blk, spec.ecPerBlock)
        }
        repeat(spec.g2Blocks) {
            val blk = dataCw.copyOfRange(offset, offset + spec.g2DataCw)
            offset += spec.g2DataCw
            dataBlocks += blk
            ecBlocks += rsEncode(blk, spec.ecPerBlock)
        }

        val maxBlockDataLen = maxOf(spec.g1DataCw, spec.g2DataCw)
        val totalCodewords = spec.totalDataCw + (spec.g1Blocks + spec.g2Blocks) * spec.ecPerBlock
        val fullCodewords = ByteArray(totalCodewords)
        var outIdx = 0
        for (i in 0 until maxBlockDataLen) {
            for (blk in dataBlocks) {
                if (i < blk.size) fullCodewords[outIdx++] = blk[i]
            }
        }
        for (i in 0 until spec.ecPerBlock) {
            for (ec in ecBlocks) {
                fullCodewords[outIdx++] = ec[i]
            }
        }

        // 3. Place function patterns
        val grid = BooleanArray(size * size)
        val isFunc = BooleanArray(size * size)
        fun setFunc(x: Int, y: Int, dark: Boolean) {
            if (x in 0 until size && y in 0 until size) {
                grid[y * size + x] = dark
                isFunc[y * size + x] = true
            }
        }

        // Finder patterns + separators
        fun drawFinder(cx: Int, cy: Int) {
            for (dy in -4..4) {
                for (dx in -4..4) {
                    val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                    setFunc(cx + dx, cy + dy, dist != 2 && dist != 4)
                }
            }
        }
        drawFinder(3, 3)
        drawFinder(size - 4, 3)
        drawFinder(3, size - 4)

        // Timing patterns
        for (i in 8 until size - 8) {
            setFunc(i, 6, i % 2 == 0)
            setFunc(6, i, i % 2 == 0)
        }

        // Alignment patterns (V2..V9, skipping the 3 finder corners)
        val align = ALIGN_POSITIONS[ver] ?: intArrayOf()
        if (align.size >= 2) {
            val first = align.first()
            val last = align.last()
            for (cy in align) {
                for (cx in align) {
                    if ((cx == first && cy == first) || (cx == first && cy == last) || (cx == last && cy == first)) {
                        continue
                    }
                    for (dy in -2..2) {
                        for (dx in -2..2) {
                            val d = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                            setFunc(cx + dx, cy + dy, d != 1)
                        }
                    }
                }
            }
        }

        // Reserve format info areas + dark module
        for (i in 0..8) {
            if (!isFunc[8 * size + i]) setFunc(i, 8, false)
            if (!isFunc[i * size + 8]) setFunc(8, i, false)
        }
        for (i in 0..7) {
            setFunc(size - 1 - i, 8, false)
            setFunc(8, size - 1 - i, false)
        }
        setFunc(8, size - 8, true)

        // Version information blocks for V7..V9 (18-bit BCH(18,6))
        if (ver >= 7) {
            val verBits = computeVersionBits(ver)
            for (i in 0 until 18) {
                val dark = ((verBits ushr i) and 1) == 1
                val a = size - 11 + (i % 3)
                val b = i / 3
                setFunc(a, b, dark)
                setFunc(b, a, dark)
            }
        }

        // 4. Zigzag data placement with mask pattern 0 ((row + col) % 2 == 0)
        var bitIdx = 0
        val totalBits = fullCodewords.size * 8
        var x = size - 1
        var upward = true
        while (x > 0) {
            if (x == 6) x--
            for (step in 0 until size) {
                val y = if (upward) size - 1 - step else step
                for (dx in 0..1) {
                    val xx = x - dx
                    if (!isFunc[y * size + xx]) {
                        val bit = if (bitIdx < totalBits) {
                            ((fullCodewords[bitIdx / 8].toInt() ushr (7 - (bitIdx % 8))) and 1) == 1
                        } else false
                        bitIdx++
                        val masked = if ((y + xx) % 2 == 0) !bit else bit
                        grid[y * size + xx] = masked
                    }
                }
            }
            x -= 2
            upward = !upward
        }

        // 5. Write 15-bit BCH format info for chosen EC level + Mask 0 (000)
        val fmt = computeFormatBits(ecLevel, mask = 0)
        for (i in 0..5) setFunc(8, i, ((fmt ushr i) and 1) == 1)
        setFunc(8, 7, ((fmt ushr 6) and 1) == 1)
        setFunc(8, 8, ((fmt ushr 7) and 1) == 1)
        setFunc(7, 8, ((fmt ushr 8) and 1) == 1)
        for (i in 9..14) setFunc(14 - i, 8, ((fmt ushr i) and 1) == 1)
        for (i in 0..7) setFunc(size - 1 - i, 8, ((fmt ushr i) and 1) == 1)
        for (i in 8..14) setFunc(8, size - 15 + i, ((fmt ushr i) and 1) == 1)

        return QrMatrix(size, grid)
    }

    private fun computeFormatBits(ecLevel: QrEcLevel, mask: Int): Int {
        val data = ((ecLevel.formatBits and 0x03) shl 3) or (mask and 0x07)
        var rem = data
        repeat(10) {
            rem = (rem shl 1) xor ((rem ushr 9) * 0x537)
        }
        return ((data shl 10) or rem) xor 0x5412
    }

    private fun computeVersionBits(version: Int): Int {
        var rem = version
        repeat(12) {
            rem = (rem shl 1) xor ((rem ushr 11) * 0x1F25)
        }
        return (version shl 12) or rem
    }

    private fun gfMul(a: Int, b: Int): Int {
        var x = a
        var y = b
        var r = 0
        while (y != 0) {
            if ((y and 1) != 0) r = r xor x
            x = x shl 1
            if ((x and 0x100) != 0) x = x xor 0x11D
            y = y ushr 1
        }
        return r
    }

    private fun rsGenerator(degree: Int): IntArray {
        var poly = intArrayOf(1)
        var root = 1
        for (i in 0 until degree) {
            val next = IntArray(poly.size + 1)
            for (j in poly.indices) {
                next[j] = next[j] xor poly[j]
                next[j + 1] = next[j + 1] xor gfMul(poly[j], root)
            }
            poly = next
            root = gfMul(root, 2)
        }
        return poly
    }

    private fun rsEncode(data: ByteArray, ecCount: Int): ByteArray {
        val gen = rsGenerator(ecCount)
        val rem = IntArray(ecCount)
        for (b in data) {
            val factor = (b.toInt() and 0xFF) xor rem[0]
            System.arraycopy(rem, 1, rem, 0, ecCount - 1)
            rem[ecCount - 1] = 0
            for (j in 0 until ecCount) {
                rem[j] = rem[j] xor gfMul(gen[j + 1], factor)
            }
        }
        return ByteArray(ecCount) { rem[it].toByte() }
    }
}
