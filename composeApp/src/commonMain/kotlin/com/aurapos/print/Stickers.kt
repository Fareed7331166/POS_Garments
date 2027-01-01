package com.aurapos.print

import com.aurapos.model.Barcodes
import com.aurapos.model.Product
import com.aurapos.model.Variant
import com.aurapos.util.money

/** Sticker roll sizes in millimetres. */
enum class StickerSize(val width: Int, val height: Int) {
    LARGE(50, 25), MEDIUM(40, 30), SMALL(38, 25);
    val label: String get() = "$width x $height mm"
}

data class Sticker(val store: String, val name: String, val detail: String, val price: String, val code: String)

object Stickers {
    fun of(product: Product, counts: List<Pair<Variant, Int>>, storeName: String): List<Sticker> = counts.flatMap { (v, n) ->
        val detail = listOf(product.styleCode, v.label).filter { it.isNotBlank() }.joinToString("  ")
        List(n) { Sticker(storeName, product.name, detail, product.sellingPrice.money(), v.sku) }
    }

    /** One page per sticker, the exact size of the sticker, for the printer's own driver. */
    fun html(stickers: List<Sticker>, size: StickerSize): String {
        val pages = stickers.joinToString("\n") { s ->
            // The bars stretch to the sticker's width; that keeps every bar in proportion.
            val bars = Barcodes.svg(s.code).replaceFirst("<svg ", "<svg preserveAspectRatio=\"none\" ")
            """<div class="s"><div class="store">${escape(s.store)}</div><div>${escape(s.name)}</div>""" +
                """<div>${escape(s.detail)}</div><div class="price">${escape(s.price)}</div>$bars<div>${escape(s.code)}</div></div>"""
        }
        return """<!doctype html><html><head><meta charset="utf-8"><title>Stickers</title><style>
            @page{size:${size.width}mm ${size.height}mm;margin:0}
            body{margin:0;font-family:Arial,sans-serif;color:#000}
            .s{width:${size.width}mm;height:${size.height}mm;box-sizing:border-box;padding:1mm 1.5mm;overflow:hidden;
               text-align:center;font-size:7pt;line-height:1.15;break-after:page}
            .s div{white-space:nowrap;overflow:hidden}
            .store{font-weight:700}.price{font-weight:700;font-size:10pt}
            svg{display:block;margin:0 auto;width:92%;height:${size.height / 3}mm}
            </style></head><body>$pages</body></html>"""
    }

    private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
