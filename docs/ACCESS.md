# Access rights

Roles are given by an admin under **Staff**. The app hides what a role can't use, and
`firestore.rules` refuses it on the server, so a changed app can't get round it.

## Screens

| Screen | Admin | Manager | Cashier | Salesman | Tailor |
|---|:-:|:-:|:-:|:-:|:-:|
| Sell | yes | yes | yes | yes | |
| Alterations | yes | yes | yes | yes | yes |
| Customers | yes | yes | yes | yes | |
| Help | yes | yes | yes | yes | yes |
| Sales, Returns, Register | yes | yes | yes | | |
| Home, Products, Stock, Purchases, Reports | yes | yes | | | |
| Staff, Settings | yes | | | | |

A new sign-up is **pending** and sees nothing until an admin gives a role. A deactivated account
sees nothing.

## Actions

| Action | Who |
|---|---|
| Take payment, returns, exchange | Admin, Manager, Cashier |
| Hold a bill | Admin, Manager, Cashier, Salesman |
| Void a bill (only if nothing was returned) | Admin, Manager |
| Sell or accept a gift voucher | Admin, Manager, Cashier |
| Import products, bulk sale, return goods to a supplier | Admin, Manager |
| Add or edit products, categories, suppliers, purchases | Admin, Manager |
| Delete a customer (zero balance only) | Admin, Manager |
| Receive a khata or alteration payment | Admin, Manager, Cashier |
| Book or edit an alteration | Admin, Manager, Cashier, Salesman |
| Mark an alteration in progress or ready | Every active role |
| Cancel an alteration (only if nothing was paid) | Admin, Manager |
| Change settings, add staff, change roles | Admin |

An admin can't demote or deactivate their own account, so the shop always keeps one.

## Checked by the app only

These are not enforced by the database rules, so they rely on staff using the app:

- the cashier's discount limit
- the return window (managers can override it)
- bill amounts: the rules don't recalculate totals from prices
- hiding cost prices: they are in the product records that every active role can read

## Testing

`cd rules-test && npm test` (needs the Firebase CLI and Java) tries every role, plus deactivated and
signed-out users, against every collection, including edits and deletes.
