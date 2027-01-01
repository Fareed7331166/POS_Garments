package com.aurapos.ui.pos

import com.aurapos.AppContainer
import com.aurapos.model.*
import com.aurapos.print.ReceiptBuilder
import com.aurapos.ui.components.BaseViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class CartLine(val productId: String, val sku: String, val quantity: Int, val discount: Long = 0)

data class PosState(
    val categories: List<Category> = emptyList(),
    val products: List<Product> = emptyList(),
    val stock: Map<String, StockItem> = emptyMap(),
    val customers: List<Customer> = emptyList(),
    val salespeople: List<StaffMember> = emptyList(),
    val held: List<HeldSale> = emptyList(),
    val settings: StoreSettings = StoreSettings(),
    val loaded: Boolean = false,
    val categoryId: String? = null,
    val department: Department? = null,
    val search: String = "",
    val cart: List<CartLine> = emptyList(),
    val customerId: String? = null,
    val salespersonId: String = "",
    val billDiscountText: String = "",
    val redeemPoints: Boolean = false,
    val creditNote: SaleReturn? = null,
    val voucher: Voucher? = null,
    val completed: Sale? = null,
) {
    val customer: Customer? get() = customers.firstOrNull { it.id == customerId }
    val salesperson: StaffMember? get() = salespeople.firstOrNull { it.uid == salespersonId }

    val visibleProducts: List<Product>
        get() {
            val q = search.trim()
            return products.filter { p ->
                p.active && (categoryId == null || p.categoryId == categoryId) &&
                    (department == null || p.department == department) &&
                    (q.isEmpty() || p.name.contains(q, true) || p.styleCode.contains(q, true) ||
                        p.brand.contains(q, true) || p.variants.any { it.sku.equals(q, true) })
            }
        }

    fun find(sku: String): Pair<Product, Variant>? {
        products.forEach { p -> p.variants.firstOrNull { it.sku == sku }?.let { return p to it } }
        return null
    }

    fun onHand(sku: String): Long = stock[sku]?.quantity ?: 0
    fun inCart(sku: String): Int = cart.filter { it.sku == sku }.sumOf { it.quantity }

    /** The cart as sale lines, at today's prices. */
    val items: List<SaleItem>
        get() = cart.mapNotNull { line ->
            val (p, v) = find(line.sku) ?: return@mapNotNull null
            SaleItem(
                productId = p.id, sku = v.sku, name = p.name, size = v.size, color = v.color, brand = p.brand,
                categoryName = categories.firstOrNull { it.id == p.categoryId }?.name.orEmpty(),
                unitPrice = p.sellingPrice, quantity = line.quantity,
                discount = line.discount.coerceIn(0, p.sellingPrice * line.quantity), unitCost = p.costPrice,
            )
        }

    private val afterItemDiscounts: Long get() = items.sumOf { it.net }
    val billDiscount: Long get() = Billing.discountOf(billDiscountText, afterItemDiscounts)

    val pointsToRedeem: Int
        get() {
            val c = customer ?: return 0
            if (!redeemPoints || settings.spendPerPoint <= 0 || settings.pointValue <= 0) return 0
            val room = (afterItemDiscounts - billDiscount) / settings.pointValue
            return minOf(c.points.toLong(), room).coerceAtLeast(0).toInt()
        }

    val totals: BillTotals
        get() = Billing.totals(items, billDiscount, pointsToRedeem * settings.pointValue, settings.taxPercent, settings.taxInclusive)

    val creditAvailable: Long get() = creditNote?.creditRemaining ?: 0

    /** Line plus bill discounts as a percentage of the ticket total. */
    val discountPercent: Double
        get() = totals.let { if (it.subtotal == 0L) 0.0 else (it.itemDiscount + it.billDiscount) * 100.0 / it.subtotal }
}

class PosViewModel(private val c: AppContainer) : BaseViewModel() {
    private val _state = MutableStateFlow(PosState(salespersonId = if (c.role == Role.SALESMAN) c.me.uid else ""))
    val state: StateFlow<PosState> = _state.asStateFlow()

    init {
        c.catalog.categories().collectInto { l -> _state.update { it.copy(categories = l) } }
        c.catalog.products().collectInto { l -> _state.update { it.copy(products = l, loaded = true) } }
        c.catalog.stock().collectInto { m -> _state.update { it.copy(stock = m) } }
        c.customers.customers().collectInto { l -> _state.update { it.copy(customers = l) } }
        c.settings.settings().collectInto { s -> _state.update { it.copy(settings = s) } }
        c.sales.held().collectInto { l -> _state.update { it.copy(held = l) } }
        c.staff.all().collectInto { l -> _state.update { it.copy(salespeople = l.filter { m -> m.active && m.role != Role.PENDING && m.role != Role.TAILOR }) } }
    }

    fun setCategory(id: String?) = _state.update { it.copy(categoryId = id) }
    fun setDepartment(d: Department?) = _state.update { it.copy(department = d) }
    fun setSearch(text: String) = _state.update { it.copy(search = text) }
    fun setCustomer(id: String?) = _state.update { it.copy(customerId = id, redeemPoints = false) }
    fun setSalesperson(id: String) = _state.update { it.copy(salespersonId = id) }
    fun setBillDiscount(text: String) = _state.update { it.copy(billDiscountText = text.filter { ch -> ch.isDigit() || ch == '.' || ch == '%' }) }
    fun setRedeem(on: Boolean) = _state.update { it.copy(redeemPoints = on) }
    fun dismissReceipt() = _state.update { it.copy(completed = null) }

    fun clear() = _state.update {
        it.copy(cart = emptyList(), customerId = null, billDiscountText = "", redeemPoints = false, creditNote = null, voucher = null)
    }

    /** Enter in the search box. Returns a product when the size still has to be chosen. */
    fun submitSearch(): Product? {
        val code = state.value.search.trim()
        if (code.isEmpty()) return null
        return scan(code)
    }

    /**
     * A scanned or typed code. A piece's barcode goes straight into the cart; a style code (or a
     * search with one result) returns the product so the size can be chosen.
     */
    fun scan(code: String): Product? {
        val s = state.value
        val sku = Barcodes.clean(code)
        val found = s.find(sku)
        if (found != null) {
            val (product, variant) = found
            setSearch("")
            if (!product.active) {
                toast("${product.name} is not on sale right now.")
                return null
            }
            val before = s.inCart(sku)
            add(sku)
            if (state.value.inCart(sku) > before) toast("Added ${product.name} ${variant.label}")
            return null
        }
        val match = s.products.firstOrNull { it.active && it.styleCode.equals(code, true) }
            ?: s.visibleProducts.singleOrNull().takeIf { code == s.search.trim() }
        if (match == null) toast("No item with code \"$code\".") else setSearch("")
        return match
    }

    fun add(sku: String, quantity: Int = 1) {
        val s = state.value
        val (product, variant) = s.find(sku) ?: return
        val wanted = s.inCart(sku) + quantity
        if (wanted > s.onHand(sku)) {
            toast("Only ${s.onHand(sku)} of ${product.name} ${variant.label} in stock.")
            return
        }
        _state.update { st ->
            val exists = st.cart.any { it.sku == sku }
            st.copy(
                cart = if (exists) st.cart.map { if (it.sku == sku) it.copy(quantity = wanted) else it }
                else st.cart + CartLine(product.id, sku, quantity),
            )
        }
    }

    fun decrement(sku: String) = _state.update { s ->
        s.copy(cart = s.cart.mapNotNull { if (it.sku == sku) it.copy(quantity = it.quantity - 1).takeIf { l -> l.quantity > 0 } else it })
    }

    fun remove(sku: String) = _state.update { s -> s.copy(cart = s.cart.filterNot { it.sku == sku }) }

    fun setLineDiscount(sku: String, text: String) = _state.update { s ->
        val gross = s.items.firstOrNull { it.sku == sku }?.gross ?: 0
        s.copy(cart = s.cart.map { if (it.sku == sku) it.copy(discount = Billing.discountOf(text, gross)) else it })
    }

    fun hold() {
        val s = state.value
        if (s.cart.isEmpty()) return
        val label = s.customer?.name ?: "${s.items.first().name} (${s.cart.sumOf { it.quantity }} pcs)"
        c.sales.hold(
            HeldSale(
                label = label, lines = s.cart.map { HeldLine(it.productId, it.sku, it.quantity, it.discount) },
                customerId = s.customerId, salespersonId = s.salespersonId, createdBy = c.userEmail,
            ),
        )
        clear()
        toast("Bill held: $label")
    }

    fun recall(h: HeldSale) {
        if (state.value.cart.isNotEmpty()) { toast("Finish or hold the current bill first."); return }
        _state.update { s ->
            s.copy(
                cart = h.lines.filter { s.find(it.sku) != null }.map { CartLine(it.productId, it.sku, it.quantity, it.discount) },
                customerId = h.customerId, salespersonId = h.salespersonId,
            )
        }
        c.sales.removeHeld(h.id)
    }

    fun discardHeld(h: HeldSale) = c.sales.removeHeld(h.id)

    fun applyCreditNote(returnNo: String) = launchSafe {
        if (returnNo.isBlank()) return@launchSafe
        if (returnNo.trim().startsWith("GV-", ignoreCase = true)) {
            val voucher = c.vouchers.byCode(returnNo)
            when {
                voucher == null -> toast("No gift voucher \"$returnNo\".")
                voucher.balance <= 0 -> toast("Voucher ${voucher.code} has already been used.")
                else -> {
                    _state.update { it.copy(voucher = voucher) }
                    toast("Voucher ${voucher.code} added")
                }
            }
            return@launchSafe
        }
        val note = c.returns.byNumber(returnNo)
        when {
            note == null -> toast("No credit note \"$returnNo\".")
            note.creditRemaining <= 0 -> toast("Credit note ${note.returnNo} has already been used.")
            else -> {
                _state.update { it.copy(creditNote = note, customerId = it.customerId ?: note.customerId) }
                toast("Credit note ${note.returnNo} added")
            }
        }
    }

    fun removeCreditNote() = _state.update { it.copy(creditNote = null) }
    fun removeVoucher() = _state.update { it.copy(voucher = null) }

    /** Null when the bill can be paid, otherwise what is wrong. */
    fun validate(): String? {
        val s = state.value
        return when {
            s.cart.isEmpty() -> "Add at least one item."
            s.items.size != s.cart.size -> "An item in this bill is no longer on sale. Remove it."
            s.cart.any { it.quantity > s.onHand(it.sku) } -> "An item has less stock than the bill needs."
            !c.role.canManage && s.discountPercent > s.settings.maxDiscountPercent + 0.001 ->
                "Discount is over your ${s.settings.maxDiscountPercent}% limit. Ask a manager."
            else -> null
        }
    }

    fun complete(settlement: Settlement) {
        validate()?.let { toast(it); return }
        if (!c.role.canTakePayment) { toast("Only a cashier can take payment. Hold the bill instead."); return }
        if (!settlement.isComplete) { toast(settlement.error ?: "The bill is not fully paid."); return }
        val s = state.value
        val totals = s.totals
        if (settlement.payments.sumOf { it.amount } != totals.total) { toast("The bill changed. Check the payment again."); return }
        if (settlement.payments.any { it.method == PaymentMethod.KHATA } && s.customer == null) {
            toast("Choose a customer to sell on credit."); return
        }
        launchSafe {
            val usedNote = settlement.payments.any { it.method == PaymentMethod.CREDIT_NOTE }
            val sale = c.sales.complete(
                Sale(
                    items = s.items, subtotal = totals.subtotal, itemDiscount = totals.itemDiscount,
                    billDiscount = totals.billDiscount, pointsDiscount = totals.pointsDiscount,
                    taxPercent = s.settings.taxPercent, taxInclusive = s.settings.taxInclusive, tax = totals.tax, total = totals.total,
                    payments = settlement.payments, cashTendered = settlement.cashTendered, change = settlement.change,
                    creditNoteNo = if (usedNote) s.creditNote?.returnNo.orEmpty() else "",
                    voucherCode = if (settlement.payments.any { it.method == PaymentMethod.VOUCHER }) s.voucher?.code.orEmpty() else "",
                    customerId = s.customer?.id, customerName = s.customer?.name ?: "Walk-in customer",
                    salespersonId = s.salespersonId, salespersonName = s.salesperson?.displayName.orEmpty(),
                    pointsEarned = if (s.customer == null) 0 else Billing.pointsEarned(totals.total, s.settings.spendPerPoint),
                    pointsRedeemed = s.pointsToRedeem, createdBy = c.userEmail,
                ),
                creditNoteId = s.creditNote?.id?.takeIf { usedNote },
            )
            clear()
            _state.update { it.copy(completed = sale) }
        }
    }

    fun print(sale: Sale) = launchSafe {
        val settings = state.value.settings
        c.printer.print(ReceiptBuilder.sale(sale, settings), settings)
        toast("Sent to printer")
    }
}
