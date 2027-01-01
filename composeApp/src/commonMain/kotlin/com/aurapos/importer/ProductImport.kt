package com.aurapos.importer

import com.aurapos.model.Barcodes
import com.aurapos.model.Category
import com.aurapos.model.Department
import com.aurapos.model.Product
import com.aurapos.model.Variant
import com.aurapos.util.newId
import com.aurapos.util.parseMoney

/** What an import file would add. Nothing is saved until the user confirms. */
data class ImportPlan(
    val products: List<Pair<Product, Map<String, Int>>> = emptyList(),
    val newCategories: List<Category> = emptyList(),
    /** Styles left alone because the shop already has them. */
    val existing: List<String> = emptyList(),
    val problems: List<String> = emptyList(),
) {
    val pieces: Int get() = products.sumOf { it.second.values.sum() }
    val variants: Int get() = products.sumOf { it.first.variants.size }
}

object ProductImport {
    const val MAX_ROWS = 2000
    private const val MAX_VARIANTS = 100

    /** Column titles, as written in the template, followed by other spellings that are accepted. */
    private val COLUMNS = listOf(
        "name" to listOf("product name", "name", "product", "item", "item name"),
        "style" to listOf("style code", "style", "article", "article code"),
        "brand" to listOf("brand"),
        "for" to listOf("for", "department", "gender"),
        "category" to listOf("category"),
        "size" to listOf("size"),
        "colour" to listOf("colour", "color"),
        "barcode" to listOf("barcode", "sku"),
        "stock" to listOf("stock", "quantity", "qty", "pieces"),
        "cost" to listOf("cost", "cost price", "purchase price"),
        "price" to listOf("price", "sale rate", "retail price"),
        "sale" to listOf("sale price", "discount price"),
        "season" to listOf("season"),
        "fabric" to listOf("fabric"),
    )

    val TEMPLATE_HEADERS = listOf(
        "Product name", "Style code", "Brand", "For", "Category", "Size", "Colour",
        "Barcode", "Stock", "Cost", "Price", "Sale price", "Season", "Fabric",
    )

    private class Row(val number: Int, val cells: List<String>, val columns: Map<String, Int>) {
        operator fun get(key: String): String = columns[key]?.let { cells.getOrNull(it) }?.trim().orEmpty()
    }

    fun plan(table: List<List<String>>, products: List<Product>, categories: List<Category>): ImportPlan {
        val header = table.firstOrNull()?.map { it.trim().lowercase().removeSuffix("*").trim() }
            ?: return ImportPlan(problems = listOf("The file is empty."))
        val columns = COLUMNS.mapNotNull { (key, names) ->
            header.indexOfFirst { it in names }.takeIf { it >= 0 }?.let { key to it }
        }.toMap()
        val missing = listOf("name" to "Product name", "category" to "Category", "price" to "Price")
            .filter { it.first !in columns }.map { it.second }
        if (missing.isNotEmpty()) return ImportPlan(problems = listOf("The first row needs these column titles: ${missing.joinToString()}."))

        val rows = table.drop(1).mapIndexed { i, cells -> Row(i + 2, cells, columns) }.filter { r -> r.cells.any { it.isNotBlank() } }
        if (rows.size > MAX_ROWS) return ImportPlan(problems = listOf("Import at most $MAX_ROWS rows at a time (this file has ${rows.size})."))

        val problems = mutableListOf<String>()
        val existing = mutableListOf<String>()
        val out = mutableListOf<Pair<Product, Map<String, Int>>>()
        val newCategories = mutableListOf<Category>()
        val taken = products.flatMap { p -> p.variants.map { it.sku } }.toMutableSet()
        // Typed barcodes are reserved first, so a generated one can never collide with them.
        val typed = rows.map { Barcodes.clean(it["barcode"]) }.filter { it.isNotBlank() }.toSet()

        // One row is one size and colour; rows with the same style code (or name) are one product.
        for ((_, group) in rows.groupBy { it["style"].ifBlank { it["name"] }.lowercase() }) {
            val first = group.first()
            val name = first["name"]
            val style = first["style"].uppercase()
            val clash = products.any { p ->
                if (style.isNotBlank()) p.styleCode.equals(style, true) else p.name.equals(name, true)
            }
            if (clash) { existing += style.ifBlank { name }; continue }

            val errors = mutableListOf<String>()
            fun fail(row: Row, why: String) { errors += "Row ${row.number}: $why" }
            fun money(key: String, title: String): Long {
                val text = first[key]
                if (text.isBlank()) return 0
                val value = parseMoney(text.replace(",", ""))
                if (value == null || value < 0) fail(first, "$title \"$text\" is not a number.")
                return value ?: 0
            }

            if (name.isBlank()) fail(first, "the product name is empty.")
            val categoryName = first["category"]
            if (categoryName.isBlank()) fail(first, "the category is empty.")
            val price = money("price", "Price")
            val cost = money("cost", "Cost")
            val sale = money("sale", "Sale price")
            if (price <= 0) fail(first, "the price must be above zero.")
            if (sale > 0 && sale >= price) fail(first, "the sale price must be lower than the price.")
            val departmentText = first["for"]
            val department = Department.entries.firstOrNull { it.label.equals(departmentText, true) }
            if (departmentText.isNotBlank() && department == null) {
                fail(first, "\"For\" must be one of ${Department.entries.joinToString { it.label }}.")
            }
            if (group.size > MAX_VARIANTS) fail(first, "a product can have at most $MAX_VARIANTS sizes and colours.")

            val variants = mutableListOf<Variant>()
            val opening = mutableMapOf<String, Int>()
            val mine = mutableSetOf<String>()
            for (row in group) {
                val size = row["size"]
                val colour = row["colour"]
                if (variants.any { it.size.equals(size, true) && it.color.equals(colour, true) }) fail(row, "this size and colour is listed twice.")
                val written = row["barcode"]
                var sku = Barcodes.clean(written)
                if (written.isNotBlank() && sku != written.uppercase()) fail(row, "barcode \"$written\" can only use letters, digits and - (up to 24).")
                if (sku.isBlank()) sku = Barcodes.newSkus(1, taken + typed + mine).first()
                else if (sku in taken || sku in mine) fail(row, "barcode $sku is already used.")
                mine += sku
                val stockText = row["stock"]
                val stock = if (stockText.isBlank()) 0 else stockText.replace(",", "").toIntOrNull()
                if (stock == null || stock !in 0..99_999) fail(row, "stock \"$stockText\" must be a whole number.")
                variants += Variant(sku, size, colour)
                opening[sku] = stock ?: 0
            }
            if (errors.isNotEmpty()) { problems += errors; continue }

            val category = (categories + newCategories).firstOrNull { it.name.equals(categoryName, true) }
                ?: Category(newId(), categoryName, categories.size + newCategories.size + 1).also { newCategories += it }
            taken += mine
            out += Product(
                id = newId(), name = name, styleCode = style, brand = first["brand"], department = department ?: Department.UNISEX,
                categoryId = category.id, season = first["season"], fabric = first["fabric"],
                price = price, salePrice = sale, costPrice = cost, variants = variants,
            ) to opening
        }
        return ImportPlan(out, newCategories, existing, problems)
    }
}
