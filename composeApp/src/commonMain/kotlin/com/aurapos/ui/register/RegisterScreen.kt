package com.aurapos.ui.register

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import com.aurapos.print.ReceiptBuilder
import com.aurapos.print.ReceiptDoc
import com.aurapos.ui.components.*
import com.aurapos.ui.theme.PosColors
import com.aurapos.util.formatDateTime
import com.aurapos.util.money
import com.aurapos.util.parseMoney
import kotlinx.coroutines.flow.*

data class RegisterState(
    val shifts: List<Shift> = emptyList(),
    val sales: List<Sale> = emptyList(),
    val cash: List<CashEntry> = emptyList(),
    val settings: StoreSettings = StoreSettings(),
    val me: String = "",
) {
    val current: Shift? get() = shifts.firstOrNull { it.isOpen && it.openedBy == me }
    val drawer: DrawerSummary? get() = current?.let { DrawerSummary.of(it, sales, cash) }
}

class RegisterViewModel(private val c: AppContainer) : BaseViewModel() {
    private val _state = MutableStateFlow(RegisterState(me = c.userEmail))
    val state: StateFlow<RegisterState> = _state.asStateFlow()

    var soldVoucher by mutableStateOf<Voucher?>(null)
        private set

    fun sellVoucher(value: Long, method: PaymentMethod, note: String) = launchSafe {
        soldVoucher = c.vouchers.sell(value, method, note, c.userEmail)
    }

    fun closeVoucher() { soldVoucher = null }
    fun printVoucher(doc: ReceiptDoc) = launchSafe { c.printer.print(doc, state.value.settings); toast("Sent to printer") }

    init {
        c.money.shifts().collectInto { l -> _state.update { it.copy(shifts = l) } }
        // A month covers any drawer that was left open.
        c.sales.observe(DateRange.MONTH.from).collectInto { l -> _state.update { it.copy(sales = l) } }
        c.money.observe(DateRange.MONTH.from).collectInto { l -> _state.update { it.copy(cash = l) } }
        c.settings.settings().collectInto { s -> _state.update { it.copy(settings = s) } }
    }

    fun open(amount: Long) {
        if (state.value.current != null) return
        c.money.openShift(amount, c.userEmail)
        toast("Register opened with ${amount.money()}")
    }

    fun close(counted: Long, note: String) {
        val s = state.value
        val shift = s.current ?: return
        val expected = s.drawer?.expected ?: return
        c.money.closeShift(shift, counted, expected, note)
        val diff = counted - expected
        toast(if (diff == 0L) "Register closed. Cash matches." else "Register closed. ${if (diff < 0) "Short" else "Over"} by ${diff.money()}")
    }

    fun add(type: CashType, amount: Long, method: PaymentMethod, note: String): Boolean {
        if (amount <= 0) { toast("Enter an amount above zero."); return false }
        if (type == CashType.EXPENSE && note.isBlank()) { toast("Say what the money was spent on."); return false }
        c.money.add(type, amount, method, note, c.userEmail)
        toast("${type.label}: ${amount.money()} recorded")
        return true
    }

    fun report(shift: Shift): ReceiptDoc {
        val s = state.value
        val until = shift.closedAt ?: Long.MAX_VALUE
        val mine = s.sales.filter { it.createdBy == shift.openedBy && it.createdAt in shift.openedAt..until }
        return ReceiptBuilder.shiftReport(shift, DrawerSummary.of(shift, s.sales, s.cash), Report.of(mine, emptyList(), emptyList()), s.settings)
    }

    fun print(doc: ReceiptDoc) = launchSafe {
        c.printer.print(doc, state.value.settings)
        toast("Sent to printer")
    }
}

@Composable
fun RegisterScreen() {
    val c = LocalAppContainer.current
    val vm = viewModel { RegisterViewModel(c) }
    val s by vm.state.collectAsState()
    var sellingVoucher by remember { mutableStateOf(false) }
    CollectMessages(vm.messages)
    var viewing by remember { mutableStateOf<Shift?>(null) }
    var amount by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var closing by remember { mutableStateOf(false) }
    var entryType by remember { mutableStateOf<CashType?>(null) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ScreenHeader("Cash register", "Your drawer, expenses and cash in or out.") {
            OutlinedButton(onClick = { sellingVoucher = true }) { Text("Sell gift voucher") }
            OutlinedButton(onClick = { entryType = CashType.EXPENSE }) { Text("Add expense") }
            OutlinedButton(onClick = { entryType = CashType.CASH_IN }) { Text("Cash in") }
            OutlinedButton(onClick = { entryType = CashType.CASH_OUT }) { Text("Cash out") }
        }

        PosCard(Modifier.fillMaxWidth(), padding = 16.dp) {
            val shift = s.current
            val drawer = s.drawer
            if (shift == null || drawer == null) {
                SectionTitle("Open the register")
                Text("Count the cash in the drawer before the first sale.", color = PosColors.Muted)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PosTextField(amount, { amount = it }, "Opening cash", Modifier.width(220.dp), KeyboardType.Decimal)
                    PrimaryButton("Open register", { vm.open(parseMoney(amount) ?: 0); amount = "" }, enabled = parseMoney(amount) != null)
                }
            } else {
                SectionTitle("Open since ${shift.openedAt.formatDateTime()}")
                LabelValue("Opening cash", drawer.opening.money())
                LabelValue("Cash sales", drawer.cashSales.money())
                drawer.entries.forEach { (type, v) -> LabelValue(type.label, v.money()) }
                LabelValue("Cash that should be in the drawer", drawer.expected.money(), bold = true)
                Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton("Close register", { closing = true })
                    OutlinedButton(onClick = { viewing = shift }) { Text("X report") }
                }
            }
        }

        PosCard(Modifier.fillMaxWidth(), padding = 16.dp) {
            SectionTitle("Money book, today")
            val today = s.cash.filter { it.createdAt >= DateRange.TODAY.from && (c.role.canManage || it.by == c.userEmail) }
            if (today.isEmpty()) Text("No entries today.", color = PosColors.Muted)
            today.forEach { e ->
                LabelValue("${e.type.label}: ${e.note.ifBlank { "-" }}  (${e.method.label}, ${e.by.substringBefore('@')})", e.amount.money(), color = if (e.amount < 0) PosColors.Danger else PosColors.Green)
            }
        }

        PosCard(Modifier.fillMaxWidth(), padding = 16.dp) {
            SectionTitle("Past registers")
            val past = s.shifts.filter { !it.isOpen && (c.role.canManage || it.openedBy == c.userEmail) }
            if (past.isEmpty()) Text("None yet.", color = PosColors.Muted)
            past.take(30).forEach { sh ->
                Row(Modifier.fillMaxWidth().clickable { viewing = sh }.padding(vertical = 8.dp)) {
                    Text("${sh.openedAt.formatDateTime()}  |  ${sh.openedBy.substringBefore('@')}", Modifier.weight(1f))
                    val d = sh.difference ?: 0
                    Text(if (d == 0L) "Matched" else "${if (d < 0) "Short" else "Over"} ${d.money()}", color = if (d < 0) PosColors.Danger else PosColors.Green)
                }
                HorizontalDivider(color = PosColors.Border)
            }
        }
    }

    if (closing) {
        var counted by remember { mutableStateOf("") }
        FormDialog("Close register", { closing = false }, "Close register", { vm.close(parseMoney(counted) ?: 0, note); closing = false; note = "" }, confirmEnabled = parseMoney(counted) != null) {
            LabelValue("Expected", (s.drawer?.expected ?: 0).money(), bold = true)
            PosTextField(counted, { counted = it }, "Cash counted", Modifier.fillMaxWidth(), KeyboardType.Decimal)
            parseMoney(counted)?.let { LabelValue("Difference", (it - (s.drawer?.expected ?: 0)).money()) }
            PosTextField(note, { note = it }, "Note (optional)", Modifier.fillMaxWidth())
        }
    }
    entryType?.let { type ->
        var value by remember { mutableStateOf("") }
        var text by remember { mutableStateOf("") }
        var method by remember { mutableStateOf(PaymentMethod.CASH) }
        FormDialog(type.label, { entryType = null }, "Record", { if (vm.add(type, parseMoney(value) ?: 0, method, text)) entryType = null }) {
            PosTextField(value, { value = it }, "Amount", Modifier.fillMaxWidth(), KeyboardType.Decimal)
            PosTextField(text, { text = it }, if (type == CashType.EXPENSE) "Spent on (rent, bills, tea, salary...)" else "Note", Modifier.fillMaxWidth())
            if (type == CashType.EXPENSE) {
                PillGroup(listOf(PaymentMethod.CASH, PaymentMethod.BANK, PaymentMethod.WALLET, PaymentMethod.CARD), method, { it.label }, { method = it })
                Text("Only cash expenses come out of the drawer.", color = PosColors.Muted)
            }
        }
    }
    viewing?.let { sh ->
        val doc = vm.report(sh)
        ReceiptPreviewDialog(doc, onPrint = { vm.print(doc) }, onDismiss = { viewing = null })
    }
    if (sellingVoucher) SellVoucherDialog(vm::sellVoucher, onDismiss = { sellingVoucher = false })
    vm.soldVoucher?.let { v ->
        val doc = ReceiptBuilder.voucher(v, vm.state.value.settings)
        ReceiptPreviewDialog(doc, onPrint = { vm.printVoucher(doc) }, onDismiss = { vm.closeVoucher() })
    }
}

@Composable
private fun SellVoucherDialog(onSell: (Long, PaymentMethod, String) -> Unit, onDismiss: () -> Unit) {
    var value by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var method by remember { mutableStateOf(PaymentMethod.CASH) }
    val amount = parseMoney(value) ?: 0
    FormDialog("Sell gift voucher", onDismiss, "Take money and create", { onSell(amount, method, note.trim()); onDismiss() }, confirmEnabled = amount > 0) {
        PosTextField(value, { value = it }, "Voucher amount", Modifier.fillMaxWidth(), KeyboardType.Decimal)
        PosTextField(note, { note = it }, "For (optional)", Modifier.fillMaxWidth())
        PillGroup(listOf(PaymentMethod.CASH, PaymentMethod.CARD, PaymentMethod.WALLET, PaymentMethod.BANK), method, { it.label }, { method = it })
    }
}
