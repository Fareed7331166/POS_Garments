package com.aurapos.ui.customers

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aurapos.AppContainer
import com.aurapos.LocalAppContainer
import com.aurapos.export.ExcelExports
import com.aurapos.model.Customer
import com.aurapos.model.PaymentMethod
import com.aurapos.model.Sale
import com.aurapos.ui.components.*
import com.aurapos.ui.theme.PosColors
import com.aurapos.util.formatDate
import com.aurapos.util.money
import com.aurapos.util.parseMoney
import kotlinx.coroutines.flow.*

data class CustomersState(
    val customers: List<Customer> = emptyList(),
    val search: String = "",
    val onlyOwing: Boolean = false,
    val history: List<Sale> = emptyList(),
) {
    val filtered: List<Customer>
        get() = customers.filter {
            (!onlyOwing || it.balance > 0) &&
                (search.isBlank() || it.name.contains(search.trim(), true) || it.phone.contains(search.trim()))
        }
}

class CustomersViewModel(private val c: AppContainer) : BaseViewModel() {
    private val _state = MutableStateFlow(CustomersState())
    val state: StateFlow<CustomersState> = _state.asStateFlow()

    init { c.customers.customers().collectInto { l -> _state.update { it.copy(customers = l) } } }

    fun setSearch(t: String) = _state.update { it.copy(search = t) }
    fun setOwing(on: Boolean) = _state.update { it.copy(onlyOwing = on) }

    fun save(customer: Customer): Boolean {
        val phone = customer.phone.filter { it.isDigit() || it == '+' }
        if (customer.name.isBlank()) { toast("Enter the customer's name."); return false }
        if (phone.isNotBlank() && state.value.customers.any { it.phone == phone && it.id != customer.id }) {
            toast("A customer with this mobile number already exists."); return false
        }
        c.customers.save(customer.copy(name = customer.name.trim(), phone = phone))
        toast("Customer saved")
        return true
    }

    fun delete(customer: Customer) {
        if (customer.balance != 0L) { toast("Settle their khata before deleting."); return }
        c.customers.delete(customer.id); toast("${customer.name} deleted")
    }

    fun loadHistory(id: String) = launchSafe {
        _state.update { it.copy(history = emptyList()) }
        if (c.role.canTakePayment) _state.update { it.copy(history = c.sales.byCustomer(id)) }
    }

    fun receive(customer: Customer, amount: Long, method: PaymentMethod) = launchSafe {
        if (amount > customer.balance) { toast("That is more than they owe."); return@launchSafe }
        c.customers.receivePayment(customer, amount, method, c.userEmail)
        toast("Received ${amount.money()} from ${customer.name}")
    }

    fun export() = launchSafe {
        val rows = state.value.filtered
        if (rows.isEmpty()) { toast("No customers to export."); return@launchSafe }
        toast(c.export(ExcelExports.fileName("customers"), ExcelExports.customers(rows)))
    }
}

@Composable
fun CustomersScreen() {
    val c = LocalAppContainer.current
    val vm = viewModel { CustomersViewModel(c) }
    val s by vm.state.collectAsState()
    CollectMessages(vm.messages)
    var editing by remember { mutableStateOf<Customer?>(null) }
    var openedId by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ScreenHeader("Customers", "${s.customers.size} customers  |  ${s.customers.sumOf { it.balance }.money()} to collect") {
            if (c.role.canTakePayment) ExportButton(vm::export)
            PrimaryButton("Add customer", { editing = Customer() }, color = PosColors.Green)
        }
        PosCard(Modifier.fillMaxWidth().weight(1f)) {
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SearchField(s.search, vm::setSearch, "Name or mobile", Modifier.weight(1f))
                Pill("Owing only", s.onlyOwing, { vm.setOwing(!s.onlyOwing) })
            }
            DataTable(
                rows = s.filtered, key = { it.id }, modifier = Modifier.fillMaxSize(), minWidth = 700.dp,
                onRowClick = { openedId = it.id; vm.loadHistory(it.id) },
                empty = { EmptyState("No customers yet", "Add regulars to track their purchases, khata and points.") },
                columns = listOf(
                    Col("Name", 1.4f) { CellText(it.name, bold = true) },
                    Col("Mobile", 1.1f) { CellText(it.phone.ifBlank { "-" }, muted = true) },
                    Col("Bills", 0.5f, Alignment.End) { CellText("${it.ordersCount}") },
                    Col("Total spent", 1f, Alignment.End) { CellText(it.totalSpent.money()) },
                    Col("Points", 0.6f, Alignment.End) { CellText("${it.points}", muted = true) },
                    Col("Owes", 1f, Alignment.End) { CellText(if (it.balance == 0L) "-" else it.balance.money(), bold = it.balance > 0, color = if (it.balance > 0) PosColors.Danger else null) },
                ),
            )
        }
    }

    s.customers.firstOrNull { it.id == openedId }?.let { cu ->
        var amount by remember(cu.id, cu.balance) { mutableStateOf("") }
        var method by remember { mutableStateOf(PaymentMethod.CASH) }
        AlertDialog(
            onDismissRequest = { openedId = null },
            title = { Text(cu.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (cu.phone.isNotBlank()) LabelValue("Mobile", cu.phone)
                    if (cu.address.isNotBlank()) LabelValue("Address", cu.address)
                    if (cu.measurements.isNotBlank()) Text("Measurements: ${cu.measurements}")
                    LabelValue("Owes", cu.balance.money(), bold = true)
                    if (cu.balance > 0 && c.role.canTakePayment) {
                        PosTextField(amount, { amount = it }, "Amount received", Modifier.fillMaxWidth(), KeyboardType.Decimal)
                        PillGroup(PaymentMethod.entries.filter { it != PaymentMethod.KHATA && it != PaymentMethod.CREDIT_NOTE }, method, { it.label }, { method = it })
                        PrimaryButton("Receive payment", { vm.receive(cu, parseMoney(amount) ?: 0, method) })
                    }
                    if (s.history.isNotEmpty()) SectionTitle("Recent purchases")
                    s.history.take(6).forEach { LabelValue("${it.createdAt.formatDate()}  ${it.itemSummary}".take(44), it.total.money()) }
                }
            },
            confirmButton = { TextButton(onClick = { openedId = null }) { Text("Close") } },
            dismissButton = { TextButton(onClick = { openedId = null; editing = cu }) { Text("Edit") } },
            containerColor = Color.White,
        )
    }

    editing?.let { cu ->
        var name by remember { mutableStateOf(cu.name) }
        var phone by remember { mutableStateOf(cu.phone) }
        var address by remember { mutableStateOf(cu.address) }
        var measurements by remember { mutableStateOf(cu.measurements) }
        FormDialog(
            title = if (cu.id.isBlank()) "Add customer" else "Edit customer",
            onDismiss = { editing = null }, confirmText = "Save",
            onConfirm = { if (vm.save(cu.copy(name = name, phone = phone, address = address.trim(), measurements = measurements.trim()))) editing = null },
            extraAction = if (cu.id.isNotBlank() && c.role.canManage) ({ TextButton(onClick = { vm.delete(cu); editing = null }) { Text("Delete", color = PosColors.Danger) } }) else null,
        ) {
            PosTextField(name, { name = it }, "Name", Modifier.fillMaxWidth())
            PosTextField(phone, { phone = it }, "Mobile number", Modifier.fillMaxWidth(), KeyboardType.Phone)
            PosTextField(address, { address = it }, "Address", Modifier.fillMaxWidth(), singleLine = false)
            PosTextField(measurements, { measurements = it }, "Measurements (chest, waist, length...)", Modifier.fillMaxWidth(), singleLine = false)
        }
    }
}
