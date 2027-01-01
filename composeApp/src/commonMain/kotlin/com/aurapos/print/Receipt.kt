package com.aurapos.print

import com.aurapos.model.Voucher
import com.aurapos.model.AlterationJob
import com.aurapos.model.Barcodes
import com.aurapos.model.PaymentMethod
import com.aurapos.model.Product
import com.aurapos.model.Report
import com.aurapos.model.DrawerSummary
import com.aurapos.model.SaleReturn
import com.aurapos.model.Shift
import com.aurapos.model.Variant
import com.aurapos.model.Sale
import com.aurapos.model.SaleStatus
import com.aurapos.model.StoreSettings
import com.aurapos.util.fmt2
import com.aurapos.util.formatDate
import com.aurapos.util.formatDateTime
import com.aurapos.util.money

enum class Align { LEFT, CENTER, RIGHT }

data class ReceiptLine(val text: String, val align: Align = Align.LEFT, val bold: Boolean = false, val large: Boolean = false, val barcode: Boolean = false)

/** Printer-independent receipt: rendered as ESC/POS on Android/iOS and as HTML on the web. */
data class ReceiptDoc(val title: String, val lines: List<ReceiptLine>)

/* Display-width aware helpers (CJK characters take two columns on thermal printers). Adapted from ComposeXPOS. */
private fun isWide(ch: Char): Boolean = ch.code.let {
    it in 0x1100..0x11FF || it in 0x2E80..0xA4CF || it in 0xAC00..0xD7A3 || it in 0xF900..0xFAFF ||
        it in 0xFE30..0xFE6F || it in 0xFF00..0xFF60 || it in 0xFFE0..0xFFE6
}

fun displayWidth(text: String): Int = text.sumOf { if (isWide(it)) 2 else 1 }

fun truncate(text: String, max: Int): String {
    val sb = StringBuilder()
    var w = 0
    for (ch in text) {
        val cw = if (isWide(ch)) 2 else 1
        if (w + cw > max) break
        sb.append(ch); w += cw
    }
    return sb.toString()
}

fun twoColumns(left: String, right: String, width: Int): String {
    val r = truncate(right, width)
    val l = truncate(left, (width - displayWidth(r) - 1).coerceAtLeast(0))
    return l + " ".repeat((width - displayWidth(l) - displayWidth(r)).coerceAtLeast(1)) + r
}

fun wrap(text: String, width: Int): List<String> {
    val out = mutableListOf<String>()
    var line = ""
    for (word in text.trim().split(Regex("\\s+")).filter { it.isNotBlank() }) {
        val candidate = if (line.isEmpty()) word else "$line $word"
        if (displayWidth(candidate) <= width) line = candidate
        else {
            if (line.isNotEmpty()) out += line
            var rest = word
            while (displayWidth(rest) > width) { val part = truncate(rest, width); out += part; rest = rest.drop(part.length) }
            line = rest
        }
    }
    if (line.isNotEmpty()) out += line
    return out
}

object ReceiptBuilder {

    private fun MutableList<ReceiptLine>.header(s: StoreSettings, w: Int) {
        add(ReceiptLine(s.storeName, Align.CENTER, bold = true, large = true))
        if (s.tagline.isNotBlank()) add(ReceiptLine(s.tagline, Align.CENTER))
        wrap(s.address, w).forEach { add(ReceiptLine(it, Align.CENTER)) }
        listOf(s.phone, s.email).filter { it.isNotBlank() }.forEach { add(ReceiptLine(it, Align.CENTER)) }
        if (s.taxNumber.isNotBlank()) add(ReceiptLine("Tax no: ${s.taxNumber}", Align.CENTER))
        add(ReceiptLine("-".repeat(w)))
    }

    private fun MutableList<ReceiptLine>.pair(left: String, right: String, w: Int, bold: Boolean = false) =
        add(ReceiptLine(twoColumns(left, right, w), bold = bold))

    private fun width(s: StoreSettings) = s.paperWidth.coerceIn(24, 64)

    fun sale(sale: Sale, s: StoreSettings, title: String = "Sales receipt"): ReceiptDoc {
        val w = width(s)
        val dash = "-".repeat(w)
        val lines = buildList {
            header(s, w)
            add(ReceiptLine(title.uppercase(), Align.CENTER, bold = true))
            if (sale.status == SaleStatus.VOIDED) add(ReceiptLine("*** VOIDED ***", Align.CENTER, bold = true))
            pair("Invoice", sale.invoiceNo, w)
            pair("Date", sale.createdAt.formatDateTime(), w)
            pair("Customer", sale.customerName, w)
            if (sale.salespersonName.isNotBlank()) pair("Salesperson", sale.salespersonName, w)
            add(ReceiptLine(dash))
            sale.items.forEach { item ->
                wrap(item.displayName, w).forEach { add(ReceiptLine(it)) }
                pair("  ${item.quantity} x ${item.unitPrice.money()}", item.gross.money(), w)
                if (item.discount > 0) pair("  Discount", "-" + item.discount.money(), w)
            }
            add(ReceiptLine(dash))
            pair("Subtotal (${sale.itemCount} pcs)", sale.subtotal.money(), w)
            val discounts = sale.itemDiscount + sale.billDiscount
            if (discounts > 0) pair("Discount", "-" + discounts.money(), w)
            if (sale.pointsDiscount > 0) pair("Points (${sale.pointsRedeemed})", "-" + sale.pointsDiscount.money(), w)
            if (sale.tax > 0) pair((if (sale.taxInclusive) "incl. tax " else "Tax ") + "${sale.taxPercent.fmt2()}%", sale.tax.money(), w)
            pair("TOTAL", sale.total.money(), w, bold = true)
            sale.payments.forEach { p ->
                val label = when (p.method) {
                    PaymentMethod.CREDIT_NOTE -> "Credit note ${sale.creditNoteNo}"
                    PaymentMethod.VOUCHER -> "Voucher ${sale.voucherCode}"
                    else -> p.method.label
                }
                pair(label, p.amount.money(), w)
            }
            if (sale.change > 0) {
                pair("Cash tendered", sale.cashTendered.money(), w)
                pair("Change", sale.change.money(), w)
            }
            if (sale.pointsEarned > 0) pair("Points earned", sale.pointsEarned.toString(), w)
            add(ReceiptLine(dash))
            wrap(s.returnPolicy, w).forEach { add(ReceiptLine(it, Align.CENTER)) }
            wrap(s.receiptFooter, w).forEach { add(ReceiptLine(it, Align.CENTER)) }
            if (sale.invoiceNo.isNotBlank()) add(ReceiptLine(sale.invoiceNo, Align.CENTER, barcode = true))
        }
        return ReceiptDoc(title, lines)
    }

    /** Return slip; doubles as the credit note the customer brings back for an exchange. */
    fun saleReturn(r: SaleReturn, s: StoreSettings): ReceiptDoc {
        val w = width(s)
        val creditNote = r.creditRemaining > 0
        val lines = buildList {
            header(s, w)
            add(ReceiptLine(if (creditNote) "CREDIT NOTE" else "RETURN RECEIPT", Align.CENTER, bold = true))
            pair("Number", r.returnNo, w)
            pair("Original invoice", r.invoiceNo, w)
            pair("Date", r.createdAt.formatDateTime(), w)
            add(ReceiptLine("-".repeat(w)))
            r.items.forEach { item ->
                wrap(item.name, w).forEach { add(ReceiptLine(it)) }
                pair("  Qty ${item.quantity}", item.refund.money(), w)
            }
            add(ReceiptLine("-".repeat(w)))
            pair("Return value", r.refundTotal.money(), w, bold = true)
            if (r.khataAdjusted > 0) pair("Taken off khata", r.khataAdjusted.money(), w)
            val rest = r.refundTotal - r.khataAdjusted
            if (rest > 0) pair(if (creditNote) "Credit to use" else "Refunded (${r.method.label})", rest.money(), w, bold = true)
            if (creditNote) add(ReceiptLine(r.returnNo, Align.CENTER, barcode = true))
        }
        return ReceiptDoc("Return ${r.returnNo}", lines)
    }

    fun voucher(v: Voucher, s: StoreSettings): ReceiptDoc {
        val w = width(s)
        val lines = buildList {
            header(s, w)
            add(ReceiptLine("GIFT VOUCHER", Align.CENTER, bold = true))
            add(ReceiptLine(v.value.money(), Align.CENTER, bold = true, large = true))
            if (v.note.isNotBlank()) add(ReceiptLine(truncate("For ${v.note}", w), Align.CENTER))
            pair("Date", v.createdAt.formatDateTime(), w)
            add(ReceiptLine("Bring this voucher to pay.", Align.CENTER))
            add(ReceiptLine(v.code, Align.CENTER, barcode = true))
        }
        return ReceiptDoc("Voucher ${v.code}", lines)
    }

    /** Price tags: one block per piece with name, size/colour, price and barcode. */
    fun labels(product: Product, counts: List<Pair<Variant, Int>>, s: StoreSettings): ReceiptDoc {
        val w = width(s)
        val lines = buildList {
            counts.forEach { (v, n) ->
                repeat(n) {
                    add(ReceiptLine(truncate(s.storeName, w), Align.CENTER, bold = true))
                    add(ReceiptLine(truncate(product.name, w), Align.CENTER))
                    add(ReceiptLine(truncate(listOf(product.styleCode, v.label).filter { it.isNotBlank() }.joinToString("  "), w), Align.CENTER))
                    add(ReceiptLine(product.sellingPrice.money(), Align.CENTER, bold = true, large = true))
                    add(ReceiptLine(v.sku, Align.CENTER, barcode = true))
                    add(ReceiptLine(""))
                }
            }
        }
        return ReceiptDoc("Labels ${product.name}", lines)
    }

    fun jobSlip(j: AlterationJob, s: StoreSettings): ReceiptDoc {
        val w = width(s)
        val lines = buildList {
            header(s, w)
            add(ReceiptLine("ALTERATION SLIP", Align.CENTER, bold = true))
            add(ReceiptLine(j.jobNo, Align.CENTER, bold = true, large = true))
            pair("Customer", j.customerName, w)
            if (j.phone.isNotBlank()) pair("Mobile", j.phone, w)
            if (j.invoiceNo.isNotBlank()) pair("Invoice", j.invoiceNo, w)
            if (j.dueAt > 0) pair("Ready by", j.dueAt.formatDate(), w, bold = true)
            add(ReceiptLine("-".repeat(w)))
            wrap("Garment: ${j.garment}", w).forEach { add(ReceiptLine(it)) }
            wrap("Work: ${j.work}", w).forEach { add(ReceiptLine(it)) }
            if (j.measurements.isNotBlank()) wrap("Measurements: ${j.measurements}", w).forEach { add(ReceiptLine(it)) }
            add(ReceiptLine("-".repeat(w)))
            pair("Charges", j.charge.money(), w)
            pair("Paid", j.paid.money(), w)
            pair("Balance", j.balance.money(), w, bold = true)
        }
        return ReceiptDoc("Job ${j.jobNo}", lines)
    }

    fun shiftReport(shift: Shift, d: DrawerSummary, r: Report, s: StoreSettings): ReceiptDoc {
        val w = width(s)
        val lines = buildList {
            header(s, w)
            add(ReceiptLine("REGISTER REPORT", Align.CENTER, bold = true))
            pair("Cashier", shift.openedBy.substringBefore('@'), w)
            pair("Opened", shift.openedAt.formatDateTime(), w)
            shift.closedAt?.let { pair("Closed", it.formatDateTime(), w) }
            add(ReceiptLine("-".repeat(w)))
            pair("Bills", r.bills.toString(), w)
            pair("Sales", r.sales.money(), w)
            r.payments.filterValues { it != 0L }.forEach { (m, v) -> pair("  ${m.label}", v.money(), w) }
            add(ReceiptLine("-".repeat(w)))
            pair("Opening cash", d.opening.money(), w)
            pair("Cash sales", d.cashSales.money(), w)
            d.entries.forEach { (type, v) -> pair(type.label, v.money(), w) }
            pair("EXPECTED CASH", d.expected.money(), w, bold = true)
            shift.countedCash?.let { pair("Counted", it.money(), w) }
            shift.difference?.let { pair(if (it < 0) "Short" else "Over", it.money(), w, bold = true) }
        }
        return ReceiptDoc("Register report", lines)
    }
}

/** ESC/POS byte encoder for 58/80mm thermal printers. Non-ASCII characters print as '?'. */
object EscPos {
    fun encode(doc: ReceiptDoc): ByteArray {
        val out = ArrayList<Byte>(4096)
        fun cmd(vararg b: Int) = b.forEach { out += it.toByte() }
        fun ascii(text: String) = text.forEach { ch -> out += (if (ch.code in 32..126) ch.code else '?'.code).toByte() }
        cmd(0x1B, 0x40) // init
        doc.lines.forEach { line ->
            cmd(0x1B, 0x61, when (line.align) { Align.LEFT -> 0; Align.CENTER -> 1; Align.RIGHT -> 2 })
            val code = if (line.barcode) Barcodes.clean(line.text) else ""
            if (code.isNotEmpty()) {
                cmd(0x1D, 0x68, 60)        // bar height
                cmd(0x1D, 0x77, 2)         // module width
                cmd(0x1D, 0x48, 2)         // print the digits below
                val data = "{B$code"       // Code 128, set B
                cmd(0x1D, 0x6B, 73, data.length); ascii(data)
            } else {
                cmd(0x1B, 0x45, if (line.bold) 1 else 0)
                cmd(0x1D, 0x21, if (line.large) 0x11 else 0x00)
                ascii(line.text)
            }
            cmd(0x0A)
        }
        cmd(0x1B, 0x64, 4)          // feed 4 lines
        cmd(0x1D, 0x56, 0x42, 0x00) // partial cut
        return out.toByteArray()
    }
}
