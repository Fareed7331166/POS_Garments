package com.aurapos.ui.products

import androidx.compose.runtime.setValue
import com.aurapos.print.Stickers
import com.aurapos.print.StickerSize
import com.aurapos.platform.rememberFilePicker
import com.aurapos.importer.SheetReader
import com.aurapos.importer.ProductImport
import com.aurapos.importer.ImportPlan
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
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
import com.aurapos.data.SampleData
import com.aurapos.export.ExcelExports
import com.aurapos.model.*
import com.aurapos.platform.rememberImagePicker
import com.aurapos.print.ReceiptBuilder
import com.aurapos.ui.components.*
import com.aurapos.ui.theme.PosColors
import com.aurapos.util.money
import com.aurapos.util.newId
import com.aurapos.util.photoDataUrl
import com.aurapos.util.parseMoney
import com.aurapos.util.plainMajor
import kotlinx.coroutines.flow.*

data class ProductsState(
    val categories: List<Category> = emptyList(),
    val products: List<Product> = emptyList(),
    val stock: Map<String, StockItem> = emptyMap(),
    val settings: StoreSettings = StoreSettings(),
    val search: String = "",
    val categoryId: String? = null,
    val loaded: Boolean = false,
) {
    val visible: List<Product>
        get() = search.trim().let { q ->
            products.filter { p ->
                (categoryId == null || p.categoryId == categoryId) &&
                    (q.isEmpty() || p.name.contains(q, true) || p.styleCode.contains(q, true) || p.brand.contains(q, true) || p.variants.any { it.sku.equals(q, true) })
            }
        }

    fun pieces(p: Product): Long = p.variants.sumOf { stock[it.sku]?.quantity ?: 0 }
}

class ProductsViewModel(private val c: AppContainer) : BaseViewModel() {
    private val _state = MutableStateFlow(ProductsState())
    val state: StateFlow<ProductsState> = _state.asStateFlow()

    init {
        c.catalog.categories().collectInto { l -> _state.update { it.copy(categories = l) } }
        c.catalog.products().collectInto { l -> _state.update { it.copy(products = l, loaded = true) } }
        c.catalog.stock().collectInto { m -> _state.update { it.copy(stock = m) } }
        c.settings.settings().collectInto { s -> _state.update { it.copy(settings = s) } }
    }

    fun setSearch(t: String) = _state.update { it.copy(search = t) }
    fun filter(id: String?) = _state.update { it.copy(categoryId = id) }

    fun saveCategory(cat: Category) {
        if (cat.name.isBlank()) return
        c.catalog.saveCategory(cat.copy(name = cat.name.trim(), sortOrder = if (cat.id.isBlank()) state.value.categories.size + 1 else cat.sortOrder))
    }

    fun deleteCategory(cat: Category) {
        if (state.value.products.any { it.categoryId == cat.id }) { toast("Move or delete this category's products first."); return }
        c.catalog.deleteCategory(cat.id)
    }

    /** Returns true when saved. */
    fun save(p: Product, opening: Map<String, Int>): Boolean {
        val s = state.value
        val original = s.products.firstOrNull { it.id == p.id }
        val skus = p.variants.map { it.sku }
        val others = s.products.filter { it.id != p.id }.flatMap { pr -> pr.variants.map { it.sku } }.toSet()
        val problem = when {
            p.name.isBlank() -> "Enter a product name."
            p.categoryId.isBlank() -> "Choose a category."
            p.price <= 0 -> "Enter a price above zero."
            p.salePrice >= p.price && p.salePrice > 0 -> "The sale price must be lower than the price."
            p.variants.isEmpty() -> "Add at least one size or colour."
            p.variants.size > MAX_VARIANTS -> "At most $MAX_VARIANTS size and colour combinations per product."
            skus.any { it.isBlank() } -> "Every variant needs a barcode."
            skus.distinct().size != skus.size -> "Two variants have the same barcode."
            skus.any { it in others } -> "Barcode ${skus.first { it in others }} is used by another product."
            original != null && original.variants.any { v -> v.sku !in skus && (s.stock[v.sku]?.quantity ?: 0) != 0L } ->
                "A removed variant still has stock. Set its count to zero on the Stock screen first."
            else -> null
        }
        if (problem != null) { toast(problem); return false }
        val existing = original?.variants?.map { it.sku }?.toSet().orEmpty()
        c.catalog.saveProduct(p.copy(name = p.name.trim()), opening, existing intersect s.stock.keys, c.userEmail)
        toast("${p.name} saved")
        return true
    }

    fun delete(p: Product) {
        if (state.value.pieces(p) != 0L) {
            c.catalog.setActive(p, false)
            toast("${p.name} still has stock, so it was taken off sale instead of deleted.")
            return
        }
        c.catalog.deleteProduct(p)
        toast("${p.name} deleted")
    }

    fun photoUrl(jpeg: ByteArray): String? {
        // Firestore limits a record to 1 MB; the picker's thumbnails are far below this.
        if (jpeg.size > 200 * 1024) { toast("That photo is too large. Try another one."); return null }
        return photoDataUrl(jpeg)
    }

    var plan by mutableStateOf<ImportPlan?>(null)
        private set

    fun template() = launchSafe {
        toast(c.export("product-import-template.xlsx", ExcelExports.importTemplate()))
    }

    fun readImport(bytes: ByteArray) = launchSafe {
        if (!state.value.loaded) { toast("Products are still loading. Try again in a moment."); return@launchSafe }
        plan = ProductImport.plan(SheetReader.read(bytes), state.value.products, state.value.categories)
    }

    fun closeImport() { plan = null }

    fun runImport() {
        val p = plan ?: return
        plan = null
        p.newCategories.forEach { c.catalog.saveCategory(it) }
        p.products.forEach { (product, opening) -> c.catalog.saveProduct(product, opening, emptySet(), c.userEmail) }
        toast("${p.products.size} products imported")
    }

    val printsStickers: Boolean get() = c.printer.printsStickers

    fun bulkSale(categoryId: String?, percent: Int) {
        if (percent !in 0..90) { toast("Enter a discount from 1 to 90 percent."); return }
        val chosen = state.value.products.filter { categoryId == null || it.categoryId == categoryId }
        val prices = chosen.associate { it.id to if (percent == 0) 0L else discountedPrice(it.price, percent) }
            .filter { (id, price) -> price >= 0 && chosen.first { it.id == id }.salePrice != price }
        c.catalog.setSalePrices(prices)
        toast(if (percent == 0) "Sale removed from ${prices.size} products" else "$percent% off ${prices.size} products")
    }

    fun printLabels(p: Product, counts: List<Pair<Variant, Int>>, size: StickerSize?) = launchSafe {
        if (counts.sumOf { it.second } !in 1..300) { toast("Choose between 1 and 300 labels."); return@launchSafe }
        val settings = state.value.settings
        if (size == null) c.printer.print(ReceiptBuilder.labels(p, counts, settings), settings)
        else c.printer.printStickers(Stickers.of(p, counts, settings.storeName), size)
        toast("Labels sent to printer")
    }

    fun loadSample() = launchSafe {
        if (!c.catalog.isEmpty()) { toast("You already have products, so the sample wasn't loaded."); return@launchSafe }
        SampleData.categories.forEach { c.catalog.saveCategory(it) }
        SampleData.products().forEach { (p, opening) -> c.catalog.saveProduct(p, opening, emptySet(), c.userEmail) }
        c.purchases.saveSupplier(SampleData.supplier)
        toast("Sample shop loaded")
    }

    fun export() = launchSafe {
        val s = state.value
        if (s.products.isEmpty()) { toast("No products to export."); return@launchSafe }
        toast(c.export(ExcelExports.fileName("products"), ExcelExports.stock(s.products, s.categories, s.stock)))
    }

    companion object { const val MAX_VARIANTS = 100 }
}

@Composable
fun ProductsScreen() {
    val c = LocalAppContainer.current
    val vm = viewModel { ProductsViewModel(c) }
    val s by vm.state.collectAsState()
    CollectMessages(vm.messages)
    var editing by remember { mutableStateOf<Product?>(null) }
    var labelsFor by remember { mutableStateOf<Product?>(null) }
    var categories by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var bulk by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ScreenHeader("Products", "${s.products.size} styles  |  ${s.products.sumOf { s.pieces(it) }} pieces") {
            if (s.loaded && s.products.isEmpty()) OutlinedButton(onClick = vm::loadSample) { Text("Load sample shop") }
            OutlinedButton(onClick = { bulk = true }) { Text("Bulk sale") }
            OutlinedButton(onClick = { importing = true }) { Text("Import") }
            OutlinedButton(onClick = { categories = true }) { Text("Categories") }
            ExportButton(vm::export)
            PrimaryButton("Add product", { editing = Product(id = newId(), categoryId = s.categoryId ?: s.categories.firstOrNull()?.id.orEmpty()) }, color = PosColors.Green)
        }
        PosCard(Modifier.fillMaxWidth().weight(1f)) {
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillGroup(listOf<String?>(null) + s.categories.map { it.id }, s.categoryId, { id -> s.categories.firstOrNull { it.id == id }?.name ?: "All" }, vm::filter, Modifier.weight(1f))
                SearchField(s.search, vm::setSearch, "Name, style, brand, barcode", Modifier.width(260.dp))
            }
            val catName = s.categories.associate { it.id to it.name }
            DataTable(
                rows = s.visible, key = { it.id }, modifier = Modifier.fillMaxSize(), minWidth = 900.dp, onRowClick = { editing = it },
                empty = { EmptyState("No products yet", "Add your first product, or load the sample shop to explore.") },
                columns = listOf(
                    Col("Product", 2f) { p ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ProductImage(p.imageUrl, p.name, Modifier.size(40.dp))
                            Spacer(Modifier.width(10.dp))
                            Column {
                                CellText(p.name, bold = true)
                                CellText(listOf(p.styleCode, p.brand, p.department.label).filter { it.isNotBlank() }.joinToString(" | "), muted = true)
                            }
                        }
                    },
                    Col("Category", 1f) { CellText(catName[it.categoryId] ?: "-", muted = true) },
                    Col("Cost", 0.8f, Alignment.End) { CellText(it.costPrice.money(), muted = true) },
                    Col("Price", 0.9f, Alignment.End) { CellText(it.sellingPrice.money(), bold = true, color = if (it.onSale) PosColors.Danger else null) },
                    Col("Pieces", 0.6f, Alignment.End) { CellText("${s.pieces(it)}") },
                    Col("Status", 0.7f, Alignment.End) {
                        if (it.active) StatusChip("Active", PosColors.Green, PosColors.GreenSoft) else StatusChip("Hidden", PosColors.Muted, PosColors.Canvas)
                    },
                    Col("", 0.6f, Alignment.End) { p -> TextButton(onClick = { labelsFor = p }) { Text("Labels") } },
                ),
            )
        }
    }

    editing?.let { p -> ProductDialog(p, s, vm, onDismiss = { editing = null }) }
    labelsFor?.let { p ->
        val counts = remember(p.id) { mutableStateMapOf<String, String>().apply { p.variants.forEach { put(it.sku, (s.stock[it.sku]?.quantity ?: 0).coerceAtLeast(0).toString()) } } }
        var size by remember(p.id) { mutableStateOf<StickerSize?>(null) }
        FormDialog("Price labels: ${p.name}", { labelsFor = null }, "Print labels", {
            vm.printLabels(p, p.variants.map { it to (counts[it.sku]?.toIntOrNull() ?: 0) }, size); labelsFor = null
        }) {
            if (vm.printsStickers) {
                Text("Paper", style = MaterialTheme.typography.labelMedium, color = PosColors.Muted)
                PillGroup(listOf<StickerSize?>(null) + StickerSize.entries, size, { it?.label ?: "Receipt roll" }, { size = it })
            }
            p.variants.forEach { v ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${v.label.ifBlank { "One size" }}   ${v.sku}", Modifier.weight(1f))
                    OutlinedTextField(counts[v.sku].orEmpty(), { counts[v.sku] = it.filter(Char::isDigit).take(3) }, singleLine = true, modifier = Modifier.width(90.dp))
                }
            }
        }
    }
    if (bulk) {
        var category by remember { mutableStateOf<String?>(null) }
        var percent by remember { mutableStateOf("") }
        val count = s.products.count { category == null || it.categoryId == category }
        FormDialog(
            "Bulk sale", { bulk = false }, "Apply to $count products", { vm.bulkSale(category, percent.toIntOrNull() ?: -1); bulk = false },
            confirmEnabled = (percent.toIntOrNull() ?: 0) in 1..90 && count > 0,
            extraAction = { TextButton(onClick = { vm.bulkSale(category, 0); bulk = false }) { Text("Remove sale", color = PosColors.Danger) } },
        ) {
            PillGroup(listOf<String?>(null) + s.categories.map { it.id }, category, { id -> s.categories.firstOrNull { it.id == id }?.name ?: "Everything" }, { category = it })
            PosTextField(percent, { percent = it.filter(Char::isDigit).take(2) }, "Percent off", Modifier.fillMaxWidth(), KeyboardType.Number)
        }
    }
    if (importing) ImportDialog(vm, onDismiss = { importing = false; vm.closeImport() })
    if (categories) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { categories = false },
            title = { Text("Categories") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    s.categories.forEach { cat ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(cat.name, Modifier.weight(1f))
                            IconButton(onClick = { vm.deleteCategory(cat) }) { Icon(Icons.Rounded.Close, "Delete ${cat.name}", tint = PosColors.Muted) }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PosTextField(name, { name = it }, "New category", Modifier.weight(1f))
                        PrimaryButton("Add", { vm.saveCategory(Category(name = name)); name = "" }, enabled = name.isNotBlank())
                    }
                }
            },
            confirmButton = { TextButton(onClick = { categories = false }) { Text("Done") } },
            containerColor = Color.White,
        )
    }
}

@Composable
private fun ProductDialog(initial: Product, s: ProductsState, vm: ProductsViewModel, onDismiss: () -> Unit) {
    val isNew = s.products.none { it.id == initial.id }
    var name by remember { mutableStateOf(initial.name) }
    var styleCode by remember { mutableStateOf(initial.styleCode) }
    var brand by remember { mutableStateOf(initial.brand) }
    var department by remember { mutableStateOf(initial.department) }
    var categoryId by remember { mutableStateOf(initial.categoryId) }
    var season by remember { mutableStateOf(initial.season) }
    var fabric by remember { mutableStateOf(initial.fabric) }
    var price by remember { mutableStateOf(if (initial.price > 0) initial.price.plainMajor() else "") }
    var sale by remember { mutableStateOf(if (initial.salePrice > 0) initial.salePrice.plainMajor() else "") }
    var cost by remember { mutableStateOf(if (initial.costPrice > 0) initial.costPrice.plainMajor() else "") }
    var reorder by remember { mutableStateOf(initial.reorderLevel.toString()) }
    var active by remember { mutableStateOf(initial.active) }
    var imageUrl by remember { mutableStateOf(initial.imageUrl) }
    var sizes by remember { mutableStateOf("") }
    var colors by remember { mutableStateOf("") }
    val variants = remember { mutableStateListOf<Variant>().apply { addAll(initial.variants) } }
    val opening = remember { mutableStateMapOf<String, String>() }
    val saved = remember { initial.variants.map { it.sku }.toSet() }
    var confirmDelete by remember { mutableStateOf(false) }
    val pickPhoto = rememberImagePicker { bytes -> if (bytes != null) vm.photoUrl(bytes)?.let { imageUrl = it } }

    fun generate() {
        val sizeList = sizes.split(",").map { it.trim() }.filter { it.isNotBlank() }.distinct().ifEmpty { listOf("") }
        val colorList = colors.split(",").map { it.trim() }.filter { it.isNotBlank() }.distinct().ifEmpty { listOf("") }
        val missing = colorList.flatMap { color -> sizeList.map { it to color } }
            .filter { (size, color) -> variants.none { it.size.equals(size, true) && it.color.equals(color, true) } }
        val taken = (s.products.flatMap { p -> p.variants.map { it.sku } } + variants.map { it.sku }).toSet()
        val skus = Barcodes.newSkus(missing.size, taken)
        missing.forEachIndexed { i, (size, color) -> variants.add(Variant(skus[i], size, color)) }
        sizes = ""; colors = ""
    }

    FormDialog(
        title = if (isNew) "Add product" else "Edit product",
        onDismiss = onDismiss, confirmText = "Save product",
        onConfirm = {
            val product = initial.copy(
                name = name, styleCode = styleCode.trim().uppercase(), brand = brand.trim(), department = department, categoryId = categoryId,
                season = season.trim(), fabric = fabric.trim(), price = parseMoney(price) ?: 0, salePrice = parseMoney(sale) ?: 0,
                costPrice = parseMoney(cost) ?: 0, reorderLevel = reorder.toIntOrNull() ?: 0, active = active,
                imageUrl = imageUrl, variants = variants.toList(),
            )
            if (vm.save(product, opening.mapValues { it.value.toIntOrNull() ?: 0 })) onDismiss()
        },
        extraAction = if (!isNew) ({ TextButton(onClick = { confirmDelete = true }) { Text("Delete", color = PosColors.Danger) } }) else null,
    ) {
        PosTextField(name, { name = it }, "Product name", Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PosTextField(styleCode, { styleCode = it }, "Style / article code", Modifier.weight(1f))
            PosTextField(brand, { brand = it }, "Brand", Modifier.weight(1f))
        }
        Text("For", style = MaterialTheme.typography.labelMedium, color = PosColors.Muted)
        PillGroup(Department.entries, department, { it.label }, { department = it })
        Text("Category", style = MaterialTheme.typography.labelMedium, color = PosColors.Muted)
        if (s.categories.isEmpty()) Text("Close this and add a category first.", color = PosColors.Danger)
        PillGroup(s.categories.map { it.id }, categoryId, { id -> s.categories.firstOrNull { it.id == id }?.name.orEmpty() }, { categoryId = it })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PosTextField(season, { season = it }, "Season (Summer 26)", Modifier.weight(1f))
            PosTextField(fabric, { fabric = it }, "Fabric", Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PosTextField(cost, { cost = it }, "Cost", Modifier.weight(1f), KeyboardType.Decimal)
            PosTextField(price, { price = it }, "Price", Modifier.weight(1f), KeyboardType.Decimal)
            PosTextField(sale, { sale = it }, "Sale price", Modifier.weight(1f), KeyboardType.Decimal)
        }
        PosTextField(reorder, { reorder = it.filter(Char::isDigit) }, "Low-stock alert at (pieces per variant)", Modifier.fillMaxWidth(), KeyboardType.Number)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ProductImage(imageUrl, name.ifBlank { "?" }, Modifier.size(56.dp))
            OutlinedButton(onClick = pickPhoto) { Text("Add photo") }
            if (imageUrl.isNotBlank()) TextButton(onClick = { imageUrl = "" }) { Text("Remove") }
            Text("Show on the Sell screen", Modifier.weight(1f))
            Switch(checked = active, onCheckedChange = { active = it })
        }
        HorizontalDivider(color = PosColors.Border)
        Text("Sizes and colours", style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PosTextField(sizes, { sizes = it }, "Sizes: S, M, L, XL", Modifier.weight(1f))
            PosTextField(colors, { colors = it }, "Colours: Black, White", Modifier.weight(1f))
        }
        OutlinedButton(onClick = { generate() }) { Text("Add combinations") }
        variants.forEachIndexed { i, v ->
            val existing = v.sku in saved && !isNew
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(v.label.ifBlank { "One size" }, Modifier.width(96.dp))
                if (existing) {
                    Text("${v.sku}   |   ${s.stock[v.sku]?.quantity ?: 0} in stock", Modifier.weight(1f), color = PosColors.Muted)
                } else {
                    OutlinedTextField(v.sku, { variants[i] = v.copy(sku = Barcodes.clean(it)) }, label = { Text("Barcode") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(opening[v.sku].orEmpty(), { opening[v.sku] = it.filter(Char::isDigit).take(5) }, label = { Text("Stock") }, singleLine = true, modifier = Modifier.width(86.dp))
                }
                IconButton(onClick = { variants.removeAt(i) }) { Icon(Icons.Rounded.Close, "Remove variant", tint = PosColors.Muted) }
            }
        }
        if (variants.isEmpty()) Text("For a single-size item, press Add combinations with both boxes empty.", style = MaterialTheme.typography.bodySmall, color = PosColors.Muted)
    }
    if (confirmDelete) ConfirmDialog(
        "Delete ${initial.name}?", "Past bills keep their item names. A product that still has stock is only hidden.", "Delete",
        onConfirm = { vm.delete(initial); onDismiss() }, onDismiss = { confirmDelete = false },
    )
}

@Composable
private fun ImportDialog(vm: ProductsViewModel, onDismiss: () -> Unit) {
    val choose = rememberFilePicker { bytes -> if (bytes != null) vm.readImport(bytes) }
    val plan = vm.plan
    FormDialog(
        title = "Import products",
        onDismiss = onDismiss,
        confirmText = if (plan == null || plan.products.isEmpty()) "Import" else "Import ${plan.products.size} products",
        onConfirm = { vm.runImport(); onDismiss() },
        confirmEnabled = plan != null && plan.products.isNotEmpty(),
    ) {
        Text(
            "Put one size and colour on each row. Rows with the same style code become one product. " +
                "Leave Barcode empty to have one made for you.",
            color = PosColors.Muted,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = vm::template) { Text("Download template") }
            OutlinedButton(onClick = choose) { Text("Choose Excel or CSV file") }
        }
        if (plan != null) {
            Text("${plan.products.size} products, ${plan.variants} sizes and colours, ${plan.pieces} pieces", style = MaterialTheme.typography.titleMedium)
            if (plan.newCategories.isNotEmpty()) Text("New categories: ${plan.newCategories.joinToString { it.name }}")
            if (plan.existing.isNotEmpty()) Text("Already in the shop, left unchanged: ${plan.existing.take(10).joinToString()}" + if (plan.existing.size > 10) " and ${plan.existing.size - 10} more" else "", color = PosColors.Amber)
            if (plan.problems.isNotEmpty()) {
                Text("These products will not be imported until the file is fixed:", color = PosColors.Danger)
                plan.problems.take(15).forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = PosColors.Danger) }
                if (plan.problems.size > 15) Text("and ${plan.problems.size - 15} more", style = MaterialTheme.typography.bodySmall, color = PosColors.Danger)
            }
        }
    }
}
