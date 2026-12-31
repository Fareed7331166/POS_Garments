package com.aurapos.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aurapos.AppContainer
import com.aurapos.LocalAppContainer
import com.aurapos.model.*
import com.aurapos.ui.components.*
import com.aurapos.ui.theme.PosColors
import com.aurapos.util.formatDate
import com.aurapos.util.money
import com.aurapos.util.startOfDay
import kotlinx.coroutines.flow.*

data class DashboardState(
    val week: List<Sale> = emptyList(),
    val products: List<Product> = emptyList(),
    val stock: Map<String, StockItem> = emptyMap(),
    val jobs: List<AlterationJob> = emptyList(),
    val customers: List<Customer> = emptyList(),
)

class DashboardViewModel(c: AppContainer) : BaseViewModel() {
    private val _state = MutableStateFlow(DashboardState())
    val state: StateFlow<DashboardState> = _state.asStateFlow()

    init {
        c.sales.observe(startOfDay(6)).collectInto { l -> _state.update { it.copy(week = l) } }
        c.catalog.products().collectInto { l -> _state.update { it.copy(products = l) } }
        c.catalog.stock().collectInto { m -> _state.update { it.copy(stock = m) } }
        c.alterations.jobs().collectInto { l -> _state.update { it.copy(jobs = l) } }
        c.customers.customers().collectInto { l -> _state.update { it.copy(customers = l) } }
    }
}

@Composable
fun DashboardScreen() {
    val c = LocalAppContainer.current
    val vm = viewModel { DashboardViewModel(c) }
    val s by vm.state.collectAsState()
    CollectMessages(vm.messages)

    val completed = s.week.filter { it.status == SaleStatus.COMPLETED }
    val today = completed.filter { it.createdAt >= startOfDay(0) }
    val sales = today.sumOf { it.total }
    val low = s.products.filter { it.active }
        .flatMap { p -> p.variants.map { v -> Triple(p, v, s.stock[v.sku]?.quantity ?: 0) } }
        .filter { it.third <= it.first.reorderLevel }.sortedBy { it.third }
    val dueJobs = s.jobs.filter { it.isOpen && it.status != JobStatus.READY && it.dueAt < startOfDay(-2) }.sortedBy { it.dueAt }
    val days = (6 downTo 0).map { d ->
        startOfDay(d).formatDate().takeLast(5) to completed.filter { it.createdAt >= startOfDay(d) && it.createdAt < startOfDay(d - 1) }.sumOf { it.total }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 900.dp
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ScreenHeader("Today", startOfDay(0).formatDate())
            val stats: @Composable (Modifier) -> Unit = { m ->
                StatCard("Sales", sales.money(), m, accent = PosColors.Orange)
                StatCard("Bills", "${today.size}", m)
                StatCard("Pieces sold", "${today.sumOf { it.itemCount }}", m)
                StatCard("Average bill", (if (today.isEmpty()) 0L else sales / today.size).money(), m)
                StatCard("Customers owe", s.customers.sumOf { it.balance }.money(), m)
            }
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { stats(Modifier.weight(1f)) }
            else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { stats(Modifier.fillMaxWidth()) }

            val panels: @Composable (Modifier) -> Unit = { m ->
                PosCard(m, padding = 16.dp) {
                    SectionTitle("Last 7 days")
                    val max = days.maxOf { it.second }.coerceAtLeast(1)
                    Row(Modifier.fillMaxWidth().height(160.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                        days.forEachIndexed { i, (label, value) ->
                            Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                                Box(
                                    Modifier.fillMaxWidth().fillMaxHeight((value.toFloat() / max * 0.8f).coerceAtLeast(0.02f))
                                        .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                                        .background(if (i == days.lastIndex) PosColors.Orange else PosColors.OrangeSoft),
                                )
                                Text(label, style = MaterialTheme.typography.labelSmall, color = PosColors.Muted)
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    SectionTitle("Top sellers this week")
                    val top = Report.breakdown(completed, ReportGroup.PRODUCT).sortedByDescending { it.pieces }.take(5)
                    if (top.isEmpty()) Text("No sales yet.", color = PosColors.Muted)
                    top.forEach { LabelValue(it.name, "${it.pieces} pcs") }
                }
                PosCard(m, padding = 16.dp) {
                    SectionTitle("Low stock (${low.size})")
                    if (low.isEmpty()) Text("Every size is above its alert level.", color = PosColors.Muted)
                    low.take(12).forEach { (p, v, q) -> LabelValue("${p.name} ${v.label}", if (q <= 0) "Out" else "$q left", color = if (q <= 0) PosColors.Danger else PosColors.Amber) }
                }
                PosCard(m, padding = 16.dp) {
                    SectionTitle("Alterations due")
                    if (dueJobs.isEmpty()) Text("Nothing due in the next two days.", color = PosColors.Muted)
                    dueJobs.take(10).forEach { LabelValue("${it.customerName}: ${it.garment}", it.dueAt.formatDate()) }
                    LabelValue("Ready for collection", "${s.jobs.count { it.status == JobStatus.READY }}", bold = true)
                }
            }
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { panels(Modifier.weight(1f)) }
            else Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { panels(Modifier.fillMaxWidth()) }
        }
    }
}
