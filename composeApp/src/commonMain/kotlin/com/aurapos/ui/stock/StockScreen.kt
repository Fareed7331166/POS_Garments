package com.aurapos.ui.stock

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aurapos.AppContainer
import com.aurapos.LocalAppContainer
import com.aurapos.export.ExcelExports
import com.aurapos.model.*
import com.aurapos.ui.components.*
import com.aurapos.ui.theme.PosColors
import com.aurapos.util.formatDateTime
import com.aurapos.util.money
import kotlinx.coroutines.flow.*

enum class StockTab(val label: String) { ALL("All"), LOW("Low"), OUT("Out of stock"), HISTORY("History") }

data class StockRow(val product: Product, val variant: Variant, val quantity: Long) {
    val name: String get() = "${product.name} (${variant.label.ifBlank { "One size" }})"
}

data class StockState(
    val products: List<Product> = emptyList(),
    val categories: List<Category> = emptyList(),
    val stock: Map<String, StockItem> = emptyMap(),
    val movements: List<StockMovement> = emptyList(),
    val tab: StockTab = StockTab.ALL,
    val search: String = "",
) {
    val rows: List<StockRow> get() = products.flatMap { p -> p.variants.map { StockRow(p, it, stock[it.sku]?.quantity ?: 0) } }
    val visible: List<StockRow>
        get() = rows.filter { r ->
            val inTab = when (tab) {
                StockTab.LOW -> r.quantity > 0 && r.quantity <= r.product.reorderLevel
                StockTab.OUT -> r.quantity <= 0
                else -> true
            }
            val q = search.trim()
            inTab && (q.isEmpty() || r.product.name.contains(q, true) || r.variant.sku.equals(q, true) || r.product.styleCode.contains(q, true))
        }
    val history: List<StockMovement>
        get() = search.trim().let { q -> if (q.isEmpty()) movements else movements.filter { it.itemName.contains(q, true) || it.sku.equals(q, true) || it.ref.contains(q, true) } }
}

class StockViewModel(private val c: AppContainer) : BaseViewModel() {
    private val _state = MutableStateFlow(StockState())
    val state: StateFlow<StockState> = _state.asStateFlow()

    init {
        c.catalog.products().collectInto { l -> _state.update { it.copy(products = l) } }
        c.catalog.categories().collectInto { l -> _state.update { it.copy(categories = l) } }
        c.catalog.stock().collectInto { m -> _state.update { it.copy(stock = m) } }
        c.catalog.movements().collectInto { l -> _state.update { it.copy(movements = l) } }
    }

    fun setTab(t: StockTab) = _state.update { it.copy(tab = t) }
    fun setSearch(t: String) = _state.update { it.copy(search = t) }

    fun adjust(row: StockRow, reason: MovementReason, amount: Long, note: String) {
        val change = if (reason == MovementReason.DAMAGE) -amount else amount - row.quantity
        if (change == 0L) { toast("No change to record."); return }
        c.catalog.adjust(row.variant.sku, row.name, change, reason, note.trim(), c.userEmail)
        toast("${row.name}: ${if (change > 0) "+" else ""}$change recorded")
    }

    fun export() = launchSafe {
        val s = state.value
        if (s.products.isEmpty()) { toast("No stock to export."); return@launchSafe }
        toast(c.export(ExcelExports.fileName("stock"), ExcelExports.stock(s.products, s.categories, s.stock)))
    }
}

@Composable
fun StockScreen() {
    val c = LocalAppContainer.current
    val vm = viewModel { StockViewModel(c) }
    val s by vm.state.collectAsState()
    CollectMessages(vm.messages)
    var adjusting by remember { mutableStateOf<StockRow?>(null) }
    val rows = s.rows

    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ScreenHeader("Stock", "Every size and colour. Deliveries are entered on Purchases.") { ExportButton(vm::export) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatCard("Pieces", "${rows.sumOf { it.quantity }}", Modifier.weight(1f))
            StatCard("Value at cost", rows.sumOf { it.quantity * it.product.costPrice }.money(), Modifier.weight(1f))
            StatCard("Value at retail", rows.sumOf { it.quantity * it.product.sellingPrice }.money(), Modifier.weight(1f))
        }
        PosCard(Modifier.fillMaxWidth().weight(1f)) {
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillGroup(StockTab.entries, s.tab, { it.label }, vm::setTab, Modifier.weight(1f))
                SearchField(s.search, vm::setSearch, "Item or barcode", Modifier.width(230.dp))
            }
            if (s.tab == StockTab.HISTORY) DataTable(
                rows = s.history, key = { it.id }, modifier = Modifier.fillMaxSize(),
                empty = { EmptyState("No stock history yet", "Sales, returns, deliveries and counts are logged here.") },
                columns = listOf(
                    Col("Date", 1.1f) { CellText(it.createdAt.formatDateTime(), muted = true) },
                    Col("Item", 2f) { CellText(it.itemName, bold = true) },
                    Col("Change", 0.6f, Alignment.End) { CellText((if (it.change > 0) "+" else "") + it.change, color = if (it.change >= 0) PosColors.Green else PosColors.Danger) },
                    Col("Reason", 1f) { CellText(it.reason.label) },
                    Col("Reference / note", 1.3f) { CellText(it.ref.ifBlank { "-" }, muted = true) },
                    Col("By", 0.9f) { CellText(it.by.substringBefore('@'), muted = true) },
                ),
            ) else DataTable(
                rows = s.visible, key = { it.variant.sku }, modifier = Modifier.fillMaxSize(),
                empty = { EmptyState("Nothing to show", "Add products with sizes and colours first.") },
                columns = listOf(
                    Col("Item", 2f) { CellText(it.name, bold = true) },
                    Col("Barcode", 1f) { CellText(it.variant.sku, muted = true) },
                    Col("Brand", 0.9f) { CellText(it.product.brand.ifBlank { "-" }, muted = true) },
                    Col("In stock", 0.6f, Alignment.End) { CellText("${it.quantity}", bold = true) },
                    Col("Value", 0.9f, Alignment.End) { CellText((it.quantity * it.product.costPrice).money()) },
                    Col("Status", 0.7f, Alignment.End) {
                        when {
                            it.quantity <= 0 -> StatusChip("Out", PosColors.Danger, PosColors.DangerSoft)
                            it.quantity <= it.product.reorderLevel -> StatusChip("Low", PosColors.Amber, PosColors.AmberSoft)
                            else -> StatusChip("OK", PosColors.Green, PosColors.GreenSoft)
                        }
                    },
                    Col("", 0.6f, Alignment.End) { row -> TextButton(onClick = { adjusting = row }) { Text("Update", color = PosColors.Orange) } },
                ),
            )
        }
    }

    adjusting?.let { row ->
        var reason by remember { mutableStateOf(MovementReason.ADJUSTMENT) }
        var amount by remember { mutableStateOf("") }
        var note by remember { mutableStateOf("") }
        val value = amount.toLongOrNull()
        FormDialog(
            title = row.name, onDismiss = { adjusting = null }, confirmText = "Record",
            onConfirm = { vm.adjust(row, reason, value ?: 0, note); adjusting = null }, confirmEnabled = value != null,
        ) {
            Text("In stock now: ${row.quantity}")
            PillGroup(listOf(MovementReason.ADJUSTMENT, MovementReason.DAMAGE), reason, { it.label }, { reason = it })
            PosTextField(amount, { amount = it.filter(Char::isDigit).take(5) }, if (reason == MovementReason.DAMAGE) "Pieces damaged or lost" else "Pieces counted on the shelf", Modifier.fillMaxWidth(), KeyboardType.Number)
            PosTextField(note, { note = it }, "Note (optional)", Modifier.fillMaxWidth())
        }
    }
}
