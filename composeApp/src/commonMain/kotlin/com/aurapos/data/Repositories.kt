package com.aurapos.data

import com.aurapos.model.*
import com.aurapos.util.fs
import com.aurapos.util.newDocNo
import com.aurapos.util.newId
import com.aurapos.util.nowMillis
import dev.gitlive.firebase.auth.FirebaseAuth
import dev.gitlive.firebase.firestore.Direction
import dev.gitlive.firebase.firestore.FieldValue
import dev.gitlive.firebase.firestore.FirebaseFirestore
import dev.gitlive.firebase.firestore.Query
import dev.gitlive.firebase.firestore.WriteBatch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNot
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.abs

/* Firestore collections */
private const val CATEGORIES = "categories"
private const val PRODUCTS = "products"
private const val STOCK = "stock"
private const val MOVEMENTS = "stockMovements"
private const val SALES = "sales"
private const val HELD = "heldSales"
private const val RETURNS = "returns"
private const val CUSTOMERS = "customers"
private const val SUPPLIERS = "suppliers"
private const val PURCHASES = "purchases"
private const val VOUCHERS = "vouchers"
private const val CASH = "cashEntries"
private const val SHIFTS = "shifts"
private const val JOBS = "alterations"
private const val SETTINGS = "settings"
private const val STAFF = "staff"
private const val META = "meta"

/** Firestore allows 500 writes in one atomic batch; this leaves room for the header documents. */
const val MAX_LINES = 200

private inline fun <reified T> Query.observe(): Flow<List<T>> =
    snapshots.map { snap -> snap.documents.map { it.data<T>() } }

private suspend inline fun <reified T> Query.fetchAll(): List<T> = get().documents.map { it.data<T>() }

private fun increment(by: Long): Any {
    require(abs(by) <= Int.MAX_VALUE) { "That amount is too large for a single entry. Split it into smaller ones." }
    return FieldValue.increment(by.toInt())
}

/**
 * Firestore applies writes to its local cache immediately, but the returned task only completes
 * when the server acknowledges it. A shop must keep selling when the internet drops, so writes are
 * started here (undispatched, so the local write happens right away) and never awaited by the UI.
 * Failures such as permission errors are reported through [onError].
 */
class Writes(private val onError: (Throwable) -> Unit) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun fire(block: suspend () -> Unit) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                onError(e)
            }
        }
    }
}

class AuthRepository(private val auth: FirebaseAuth) {
    suspend fun sendPasswordReset(email: String) { auth.sendPasswordResetEmail(email.trim()) }
    val currentUser: Flow<AppUser?> = auth.authStateChanged.map { u -> u?.let { AppUser(it.uid, it.email ?: "") } }
    suspend fun signIn(email: String, password: String) { auth.signInWithEmailAndPassword(email.trim(), password) }
    suspend fun signUp(email: String, password: String) { auth.createUserWithEmailAndPassword(email.trim(), password) }
    suspend fun signOut() = auth.signOut()
}

/** Writes the stock change and its history line for each SKU into [batch]. */
private fun FirebaseFirestore.moveStock(
    batch: WriteBatch,
    changes: List<Pair<String, Long>>,
    names: Map<String, String>,
    reason: MovementReason,
    ref: String,
    by: String,
    now: Long,
) {
    changes.groupBy({ it.first }, { it.second }).forEach { (sku, list) ->
        val change = list.sum()
        if (change == 0L) return@forEach
        batch.update(collection(STOCK).document(sku), "quantity" to increment(change), "updatedAt" to now.fs())
        val movement = StockMovement(newId(), sku, names[sku].orEmpty(), change, reason, ref, now, by)
        batch.set(collection(MOVEMENTS).document(movement.id), movement)
    }
}

class CatalogRepository(private val db: FirebaseFirestore, private val writes: Writes) {
    fun categories(): Flow<List<Category>> = db.collection(CATEGORIES).orderBy("sortOrder").observe()
    fun products(): Flow<List<Product>> =
        db.collection(PRODUCTS).observe<Product>().map { l -> l.sortedBy { it.name.lowercase() } }
    fun stock(): Flow<Map<String, StockItem>> =
        db.collection(STOCK).observe<StockItem>().map { l -> l.associateBy { it.sku } }
    fun movements(limit: Int = 300): Flow<List<StockMovement>> =
        db.collection(MOVEMENTS).orderBy("createdAt", Direction.DESCENDING).limit(limit).observe()

    suspend fun isEmpty(): Boolean = db.collection(PRODUCTS).limit(1).get().documents.isEmpty()

    fun saveCategory(c: Category) {
        val item = c.copy(id = c.id.ifBlank { newId() })
        writes.fire { db.collection(CATEGORIES).document(item.id).set(item) }
    }

    fun deleteCategory(id: String) = writes.fire { db.collection(CATEGORIES).document(id).delete() }

    /**
     * Saves a product. Variants that have no stock record yet get one, holding [opening] pieces.
     * Existing stock is never overwritten here; it only changes through sales, returns,
     * purchases and stock counts.
     */
    fun saveProduct(p: Product, opening: Map<String, Int>, existing: Set<String>, by: String): Product {
        val now = nowMillis()
        val item = p.copy(id = p.id.ifBlank { newId() }, createdAt = if (p.createdAt == 0L) now else p.createdAt)
        val batch = db.batch()
        batch.set(db.collection(PRODUCTS).document(item.id), item)
        item.variants.filter { it.sku !in existing }.forEach { v ->
            val qty = (opening[v.sku] ?: 0).toLong()
            batch.set(db.collection(STOCK).document(v.sku), StockItem(v.sku, item.id, qty, now))
            if (qty != 0L) {
                val m = StockMovement(newId(), v.sku, "${item.name} (${v.label})", qty, MovementReason.OPENING, "", now, by)
                batch.set(db.collection(MOVEMENTS).document(m.id), m)
            }
        }
        writes.fire { batch.commit() }
        return item
    }

    /** Puts each product on sale at [prices] (0 takes it off sale). */
    fun setSalePrices(prices: Map<String, Long>) {
        prices.entries.chunked(400).forEach { chunk ->
            val batch = db.batch()
            chunk.forEach { batch.update(db.collection(PRODUCTS).document(it.key), "salePrice" to it.value.fs()) }
            writes.fire { batch.commit() }
        }
    }

    fun setActive(p: Product, active: Boolean) =
        writes.fire { db.collection(PRODUCTS).document(p.id).update("active" to active) }

    fun deleteProduct(p: Product) {
        val batch = db.batch()
        batch.delete(db.collection(PRODUCTS).document(p.id))
        p.variants.forEach { batch.delete(db.collection(STOCK).document(it.sku)) }
        writes.fire { batch.commit() }
    }

    /** Stock count correction or damaged pieces. */
    fun adjust(sku: String, name: String, change: Long, reason: MovementReason, note: String, by: String) {
        if (change == 0L) return
        val batch = db.batch()
        db.moveStock(batch, listOf(sku to change), mapOf(sku to name), reason, note, by, nowMillis())
        writes.fire { batch.commit() }
    }
}

class SalesRepository(private val db: FirebaseFirestore, private val writes: Writes) {

    private fun range(from: Long, to: Long?): Query {
        var q: Query = db.collection(SALES).where { "createdAt" greaterThanOrEqualTo from.fs() }
        if (to != null) q = q.where { "createdAt" lessThan to.fs() }
        return q.orderBy("createdAt", Direction.DESCENDING)
    }

    fun observe(from: Long, to: Long? = null, limit: Int? = null): Flow<List<Sale>> {
        var q = range(from, to)
        if (limit != null) q = q.limit(limit)
        return q.observe()
    }

    suspend fun fetch(from: Long, to: Long? = null): List<Sale> = range(from, to).fetchAll()

    suspend fun byInvoice(invoiceNo: String): Sale? =
        db.collection(SALES).where { "invoiceNo" equalTo invoiceNo.trim().uppercase() }.fetchAll<Sale>().firstOrNull()

    suspend fun byCustomer(customerId: String): List<Sale> =
        db.collection(SALES).where { "customerId" equalTo customerId }.fetchAll<Sale>().sortedByDescending { it.createdAt }

    /**
     * Saves the bill and, in the same atomic batch: takes the pieces out of stock, logs the
     * movements, updates the customer's totals, khata and points, and uses up the credit note.
     * Works offline.
     */
    fun complete(draft: Sale, creditNoteId: String?): Sale {
        require(draft.items.size <= MAX_LINES) { "Split this into two bills: at most $MAX_LINES lines per bill." }
        val now = nowMillis()
        val sale = draft.copy(id = newId(), invoiceNo = newDocNo("INV", now), createdAt = now)
        val batch = db.batch()
        batch.set(db.collection(SALES).document(sale.id), sale)
        db.moveStock(
            batch, sale.items.map { it.sku to -it.quantity.toLong() }, sale.items.associate { it.sku to it.displayName },
            MovementReason.SALE, sale.invoiceNo, sale.createdBy, now,
        )
        sale.customerId?.let { id ->
            batch.update(
                db.collection(CUSTOMERS).document(id),
                "ordersCount" to increment(1),
                "totalSpent" to increment(sale.total),
                "balance" to increment(sale.creditAmount),
                "points" to increment((sale.pointsEarned - sale.pointsRedeemed).toLong()),
            )
        }
        val used = sale.paidBy(PaymentMethod.CREDIT_NOTE)
        if (creditNoteId != null && used > 0) {
            batch.update(db.collection(RETURNS).document(creditNoteId), "creditRemaining" to increment(-used))
        }
        val gift = sale.paidBy(PaymentMethod.VOUCHER)
        if (gift > 0) batch.update(db.collection(VOUCHERS).document(sale.voucherCode), "balance" to increment(-gift))
        writes.fire { batch.commit() }
        return sale
    }

    /** Cancels a bill that has no returns: stock, khata, points and any credit note go back. */
    fun void(sale: Sale, creditNoteId: String?, by: String) {
        if (sale.status == SaleStatus.VOIDED) return
        require(sale.refundedAmount == 0L) { "This bill already has a return, so it can't be voided." }
        val now = nowMillis()
        val batch = db.batch()
        batch.update(db.collection(SALES).document(sale.id), "status" to SaleStatus.VOIDED.name, "voidedAt" to now.fs(), "voidedBy" to by)
        db.moveStock(
            batch, sale.items.map { it.sku to it.quantity.toLong() }, sale.items.associate { it.sku to it.displayName },
            MovementReason.VOID_RESTORE, sale.invoiceNo, by, now,
        )
        sale.customerId?.let { id ->
            batch.update(
                db.collection(CUSTOMERS).document(id),
                "ordersCount" to increment(-1),
                "totalSpent" to increment(-sale.total),
                "balance" to increment(-sale.creditAmount),
                "points" to increment((sale.pointsRedeemed - sale.pointsEarned).toLong()),
            )
        }
        val used = sale.paidBy(PaymentMethod.CREDIT_NOTE)
        if (creditNoteId != null && used > 0) {
            batch.update(db.collection(RETURNS).document(creditNoteId), "creditRemaining" to increment(used))
        }
        val gift = sale.paidBy(PaymentMethod.VOUCHER)
        if (gift > 0) batch.update(db.collection(VOUCHERS).document(sale.voucherCode), "balance" to increment(gift))
        writes.fire { batch.commit() }
    }

    fun held(): Flow<List<HeldSale>> = db.collection(HELD).orderBy("createdAt").observe()

    fun hold(h: HeldSale) {
        val item = h.copy(id = h.id.ifBlank { newId() }, createdAt = nowMillis())
        writes.fire { db.collection(HELD).document(item.id).set(item) }
    }

    fun removeHeld(id: String) = writes.fire { db.collection(HELD).document(id).delete() }
}

class ReturnRepository(private val db: FirebaseFirestore, private val writes: Writes) {

    fun observe(from: Long, to: Long? = null): Flow<List<SaleReturn>> = query(from, to).observe()
    suspend fun fetch(from: Long, to: Long? = null): List<SaleReturn> = query(from, to).fetchAll()

    private fun query(from: Long, to: Long?): Query {
        var q: Query = db.collection(RETURNS).where { "createdAt" greaterThanOrEqualTo from.fs() }
        if (to != null) q = q.where { "createdAt" lessThan to.fs() }
        return q.orderBy("createdAt", Direction.DESCENDING)
    }

    suspend fun byNumber(returnNo: String): SaleReturn? =
        db.collection(RETURNS).where { "returnNo" equalTo returnNo.trim().uppercase() }.fetchAll<SaleReturn>().firstOrNull()

    /**
     * Takes pieces back from a sale. [quantities] maps line index to pieces; lines in [damaged] are
     * not put back on the shelf.
     */
    fun create(
        sale: Sale,
        quantities: Map<Int, Int>,
        damaged: Set<Int>,
        method: RefundMethod,
        reason: String,
        customer: Customer?,
        by: String,
    ): SaleReturn {
        require(sale.status == SaleStatus.COMPLETED) { "A voided bill can't be returned." }
        val now = nowMillis()
        val items = quantities.filterValues { it > 0 }.map { (i, q) ->
            val line = sale.items[i]
            require(q <= line.quantity - line.returnedQty) { "${line.displayName}: more pieces than were bought." }
            ReturnItem(line.sku, line.displayName, q, Returns.refundFor(sale, i, q), line.unitCost, restock = i !in damaged)
        }
        require(items.isNotEmpty()) { "Choose at least one piece to return." }
        val total = items.sumOf { it.refund }
        val (refundable, khata) = Returns.split(sale, total, customer?.balance ?: 0)
        val result = SaleReturn(
            id = newId(), returnNo = newDocNo("RET", now), saleId = sale.id, invoiceNo = sale.invoiceNo,
            items = items, refundTotal = total, khataAdjusted = khata, method = method,
            creditRemaining = if (method == RefundMethod.CREDIT_NOTE) refundable else 0,
            reason = reason.trim(), customerId = sale.customerId, customerName = sale.customerName,
            salespersonId = sale.salespersonId, createdAt = now, createdBy = by,
        )
        val money = if (method == RefundMethod.CREDIT_NOTE) 0L else refundable

        val batch = db.batch()
        batch.set(db.collection(RETURNS).document(result.id), result)
        val updated = sale.copy(
            items = sale.items.mapIndexed { i, line -> line.copy(returnedQty = line.returnedQty + (quantities[i] ?: 0)) },
            refundedAmount = sale.refundedAmount + total,
            // Everything that did not come off the khata counts as given back to the customer.
            refundedMoney = sale.refundedMoney + refundable,
        )
        batch.set(db.collection(SALES).document(sale.id), updated)
        db.moveStock(
            batch, items.filter { it.restock }.map { it.sku to it.quantity.toLong() }, items.associate { it.sku to it.name },
            MovementReason.RETURN, result.returnNo, by, now,
        )
        if (customer != null) {
            val points = if (sale.total > 0) (sale.pointsEarned.toLong() * total / sale.total) else 0L
            batch.update(
                db.collection(CUSTOMERS).document(customer.id),
                "totalSpent" to increment(-total),
                "balance" to increment(-khata),
                "points" to increment(-points),
            )
        }
        if (money > 0) {
            val payment = when (method) {
                RefundMethod.CARD -> PaymentMethod.CARD
                RefundMethod.WALLET -> PaymentMethod.WALLET
                else -> PaymentMethod.CASH
            }
            val entry = CashEntry(newId(), CashType.REFUND, payment, -money, "Return ${result.returnNo}", result.id, now, by)
            batch.set(db.collection(CASH).document(entry.id), entry)
        }
        writes.fire { batch.commit() }
        return result
    }
}

class CustomerRepository(private val db: FirebaseFirestore, private val writes: Writes) {
    fun customers(): Flow<List<Customer>> = db.collection(CUSTOMERS).orderBy("name").observe()

    fun save(c: Customer): Customer {
        val isNew = c.id.isBlank()
        val item = c.copy(id = c.id.ifBlank { newId() }, createdAt = if (c.createdAt == 0L) nowMillis() else c.createdAt)
        writes.fire {
            val ref = db.collection(CUSTOMERS).document(item.id)
            // Editing a profile must not overwrite totals that sales are incrementing.
            if (isNew) ref.set(item)
            else ref.update("name" to item.name, "phone" to item.phone, "address" to item.address, "measurements" to item.measurements)
        }
        return item
    }

    fun delete(id: String) = writes.fire { db.collection(CUSTOMERS).document(id).delete() }

    fun receivePayment(c: Customer, amount: Long, method: PaymentMethod, by: String) {
        require(amount > 0) { "Enter an amount above zero." }
        val entry = CashEntry(newId(), CashType.CUSTOMER_PAYMENT, method, amount, "Khata: ${c.name}", c.id, nowMillis(), by)
        val batch = db.batch()
        batch.update(db.collection(CUSTOMERS).document(c.id), "balance" to increment(-amount))
        batch.set(db.collection(CASH).document(entry.id), entry)
        writes.fire { batch.commit() }
    }
}

class PurchaseRepository(private val db: FirebaseFirestore, private val writes: Writes) {
    fun suppliers(): Flow<List<Supplier>> = db.collection(SUPPLIERS).orderBy("name").observe()
    fun purchases(limit: Int = 200): Flow<List<Purchase>> =
        db.collection(PURCHASES).orderBy("createdAt", Direction.DESCENDING).limit(limit).observe()

    fun saveSupplier(s: Supplier) {
        val isNew = s.id.isBlank()
        val item = s.copy(id = s.id.ifBlank { newId() }, createdAt = if (s.createdAt == 0L) nowMillis() else s.createdAt)
        writes.fire {
            val ref = db.collection(SUPPLIERS).document(item.id)
            if (isNew) ref.set(item) else ref.update("name" to item.name, "phone" to item.phone, "address" to item.address)
        }
    }

    fun deleteSupplier(id: String) = writes.fire { db.collection(SUPPLIERS).document(id).delete() }

    /** Goods received: adds stock, records the new cost price and what is still owed. */
    fun receive(draft: Purchase, method: PaymentMethod) {
        require(draft.items.isNotEmpty()) { "Add at least one item." }
        require(draft.items.size <= MAX_LINES) { "Split this delivery: at most $MAX_LINES lines at a time." }
        require(draft.paid in 0..draft.total) { "The amount paid can't be more than the bill." }
        val now = nowMillis()
        val p = draft.copy(id = newId(), purchaseNo = newDocNo("PUR", now), createdAt = now)
        val batch = db.batch()
        batch.set(db.collection(PURCHASES).document(p.id), p)
        db.moveStock(
            batch, p.items.map { it.sku to it.quantity.toLong() }, p.items.associate { it.sku to it.name },
            MovementReason.PURCHASE, p.purchaseNo, p.createdBy, now,
        )
        p.items.groupBy { it.productId }.forEach { (productId, lines) ->
            batch.update(db.collection(PRODUCTS).document(productId), "costPrice" to lines.last().unitCost.fs())
        }
        batch.update(db.collection(SUPPLIERS).document(p.supplierId), "balance" to increment(p.total - p.paid))
        if (p.paid > 0) {
            val entry = CashEntry(newId(), CashType.SUPPLIER_PAYMENT, method, -p.paid, "${p.purchaseNo} ${p.supplierName}", p.id, now, p.createdBy)
            batch.set(db.collection(CASH).document(entry.id), entry)
        }
        writes.fire { batch.commit() }
    }

    /** Goods sent back: takes the pieces out of stock and off what the shop owes, at their cost. */
    fun sendBack(draft: Purchase) {
        require(draft.items.isNotEmpty()) { "Add at least one item." }
        require(draft.items.size <= MAX_LINES) { "Split this return: at most $MAX_LINES lines at a time." }
        val now = nowMillis()
        val p = draft.copy(id = newId(), purchaseNo = newDocNo("PRT", now), createdAt = now, paid = 0, isReturn = true)
        val batch = db.batch()
        batch.set(db.collection(PURCHASES).document(p.id), p)
        db.moveStock(
            batch, p.items.map { it.sku to -it.quantity.toLong() }, p.items.associate { it.sku to it.name },
            MovementReason.SUPPLIER_RETURN, p.purchaseNo, p.createdBy, now,
        )
        batch.update(db.collection(SUPPLIERS).document(p.supplierId), "balance" to increment(-p.total))
        writes.fire { batch.commit() }
    }

    fun paySupplier(s: Supplier, amount: Long, method: PaymentMethod, by: String) {
        require(amount > 0) { "Enter an amount above zero." }
        val entry = CashEntry(newId(), CashType.SUPPLIER_PAYMENT, method, -amount, s.name, s.id, nowMillis(), by)
        val batch = db.batch()
        batch.update(db.collection(SUPPLIERS).document(s.id), "balance" to increment(-amount))
        batch.set(db.collection(CASH).document(entry.id), entry)
        writes.fire { batch.commit() }
    }
}

/** Expenses, cash in/out and the cashiers' drawers. */
class MoneyRepository(private val db: FirebaseFirestore, private val writes: Writes) {

    private fun query(from: Long, to: Long?): Query {
        var q: Query = db.collection(CASH).where { "createdAt" greaterThanOrEqualTo from.fs() }
        if (to != null) q = q.where { "createdAt" lessThan to.fs() }
        return q.orderBy("createdAt", Direction.DESCENDING)
    }

    fun observe(from: Long, to: Long? = null): Flow<List<CashEntry>> = query(from, to).observe()
    suspend fun fetch(from: Long, to: Long? = null): List<CashEntry> = query(from, to).fetchAll()

    fun add(type: CashType, amount: Long, method: PaymentMethod, note: String, by: String) {
        require(amount > 0) { "Enter an amount above zero." }
        val signed = if (type == CashType.CASH_IN) amount else -amount
        val entry = CashEntry(newId(), type, method, signed, note.trim(), "", nowMillis(), by)
        writes.fire { db.collection(CASH).document(entry.id).set(entry) }
    }

    fun shifts(limit: Int = 60): Flow<List<Shift>> =
        db.collection(SHIFTS).orderBy("openedAt", Direction.DESCENDING).limit(limit).observe()

    fun openShift(openingCash: Long, by: String) {
        val shift = Shift(id = newId(), openedBy = by, openedAt = nowMillis(), openingCash = openingCash)
        writes.fire { db.collection(SHIFTS).document(shift.id).set(shift) }
    }

    fun closeShift(shift: Shift, counted: Long, expected: Long, note: String) = writes.fire {
        db.collection(SHIFTS).document(shift.id).update(
            "closedAt" to nowMillis().fs(), "countedCash" to counted.fs(), "expectedCash" to expected.fs(), "note" to note.trim(),
        )
    }
}

class AlterationRepository(private val db: FirebaseFirestore, private val writes: Writes) {
    fun jobs(limit: Int = 300): Flow<List<AlterationJob>> =
        db.collection(JOBS).orderBy("createdAt", Direction.DESCENDING).limit(limit).observe()

    /** Books a new job (optionally with an advance) or edits the details of an existing one. */
    fun save(job: AlterationJob, advance: Long, method: PaymentMethod, by: String): AlterationJob {
        val now = nowMillis()
        if (job.id.isNotBlank()) {
            writes.fire {
                db.collection(JOBS).document(job.id).update(
                    "customerName" to job.customerName, "phone" to job.phone, "invoiceNo" to job.invoiceNo,
                    "garment" to job.garment, "work" to job.work, "measurements" to job.measurements,
                    "charge" to job.charge.fs(), "dueAt" to job.dueAt.fs(), "tailor" to job.tailor,
                )
            }
            return job
        }
        val item = job.copy(id = newId(), jobNo = newDocNo("ALT", now), paid = advance, createdAt = now, createdBy = by)
        val batch = db.batch()
        batch.set(db.collection(JOBS).document(item.id), item)
        if (advance > 0) {
            val entry = CashEntry(newId(), CashType.ALTERATION, method, advance, "Advance ${item.jobNo}", item.id, now, by)
            batch.set(db.collection(CASH).document(entry.id), entry)
        }
        writes.fire { batch.commit() }
        return item
    }

    fun setStatus(job: AlterationJob, status: JobStatus) = writes.fire {
        db.collection(JOBS).document(job.id).update(
            "status" to status.name,
            "deliveredAt" to if (status == JobStatus.DELIVERED) nowMillis().fs() else null,
        )
    }

    fun takePayment(job: AlterationJob, amount: Long, method: PaymentMethod, by: String) {
        require(amount in 1..job.balance) { "Enter an amount up to the balance." }
        val entry = CashEntry(newId(), CashType.ALTERATION, method, amount, "Payment ${job.jobNo}", job.id, nowMillis(), by)
        val batch = db.batch()
        batch.update(db.collection(JOBS).document(job.id), "paid" to increment(amount))
        batch.set(db.collection(CASH).document(entry.id), entry)
        writes.fire { batch.commit() }
    }
}

class StaffRepository(private val db: FirebaseFirestore, private val writes: Writes, private val accounts: StaffAccounts) {
    /** Two sign-in screens racing must not turn a new admin back into a pending user. */
    private val profileLock = Mutex()

    fun member(uid: String): Flow<StaffMember?> =
        db.collection(STAFF).document(uid).snapshots(includeMetadataChanges = true)
            // A brand-new profile shows up from the local cache before the server has it. Opening the
            // app then would start queries that the rules still refuse, so wait for the server.
            // (lastLoginAt is only set once the app has opened, so returning users still work offline.)
            .filterNot { it.exists && it.metadata.hasPendingWrites && it.data<StaffMember>().lastLoginAt == null }
            .map { if (it.exists) it.data<StaffMember>() else null }
            .distinctUntilChanged()

    fun all(): Flow<List<StaffMember>> = db.collection(STAFF).observe<StaffMember>().map { l -> l.sortedBy { it.displayName.lowercase() } }

    /**
     * Creates the staff profile on first sign-in. The very first account becomes Admin (the rules
     * allow claiming meta/owner only once); everyone after that waits for an admin to give them a role.
     */
    suspend fun ensureProfile(uid: String, email: String, name: String) = profileLock.withLock {
        val ref = db.collection(STAFF).document(uid)
        if (ref.get().exists) return@withLock
        val now = nowMillis()
        val ownerRef = db.collection(META).document("owner")
        if (!ownerRef.get().exists) {
            val batch = db.batch()
            batch.set(ownerRef, OwnerRecord(uid, now))
            batch.set(ref, StaffMember(uid, email, name, Role.ADMIN, true, 0.0, now))
            try {
                batch.commit()
                return@withLock
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Someone else claimed ownership first; fall through and register as pending.
                if (ref.get().exists) return@withLock
            }
        }
        ref.set(StaffMember(uid, email, name, Role.PENDING, true, 0.0, now))
    }

    fun update(member: StaffMember) = writes.fire { db.collection(STAFF).document(member.uid).set(member) }

    /** Readable before sign-in so the login screen knows whether to offer first-time setup. */
    suspend fun hasOwner(): Boolean = db.collection(META).document("owner").get().exists

    /** Admin creates a staff login and its role. Needs internet; the admin stays signed in. */
    suspend fun createStaff(email: String, password: String, name: String, role: Role, by: String): StaffMember {
        val uid = accounts.createLogin(email, password)
        val member = StaffMember(uid, email.trim().lowercase(), name.trim(), role, true, 0.0, nowMillis(), by)
        db.collection(STAFF).document(uid).set(member)
        return member
    }

    fun touchLogin(uid: String) = writes.fire { db.collection(STAFF).document(uid).update("lastLoginAt" to nowMillis().fs()) }
}

class VoucherRepository(private val db: FirebaseFirestore, private val writes: Writes) {
    suspend fun all(): List<Voucher> = db.collection(VOUCHERS).orderBy("createdAt", Direction.DESCENDING).fetchAll()

    suspend fun byCode(code: String): Voucher? {
        val doc = db.collection(VOUCHERS).document(code.trim().uppercase()).get()
        return if (doc.exists) doc.data<Voucher>() else null
    }

    /** Takes the money and creates the voucher together. */
    fun sell(value: Long, method: PaymentMethod, note: String, by: String): Voucher {
        require(value > 0) { "Enter an amount above zero." }
        val now = nowMillis()
        val voucher = Voucher(newDocNo("GV", now), value, value, note, now, by)
        val entry = CashEntry(newId(), CashType.VOUCHER, method, value, "Voucher ${voucher.code}", voucher.code, now, by)
        val batch = db.batch()
        batch.set(db.collection(VOUCHERS).document(voucher.code), voucher)
        batch.set(db.collection(CASH).document(entry.id), entry)
        writes.fire { batch.commit() }
        return voucher
    }
}

class SettingsRepository(private val db: FirebaseFirestore, private val writes: Writes) {
    private val doc get() = db.collection(SETTINGS).document("store")

    fun settings(): Flow<StoreSettings> =
        doc.snapshots.map { if (it.exists) it.data<StoreSettings>() else StoreSettings() }

    fun save(s: StoreSettings) = writes.fire { doc.set(s) }
}
