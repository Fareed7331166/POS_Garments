package com.aurapos.importer

/**
 * Reads the first worksheet of an .xlsx file, or a .csv file, into rows of text. Written in plain
 * Kotlin so that it works the same on Android, iOS and the web.
 */
object SheetReader {
    fun read(bytes: ByteArray): List<List<String>> = when {
        bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() -> xlsx(bytes)
        // The old binary .xls format starts with D0 CF.
        bytes.size > 2 && bytes[0] == 0xD0.toByte() && bytes[1] == 0xCF.toByte() ->
            error("This is an old .xls file. In Excel, save it as .xlsx and try again.")
        else -> csv(bytes.decodeToString().removePrefix("\uFEFF"))
    }

    fun csv(text: String): List<List<String>> {
        val first = text.substringBefore('\n')
        val separator = listOf(',', ';', '\t').maxBy { c -> first.count { it == c } }
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (quoted) {
                if (c != '"') cell.append(c)
                else if (text.getOrNull(i + 1) == '"') { cell.append('"'); i++ }
                else quoted = false
            } else when (c) {
                '"' -> quoted = true
                separator -> { row.add(cell.toString()); cell.clear() }
                '\n' -> { row.add(cell.toString()); cell.clear(); rows.add(row); row = mutableListOf() }
                '\r' -> Unit
                else -> cell.append(c)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) { row.add(cell.toString()); rows.add(row) }
        return rows
    }

    private fun xlsx(bytes: ByteArray): List<List<String>> {
        val zip = ZipReader(bytes)
        val shared = zip.text("xl/sharedStrings.xml")?.let { xml -> elements(xml, "si").map { textOf(it.body) } }.orEmpty()
        val sheet = zip.names.filter { it.startsWith("xl/worksheets/") && it.endsWith(".xml") }
            .minByOrNull { name -> name.filter(Char::isDigit).toIntOrNull() ?: Int.MAX_VALUE }
            ?: error("There is no worksheet in this file.")
        val rows = mutableListOf<List<String>>()
        for (row in elements(zip.text(sheet)!!, "row")) {
            // Excel leaves out empty rows and cells, so positions come from the references.
            val number = attribute(row.attributes, "r")?.toIntOrNull() ?: (rows.size + 1)
            if (number > MAX_ROWS) error("The sheet has more than $MAX_ROWS rows. Split it into smaller files.")
            while (rows.size < number - 1) rows.add(emptyList())
            val cells = mutableListOf<String>()
            for (cell in elements(row.body, "c")) {
                val column = attribute(cell.attributes, "r")?.let(::columnIndex) ?: cells.size
                if (column > 200) continue
                while (cells.size < column) cells.add("")
                val value = elements(cell.body, "v").firstOrNull()?.body.orEmpty()
                cells.add(
                    when (attribute(cell.attributes, "t")) {
                        "s" -> value.toIntOrNull()?.let { shared.getOrNull(it) }.orEmpty()
                        "inlineStr" -> textOf(cell.body)
                        "str" -> unescape(value)
                        "b", "e" -> value
                        else -> plainNumber(value)
                    },
                )
            }
            rows.add(cells)
        }
        return rows
    }

    private const val MAX_ROWS = 5000

    private class Element(val attributes: String, val body: String)

    /** Every `<name ...>body</name>` or `<name .../>` in [xml], with or without a namespace prefix. */
    private fun elements(xml: String, name: String): List<Element> {
        val out = mutableListOf<Element>()
        val open = Regex("<(?:[A-Za-z0-9]+:)?$name(?=[\\s/>])([^>]*)>")
        var from = 0
        while (true) {
            val match = open.find(xml, from) ?: break
            val attributes = match.groupValues[1]
            val start = match.range.last + 1
            if (attributes.endsWith("/")) {
                out.add(Element(attributes.dropLast(1), ""))
                from = start
                continue
            }
            val prefix = match.value.substring(1).substringBefore(name)
            val close = "</$prefix$name>"
            val end = xml.indexOf(close, start)
            if (end < 0) break
            out.add(Element(attributes, xml.substring(start, end)))
            from = end + close.length
        }
        return out
    }

    private fun attribute(attributes: String, name: String): String? =
        Regex("(?:^|\\s)$name=\"([^\"]*)\"").find(attributes)?.groupValues?.get(1)

    /** Joins the text runs of a string, skipping Japanese reading hints. */
    private fun textOf(body: String): String =
        elements(body.replace(Regex("<rPh[\\s\\S]*?</rPh>"), ""), "t").joinToString("") { unescape(it.body) }

    private fun unescape(s: String): String =
        if ('&' !in s) s else Regex("&(#x?[0-9a-fA-F]+|amp|lt|gt|quot|apos);").replace(s) { m ->
            when (val e = m.groupValues[1]) {
                "amp" -> "&"; "lt" -> "<"; "gt" -> ">"; "quot" -> "\""; "apos" -> "'"
                else -> {
                    val code = if (e.startsWith("#x")) e.drop(2).toInt(16) else e.drop(1).toInt()
                    code.toChar().toString()
                }
            }
        }

    /** Excel stores 8964000123456 as 8.964000123456E12 and 1499.9 as 1499.9000000000001. */
    private fun plainNumber(value: String): String {
        val number = value.toDoubleOrNull() ?: return unescape(value)
        val hundredths = kotlin.math.round(number * 100).toLong()
        val whole = hundredths / 100
        val fraction = kotlin.math.abs(hundredths % 100)
        return if (fraction == 0L) whole.toString() else "$whole.${fraction.toString().padStart(2, '0')}"
    }

    private fun columnIndex(reference: String): Int {
        var n = 0
        for (c in reference) { if (c !in 'A'..'Z') break; n = n * 26 + (c - 'A' + 1) }
        return n - 1
    }
}
