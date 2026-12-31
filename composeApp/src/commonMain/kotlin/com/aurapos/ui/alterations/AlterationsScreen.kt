package com.aurapos.ui.alterations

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
import com.aurapos.model.*
import com.aurapos.print.ReceiptBuilder
import com.aurapos.ui.components.*
import com.aurapos.ui.theme.PosColors
import com.aurapos.util.formatDate
import com.aurapos.util.money
import com.aurapos.util.parseMoney
import com.aurapos.util.plainMajor
import com.aurapos.util.startOfDay
import kotlinx.coroutines.flow.*

enum class JobFilter(val label: String) { OPEN("Open"), DUE("Due / late"), READY("Ready"), DELIVERED("Delivered"), ALL("All") }

data class JobsState(
    val jobs: List<AlterationJob> = emptyList(),
    val filter: JobFilter = JobFilter.OPEN,
    val search: String = "",
    val settings: StoreSettings = StoreSettings(),
) {
    val visible: List<AlterationJob>
        get() = jobs.filter { j ->
            val inFilter = when (filter) {
                JobFilter.OPEN -> j.isOpen
                JobFilter.DUE -> j.isOpen && j.status != JobStatus.READY && j.dueAt < startOfDay(-1)
                JobFilter.READY -> j.status == JobStatus.READY
                JobFilter.DELIVERED -> j.status == JobStatus.DELIVERED
                JobFilter.ALL -> true
            }
            val q = search.trim()
            inFilter && (q.isEmpty() || j.jobNo.contains(q, true) || j.customerName.contains(q, true) || j.phone.contains(q) || j.invoiceNo.contains(q, true))
        }.sortedBy { if (it.isOpen) it.dueAt else Long.MAX_VALUE }
}

class JobsViewModel(private val c: AppContainer) : BaseViewModel() {
    private val _state = MutableStateFlow(JobsState())
    val state: StateFlow<JobsState> = _state.asStateFlow()

    init {
        c.alterations.jobs().collectInto { l -> _state.update { it.copy(jobs = l) } }
        c.settings.settings().collectInto { s -> _state.update { it.copy(settings = s) } }
    }

    fun setFilter(f: JobFilter) = _state.update { it.copy(filter = f) }
    fun setSearch(t: String) = _state.update { it.copy(search = t) }

    fun save(job: AlterationJob, advance: Long, method: PaymentMethod): AlterationJob? {
        if (job.customerName.isBlank() || job.garment.isBlank() || job.work.isBlank()) { toast("Enter the customer, garment and work."); return null }
        if (advance > job.charge) { toast("The advance is more than the charge."); return null }
        val saved = c.alterations.save(job, advance, method, c.userEmail)
        toast(if (job.id.isBlank()) "Job ${saved.jobNo} booked" else "Job saved")
        return saved
    }

    fun setStatus(job: AlterationJob, status: JobStatus) {
        c.alterations.setStatus(job, status)
        toast("${job.jobNo}: ${status.label}")
    }

    fun pay(job: AlterationJob, amount: Long, method: PaymentMethod) = launchSafe {
        c.alterations.takePayment(job, amount, method, c.userEmail)
        toast("Received ${amount.money()}")
    }

    fun print(job: AlterationJob) = launchSafe {
        val settings = state.value.settings
        c.printer.print(ReceiptBuilder.jobSlip(job, settings), settings)
        toast("Sent to printer")
    }
}

private val moneyMethods = PaymentMethod.entries.filter { it != PaymentMethod.KHATA && it != PaymentMethod.CREDIT_NOTE }

@Composable
private fun StatusLabel(status: JobStatus) = when (status) {
    JobStatus.RECEIVED -> StatusChip(status.label, PosColors.Blue, PosColors.BlueSoft)
    JobStatus.IN_PROGRESS -> StatusChip(status.label, PosColors.Amber, PosColors.AmberSoft)
    JobStatus.READY -> StatusChip(status.label, PosColors.Green, PosColors.GreenSoft)
    JobStatus.DELIVERED -> StatusChip(status.label, PosColors.Muted, PosColors.Canvas)
    JobStatus.CANCELLED -> StatusChip(status.label, PosColors.Danger, PosColors.DangerSoft)
}

@Composable
fun AlterationsScreen() {
    val c = LocalAppContainer.current
    val vm = viewModel { JobsViewModel(c) }
    val s by vm.state.collectAsState()
    CollectMessages(vm.messages)
    var editing by remember { mutableStateOf<AlterationJob?>(null) }
    var openedId by remember { mutableStateOf<String?>(null) }
    var slip by remember { mutableStateOf<AlterationJob?>(null) }

    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ScreenHeader("Alterations", "${s.jobs.count { it.isOpen }} open  |  ${s.jobs.count { it.status == JobStatus.READY }} waiting to be collected") {
            if (c.role.canSell) PrimaryButton("New job", { editing = AlterationJob(dueAt = startOfDay(-2)) }, color = PosColors.Green)
        }
        PosCard(Modifier.fillMaxWidth().weight(1f)) {
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillGroup(JobFilter.entries, s.filter, { it.label }, vm::setFilter, Modifier.weight(1f))
                SearchField(s.search, vm::setSearch, "Job, name, mobile", Modifier.width(220.dp))
            }
            DataTable(
                rows = s.visible, key = { it.id }, modifier = Modifier.fillMaxSize(), minWidth = 800.dp, onRowClick = { openedId = it.id },
                empty = { EmptyState("No jobs here", "Book stitching and alteration work with New job.") },
                columns = listOf(
                    Col("Job", 1.2f) { CellText(it.jobNo, bold = true) },
                    Col("Customer", 1f) { CellText(it.customerName) },
                    Col("Garment", 1f) { CellText(it.garment) },
                    Col("Work", 1.6f) { CellText(it.work, muted = true) },
                    Col("Due", 0.9f) { CellText(it.dueAt.formatDate(), color = if (it.isOpen && it.status != JobStatus.READY && it.dueAt < startOfDay(0)) PosColors.Danger else null) },
                    Col("Balance", 0.8f, Alignment.End) { CellText(it.balance.money()) },
                    Col("Status", 0.9f, Alignment.End) { StatusLabel(it.status) },
                ),
            )
        }
    }

    editing?.let { job ->
        JobForm(job, onSave = { updated, advance, method ->
            val saved = vm.save(updated, advance, method)
            if (saved != null) { editing = null; if (job.id.isBlank()) slip = saved }
        }, onDismiss = { editing = null })
    }

    s.jobs.firstOrNull { it.id == openedId }?.let { job ->
        var amount by remember(job.id, job.paid) { mutableStateOf(job.balance.plainMajor()) }
        var method by remember { mutableStateOf(PaymentMethod.CASH) }
        AlertDialog(
            onDismissRequest = { openedId = null },
            title = { Text("${job.jobNo}  |  ${job.customerName}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusLabel(job.status)
                    Text("${job.garment}: ${job.work}")
                    if (job.measurements.isNotBlank()) Text("Measurements: ${job.measurements}", color = PosColors.Muted)
                    LabelValue("Ready by", job.dueAt.formatDate())
                    if (job.phone.isNotBlank()) LabelValue("Mobile", job.phone)
                    if (job.tailor.isNotBlank()) LabelValue("Tailor", job.tailor)
                    LabelValue("Charge", job.charge.money())
                    LabelValue("Balance", job.balance.money(), bold = true)
                    if (job.isOpen) {
                        val next = buildList {
                            if (job.status == JobStatus.RECEIVED) add(JobStatus.IN_PROGRESS)
                            if (job.status != JobStatus.READY) add(JobStatus.READY)
                            if (job.status == JobStatus.READY && c.role.canSell) add(JobStatus.DELIVERED)
                            if (c.role.canManage && job.paid == 0L) add(JobStatus.CANCELLED)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            next.forEach { st ->
                                val blocked = st == JobStatus.DELIVERED && job.balance > 0
                                OutlinedButton(onClick = { vm.setStatus(job, st) }, enabled = !blocked) { Text(st.label) }
                            }
                        }
                        if (job.status == JobStatus.READY && job.balance > 0) Text("Take the balance before handing it over.", color = PosColors.Amber)
                    }
                    if (job.balance > 0 && job.status != JobStatus.CANCELLED && c.role.canTakePayment) {
                        PosTextField(amount, { amount = it }, "Payment", Modifier.fillMaxWidth(), KeyboardType.Decimal)
                        PillGroup(moneyMethods, method, { it.label }, { method = it })
                        PrimaryButton("Receive payment", { vm.pay(job, parseMoney(amount) ?: 0, method) })
                    }
                }
            },
            confirmButton = { TextButton(onClick = { openedId = null }) { Text("Close") } },
            dismissButton = {
                Row {
                    TextButton(onClick = { openedId = null; slip = job }) { Text("Slip") }
                    if (c.role.canSell && job.isOpen) TextButton(onClick = { openedId = null; editing = job }) { Text("Edit") }
                }
            },
            containerColor = androidx.compose.ui.graphics.Color.White,
        )
    }

    slip?.let { job -> ReceiptPreviewDialog(ReceiptBuilder.jobSlip(job, s.settings), onPrint = { vm.print(job) }, onDismiss = { slip = null }) }
}

@Composable
private fun JobForm(initial: AlterationJob, onSave: (AlterationJob, Long, PaymentMethod) -> Unit, onDismiss: () -> Unit) {
    val c = LocalAppContainer.current
    val isNew = initial.id.isBlank()
    var name by remember { mutableStateOf(initial.customerName) }
    var phone by remember { mutableStateOf(initial.phone) }
    var invoice by remember { mutableStateOf(initial.invoiceNo) }
    var garment by remember { mutableStateOf(initial.garment) }
    var work by remember { mutableStateOf(initial.work) }
    var measurements by remember { mutableStateOf(initial.measurements) }
    var charge by remember { mutableStateOf(if (isNew) "" else initial.charge.plainMajor()) }
    var advance by remember { mutableStateOf("") }
    var method by remember { mutableStateOf(PaymentMethod.CASH) }
    var tailor by remember { mutableStateOf(initial.tailor) }
    var days by remember { mutableStateOf("") }
    val quick = listOf("Shorten length", "Take in waist", "Sleeves", "Fitting", "Stitching", "Hemming")

    FormDialog(
        title = if (isNew) "New alteration job" else "Edit ${initial.jobNo}",
        onDismiss = onDismiss, confirmText = if (isNew) "Book job" else "Save",
        onConfirm = {
            val dueAt = days.toIntOrNull()?.let { startOfDay(-it) } ?: initial.dueAt
            onSave(
                initial.copy(
                    customerName = name.trim(), phone = phone.trim(), invoiceNo = invoice.trim().uppercase(), garment = garment.trim(),
                    work = work.trim(), measurements = measurements.trim(), charge = parseMoney(charge) ?: 0, tailor = tailor.trim(), dueAt = dueAt,
                ),
                if (c.role.canTakePayment) parseMoney(advance) ?: 0 else 0, method,
            )
        },
    ) {
        PosTextField(name, { name = it }, "Customer name", Modifier.fillMaxWidth())
        PosTextField(phone, { phone = it }, "Mobile number", Modifier.fillMaxWidth(), KeyboardType.Phone)
        PosTextField(invoice, { invoice = it }, "Invoice no (if bought here)", Modifier.fillMaxWidth())
        PosTextField(garment, { garment = it }, "Garment", Modifier.fillMaxWidth())
        PosTextField(work, { work = it }, "Work to do", Modifier.fillMaxWidth(), singleLine = false)
        PillGroup(quick, "", { it }, { q -> work = if (work.isBlank()) q else "$work, $q" })
        PosTextField(measurements, { measurements = it }, "Measurements", Modifier.fillMaxWidth(), singleLine = false)
        PosTextField(charge, { charge = it }, "Charge (0 if free)", Modifier.fillMaxWidth(), KeyboardType.Decimal)
        if (isNew && c.role.canTakePayment) {
            PosTextField(advance, { advance = it }, "Advance received", Modifier.fillMaxWidth(), KeyboardType.Decimal)
            PillGroup(moneyMethods, method, { it.label }, { method = it })
        }
        PosTextField(days, { days = it.filter(Char::isDigit) }, "Ready in how many days", Modifier.fillMaxWidth(), KeyboardType.Number,
            supportingText = "Currently ${initial.dueAt.formatDate()}")
        PosTextField(tailor, { tailor = it }, "Tailor", Modifier.fillMaxWidth())
    }
}
