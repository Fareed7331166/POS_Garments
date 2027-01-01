package com.aurapos

import com.aurapos.model.*
import com.aurapos.print.EscPos
import com.aurapos.print.ReceiptBuilder
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CalculationsTest {

    private fun item(price: Long, qty: Int, discount: Long = 0, cost: Long = 0, sku: String = "1") =
        SaleItem(productId = "p$sku", sku = sku, name = "Item $sku", unitPrice = price, quantity = qty, discount = discount, unitCost = cost)

    private fun sale(items: List<SaleItem>, total: Long, payments: List<Payment> = listOf(Payment(PaymentMethod.CASH, total))) =
        Sale(id = "s", invoiceNo = "INV-1", items = items, total = total, payments = payments, createdBy = "a@shop.pk", createdAt = 100)

    @Test
    fun taxInclusivePricesDoNotChangeTheTotal() {
        val t = Billing.totals(listOf(item(118_00, 1)), 0, 0, 18.0, taxInclusive = true)
        assertEquals(118_00, t.total)
        assertEquals(18_00, t.tax)
    }

    @Test
    fun taxExclusiveAddsTaxAfterDiscounts() {
        val t = Billing.totals(listOf(item(1000_00, 2, discount = 100_00)), 400_00, 0, 10.0, taxInclusive = false)
        assertEquals(2000_00, t.subtotal)
        assertEquals(150_00, t.tax)
        assertEquals(1650_00, t.total)
    }

    @Test
    fun discountsNeverExceedTheBill() {
        assertEquals(50_00, Billing.discountOf("10%", 500_00))
        assertEquals(200_00, Billing.discountOf("200", 500_00))
        assertEquals(500_00, Billing.discountOf("900", 500_00))
        assertEquals(0, Billing.discountOf("abc", 500_00))
        assertEquals(0, Billing.totals(listOf(item(100_00, 1)), 999_00, 999_00, 0.0, true).total)
    }

    @Test
    fun partialReturnsAddUpToExactlyWhatWasPaid() {
        // Three lines and an awkward bill discount that does not divide evenly.
        var s = sale(listOf(item(333_33, 3, sku = "1"), item(999_99, 1, sku = "2"), item(10_00, 7, sku = "3")), total = 1900_01)
        var refunded = 0L
        s.items.indices.forEach { i ->
            repeat(s.items[i].quantity) {
                refunded += Returns.refundFor(s, i, 1)
                s = s.copy(items = s.items.mapIndexed { n, x -> if (n == i) x.copy(returnedQty = x.returnedQty + 1) else x })
            }
        }
        assertEquals(1900_01, refunded)
        assertEquals(0, Returns.refundFor(s, 0, 1))
    }

    @Test
    fun unpaidCreditComesOffTheKhataBeforeAnyMoneyGoesBack() {
        val s = sale(
            listOf(item(1000_00, 2)), total = 2000_00,
            payments = listOf(Payment(PaymentMethod.CASH, 500_00), Payment(PaymentMethod.KHATA, 1500_00)),
        )
        assertEquals(0L to 1000_00L, Returns.split(s, 1000_00, customerBalance = 1500_00))
        // They have since paid most of it back: only what they still owe can be written off.
        assertEquals(800_00L to 200_00L, Returns.split(s, 1000_00, customerBalance = 200_00))
    }

    @Test
    fun paymentsCanBeSplitAndOnlyCashGivesChange() {
        val r = Tender.settle(5000_00, creditNote = 1000_00, card = 2000_00, wallet = 0, bank = 0, cashTendered = 2500_00, onKhata = false)
        assertTrue(r.isComplete)
        assertEquals(500_00, r.change)
        assertEquals(5000_00, r.payments.sumOf { it.amount })
    }

    @Test
    fun shortPaymentNeedsKhata() {
        assertEquals(700_00, Tender.settle(1000_00, 0, 0, 0, 0, 300_00, onKhata = false).shortfall)
        val r = Tender.settle(1000_00, 0, 0, 0, 0, 300_00, onKhata = true)
        assertTrue(r.isComplete)
        assertEquals(700_00, r.payments.single { it.method == PaymentMethod.KHATA }.amount)
        assertNotNull(Tender.settle(100_00, 0, 200_00, 0, 0, 0, false).error)
    }

    @Test
    fun drawerCountsOnlyThisCashiersCashInThisShift() {
        val shift = Shift(id = "x", openedBy = "a@shop.pk", openedAt = 50, openingCash = 5000_00)
        val mine = sale(listOf(item(100_00, 1)), 100_00)
        val card = sale(listOf(item(100_00, 1)), 100_00, listOf(Payment(PaymentMethod.CARD, 100_00)))
        val entries = listOf(
            CashEntry(type = CashType.EXPENSE, amount = -30_00, createdAt = 60, by = "a@shop.pk"),
            CashEntry(type = CashType.EXPENSE, method = PaymentMethod.BANK, amount = -999_00, createdAt = 60, by = "a@shop.pk"),
            CashEntry(type = CashType.CUSTOMER_PAYMENT, amount = 200_00, createdAt = 70, by = "a@shop.pk"),
            CashEntry(type = CashType.CASH_OUT, amount = -1_00, createdAt = 10, by = "a@shop.pk"),
        )
        val d = DrawerSummary.of(shift, listOf(mine, card, mine.copy(createdBy = "b@shop.pk"), mine.copy(status = SaleStatus.VOIDED)), entries)
        assertEquals(5270_00, d.expected)
    }

    @Test
    fun reportSubtractsReturnsCostAndExpenses() {
        val s = sale(listOf(item(1000_00, 2, cost = 600_00)), 2000_00)
        val ret = SaleReturn(saleId = "s", refundTotal = 1000_00, items = listOf(ReturnItem(quantity = 1, refund = 1000_00, unitCost = 600_00)))
        val r = Report.of(listOf(s), listOf(ret), listOf(CashEntry(type = CashType.EXPENSE, amount = -100_00)))
        assertEquals(1000_00, r.netSales)
        assertEquals(600_00, r.costOfGoods)
        assertEquals(400_00, r.grossProfit)
        assertEquals(300_00, r.netProfit)
    }

    @Test
    fun damagedReturnsKeepTheirCostAsALoss() {
        val s = sale(listOf(item(1000_00, 1, cost = 600_00)), 1000_00)
        val ret = SaleReturn(saleId = "s", refundTotal = 1000_00, items = listOf(ReturnItem(quantity = 1, unitCost = 600_00, restock = false)))
        assertEquals(-600_00, Report.of(listOf(s), listOf(ret), emptyList()).grossProfit)
    }

    @Test
    fun generatedSkusAreUniqueAndBarcodesHaveAValidChecksum() {
        val skus = Barcodes.newSkus(200, setOf("12345678"), Random(1))
        assertEquals(200, skus.toSet().size)
        assertTrue(skus.all { it.length == 8 && it != "12345678" })
        // Check symbol: (start + sum of value x position) mod 103.
        val values = Barcodes.code128Values("PJJ123C")
        assertEquals((104 + listOf(48, 42, 42, 17, 18, 19, 35).withIndex().sumOf { (i, v) -> v * (i + 1) }) % 103, values[values.size - 2])
        assertEquals(106, values.last())
        // Every symbol is 11 modules wide and the stop pattern 13.
        assertEquals((values.size - 1) * 11 + 13, Barcodes.code128Widths("PJJ123C").sum())
    }

    @Test
    fun receiptsContainABarcodeCommandForTheInvoice() {
        val bytes = EscPos.encode(ReceiptBuilder.sale(sale(listOf(item(100_00, 1)), 100_00), StoreSettings()))
        val printBarcode = listOf(0x1D, 0x6B, 73).map { it.toByte() }
        assertTrue(bytes.toList().windowed(3).any { it == printBarcode })
    }

    @Test
    fun changeIsSplitIntoNotes() {
        assertEquals(listOf(20 to 1L, 10 to 1L), changeNotes(100_00 - 70_00))
        assertEquals(listOf(5000 to 1L, 500 to 1L, 100 to 3L, 5 to 1L, 2 to 2L), changeNotes(5809_50))
        assertEquals(emptyList(), changeNotes(0))
    }
}
