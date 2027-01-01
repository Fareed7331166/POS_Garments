import { test, before, after, beforeEach } from 'node:test';
import { readFileSync } from 'node:fs';
import { initializeTestEnvironment, assertSucceeds as ok, assertFails as no } from '@firebase/rules-unit-testing';
import { doc, getDoc, getDocs, collection, setDoc, updateDoc, deleteDoc, writeBatch, increment } from 'firebase/firestore';

// Each test mirrors a write the app makes (see data/Repositories.kt).
let env;
const roles = { admin: 'ADMIN', manager: 'MANAGER', cashier: 'CASHIER', sales: 'SALESMAN', tailor: 'TAILOR', pending: 'PENDING' };
const email = (u) => `${u}@shop.test`;
const as = (u) => env.authenticatedContext(u, { email: email(u) });
const db = (u) => as(u).firestore();

before(async () => {
  env = await initializeTestEnvironment({
    projectId: 'demo-garments',
    firestore: { rules: readFileSync('firestore.rules', 'utf8') },
  });
});
after(() => env.cleanup());

beforeEach(async () => {
  await env.clearFirestore();
  await env.withSecurityRulesDisabled(async (ctx) => {
    const d = ctx.firestore();
    await setDoc(doc(d, 'meta/owner'), { uid: 'admin' });
    for (const [uid, role] of Object.entries(roles)) await setDoc(doc(d, `staff/${uid}`), { uid, role, active: true });
    await setDoc(doc(d, 'staff/gone'), { uid: 'gone', role: 'ADMIN', active: false });
    await setDoc(doc(d, 'products/p1'), { id: 'p1', name: 'Kurta', costPrice: 500 });
    await setDoc(doc(d, 'stock/111'), { sku: '111', productId: 'p1', quantity: 10, updatedAt: 1 });
    await setDoc(doc(d, 'customers/c1'), { id: 'c1', name: 'Ali', balance: 500, points: 0, totalSpent: 0, ordersCount: 0 });
    await setDoc(doc(d, 'sales/s1'), sale('s1', 'cashier'));
    await setDoc(doc(d, 'returns/r1'), { id: 'r1', refundTotal: 300, creditRemaining: 300 });
    await setDoc(doc(d, 'suppliers/u1'), { id: 'u1', name: 'Mill', balance: 0 });
    await setDoc(doc(d, 'shifts/h1'), { id: 'h1', openedBy: email('cashier'), openingCash: 100, closedAt: null });
    await setDoc(doc(d, 'alterations/a1'), { id: 'a1', status: 'RECEIVED', charge: 200, paid: 0, deliveredAt: null });
  });
});

const sale = (id, user) => ({
  id, items: [{ sku: '111', quantity: 1, returnedQty: 0 }], total: 1000, status: 'COMPLETED',
  refundedAmount: 0, refundedMoney: 0, createdBy: email(user), createdAt: 1,
});

/** The batch written when a bill is completed. */
function checkout(u) {
  const d = db(u);
  const b = writeBatch(d);
  b.set(doc(d, 'sales/s2'), sale('s2', u));
  b.update(doc(d, 'stock/111'), { quantity: increment(-1), updatedAt: 2 });
  b.set(doc(d, 'stockMovements/m1'), { sku: '111', change: -1 });
  b.update(doc(d, 'customers/c1'), { ordersCount: increment(1), totalSpent: increment(1000), balance: increment(1000), points: increment(10) });
  b.update(doc(d, 'returns/r1'), { creditRemaining: increment(-300) });
  return b.commit();
}

test('only the first account can make itself admin', async () => {
  const d = db('intruder');
  await no(setDoc(doc(d, 'staff/intruder'), { uid: 'intruder', role: 'ADMIN', active: true }));
  await no(setDoc(doc(d, 'meta/owner'), { uid: 'intruder' }));
  await ok(setDoc(doc(d, 'staff/intruder'), { uid: 'intruder', role: 'PENDING', active: true }));
  await no(updateDoc(doc(d, 'staff/intruder'), { role: 'ADMIN' }));
  await ok(updateDoc(doc(d, 'staff/intruder'), { lastLoginAt: 5 }));
});

test('first run: owner and admin profile are claimed together', async () => {
  await env.clearFirestore();
  const d = db('boss');
  const b = writeBatch(d);
  b.set(doc(d, 'meta/owner'), { uid: 'boss' });
  b.set(doc(d, 'staff/boss'), { uid: 'boss', role: 'ADMIN', active: true });
  await ok(b.commit());
});

test('an admin cannot demote or disable their own account', async () => {
  const d = db('admin');
  await no(updateDoc(doc(d, 'staff/admin'), { role: 'PENDING' }));
  await no(updateDoc(doc(d, 'staff/admin'), { active: false }));
  await ok(updateDoc(doc(d, 'staff/admin'), { name: 'Owner' }));
  await ok(updateDoc(doc(d, 'staff/pending'), { role: 'CASHIER' }));
});

test('pending, disabled and signed-out users see nothing', async () => {
  for (const d of [db('pending'), db('gone'), env.unauthenticatedContext().firestore()]) {
    await no(getDocs(collection(d, 'products')));
    await no(getDocs(collection(d, 'sales')));
    await no(getDocs(collection(d, 'customers')));
  }
});

test('cashier completes a sale with khata and a credit note', async () => ok(checkout('cashier')));
test('salesman cannot take payment', async () => no(checkout('sales')));
test('a sale must be recorded under the signed-in email', async () => {
  await no(setDoc(doc(db('cashier'), 'sales/x'), sale('x', 'admin')));
});

test('salesman holds a bill, registers a customer and books an unpaid alteration', async () => {
  const d = db('sales');
  await ok(getDocs(collection(d, 'staff')));
  await ok(setDoc(doc(d, 'heldSales/k1'), { id: 'k1' }));
  await ok(deleteDoc(doc(d, 'heldSales/k1')));
  await ok(setDoc(doc(d, 'customers/c2'), { id: 'c2', name: 'Sara', balance: 0, points: 0 }));
  await no(setDoc(doc(d, 'customers/c3'), { id: 'c3', name: 'X', balance: -900, points: 0 }));
  await ok(updateDoc(doc(d, 'customers/c1'), { name: 'Ali K' }));
  await no(updateDoc(doc(d, 'customers/c1'), { balance: 0 }));
  await ok(setDoc(doc(d, 'alterations/a2'), { id: 'a2', paid: 0 }));
  await no(setDoc(doc(d, 'alterations/a3'), { id: 'a3', paid: 50 }));
  await no(updateDoc(doc(d, 'alterations/a1'), { paid: 200 }));
});

test('cashier records a return', async () => {
  const d = db('cashier');
  const b = writeBatch(d);
  b.set(doc(d, 'returns/r2'), { id: 'r2', refundTotal: 1000, creditRemaining: 0, createdBy: email('cashier') });
  b.set(doc(d, 'sales/s1'), { ...sale('s1', 'cashier'), items: [{ sku: '111', quantity: 1, returnedQty: 1 }], refundedAmount: 1000, refundedMoney: 1000 });
  b.update(doc(d, 'stock/111'), { quantity: increment(1), updatedAt: 3 });
  b.update(doc(d, 'customers/c1'), { totalSpent: increment(-1000), balance: increment(0), points: increment(0) });
  b.set(doc(d, 'cashEntries/e1'), { amount: -1000, by: email('cashier') });
  await ok(b.commit());
});

test('a bill cannot be rewritten or refunded beyond its total', async () => {
  const d = db('cashier');
  await no(updateDoc(doc(d, 'sales/s1'), { total: 1 }));
  await no(updateDoc(doc(d, 'sales/s1'), { refundedAmount: 1001 }));
  await no(updateDoc(doc(d, 'returns/r1'), { creditRemaining: 900 }));
  await no(deleteDoc(doc(db('admin'), 'sales/s1')));
});

test('only managers void, buy, and edit the catalogue', async () => {
  const voided = { status: 'VOIDED', voidedAt: 5, voidedBy: 'x' };
  await no(updateDoc(doc(db('cashier'), 'sales/s1'), voided));
  await ok(updateDoc(doc(db('manager'), 'sales/s1'), voided));
  await no(setDoc(doc(db('cashier'), 'products/p2'), { id: 'p2' }));
  await no(updateDoc(doc(db('cashier'), 'products/p1'), { costPrice: 1 }));
  await no(getDocs(collection(db('cashier'), 'suppliers')));

  const d = db('manager');
  const b = writeBatch(d);
  b.set(doc(d, 'purchases/q1'), { id: 'q1' });
  b.update(doc(d, 'stock/111'), { quantity: increment(5), updatedAt: 4 });
  b.set(doc(d, 'stockMovements/m2'), { sku: '111' });
  b.update(doc(d, 'products/p1'), { costPrice: 600 });
  b.update(doc(d, 'suppliers/u1'), { balance: increment(100) });
  b.set(doc(d, 'cashEntries/e2'), { amount: -50, by: email('manager') });
  await ok(b.commit());
});

test('a drawer is closed once', async () => {
  const d = db('cashier');
  const close = { closedAt: 9, countedCash: 100, expectedCash: 100, note: '' };
  await ok(updateDoc(doc(d, 'shifts/h1'), close));
  await no(updateDoc(doc(d, 'shifts/h1'), { ...close, countedCash: 5 }));
  await no(updateDoc(doc(db('admin'), 'shifts/h1'), { closedAt: null }));
});

test('tailor moves jobs along but cannot touch money or sales', async () => {
  const d = db('tailor');
  await ok(getDocs(collection(d, 'alterations')));
  await ok(updateDoc(doc(d, 'alterations/a1'), { status: 'IN_PROGRESS', deliveredAt: null }));
  await no(updateDoc(doc(d, 'alterations/a1'), { status: 'DELIVERED', deliveredAt: 5 }));
  await no(updateDoc(doc(d, 'alterations/a1'), { charge: 0 }));
  await no(getDocs(collection(d, 'sales')));
  await no(getDocs(collection(d, 'staff')));
});

// ---- Access matrix: every role against every collection ----
const ALL = Object.values(roles).concat('DISABLED', 'SIGNED_OUT');
const user = { ADMIN: 'admin', MANAGER: 'manager', CASHIER: 'cashier', SALESMAN: 'sales', TAILOR: 'tailor', PENDING: 'pending', DISABLED: 'gone' };
const clientFor = (role) => role === 'SIGNED_OUT' ? env.unauthenticatedContext().firestore() : db(user[role]);

const admins = ['ADMIN'];
const managers = ['ADMIN', 'MANAGER'];
const cashiers = ['ADMIN', 'MANAGER', 'CASHIER'];
const sellers = ['ADMIN', 'MANAGER', 'CASHIER', 'SALESMAN'];
const staff = ['ADMIN', 'MANAGER', 'CASHIER', 'SALESMAN', 'TAILOR'];

//            collection        who may list  who may add a new record
const matrix = {
  categories:     [staff,    managers],
  products:       [staff,    managers],
  settings:       [staff,    admins],
  stock:          [staff,    managers],
  stockMovements: [staff,    cashiers],
  sales:          [cashiers, cashiers],
  heldSales:      [sellers,  sellers],
  returns:        [cashiers, cashiers],
  customers:      [sellers,  sellers],
  suppliers:      [managers, managers],
  purchases:      [managers, managers],
  cashEntries:    [cashiers, cashiers],
  vouchers:       [cashiers, cashiers],
  shifts:         [cashiers, cashiers],
  alterations:    [staff,    sellers],
  staff:          [sellers,  admins],
};

/** A record that is otherwise valid, so only the role decides. */
function record(collectionName, role) {
  const who = email(user[role] ?? 'nobody');
  return {
    sales: sale('new', user[role] ?? 'nobody'),
    returns: { refundTotal: 1, createdBy: who },
    customers: { balance: 0, points: 0 },
    cashEntries: { by: who },
    shifts: { openedBy: who },
    alterations: { paid: 0 },
    vouchers: { value: 100, balance: 100, createdBy: who },
    staff: { uid: 'new', role: 'CASHIER', active: true },
  }[collectionName] ?? { id: 'new' };
}

for (const [name, [readers, writers]] of Object.entries(matrix)) {
  test(`access: ${name}`, async () => {
    for (const role of ALL) {
      const d = clientFor(role);
      await (readers.includes(role) ? ok : no)(getDocs(collection(d, name)));
      await (writers.includes(role) ? ok : no)(setDoc(doc(d, `${name}/new-${role}`), record(name, role)));
    }
  });
}

test('access: anything not listed in the rules is closed to everyone', async () => {
  for (const role of ALL) {
    const d = clientFor(role);
    await no(getDocs(collection(d, 'somethingElse')));
    await no(setDoc(doc(d, 'somethingElse/x'), { a: 1 }));
  }
});

// ---- Editing and deleting ----
const seed = (path, data) => env.withSecurityRulesDisabled((c) => setDoc(doc(c.firestore(), path), data));

/** Runs one edit or delete as every role, on a fresh copy of the record each time. */
async function onlyThese(allowed, path, data, action) {
  for (const role of ALL) {
    await seed(path, data);
    const result = action(doc(clientFor(role), path));
    try { await (allowed.includes(role) ? ok : no)(result); }
    catch (e) { throw new Error(`${role} on ${path}: expected ${allowed.includes(role) ? 'allowed' : 'refused'}`); }
  }
}

test('access: catalogue, stock and settings edits', async () => {
  for (const name of ['categories', 'products', 'suppliers']) {
    await onlyThese(managers, `${name}/e`, { n: 1 }, (r) => updateDoc(r, { n: 2 }));
    await onlyThese(managers, `${name}/e`, { n: 1 }, (r) => deleteDoc(r));
  }
  await onlyThese(admins, 'settings/e', { n: 1 }, (r) => updateDoc(r, { n: 2 }));
  await onlyThese(cashiers, 'stock/e', { quantity: 5, price: 1 }, (r) => updateDoc(r, { quantity: 4 }));
  await onlyThese(managers, 'stock/e', { quantity: 5, price: 1 }, (r) => updateDoc(r, { price: 2 }));
  await onlyThese(managers, 'stock/e', { quantity: 0 }, (r) => deleteDoc(r));
});

test('access: voiding a bill is for managers, and bills are never deleted', async () => {
  const bill = { status: 'COMPLETED', refundedAmount: 0, total: 100 };
  await onlyThese(managers, 'sales/e', bill, (r) => updateDoc(r, { status: 'VOIDED' }));
  await onlyThese([], 'sales/e', bill, (r) => deleteDoc(r));
  await onlyThese([], 'sales/e', bill, (r) => updateDoc(r, { total: 1 }));
});

test('access: money records cannot be edited or deleted', async () => {
  for (const name of ['cashEntries', 'purchases', 'stockMovements', 'returns']) {
    await onlyThese([], `${name}/e`, { amount: 1, refundTotal: 1 }, (r) => updateDoc(r, { amount: 2 }));
    await onlyThese([], `${name}/e`, { amount: 1 }, (r) => deleteDoc(r));
  }
});

test('access: customers', async () => {
  const customer = { name: 'A', balance: 0, points: 0 };
  await onlyThese(sellers, 'customers/e', customer, (r) => updateDoc(r, { name: 'B' }));
  await onlyThese(cashiers, 'customers/e', customer, (r) => updateDoc(r, { balance: 100 }));
  await onlyThese(managers, 'customers/e', customer, (r) => deleteDoc(r));
  await onlyThese([], 'customers/e', { ...customer, balance: 5 }, (r) => deleteDoc(r));
});

test('access: alteration jobs', async () => {
  const job = { status: 'RECEIVED', paid: 0, charge: 100, work: 'hem' };
  await onlyThese(staff, 'alterations/e', job, (r) => updateDoc(r, { status: 'READY' }));
  await onlyThese(sellers, 'alterations/e', job, (r) => updateDoc(r, { work: 'sleeves' }));
  await onlyThese(cashiers, 'alterations/e', job, (r) => updateDoc(r, { paid: 50 }));
  await onlyThese(managers, 'alterations/e', job, (r) => updateDoc(r, { status: 'CANCELLED' }));
  await onlyThese([], 'alterations/e', { ...job, paid: 50 }, (r) => updateDoc(r, { status: 'CANCELLED' }));
  await onlyThese([], 'alterations/e', job, (r) => deleteDoc(r));
});

test('access: only an admin changes another person\'s role; nobody deletes staff', async () => {
  const other = { uid: 'e', role: 'PENDING', active: true };
  await onlyThese(admins, 'staff/e', other, (r) => updateDoc(r, { role: 'ADMIN' }));
  await onlyThese([], 'staff/e', other, (r) => deleteDoc(r));
  for (const role of Object.values(roles).filter((r) => r !== 'ADMIN')) {
    await no(updateDoc(doc(clientFor(role), `staff/${user[role]}`), { role: 'ADMIN' }));
  }
});

test('access: gift vouchers only go down, except when a manager voids a bill', async () => {
  const voucher = { value: 100, balance: 50 };
  await onlyThese(cashiers, 'vouchers/e', voucher, (r) => updateDoc(r, { balance: 20 }));
  await onlyThese(managers, 'vouchers/e', voucher, (r) => updateDoc(r, { balance: 100 }));
  await onlyThese([], 'vouchers/e', voucher, (r) => updateDoc(r, { balance: 101 }));
  await onlyThese([], 'vouchers/e', voucher, (r) => updateDoc(r, { balance: -1 }));
  await onlyThese([], 'vouchers/e', voucher, (r) => updateDoc(r, { value: 500 }));
  await onlyThese([], 'vouchers/e', voucher, (r) => deleteDoc(r));
});
