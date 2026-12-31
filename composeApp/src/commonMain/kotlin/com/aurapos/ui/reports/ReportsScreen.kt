package com.aurapos.ui.reports

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aurapos.AppContainer
import com.aurapos.LocalAppContainer
import com.aurapos.export.ExcelExports
import com.aurapos.model.*
import com.aurapos.ui.components.*
import com.aurapos.ui.theme.PosColors
import com.aurapos.util.money
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*

data class ReportsState(
    val range: DateRange = DateRange.MONTH,
    val group: ReportGroup = ReportGroup.PRODUCT,
    val sales: List<Sale> = emptyList(),
    val returns: List<SaleReturn> = emptyList(),
    val cash: List<CashEntry> = emptyList(),
    val staff: List<StaffMember> = emptyList(),
    val products: List<Product> = emptyList(),
    val stock: Map<String, StockItem> = emptyMap(),
    val customers: List<Customer> = emptyList(),
    val suppliers: List<Supplier> = emptyList(),
    val loading: Boolean = true,
)

class ReportsViewModel(private val c: AppContainer) : BaseViewModel() {
    private val _state = MutableStateFlow(ReportsState())
    val state: StateFlow<ReportsState> = _state.asStateFlow()
    private var loading: Job? = null

    init {
        c.staff.all().collectInto { l -> _state.update { it.copy(staff = l) } }
        c.catalog.products().collectInto { l -> _state.update { it.copy(products = l) } }
        c.catalog.stock().collectInto { m -> _state.update { it.copy(stock = m) } }
        c.customers.customers().collectInto { l -> _state.update { it.copy(customers = l) } }
        c.purchases.suppliers().collectInto { l -> _state.update { it.copy(suppliers = l) } }
        load(DateRange.MONTH)
    }

    fun load(range: DateRange) {
        loading?.cancel()
        _state.update { it.copy(range = range, loading = true, sales = emptyList(), returns = emptyList(), cash = emptyList()) }
        loading = launchSafe {
            val sales = c.sales.fetch(range.from, range.to)
            val returns = c.returns.fetch(range.from, range.to)
            val cash = c.money.fetch(range.from, range.to)
            _state.update { it.copy(sales = sales, returns = returns, cash = cash, loading = false) }
        }
    }

    fun setGroup(g: ReportGroup) = _state.update { it.copy(group = g) }

    fun export() = launchSafe {
        val s = state.value
        val bytes = ExcelExports.report(
            Report.of(s.sales, s.returns, s.cash),
            ReportGroup.entries.map { it to Report.breakdown(s.sales, it) },
            Report.salespeople(s.sales, s.returns, s.staff),
            s.sales,
        )
        toast(c.export(ExcelExports.fileName("report_${s.range.name.lowercase()}"), bytes))
    }
}

/** Active products with stock of which nothing sold in the period. */
fun deadStock(products: List<Product>, stock: Map<String, StockItem>, sales: List<Sale>): List<Pair<Product, Long>> {
    val sold = sales.filter { it.status == SaleStatus.COMPLETED }.flatMap { s -> s.items.map { it.productId } }.toSet()
    return products.filter { it.active && it.id !in sold }
        .map { p -> p to p.variants.sumOf { stock[it.sku]?.quantity ?: 0 } }
        .filter { it.second > 0 }
        .sortedByDescending { it.first.costPrice * it.second }
}

@Composable
fun ReportsScreen() {
    val c = LocalAppContainer.current
    val vm = viewModel { ReportsViewModel(c) }
    val s by vm.state.collectAsState()
    CollectMessages(vm.messages)
    val r = Report.of(s.sales, s.returns, s.cash)

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 900.dp
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ScreenHeader("Reports", if (s.loading) "Loading..." else "${r.bills} bills, ${r.pieces} pieces sold, ${r.returnedPieces} returned") {
                OutlinedButton(onClick = { vm.load(s.range) }) { Text("Refresh") }
                ExportButton(vm::export)
            }
            PillGroup(DateRange.entries, s.range, { it.label }, vm::load)

            val stats: @Composable (Modifier) -> Unit = { m ->
                StatCard("Net sales", r.netSales.money(), m, accent = PosColors.Orange, note = "after ${r.returns.money()} returns")
                StatCard("Gross profit", r.grossProfit.money(), m, note = "sales less tax and cost")
                StatCard("Expenses", r.expenses.money(), m)
                StatCard("Net profit", r.netProfit.money(), m, accent = if (r.netProfit < 0) PosColors.Danger else PosColors.Green)
            }
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { stats(Modifier.weight(1f)) }
            else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { stats(Modifier.fillMaxWidth()) }

            val money: @Composable (Modifier) -> Unit = { m ->
                PosCard(m, padding = 16.dp) {
                    SectionTitle("Sales")
                    LabelValue("At ticket price", r.grossSales.money())
                    LabelValue("Discounts", "-" + r.discounts.money())
                    LabelValue("Billed", r.sales.money(), bold = true)
                    LabelValue("Returns", "-" + r.returns.money())
                    LabelValue("Tax in net sales", r.tax.money())
                    LabelValue("Cost of goods sold", r.costOfGoods.money())
                }
                PosCard(m, padding = 16.dp) {
                    SectionTitle("How bills were paid")
                    r.payments.forEach { (method, v) -> LabelValue(method.label, v.money()) }
                }
                PosCard(m, padding = 16.dp) {
                    SectionTitle("Balances today")
                    LabelValue("Customers owe you", s.customers.sumOf { it.balance }.money())
                    LabelValue("You owe suppliers", s.suppliers.sumOf { it.balance }.money())
                    LabelValue("Stock at cost", s.products.sumOf { p -> p.costPrice * p.variants.sumOf { s.stock[it.sku]?.quantity ?: 0 } }.money())
                }
            }
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { money(Modifier.weight(1f)) }
            else Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { money(Modifier.fillMaxWidth()) }

            PosCard(Modifier.fillMaxWidth(), padding = 16.dp) {
                SectionTitle("What is selling")
                PillGroup(ReportGroup.entries, s.group, { it.label }, vm::setGroup)
                TableRow(s.group.label, "Pieces", "Sales", "Profit", header = true)
                Report.breakdown(s.sales, s.group).take(30).forEach { TableRow(it.name, "${it.pieces}", it.sales.money(), it.profit.money()) }
            }
            PosCard(Modifier.fillMaxWidth(), padding = 16.dp) {
                SectionTitle("Salespeople")
                TableRow("Name", "Bills", "Net sales", "Commission", header = true)
                Report.salespeople(s.sales, s.returns, s.staff).forEach {
                    TableRow("${it.name} (${it.commissionPercent}%)", "${it.bills}", it.netSales.money(), it.commission.money())
                }
            }
            PosCard(Modifier.fillMaxWidth(), padding = 16.dp) {
                SectionTitle("Not selling in this period")
                TableRow("Product", "Pieces", "Cost value", "Price", header = true)
                deadStock(s.products, s.stock, s.sales).take(20).forEach { (p, n) ->
                    TableRow("${p.name} ${p.styleCode}", "$n", (p.costPrice * n).money(), p.sellingPrice.money())
                }
            }
        }
    }
}

@Composable
private fun TableRow(a: String, b: String, c: String, d: String, header: Boolean = false) {
    val color = if (header) PosColors.Muted else PosColors.Ink
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(a, Modifier.weight(2f), color = color, maxLines = 1)
        Text(b, Modifier.weight(0.6f), color = color)
        Text(c, Modifier.weight(1f), color = color)
        Text(d, Modifier.weight(1f), color = color)
    }
    HorizontalDivider(color = PosColors.Border)
}
