# User guide

The same help is inside the app under **Help**, filtered by your role.

## Who can do what
| Screen | Admin | Manager | Cashier | Salesman | Tailor |
|---|:-:|:-:|:-:|:-:|:-:|
| Sell | yes | yes | yes | build and hold only | |
| Alterations, Help | yes | yes | yes | yes | yes |
| Customers | yes | yes | yes | yes | |
| Sales, Returns, Register | yes | yes | yes | | |
| Home, Products, Stock, Purchases, Reports | yes | yes | | | |
| Staff, Settings | yes | | | | |

Full list: [Access rights](ACCESS.md).

## Start of day
**Register:** count the drawer, enter the opening cash, **Open register**.

## Make a sale
1. Scan the price tag: the piece goes straight into the bill, and scanning it again adds one more.
   No need to click anything first. You can also tap a product and pick size and colour.
2. Choose the customer (needed for credit and points) and the salesperson.
3. Discounts: **Discount** on a line, or type `500` or `10%` in Bill discount.
4. **Pay:** tap **Cash**, **Card** or **Online**, then **Complete sale** and **Print**. No amount to type.
   To record what the customer gave, type **Amount received** or press **Exact**. For cash the screen
   shows what to return and which notes (pay Rs 100 for Rs 70: return Rs 30 = 1 x Rs 20 and 1 x Rs 10).
   Use **Split** when a bill is paid more than one way.

**Hold** parks a bill while the customer keeps shopping; **Held** brings it back. Held bills do not
reserve stock. A salesman holds the bill and the cashier takes the money.

**Phone camera (Android):** press **Camera** beside the search box and point at the tag.

## Gift vouchers
**Register > Sell gift voucher:** enter the amount and how it was paid, then print the slip. To use it,
scan or type its number (`GV-...`) in **Credit note or gift voucher no** on the payment screen. What is
not spent stays on the voucher. A voucher cannot be cancelled or changed once sold.

## Sell on credit (khata)
Choose the customer, then at payment tap **Khata** (or **Split** for part payment). When they pay,
open **Customers**, select them and receive the amount.

## Return or exchange
1. **Returns:** scan the invoice barcode on the receipt.
2. Choose the pieces; mark damaged ones so they are not restocked.
3. Exchange: choose **Credit note**, then **Exchange now** and bill the new item.
   Refund: choose cash, card or wallet.

Unpaid khata is reduced first, before any money goes back.

A manager can **Void** a whole bill from **Sales** if nothing has been returned from it.

## Products and barcodes
**Products > Add product:** name, style code, brand, category, prices, then sizes and colours.
Each combination gets its own barcode; print the labels and tag the pieces. Set a sale price for
clearance items.

**Bulk sale:** **Products > Bulk sale**, choose a category or everything, enter the percent off.
Prices are rounded to whole rupees. **Remove sale** puts the normal prices back.

**Import from Excel:** **Products > Import > Download template**. Fill one row for each size and colour;
rows with the same style code become one product. Product name, Category and Price are required.
Leave Barcode empty to have one made. Choose the file (.xlsx or .csv), read the preview, then
**Import**. Styles already in the shop are left unchanged, so import cannot update prices or stock.

**Labels:** press **Labels** on a product. Choose **Receipt roll**, or a sticker size (web app only).
For stickers, pick the sticker printer in the print window, set margins to none and scale to 100%.

Stock changes later only through sales, returns, purchases and **Stock** updates.

**Photos:** edit a product and press **Add photo**. A small copy is saved with the product; **Remove** takes it off.

## Purchases
**Receive goods:** choose the supplier, scan each item, enter quantity and cost, and what you paid.
The rest is added to what you owe; pay it from **Suppliers**.

**Return goods:** for damaged or wrong stock, choose the supplier and scan the pieces. They leave
stock and their cost comes off what you owe.

## Alterations
**New job:** customer, garment, work, measurements, charge, advance and ready date. Print the slip.
The tailor marks it **In progress**, then **Ready**. Take the balance before **Delivered**.

## End of day
**Register:** record expenses and cash taken out as they happen. **X report** shows the drawer so
far. **Close register**, count the cash; any difference is shown on the Z report.

**Backup:** Settings > **Download a full backup** saves the last 12 months as an Excel file on this device.
Keep a copy somewhere safe; there is no automatic backup.

## Reports
**Home** shows today. **Reports** shows profit, payments, best sellers, salesperson commission and
stock that is not selling, with Excel export.
