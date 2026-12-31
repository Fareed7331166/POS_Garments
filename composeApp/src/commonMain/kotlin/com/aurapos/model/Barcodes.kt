package com.aurapos.model

/** SKU / barcode generation and Code 128 (set B) encoding for printed labels. */
object Barcodes {

    /** A SKU is used as the Firestore document id and printed as a barcode, so keep it plain ASCII. */
    fun clean(text: String): String =
        text.trim().uppercase().filter { it in 'A'..'Z' || it in '0'..'9' || it == '-' }.take(24)

    /** 8-digit numeric SKUs, unique among [taken]. Numbers scan fast and are easy to type. */
    fun newSkus(count: Int, taken: Set<String>, random: kotlin.random.Random = kotlin.random.Random.Default): List<String> {
        val out = LinkedHashSet<String>()
        while (out.size < count) {
            val sku = random.nextInt(10_000_000, 100_000_000).toString()
            if (sku !in taken) out += sku
        }
        return out.toList()
    }

    private val PATTERNS = (
        "212222 222122 222221 121223 121322 131222 122213 122312 132212 221213 221312 231212 112232 122132 122231 113222 " +
        "123122 123221 223211 221132 221231 213212 223112 312131 311222 321122 321221 312212 322112 322211 212123 212321 " +
        "232121 111323 131123 131321 112313 132113 132311 211313 231113 231311 112133 112331 132131 113123 113321 133121 " +
        "313121 211331 231131 213113 213311 213131 311123 311321 331121 312113 312311 332111 314111 221411 431111 111224 " +
        "111422 121124 121421 141122 141221 112214 112412 122114 122411 142112 142211 241211 221114 413111 241112 134111 " +
        "111242 121142 121241 114212 124112 124211 411212 421112 421211 212141 214121 412121 111143 111341 131141 114113 " +
        "114311 411113 411311 113141 114131 311141 411131 211412 211214 211232 2331112"
        ).split(" ")

    private const val START_B = 104
    private const val STOP = 106

    /** Symbol values including start, checksum and stop. */
    fun code128Values(text: String): List<Int> {
        require(text.isNotEmpty() && text.all { it.code in 32..126 }) { "Code 128 B needs printable ASCII" }
        val data = text.map { it.code - 32 }
        val checksum = (START_B + data.withIndex().sumOf { (i, v) -> v * (i + 1) }) % 103
        return listOf(START_B) + data + checksum + STOP
    }

    /** Alternating bar / space widths in modules, starting with a bar. */
    fun code128Widths(text: String): List<Int> = code128Values(text).flatMap { v -> PATTERNS[v].map { it - '0' } }

    fun svg(text: String, height: Int = 40): String {
        var x = 10 // quiet zone
        val bars = StringBuilder()
        code128Widths(text).forEachIndexed { i, w ->
            if (i % 2 == 0) bars.append("""<rect x="$x" y="0" width="$w" height="$height"/>""")
            x += w
        }
        val width = x + 10
        return """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 $width $height" width="${width * 1.3}" height="$height">$bars</svg>"""
    }
}
