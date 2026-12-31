package com.aurapos.ui.sales

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aurapos.AppContainer
import com.aurapos.LocalAppContainer
import com.aurapos.export.ExcelExports
import com.aurapos.model.Sale
import com.aurapos.model.SaleStatus
import com.aurapos.model.StoreSettings
import com.aurapos.print.ReceiptBuilder
import com.aurapos.ui.components.*
import com.aurapos.ui.theme.PosColors
import com.aurapos.util.formatDateTime
import com.aurapos.util.money
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

data class SalesState(
    val range: DateRange = DateRange.TODAY,
    val sales: List<Sale> = emptyList(),
    val search: String = "",
    val settings: StoreSettings = StoreSettings(),
    val loading: Boolean = true,
) {
    val filtered: List<Sale>
        get() = search.trim().let { q ->
            if (q.isEmpty()) sales else sales.filter { s ->
                s.invoiceNo.contains(q, true) || s.customerName.contains(q, true) || s.salespersonName.contains(q, true) ||
                    s.items.any { it.name.contains(q, true) || it.sku.equals(q, true) }
            }
        }
}

@OptIn(ExperimentalCoroutinesApi::class)
class SalesViewModel(private val c: AppContainer) : BaseViewModel() {
    private val _state = MutableStateFlow(SalesState())
    val state: StateFlow<SalesState> = _state.asStateFlow()
    private val range = MutableStateFlow(DateRange.TODAY)

    init {
        viewModelScope.launch {
            range.flatMapLatest { c.sales.observe(it.from, it.to) }
                .catch { toast("Couldn't load sales: ${it.message}") }
                .collect { l -> _state.update { it.copy(sales = l, loading = false) } }
        }
        c.settings.settings().collectInto { s -> _state.update { it.copy(settings = s) } }
    }

    fun setRange(r: DateRange) { _state.update { it.copy(range = r, sales = emptyList(), loading = true) }; range.value = r }
    fun setSearch(t: String) = _state.update { it.copy(search = t) }

    fun export() = launchSafe {
        val rows = state.value.filtered
        if (rows.isEmpty()) { toast("No sales to export."); return@launchSafe }
        toast(c.export(ExcelExports.fileName("sales"), ExcelExports.sales(rows)))
    }

    fun print(sale: Sale) = launchSafe {
        val settings = state.value.settings
        c.printer.print(ReceiptBuilder.sale(sale, settings, "Sales receipt (copy)"), settings)
        toast("Sent to printer")
    }

    fun void(sale: Sale) = launchSafe {
        val noteId = sale.creditNoteNo.takeIf { it.isNotBlank() }?.let { c.returns.byNumber(it)?.id }
        c.sales.void(sale, noteId, c.userEmail)
        toast("${sale.invoiceNo} voided and stock restored")
    }
}

@Composable
fun SalesScreen(onReturn: (String) -> Unit) {
    val c = LocalAppContainer.current
    val vm = viewModel { SalesViewModel(c) }
    val s by vm.state.collectAsState()
    CollectMessages(vm.messages)
    var selected by remember { mutableStateOf<Sale?>(null) }
    var voiding by remember { mutableStateOf<Sale?>(null) }

    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val done = s.filtered.filter { it.status == SaleStatus.COMPLETED }
        ScreenHeader("Sales", "${done.size} bills  |  ${done.sumOf { it.total }.money()}") { ExportButton(vm::export) }
        PosCard(Modifier.fillMaxWidth().weight(1f)) {
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillGroup(DateRange.entries, s.range, { it.label }, vm::setRange, Modifier.weight(1f))
                SearchField(s.search, vm::setSearch, "Invoice, customer, item", Modifier.width(240.dp))
            }
            DataTable(
                rows = s.filtered, key = { it.id }, modifier = Modifier.fillMaxSize(), onRowClick = { selected = it }, minWidth = 900.dp,
                empty = { EmptyState(if (s.loading) "Loading sales" else "No sales in this period", "Bills you complete appear here.") },
                columns = listOf(
                    Col("Invoice", 1.2f) { CellText(it.invoiceNo, bold = true) },
                    Col("Date", 1.1f) { CellText(it.createdAt.formatDateTime(), muted = true) },
                    Col("Customer", 1f) { CellText(it.customerName) },
                    Col("Items", 2f) { CellText(it.itemSummary, muted = true) },
                    Col("Payment", 1f) { sale -> CellText(sale.payments.joinToString(" + ") { it.method.label }) },
                    Col("Total", 0.9f, Alignment.End) { CellText(it.total.money(), bold = true) },
                    Col("Status", 0.8f, Alignment.End) {
                        when {
                            it.status == SaleStatus.VOIDED -> StatusChip("Voided", PosColors.Danger, PosColors.DangerSoft)
                            it.refundedAmount > 0 -> StatusChip("Returned", PosColors.Amber, PosColors.AmberSoft)
                            else -> StatusChip("Completed", PosColors.Green, PosColors.GreenSoft)
                        }
                    },
                ),
            )
        }
    }

    selected?.let { row ->
        val sale = s.sales.firstOrNull { it.id == row.id } ?: row
        ReceiptPreviewDialog(ReceiptBuilder.sale(sale, s.settings), onPrint = { vm.print(sale) }, onDismiss = { selected = null }) {
            if (sale.status == SaleStatus.COMPLETED) {
                if (c.role.canTakePayment) TextButton(onClick = { selected = null; onReturn(sale.invoiceNo) }) { Text("Return") }
                if (c.role.canManage && sale.refundedAmount == 0L) TextButton(onClick = { voiding = sale }) { Text("Void", color = PosColors.Danger) }
            }
        }
    }
    voiding?.let { sale ->
        ConfirmDialog(
            "Void ${sale.invoiceNo}?", "The bill stays in history marked as voided and its pieces go back into stock. This can't be undone.",
            "Void bill", onConfirm = { vm.void(sale); selected = null }, onDismiss = { voiding = null },
        )
    }
}
