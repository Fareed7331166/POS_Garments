# AURA Garments: POS for a clothing outlet

Point of sale for a garments shop on **Web, Android and iOS** from one Kotlin Multiplatform +
Compose codebase, with Firebase Authentication and Firestore as the backend. It runs on the free Spark plan (no card needed).
It is a separate app from AURA POS (restaurant) and needs its own Firebase project.

![Sell screen](docs/screenshots/sell.png)

## Documentation
| Guide | For |
|---|---|
| [docs/SETUP.md](docs/SETUP.md) | Add your Firebase project from your laptop, run, build, deploy |
| [docs/USER_GUIDE.md](docs/USER_GUIDE.md) | Shop staff: selling, returns, stock, cash register |
| [docs/ACCESS.md](docs/ACCESS.md) | Who can see and do what |
| [docs/FIRESTORE.md](docs/FIRESTORE.md) | Data model and security rules |

## Features
- **Selling:** a barcode scanner adds pieces straight to the bill (or tap a product), size/colour picker, line and bill discounts with a cashier limit,
  tax inclusive or exclusive, held bills, salesperson, one-tap cash, card or online (JazzCash/Easypaisa), split payment (cash, card, online,
  bank), receipt with invoice barcode.
- **Returns and exchange:** find the bill by its barcode, return single pieces, credit note or refund,
  damaged pieces kept off the shelf, void for managers.
- **Customers:** khata (credit) and repayments, loyalty points, saved measurements, purchase history.
- **Products:** styles with size x colour variants, a barcode per variant, labels on receipt or sticker rolls, sale prices, bulk sales, Excel/CSV import,
  brand, season, fabric, department, small photos.
- **Stock:** live quantities, low and out-of-stock lists, counts and damage adjustments, full history.
- **Gift vouchers:** sold at the register, scanned at payment, part use keeps the balance.
- **Purchases:** suppliers, goods received, returns to supplier, cost price update, amounts owed and payments.
- **Camera scanning (Android):** scan a tag with the phone camera on the Sell screen.
- **Money:** cashier shifts (X and Z report), expenses, cash in/out.
- **Alterations:** job slips, measurements, advance and balance, tailor status, due dates.
- **Reports:** dashboard, profit, payment split, best sellers by product/category/brand/size/colour,
  salesperson commission, slow stock, Excel export.
- **Staff:** Admin, Manager, Cashier, Salesman and Tailor roles, enforced by Firestore rules.

## Try it without a Firebase account
Runs on local emulators with throwaway data (needs JDK 17+, Node 20+, Java 21 for the emulators):
```bash
cd rules-test && npm install && export PATH="$PWD/node_modules/.bin:$PATH" && cd ..
firebase emulators:start --project demo-garments          # terminal 1
./gradlew :composeApp:jsBrowserDevelopmentRun             # terminal 2
```
Open the address Gradle prints with `?emulator` added, for example `http://localhost:8081/?emulator` (8080 is taken by the Firestore emulator).

## Tests
```bash
./gradlew :composeApp:jsBrowserTest   # billing, returns, payments, drawer, reports, barcodes (needs Chrome)
cd rules-test && npm test             # security rules, against the emulators
```

## Project layout
```
composeApp/src/commonMain/   screens, view models, models, repositories, receipts, Excel export
composeApp/src/{androidMain,iosMain,jsMain}/   printing and file saving per platform
composeApp/src/commonTest/   unit tests
firestore.rules, rules-test/  security rules and their tests
scripts/setup-firebase.sh    connects your Firebase project
iosApp/                      Xcode host app (generated with XcodeGen)
```

## Known limits
- Free plan daily limits (about 50,000 reads and 20,000 writes) apply; see Firebase pricing.
- Product photos are 400 px thumbnails kept inside the database.
- No FBR (tax authority) real-time invoice integration.
- One shop and one stock location; no transfers between branches.
- Sticker sizes print from the web app through the printer's driver. Phones print labels in receipt layout.
- Camera scanning is on Android only, and needs Google Play services.
- A returned bill that was paid by gift voucher is refunded like any other; choose Credit note to avoid
  paying cash back.
- The cashier discount limit is checked by the app, not by the server rules. The rules also do not
  recalculate bill amounts.
- Staff who can read products can read cost prices from the database, even where the app hides them.
- Offline, two devices can use the same credit note or return the same piece before they sync.
- The web app keeps a local copy of data in the browser for offline use, and it stays there after
  sign-out. Use a browser profile only shop staff can open.
- Not yet tried on a real Firebase project, a physical barcode scanner or a thermal printer.
  The iOS app builds for the simulator in GitHub Actions but has not been run on an iPhone or iPad.
