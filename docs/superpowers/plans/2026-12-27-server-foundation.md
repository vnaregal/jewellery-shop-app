# Server Foundation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build the Maven server project with the full PostgreSQL schema (RLS, grants, frozen-bill rules), the pure pricing module, and the tenant, numbering and request-key plumbing, all proven by tests on a real PostgreSQL 18.

**Architecture:** One Spring Boot program, packages per module under `app.jewel`. Pricing is pure `BigDecimal` code with no database. Everything database-related is plain `JdbcClient` SQL. Tests use Testcontainers PostgreSQL 18 with two logins: `jewel_owner` (owns tables, runs Flyway) and `jewel_app` (what the server uses, cannot bypass RLS).

**Tech Stack:** Java 25, Spring Boot 4.2.x, Spring Modulith 2.2.0, Flyway 13, PostgreSQL 18, Testcontainers 2, JUnit 5, Maven (with Maven Wrapper and toolchains plugin).

**Spec:** `docs/superpowers/specs/2026-12-27-server-foundation-design.md`. Detail sources: `TECH/Jewellery_App_LLD_v1.0.md` (sections 2, 3, 5, 6, Appendix A), `FSD/Jewellery_App_SRS_v2.6.docx` (sections 5, 6).

## Global Constraints

- Build tool Maven; wrapper `mvnw` committed in `server/`. Command to run everything: `./mvnw verify` from `server/`.
- Java 25, Spring Boot 4.2.x (newest 4.x if 4.2.1 is unavailable; record the choice in the README), Spring Modulith 2.2.0, Flyway 13, PostgreSQL 18, Testcontainers 2.
- Package root `app.jewel`; one package per module; code in an `internal` sub-package is private to its module.
- No floating point anywhere. Money NUMERIC(14,2), weight NUMERIC(12,3) grams, rate NUMERIC(14,2) per gram, percent NUMERIC(5,2). In Java, `BigDecimal` only. Rounding is HALF_UP: weights 3 decimals, money 2.
- Invoice total rounds to the nearest rupee; the difference is the round-off line.
- IDs are UUID v7 made by the server. Shop-table primary key is `(tenant_id, id)`; every link includes `tenant_id`.
- 38 tables: 9 without RLS (`tenant`, `plan`, `subscription`, `platform_audit`, `app_user`, `device`, `session`, `otp_request`, `sign_in_log`), 29 shop tables with RLS policy `shop_only`.
- `jewel_app` owns no table and cannot bypass RLS. `jewel_owner` runs Flyway. Roles are created by the test setup (and by infrastructure in production); the migration only grants.
- SQL is hand-written with `JdbcClient`; no ORM.
- Commit messages end with the line `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>`.
- Where the LLD and SRS differ, the SRS wins; where the LLD is silent, follow the SRS and record the choice in the task's commit message.

## Review Focus

Failure modes the spec implies but the main tests would not catch. Each has a test in the task named.

1. Net weight zero or negative, or stone weight above gross, must be refused with `WEIGHT_INVALID` (Task 2).
2. A discount larger than the sum it applies to must be refused with `DISCOUNT_TOO_HIGH`, not produce a negative subtotal (Task 2).
3. Values exactly on a half-paisa or half-rupee boundary must round up, never to even (Tasks 2, 3).
4. A tenant set for one transaction must not leak to the next transaction that reuses the same pooled connection (Task 8).
5. A new financial year must restart its own counter at 1 without touching the old year (Task 9).

---

### Task 1: Project scaffold, JDK 25, test database harness

**Files:**
- Create: `.gitignore`, `server/pom.xml`, `server/mvnw`, `server/mvnw.cmd`, `server/.mvn/wrapper/maven-wrapper.properties`
- Create: `server/src/main/java/app/jewel/Application.java`
- Create: `server/src/test/java/app/jewel/testsupport/TestDb.java`
- Create: `server/src/main/resources/db/migration/V1__schema.sql` (empty placeholder comment only)
- Test: `server/src/test/java/app/jewel/testsupport/TestDbSmokeTest.java`

**Interfaces:**
- Produces: `TestDb` (JUnit-independent singleton): `static TestDb get()`; `DataSource owner()`; `DataSource app()`; `void resetData()` truncates all tables as owner; `void migrate()` runs Flyway as `jewel_owner` once per JVM.

- [ ] **Step 1: Environment.** Run `git init` in `d:\Apps\JewelleryShop`. Install Temurin JDK 25 by zip into `C:\Users\rajun\jdk\jdk-25` (no admin rights). Write `C:\Users\rajun\.m2\toolchains.xml` declaring that JDK as `jdk` version 25. Confirm `docker info` works.
- [ ] **Step 2:** Create `server/pom.xml` (group `app.jewel`, artifact `jewel-server`): Spring Boot parent 4.x, `maven-toolchains-plugin` (`select` goal, jdk 25), `maven-compiler-plugin` `release` 25, surefire/failsafe using the same toolchain. Dependencies: Boot JDBC starter, Boot Flyway starter, `flyway-database-postgresql`, PostgreSQL driver, `spring-modulith-starter-core`; test scope: JUnit 5, AssertJ, `spring-modulith-starter-test`, Testcontainers PostgreSQL and JUnit modules (artifact names per Testcontainers 2; confirm on Maven Central). Generate the wrapper with `mvn wrapper:wrapper` using any temporary Maven, or download the wrapper jar-less scripts.
- [ ] **Step 3:** Create `Application` (`@SpringBootApplication`, `main`) in `app.jewel`.
- [ ] **Step 4: Write the failing test** `TestDbSmokeTest.connectsAsBothRoles`: `TestDb.get().migrate()`, then asserts `select current_user` is `jewel_owner` on `owner()` and `jewel_app` on `app()`, and `select rolbypassrls, rolsuper from pg_roles where rolname='jewel_app'` is `false,false`.
- [ ] **Step 5:** Run `./mvnw -q test -Dtest=TestDbSmokeTest`. Expected: FAIL (TestDb missing).
- [ ] **Step 6: Implement `TestDb`.** Static `PostgreSQLContainer("postgres:18")` started once. As the container superuser, create roles `jewel_owner` (LOGIN, CREATEDB not needed) and `jewel_app` (LOGIN, NOSUPERUSER, NOBYPASSRLS) and make `jewel_owner` own the database's `public` schema. `migrate()` runs `Flyway.configure().dataSource(owner)` on `classpath:db/migration`. `resetData()` truncates every table in `public` with `CASCADE`, as owner.
- [ ] **Step 7:** Run the test. Expected: PASS. Run `./mvnw -q verify`. Expected: BUILD SUCCESS.
- [ ] **Step 8: Commit** `chore: scaffold Maven server project and test database harness`.

---

### Task 2: Pricing, one item

**Files:**
- Create: `server/src/main/java/app/jewel/pricing/` with `Pricing.java`, `ItemInput.java`, `ItemResult.java`, `Wastage.java`, `Discount.java`, `TaxRates.java`, `TaxGroup.java`, `PricingException.java`
- Test: `server/src/test/java/app/jewel/pricing/PricingItemTest.java`

**Interfaces:**
- Produces (all in `app.jewel.pricing`, all records except `Pricing`):
  - `Wastage(Kind kind, BigDecimal value)`, `Kind {PERCENT, GRAMS}`
  - `Discount(Kind kind, BigDecimal value)`, `Kind {NONE, AMOUNT, PERCENT}`; `Discount.none()`
  - `TaxRates(BigDecimal metal, BigDecimal making, BigDecimal stone, BigDecimal hallmark, BigDecimal other)`; `TaxRates.uniform(BigDecimal)`; `TaxRates.NONE`
  - `ItemInput(BigDecimal grossWeight, BigDecimal stoneWeight, BigDecimal otherWeight, Wastage wastage, BigDecimal rate, BigDecimal makingRate, BigDecimal minMaking, BigDecimal stoneValue, BigDecimal hallmarkCharge, BigDecimal otherCharge, Discount discount, TaxRates tax)`
  - `TaxGroup(BigDecimal rate, BigDecimal taxable, BigDecimal cgst, BigDecimal sgst)`
  - `ItemResult(BigDecimal netWeight, BigDecimal wastageWeight, BigDecimal metalValue, BigDecimal wastageValue, BigDecimal makingCharge, boolean minimumUsed, BigDecimal stoneValue, BigDecimal discount, BigDecimal subtotal, List<TaxGroup> taxGroups, BigDecimal cgst, BigDecimal sgst, BigDecimal total)`
  - `PricingException(String code)` (unchecked; `code()` returns e.g. `WEIGHT_INVALID`)
  - `static ItemResult Pricing.priceItem(ItemInput in)`

- [ ] **Step 1: Write failing tests** in `PricingItemTest`, building inputs with `new BigDecimal("…")`:
  - `p1_estimate`: gross 10.500, stone 0.500, other 0, 8% wastage, rate 10000.00, making 500.00, min 0, stones 2000.00, no hallmark/other/discount, `TaxRates.uniform(3)` → net 10.000, wastage 0.800, metal 100000.00, wastageValue 8000.00, making 5400.00, subtotal 115400.00, cgst 1731.00, sgst 1731.00, total 118862.00.
  - `p2_finalBill`: gross 10.900 → net 10.400, wastage 0.832, metal 104000.00, wastageValue 8320.00, making 5616.00, subtotal 119936.00, cgst 1799.04, sgst 1799.04, total 123534.08, one tax group.
  - `p4_minimumMaking`: gross 1.000, 8%, making 500.00, min 800.00 → making 800.00, `minimumUsed` true.
  - `p5_noGst`: P2 with `TaxRates.NONE` → cgst 0.00, sgst 0.00, total 119936.00.
  - `p6_fixedWastagePercentDiscount`: gross 4.200, stone 0.200, fixed wastage 0.300 g, rate 8182.00, making 600.00, stones 3500.00, other 53.00, 2.5% discount, GST 3% → discount 1032.89, subtotal 40282.71, total 41491.19.
  - `halfUpAtBoundary` (Review Focus 3): net 0.001, rate 5.00, nothing else → metalValue 0.01.
  - `rejectsBadWeights` (Review Focus 1): stone greater than gross, and net exactly 0.000, each throw `PricingException` with code `WEIGHT_INVALID`.
  - `rejectsOversizedDiscount` (Review Focus 2): AMOUNT discount above the sum of metal, wastage, making, stone, hallmark and other → `DISCOUNT_TOO_HIGH`.
- [ ] **Step 2:** Run `./mvnw -q test -Dtest=PricingItemTest`. Expected: FAIL (classes missing).
- [ ] **Step 3: Implement** the records and `Pricing.priceItem` following LLD 6.1 steps 1 to 10 exactly (steps in order, `round3`/`round2` HALF_UP). Discount base is steps 3 to 6 (metal, wastage value, making, stone, hallmark, other). In this task all tax uses a single group at `tax.metal()` when all five component rates are equal; mixed rates are Task 3, so for now throw `UnsupportedOperationException` if they differ.
- [ ] **Step 4:** Run the tests. Expected: all PASS.
- [ ] **Step 5: Commit** `feat(pricing): price one item (LLD 6.1, P1 P2 P4 P5 P6)`.

---

### Task 3: Pricing, mixed GST groups and invoice totals

**Files:**
- Modify: `server/src/main/java/app/jewel/pricing/Pricing.java`
- Create: `server/src/main/java/app/jewel/pricing/InvoiceTotals.java`
- Test: `server/src/test/java/app/jewel/pricing/PricingInvoiceTest.java`

**Interfaces:**
- Consumes: `Pricing.priceItem`, `ItemResult`, `TaxRates` (Task 2).
- Produces: `InvoiceTotals(BigDecimal taxable, BigDecimal cgst, BigDecimal sgst, BigDecimal roundOff, BigDecimal total)`; `static InvoiceTotals Pricing.invoiceTotals(List<ItemResult> items)`.
- Changes: `priceItem` now handles components with different GST rates.

- [ ] **Step 1: Write failing tests** in `PricingInvoiceTest`:
  - `p7_mixedGroups`: P2 input plus hallmark 53.00 and AMOUNT discount 1000.00, rates metal 3, stone 3, making 5, hallmark 18, other 0 → subtotal 118989.00, `taxGroups` size 3, group taxables sum to 118989.00, total 122677.94.
  - `p2_invoiceRounding`: `invoiceTotals(List.of(p2))` → taxable 119936.00, cgst 1799.04, sgst 1799.04, roundOff −0.08, total 123534.00.
  - `twoItemsRoundOnce`: two P2 items → roundOff −0.16, total 247068.00 (rounding happens on the sum, not per item).
  - `roundOffHalfUp` (Review Focus 3): a sum of 100.50 before rounding gives total 101.00, roundOff +0.50.
- [ ] **Step 2:** Run `./mvnw -q test -Dtest=PricingInvoiceTest`. Expected: FAIL.
- [ ] **Step 3: Implement** grouping per LLD 6.1 "Different GST rates": group components by rate; share the discount across groups in proportion to group value; the group with the lowest rate takes any leftover paisa; CGST and SGST each `round2(taxable × rate ÷ 200)` per group. Implement `invoiceTotals` as sum of item subtotals, cgst, sgst; total = nearest rupee HALF_UP; roundOff = total − exact sum.
- [ ] **Step 4:** Run `./mvnw -q test`. Expected: PASS, including Task 2 tests.
- [ ] **Step 5: Commit** `feat(pricing): mixed GST groups and invoice round-off (P7)`.

---

### Task 4: Pricing, old gold, GST-inclusive split, repair

**Files:**
- Modify: `server/src/main/java/app/jewel/pricing/Pricing.java`
- Create: `OldGoldResult.java`, `InclusiveSplit.java`, `RepairInput.java`, `RepairResult.java` in `app.jewel.pricing`
- Test: `server/src/test/java/app/jewel/pricing/PricingOtherTest.java`

**Interfaces:**
- Produces:
  - `OldGoldResult(BigDecimal netWeight, BigDecimal payableWeight, BigDecimal value)`; `static OldGoldResult Pricing.priceOldGold(BigDecimal gross, BigDecimal deduction, BigDecimal lossPercent, BigDecimal rate)`
  - `InclusiveSplit(BigDecimal taxable, BigDecimal cgst, BigDecimal sgst)`; `static InclusiveSplit Pricing.splitInclusive(BigDecimal amount, BigDecimal gstRate)`
  - `RepairInput(BigDecimal intakeWeight, BigDecimal labourFixed /*nullable*/, BigDecimal labourPerGram /*nullable*/, BigDecimal addedGoldWeight, BigDecimal goldRate, BigDecimal parts, BigDecimal other, Discount discount, BigDecimal gstLabour, BigDecimal gstMetal, BigDecimal gstParts, BigDecimal gstOther)`
  - `RepairResult(BigDecimal labour, BigDecimal goldValue, BigDecimal parts, BigDecimal other, BigDecimal discount, BigDecimal subtotal, List<TaxGroup> taxGroups, BigDecimal cgst, BigDecimal sgst, BigDecimal total, BigDecimal roundedTotal)`; `static RepairResult Pricing.priceRepair(RepairInput in)`

- [ ] **Step 1: Write failing tests** in `PricingOtherTest`:
  - `p3_oldGold`: gross 5.200, deduction 0.200, loss 4, rate 10000.00 → net 5.000, payable 4.800, value 48000.00.
  - `p8_inclusiveSplit`: `splitInclusive(10000.00, 3)` → taxable 9708.74, cgst 145.63, sgst 145.63.
  - `p9_repair`: labour fixed 650.00, added gold 0.250 g at 10300.00, GST 5% on all → subtotal 3225.00, `roundedTotal` 3386.00.
  - `repairLabourPerGram`: intake 4.000 g, labour per gram 100.00, no fixed → labour 400.00.
- [ ] **Step 2:** Run `./mvnw -q test -Dtest=PricingOtherTest`. Expected: FAIL.
- [ ] **Step 3: Implement** per LLD 6.2 (old gold: payable = `round3(net × (100 − loss) ÷ 100)`, value = `round2(payable × rate)`; inclusive: cgst = sgst = `round2(amount × gst ÷ (2 × (100 + gst)))`, taxable = amount − cgst − sgst; repair: labour fixed or `round2(intake × per gram)`, gold `round2(added × rate)`, then the same grouping as Task 3). Reuse the grouping helper from Task 3; do not copy it.
- [ ] **Step 4:** Run `./mvnw -q test`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(pricing): old gold, inclusive split, repair (P3 P8 P9)`.

---

### Task 5: Schema, all 38 tables and the balance view

**Files:**
- Modify: `server/src/main/resources/db/migration/V1__schema.sql`
- Test: `server/src/test/java/app/jewel/db/SchemaStructureTest.java`

**Interfaces:**
- Consumes: `TestDb` (Task 1).
- Produces: schema as in LLD Appendix A, plus function `current_tenant()` returning `nullif(current_setting('app.tenant_id', true), '')::uuid`, and view `job_balance(tenant_id, job_id, bill_total, credit_notes, retained_amount, net_payments, due)` implementing LLD 6.2 "Balance due" (invoice total, or `estimate_total` when there is no ISSUED invoice; minus credit notes; plus `retained_amount`; minus (receipts + reversals of refunds − refunds − reversals of receipts) using `payment.direction`).

- [ ] **Step 1: Write failing tests** in `SchemaStructureTest` (run against `TestDb.get().migrate()`):
  - `thirtyEightTables`: `information_schema.tables` in `public` has exactly 38 base tables plus view `job_balance`.
  - `noFloatingPoint`: no column in `public` has data type `real` or `double precision`.
  - `moneyWeightRateTypes`: spot-check `payment.amount` is `numeric(14,2)`, `price_calculation.net_weight` is `numeric(12,3)`, `daily_rate.rate` is `numeric(14,2)`, `shop_settings.cash_limit` is `numeric(14,2)`.
  - `shopTablesHaveCompositeKey`: every one of the 29 shop tables has `tenant_id` as the first column of its primary key (the single-column exception is `shop_settings`, whose key is `tenant_id` alone).
  - `everyLinkIncludesTenant`: every foreign key between two shop tables includes `tenant_id` in its column list.
- [ ] **Step 2:** Run `./mvnw -q test -Dtest=SchemaStructureTest`. Expected: FAIL.
- [ ] **Step 3: Write `V1__schema.sql`** from LLD Appendix A, in this order: platform tables (plan, tenant, subscription, app_user, device, session, otp_request, sign_in_log, platform_audit), then setup (membership, shop_settings, carat, category, tax_rule, daily_rate, number_series), work (customer, job, price_calculation, stone_line, order_item, estimate_version, repair, repair_material, sale_item, assignment, progress_event, delivery), money (invoice, invoice_line, credit_note, credit_note_line, payment, old_gold), support (attachment, issued_document, audit_log, request_key). Use the column types, defaults and "Optional" rules in the appendix; statuses and other text choices as CHECK constraints; `version int default 0` where listed. Resolve the one gap in the appendix: `payment.direction` is documented as "-1. +1 …" — define it `smallint CHECK (direction IN (-1, 1))`. `request_key` primary key is `(tenant_id, member_id, key)`.
- [ ] **Step 4:** Run the test. Expected: PASS.
- [ ] **Step 5: Commit** `feat(db): V1 schema with 38 tables and job_balance view`.

---

### Task 6: Shop separation (RLS), roles and grants

**Files:**
- Modify: `server/src/main/resources/db/migration/V1__schema.sql` (append)
- Create: `server/src/test/resources/expected-grants.csv`
- Test: `server/src/test/java/app/jewel/db/ShopSeparationTest.java`, `server/src/test/java/app/jewel/db/GrantsTest.java`

**Interfaces:**
- Consumes: schema (Task 5), `TestDb`.
- Produces: RLS enabled and forced on the 29 shop tables with policy `shop_only` (`USING` and `WITH CHECK` on `tenant_id = current_tenant()`); extra `SELECT` policy `own_memberships` on `membership` allowing `app_user_id = nullif(current_setting('app.user_id', true), '')::uuid`; grants to `jewel_app` exactly as LLD 3.3.

- [ ] **Step 1: Write failing tests.**
  - `ShopSeparationTest.otherShopSeesNothing` (AC-01 at database level): for every one of the 29 shop tables, as owner insert one valid row for tenant A (use a helper that fills required columns), then as `jewel_app` with `app.tenant_id` = tenant B `select count(*)` is 0 and an `update`/`delete` affects 0 rows; with tenant A it is 1.
  - `unsetTenantSeesNothing`: with no `app.tenant_id` set, every shop table returns 0 rows.
  - `writeForOtherTenantRefused`: as tenant B, inserting a row carrying tenant A's `tenant_id` fails.
  - `crossShopLinkRefused`: a `job` in tenant B pointing at tenant A's customer id fails on the composite foreign key even when run as owner.
  - `ownMembershipsVisible`: with only `app.user_id` set, `membership` rows for that user are readable; others are not.
  - `GrantsTest.grantsMatchLld`: read `expected-grants.csv` (`table,privileges` for `jewel_app`, derived from LLD 3.3: add-only tables `INSERT,SELECT`; `invoice` `INSERT,SELECT` plus `UPDATE` on only the columns `status, cancelled_at, cancelled_by, cancel_reason`; delete on `otp_request, session, sign_in_log, request_key, attachment`; all other tables `SELECT,INSERT,UPDATE`) and compare with `information_schema.table_privileges` and `column_privileges`. Fails on any extra or missing privilege.
  - `GrantsTest.appRoleOwnsNothing`: `pg_tables.tableowner` is `jewel_owner` for every table; `jewel_app` has `rolbypassrls = false`.
  - `GrantsTest.paymentCannotBeChanged`: as `jewel_app`, `update payment` and `delete from payment` throw a permission error.
- [ ] **Step 2:** Run both test classes. Expected: FAIL.
- [ ] **Step 3: Implement** the RLS policies, `FORCE ROW LEVEL SECURITY`, grants and `ALTER DEFAULT PRIVILEGES` for `jewel_app` in the migration. Revoke everything from `PUBLIC` first.
- [ ] **Step 4:** Run `./mvnw -q test`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(db): row level security, roles and grants (LLD 3.2, 3.3)`.

---

### Task 7: Database rules, frozen bill, one active bill, weight reason, balance

**Files:**
- Modify: `server/src/main/resources/db/migration/V1__schema.sql` (append)
- Test: `server/src/test/java/app/jewel/db/BillRulesTest.java`, `server/src/test/java/app/jewel/db/BalanceViewTest.java`

**Interfaces:**
- Consumes: schema, RLS, `TestDb`, a test helper `Fixtures` (create in `server/src/test/java/app/jewel/testsupport/Fixtures.java`): `UUID tenant()`, `UUID member(UUID tenant, String role)`, `UUID customer(UUID tenant)`, `UUID job(UUID tenant, UUID customer, String type)`, `UUID invoice(UUID tenant, UUID job, String number, BigDecimal total)`, `void payment(UUID tenant, UUID job, String kind, BigDecimal amount)` — all insert as owner with valid minimal rows.
- Produces: partial unique index "one ISSUED invoice per job"; trigger `invoice_frozen` rejecting any update that changes a column outside `status, cancelled_at, cancelled_by, cancel_reason`; `repair` CHECK that `weight_reason` is not null when `final_weight` is set and differs from `intake_weight`; unique `(tenant_id, number)` on `job` and `payment`.

- [ ] **Step 1: Write failing tests.**
  - `BillRulesTest.secondActiveInvoiceRefused`; `replacementAfterCancelAllowed` (set the first to CANCELLED, then a second ISSUED one succeeds).
  - `issuedInvoiceAmountsFrozen`: as owner, `update invoice set total = …` fails; setting `status='CANCELLED'`, `cancelled_at`, `cancel_reason` succeeds.
  - `repairWeightReasonRequired`: final weight different from intake without reason fails; equal weights without reason succeeds (FR-REP-08, AC-23 data rule).
  - `duplicateNumbersRefused` for job number and payment number within a tenant, allowed across tenants.
  - `BalanceViewTest.returnExampleEndsAtZero` (AC-10): invoice 100000.00, one RECEIPT 100000.00, credit note 10000.00, balance is −10000.00; add REFUND 10000.00 → balance 0.00.
  - `BalanceViewTest.finalBillExample` (AC-05 balance): invoice 123534.00, receipts 20000.00 cash and 48000.00 old gold → due 55534.00.
  - `BalanceViewTest.retainedAdvanceCounts`: cancelled job with `retained_amount` 5000.00 and receipts 5000.00, estimate 0 → due 0.00 (LLD 6.2 note).
- [ ] **Step 2:** Run `./mvnw -q test -Dtest='BillRulesTest,BalanceViewTest'`. Expected: FAIL.
- [ ] **Step 3: Implement** the index, trigger function and CHECKs in the migration; fix `job_balance` if the balance tests show it is wrong.
- [ ] **Step 4:** Run `./mvnw -q test`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(db): frozen invoices, one active bill, weight reason, balance checks`.

---

### Task 8: Tenant transaction wrapper

**Files:**
- Create: `server/src/main/java/app/jewel/shared/tenant/TenantTx.java`
- Test: `server/src/test/java/app/jewel/shared/tenant/TenantTxTest.java`

**Interfaces:**
- Produces: `public final class TenantTx` with constructor `TenantTx(DataSource appDataSource)`; `<T> T run(UUID tenantId, Function<JdbcClient, T> work)`; `void runVoid(UUID tenantId, Consumer<JdbcClient> work)`. Starts one transaction, runs `select set_config('app.tenant_id', :id, true)` first, commits on return, rolls back on exception.

- [ ] **Step 1: Write failing tests** in `TenantTxTest`, using `TestDb.get().app()` built into a pool of one connection (`SingleConnectionDataSource`, suppress close) to force reuse:
  - `onlyOwnTenantRowsVisible`: owner inserts a customer for tenant A and for B; `run(A, …)` counts 1 row; `run(B, …)` counts 1 row.
  - `tenantDoesNotLeak` (Review Focus 4): after `run(A, …)` completes, a plain `select current_setting('app.tenant_id', true)` on the same connection is empty or null, and a plain `select count(*) from customer` returns 0.
  - `rollbackOnError`: an insert inside `run` followed by a thrown exception leaves nothing behind.
  - `writesRefusedForAnotherTenant`: inside `run(A, …)`, inserting a customer carrying tenant B's id throws.
- [ ] **Step 2:** Run `./mvnw -q test -Dtest=TenantTxTest`. Expected: FAIL.
- [ ] **Step 3: Implement** with `DataSourceTransactionManager` and `TransactionTemplate`; `JdbcClient.create(dataSource)` participates through the same manager (use `TransactionAwareDataSourceProxy`).
- [ ] **Step 4:** Run `./mvnw -q test`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(shared): tenant transaction wrapper`.

---

### Task 9: Bill-number allocator

**Files:**
- Create: `server/src/main/java/app/jewel/billing/Numbering.java`, `server/src/main/java/app/jewel/billing/DocType.java`
- Test: `server/src/test/java/app/jewel/billing/NumberingTest.java`

**Interfaces:**
- Consumes: `TenantTx` (Task 8).
- Produces: `enum DocType { ORDER, REPAIR, SALE, INVOICE, CREDIT_NOTE, RECEIPT, REFUND }`; `final class Numbering` with `long next(JdbcClient tx, UUID tenantId, DocType type, String period)` — must be called inside a `TenantTx.run`; uses the upsert from LLD 5.1 (`INSERT … ON CONFLICT (tenant_id, doc_type, period) DO UPDATE SET last_no = number_series.last_no + 1 RETURNING last_no`); `static String financialYear(LocalDate d)` returns `26-27` style (April to March).

- [ ] **Step 1: Write failing tests** in `NumberingTest`:
  - `firstNumberIsOne`, `secondIsTwo`.
  - `financialYearBoundaries`: 2027-03-31 gives `26-27`; 2027-04-01 gives `27-28`.
  - `newYearRestarts` (Review Focus 5): after 5 numbers in `26-27`, the first in `27-28` is 1 and `26-27` still continues at 6.
  - `twoShopsIndependent`: tenant A and B each get 1.
  - `concurrentNoGapNoRepeat` (AC-12): 40 threads each run `TenantTx.run` for one tenant, take a number, and 10 of them (fixed set) throw before returning; the numbers returned by the 30 successful ones, sorted, are exactly 1 to 30, and `number_series.last_no` is 30.
- [ ] **Step 2:** Run `./mvnw -q test -Dtest=NumberingTest`. Expected: FAIL.
- [ ] **Step 3: Implement** per LLD 5.1. The caller's transaction holds the row lock until commit; add no extra locking.
- [ ] **Step 4:** Run `./mvnw -q test`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(billing): locked-counter number allocator (AC-12)`.

---

### Task 10: Request keys

**Files:**
- Create: `server/src/main/java/app/jewel/shared/idempotency/RequestKeys.java`, `KeyReusedException.java`
- Test: `server/src/test/java/app/jewel/shared/idempotency/RequestKeysTest.java`

**Interfaces:**
- Consumes: `TenantTx`, `Fixtures.member`.
- Produces: `sealed interface Begin permits Fresh, Replay`; `record Fresh() implements Begin`; `record Replay(int httpStatus, String responseJson) implements Begin`; `final class RequestKeys` with `Begin begin(JdbcClient tx, UUID tenantId, UUID memberId, UUID key, String route, byte[] bodyHash)` and `void complete(JdbcClient tx, UUID tenantId, UUID memberId, UUID key, int httpStatus, String responseJson)`; `KeyReusedException` (unchecked, code `KEY_REUSED`).

- [ ] **Step 1: Write failing tests** in `RequestKeysTest`:
  - `freshThenReplay`: begin returns `Fresh`; complete with status 201 and `{"id":"x"}`; a later begin with the same key, route and body hash returns `Replay(201, "{\"id\":\"x\"}")`.
  - `sameKeyDifferentBodyRefused`: second begin with another hash throws `KeyReusedException`.
  - `rollbackFreesKey`: begin in a transaction that then throws; a new begin with the same key returns `Fresh` (LLD 5.2 step 4).
  - `concurrentSameKeyRunsOnce`: two threads begin the same key at once; one gets `Fresh`, the other waits for the first to commit and then gets `Replay`; only one `request_key` row exists.
  - `keysAreShopPrivate`: the same key UUID used by a member of tenant B is `Fresh`, and tenant B cannot see tenant A's stored response.
- [ ] **Step 2:** Run `./mvnw -q test -Dtest=RequestKeysTest`. Expected: FAIL.
- [ ] **Step 3: Implement** `begin` as `INSERT … ON CONFLICT DO NOTHING`, then if no row was inserted `SELECT` the existing row, compare `body_hash`, and return `Replay` (if a response is stored) or `Fresh`. A second transaction blocks on the first's uncommitted insert, which gives the concurrency behaviour.
- [ ] **Step 4:** Run `./mvnw -q test`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(shared): request keys for repeat-safe saves (AC-14 base)`.

---

### Task 11: Module boundary checks

**Files:**
- Create: `server/src/main/java/app/jewel/pricing/package-info.java`, `billing/package-info.java`, `shared/package-info.java` (Modulith module declarations if needed)
- Create: `server/src/test/resources/module-tables.properties`
- Test: `server/src/test/java/app/jewel/ArchitectureTest.java`

**Interfaces:**
- Produces: `module-tables.properties` mapping each module to the tables it may name in SQL, from LLD 2: `billing=invoice,invoice_line,credit_note,credit_note_line,payment,old_gold,number_series`, `shared=request_key`, `pricing=` (none).

- [ ] **Step 1: Write failing tests** in `ArchitectureTest`:
  - `modulesVerify`: `ApplicationModules.of(Application.class).verify()` passes.
  - `sqlNamesOnlyOwnTables`: for each module package, read all `.java` files, take string literals, and for each of the 38 table names (read from `information_schema` via `TestDb`) found as a whole word in a literal, assert the module's property entry lists it. Include a negative self-test: a fake source string from module `pricing` that names `payment` makes the checker report a violation (test the checker function directly).
  - `pricingHasNoDatabaseDependency`: classes in `app.jewel.pricing` import nothing from `java.sql`, `javax.sql`, or `org.springframework.jdbc`.
- [ ] **Step 2:** Run `./mvnw -q test -Dtest=ArchitectureTest`. Expected: FAIL.
- [ ] **Step 3: Implement** the checker as a small test-side class (`SqlBoundaryChecker` in `src/test`), and any `package-info` the Modulith version requires.
- [ ] **Step 4:** Run `./mvnw -q test`. Expected: PASS.
- [ ] **Step 5: Commit** `test: module boundary and SQL table ownership checks`.

---

### Task 12: README and clean verification

**Files:**
- Create: `server/README.md`

- [ ] **Step 1:** Write `server/README.md`: prerequisites (JDK 25 path and `toolchains.xml` example, Docker running), the one command `./mvnw verify`, what each test group proves (copy the table from spec section 6), the versions actually used, and the list of items deferred to later sub-projects (spec section 2 "Out").
- [ ] **Step 2:** From a clean state, run `./mvnw clean verify` in `server/`. Expected: BUILD SUCCESS, with the test counts for every class named in this plan, and none skipped.
- [ ] **Step 3:** Check each row of spec section 6 against a passing test and write any miss as a new failing test before finishing.
- [ ] **Step 4: Commit** `docs: server README and verified foundation build`.
