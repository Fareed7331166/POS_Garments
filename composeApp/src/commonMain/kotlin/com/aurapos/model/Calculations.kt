package com.aurapos.model

import kotlin.math.roundToLong

/* Pure money and stock arithmetic, covered by commonTest. */

data class BillTotals(
    val subtotal: Long,
    val itemDiscount: Long,
    val billDiscount: Long,
    val pointsDiscount: Long,
    val tax: Long,
    val total: Long,
)

object Billing {

    /**
     * Totals for a bill. Discounts apply before tax. With [taxInclusive] the ticket prices already
     * contain tax, so the tax is only shown, not added.
     */
    fun totals(
        items: List<SaleItem>,
        billDiscount: Long,
        pointsDiscount: Long,
        taxPercent: Double,
        taxInclusive: Boolean,
    ): BillTotals {
        val subtotal = items.sumOf { it.gross }
        val itemDiscount = items.sumOf { it.discount }
        val afterItems = subtotal - itemDiscount
        val bill = billDiscount.coerceIn(0, afterItems)
        val points = pointsDiscount.coerceIn(0, afterItems - bill)
        val base = afterItems - bill - points
        val tax = when {
            taxPercent <= 0.0 -> 0L
            taxInclusive -> base - (base / (1 + taxPercent / 100.0)).roundToLong()
            else -> (base * taxPercent / 100.0).roundToLong()
        }
        return BillTotals(subtotal, itemDiscount, bill, points, tax, if (taxInclusive) base else base + tax)
    }

    /** Parses "10%" as a share of [base], anything else as an amount. Never more than [base]. */
    fun discountOf(text: String, base: Long): Long {
        val t = text.trim()
        if (t.isEmpty()) return 0
        val value = if (t.endsWith("%")) {
            val percent = t.dropLast(1).trim().toDoubleOrNull() ?: return 0
            (base * percent / 100.0).roundToLong()
        } else {
            val major = t.replace(",", "").toDoubleOrNull() ?: return 0
            (major * 100).roundToLong()
        }
        return value.coerceIn(0, base.coerceAtLeast(0))
    }

    fun pointsEarned(total: Long, spendPerPoint: Long): Int =
        if (spendPerPoint <= 0 || total <= 0) 0 else (total / spendPerPoint).toInt()
}

object Returns {

    /** What the customer actually paid for one line, after the bill-level discounts and tax. */
    fun lineShare(sale: Sale, index: Int): Long {
        val netSum = sale.items.sumOf { it.net }
        if (netSum <= 0) return 0
        // Cumulative rounding so the shares always add up to exactly sale.total.
        val before = sale.items.take(index).sumOf { it.net }
        fun upTo(value: Long) = (sale.total.toDouble() * value / netSum).roundToLong()
        return upTo(before + sale.items[index].net) - upTo(before)
    }

    /** Refund for [quantity] more pieces of a line; partial returns add up to the line share exactly. */
    fun refundFor(sale: Sale, index: Int, quantity: Int): Long {
        val item = sale.items[index]
        val q = quantity.coerceIn(0, item.quantity - item.returnedQty)
        if (q == 0) return 0
        val share = lineShare(sale, index)
        fun upTo(pieces: Int) = (share.toDouble() * pieces / item.quantity).roundToLong()
        return upTo(item.returnedQty + q) - upTo(item.returnedQty)
    }

    /**
     * How much of [refund] may be handed back (money or credit note) and how much must reduce the
     * customer's khata, because they never paid for that part.
     */
    fun split(sale: Sale, refund: Long, customerBalance: Long): Pair<Long, Long> {
        val alreadyAdjusted = sale.refundedAmount - sale.refundedMoney
        val unpaidOnSale = (sale.creditAmount - alreadyAdjusted).coerceAtLeast(0)
        val khata = minOf(refund, unpaidOnSale, customerBalance.coerceAtLeast(0))
        return (refund - khata) to khata
    }

    fun daysSince(sale: Sale, now: Long): Int = ((now - sale.createdAt) / 86_400_000L).toInt()
}

/** Cash that should be in a cashier's drawer. */
data class DrawerSummary(
    val opening: Long,
    val cashSales: Long,
    val entries: Map<CashType, Long>,
) {
    val expected: Long get() = opening + cashSales + entries.values.sum()

    companion object {
        fun of(shift: Shift, sales: List<Sale>, cash: List<CashEntry>, until: Long = Long.MAX_VALUE): DrawerSummary {
            fun mine(by: String, at: Long) = by == shift.openedBy && at >= shift.openedAt && at <= (shift.closedAt ?: until)
            return DrawerSummary(
                opening = shift.openingCash,
                cashSales = sales.filter { it.status == SaleStatus.COMPLETED && mine(it.createdBy, it.createdAt) }
                    .sumOf { it.paidBy(PaymentMethod.CASH) },
                entries = cash.filter { it.method == PaymentMethod.CASH && mine(it.by, it.createdAt) }
                    .groupBy { it.type }.mapValues { (_, v) -> v.sumOf { it.amount } },
            )
        }
    }
}

data class GroupRow(val name: String, val pieces: Int, val sales: Long, val profit: Long)

enum class ReportGroup(val label: String) { PRODUCT("Product"), CATEGORY("Category"), BRAND("Brand"), SIZE("Size"), COLOR("Colour") }

data class SalespersonRow(val name: String, val bills: Int, val netSales: Long, val commissionPercent: Double) {
    val commission: Long get() = (netSales * commissionPercent / 100.0).roundToLong()
}

/** Sales, returns, cost and expenses for a period. */
data class Report(
    val bills: Int,
    val pieces: Int,
    val grossSales: Long,
    val discounts: Long,
    val sales: Long,
    val returns: Long,
    val returnedPieces: Int,
    val tax: Long,
    val costOfGoods: Long,
    val expenses: Long,
    val payments: Map<PaymentMethod, Long>,
) {
    val netSales: Long get() = sales - returns
    /** Tax is owed to the government, so it is not profit. */
    val grossProfit: Long get() = netSales - tax - costOfGoods
    val netProfit: Long get() = grossProfit - expenses

    companion object {
        fun of(sales: List<Sale>, returns: List<SaleReturn>, cash: List<CashEntry>): Report {
            val done = sales.filter { it.status == SaleStatus.COMPLETED }
            val soldCost = done.sumOf { s -> s.items.sumOf { it.unitCost * it.quantity } }
            val restockedCost = returns.sumOf { r -> r.items.filter { it.restock }.sumOf { it.unitCost * it.quantity } }
            val salesTotal = done.sumOf { it.total }
            val soldTax = done.sumOf { it.tax }
            // Tax on returned goods, in the same proportion as the tax in the period's sales.
            val returnTax = returns.sumOf { r ->
                val original = done.firstOrNull { it.id == r.saleId }
                val rate = if (original != null && original.total > 0) original.tax.toDouble() / original.total
                else if (salesTotal > 0) soldTax.toDouble() / salesTotal else 0.0
                (r.refundTotal * rate).roundToLong()
            }
            return Report(
                bills = done.size,
                pieces = done.sumOf { it.itemCount },
                grossSales = done.sumOf { it.subtotal },
                discounts = done.sumOf { it.itemDiscount + it.billDiscount + it.pointsDiscount },
                sales = salesTotal,
                returns = returns.sumOf { it.refundTotal },
                returnedPieces = returns.sumOf { r -> r.items.sumOf { it.quantity } },
                tax = soldTax - returnTax,
                costOfGoods = soldCost - restockedCost,
                expenses = -cash.filter { it.type == CashType.EXPENSE }.sumOf { it.amount },
                payments = PaymentMethod.entries.associateWith { m -> done.sumOf { it.paidBy(m) } },
            )
        }

        /** Sales and margin (before returns) grouped for the "what is selling" tables. */
        fun breakdown(sales: List<Sale>, group: ReportGroup): List<GroupRow> =
            sales.filter { it.status == SaleStatus.COMPLETED }
                .flatMap { s -> s.items.indices.map { i -> Triple(s, s.items[i], Returns.lineShare(s, i)) } }
                .groupBy { (_, item, _) ->
                    when (group) {
                        ReportGroup.PRODUCT -> item.name
                        ReportGroup.CATEGORY -> item.categoryName
                        ReportGroup.BRAND -> item.brand
                        ReportGroup.SIZE -> item.size
                        ReportGroup.COLOR -> item.color
                    }.ifBlank { "Not set" }
                }
                .map { (name, lines) ->
                    GroupRow(
                        name,
                        pieces = lines.sumOf { it.second.quantity },
                        sales = lines.sumOf { it.third },
                        profit = lines.sumOf { (s, item, share) ->
                            val tax = if (s.total > 0) (share.toDouble() * s.tax / s.total).roundToLong() else 0L
                            share - tax - item.unitCost * item.quantity
                        },
                    )
                }
                .sortedByDescending { it.sales }

        fun salespeople(sales: List<Sale>, returns: List<SaleReturn>, staff: List<StaffMember>): List<SalespersonRow> {
            val done = sales.filter { it.status == SaleStatus.COMPLETED && it.salespersonId.isNotBlank() }
            val ids = (done.map { it.salespersonId } + returns.map { it.salespersonId }).filter { it.isNotBlank() }.distinct()
            return ids.map { id ->
                val mine = done.filter { it.salespersonId == id }
                val member = staff.firstOrNull { it.uid == id }
                SalespersonRow(
                    name = member?.displayName ?: mine.firstOrNull()?.salespersonName.orEmpty(),
                    bills = mine.size,
                    netSales = mine.sumOf { it.total - it.tax } - returns.filter { it.salespersonId == id }.sumOf { r ->
                        // Take the tax out of the refund in the same proportion as on the original bill.
                        val sale = mine.firstOrNull { it.id == r.saleId }
                        val rate = if (sale != null && sale.total > 0) sale.tax.toDouble() / sale.total else 0.0
                        r.refundTotal - (r.refundTotal * rate).roundToLong()
                    },
                    commissionPercent = member?.commissionPercent ?: 0.0,
                )
            }.sortedByDescending { it.netSales }
        }
    }
}

/** Pakistani notes and coins, in rupees, largest first. */
private val CASH_UNITS = listOf(5000, 1000, 500, 100, 50, 20, 10, 5, 2, 1)

/**
 * The notes and coins to hand back for [amount] paisa, as (rupee value to how many), largest first.
 * Paisa below one rupee can't be paid out and are left over.
 */
fun changeNotes(amount: Long): List<Pair<Int, Long>> {
    var rest = amount.coerceAtLeast(0) / 100
    return CASH_UNITS.mapNotNull { unit ->
        val count = rest / unit
        rest %= unit
        if (count > 0) unit to count else null
    }
}

/** Result of splitting a bill across payment methods. */
data class Settlement(
    val payments: List<Payment>,
    val cashTendered: Long,
    val change: Long,
    /** Still unpaid after everything entered; 0 when the bill can be completed. */
    val shortfall: Long,
    val error: String? = null,
) {
    val isComplete: Boolean get() = shortfall == 0L && error == null
}

object Tender {
    /**
     * [creditNote] is used first, then card / wallet / bank amounts, then cash. Only cash can exceed
     * what is due (the rest is change). With [onKhata] the remainder goes on the customer's account.
     */
    fun settle(
        total: Long,
        creditNote: Long,
        card: Long,
        wallet: Long,
        bank: Long,
        cashTendered: Long,
        onKhata: Boolean,
        voucher: Long = 0,
    ): Settlement {
        val credit = creditNote.coerceIn(0, total)
        val gift = voucher.coerceIn(0, total - credit)
        val afterCredit = total - credit - gift
        val electronic = card + wallet + bank
        if (electronic > afterCredit) {
            return Settlement(emptyList(), 0, 0, 0, "Card, wallet and bank amounts are more than what is due.")
        }
        val cash = cashTendered.coerceIn(0, afterCredit - electronic)
        val rest = afterCredit - electronic - cash
        val payments = listOf(
            PaymentMethod.CREDIT_NOTE to credit, PaymentMethod.VOUCHER to gift, PaymentMethod.CARD to card, PaymentMethod.WALLET to wallet,
            PaymentMethod.BANK to bank, PaymentMethod.CASH to cash, PaymentMethod.KHATA to if (onKhata) rest else 0L,
        ).filter { it.second > 0 }.map { Payment(it.first, it.second) }
        val tendered = if (cash > 0) cashTendered else 0
        return Settlement(payments, tendered, (tendered - cash).coerceAtLeast(0), if (onKhata) 0 else rest)
    }
}

/** The sale price after taking [percent] off [price], rounded to a whole rupee. */
fun discountedPrice(price: Long, percent: Int): Long = ((price * (100 - percent) / 100) + 50) / 100 * 100
