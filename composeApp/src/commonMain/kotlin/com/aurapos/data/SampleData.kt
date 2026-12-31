package com.aurapos.data

import com.aurapos.model.*

/** A small demo shop so every screen can be tried before entering real products. */
object SampleData {
    val categories = listOf("Shirts", "T-Shirts", "Jeans", "Kurta", "Women Suits", "Kids Wear", "Accessories")
        .mapIndexed { i, name -> Category(id = "cat-" + name.lowercase().replace(" ", "-"), name = name, sortOrder = i + 1) }

    val supplier = Supplier(name = "Sample Textiles (demo)", phone = "03000000000")

    private class Style(
        val code: String, val name: String, val category: String, val department: Department, val brand: String,
        val price: Long, val cost: Long, val sizes: List<String>, val colors: List<String>, val salePrice: Long = 0,
    )

    private val styles = listOf(
        Style("SH-101", "Oxford Formal Shirt", "cat-shirts", Department.MEN, "Aura", 2450, 1400, listOf("S", "M", "L", "XL"), listOf("White", "Sky Blue")),
        Style("TS-201", "Crew Neck T-Shirt", "cat-t-shirts", Department.MEN, "Basics", 990, 520, listOf("S", "M", "L"), listOf("Black", "White", "Olive"), salePrice = 790),
        Style("JN-301", "Slim Fit Jeans", "cat-jeans", Department.MEN, "Denim Co", 3200, 1900, listOf("30", "32", "34", "36"), listOf("Blue", "Black")),
        Style("KT-401", "Cotton Kurta", "cat-kurta", Department.MEN, "Aura", 2800, 1600, listOf("M", "L", "XL"), listOf("White", "Charcoal")),
        Style("WS-501", "Lawn 3-Piece Suit", "cat-women-suits", Department.WOMEN, "Gulbahar", 5400, 3300, listOf("S", "M", "L"), listOf("Teal", "Maroon")),
        Style("KD-601", "Kids Printed Frock", "cat-kids-wear", Department.GIRLS, "Little One", 1850, 1000, listOf("2-3Y", "4-5Y", "6-7Y"), listOf("Pink")),
        Style("AC-701", "Leather Belt", "cat-accessories", Department.UNISEX, "Aura", 1200, 650, listOf(""), listOf("Brown", "Black")),
    )

    /** Each product with its opening pieces. Barcodes are fixed so the demo is repeatable. */
    fun products(): List<Pair<Product, Map<String, Int>>> = styles.mapIndexed { n, s ->
        val variants = s.colors.flatMap { color -> s.sizes.map { size -> size to color } }
            .mapIndexed { i, (size, color) -> Variant(sku = "${2000 + n * 100 + i}0000".take(8), size = size, color = color) }
        Product(
            id = "sample-${s.code.lowercase()}", name = s.name, styleCode = s.code, brand = s.brand, department = s.department,
            categoryId = s.category, price = s.price * 100, salePrice = s.salePrice * 100, costPrice = s.cost * 100, variants = variants,
        ) to variants.mapIndexed { i, v -> v.sku to (3 + (i * 5 + n) % 7) }.toMap()
    }
}
