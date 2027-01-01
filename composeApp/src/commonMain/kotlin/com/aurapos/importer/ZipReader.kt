package com.aurapos.importer

/** Just enough of the ZIP format to open an .xlsx file: stored and deflated entries. */
internal class ZipReader(private val data: ByteArray) {
    private class Entry(val method: Int, val compressed: Int, val size: Int, val offset: Int)

    private val entries: Map<String, Entry> = readDirectory()
    val names: Set<String> get() = entries.keys

    fun text(name: String): String? {
        val e = entries[name] ?: return null
        val start = e.offset + 30 + u16(e.offset + 26) + u16(e.offset + 28)
        val bytes = when (e.method) {
            0 -> data.copyOfRange(start, start + e.size)
            8 -> Inflate(data, start, start + e.compressed, e.size).run()
            else -> error("This file is compressed in a way that isn't supported. Save it again in Excel.")
        }
        return bytes.decodeToString()
    }

    private fun readDirectory(): Map<String, Entry> {
        var end = data.size - 22
        while (end >= 0 && u32(end) != 0x06054b50L) end--
        check(end >= 0) { "This file is damaged or isn't an Excel file." }
        var at = u32(end + 16).toInt()
        return buildMap {
            repeat(u16(end + 10)) {
                check(u32(at) == 0x02014b50L) { "This file is damaged or isn't an Excel file." }
                val size = u32(at + 24)
                check(size <= MAX_SIZE) { "This file is too big to import." }
                val nameLength = u16(at + 28)
                val name = data.decodeToString(at + 46, at + 46 + nameLength)
                put(name, Entry(u16(at + 10), u32(at + 20).toInt(), size.toInt(), u32(at + 42).toInt()))
                at += 46 + nameLength + u16(at + 30) + u16(at + 32)
            }
        }
    }

    private fun u16(at: Int): Int = (data[at].toInt() and 0xFF) or ((data[at + 1].toInt() and 0xFF) shl 8)
    private fun u32(at: Int): Long = u16(at).toLong() or (u16(at + 2).toLong() shl 16)

    private companion object { const val MAX_SIZE = 20L * 1024 * 1024 }
}

/** DEFLATE decompression (RFC 1951), following Mark Adler's "puff". */
private class Inflate(private val input: ByteArray, private var pos: Int, private val end: Int, size: Int) {
    private val out = ByteArray(size)
    private var written = 0
    private var bits = 0
    private var bitCount = 0

    private class Huffman(lengths: IntArray) {
        val count = IntArray(16)
        val symbol = IntArray(lengths.size)

        init {
            for (l in lengths) count[l]++
            val offset = IntArray(16)
            for (len in 1 until 15) offset[len + 1] = offset[len] + count[len]
            lengths.forEachIndexed { s, l -> if (l != 0) symbol[offset[l]++] = s }
        }
    }

    fun run(): ByteArray {
        do {
            val last = take(1)
            when (take(2)) {
                0 -> stored()
                1 -> codes(fixedLengths, fixedDistances)
                2 -> dynamic()
                else -> damaged()
            }
        } while (last == 0)
        if (written != out.size) damaged()
        return out
    }

    private fun damaged(): Nothing = error("This file is damaged or isn't an Excel file.")

    private fun take(need: Int): Int {
        var value = bits
        while (bitCount < need) {
            if (pos >= end) damaged()
            value = value or ((input[pos++].toInt() and 0xFF) shl bitCount)
            bitCount += 8
        }
        bits = value ushr need
        bitCount -= need
        return value and ((1 shl need) - 1)
    }

    private fun decode(h: Huffman): Int {
        var code = 0
        var first = 0
        var index = 0
        for (len in 1..15) {
            code = code or take(1)
            val count = h.count[len]
            if (code - count < first) return h.symbol[index + code - first]
            index += count
            first = (first + count) shl 1
            code = code shl 1
        }
        damaged()
    }

    private fun stored() {
        bits = 0
        bitCount = 0
        if (pos + 4 > end) damaged()
        val length = (input[pos].toInt() and 0xFF) or ((input[pos + 1].toInt() and 0xFF) shl 8)
        pos += 4
        if (pos + length > end || written + length > out.size) damaged()
        input.copyInto(out, written, pos, pos + length)
        pos += length
        written += length
    }

    private fun codes(lengths: Huffman, distances: Huffman) {
        while (true) {
            var symbol = decode(lengths)
            if (symbol < 256) {
                if (written >= out.size) damaged()
                out[written++] = symbol.toByte()
            } else if (symbol == 256) {
                return
            } else {
                symbol -= 257
                if (symbol >= 29) damaged()
                val length = LENGTH_BASE[symbol] + take(LENGTH_EXTRA[symbol])
                val d = decode(distances)
                if (d >= 30) damaged()
                val distance = DISTANCE_BASE[d] + take(DISTANCE_EXTRA[d])
                if (distance > written || written + length > out.size) damaged()
                repeat(length) { out[written] = out[written - distance]; written++ }
            }
        }
    }

    private fun dynamic() {
        val literals = take(5) + 257
        val distances = take(5) + 1
        val codeCount = take(4) + 4
        val codeLengths = IntArray(19)
        for (i in 0 until codeCount) codeLengths[ORDER[i]] = take(3)
        val codeTable = Huffman(codeLengths)
        val lengths = IntArray(literals + distances)
        var i = 0
        while (i < lengths.size) {
            val symbol = decode(codeTable)
            if (symbol < 16) {
                lengths[i++] = symbol
                continue
            }
            var value = 0
            val times = when (symbol) {
                16 -> { if (i == 0) damaged(); value = lengths[i - 1]; 3 + take(2) }
                17 -> 3 + take(3)
                else -> 11 + take(7)
            }
            if (i + times > lengths.size) damaged()
            repeat(times) { lengths[i++] = value }
        }
        codes(Huffman(lengths.copyOfRange(0, literals)), Huffman(lengths.copyOfRange(literals, lengths.size)))
    }

    private companion object {
        val LENGTH_BASE = intArrayOf(3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258)
        val LENGTH_EXTRA = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0)
        val DISTANCE_BASE = intArrayOf(1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193, 257, 385, 513, 769, 1025, 1537, 2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577)
        val DISTANCE_EXTRA = intArrayOf(0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13)
        val ORDER = intArrayOf(16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15)

        val fixedLengths = Huffman(IntArray(288) { if (it < 144) 8 else if (it < 256) 9 else if (it < 280) 7 else 8 })
        val fixedDistances = Huffman(IntArray(30) { 5 })
    }
}
