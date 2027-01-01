package com.aurapos.ui.pos

import com.aurapos.platform.rememberCameraScanner
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aurapos.LocalAppContainer
import com.aurapos.model.*
import com.aurapos.print.ReceiptBuilder
import com.aurapos.ui.components.ScannerArea
import com.aurapos.ui.components.typingField
import com.aurapos.ui.components.*
import com.aurapos.ui.theme.PosColors
import com.aurapos.util.plainMajor
import com.aurapos.util.money
import com.aurapos.util.parseMoney

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PosScreen() {
    val c = LocalAppContainer.current
    val vm = viewModel { PosViewModel(c) }
    val s by vm.state.collectAsState()
    CollectMessages(vm.messages)

    val creditRequest by c.creditRequest.collectAsState()
    LaunchedEffect(creditRequest) {
        if (creditRequest.isNotBlank()) { vm.applyCreditNote(creditRequest); c.creditRequest.value = "" }
    }

    var picking by remember { mutableStateOf<Product?>(null) }
    var paying by remember { mutableStateOf(false) }
    var showCart by remember { mutableStateOf(false) }
    var showHeld by remember { mutableStateOf(false) }

    val dialogOpen = picking != null || paying || showCart || showHeld || s.completed != null
    ScannerArea(
        onScan = { code -> vm.scan(code)?.let { picking = it } },
        refocus = s.cart,
        enabled = !dialogOpen,
        modifier = Modifier.fillMaxSize(),
    ) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 900.dp
        val panel: @Composable (Modifier) -> Unit = { m ->
            CartPanel(s, vm, m, onPay = { showCart = false; paying = true }, onHeld = { showHeld = true })
        }
        if (wide) {
            Row(Modifier.fillMaxSize().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Catalogue(s, vm, { picking = it }, Modifier.weight(1f).fillMaxHeight())
                panel(Modifier.width(390.dp).fillMaxHeight())
            }
        } else {
            Column(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 8.dp)) {
                Catalogue(s, vm, { picking = it }, Modifier.weight(1f))
                PrimaryButton(
                    "View bill (${s.cart.sumOf { it.quantity }})   ${s.totals.total.money()}",
                    onClick = { showCart = true }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp), color = PosColors.Green,
                )
            }
        }
        if (showCart && !wide) {
            ModalBottomSheet(
                onDismissRequest = { showCart = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = PosColors.Canvas,
            ) { panel(Modifier.fillMaxWidth().fillMaxHeight(0.92f).padding(horizontal = 10.dp)) }
        }
    }
    }

    picking?.let { p -> VariantDialog(p, s, onPick = { vm.add(it) }, onDismiss = { picking = null }) }
    if (paying) PaymentDialog(s, vm, onDismiss = { paying = false })
    if (showHeld) HeldDialog(s.held, onRecall = { vm.recall(it); showHeld = false }, onDiscard = vm::discardHeld, onDismiss = { showHeld = false })
    s.completed?.let { sale ->
        ReceiptPreviewDialog(ReceiptBuilder.sale(sale, s.settings), onPrint = { vm.print(sale) }, onDismiss = vm::dismissReceipt)
    }
}

@Composable
private fun Catalogue(s: PosState, vm: PosViewModel, onPick: (Product) -> Unit, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val camera = rememberCameraScanner { code -> vm.scan(code)?.let(onPick) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ScanField(s.search, vm::setSearch, "Scan barcode, or type name / style code", { vm.submitSearch()?.let(onPick) }, Modifier.weight(1f))
            if (camera != null) OutlinedButton(onClick = camera) { Text("Camera") }
        }
        PillGroup(listOf<Department?>(null) + Department.entries, s.department, { it?.label ?: "Everyone" }, vm::setDepartment)
        PillGroup(listOf<String?>(null) + s.categories.map { it.id }, s.categoryId, { id -> s.categories.firstOrNull { it.id == id }?.name ?: "All items" }, vm::setCategory)
        when {
            s.loaded && s.products.isEmpty() -> EmptyState("No products yet", "A manager adds them on the Products screen, or loads the sample shop there.", Modifier.fillMaxWidth())
            s.visibleProducts.isEmpty() -> EmptyState("No matching items", "Try another category or search.", Modifier.fillMaxWidth())
            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(160.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(s.visibleProducts, key = { it.id }) { p ->
                    val pieces = p.variants.sumOf { s.onHand(it.sku) }
                    PosCard(Modifier.fillMaxWidth().alpha(if (pieces > 0) 1f else 0.55f)) {
                        Column(Modifier.clickable { onPick(p) }.padding(10.dp)) {
                            Box {
                                ProductImage(p.imageUrl, p.name, Modifier.fillMaxWidth().aspectRatio(1.3f))
                                if (p.onSale) Box(Modifier.padding(6.dp)) { StatusChip("Sale", Color.White, PosColors.Danger) }
                            }
                            Text(p.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
                            Text(
                                listOf(p.brand, p.styleCode).filter { it.isNotBlank() }.joinToString(" | ").ifBlank { p.department.label },
                                style = MaterialTheme.typography.labelSmall, color = PosColors.Muted, maxLines = 1,
                            )
                            Text(p.sellingPrice.money(), color = PosColors.Orange, style = MaterialTheme.typography.titleSmall)
                            Text(
                                if (pieces > 0) "$pieces in stock" else "Out of stock",
                                style = MaterialTheme.typography.labelSmall, color = if (pieces > 0) PosColors.Muted else PosColors.Danger,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Size by colour grid with the pieces on hand for each. */
@Composable
private fun VariantDialog(p: Product, s: PosState, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${p.name}  ${p.sellingPrice.money()}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                p.variants.groupBy { it.color }.forEach { (color, variants) ->
                    if (color.isNotBlank()) Text(color, style = MaterialTheme.typography.titleSmall)
                    variants.chunked(3).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { v ->
                                val left = s.onHand(v.sku) - s.inCart(v.sku)
                                OutlinedButton(onClick = { onPick(v.sku) }, enabled = left > 0, shape = RoundedCornerShape(10.dp), modifier = Modifier.weight(1f)) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text(v.size.ifBlank { "One size" }, style = MaterialTheme.typography.titleSmall)
                                        Text("$left left", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
                val added = p.variants.sumOf { s.inCart(it.sku) }
                if (added > 0) Text("$added added to the bill", color = PosColors.Green)
            }
        },
        confirmButton = { PrimaryButton("Done", onDismiss) },
        containerColor = Color.White,
    )
}

@Composable
private fun CartPanel(s: PosState, vm: PosViewModel, modifier: Modifier, onPay: () -> Unit, onHeld: () -> Unit) {
    val c = LocalAppContainer.current
    var pickCustomer by remember { mutableStateOf(false) }
    var discountFor by remember { mutableStateOf<SaleItem?>(null) }
    val totals = s.totals
    PosCard(modifier) {
        Column(Modifier.fillMaxSize().padding(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { pickCustomer = true }, shape = RoundedCornerShape(10.dp), modifier = Modifier.weight(1f)) {
                    Text(s.customer?.name ?: "Walk-in customer", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                SelectButton(
                    s.salesperson?.displayName ?: "Salesperson",
                    listOf<StaffMember?>(null) + s.salespeople, { it?.displayName ?: "None" },
                    { vm.setSalesperson(it?.uid.orEmpty()) }, Modifier.weight(1f),
                )
            }
            s.customer?.let { cu ->
                if (cu.balance > 0 || cu.points > 0) Text(
                    listOfNotNull(
                        "Owes ${cu.balance.money()}".takeIf { cu.balance > 0 },
                        "${cu.points} points".takeIf { cu.points > 0 },
                    ).joinToString("  |  "),
                    style = MaterialTheme.typography.bodySmall, color = PosColors.Amber,
                )
            }
            HorizontalDivider(Modifier.padding(top = 8.dp), color = PosColors.Border)

            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                if (s.cart.isEmpty()) item { Text("Scan or tap an item to start a bill.", color = PosColors.Muted, modifier = Modifier.padding(vertical = 24.dp)) }
                items(s.items, key = { it.sku }) { line ->
                    Column(Modifier.padding(vertical = 8.dp)) {
                        Row {
                            Column(Modifier.weight(1f)) {
                                Text(line.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${line.variantLabel}  |  ${line.unitPrice.money()}", style = MaterialTheme.typography.bodySmall, color = PosColors.Muted)
                                if (line.discount > 0) Text("Discount -${line.discount.money()}", style = MaterialTheme.typography.bodySmall, color = PosColors.Green)
                            }
                            Text(line.net.money(), style = MaterialTheme.typography.titleSmall, color = PosColors.Orange)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            QtyStepper(line.quantity, { vm.decrement(line.sku) }, { vm.add(line.sku) })
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { discountFor = line }) { Text("Discount") }
                            IconButton(onClick = { vm.remove(line.sku) }) { Icon(Icons.Rounded.Close, "Remove ${line.name}", tint = PosColors.Muted) }
                        }
                    }
                    HorizontalDivider(color = PosColors.Border)
                }
            }

            HorizontalDivider(color = PosColors.Border)
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Bill discount", Modifier.weight(1f), color = PosColors.Muted)
                OutlinedTextField(
                    s.billDiscountText, vm::setBillDiscount, singleLine = true, placeholder = { Text("500 or 10%") },
                    modifier = Modifier.width(140.dp).typingField(), shape = RoundedCornerShape(10.dp),
                )
            }
            val cu = s.customer
            if (cu != null && cu.points > 0 && s.settings.spendPerPoint > 0) Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Redeem points (${cu.points})", Modifier.weight(1f), color = PosColors.Muted)
                Switch(checked = s.redeemPoints, onCheckedChange = vm::setRedeem)
            }
            LabelValue("Subtotal", totals.subtotal.money())
            val off = totals.itemDiscount + totals.billDiscount + totals.pointsDiscount
            if (off > 0) LabelValue("Discounts", "-" + off.money(), color = PosColors.Green)
            if (totals.tax > 0) LabelValue(if (s.settings.taxInclusive) "Tax included" else "Tax", totals.tax.money())
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.Bottom) {
                Text("Total  (${s.cart.sumOf { it.quantity }} pcs)", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Text(totals.total.money(), style = MaterialTheme.typography.titleLarge, color = PosColors.Orange)
            }
            val problem = vm.validate()
            if (problem != null && s.cart.isNotEmpty()) Text(problem, style = MaterialTheme.typography.bodySmall, color = PosColors.Danger)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = vm::hold, enabled = s.cart.isNotEmpty(), modifier = Modifier.weight(1f), shape = RoundedCornerShape(10.dp)) { Text("Hold") }
                OutlinedButton(onClick = onHeld, modifier = Modifier.weight(1f), shape = RoundedCornerShape(10.dp)) { Text("Held (${s.held.size})") }
                OutlinedButton(onClick = vm::clear, modifier = Modifier.weight(1f), shape = RoundedCornerShape(10.dp)) { Text("Clear") }
            }
            if (c.role.canTakePayment) {
                PrimaryButton("Pay ${totals.total.money()}", onPay, Modifier.fillMaxWidth().padding(top = 6.dp), enabled = problem == null, color = PosColors.Green)
            } else {
                Text("Hold the bill and send the customer to the cashier.", style = MaterialTheme.typography.bodySmall, color = PosColors.Muted)
            }
        }
    }

    if (pickCustomer) {
        CustomerPicker(s.customers, onPick = { vm.setCustomer(it); pickCustomer = false }, onAdd = { name, phone ->
            vm.setCustomer(c.customers.save(Customer(name = name, phone = phone)).id); pickCustomer = false
        }, onDismiss = { pickCustomer = false }, canAdd = c.role.canSell)
    }
    discountFor?.let { line ->
        var text by remember(line.sku) { mutableStateOf("") }
        FormDialog("Discount on ${line.displayName}", { discountFor = null }, "Apply", { vm.setLineDiscount(line.sku, text); discountFor = null }) {
            PosTextField(text, { text = it }, "Amount or percent, e.g. 200 or 15%", Modifier.fillMaxWidth())
            Text("Line value ${line.gross.money()}. Leave empty to remove the discount.", color = PosColors.Muted)
        }
    }
}

@Composable
private fun CustomerPicker(
    customers: List<Customer>,
    onPick: (String?) -> Unit,
    onAdd: (String, String) -> Unit,
    onDismiss: () -> Unit,
    canAdd: Boolean,
) {
    var query by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    val q = query.trim()
    val filtered = customers.filter { q.isEmpty() || it.name.contains(q, true) || it.phone.contains(q) }.take(30)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Customer") },
        text = {
            Column(Modifier.widthIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SearchField(query, { query = it }, "Name or mobile number", Modifier.fillMaxWidth())
                Text("Walk-in customer", style = MaterialTheme.typography.titleSmall, modifier = Modifier.fillMaxWidth().clickable { onPick(null) }.padding(vertical = 8.dp))
                filtered.forEach { cu ->
                    Column(Modifier.fillMaxWidth().clickable { onPick(cu.id) }.padding(vertical = 6.dp)) {
                        Text(cu.name, style = MaterialTheme.typography.titleSmall)
                        Text(cu.phone, style = MaterialTheme.typography.bodySmall, color = PosColors.Muted)
                    }
                    HorizontalDivider(color = PosColors.Border)
                }
                if (canAdd && q.isNotEmpty() && customers.none { it.phone == q }) {
                    val isPhone = q.all { it.isDigit() || it == '+' }
                    Text("New customer", style = MaterialTheme.typography.titleSmall)
                    if (isPhone) PosTextField(name, { name = it }, "Name", Modifier.fillMaxWidth())
                    PrimaryButton(
                        "Add and select",
                        { if (isPhone) onAdd(name.trim(), q) else onAdd(q, "") },
                        enabled = !isPhone || name.isNotBlank(),
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        containerColor = Color.White,
    )
}

/** What the cashier taps at payment. SPLIT is for a bill paid more than one way. */
private enum class PayType(val label: String) { CASH("Cash"), CARD("Card"), ONLINE("Online"), KHATA("Khata"), SPLIT("Split") }

@Composable
private fun PaymentDialog(s: PosState, vm: PosViewModel, onDismiss: () -> Unit) {
    var type by remember { mutableStateOf(PayType.CASH) }
    var received by remember { mutableStateOf("") }
    var cash by remember { mutableStateOf("") }
    var card by remember { mutableStateOf("") }
    var online by remember { mutableStateOf("") }
    var bank by remember { mutableStateOf("") }
    var splitKhata by remember { mutableStateOf(false) }
    var noteNo by remember { mutableStateOf("") }
    val total = s.totals.total
    fun amount(t: String) = (parseMoney(t) ?: 0L).coerceAtLeast(0)
    val gift = s.voucher?.balance ?: 0
    val due = (total - s.creditAvailable - gift).coerceAtLeast(0)
    // The amount received is for the chosen type; left empty it means the whole amount (nothing for khata).
    val got = if (received.isBlank()) (if (type == PayType.KHATA) 0L else due) else amount(received)
    val result = when (type) {
        PayType.CASH -> Tender.settle(total, s.creditAvailable, 0, 0, 0, got, false, gift)
        PayType.CARD -> Tender.settle(total, s.creditAvailable, got, 0, 0, 0, false, gift)
        PayType.ONLINE -> Tender.settle(total, s.creditAvailable, 0, got, 0, 0, false, gift)
        // Anything received on a credit sale is a cash down payment.
        PayType.KHATA -> Tender.settle(total, s.creditAvailable, 0, 0, 0, got, true, gift)
        PayType.SPLIT -> Tender.settle(total, s.creditAvailable, amount(card), amount(online), amount(bank), amount(cash), splitKhata, gift)
    }
    val onKhata = type == PayType.KHATA || (type == PayType.SPLIT && splitKhata)
    val needsCustomer = onKhata && due > 0 && s.customer == null

    FormDialog(
        title = "Take payment",
        onDismiss = onDismiss,
        confirmText = "Complete sale",
        onConfirm = { vm.complete(result); onDismiss() },
        confirmEnabled = result.isComplete && !needsCustomer,
    ) {
        LabelValue("Bill total", total.money(), bold = true)
        val note = s.creditNote
        if (note == null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ScanField(noteNo, { noteNo = it }, "Credit note or gift voucher no", { vm.applyCreditNote(noteNo) }, Modifier.weight(1f))
                OutlinedButton(onClick = { vm.applyCreditNote(noteNo) }) { Text("Apply") }
            }
        } else {
            LabelValue("Credit note ${note.returnNo}", "-" + minOf(note.creditRemaining, total).money(), color = PosColors.Green)
            if (note.creditRemaining > total) Text("${(note.creditRemaining - total).money()} stays on the credit note.", color = PosColors.Muted)
            TextButton(onClick = vm::removeCreditNote) { Text("Remove credit note") }
        }
        s.voucher?.let { v ->
            LabelValue("Voucher ${v.code}", "-" + minOf(v.balance, total - s.creditAvailable).coerceAtLeast(0).money(), color = PosColors.Green)
            TextButton(onClick = vm::removeVoucher) { Text("Remove voucher") }
        }
        if (note != null && s.voucher == null && due > 0) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ScanField(noteNo, { noteNo = it }, "Gift voucher no", { vm.applyCreditNote(noteNo) }, Modifier.weight(1f))
                OutlinedButton(onClick = { vm.applyCreditNote(noteNo) }) { Text("Apply") }
            }
        }
        LabelValue("To collect", due.money(), bold = true)
        if (due > 0) {
            Text("Payment type", style = MaterialTheme.typography.labelMedium, color = PosColors.Muted)
            PillGroup(PayType.entries, type, { it.label }, { type = it; received = "" })
            if (type != PayType.SPLIT) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    PosTextField(received, { received = it }, "Amount received", Modifier.weight(1f), KeyboardType.Decimal)
                    OutlinedButton(onClick = { received = due.plainMajor() }) { Text("Exact") }
                }
            }
            when (type) {
                PayType.CASH -> Unit
                PayType.CARD -> Text("Take ${due.money()} on the card machine.", color = PosColors.Muted)
                PayType.ONLINE -> Text("Check that ${due.money()} has arrived (JazzCash, Easypaisa or bank).", color = PosColors.Muted)
                PayType.KHATA -> s.customer?.let { Text("${(due - got).coerceAtLeast(0).money()} goes on ${it.name}'s account.", color = PosColors.Muted) }
                PayType.SPLIT -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PosTextField(cash, { cash = it }, "Cash", Modifier.weight(1f), KeyboardType.Decimal)
                        PosTextField(card, { card = it }, "Card", Modifier.weight(1f), KeyboardType.Decimal)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PosTextField(online, { online = it }, "Online", Modifier.weight(1f), KeyboardType.Decimal)
                        PosTextField(bank, { bank = it }, "Bank transfer", Modifier.weight(1f), KeyboardType.Decimal)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Put the remainder on credit (khata)", Modifier.weight(1f))
                        Switch(checked = splitKhata, onCheckedChange = { splitKhata = it })
                    }
                }
            }
        }
        if (type == PayType.CASH && due > 0 && got >= due) {
            LabelValue("Customer pays", got.money())
            LabelValue("Return to customer", result.change.money(), bold = true, color = PosColors.Green)
            changeNotes(result.change).forEach { (unit, count) ->
                Text("$count x ${s.settings.currencySymbol} $unit", color = PosColors.Green, style = MaterialTheme.typography.titleMedium)
            }
        }
        when {
            result.error != null -> Text(result.error, color = PosColors.Danger)
            needsCustomer -> Text("Choose a customer on the bill before selling on credit.", color = PosColors.Danger)
            result.shortfall > 0 -> Text("Still due: ${result.shortfall.money()}", color = PosColors.Danger)
            type == PayType.SPLIT && result.change > 0 -> Text("Change to return: ${result.change.money()}", color = PosColors.Green, style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun HeldDialog(held: List<HeldSale>, onRecall: (HeldSale) -> Unit, onDiscard: (HeldSale) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Held bills") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (held.isEmpty()) Text("No bills on hold.", color = PosColors.Muted)
                held.forEach { h ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(h.label, style = MaterialTheme.typography.titleSmall)
                            Text("${h.lines.sumOf { it.quantity }} pcs | ${h.createdBy.substringBefore('@')}", style = MaterialTheme.typography.bodySmall, color = PosColors.Muted)
                        }
                        TextButton(onClick = { onRecall(h) }) { Text("Open") }
                        TextButton(onClick = { onDiscard(h) }) { Text("Discard", color = PosColors.Danger) }
                    }
                    HorizontalDivider(color = PosColors.Border)
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        containerColor = Color.White,
    )
}
