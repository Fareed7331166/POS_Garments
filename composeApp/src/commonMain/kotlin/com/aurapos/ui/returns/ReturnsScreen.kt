package com.aurapos.ui.returns

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aurapos.AppContainer
import com.aurapos.LocalAppContainer
import com.aurapos.model.*
import com.aurapos.print.ReceiptBuilder
import com.aurapos.ui.components.*
import com.aurapos.ui.theme.PosColors
import com.aurapos.util.formatDateTime
import com.aurapos.util.money
import com.aurapos.util.nowMillis
import kotlinx.coroutines.flow.*

data class ReturnsState(
    val lookup: String = "",
    val sale: Sale? = null,
    val quantities: Map<Int, Int> = emptyMap(),
    val damaged: Set<Int> = emptySet(),
    val method: RefundMethod = RefundMethod.CREDIT_NOTE,
    val reason: String = "",
    val recent: List<SaleReturn> = emptyList(),
    val customers: List<Customer> = emptyList(),
    val settings: StoreSettings = StoreSettings(),
    val done: SaleReturn? = null,
) {
    val customer: Customer? get() = customers.firstOrNull { it.id == sale?.customerId }
    val refund: Long get() = sale?.let { s -> quantities.entries.sumOf { (i, q) -> Returns.refundFor(s, i, q) } } ?: 0
    /** (handed back or credited, taken off the khata) */
    val split: Pair<Long, Long> get() = sale?.let { Returns.split(it, refund, customer?.balance ?: 0) } ?: (0L to 0L)
    val daysOld: Int get() = sale?.let { Returns.daysSince(it, nowMillis()) } ?: 0
}

class ReturnsViewModel(private val c: AppContainer) : BaseViewModel() {
    private val _state = MutableStateFlow(ReturnsState())
    val state: StateFlow<ReturnsState> = _state.asStateFlow()

    init {
        c.returns.observe(DateRange.MONTH.from).collectInto { l -> _state.update { it.copy(recent = l) } }
        c.customers.customers().collectInto { l -> _state.update { it.copy(customers = l) } }
        c.settings.settings().collectInto { s -> _state.update { it.copy(settings = s) } }
    }

    fun setLookup(t: String) = _state.update { it.copy(lookup = t) }
    fun setMethod(m: RefundMethod) = _state.update { it.copy(method = m) }
    fun setReason(t: String) = _state.update { it.copy(reason = t) }
    fun setQuantity(line: Int, q: Int) = _state.update { s ->
        val item = s.sale?.items?.getOrNull(line) ?: return@update s
        s.copy(quantities = s.quantities + (line to q.coerceIn(0, item.quantity - item.returnedQty)))
    }
    fun setDamaged(line: Int, on: Boolean) = _state.update { it.copy(damaged = if (on) it.damaged + line else it.damaged - line) }
    fun dismiss() = _state.update { it.copy(done = null) }

    fun find(invoiceNo: String = state.value.lookup) = launchSafe {
        if (invoiceNo.isBlank()) return@launchSafe
        val sale = c.sales.byInvoice(invoiceNo)
        when {
            sale == null -> toast("No invoice \"${invoiceNo.trim()}\".")
            sale.status == SaleStatus.VOIDED -> toast("${sale.invoiceNo} was voided.")
            else -> _state.update { it.copy(sale = sale, lookup = sale.invoiceNo, quantities = emptyMap(), damaged = emptySet(), reason = "") }
        }
    }

    fun submit() {
        val s = state.value
        val sale = s.sale ?: return
        if (s.refund <= 0 && s.quantities.values.sum() == 0) { toast("Choose the pieces being returned."); return }
        if (s.daysOld > s.settings.returnDays && !c.role.canManage) {
            toast("This bill is older than ${s.settings.returnDays} days. A manager has to accept it."); return
        }
        launchSafe {
            val result = c.returns.create(sale, s.quantities, s.damaged, s.method, s.reason, s.customer, c.userEmail)
            _state.update { it.copy(done = result, sale = null, lookup = "", quantities = emptyMap(), damaged = emptySet(), reason = "") }
        }
    }

    fun print(r: SaleReturn) = launchSafe {
        val settings = state.value.settings
        c.printer.print(ReceiptBuilder.saleReturn(r, settings), settings)
        toast("Sent to printer")
    }
}

@Composable
fun ReturnsScreen(onUseCredit: (String) -> Unit) {
    val c = LocalAppContainer.current
    val vm = viewModel { ReturnsViewModel(c) }
    val s by vm.state.collectAsState()
    CollectMessages(vm.messages)
    var viewing by remember { mutableStateOf<SaleReturn?>(null) }

    val request by c.returnRequest.collectAsState()
    LaunchedEffect(request) { if (request.isNotBlank()) { vm.find(request); c.returnRequest.value = "" } }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ScreenHeader("Returns and exchange", "Scan the invoice barcode on the customer's receipt.")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ScanField(s.lookup, vm::setLookup, "Invoice number", { vm.find() }, Modifier.weight(1f).widthIn(max = 420.dp))
            PrimaryButton("Find bill", { vm.find() })
        }

        s.sale?.let { sale ->
            PosCard(Modifier.fillMaxWidth(), padding = 16.dp) {
                SectionTitle("${sale.invoiceNo}  |  ${sale.customerName}")
                Text("${sale.createdAt.formatDateTime()}  |  paid ${sale.total.money()}", color = PosColors.Muted)
                if (s.daysOld > s.settings.returnDays) Text("Outside the ${s.settings.returnDays}-day return window.", color = PosColors.Danger)
                sale.items.forEachIndexed { i, item ->
                    HorizontalDivider(Modifier.padding(vertical = 8.dp), color = PosColors.Border)
                    val left = item.quantity - item.returnedQty
                    val q = s.quantities[i] ?: 0
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(item.displayName, style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Bought ${item.quantity}" + (if (item.returnedQty > 0) ", already returned ${item.returnedQty}" else ""),
                                style = MaterialTheme.typography.bodySmall, color = PosColors.Muted,
                            )
                        }
                        if (left > 0) {
                            if (q > 0) {
                                Text("Damaged", style = MaterialTheme.typography.labelSmall)
                                Checkbox(checked = i in s.damaged, onCheckedChange = { vm.setDamaged(i, it) })
                            }
                            QtyStepper(q, { vm.setQuantity(i, q - 1) }, { vm.setQuantity(i, q + 1) })
                        } else Text("Returned", color = PosColors.Muted)
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp), color = PosColors.Border)
                LabelValue("Return value", s.refund.money(), bold = true)
                val (back, khata) = s.split
                if (khata > 0) LabelValue("Comes off the customer's khata", khata.money())
                if (khata > 0) LabelValue("Given back", back.money())
                Text("How to give it back", style = MaterialTheme.typography.labelMedium, color = PosColors.Muted)
                PillGroup(RefundMethod.entries, s.method, { it.label }, vm::setMethod)
                PosTextField(s.reason, vm::setReason, "Reason (wrong size, defect...)", Modifier.fillMaxWidth())
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton("Process return", vm::submit, enabled = s.quantities.values.sum() > 0)
                }
            }
        }

        PosCard(Modifier.fillMaxWidth(), padding = 16.dp) {
            SectionTitle("Returns in the last 30 days")
            if (s.recent.isEmpty()) Text("None yet.", color = PosColors.Muted)
            s.recent.take(50).forEach { r ->
                Row(Modifier.fillMaxWidth().clickable { viewing = r }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${r.returnNo}  |  ${r.invoiceNo}", style = MaterialTheme.typography.titleSmall)
                        Text("${r.createdAt.formatDateTime()}  |  ${r.items.sumOf { it.quantity }} pcs  |  ${r.method.label}", style = MaterialTheme.typography.bodySmall, color = PosColors.Muted)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(r.refundTotal.money(), style = MaterialTheme.typography.titleSmall)
                        if (r.creditRemaining > 0) Text("${r.creditRemaining.money()} unused", style = MaterialTheme.typography.bodySmall, color = PosColors.Green)
                    }
                }
                HorizontalDivider(color = PosColors.Border)
            }
        }
    }

    (s.done ?: viewing)?.let { r ->
        val close = { vm.dismiss(); viewing = null }
        ReceiptPreviewDialog(ReceiptBuilder.saleReturn(r, s.settings), onPrint = { vm.print(r) }, onDismiss = close) {
            if (r.creditRemaining > 0) TextButton(onClick = { close(); onUseCredit(r.returnNo) }) { Text("Exchange now") }
        }
    }
}
