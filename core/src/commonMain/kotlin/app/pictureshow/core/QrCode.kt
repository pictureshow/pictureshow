/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

/**
 * AUTH-05: URL opened on a phone when scanning the TV's Quick Connect QR code.
 * Jellyfin web's `/web/#/quickconnect?code=<CODE>` prefills the approval input so the viewer only taps Authorize.
 * Returns null if the server address is not HTTP(S) or the code is invalid.
 */
fun quickConnectApprovalUrl(serverUrl: String, code: String): String? {
    if (serverHeaderOrigin(serverUrl) == null) return null
    val normalized = normalizeQuickConnectCode(code)
    if (!validQuickConnectCode(normalized)) return null
    val base = serverUrl.trim().trimEnd('/')
    return "$base/web/#/quickconnect?code=$normalized"
}

/** CAT-14: normalize the first non-blank transcript returned by Android TV speech recognition, or null if none. */
fun voiceSearchQuery(results: List<String>?): String? {
    val first = results.orEmpty().firstNotNullOfOrNull { normalizeSearch(it).takeIf(String::isNotEmpty) }
    return first
}

/** Square binary QR matrix (true = dark module, false = light module), without quiet zone. */
class QrMatrix(val size: Int, private val modules: BooleanArray) {
    init {
        require(size > 0 && modules.size == size * size)
    }

    operator fun get(x: Int, y: Int): Boolean = modules[y * size + x]
}

/**
 * Pure-Kotlin ISO/IEC 18004 QR Code Model 2 encoder (Byte mode, Error Correction Level M, Versions 1..10).
 * Supports UTF-8 payloads up to 213 bytes — sufficient for server URLs with reverse-proxy paths and Quick Connect codes.
 * Returns null if [text] is empty or exceeds Version 10-M capacity.
 */
fun encodeQrCode(text: String): QrMatrix? {
    val payload = text.encodeToByteArray()
    if (payload.isEmpty()) return null
    val spec = VERSION_SPECS.firstOrNull { payload.size <= it.maxPayloadBytes } ?: return null
    val dataCodewords = buildDataCodewords(payload, spec)
    val interleaved = interleaveWithEc(dataCodewords, spec)
    val size = spec.version * 4 + 17
    val base = BooleanArray(size * size)
    val functionMask = BooleanArray(size * size)
    placeFunctionPatterns(spec.version, size, base, functionMask)
    placeDataBits(interleaved, size, base, functionMask)
    var bestMask = 0
    var bestPenalty = Int.MAX_VALUE
    var bestModules = BooleanArray(0)
    for (mask in 0..7) {
        val candidate = applyMask(base, functionMask, size, mask)
        writeFormatInfo(candidate, size, mask)
        if (spec.version >= 7) writeVersionInfo(candidate, size, spec.version)
        val penalty = evaluatePenalty(candidate, size)
        if (penalty < bestPenalty) {
            bestPenalty = penalty
            bestMask = mask
            bestModules = candidate
        }
    }
    // Keep bestMask referenced cleanly while returning the lowest-penalty matrix.
    check(bestMask in 0..7)
    return QrMatrix(size, bestModules)
}

private data class VersionSpec(
    val version: Int,
    val totalDataBytes: Int,
    val ecBytesPerBlock: Int,
    val group1Blocks: Int,
    val group1DataBytes: Int,
    val group2Blocks: Int,
    val group2DataBytes: Int
) {
    val countBits: Int get() = if (version <= 9) 8 else 16
    val maxPayloadBytes: Int get() = totalDataBytes - (4 + countBits + 7) / 8
}

// ISO/IEC 18004 Table 9, Error Correction Level M (15% recovery), Versions 1..10.
private val VERSION_SPECS = listOf(
    VersionSpec(version = 1, totalDataBytes = 16, ecBytesPerBlock = 10, group1Blocks = 1, group1DataBytes = 16, group2Blocks = 0, group2DataBytes = 0),
    VersionSpec(version = 2, totalDataBytes = 28, ecBytesPerBlock = 16, group1Blocks = 1, group1DataBytes = 28, group2Blocks = 0, group2DataBytes = 0),
    VersionSpec(version = 3, totalDataBytes = 44, ecBytesPerBlock = 26, group1Blocks = 1, group1DataBytes = 44, group2Blocks = 0, group2DataBytes = 0),
    VersionSpec(version = 4, totalDataBytes = 64, ecBytesPerBlock = 18, group1Blocks = 2, group1DataBytes = 32, group2Blocks = 0, group2DataBytes = 0),
    VersionSpec(version = 5, totalDataBytes = 86, ecBytesPerBlock = 24, group1Blocks = 2, group1DataBytes = 43, group2Blocks = 0, group2DataBytes = 0),
    VersionSpec(version = 6, totalDataBytes = 108, ecBytesPerBlock = 16, group1Blocks = 4, group1DataBytes = 27, group2Blocks = 0, group2DataBytes = 0),
    VersionSpec(version = 7, totalDataBytes = 124, ecBytesPerBlock = 18, group1Blocks = 4, group1DataBytes = 31, group2Blocks = 0, group2DataBytes = 0),
    VersionSpec(version = 8, totalDataBytes = 154, ecBytesPerBlock = 22, group1Blocks = 2, group1DataBytes = 38, group2Blocks = 2, group2DataBytes = 39),
    VersionSpec(version = 9, totalDataBytes = 182, ecBytesPerBlock = 22, group1Blocks = 3, group1DataBytes = 36, group2Blocks = 2, group2DataBytes = 37),
    VersionSpec(version = 10, totalDataBytes = 216, ecBytesPerBlock = 26, group1Blocks = 4, group1DataBytes = 43, group2Blocks = 1, group2DataBytes = 44)
)

private val ALIGNMENT_CENTERS = arrayOf(
    intArrayOf(),
    intArrayOf(),
    intArrayOf(6, 18),
    intArrayOf(6, 22),
    intArrayOf(6, 26),
    intArrayOf(6, 30),
    intArrayOf(6, 34),
    intArrayOf(6, 22, 38),
    intArrayOf(6, 24, 42),
    intArrayOf(6, 26, 46),
    intArrayOf(6, 28, 50)
)

private fun buildDataCodewords(payload: ByteArray, spec: VersionSpec): IntArray {
    val bits = ArrayList<Int>(spec.totalDataBytes * 8)
    fun appendBits(value: Int, length: Int) {
        for (shift in length - 1 downTo 0) {
            bits.add((value ushr shift) and 1)
        }
    }
    // Mode indicator: Byte mode = 0100.
    appendBits(0b0100, 4)
    appendBits(payload.size, spec.countBits)
    for (b in payload) {
        appendBits(b.toInt() and 0xFF, 8)
    }
    val totalBits = spec.totalDataBytes * 8
    val terminator = minOf(4, totalBits - bits.size)
    appendBits(0, terminator)
    while (bits.size % 8 != 0) bits.add(0)
    val bytes = IntArray(spec.totalDataBytes)
    var byteIndex = 0
    var i = 0
    while (i < bits.size) {
        var acc = 0
        for (bit in 0 until 8) {
            acc = (acc shl 1) or bits[i + bit]
        }
        bytes[byteIndex++] = acc
        i += 8
    }
    var padToggle = false
    while (byteIndex < spec.totalDataBytes) {
        bytes[byteIndex++] = if (!padToggle) 0xEC else 0x11
        padToggle = !padToggle
    }
    return bytes
}

private fun interleaveWithEc(data: IntArray, spec: VersionSpec): IntArray {
    val dataBlocks = ArrayList<IntArray>(spec.group1Blocks + spec.group2Blocks)
    val ecBlocks = ArrayList<IntArray>(spec.group1Blocks + spec.group2Blocks)
    var offset = 0
    val generator = rsGenerator(spec.ecBytesPerBlock)
    repeat(spec.group1Blocks) {
        val block = data.copyOfRange(offset, offset + spec.group1DataBytes)
        offset += spec.group1DataBytes
        dataBlocks.add(block)
        ecBlocks.add(rsRemainder(block, generator))
    }
    repeat(spec.group2Blocks) {
        val block = data.copyOfRange(offset, offset + spec.group2DataBytes)
        offset += spec.group2DataBytes
        dataBlocks.add(block)
        ecBlocks.add(rsRemainder(block, generator))
    }
    val maxDataLen = maxOf(spec.group1DataBytes, spec.group2DataBytes)
    val out = IntArray(spec.totalDataBytes + ecBlocks.size * spec.ecBytesPerBlock)
    var outIndex = 0
    for (col in 0 until maxDataLen) {
        for (block in dataBlocks) {
            if (col < block.size) out[outIndex++] = block[col]
        }
    }
    for (col in 0 until spec.ecBytesPerBlock) {
        for (ec in ecBlocks) {
            out[outIndex++] = ec[col]
        }
    }
    return out
}

// GF(256) with primitive polynomial x^8 + x^4 + x^3 + x^2 + 1 (0x11D).
private fun gfMul(a: Int, b: Int): Int {
    var x = a
    var y = b
    var res = 0
    while (y != 0) {
        if ((y and 1) != 0) res = res xor x
        x = x shl 1
        if ((x and 0x100) != 0) x = x xor 0x11D
        y = y ushr 1
    }
    return res
}

private fun rsGenerator(degree: Int): IntArray {
    var poly = intArrayOf(1)
    var root = 1
    repeat(degree) {
        val next = IntArray(poly.size + 1)
        for (i in poly.indices) {
            next[i] = next[i] xor poly[i]
            next[i + 1] = next[i + 1] xor gfMul(poly[i], root)
        }
        poly = next
        root = gfMul(root, 2)
    }
    return poly
}

private fun rsRemainder(data: IntArray, generator: IntArray): IntArray {
    val ecLen = generator.size - 1
    val rem = IntArray(ecLen)
    for (byte in data) {
        val factor = byte xor rem[0]
        for (i in 0 until ecLen - 1) {
            rem[i] = rem[i + 1] xor gfMul(generator[i + 1], factor)
        }
        rem[ecLen - 1] = gfMul(generator[ecLen], factor)
    }
    return rem
}

private fun placeFunctionPatterns(version: Int, size: Int, modules: BooleanArray, isFunc: BooleanArray) {
    fun setFunc(x: Int, y: Int, dark: Boolean) {
        if (x in 0 until size && y in 0 until size) {
            modules[y * size + x] = dark
            isFunc[y * size + x] = true
        }
    }

    fun placeFinder(cx: Int, cy: Int) {
        for (dy in -4..4) {
            for (dx in -4..4) {
                val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                val dark = dist != 2 && dist != 4
                setFunc(cx + dx, cy + dy, dark)
            }
        }
    }

    placeFinder(3, 3)
    placeFinder(size - 4, 3)
    placeFinder(3, size - 4)

    // Timing patterns.
    for (i in 8 until size - 8) {
        val dark = i % 2 == 0
        setFunc(i, 6, dark)
        setFunc(6, i, dark)
    }

    // Alignment patterns.
    val centers = ALIGNMENT_CENTERS[version]
    for (cy in centers) {
        for (cx in centers) {
            val overlapsFinder = (cx == 6 && cy == 6) ||
                (cx == 6 && cy == size - 7) ||
                (cx == size - 7 && cy == 6)
            if (!overlapsFinder) {
                for (dy in -2..2) {
                    for (dx in -2..2) {
                        val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                        setFunc(cx + dx, cy + dy, dist != 1)
                    }
                }
            }
        }
    }

    // Reserve format information areas + dark module.
    for (i in 0..8) {
        if (i != 6) {
            setFunc(8, i, false)
            setFunc(i, 8, false)
        }
    }
    for (i in 0 until 8) {
        setFunc(size - 1 - i, 8, false)
    }
    for (i in 0 until 7) {
        setFunc(8, size - 1 - i, false)
    }
    setFunc(8, size - 8, true)

    // Reserve version information areas for Versions 7..10.
    if (version >= 7) {
        for (i in 0 until 6) {
            for (j in 0 until 3) {
                setFunc(size - 11 + j, i, false)
                setFunc(i, size - 11 + j, false)
            }
        }
    }
}

private fun placeDataBits(codewords: IntArray, size: Int, modules: BooleanArray, isFunc: BooleanArray) {
    val totalBits = codewords.size * 8
    var bitIndex = 0
    var upward = true
    var right = size - 1
    while (right >= 1) {
        if (right == 6) right = 5
        for (step in 0 until size) {
            val y = if (upward) size - 1 - step else step
            for (dx in 0..1) {
                val x = right - dx
                val idx = y * size + x
                if (!isFunc[idx]) {
                    val dark = if (bitIndex < totalBits) {
                        ((codewords[bitIndex ushr 3] ushr (7 - (bitIndex and 7))) and 1) != 0
                    } else {
                        false
                    }
                    modules[idx] = dark
                    bitIndex++
                }
            }
        }
        upward = !upward
        right -= 2
    }
}

private fun applyMask(base: BooleanArray, isFunc: BooleanArray, size: Int, mask: Int): BooleanArray {
    val out = base.copyOf()
    for (y in 0 until size) {
        for (x in 0 until size) {
            val idx = y * size + x
            if (isFunc[idx]) continue
            val invert = when (mask) {
                0 -> (x + y) % 2 == 0
                1 -> y % 2 == 0
                2 -> x % 3 == 0
                3 -> (x + y) % 3 == 0
                4 -> ((y / 2) + (x / 3)) % 2 == 0
                5 -> ((x * y) % 2) + ((x * y) % 3) == 0
                6 -> (((x * y) % 2) + ((x * y) % 3)) % 2 == 0
                else -> (((x + y) % 2) + ((x * y) % 3)) % 2 == 0
            }
            if (invert) out[idx] = !out[idx]
        }
    }
    return out
}

// EC level M indicator is 00 (2 bits), followed by 3-bit mask.
private fun formatBitsForM(mask: Int): Int {
    val data = (0b00 shl 3) or (mask and 0x7)
    var rem = data
    repeat(10) {
        rem = (rem shl 1) xor ((rem ushr 9) * 0x537)
    }
    return ((data shl 10) or rem) xor 0x5412
}

private fun writeFormatInfo(modules: BooleanArray, size: Int, mask: Int) {
    val bits = formatBitsForM(mask)
    fun bit(i: Int): Boolean = ((bits ushr i) and 1) != 0

    // Top-left copy (around top-left finder).
    for (i in 0..5) modules[i * size + 8] = bit(i)
    modules[7 * size + 8] = bit(6)
    modules[8 * size + 8] = bit(7)
    modules[8 * size + 7] = bit(8)
    for (i in 9..14) modules[8 * size + (14 - i)] = bit(i)

    // Split copy (top-right + bottom-left).
    for (i in 0..7) modules[8 * size + (size - 1 - i)] = bit(i)
    for (i in 8..14) modules[(size - 15 + i) * size + 8] = bit(i)
    modules[(size - 8) * size + 8] = true
}

private fun versionBits(version: Int): Int {
    var rem = version
    repeat(12) {
        rem = (rem shl 1) xor ((rem ushr 11) * 0x1F25)
    }
    return (version shl 12) or rem
}

private fun writeVersionInfo(modules: BooleanArray, size: Int, version: Int) {
    val bits = versionBits(version)
    for (i in 0 until 18) {
        val dark = ((bits ushr i) and 1) != 0
        val a = size - 11 + i % 3
        val b = i / 3
        modules[b * size + a] = dark
        modules[a * size + b] = dark
    }
}

private fun evaluatePenalty(modules: BooleanArray, size: Int): Int {
    var penalty = 0
    // Rule 1: runs of 5+ same-color modules in rows and columns.
    for (y in 0 until size) {
        var runColor = modules[y * size]
        var runLen = 1
        for (x in 1 until size) {
            val c = modules[y * size + x]
            if (c == runColor) {
                runLen++
            } else {
                if (runLen >= 5) penalty += 3 + (runLen - 5)
                runColor = c
                runLen = 1
            }
        }
        if (runLen >= 5) penalty += 3 + (runLen - 5)
    }
    for (x in 0 until size) {
        var runColor = modules[x]
        var runLen = 1
        for (y in 1 until size) {
            val c = modules[y * size + x]
            if (c == runColor) {
                runLen++
            } else {
                if (runLen >= 5) penalty += 3 + (runLen - 5)
                runColor = c
                runLen = 1
            }
        }
        if (runLen >= 5) penalty += 3 + (runLen - 5)
    }
    // Rule 2: 2x2 blocks of same color.
    for (y in 0 until size - 1) {
        for (x in 0 until size - 1) {
            val c = modules[y * size + x]
            if (c == modules[y * size + x + 1] &&
                c == modules[(y + 1) * size + x] &&
                c == modules[(y + 1) * size + x + 1]
            ) {
                penalty += 3
            }
        }
    }
    // Rule 3: finder-like patterns 10111010000 or 00001011101.
    for (y in 0 until size) {
        for (x in 0..size - 11) {
            if (matchesFinderLikeRow(modules, size, x, y)) penalty += 40
        }
    }
    for (x in 0 until size) {
        for (y in 0..size - 11) {
            if (matchesFinderLikeCol(modules, size, x, y)) penalty += 40
        }
    }
    // Rule 4: balance of dark vs light modules.
    var darkCount = 0
    for (m in modules) if (m) darkCount++
    val total = size * size
    val k = kotlin.math.abs(darkCount * 20 - total * 10) / total
    penalty += k * 10
    return penalty
}

private fun matchesFinderLikeRow(modules: BooleanArray, size: Int, x: Int, y: Int): Boolean {
    val row = y * size + x
    val pat1 = modules[row] && !modules[row + 1] && modules[row + 2] && modules[row + 3] &&
        modules[row + 4] && !modules[row + 5] && modules[row + 6] &&
        !modules[row + 7] && !modules[row + 8] && !modules[row + 9] && !modules[row + 10]
    val pat2 = !modules[row] && !modules[row + 1] && !modules[row + 2] && !modules[row + 3] &&
        modules[row + 4] && !modules[row + 5] && modules[row + 6] && modules[row + 7] &&
        modules[row + 8] && !modules[row + 9] && modules[row + 10]
    return pat1 || pat2
}

private fun matchesFinderLikeCol(modules: BooleanArray, size: Int, x: Int, y: Int): Boolean {
    fun at(offset: Int) = modules[(y + offset) * size + x]
    val pat1 = at(0) && !at(1) && at(2) && at(3) && at(4) && !at(5) && at(6) &&
        !at(7) && !at(8) && !at(9) && !at(10)
    val pat2 = !at(0) && !at(1) && !at(2) && !at(3) && at(4) && !at(5) && at(6) &&
        at(7) && at(8) && !at(9) && at(10)
    return pat1 || pat2
}
