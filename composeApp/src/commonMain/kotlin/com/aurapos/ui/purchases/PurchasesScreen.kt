package com.aurapos.ui.purchases

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aurapos.AppContainer
import com.aurapos.LocalAppContainer
import com.aurapos.model.*
import com.aurapos.ui.components.*
import com.aurapos.ui.theme.PosColors
import com.aurapos.util.formatDateTime
import com.aurapos.util.money
import com.aurapos.util.parseMoney
import com.aurapos.util.plainMajor
import kotlinx.coroutines.flow.*

enum class PurchaseTab(val label: String) { PURCHASES("Deliveries"), SUPPLIERS("Suppliers") }

data class PurchasesState(
    val tab: PurchaseTab = PurchaseTab.PURCHASES,
    val purchases: List<Purchase> = emptyList(),
    val suppliers: List<Supplier> = emptyList(),
    val products: List<Product> = emptyList(),
    val stock: Map<String, StockItem> = emptyMap(),
)

class PurchasesViewModel(private val c: AppContainer) : BaseViewModel() {
    private val _state = MutableStateFlow(PurchasesState())
    val state: StateFlow<PurchasesState> = _state.asStateFlow()

    init {
        c.purchases.purchases().collectInto { l -> _state.update { it.copy(purchases = l) } }
        c.purchases.suppliers().collectInto { l -> _state.update { it.copy(suppliers = l) } }
        c.catalog.products().collectInto { l -> _state.update { it.copy(products = l) } }
        c.catalog.stock().collectInto { m -> _state.update { it.copy(stock = m) } }
    }

    fun setTab(t: PurchaseTab) = _state.update { it.copy(tab = t) }

    fun saveSupplier(s: Supplier) {
        if (s.name.isBlank()) { toast("Enter the supplier's name."); return }
        c.purchases.saveSupplier(s.copy(name = s.name.trim()))
    }

    fun deleteSupplier(s: Supplier) {
        if (s.balance != 0L) { toast("Settle their balance before deleting."); return }
        c.purchases.deleteSupplier(s.id)
    }

    fun receive(p: Purchase, method: PaymentMethod): Boolean = try {
        c.purchases.receive(p.copy(createdBy = c.userEmail), method)
        toast("Delivery saved and stock updated")
        true
    } catch (e: IllegalArgumentException) {
        toast(e.message ?: "Check the delivery")
        false
    }

    fun sendBack(p: Purchase): Boolean {
        val short = p.items.firstOrNull { it.quantity > (state.value.stock[it.sku]?.quantity ?: 0) }
        if (short != null) { toast("You don't have ${short.quantity} of ${short.name} in stock."); return false }
        return try {
            c.purchases.sendBack(p.copy(createdBy = c.userEmail))
            toast("Return saved and stock updated")
            true
        } catch (e: IllegalArgumentException) {
            toast(e.message ?: "Check the return")
            false
        }
    }

    fun pay(s: Supplier, amount: Long, method: PaymentMethod) = launchSafe {
        if (amount > s.balance) { toast("That is more than you owe."); return@launchSafe }
        c.purchases.paySupplier(s, amount, method, c.userEmail)
        toast("Paid ${amount.money()} to ${s.name}")
    }
}

private val methods = listOf(PaymentMethod.CASH, PaymentMethod.BANK, PaymentMethod.WALLET, PaymentMethod.CARD)

@Composable
fun PurchasesScreen() {
    val c = LocalAppContainer.current
    val vm = viewModel { PurchasesViewModel(c) }
    val s by vm.state.collectAsState()
    CollectMessages(vm.messages)
    var receiving by remember { mutableStateOf(false) }
    var returning by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Supplier?>(null) }
    var paying by remember { mutableStateOf<Supplier?>(null) }
    var viewing by remember { mutableStateOf<Purchase?>(null) }

    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val owed = s.suppliers.sumOf { it.balance }
        ScreenHeader("Purchases", if (owed < 0) "Suppliers owe you ${(-owed).money()}" else "You owe suppliers ${owed.money()}") {
            OutlinedButton(onClick = { editing = Supplier() }) { Text("Add supplier") }
            OutlinedButton(onClick = { returning = true }) { Text("Return goods") }
            PrimaryButton("Receive goods", { receiving = true }, color = PosColors.Green)
        }
        PillGroup(PurchaseTab.entries, s.tab, { it.label }, vm::setTab)
        PosCard(Modifier.fillMaxWidth().weight(1f)) {
            if (s.tab == PurchaseTab.PURCHASES) DataTable(
                rows = s.purchases, key = { it.id }, modifier = Modifier.fillMaxSize(), onRowClick = { viewing = it },
                empty = { EmptyState("No deliveries yet", "Use Receive goods when stock arrives.") },
                columns = listOf(
                    Col("Number", 1.2f) { CellText(it.purchaseNo, bold = true) },
                    Col("Date", 1.1f) { CellText(it.createdAt.formatDateTime(), muted = true) },
                    Col("Supplier", 1.2f) { CellText(it.supplierName) },
                    Col("Their bill no", 0.9f) { CellText(it.supplierRef.ifBlank { "-" }, muted = true) },
                    Col("Pieces", 0.6f, Alignment.End) { p -> CellText("${p.items.sumOf { it.quantity }}") },
                    Col("Total", 1f, Alignment.End) { CellText((if (it.isReturn) "-" else "") + it.total.money(), bold = true) },
                    Col("Unpaid", 1f, Alignment.End) { CellText(if (it.isReturn) "Returned" else (it.total - it.paid).money(), muted = true) },
                ),
            ) else DataTable(
                rows = s.suppliers, key = { it.id }, modifier = Modifier.fillMaxSize(), minWidth = 640.dp, onRowClick = { editing = it },
                empty = { EmptyState("No suppliers yet", "Add the wholesalers and factories you buy from.") },
                columns = listOf(
                    Col("Name", 1.4f) { CellText(it.name, bold = true) },
                    Col("Mobile", 1f) { CellText(it.phone.ifBlank { "-" }, muted = true) },
                    Col("Address", 1.6f) { CellText(it.address.ifBlank { "-" }, muted = true) },
                    Col("You owe", 1f, Alignment.End) { CellText(if (it.balance < 0) "They owe ${(-it.balance).money()}" else it.balance.money(), bold = it.balance != 0L) },
                    Col("", 0.6f, Alignment.End) { sup -> if (sup.balance > 0) TextButton(onClick = { paying = sup }) { Text("Pay") } },
                ),
            )
        }
    }

    if (receiving) ReceiveDialog(s, vm, returning = false, onDismiss = { receiving = false })
    if (returning) ReceiveDialog(s, vm, returning = true, onDismiss = { returning = false })
    viewing?.let { p ->
        FormDialog("${p.purchaseNo}  |  ${p.supplierName}", { viewing = null }, "Close", { viewing = null }) {
            p.items.forEach { LabelValue("${it.name}  x${it.quantity}", (it.unitCost * it.quantity).money()) }
            LabelValue("Total", p.total.money(), bold = true)
            if (!p.isReturn) LabelValue("Paid at delivery", p.paid.money())
        }
    }
    editing?.let { sup ->
        var name by remember { mutableStateOf(sup.name) }
        var phone by remember { mutableStateOf(sup.phone) }
        var address by remember { mutableStateOf(sup.address) }
        FormDialog(
            title = if (sup.id.isBlank()) "Add supplier" else "Edit supplier", onDismiss = { editing = null }, confirmText = "Save",
            onConfirm = { vm.saveSupplier(sup.copy(name = name, phone = phone.trim(), address = address.trim())); editing = null },
            extraAction = if (sup.id.isNotBlank()) ({ TextButton(onClick = { vm.deleteSupplier(sup); editing = null }) { Text("Delete", color = PosColors.Danger) } }) else null,
        ) {
            PosTextField(name, { name = it }, "Name", Modifier.fillMaxWidth())
            PosTextField(phone, { phone = it }, "Mobile", Modifier.fillMaxWidth(), KeyboardType.Phone)
            PosTextField(address, { address = it }, "Address", Modifier.fillMaxWidth())
        }
    }
    paying?.let { sup ->
        var amount by remember { mutableStateOf(sup.balance.plainMajor()) }
        var method by remember { mutableStateOf(PaymentMethod.CASH) }
        FormDialog("Pay ${sup.name}", { paying = null }, "Record payment", { vm.pay(sup, parseMoney(amount) ?: 0, method); paying = null }) {
            LabelValue("You owe", sup.balance.money())
            PosTextField(amount, { amount = it }, "Amount", Modifier.fillMaxWidth(), KeyboardType.Decimal)
            PillGroup(methods, method, { it.label }, { method = it })
        }
    }
}

private data class DraftLine(val item: PurchaseItem, val qty: String, val cost: String)

@Composable
private fun ReceiveDialog(s: PurchasesState, vm: PurchasesViewModel, returning: Boolean, onDismiss: () -> Unit) {
    var supplier by remember { mutableStateOf<Supplier?>(null) }
    var ref by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var paid by remember { mutableStateOf("") }
    var method by remember { mutableStateOf(PaymentMethod.CASH) }
    val lines = remember { mutableStateListOf<DraftLine>() }
    val total = lines.sumOf { (it.qty.toLongOrNull() ?: 0) * (parseMoney(it.cost) ?: 0) }

    fun addLine(p: Product, v: Variant, qty: Int) {
        val at = lines.indexOfFirst { it.item.sku == v.sku }
        if (at >= 0) lines[at] = lines[at].copy(qty = ((lines[at].qty.toIntOrNull() ?: 0) + qty).toString())
        else lines.add(DraftLine(PurchaseItem(p.id, v.sku, "${p.name} (${v.label.ifBlank { "One size" }})"), qty.toString(), p.costPrice.plainMajor()))
    }

    fun scan() {
        val code = Barcodes.clean(query)
        s.products.forEach { p -> p.variants.firstOrNull { it.sku == code }?.let { addLine(p, it, 1); query = ""; return } }
    }

    val q = query.trim()
    val matches = if (q.length < 2) emptyList() else s.products.filter { it.name.contains(q, true) || it.styleCode.contains(q, true) }.take(5)

    FormDialog(
        title = if (returning) "Return goods to supplier" else "Receive goods", onDismiss = onDismiss,
        confirmText = if (returning) "Save return" else "Save delivery",
        onConfirm = {
            val sup = supplier ?: return@FormDialog
            val items = lines.map { it.item.copy(quantity = it.qty.toIntOrNull() ?: 0, unitCost = parseMoney(it.cost) ?: 0) }.filter { it.quantity > 0 }
            val bill = items.sumOf { it.unitCost * it.quantity }
            val draft = Purchase(supplierId = sup.id, supplierName = sup.name, supplierRef = ref.trim(), items = items, total = bill, paid = parseMoney(paid) ?: 0)
            val ok = if (returning) vm.sendBack(draft) else vm.receive(draft, method)
            if (ok) onDismiss()
        },
        confirmEnabled = supplier != null && lines.isNotEmpty(),
    ) {
        SelectButton(supplier?.name ?: "Choose supplier", s.suppliers, { it.name }, { supplier = it }, Modifier.fillMaxWidth())
        PosTextField(ref, { ref = it }, "Supplier's bill number", Modifier.fillMaxWidth())
        ScanField(query, { query = it }, "Scan a barcode, or type a product name", { scan() }, Modifier.fillMaxWidth())
        matches.forEach { p ->
            Text(
                "Add all sizes: ${p.name} ${p.styleCode}", color = PosColors.Orange,
                modifier = Modifier.fillMaxWidth().clickable { p.variants.forEach { addLine(p, it, 1) }; query = "" }.padding(vertical = 6.dp),
            )
        }
        lines.forEachIndexed { i, line ->
            Column {
                Text(line.item.name, style = MaterialTheme.typography.titleSmall)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(line.qty, { lines[i] = line.copy(qty = it.filter(Char::isDigit).take(5)) }, label = { Text("Qty") }, singleLine = true, modifier = Modifier.width(90.dp))
                    OutlinedTextField(line.cost, { lines[i] = line.copy(cost = it) }, label = { Text("Cost each") }, singleLine = true, modifier = Modifier.weight(1f))
                    IconButton(onClick = { lines.removeAt(i) }) { Icon(Icons.Rounded.Close, "Remove line", tint = PosColors.Muted) }
                }
            }
        }
        LabelValue("Bill total", total.money(), bold = true)
        if (returning) Text("The pieces leave stock and this amount comes off what you owe.", color = PosColors.Muted)
        else {
            PosTextField(paid, { paid = it }, "Paid now (the rest is added to what you owe)", Modifier.fillMaxWidth(), KeyboardType.Decimal)
            PillGroup(methods, method, { it.label }, { method = it })
        }
    }
}
