package com.aurapos.export

import com.aurapos.importer.ProductImport
import com.aurapos.model.*
import com.aurapos.util.formatDate
import com.aurapos.util.formatDateTime
import com.aurapos.util.nowMillis

object ExcelExports {
    /** A starter file for product import, with two example rows to replace. */
    fun importTemplate(): ByteArray {
        fun row(vararg cells: String) = cells.map { txt(it) }
        return XlsxWriter().sheet(
            "Products", ProductImport.TEMPLATE_HEADERS,
            listOf(
                row("Polo Shirt (example)", "PL-100", "Aura", "Men", "T-Shirts", "M", "Navy", "", "10", "700", "1450", "", "Summer", "Cotton"),
                row("Polo Shirt (example)", "PL-100", "Aura", "Men", "T-Shirts", "L", "Navy", "", "8", "700", "1450", "", "Summer", "Cotton"),
            ),
        ).build()
    }


    fun fileName(prefix: String) = "${prefix}_${nowMillis().formatDate()}.xlsx"

    private fun XlsxWriter.sales(sales: List<Sale>): XlsxWriter = sheet(
        "Sales",
        listOf("Invoice", "Date", "Status", "Customer", "Salesperson", "Pieces", "Subtotal", "Discount", "Tax", "Total", "Returned", "Payment", "Cashier"),
        sales.map { s ->
            listOf(
                txt(s.invoiceNo), txt(s.createdAt.formatDateTime()), txt(s.status.label), txt(s.customerName), txt(s.salespersonName),
                num(s.itemCount), money(s.subtotal), money(s.itemDiscount + s.billDiscount + s.pointsDiscount), money(s.tax), money(s.total),
                money(s.refundedAmount), txt(s.payments.joinToString { it.method.label }), txt(s.createdBy),
            )
        },
    ).sheet(
        "Items",
        listOf("Invoice", "Date", "Barcode", "Item", "Size", "Colour", "Brand", "Category", "Qty", "Unit price", "Discount", "Net", "Returned qty"),
        sales.filter { it.status == SaleStatus.COMPLETED }.flatMap { s ->
            s.items.map { i ->
                listOf(
                    txt(s.invoiceNo), txt(s.createdAt.formatDateTime()), txt(i.sku), txt(i.name), txt(i.size), txt(i.color), txt(i.brand),
                    txt(i.categoryName), num(i.quantity), money(i.unitPrice), money(i.discount), money(i.net), num(i.returnedQty),
                )
            }
        },
    )

    fun sales(sales: List<Sale>): ByteArray = XlsxWriter().sales(sales).build()

    private fun XlsxWriter.customers(customers: List<Customer>): XlsxWriter = sheet(
        "Customers",
        listOf("Name", "Mobile", "Address", "Bills", "Total spent", "Owes", "Points", "Customer since"),
        customers.map { c ->
            listOf(txt(c.name), txt(c.phone), txt(c.address), num(c.ordersCount), money(c.totalSpent), money(c.balance), num(c.points), txt(c.createdAt.formatDate()))
        },
    )

    fun customers(customers: List<Customer>): ByteArray = XlsxWriter().customers(customers).build()

    private fun XlsxWriter.stock(products: List<Product>, categories: List<Category>, stock: Map<String, StockItem>): XlsxWriter {
        val cat = categories.associate { it.id to it.name }
        return sheet(
            "Stock",
            listOf("Barcode", "Product", "Style", "Brand", "For", "Category", "Size", "Colour", "In stock", "Cost", "Price", "Sale price", "Value at cost"),
            products.flatMap { p ->
                p.variants.map { v ->
                    val q = stock[v.sku]?.quantity ?: 0
                    listOf(
                        txt(v.sku), txt(p.name), txt(p.styleCode), txt(p.brand), txt(p.department.label), txt(cat[p.categoryId]), txt(v.size),
                        txt(v.color), num(q), money(p.costPrice), money(p.price), money(p.salePrice), money(p.costPrice * q),
                    )
                }
            },
        )
    }

    fun stock(products: List<Product>, categories: List<Category>, stock: Map<String, StockItem>): ByteArray =
        XlsxWriter().stock(products, categories, stock).build()

    fun report(r: Report, groups: List<Pair<ReportGroup, List<GroupRow>>>, people: List<SalespersonRow>, sales: List<Sale>): ByteArray {
        val writer = XlsxWriter()
        val summary = buildList {
            listOf(
                "Billed" to r.sales, "Returns" to r.returns, "Net sales" to r.netSales, "Tax" to r.tax, "Cost of goods" to r.costOfGoods,
                "Gross profit" to r.grossProfit, "Expenses" to r.expenses, "Net profit" to r.netProfit,
            ).forEach { (k, v) -> add(listOf(txt(k), money(v))) }
            r.payments.forEach { (m, v) -> add(listOf(txt("Paid: ${m.label}"), money(v))) }
        }
        writer.sheet("Summary", listOf("Metric", "Value"), summary, widths = listOf(28, 18))
        groups.forEach { (g, rows) ->
            writer.sheet("By ${g.label}", listOf(g.label, "Pieces", "Sales", "Profit"), rows.map { listOf(txt(it.name), num(it.pieces), money(it.sales), money(it.profit)) })
        }
        writer.sheet("Salespeople", listOf("Name", "Bills", "Net sales", "Commission %", "Commission"),
            people.map { listOf(txt(it.name), num(it.bills), money(it.netSales), num(it.commissionPercent), money(it.commission)) })
        return writer.sales(sales).build()
    }

    /** One workbook with everything: used by "Back up now" in Settings. */
    fun fullBackup(
        sales: List<Sale>,
        returns: List<SaleReturn>,
        cash: List<CashEntry>,
        customers: List<Customer>,
        suppliers: List<Supplier>,
        purchases: List<Purchase>,
        products: List<Product>,
        categories: List<Category>,
        stock: Map<String, StockItem>,
        vouchers: List<Voucher>,
    ): ByteArray = XlsxWriter()
        .sales(sales)
        .customers(customers)
        .stock(products, categories, stock)
        .sheet("Gift vouchers", listOf("Code", "Date", "Value", "Left", "For"), vouchers.map { v ->
            listOf(txt(v.code), txt(v.createdAt.formatDateTime()), money(v.value), money(v.balance), txt(v.note))
        })
        .sheet("Returns", listOf("Number", "Date", "Invoice", "Items", "Value", "Method", "Reason"), returns.map { r ->
            listOf(txt(r.returnNo), txt(r.createdAt.formatDateTime()), txt(r.invoiceNo), txt(r.items.joinToString { "${it.name} x${it.quantity}" }), money(r.refundTotal), txt(r.method.label), txt(r.reason))
        })
        .sheet("Money book", listOf("Date", "Type", "Method", "Amount", "Note", "By"), cash.map { e ->
            listOf(txt(e.createdAt.formatDateTime()), txt(e.type.label), txt(e.method.label), money(e.amount), txt(e.note), txt(e.by))
        })
        .sheet("Suppliers", listOf("Name", "Mobile", "You owe"), suppliers.map { listOf(txt(it.name), txt(it.phone), money(it.balance)) })
        .sheet("Purchases", listOf("Number", "Date", "Supplier", "Total", "Paid"), purchases.map { p ->
            listOf(txt(p.purchaseNo), txt(p.createdAt.formatDateTime()), txt(p.supplierName), money(if (p.isReturn) -p.total else p.total), money(p.paid))
        })
        .build()
}
