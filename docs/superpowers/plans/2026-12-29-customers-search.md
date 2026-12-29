# Customers and Search Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The owner merges duplicate customers and hides personal details, staff see what a customer ordered and owes, and one search finds customers and document numbers.

**Architecture:** A new module `directory` holds the calls that need customers, jobs and bills together. It owns no table. `customers`, `jobs` and `billing` each gain the functions for their own tables. Erasing details in old, frozen records is one database function of the owner role, called once a day.

**Tech Stack:** The existing server stack. No new dependency.

**Spec:** `docs/superpowers/specs/2026-12-29-customers-search-design.md`. Where the LLD differs, the spec wins.

## Global Constraints

- Branch `feature/customers`. V1 to V5 are not edited; changes go in `V6__customers.sql`. No new table. The only new permission is to call `erase_old_details`.
- Tests from `server/`: `./test-fast.sh` for all, `./test-fast.sh -Dtest=Name` for one class. Docker must be running.
- The shop comes from `Principal.tenantId()`. Another shop's ID gives 404 `NOT_FOUND`.
- Money is JSON text. Time comes only from `Clock`, "today" only from `ShopDay`.
- Lock order: request key, jobs in the order of their IDs, customers in the order of their IDs, items, number series last.
- Only the view `job_balance` works out a balance.
- `customers` uses neither `jobs` nor `billing`. A module's SQL names only its own tables.
- Every new call goes into `api/openapi.yaml` with an example, `RolesTest` and `OtherShopTest` in the same task. New codes and `params` go into the `Problem` schema.
- Never log or audit a name, number, address, PAN, GST number, recipient or search text. Records that hold them leave them out of `toString`.
- Commit messages end with `Co-Authored-By: Claude Opus 5.6 <noreply@anthropic.com>`.

## Review Focus

1. A draft is open on one phone while its customer is merged on another. Saving it answers `VERSION_CHANGED`, and after reloading it shows the kept customer (Task 2).
2. The owner merges a record into one that has the same person's other GST number or PAN: the kept record's own values stay (Task 2).
3. A search for `9812` or `2026` finds mobile numbers and documents together and never fails, also with 100 digits or only `/` (Task 5).
4. A customer is hidden, then the same person comes back: a new record with the old mobile number gives no `MOBILE_EXISTS` warning (Task 3).
5. The daily erasing stops half-way or runs on two servers: the next run finishes it, and nothing is audited twice (Task 6).

---

### Task 1: Groundwork

**Files:**
- Create: `db/migration/V6__customers.sql`
- Modify: `customers/{Customers,internal/CustomerStore}.java`, `jobs/{Jobs,internal/JobStore}.java`, `billing/{Bills,internal/InvoiceStore}.java`
- Test: `db/CustomerRulesTest`, `jobs/JobsTest`, `customers/CustomersTest`

**Interfaces — produces:**
- `CustomerStore.Customer` gains `UUID mergedIntoId`, `boolean hidden`; `boolean open()`
- `Customers.requireOpen(tx, id)` now takes `FOR KEY SHARE` on the row, so it waits for a merge or hiding and then refuses
- `Customers.lockForClosing(tx, Collection<UUID>)` → `Map<UUID, Customer>`: `FOR UPDATE`, in the order of the IDs; 404 when one is missing
- `Jobs.lockOf(tx, Collection<UUID> customerIds)` → `List<Job>` in the order of their IDs; `Jobs.moveTo(tx, List<Job>, UUID customerId)`, which raises each version; `Jobs.balances(tx, jobIds)` → `Map<UUID, Balance>`
- `Bills.toBillAgain(tx, Collection<UUID> jobIds)` → `Set<UUID>`

- [ ] **Step 1: Failing tests**
  - `CustomerRulesTest`: a customer merged into itself is refused; a hidden customer with a mobile, address, delivery address, state, email, PAN, GST number or consent is refused, one test row for each column.
  - `JobsTest`: `lockOf` returns the jobs of two customers in ID order; `moveTo` changes the customer and adds 1 to each version; `balances` equals `balance` for each job.
  - `CustomersTest`: `requireOpen` waits while another transaction holds `lockForClosing`, and refuses when that one closed the record.
- [ ] **Step 2:** Run these. Expected: FAIL.
- [ ] **Step 3: Implement.** `V6`: checks `customer_not_into_itself` and `customer_hidden_is_empty`; indexes `customer (tenant_id, merged_into_id) WHERE merged_into_id IS NOT NULL`, `invoice (tenant_id, job_id) WHERE status <> 'ISSUED'`, `invoice (tenant_id, split_part(number, '/', 3))`, `payment (tenant_id, split_part(number, '/', 3))`.
- [ ] **Step 4:** `./test-fast.sh`. Expected: PASS.
- [ ] **Step 5: Commit** `feat: groundwork for merging, hiding and search`.

---

### Task 2: Merging

**Files:**
- Create: `directory/{package-info,ClosingController}.java`, `directory/internal/Merging.java`
- Modify: `customers/{CustomerController,Customers,internal/CustomerStore}.java`, `ArchitectureTest` or `module-tables.properties` if they list modules
- Test: `directory/{DirectoryTest,MergeTest}`

`package-info` allows `shared, signin, customers, jobs, billing, audit`. `DirectoryTest` extends `BillingTest` (made public) with `customer(name, mobile, more...)`, `orderFor(customer)`, `merge(kept, duplicate)` and `hide(customer)`.

**Interfaces — produces:**
- `POST /customers/{id}/merge` (`version`, `duplicateId`, `duplicateVersion`) 200 → the kept customer, as `GET /customers/{id}`. 409 `CUSTOMER_CLOSED`; 400 `FIELD_INVALID` `duplicateId` for the same ID
- `Customers.absorb(tx, Customer kept, Customer duplicate)`: fills, closes and re-points; `Customers.answer(tx, id)` for controllers outside the module
- `GET /customers/{id}` gains `mergedIntoId`, `hidden`; `PATCH` on a closed record → 409 `CUSTOMER_CLOSED`
- Audit `CUSTOMERS_MERGED` on the kept customer with `duplicateId` and `jobsMoved`

- [ ] **Step 1: Failing tests** in `MergeTest`
  - `fillsOnlyWhatIsEmpty`: for mobile, delivery address, email, PAN and GST number: empty takes the duplicate's, filled stays (Review Focus 2). Address and state together: kept has a state but no address → both from the duplicate; kept has an address without state → both stay.
  - `consent`: number moves → consent moves with its date; same number and only the duplicate has it → moves; other number → does not; both have it → the kept one's date stays.
  - `everythingMoves`: a billed order, a draft and a booked order with money: after merging all are the kept customer's, balances are the same, and `GET /invoices/{id}` is the same as before.
  - `cashOfBoth`: 150000 in cash for each of two records on one day is taken; after merging, 1 rupee more → `CASH_LIMIT` with total 300001.00.
  - `chain`: B into A, A into C → B and A both have `mergedIntoId` C; merging, changing and a new order with A → `CUSTOMER_CLOSED`, `CUSTOMER_CLOSED`, `FIELD_INVALID`; neither is in the customer list.
  - `openScreens`: draft saved with its old version → `VERSION_CHANGED`, then read → kept customer (Review Focus 1). Old `version` or `duplicateVersion` → `VERSION_CHANGED`.
  - `refused`: staff 403; same ID; hidden or merged on either side; sent twice with one key → one answer, one audit row.
- [ ] **Step 2:** Run. Expected: FAIL.
- [ ] **Step 3: Implement** the six steps of spec section 5. After the locks, read the job IDs of both customers again; one that is not locked → `VERSION_CHANGED`.
- [ ] **Step 4:** `./test-fast.sh`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(directory): merge duplicate customers`.

---

### Task 3: Hiding

**Files:** Create `directory/internal/Hiding.java`. Modify `directory/ClosingController.java`, `customers/{Customers,internal/CustomerStore}.java`, `billing/internal/Invoices.java`. Test: `directory/HideTest`

**Interfaces — produces:**
- `POST /customers/{id}/hide` (`version`, `reason`) 200 → the hidden customer. 409 `JOBS_OPEN {jobs: [{id, number}]}`, at most 10, oldest first; 422 `REASON_NEEDED`
- `Customers.erase(tx, id, Instant at)`: also every record with `merged_into_id = id`; `Customers.HIDDEN_NAME = "Hidden customer"`
- `POST /invoices/{id}/cancel` → 409 `CUSTOMER_HIDDEN`
- Audit `CUSTOMER_HIDDEN` with the reason and how many merged records

- [ ] **Step 1: Failing tests** in `HideTest`
  - `whatStopsIt`: a draft, a booked and a READY order, one handed over on credit of 1.00, one with 1.00 owed to the customer, one handed over with its bill cancelled → `JOBS_OPEN` with that order. 0.99 owed → allowed. 12 open orders → 10 named.
  - `everywhere`: a customer with every field, one merged record, a bill, a cash payment with PAN and a handover. After hiding, search every text and jsonb column of every table for the seven values: they are only in `invoice.customer_copy`, `invoice.customer_gstin`, `payment.payer_pan`, `delivery.recipient` and `request_key`.
  - `afterwards`: list, order page and payments show "Hidden customer"; the bill still shows the name; PATCH, merge and hide → `CUSTOMER_CLOSED`; new order → `FIELD_INVALID`; cancelling the bill → `CUSTOMER_HIDDEN`; reversing a payment works. The same person as a new record gives no warning (Review Focus 4).
  - `refused`: staff 403; no reason; old version; twice with one key.
- [ ] **Step 2:** Run. Expected: FAIL.
- [ ] **Step 3: Implement.** Hiding a merged record is refused with `CUSTOMER_CLOSED`; the app opens the kept one.
- [ ] **Step 4:** `./test-fast.sh`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(directory): hide a customer's details`.

---

### Task 4: The customer page

**Files:** Create `directory/{CustomerPageController,internal/CustomerPage}.java`. Modify `customers/CustomerController.java`, `jobs/{Jobs,internal/JobStore}.java`. Test: `directory/CustomerPageTest`

**Interfaces — produces:**
- `GET /customers/{id}` moves to `directory` and gains `money {owes, dueLater, shopOwes}`; the other customer calls stay in `customers` and answer without `money`
- `GET /customers/{id}/jobs?limit=&cursor=` → `Page<Row(UUID id, String type, String number, String status, LocalDate businessDate, BigDecimal total, BigDecimal due, boolean estimated)>`; `due` null for DRAFT
- `Jobs.newestOf(tx, customerId, After, limit)`; `Jobs.money(tx, customerId)` → `Money(BigDecimal owes, BigDecimal dueLater, BigDecimal shopOwes)`, one query over `job` and `job_balance`

- [ ] **Step 1: Failing tests** in `CustomerPageTest`
  - `money`: draft, booked with an advance of 20000, READY and billed, handed over with 100000.00 on credit, overpaid by 11138.00, cancelled with 5000 kept → the three sums, worked out by hand in the test, and each row's `due`.
  - `nothingYet`: a new customer → three times `0.00` and an empty page. A merged record → `0.00` and an empty page.
  - `pages`: 5 orders in pages of 2 while a sixth is added → each of the first five once, newest first. Bad cursor → `FIELD_INVALID`.
- [ ] **Step 2:** Run. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4:** `./test-fast.sh`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(directory): a customer's orders and what is owed`.

---

### Task 5: Search

**Files:** Create `directory/{SearchController,internal/DocumentNumber}.java`. Modify `customers/{CustomerController,Customers}.java` (the list and the search share one function), `jobs/Jobs.java`, `billing/Bills.java` with their stores. Test: `directory/{SearchTest,internal/DocumentNumberTest}`

**Interfaces — produces:**
- `GET /search?text=` 200 → `{customers: [Entry], jobs: [{id, type, number, status, customerId, customerName, foundBy: {kind, number, cancelled}}]}`, 10 of each at most. Empty or missing text → two empty lists
- `DocumentNumber.parse(String typed)` → `Optional<DocumentNumber(String letters or null, String year or null, String digits without leading zeros)>`
- `Customers.search(tx, String typed, int most)`; `Jobs.byNumber(tx, String number)`; `Bills.byNumber(tx, letters, year, digits, int most)` → `List<Found(UUID jobId, String kind, String number, boolean cancelled)>`

`DocumentNumber`: upper case, spaces removed, then `([A-Z0-9]{1,3})?[-/]?(\d\d-\d\d/)?0*(\d{1,9})`, where the letters must contain a letter. Compared with the stored number as `letters = split_part(number, '/', 1)` in upper case, `year = split_part(number, '/', 2)`, and `split_part(number, '/', 3) = lpad(digits, 4, '0')`, or the digits as they are when there are more than 4.

- [ ] **Step 1: Failing tests**
  - `DocumentNumberTest`: `1001`, `ORD-1001`, `ord 1001`, `ORD1001`, `12`, `0012`, `26-27/12`, `INV/26-27/0012`, `A1/26-27/7`, `12345` parse to the right parts; `Kavitha`, `/`, `26-27`, `12/`, 100 digits, `೧೨` and empty do not.
  - `SearchTest`: every row of the table in spec section 8; `12` does not find 0112; the same bill number in two years, newest first; prefix changed from INV to SLJ, and `INV/…` still finds the old bill; a cancelled bill has `cancelled` true, and so has a reversed payment; an order found by bill and receipt comes twice, order numbers first.
  - `mixed`: `9812` finds a mobile number and bill 9812 in one answer (Review Focus 3); `%`, `_`, `/`, Kannada and 100 characters answer 200; 101 → `FIELD_INVALID`. Merged and hidden customers do not appear, their orders do. A goldsmith → 403. Another shop's number → nothing.
- [ ] **Step 2:** Run. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4:** `./test-fast.sh`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(directory): search customers and documents`.

---

### Task 6: Erasing old records of hidden customers

**Files:** Create `billing/internal/OldDetails.java`. Modify `V6__customers.sql`, `application.yaml`, `TestSettings`. Test: `db/EraseRulesTest`, `billing/internal/OldDetailsTest`, `StartupTest`

**Interfaces — produces:**
- SQL `without_details(jsonb) RETURNS jsonb`: keeps `id`, sets `name` to "Hidden customer" and every other key to null
- SQL `erase_old_details(newest date) RETURNS SETOF uuid`: `SECURITY DEFINER`, `SET search_path = public, pg_temp`, only for the shop of `current_tenant()`. It raises an error without a shop, or when `newest` is after today less 7 years. For at most 500 jobs of hidden customers whose newest bill, credit note, payment and handover are all on or before `newest`, it erases `customer_copy` and `customer_gstin` of bills and `customer_copy` of credit notes, `payer_pan`, and the recipient ("Hidden"), and returns the jobs where something was left to erase
- `OldDetails.lastDay(LocalDate today, int years)` → the 31 March that ends the newest financial year that is due; `OldDetails.clean()` daily at 02:30 in India

- [ ] **Step 1: Failing tests**
  - `EraseRulesTest`, as the server's own account: updating `invoice.customer_copy`, `payment.payer_pan` or `delivery.recipient` directly → no permission; the owner role still cannot change an issued bill in any other way; a date that is too new → error; no shop set → error; `PUBLIC` cannot call it.
  - `lastDay`: 2035-03-31 with 8 years → 2026-03-31; 2035-04-01 → 2027-03-31.
  - `OldDetailsTest`, with records whose dates the test moves back 20 years: due on the day itself and not one day earlier; a newer payment keeps the whole order; a customer who is not hidden, and another shop, stay; number, lines, tax, total and `place_of_supply` are the same before and after; a cancelled bill is erased too; the second run changes nothing and audits nothing; an error in one shop does not stop the others (Review Focus 5).
  - `StartupTest`: `jewel.records.keep-years` 6, 31 and `x` → the server does not start; not set → 8.
- [ ] **Step 2:** Run. Expected: FAIL.
- [ ] **Step 3: Implement.** `invoice_frozen()` allows one more change: `customer_copy` becomes exactly `without_details(OLD.customer_copy)` and `customer_gstin` null, for issued and closed bills. The service follows `KeyCleaning`: shops one by one, `pg_try_advisory_xact_lock`, repeated until fewer than 500 come back. Audit `DETAILS_ERASED` for each job with member `00000000-0000-0000-0000-000000000000`, which stands for the server; the column has no link to a person.
- [ ] **Step 4:** `./test-fast.sh`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(billing): erase old details of hidden customers`.

---

### Task 7: Fixes from the billing review

**Files:** Modify `orders/internal/{Handover,Orders,OrderList}.java`, `billing/{Bills,internal/{Invoices,InvoiceStore}}.java`, `jobs/{Jobs,internal/JobStore}.java`. Test: `billing/{HandoverTest,AfterHandoverTest,BillTest}`

- [ ] **Step 1: Failing tests**
  - `HandoverTest.onCredit`: `approvedCredit` equal to the due amount → delivered. A payment reversed after the owner looked → `BALANCE_DUE` with the new due, nothing handed over; a payment received → the same. Staff sending it → `OWNER_ONLY`. With 0.99 due it is ignored. The old `approveCredit: true` alone → `BALANCE_DUE`, as if nothing was approved.
  - `BillTest.twoPans`: saved and sent PAN differ → the bill's copy has the sent one, the customer keeps the saved one, `panGiven` true. Only a saved PAN → `panGiven` missing.
  - `AfterHandoverTest`: other design notes or promised date after handover → `STEP_NOT_ALLOWED`, nothing changed; the same values sent again with a new HUID → accepted.
  - `HandoverTest.ordersWithoutTheirBill`: also with pages of 1 and three such orders.
- [ ] **Step 2:** Run. Expected: FAIL.
- [ ] **Step 3: Implement.** A list without the filter asks `toBillAgain(tx, jobIds)` for its page only. For the filter, `toBillAgain(tx)` starts from the few bills that are not ISSUED, with the index of `V6`, and leaves out jobs that have an ISSUED one.
- [ ] **Step 4:** `./test-fast.sh`. Expected: PASS.
- [ ] **Step 5: Commit** `fix: approve the credit that was seen, keep the PAN that was sent`.

---

### Task 8: Everything together

**Files:** Create `directory/{DirectoryTogetherTest,DirectoryPrivacyTest}.java`. Modify `billing/WholeSaleTest`, `server/README.md`

- [ ] **Step 1: Write the tests.**
  - `DirectoryTogetherTest`, holding a row as `OrderTest.together` does: merge against new order, against cash payment, against the opposite merge, against hiding; hide against new order. Each time one is told or both fit; afterwards no order has a closed customer, and no answer is `UNEXPECTED`.
  - `DirectoryPrivacyTest`: merge, hide, search by name and number, and one refused call of each kind → no name, number, address, PAN, GST number, reason or search text in a log line; none but the reason in an audit row.
  - `WholeSaleTest`: merge and hide sent twice → same answer and row counts, also after the plan ended.
- [ ] **Step 2:** Run. Expected: PASS. Prove that each can fail: `requireOpen` without its lock, jobs moved without a new version, the search text in a log line. See the matching test fail, and undo it.
- [ ] **Step 3:** README: `curl` steps for a second record of Kavitha, merging it, the customer page and a search by bill number; the setting `jewel.records.keep-years`; the new test rows. Run them exactly as written against a fresh development database, then remove that database.
- [ ] **Step 4:** `./run-mvn.sh clean verify`. Expected: BUILD SUCCESS.
- [ ] **Step 5: Commit** `test: customers and search, together and repeated`.
