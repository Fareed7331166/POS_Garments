package com.aurapos.model

import com.aurapos.util.FsLong
import kotlinx.serialization.Serializable

/* All money fields are Long minor units (paisa). All timestamps are epoch millis. */

@Serializable
enum class Department(val label: String) { MEN("Men"), WOMEN("Women"), BOYS("Boys"), GIRLS("Girls"), INFANT("Infant"), UNISEX("Unisex") }

@Serializable
data class Category(val id: String = "", val name: String = "", val sortOrder: Int = 0)

/** One sellable piece of a product: a size in a colour, with its own barcode. */
@Serializable
data class Variant(
    val sku: String = "",
    val size: String = "",
    val color: String = "",
) {
    val label: String get() = listOf(size, color).filter { it.isNotBlank() }.joinToString(" / ")
}

/** A style (article). Stock is kept per variant in the `stock` collection. */
@Serializable
data class Product(
    val id: String = "",
    val name: String = "",
    val styleCode: String = "",
    val brand: String = "",
    val department: Department = Department.UNISEX,
    val categoryId: String = "",
    val season: String = "",
    val fabric: String = "",
    val price: FsLong = 0,
    /** Clearance / season-sale price. 0 = not on sale. */
    val salePrice: FsLong = 0,
    /** Latest purchase cost per piece. */
    val costPrice: FsLong = 0,
    val imageUrl: String = "",
    val imagePath: String = "",
    val active: Boolean = true,
    val variants: List<Variant> = emptyList(),
    /** A variant at or below this many pieces counts as low stock. */
    val reorderLevel: Int = 2,
    val createdAt: FsLong = 0,
) {
    val onSale: Boolean get() = salePrice in 1 until price
    val sellingPrice: Long get() = if (onSale) salePrice else price
}

/** Pieces on hand for one variant. The document id is the SKU. */
@Serializable
data class StockItem(
    val sku: String = "",
    val productId: String = "",
    val quantity: FsLong = 0,
    val updatedAt: FsLong = 0,
)

@Serializable
enum class MovementReason(val label: String) {
    OPENING("Opening stock"), SALE("Sale"), RETURN("Customer return"), PURCHASE("Purchase"),
    DAMAGE("Damaged"), ADJUSTMENT("Stock count"), VOID_RESTORE("Void restore")
}

@Serializable
data class StockMovement(
    val id: String = "",
    val sku: String = "",
    val itemName: String = "",
    val change: FsLong = 0,
    val reason: MovementReason = MovementReason.ADJUSTMENT,
    val ref: String = "",
    val createdAt: FsLong = 0,
    val by: String = "",
)

/* ---------------- Sales ---------------- */

@Serializable
enum class PaymentMethod(val label: String) {
    CASH("Cash"), CARD("Card"), WALLET("JazzCash / Easypaisa"), BANK("Bank transfer"),
    CREDIT_NOTE("Credit note"), KHATA("On credit (khata)")
}

/** Money actually received now (khata and credit notes are not). */
val PaymentMethod.isMoney: Boolean get() = this != PaymentMethod.KHATA && this != PaymentMethod.CREDIT_NOTE

@Serializable
data class Payment(val method: PaymentMethod = PaymentMethod.CASH, val amount: FsLong = 0)

@Serializable
data class SaleItem(
    val productId: String = "",
    val sku: String = "",
    val name: String = "",
    val size: String = "",
    val color: String = "",
    val brand: String = "",
    val categoryName: String = "",
    /** Ticket price per piece at the time of sale. */
    val unitPrice: FsLong = 0,
    val quantity: Int = 0,
    /** Discount on the whole line. */
    val discount: FsLong = 0,
    val unitCost: FsLong = 0,
    /** Pieces the customer has since brought back. */
    val returnedQty: Int = 0,
) {
    val variantLabel: String get() = listOf(size, color).filter { it.isNotBlank() }.joinToString(" / ")
    val displayName: String get() = if (variantLabel.isBlank()) name else "$name ($variantLabel)"
    val gross: Long get() = unitPrice * quantity
    val net: Long get() = gross - discount
}

@Serializable
enum class SaleStatus(val label: String) { COMPLETED("Completed"), VOIDED("Voided") }

@Serializable
data class Sale(
    val id: String = "",
    val invoiceNo: String = "",
    val status: SaleStatus = SaleStatus.COMPLETED,
    val items: List<SaleItem> = emptyList(),
    val subtotal: FsLong = 0,
    val itemDiscount: FsLong = 0,
    val billDiscount: FsLong = 0,
    val pointsDiscount: FsLong = 0,
    val taxPercent: Double = 0.0,
    val taxInclusive: Boolean = true,
    val tax: FsLong = 0,
    val total: FsLong = 0,
    val payments: List<Payment> = emptyList(),
    val cashTendered: FsLong = 0,
    val change: FsLong = 0,
    val creditNoteNo: String = "",
    val customerId: String? = null,
    val customerName: String = "Walk-in customer",
    val salespersonId: String = "",
    val salespersonName: String = "",
    val pointsEarned: Int = 0,
    val pointsRedeemed: Int = 0,
    val refundedAmount: FsLong = 0,
    /** Money handed back to the customer for this sale (cash, card or wallet). */
    val refundedMoney: FsLong = 0,
    val createdAt: FsLong = 0,
    val createdBy: String = "",
    val voidedAt: FsLong? = null,
    val voidedBy: String? = null,
) {
    val itemCount: Int get() = items.sumOf { it.quantity }
    val itemSummary: String get() = items.joinToString(", ") { "${it.displayName} x${it.quantity}" }
    val creditAmount: Long get() = payments.filter { it.method == PaymentMethod.KHATA }.sumOf { it.amount }
    fun paidBy(method: PaymentMethod): Long = payments.filter { it.method == method }.sumOf { it.amount }
}

@Serializable
data class HeldLine(val productId: String = "", val sku: String = "", val quantity: Int = 0, val discount: FsLong = 0)

/** A bill parked while the customer keeps shopping. It does not move stock. */
@Serializable
data class HeldSale(
    val id: String = "",
    val label: String = "",
    val lines: List<HeldLine> = emptyList(),
    val customerId: String? = null,
    val salespersonId: String = "",
    val createdAt: FsLong = 0,
    val createdBy: String = "",
)

/* ---------------- Returns and exchanges ---------------- */

@Serializable
enum class RefundMethod(val label: String) {
    CREDIT_NOTE("Credit note (exchange)"), CASH("Cash"), CARD("Card"), WALLET("JazzCash / Easypaisa")
}

@Serializable
data class ReturnItem(
    val sku: String = "",
    val name: String = "",
    val quantity: Int = 0,
    val refund: FsLong = 0,
    val unitCost: FsLong = 0,
    /** False for damaged pieces: they are not put back on the shelf. */
    val restock: Boolean = true,
)

@Serializable
data class SaleReturn(
    val id: String = "",
    val returnNo: String = "",
    val saleId: String = "",
    val invoiceNo: String = "",
    val items: List<ReturnItem> = emptyList(),
    val refundTotal: FsLong = 0,
    /** Part of the refund that reduced the customer's khata balance. */
    val khataAdjusted: FsLong = 0,
    val method: RefundMethod = RefundMethod.CREDIT_NOTE,
    /** Unused value when [method] is CREDIT_NOTE. */
    val creditRemaining: FsLong = 0,
    val reason: String = "",
    val customerId: String? = null,
    val customerName: String = "",
    val salespersonId: String = "",
    val createdAt: FsLong = 0,
    val createdBy: String = "",
)

/* ---------------- People ---------------- */

@Serializable
data class Customer(
    val id: String = "",
    val name: String = "",
    val phone: String = "",
    val address: String = "",
    /** Saved tailoring measurements, free text. */
    val measurements: String = "",
    val ordersCount: Int = 0,
    val totalSpent: FsLong = 0,
    /** What the customer owes the shop (khata). */
    val balance: FsLong = 0,
    val points: Int = 0,
    val createdAt: FsLong = 0,
)

@Serializable
data class Supplier(
    val id: String = "",
    val name: String = "",
    val phone: String = "",
    val address: String = "",
    /** What the shop owes the supplier. */
    val balance: FsLong = 0,
    val createdAt: FsLong = 0,
)

@Serializable
data class PurchaseItem(
    val productId: String = "",
    val sku: String = "",
    val name: String = "",
    val quantity: Int = 0,
    val unitCost: FsLong = 0,
)

/** Goods received from a supplier. */
@Serializable
data class Purchase(
    val id: String = "",
    val purchaseNo: String = "",
    val supplierId: String = "",
    val supplierName: String = "",
    val supplierRef: String = "",
    val items: List<PurchaseItem> = emptyList(),
    val total: FsLong = 0,
    val paid: FsLong = 0,
    val createdAt: FsLong = 0,
    val createdBy: String = "",
)

/* ---------------- Money book ---------------- */

@Serializable
enum class CashType(val label: String) {
    CUSTOMER_PAYMENT("Khata received"), SUPPLIER_PAYMENT("Paid to supplier"), EXPENSE("Expense"),
    REFUND("Refund"), ALTERATION("Alteration payment"), CASH_IN("Cash added"), CASH_OUT("Cash taken out")
}

/** Every movement of money that is not part of a sale. Positive = into the shop. */
@Serializable
data class CashEntry(
    val id: String = "",
    val type: CashType = CashType.EXPENSE,
    val method: PaymentMethod = PaymentMethod.CASH,
    val amount: FsLong = 0,
    val note: String = "",
    val refId: String = "",
    val createdAt: FsLong = 0,
    val by: String = "",
)

/** One cashier's drawer from opening to closing count. */
@Serializable
data class Shift(
    val id: String = "",
    val openedBy: String = "",
    val openedAt: FsLong = 0,
    val openingCash: FsLong = 0,
    val closedAt: FsLong? = null,
    val countedCash: FsLong? = null,
    val expectedCash: FsLong? = null,
    val note: String = "",
) {
    val isOpen: Boolean get() = closedAt == null
    val difference: Long? get() = if (countedCash != null && expectedCash != null) countedCash - expectedCash else null
}

/* ---------------- Alterations ---------------- */

@Serializable
enum class JobStatus(val label: String) {
    RECEIVED("Received"), IN_PROGRESS("In progress"), READY("Ready"), DELIVERED("Delivered"), CANCELLED("Cancelled")
}

@Serializable
data class AlterationJob(
    val id: String = "",
    val jobNo: String = "",
    val invoiceNo: String = "",
    val customerName: String = "",
    val phone: String = "",
    val garment: String = "",
    val work: String = "",
    val measurements: String = "",
    val charge: FsLong = 0,
    val paid: FsLong = 0,
    val dueAt: FsLong = 0,
    val status: JobStatus = JobStatus.RECEIVED,
    val tailor: String = "",
    val createdAt: FsLong = 0,
    val createdBy: String = "",
    val deliveredAt: FsLong? = null,
) {
    val balance: Long get() = (charge - paid).coerceAtLeast(0)
    val isOpen: Boolean get() = status != JobStatus.DELIVERED && status != JobStatus.CANCELLED
}

/* ---------------- Settings and staff ---------------- */

@Serializable
data class StoreSettings(
    val storeName: String = "AURA GARMENTS",
    val tagline: String = "Fashion Outlet",
    val address: String = "",
    val phone: String = "",
    val email: String = "",
    /** Tax registration number printed on the invoice (NTN / STRN). */
    val taxNumber: String = "",
    val currencySymbol: String = "Rs",
    /** Set according to your tax authority's current rules. */
    val taxPercent: Double = 0.0,
    /** True when ticket prices already include tax. */
    val taxInclusive: Boolean = true,
    val returnDays: Int = 7,
    val returnPolicy: String = "Exchange within 7 days with receipt and tags. No cash refund on sale items.",
    /** Highest bill discount (%) a cashier or salesman may give. Managers are not limited. */
    val maxDiscountPercent: Int = 10,
    /** Customer earns 1 point for each this much spent. 0 turns loyalty off. */
    val spendPerPoint: FsLong = 0,
    /** Value of one point when redeemed. */
    val pointValue: FsLong = 100,
    val printerIp: String = "",
    val printerPort: Int = 9100,
    /** Characters per line: 48 for 80mm paper, 32 for 58mm paper. */
    val paperWidth: Int = 48,
    val receiptFooter: String = "Thank you for shopping with us!",
)

data class AppUser(val uid: String, val email: String)

@Serializable
enum class Role(val label: String) {
    ADMIN("Admin"), MANAGER("Manager"), CASHIER("Cashier"), SALESMAN("Salesman"), TAILOR("Tailor"), PENDING("Waiting for approval");

    /** Products, stock, purchases, suppliers, voids, reports. */
    val canManage: Boolean get() = this == ADMIN || this == MANAGER
    val canAdminister: Boolean get() = this == ADMIN
    val canTakePayment: Boolean get() = this == ADMIN || this == MANAGER || this == CASHIER
    val canSell: Boolean get() = canTakePayment || this == SALESMAN
}

@Serializable
data class StaffMember(
    val uid: String = "",
    val email: String = "",
    val name: String = "",
    val role: Role = Role.PENDING,
    val active: Boolean = true,
    val commissionPercent: Double = 0.0,
    val createdAt: FsLong = 0,
    val createdBy: String = "",
    val lastLoginAt: FsLong? = null,
) {
    val displayName: String get() = name.ifBlank { email.substringBefore('@') }
}

/** meta/owner: the first account becomes the admin; Firestore rules allow this only once. */
@Serializable
data class OwnerRecord(val uid: String = "", val createdAt: FsLong = 0)

/** A file kept in Firebase Storage (Excel exports and backups). */
data class CloudFile(val path: String) {
    val name: String get() = path.substringAfterLast('/')
    val folder: String get() = path.substringBeforeLast('/', "")
}

/** Firestore record of every file uploaded to Firebase Storage. */
@Serializable
data class MediaFile(
    val id: String = "",
    val path: String = "",
    val url: String = "",
    val contentType: String = "",
    val sizeBytes: FsLong = 0,
    /** "product" or "export". */
    val kind: String = "",
    val productId: String? = null,
    val productName: String? = null,
    val uploadedAt: FsLong = 0,
    val uploadedBy: String = "",
)
