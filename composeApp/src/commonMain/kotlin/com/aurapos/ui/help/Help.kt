package com.aurapos.ui.help

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.aurapos.model.Role
import com.aurapos.ui.components.PosCard
import com.aurapos.ui.components.ScreenHeader
import com.aurapos.ui.theme.PosColors

private data class Topic(val title: String, val who: Set<Role>, val steps: List<String>)

private val managers = setOf(Role.ADMIN, Role.MANAGER)
private val cashiers = managers + Role.CASHIER
private val sellers = cashiers + Role.SALESMAN

private val topics = listOf(
    Topic("Make a sale", sellers, listOf(
        "Scan the price tag with the barcode scanner (no need to tap anything first), or tap a product and pick size and colour.",
        "Choose the customer (needed for credit and points) and the salesperson.",
        "Line discount: Discount on the item. Bill discount: type 500 or 10%.",
        "Press Pay, tap Cash, Card or Online, then Complete sale and print the receipt. Use Split to pay more than one way.",
    )),
    Topic("Hold a bill", sellers, listOf("Press Hold while the customer keeps shopping.", "Press Held to open it again. Held bills don't reserve stock.")),
    Topic("Return or exchange", cashiers, listOf(
        "Open Returns and scan the barcode on the customer's receipt.",
        "Pick the pieces, tick Damaged if they can't be resold.",
        "For an exchange choose Credit note, then press Exchange now and bill the new item.",
    )),
    Topic("Sell on credit (khata)", cashiers, listOf("Choose the customer, then tap Khata at payment (or Split for part payment).", "Receive money later from Customers.")),
    Topic("Gift vouchers", cashiers, listOf("Register > Sell gift voucher, then print it.", "At payment, scan the voucher in Credit note or gift voucher no.")),
    Topic("Alterations", sellers + Role.TAILOR, listOf(
        "New job: customer, garment, work, charge, advance and ready date. Print the slip.",
        "The tailor marks it In progress, then Ready. Take the balance before Delivered.",
    )),
    Topic("Cash register", cashiers, listOf("Open the register with the cash in the drawer.", "Record expenses and cash taken out as they happen.", "Count and close at the end of your shift.")),
    Topic("Add products", managers, listOf(
        "Products > Add product. Type sizes and colours, then Add combinations.",
        "Keep the generated barcodes, or scan the manufacturer's barcode into the box.",
        "Press Labels to print price tags: receipt roll, or a sticker size on the web.",
    )),
    Topic("Import and bulk sale", managers, listOf(
        "Products > Import > Download template. One row for each size and colour, then choose the file.",
        "Products > Bulk sale takes a percent off a category or everything. Remove sale undoes it.",
    )),
    Topic("Receive stock", managers, listOf("Purchases > Receive goods.", "Choose the supplier, scan items or add all sizes of a style, enter costs and what you paid.", "Return goods sends damaged stock back and lowers what you owe.")),
    Topic("Count stock", managers, listOf("Stock > Update on a size. Enter what is on the shelf, or the damaged pieces.")),
    Topic("Staff and settings", setOf(Role.ADMIN), listOf("Staff > Add staff creates a login and role.", "Settings holds tax, discount limit, return window, loyalty, printer and backups.")),
)

@Composable
fun HelpScreen(role: Role) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ScreenHeader("Help", "How to do your job as ${role.label}.")
        topics.filter { role in it.who }.forEach { t ->
            PosCard(Modifier.fillMaxWidth(), padding = 16.dp) {
                Text(t.title, style = MaterialTheme.typography.titleMedium)
                t.steps.forEachIndexed { i, step -> Text("${i + 1}. $step", color = PosColors.Ink, modifier = Modifier.padding(top = 4.dp)) }
            }
        }
    }
}
