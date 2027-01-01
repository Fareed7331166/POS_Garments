# Data model and security

Money is stored as whole paisa. Times are epoch milliseconds.

| Collection | Holds | Written by |
|---|---|---|
| `meta/owner` | first admin, claimed once | first sign-up |
| `staff/{uid}` | name, role, active, commission | admin (self-signup is `PENDING`) |
| `categories`, `products` | styles and their size/colour variants | manager |
| `stock/{sku}` | pieces on hand per barcode | manager; cashier changes quantity only |
| `stockMovements` | append-only stock history | cashier and above |
| `sales` | bills with a copy of each line | cashier and above |
| `heldSales` | parked bills | anyone who sells |
| `returns` | returns and credit notes | cashier and above |
| `customers` | contacts, khata balance, points, measurements | sellers; balances by cashier |
| `suppliers`, `purchases` | payables, deliveries and returns to suppliers | manager |
| `vouchers/{code}` | gift vouchers and what is left on them | cashier and above |
| `cashEntries` | money outside sales, append-only | cashier and above |
| `shifts` | cashier drawer open and close | cashier |
| `alterations` | tailoring jobs | sellers; tailor updates status |
| `settings/store` | shop settings | admin |

Admin and Manager count as "cashier and above".

A sale is one atomic batch: the bill, stock quantities, stock history, customer balance and points,
and the credit note used. It works offline and syncs later. A bill holds at most 200 lines.

Product photos are small JPEG thumbnails stored in the product record (`imageUrl`). Firebase Storage
is not used.

## Rules
`firestore.rules` enforces roles. Notably:
- Bills, returns and cash entries cannot be deleted.
- A bill can only be voided (manager) or have returns recorded against it, never beyond its total.
- A closed cash drawer cannot be changed.
- A voucher balance only goes down (a manager voiding a bill can restore it), and cannot be deleted.
- An admin cannot demote or deactivate their own account.
- A tailor cannot read sales, or change money on a job.

Test after any change: `cd rules-test && npm test`.

To remove a person's access, deactivate them on the **Staff** screen.
No composite indexes are needed.
