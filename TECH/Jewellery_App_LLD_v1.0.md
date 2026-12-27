# Jewellery Shop App: Low-Level Design

*LLD version 1.0 \| 27 December 2026 \| Based on SRS 2.6, HLD 1.1 and ADR 1.0*

## 1. Summary

This document tells the developers exactly how to build the app: the database tables, price calculation, status steps, API calls, error codes and tests. The SRS says what the app must do, and the HLD gives the overall design. Where this document and the SRS differ, the SRS wins.

**Not yet approved.** The owner has accepted the sign-in method (ADR-12). The other 13 ADR choices are still proposals, and this design uses the recommended option for each. If AWS (ADR-01), the standby database (ADR-02) or most technical choices change, little here changes. Working without internet (ADR-03) would need a redesign of sections 5, 6 and 9.

**For the owner:** only section 14 needs your answers. It has five questions. The rest is for the developers.

| **File** | **What it is** |
|---|---|
| `V1__schema.sql` | The complete database script. It creates every table, rule and permission described here. Appendix A is generated from it. |
| `schema_test.sql` | 28 checks of the database rules, such as shop separation and frozen bills. |
| `Pricing.java` | A working version of the formulas in section 6, with 23 checks that include the examples in SRS section 5.2. The refund example in 5.3 is in the database checks. |

**What has been tested:** the script and its checks ran without errors on PostgreSQL 18.7. In a further test, 40 requests took numbers from one shop’s counter at the same moment, and 10 of them were made to fail. The 30 that were saved got numbers 1 to 30 with no gap or repeat. The rest of this design has not been built yet.

### 1.1 Versions to start with

Checked on 27 December 2026 on Maven Central and pub.dev. Use the newest fix release of each when coding starts.

| **Part** | **Version** | **Use** |
|---|---|---|
| Server | Java 25, Spring Boot 4.2.1 | Web, security, validation and JDBC |
| Module check | Spring Modulith 2.2.0 | Fails the build when a module uses another’s inner code |
| Database | PostgreSQL 18, Flyway 13 | Flyway runs the numbered scripts |
| Test tools | JUnit, Testcontainers 2 | Tests run on a real PostgreSQL 18, not a substitute |
| App | Flutter 3.50 | Android and iOS |
| App packages | flutter_riverpod 3, go_router 18, dio 5, flutter_secure_storage 11 | Screen data, page links, network calls, phone key |
| PDF maker | Gotenberg 8 (Chromium in a small service) | Runs beside each server copy. Reached only from that copy |

## 2. Server structure

![Orders, repairs and sales use the shared modules jobs, billing and pricing. Billing uses jobs. Customers, rates, setup and audit are used by all.](Jewellery_App_LLD_v1.0_images/figure-1-modules.png)

*Figure 1. Server modules and what uses what*

There is one Java package for each module, such as `app.jewel.orders`. Code directly in that package is public to other modules. Code in its `internal` package is not. The `jobs` module is new: the HLD had the job table but did not say which module owns it.

| **Module** | **Tables it owns** | **Main public functions** |
|---|---|---|
| `signin` | app_user, device, session, otp_request, sign_in_log | `requestOtp`, `verifyOtp`, `setPin`, `verifyPin`, `chooseShop`, `endSessions` |
| `platform` | tenant, plan, subscription, platform_audit | `createShop`, `renew`, `block`, `requireCanStartWork` |
| `setup` | membership, shop_settings, carat, category, tax_rule | `settings`, `categoryDefaults`, `taxRates(workType, date)` |
| `rates` | daily_rate | `today(caratId)`, `onDate(caratId, date)`, `enter` |
| `customers` | customer | `search`, `save`, `merge`, `hide`, `billCopy(customerId)` |
| `jobs` | job, price_calculation, stone_line, assignment, progress_event, delivery | `lock(jobId)`, `changeStatus`, `assign`, `addProgress`, `handOver` |
| `orders` | order_item, estimate_version | `confirm`, `complete`, `reprice`, `cancel`, `deliver` |
| `repairs` | repair, repair_material | `receive`, `setPrice`, `agree`, `done`, `weigh`, `deliver`, `returnItem` |
| `sales` | sale_item | `sell`, `correct`, `deliver` |
| `pricing` | None | `priceItem`, `priceRepair`, `priceOldGold`, `splitInclusive` |
| `billing` | invoice, invoice_line, credit_note, credit_note_line, payment, old_gold, number_series | `issue`, `cancel`, `creditNote`, `receive`, `refund`, `reverse`, `balance` |
| `documents` | attachment, issued_document | `uploadLink`, `confirmUpload`, `viewLink`, `pdf` |
| `reports` | None | Reads database views only |
| `audit` | audit_log | `record(action, entity, old, new, reason)` |

- **Billing does not call orders, repairs or sales.** It declares an interface, `BillSource`, with one function: give me the bill lines for this job. Each of the three modules implements it. This avoids two modules depending on each other.
- **Reports** read through database views that each owning module provides, named `rep_…`. They never write.
- **Tables stay private.** Spring Modulith checks Java code, but not SQL text. A second small test therefore reads the SQL in each module and fails if it names another module’s table.
- **SQL is written by hand** with Spring’s `JdbcClient` and Java records. There is no object-relational mapper such as Hibernate, so every lock and every tenant rule can be seen in the code.
- **Each layer has one job:** a controller checks the request’s format and role, a service holds the rules and the transaction, and a repository holds the SQL.

### 2.1 What happens on every request

1. Give the request a number (`X-Request-Id`). It goes into every log line and audit record.
2. Check the session token (section 4.4). Refuse with `SESSION_ENDED` if it is not valid.
3. Read the shop and role from the membership. The app cannot send either one.
4. Check the role for this call (section 8).
5. Start a transaction. The transaction manager at once runs `set_config('app.tenant_id', …, true)`, which lasts only until the transaction ends.
6. For calls that create or change jobs or money, check the request key (section 5.2).
7. Run the service. Any error undoes everything in the transaction.
8. After saving, start slow work such as SMS. PDFs are made only when someone asks for one.

**Two exceptions:** a wrong OTP and a wrong PIN must be counted even though the request fails. Those counters are saved in their own transaction.

## 3. Database

![Job links to customer and to order item, repair, sale item, progress, assignment, attachment and delivery. Items link to price calculations. Invoice lines, credit notes, payments and old gold are shown.](Jewellery_App_LLD_v1.0_images/figure-2-tables.png)

*Figure 2. Main shop tables and their links*

There are 38 tables. Appendix A lists every column. The HLD listed 35. Three small ones are new: `tax_rule` (GST rate for each part of the price), `repair_material` (gold and stones added or removed) and `platform_audit` (what the platform administrator changed).

### 3.1 Rules for every table

- **IDs** are UUID version 7, made by the server. They sort by time and cannot be guessed from another ID.
- **Shop key:** the primary key of a shop table is `(tenant_id, id)`, and every link includes `tenant_id`. The database therefore refuses a link to another shop’s record.
- **Times** are stored with time zone. A business day is a separate date, worked out in the shop’s time zone. Financial years run from 1 April, written as `26-27`.
- **Text choices** such as statuses are checked by the database, not only by the server.
- **Two people editing:** rows that can change have a `version`. The app sends back the version it read. If it no longer matches, the server answers `VERSION_CHANGED`.

### 3.2 Shop separation

```sql
CREATE POLICY shop_only ON invoice
  USING      (tenant_id = current_tenant())
  WITH CHECK (tenant_id = current_tenant());
-- current_tenant() reads app.tenant_id. When it is not set, the result is empty and no row matches.
```

- The same rule is on all 29 shop tables. The person choosing a shop at sign-in can also read their own memberships.
- Nine tables have no such rule: `tenant`, `plan`, `subscription`, `platform_audit`, `app_user`, `device`, `session`, `otp_request` and `sign_in_log`. Only the sign-in and platform modules use them, and they hold no customers, jobs or bills.
- The server signs in as `jewel_app`, which owns no table and cannot switch the rule off. Flyway uses `jewel_owner`.
- Creating a shop and changing its owner’s number are the only platform calls that set a shop. Both use one function, `runForShop`, and a test lists who may call it.
- Search by name reads only one shop’s customers through an ordinary index, so no special search index is needed at this size.

### 3.3 What the server’s account may change

| **Permission** | **Tables** |
|---|---|
| Add only | daily_rate, tax_rule, price_calculation, stone_line, estimate_version, repair_material, progress_event, delivery, invoice_line, credit_note, credit_note_line, payment, old_gold, issued_document, audit_log, platform_audit, subscription |
| Add, and change only status and cancellation columns | invoice |
| Add and change | All other tables |
| Delete, for cleaning tasks | otp_request, session, sign_in_log, request_key, attachment (unused uploads only) |

Flyway scripts after V1 must add these permissions for each new table. A test compares the real permissions with this list.

## 4. Sign-in and access

### 4.1 First sign-in on a phone

1. `POST /auth/otp/request` saves a row and always answers the same way. If the number belongs to an active user of a shop that is not blocked, or to the platform administrator, an SMS is sent after the row is saved. The answer does not wait for the SMS, so its speed gives nothing away.
2. `POST /auth/otp/verify` adds 1 to `tries` in one statement that also checks the time limit, use and the 5-try limit. It then compares the code. If correct, it marks the OTP used and returns a setup token that works once, for 10 minutes.
3. `POST /auth/pin` with that token saves the PIN and returns the phone key and a session. If the person has one shop, it is chosen for them. Otherwise the app shows the list and calls `/auth/select-shop`.

### 4.2 Daily use and wrong PINs

- `POST /auth/pin/verify` sends the phone key and PIN. The server finds the phone by the key, adds 1 to `pin_fails` first, then compares. A correct PIN sets it back to 0. This order stops many guesses being sent at once.
- At 5 wrong PINs, the server sets `revoked_at` and answers `PIN_LOCKED`. The app deletes the phone key and starts an OTP sign-in.
- Refused as easy PINs: four equal digits, digits going up or down by one (such as 1234 or 4321), and pairs such as 1212.
- A phone not used for 30 days gets `OTP_NEEDED`.

### 4.3 How secrets are stored

| **Secret** | **Stored as** | **Kept on the phone** |
|---|---|---|
| OTP | HMAC-SHA-256 of request ID and code, with a server key | No |
| PIN | Argon2id of an HMAC of phone ID and PIN, with a server key | No |
| Phone key (32 random bytes) | SHA-256 | Android Keystore or iOS Keychain |
| Session token (32 random bytes) | SHA-256 | Memory only |

The server keys are in AWS Secrets Manager. Each stored hash carries a key number, so a key can be replaced without signing everyone out at once.

### 4.4 Checks on each request

One query joins session, phone, membership and shop. All of these must be true:

- The session has not ended, was used in the last 15 minutes and is under 12 hours old.
- The token is under 60 minutes old. The app calls `/auth/refresh` after 45 minutes to swap it.
- The phone is not revoked.
- The membership is active, still belongs to this person, and `signed_out_at` is empty or older than the phone’s last OTP.
- The shop is not blocked (HLD point H4, still a proposal).

Signing a user out sets `signed_out_at`, and deactivating sets `active` to false. Both work from the next request on every phone (AC-27) and do not affect the person’s other shops.

### 4.5 Limits

| **What** | **Limit** | **Answer** |
|---|---|---|
| OTP for one number | 1 in 30 seconds, 5 an hour | `TOO_MANY_REQUESTS` with wait time |
| OTP for one app installation | 10 an hour | Same |
| OTP for one internet address | 100 an hour. It is high because many phones on one mobile network can share an address | Same |
| OTP for the whole platform | 2,000 a day. Alarm at 1,000 | `SMS_UNAVAILABLE` |
| Any call from one session | 120 a minute | `TOO_MANY_REQUESTS` |

Limits count unregistered numbers in the same way, so they do not show who is registered. The review account (FR-SGN-12) has a fixed code kept in Secrets Manager. It works only for a shop with `is_demo` set.

## 5. Rules for saving safely

### 5.1 Order of locks

A call that changes a job or money first locks the job row (`SELECT … FOR UPDATE`), then takes a number from `number_series`. Every service uses this order, so two calls cannot wait for each other for ever. The number is taken as late as possible.

```sql
INSERT INTO number_series VALUES (:tenant, 'INVOICE', '26-27', 1)
ON CONFLICT (tenant_id, doc_type, period)
DO UPDATE SET last_no = number_series.last_no + 1
RETURNING last_no;     -- the row stays locked until the bill is saved
```

| **Document** | **Format** | **Notes** |
|---|---|---|
| Invoice | SLJ/26-27/0050 | Prefix of 1 to 3 characters, up to 6 digits: at most 16 characters |
| Credit note | SLJ/26-27/C0001 | Own series. The C keeps it different from every invoice number |
| Payment receipt, refund | RCP/26-27/0001, RFD/26-27/0001 | A reversal takes the next refund number |
| Order, repair, sale | ORD-1001, REP-1001, SAL-1001 | Starts at 1001 and does not restart each year |

### 5.2 Request keys

1. The app makes a UUID for each Save and sends it as `Idempotency-Key`. It keeps the same key until the server gives a clear answer.
2. The server adds a `request_key` row in the same transaction as the work. If another request with that key is still running, the database makes the second one wait.
3. If the row already exists, the server compares the hash of the details. The same details return the first answer. Different details return `KEY_REUSED`.
4. If the work fails, the row is undone too. The person can correct the problem and save again with the same key.

Keys are kept for 7 days. This settles the point left open in ADR-11. They hold customer details inside the saved answer, so they are protected like other shop tables.

### 5.3 The total the customer saw

Calls that fix a price send `expectedTotal`: booking, repair agreement, sale and bill. If the server’s total is different, it saves nothing and returns `TOTAL_CHANGED` with the new calculation. The app shows the new total and asks again.

## 6. Price calculation

One class does every calculation, using Java’s `BigDecimal`. Numbers arrive and leave as text. `round2` and `round3` mean 2 or 3 decimals, half up.

### 6.1 One item (orders and ready-made sales)

| **Step** | **Result** | **Rule** |
|---|---|---|
| 1 | Net weight | gross − stone − other weight. It must be above 0 |
| 2 | Wastage weight | round3(net × wastage % ÷ 100), or the fixed grams |
| 3 | Metal value | round2(net × rate) |
| 4 | Wastage value | round2(wastage weight × rate) |
| 5 | Making charge | the higher of round2((net + wastage) × making rate) and the minimum |
| 6 | Other parts | stone value (typed, or the sum of the stone list), hallmarking charge, other charges |
| 7 | Discount | fixed amount, or round2(sum of steps 3 to 6 × %). Not above that sum |
| 8 | Subtotal | sum of steps 3 to 6 − discount |
| 9 | GST | CGST = round2(subtotal × GST % ÷ 200). SGST is the same amount |
| 10 | Item total | subtotal + CGST + SGST |

- **Different GST rates:** Tax rates are settings for each part of the price (FR-PRICE-07). When all parts have the same rate, step 9 is used as written. When they differ, the parts are grouped by rate, the discount is shared between groups by value, and the group with the lowest rate takes any leftover paisa. The bill then shows one line for each rate.
- **No GST number:** All rates are treated as 0 (FR-PRICE-11).
- **Bill total:** Add the item totals and round to the nearest rupee. The difference is the round-off line. Estimates use the same rounding.

### 6.2 Other calculations

| **For** | **Rule** |
|---|---|
| Repair | labour (fixed, or round2(intake weight × rate per gram)) + round2(gold added × locked rate) + stones or parts + other charges − discount, then GST as above with the repair rates |
| Old gold | net = gross − deduction. Payable weight = round3(net × (100 − loss %) ÷ 100). Value = round2(payable weight × rate) |
| Amount that includes GST | CGST = SGST = round2(amount × GST % ÷ (2 × (100 + GST %))). Taxable value = amount − CGST − SGST. Used for a credit note amount and a repair checking charge |
| Balance due | bill total (or latest estimate) − credit notes + advance kept on cancellation − (money received − refunds). The view `job_balance` is the only place that works this out |

The “advance kept” part is not in the SRS formula. Without it, a cancelled order would show the kept advance as still owed to the customer.

### 6.3 Who can change the usual charges

- The app fills in wastage, making rate and minimum from the category. A different value needs a reason, saved with the calculation (FR-PRICE-09). The owner can always change them. Staff can only when the shop setting allows it (question L3).
- The staff discount limit applies to the total discount on one order, repair or sale, so it cannot be avoided by splitting it across items.
- The server ignores any rate sent for an order or sale. For old gold, a rate from staff is refused with `OWNER_ONLY`.

### 6.4 Test values

All of these were run with `Pricing.java`. The first five rows come from the SRS. The others are new and use invented rates.

| **Case** | **Input** | **Result** |
|---|---|---|
| P1 | 10.500 g gross, 0.500 g stone, 8% wastage, rate 10,000, making 500, stones 2,000, GST 3% | Total 1,18,862.00 |
| P2 | As P1 with 10.900 g gross | Subtotal 1,19,936.00, CGST 1,799.04, round-off −0.08, total 1,23,534.00 |
| P3 | Old gold 5.200 g, deduction 0.200 g, loss 4%, rate 10,000. Cash 20,000 on P2 | Value 48,000.00, balance 55,534.00 |
| P4 | 1.000 g ring, 8%, making 500, minimum 800 | Making 800.00 |
| P5 | P2 for a shop without a GST number | Total 1,19,936.00, no GST |
| P6 | 4.200 g gross, 0.200 g stone, fixed wastage 0.300 g, rate 8,182, making 600, stones 3,500, other 53, discount 2.5%, GST 3% | Discount 1,032.89, subtotal 40,282.71, total before rounding 41,491.19 |
| P7 | P2 plus hallmarking 53 and discount 1,000. GST 3% on metal and stones, 5% on making, 18% on hallmarking | Three tax groups, subtotal 1,18,989.00, total before rounding 1,22,677.94 |
| P8 | Credit note of 10,000.00 including 3% GST | Taxable 9,708.74, CGST 145.63, SGST 145.63 |
| P9 | Repair: labour 650, 0.250 g gold at 10,300, GST 5% | Subtotal 3,225.00, agreed price 3,386.00 |

## 7. Status steps and main operations

![Order: draft, booked, in progress, ready, delivered, or cancelled. Order item: pending, in progress, quality check, ready. Repair: received, in progress, ready, delivered, or cancelled then returned. Sale: open, delivered or cancelled.](Jewellery_App_LLD_v1.0_images/figure-3-states.png)

*Figure 3. Allowed status steps*

Each job type has one table of allowed steps in the code. Any other step returns `STEP_NOT_ALLOWED`. Every step also adds a `progress_event`.

### 7.1 Orders

| **Operation** | **Checked first** | **Saved together** |
|---|---|---|
| Book (`confirm`) | DRAFT. Shop not expired. Today’s rate exists for each carat. Expected total matches | Order number, locked rate and time on each item, new estimate version if changed, status BOOKED |
| Add item | BOOKED, IN_PROGRESS or READY, with no active bill | Item with today’s rate. A READY order goes back to IN_PROGRESS |
| Progress | Owner, staff or assigned goldsmith | Event, photos and item status. First item started moves the order to IN_PROGRESS |
| Fail quality check | Item is in QUALITY_CHECK. Owner or staff. Note required | Item back to IN_PROGRESS |
| Complete item | Item is in QUALITY_CHECK (or READY, to correct it), with no active bill | Actual weights, final calculation at the locked rate, item READY. The order becomes READY after its last item |
| Reprice | Owner. Reason. No active bill | New locked rate, new estimate version, audit with old and new rate |
| Cancel item | Reason. It is not the last active item (`LAST_ITEM`: cancel the order instead) | Item CANCELLED, new order total |
| Cancel order | Before delivery, with no active bill. Owner if money was received. `refundAmount` + `keepAmount` = net payments | Refund rows, amount kept, estimate 0, status CANCELLED |
| Deliver | READY, active bill, balance settled or owner approves credit | Delivery row, status DELIVERED |

### 7.2 Repairs

| **Operation** | **Checked first** | **Saved together** |
|---|---|---|
| Receive | Shop not expired. Intake photo uploaded | Job, repair, number. If agreed at the counter, also price, agreement and IN_PROGRESS |
| Set price | No active bill. After work starts, a reason | New calculation. The old agreement no longer counts |
| Agree | A price exists. If gold is added at the first agreement, today’s rate exists | Agreement, locked rate on the first agreement only, IN_PROGRESS if it was RECEIVED |
| Mark done | IN_PROGRESS and the current price is agreed. Owner, staff or assigned goldsmith | Done time, READY |
| Weigh | READY, or IN_PROGRESS by owner or staff (marks it done as well). Reason if different from intake | Final weight and reason |
| Send back | READY. Note required | IN_PROGRESS. Final weight and done time are cleared |
| Deliver | READY, final weight entered, current price agreed, balance settled or credit approved | Payments, bill (if there is a charge), delivery, DELIVERED |
| Refuse or stop | RECEIVED, IN_PROGRESS or READY. Reason. Checking charge, if agreed | CANCELLED. The estimate becomes the checking charge, or 0 |
| Return | CANCELLED. Return weight, and a reason if different. Owner if a refund is due | Payment or refund, bill for any checking charge, delivery row, RETURNED |

**READY and the final weight:** SRS section 3.2 enters the weight while the repair is READY, but AC-23 says a repair cannot be marked READY without a weight reason. This design follows section 3.2. The screen shows “Ready, weight needed”, and the repair cannot be delivered until the weight, and any reason, is saved.

### 7.3 Ready-made sales

`POST /sales` does the whole counter sale in one transaction: it takes the day’s rate, calculates, issues the bill, records payments and, if asked, hands over. If the balance is not settled, the sale stays OPEN with its bill, and later payments and handover use the shared calls. To correct a cancelled bill, `PATCH /sales/{id}` changes the items. The rate from the time of sale is kept.

### 7.4 Bills and credit notes

1. Lock the job. Refuse if it has an active bill, or if an item is not ready.
2. Get the lines from the job’s module. Recalculate them with the GST rates for the bill date and compare with `expectedTotal`.
3. Copy the shop, customer and item details. Later changes to settings do not affect the bill (AC-18).
4. Take the next number and save the bill and lines.
5. Earlier payments already belong to the job, so they count towards this bill at once.

- **Cancel:** Owner, with a reason, within `invoice_cancel_days`, and only if there is no credit note. The job keeps its status and its payments. Items can then be corrected and a new bill issued.
- **Credit note:** The owner chooses lines and an amount for each, including GST. A line cannot be reduced below zero. When a whole line is returned, its exact figures are copied. When the last part of the bill is credited, the bill’s round-off is reversed too, so the bill ends at exactly 0.
- **Correction after the time limit:** A credit note of type CORRECTION removes the whole bill and sets it to CREDITED. The job can then get a corrected bill. This is a small addition to the HLD, which allowed a replacement only after cancellation.

### 7.5 Payments, refunds and reversals

- **Receive:** Refused with `STEP_NOT_ALLOWED` on a draft, cancelled or returned job, except a checking charge. An amount above the balance is allowed only for old gold and advances. For other methods after billing, the app is told `MORE_THAN_DUE`.
- **Refund:** Owner and reason. The amount cannot be more than the customer is owed, or more than was received. One refund row is added for each original payment used, newest payment first. Order cancellation uses the amount the owner decided.
- **Reversal:** Owner and reason. It cancels one entry in full, once. A payment that has a refund cannot be reversed until that refund is reversed.
- **Cash limit:** Add the new cash to the customer’s cash for that day and, separately, to the job’s cash. If either total reaches the limit, answer `CASH_LIMIT`. When the shop chose “warn”, the app can send the request again with `acknowledge: ["CASH_LIMIT"]`.
- **PAN:** When a bill or a customer’s cash reaches the PAN limit and no PAN is saved, answer `PAN_NEEDED`. The app sends a PAN, or acknowledges that Form 97 was completed on paper. The CA must confirm these limits.
- **Credit:** Only the owner can approve a delivery with a balance due. The amount and the owner’s name are saved in `delivery`.

### 7.6 Expired and blocked shops

`requireCanStartWork` compares today with the latest `ends_on`. It is called only when an order is created or booked, a repair is received or a sale is made. All other calls still work for an expired shop (AC-15).

## 8. API details

Paths start with /api/v1. The OpenAPI file will be written from these tables before coding starts. “Who” uses O for owner, S for staff, G for the assigned goldsmith, P for platform administrator, and S\* for staff if the owner allows it. **Bold K** means the call needs an `Idempotency-Key`.

### 8.1 Common rules

- **Numbers** are text: `"118862.00"` for money, `"10.500"` for grams. Dates are `2026-12-27`. Times include the zone.
- **Lists** take `limit` (default 30, at most 100) and `cursor`, and return `items` and `nextCursor`. A cursor holds the last row’s time and ID, so new rows do not shift the pages.
- **Changes** to an existing record send `version`. The answer contains the new one.
- **Another shop’s ID** gives `NOT_FOUND`, the same as an ID that does not exist.
- **Goldsmith answers** are separate Java records without price, rate, total or customer contact fields. The goldsmith sees the job number, item, weights, notes, photos and promised date.

Every error has the same form. The app looks up `code` in its Kannada and English word lists.

```text
HTTP 409   Content-Type: application/problem+json
{ "code": "RATE_MISSING",
  "status": 409,
  "params": { "carats": ["18K"], "date": "2026-12-27" },
  "fields": {},
  "requestId": "0198f2c4a7" }
```

### 8.2 Sign-in and the signed-in person

| **Call** | **Who** | **Main fields sent** | **Answer and special errors** |
|---|---|---|---|
| POST /auth/otp/request | Anyone | mobile, installId | `requestId`, seconds until a new OTP is allowed. Same answer for every number |
| POST /auth/otp/verify | Anyone | requestId, otp | `setupToken`. OTP_WRONG, OTP_EXPIRED |
| POST /auth/pin | Setup token or session | pin, setupToken; or currentPin, newPin | First time: `phoneKey`, `token`, shops. PIN_TOO_EASY, PIN_WRONG |
| POST /auth/pin/verify | Phone key | phoneKey, pin | `token`, shops. PIN_WRONG (tries left), PIN_LOCKED, OTP_NEEDED |
| POST /auth/refresh | Session | None | New `token` |
| POST /auth/select-shop | Session | membershipId, or platform: true | Role and allowed actions. SHOP_BLOCKED |
| POST /auth/logout | Session | removePhone | false locks the app. true also removes the PIN from this phone |
| GET /me | Session | None | Name, role, shop, allowed actions, plan end date |
| GET /app-info | Anyone | None | Lowest app version still supported |

### 8.3 Platform administrator

| **Call** | **Who** | **Main fields sent** | **Answer and special errors** |
|---|---|---|---|
| GET, POST /platform/plans; PATCH /platform/plans/{id} | P | name, monthlyPrice, active | Plan |
| GET /platform/shops | P | status, text, cursor | Shops with plan and end date. No business data |
| POST /platform/shops | P **K** | name, address, stateCode, phone, gstin, ownerName, ownerMobile, planId, startsOn, endsOn | Shop with default carats, categories and settings |
| PATCH /platform/shops/{id} | P | status with reason; or planId, startsOn, endsOn | Block, reactivate or renew |
| PATCH /platform/shops/{id}/owner | P | mobile, reason | Old number is signed out of this shop |

### 8.4 Shop setup, rates and customers

| **Call** | **Who** | **Main fields sent** | **Answer and special errors** |
|---|---|---|---|
| GET, PATCH /settings | O | Fields of `shop_settings`, version | GSTIN_FORMAT. A wrong check character or state is only a warning (`GSTIN_CHECK`) |
| GET, POST, PATCH /settings/carats, /settings/categories | O | Fields of each table | Used carats and categories are switched off, not deleted |
| GET, POST /settings/tax-rules | O | workType, component, gstRate, effectiveFrom | DATE_IN_PAST |
| GET, POST /users; PATCH /users/{id} | O | name, mobile, role, active | MOBILE_IN_USE, LAST_OWNER |
| POST /users/{id}/sign-out | O | None | Signed out of this shop on every phone |
| GET /rates; GET /rates/current | O, S | carat, from, to | Rate, or `entered: false` |
| POST /rates | O, S\* | caratId, rate, confirmBigChange | RATE_UNUSUAL when it differs by over 10% from the last rate. It can be confirmed |
| GET /customers; GET /customers/{id} | O, S | text (name, mobile or document number) | Customer and history |
| POST /customers; PATCH /customers/{id} | O, S | Fields of `customer` | Warning MOBILE_EXISTS with the matching customers |
| POST /customers/{id}/merge | O | duplicateId | Jobs move to {id}. Issued bills do not change |
| POST /customers/{id}/hide | O | reason | JOBS_OPEN when work or balances are still open |

### 8.5 Orders and goldsmith jobs

| **Call** | **Who** | **Main fields sent** | **Answer and special errors** |
|---|---|---|---|
| POST /calculations/preview | O, S | type, items as in section 8.9 | Calculation lines and total. Nothing is saved |
| GET /orders; GET /orders/{id} | O, S | status, overdue, goldsmithId, cursor | Order, items, balance, events, documents |
| POST /orders; PATCH /orders/{id} | O, S **K** | customerId, items. PATCH works on a DRAFT | Draft with estimate. PLAN_EXPIRED |
| POST /orders/{id}/confirm | O, S **K** | version, expectedTotal | RATE_MISSING, TOTAL_CHANGED, PLAN_EXPIRED |
| POST /orders/{id}/items | O, S **K** | One item | RATE_MISSING |
| PATCH /orders/{id}/items/{itemId} | O, S | designNotes, promisedOn, huid | Item. Does not change the price |
| POST …/items/{itemId}/estimates | O, S **K** | Weights and charges, reason | New version. DISCOUNT_LIMIT, OWNER_ONLY |
| POST …/items/{itemId}/assign | O, S | goldsmithId, or empty to remove | The previous goldsmith loses access at once |
| POST …/items/{itemId}/progress | O, S, G **K** | newStatus, note, attachmentIds | STEP_NOT_ALLOWED, NOTE_NEEDED |
| POST …/items/{itemId}/complete | O, S **K** | Actual weights, stones, charges, huid | Final calculation |
| POST …/items/{itemId}/reprice | O **K** | newRate, reason | New estimate version |
| POST …/items/{itemId}/cancel | O, S **K** | reason | LAST_ITEM |
| POST /orders/{id}/deliver | O, S **K** | recipient, attachmentIds, approveCredit | BALANCE_DUE, BILL_NEEDED |
| POST /orders/{id}/cancel | O, S **K** | reason, refundAmount, keepAmount, refundMethod | OWNER_ONLY when money was received |
| GET /jobs/assigned | G | status, cursor | Items and repairs without prices or contact details |

### 8.6 Repairs and sales

| **Call** | **Who** | **Main fields sent** | **Answer and special errors** |
|---|---|---|---|
| GET /repairs; GET /repairs/{id} | O, S, G | status, overdue, cursor | G gets the version without prices, only after agreement |
| POST /repairs | O, S **K** | customerId, categoryId, caratId, intakeWeight, problem, promisedOn, attachmentIds, price, agreedHow | PHOTO_NEEDED, RATE_MISSING, PLAN_EXPIRED |
| PATCH /repairs/{id} | O, S | marks, accessories, billName, promisedOn | Repair. Intake weight cannot be changed |
| POST /repairs/{id}/price | O, S **K** | labour, addedGold, parts, other, discount, reason | `needsAgreement: true` |
| POST /repairs/{id}/agree | O, S **K** | expectedTotal, how | RATE_MISSING, TOTAL_CHANGED |
| POST /repairs/{id}/assign | O, S | goldsmithId | As for order items |
| POST /repairs/{id}/progress; /done | O, S, G **K** | note, attachmentIds | AGREEMENT_NEEDED |
| POST /repairs/{id}/materials | O, S, G **K** | kind, direction, weight, pieces, reason | Material list |
| POST /repairs/{id}/weigh | O, S **K** | finalWeight, reason | WEIGHT_REASON_NEEDED with the difference |
| POST /repairs/{id}/rework | O, S **K** | note | Back to IN_PROGRESS |
| POST /repairs/{id}/deliver | O, S **K** | expectedTotal, payments, recipient, approveCredit | Bill, balance, delivery. AGREEMENT_NEEDED, WEIGHT_NEEDED, BALANCE_DUE |
| POST /repairs/{id}/cancel | O, S **K** | reason, checkingCharge | CANCELLED, waiting for return |
| POST /repairs/{id}/return | O, S **K** | returnWeight, weightReason, recipient, payments or refund | WEIGHT_REASON_NEEDED, OWNER_ONLY for a refund |
| GET /sales; GET /sales/{id} | O, S | cursor | Sale, items, balance |
| POST /sales | O, S **K** | customerId, items, expectedTotal, payments, recipient, handOver, approveCredit | Sale and bill. RATE_MISSING, TOTAL_CHANGED, PLAN_EXPIRED |
| PATCH /sales/{id} | O, S **K** | items, reason | BILL_ACTIVE if the bill is not cancelled |
| POST /sales/{id}/deliver; /cancel | O, S **K** | recipient; or reason, refundAmount, keepAmount | As for orders |

### 8.7 Bills and payments

| **Call** | **Who** | **Main fields sent** | **Answer and special errors** |
|---|---|---|---|
| GET /invoices; GET /invoices/{id} | O, S | from, to, status, text, cursor | Frozen bill, credit notes, payments |
| POST /invoices | O, S **K** | jobId, expectedTotal | Bill for an order, or a replacement for any job. BILL_ACTIVE, NOT_READY, TOTAL_CHANGED |
| POST /invoices/{id}/cancel | O **K** | reason | CANCEL_TIME_OVER, HAS_CREDIT_NOTE |
| POST /invoices/{id}/credit-notes | O **K** | kind, reason, lines (lineId, amount or full) | MORE_THAN_BILLED |
| GET /payments | O, S | jobId, from, to, method, cursor | Payments |
| POST /payments | O, S **K** | jobId, method, amount, reference, payerPan, acknowledge | Receipt and new balance. CASH_LIMIT, PAN_NEEDED, MORE_THAN_DUE |
| POST /old-gold | O, S **K** | jobId, caratId, grossWeight, deductionWeight, lossPercent, description, attachmentIds. Owner: rate, rateReason | Receipt, value and balance. RATE_MISSING, OWNER_ONLY, REASON_NEEDED |
| GET /old-gold | O, S | from, to, caratId, cursor | Old gold list with weights and values |
| POST /payments/{id}/refund | O **K** | amount, method, reason | REFUND_TOO_HIGH |
| POST /payments/{id}/reverse | O **K** | reason | ALREADY_REVERSED, HAS_REFUND |

### 8.8 Photos, documents and reports

| **Call** | **Who** | **Main fields sent** | **Answer and special errors** |
|---|---|---|---|
| POST /attachments | O, S, G | purpose, contentType, sizeBytes | Attachment ID and a 10-minute upload link. FILE_TOO_BIG |
| POST /attachments/{id}/complete | O, S, G | None | FILE_NOT_ACCEPTED if it is not a real JPEG or PNG |
| GET /attachments/{id}/link | O, S, G | None | 10-minute viewing link. G only for assigned jobs |
| GET /documents/{type}/{id}/pdf; GET /invoices/{id}/pdf | O, S | language (en or kn) | 10-minute PDF link. PDF_BUSY: try again |
| GET /dashboard | O, S | None | Rates, counts and overdue items. Collections and balances only if the person may see reports |
| GET /reports/{type} | O, S\* | from, to, goldsmithId, categoryId, customerId, format (json, csv or pdf) | Report or file link. At most 366 days |

Report types are `sales`, `payments`, `outstanding`, `old-gold` and `cancelled-and-credit-notes`.

### 8.9 Examples

**Booking.** The draft already has the item, so booking sends only the version and the total.

```text
POST /api/v1/orders/0198f2b1-…/confirm
Idempotency-Key: 6b0f5c1e-…
{ "version": 1, "expectedTotal": "118862.00" }

200
{ "id": "0198f2b1-…", "number": "ORD-1001", "status": "BOOKED", "version": 2,
  "items": [ { "lineNo": 1, "category": "Chain", "carat": "22K", "status": "PENDING",
      "lockedRate": "10000.00", "lockedAt": "2026-12-27T10:42:05+05:30",
      "price": { "netWeight": "10.000", "wastageWeight": "0.800",
        "metalValue": "100000.00", "wastageValue": "8000.00", "makingCharge": "5400.00",
        "minimumUsed": false, "stoneValue": "2000.00", "discount": "0.00",
        "subtotal": "115400.00", "cgst": "1731.00", "sgst": "1731.00",
        "total": "118862.00" } } ],
  "balance": { "estimated": true, "billTotal": "118862.00", "netPayments": "0.00",
    "due": "118862.00" } }
```

**Old gold from staff.** The app sends no rate.

```text
POST /api/v1/old-gold
{ "jobId": "0198f2b1-…", "caratId": "0198e000-…", "description": "Old bangle, worn",
  "grossWeight": "5.200", "deductionWeight": "0.200", "lossPercent": "4",
  "attachmentIds": ["0198f2b9-…"] }

201
{ "paymentId": "0198f2ba-…", "number": "RCP/26-27/0002", "netWeight": "5.000",
  "payableWeight": "4.800", "dayRate": "10000.00", "rate": "10000.00",
  "value": "48000.00", "balance": { "estimated": true, "due": "50862.00" } }
```

This example follows a cash advance of ₹20,000: 1,18,862 − 20,000 − 48,000 = ₹50,862.

**Issuing the bill** after the finished chain weighs 10.900 g:

```text
POST /api/v1/invoices
{ "jobId": "0198f2b1-…", "expectedTotal": "123534.00" }

201
{ "id": "0198f9d0-…", "number": "SLJ/26-27/0001", "title": "TAX_INVOICE",
  "taxableValue": "119936.00", "cgst": "1799.04", "sgst": "1799.04",
  "roundOff": "-0.08", "total": "123534.00",
  "totalInWords": "One lakh twenty three thousand five hundred thirty four only",
  "balance": { "estimated": false, "netPayments": "68000.00", "due": "55534.00" } }
```

### 8.10 Error codes

| **HTTP** | **Codes** |
|---|---|
| 400 | FIELD_INVALID (with `fields`), WEIGHT_INVALID, GSTIN_FORMAT, PIN_TOO_EASY, DATE_IN_PAST |
| 401 | SESSION_ENDED, OTP_WRONG, OTP_EXPIRED, PIN_WRONG, PIN_LOCKED, OTP_NEEDED |
| 403 | NOT_ALLOWED, OWNER_ONLY, SHOP_BLOCKED, PLAN_EXPIRED, DISCOUNT_LIMIT |
| 404 | NOT_FOUND |
| 409 | VERSION_CHANGED, KEY_REUSED, TOTAL_CHANGED, RATE_MISSING, STEP_NOT_ALLOWED, BILL_ACTIVE, BILL_NEEDED, NOT_READY, LAST_ITEM, AGREEMENT_NEEDED, WEIGHT_NEEDED, BALANCE_DUE, CANCEL_TIME_OVER, HAS_CREDIT_NOTE, HAS_REFUND, ALREADY_REVERSED, JOBS_OPEN, MOBILE_IN_USE, LAST_OWNER |
| 422 | REASON_NEEDED, NOTE_NEEDED, WEIGHT_REASON_NEEDED, PHOTO_NEEDED, DISCOUNT_TOO_HIGH, REFUND_TOO_HIGH, MORE_THAN_BILLED, MORE_THAN_DUE, FILE_TOO_BIG, FILE_NOT_ACCEPTED |
| 422, can be acknowledged | CASH_LIMIT (only when set to warn), PAN_NEEDED, RATE_UNUSUAL |
| 429, 503 | TOO_MANY_REQUESTS, SMS_UNAVAILABLE, PDF_BUSY |
| 500 | UNEXPECTED. Details go to the log only, under the request number |

A warning that does not stop the save, such as MOBILE_EXISTS or GSTIN_CHECK, comes back in a `warnings` list with a normal answer.

## 9. Mobile app

### 9.1 Folders and packages

```text
lib/
  app/        start, router, theme, lock screen, word lists (en, kn)
  core/       api client, session, request keys, number format, upload queue
  features/   signin, home, rates, customers, orders, repairs, sales,
              billing, jobs (goldsmith), reports, setup, platform
              each with: data/ (API calls)  state/ (Riverpod)  ui/ (screens)
```

- **State:** Riverpod is confirmed as the choice here, as ADR section 6 asked. Each screen has one `AsyncNotifier`, which gives loading, data or error.
- **Allowed actions:** Buttons come from the `allowed actions` list in `/me`, never from the role name. The server still checks every call.
- **Numbers:** Kept as text. A formatter only adds ₹ and lakh commas. The app does no price arithmetic.
- **Preview:** Sent 400 ms after typing stops. An older answer that arrives late is ignored.

### 9.2 Screens and their calls

| **Screen** | **Page link** | **Calls** |
|---|---|---|
| Sign in, OTP, set PIN, choose shop | /signin, /shops | /auth/…, /me |
| Lock screen | Shown over any page | /auth/pin/verify |
| Home | /home | /dashboard |
| Today’s rates and history | /rates | /rates, /rates/current |
| Customers, customer | /customers, /customers/:id | /customers, merge, hide |
| New order, order, order item | /orders/new, /orders/:id, …/items/:itemId | /orders and item calls, preview |
| New repair, repair | /repairs/new, /repairs/:id | /repairs calls, preview |
| New sale, sale | /sales/new, /sales/:id | /sales, preview |
| Take payment, old gold | Sheets on a job page | /payments, /old-gold |
| Bill, credit note, receipts | /documents/:type/:id | /invoices, /documents |
| My jobs, job (goldsmith) | /jobs, /jobs/:id | /jobs/assigned, progress, done, materials |
| Reports | /reports/:type | /reports |
| Settings, users | /settings, /users | /settings, /users |
| Shops, shop, plans (platform) | /platform/… | /platform/… |

### 9.3 Behaviour that needs care

- **Lock:** When the app goes to the background, it saves the time in memory. After 5 minutes it forgets the session token and covers the page with the PIN screen. The page and typed details stay in memory, so the person returns to them. If the phone closes the app, unsaved typing is lost.
- **Saving:** The Save button makes a request key once. After no answer or a 5xx error, the app tries again twice with the same key, then shows “Not confirmed. Tap Save again.” It makes a new key only after a clear answer or when the person changes the details.
- **Photos:** Reduced to about 300 KB (1,600 pixels on the long side) and copied to private app storage, then uploaded and confirmed. The queue retries after 5, 30 and 120 seconds, and when the app opens. An intake photo must finish uploading before the repair is saved, because it is mandatory.
- **Screenshots of private pages:** On Android, the sign-in, PIN and platform pages block screenshots and the recent-apps preview. iOS shows a plain cover in the app switcher.
- **Updates:** `/app-info` is read at start. A version below the lowest supported one shows only an update page.

## 10. Photos and PDFs

- **Photo path:** `shop/{tenantId}/photo/{attachmentId}`. The upload link is signed with the exact type and size, so a larger file is refused by S3.
- **After upload:** The server reads the first bytes and size. A file that is not a real JPEG or PNG is deleted and marked REFUSED. Only a READY photo that belongs to the same shop, and is not already used, can be attached to a record.
- **PDF steps:** Load the frozen data, make a hash of everything that will be printed, and look in `issued_document`. If the same PDF exists, return its link. Otherwise fill the HTML template, call Gotenberg, save to `shop/{tenantId}/doc/{documentId}.pdf` and add the row. Payments are part of the hash, so a new payment gives a new PDF and the old one is kept.
- **Safety:** All typed text is escaped in the template. JavaScript is switched off in Chromium and it may not call other addresses. Fonts and the QR image are sent with the page.
- **Load:** At most 2 PDFs at once on each server copy, 10 waiting, 20 seconds each. Above that, the answer is `PDF_BUSY` and the app tries again.
- **UPI QR code:** `upi://pay?pa={UPI ID}&pn={shop name}&am={balance due}&cu=INR&tn={invoice number}`, with each value URL-encoded. `am` is left out when nothing is due.
- **Languages:** Bill labels are in English, and typed names print in Kannada or English. Noto Sans Kannada is packed with the template.

## 11. Running the system

### 11.1 Timed tasks

Each task first takes a PostgreSQL advisory lock, so only one of the two server copies runs it. Tasks on shop tables go through the shops one at a time with the shop set, as a normal request does.

| **Task** | **When** | **What it does** |
|---|---|---|
| Clean sign-in data | Every hour | Deletes OTP rows over 24 hours old and sessions that ended over 7 days ago |
| Clean request keys | Daily, 02:00 | Deletes keys over 7 days old |
| Clean unused uploads | Daily, 02:30 | Deletes files and rows not attached to a record after 24 hours |
| Clean sign-in log | Daily, 03:00 | Deletes entries over 1 year old |
| Check bill numbers | Daily, 03:30 | Looks for a gap or repeat in each shop’s invoice and credit note numbers, and raises an alarm |
| Check plans | Daily, 06:00 | Lists shops that expire within 15 days for the platform administrator’s screen |

### 11.2 Settings outside the code

| **Setting** | **Value** | **Kept in** |
|---|---|---|
| Database address and password, SMS key | Different in Test and Live | AWS Secrets Manager |
| OTP and PIN server keys, review account code | Different in Test and Live | AWS Secrets Manager |
| Database connections for each server copy | 10 | Configuration |
| Longest database statement; longest wait for a lock | 5 seconds; 3 seconds | Configuration |
| OTP life; tries; session idle; session limit | 5 min; 5; 15 min; 12 hours | Configuration |
| SMS daily limit | 2,000 | Configuration |
| Upload limit; link life | 5 MB; 10 minutes | Configuration |

### 11.3 Logs, audit and alarms

- Logs are JSON lines with time, request number, shop ID, member ID, route, status and duration. They never hold request bodies, names, mobile numbers, links, tokens, OTPs or PINs. A test searches the logs for the sample customer’s name and number.
- Audit records are written for: rates, settings, users and their numbers, estimates, reprice, statuses, bills, credit notes, payments, refunds, reversals, changed old gold rates, credit approvals, merged and hidden customers. Old and new values leave out PAN, and hiding a customer does not copy the removed details into the audit record.
- Health checks: `/health/live` for the program, and `/health/ready` for the program and database. SMS or PDF trouble does not take a server copy out of use.
- Alarms: site not answering for 2 minutes, over 1% of answers with 5xx in 5 minutes, slow answers (95th percentile over 500 ms for 10 minutes), SMS failures over 10%, any gap found in bill numbers, failed backup, and disk over 80% full.

## 12. Tests for each acceptance criterion

“Database” tests run on a real PostgreSQL 18. “API” tests call the running server. “App” tests run in an emulator or on a phone.

| **Criterion** | **Type** | **How it is tested** |
|---|---|---|
| AC-01 | API | For every path in the OpenAPI file, sign in as shop A and use shop B’s IDs. Expect NOT_FOUND and no change. A new path without this test fails the build |
| AC-02 | API | Book 22K without a rate: RATE_MISSING. Enter the rate, then book with no payment |
| AC-03, 05, 06 | Unit, API | Cases P1 to P4 in section 6.4, with the test clock moved to the next day |
| AC-04 | API | Order with 22K and 18K items. Check both locked rates |
| AC-07 | API | POST /sales. No order row exists afterwards |
| AC-08 | API | Take old gold. Bill total and tax stay the same, and the balance falls |
| AC-09 | API | Cancel and return a repair with no charge. No invoice row, and delivery has weight and recipient |
| AC-10 | Database, API | SRS section 5.3 example ends at 0.00 |
| AC-11 | Database, API | Cancel and replace. Old number stays, new number is next, payments still count |
| AC-12 | Database, API | 40 bills at the same moment, 10 made to fail. Numbers have no repeat and no gap |
| AC-13 | API | Assigned, reassigned and unassigned goldsmith. Search every answer for price and contact fields |
| AC-14 | API | Send one payment twice at the same moment, and again later. One row, same answer |
| AC-15 | API | Expired shop: each “start work” call is refused, and all others work |
| AC-16, 17, 18 | API | Shops with and without a GST number, business customer, and a GST number changed after billing |
| AC-19 | PDF | Compare the PDF with an approved picture, and check the amount in words. Include a Kannada name |
| AC-20 | PDF, phone | Read the QR code from the PDF image automatically. Scan once with a real UPI app |
| AC-21, 22, 23 | API | Repair in four steps. Try each step too early. Try a different weight with no reason |
| AC-24, 25, 26 | API, App | New owner sign-in, old and used OTPs, 5 wrong PINs, unknown number: same answer and no SMS |
| AC-27, 28 | API | Deactivate while signed in on two phones. Use a PIN with another phone’s key |
| AC-29 | Database, API | Old gold rate from staff, from the owner without and with a reason, and with no rate that day |

**Load test:** 50 requests a second for 30 minutes with 100 shops and one year of sample data. Include 1 PDF a second. 95% of lists and details must answer within 500 ms, and the dashboard within 1.5 seconds.

## 13. Where each requirement is covered

| **SRS requirements** | **Module** | **Sections and tables** |
|---|---|---|
| FR-SHP-01 to 10 | platform, setup | 7.6, 8.3, 8.4. tenant, subscription, membership, shop_settings, category |
| FR-RATE-01 to 04 | rates | 7.1, 8.4. daily_rate |
| FR-CUS-01 to 04 | customers | 8.4. customer |
| FR-ORD-01 to 15 | orders, jobs | 7.1, 8.5. job, order_item, estimate_version, assignment, progress_event, delivery |
| FR-SAL-01 to 06 | sales | 7.3, 8.6. sale_item |
| FR-OLD-01 to 08 | billing | 6.2, 8.7. payment, old_gold |
| FR-REP-01 to 11 | repairs, jobs | 7.2, 8.6. repair, repair_material, delivery |
| FR-PRICE-01 to 11 | pricing | 6. price_calculation, stone_line, tax_rule |
| FR-INV-01 to 17 | billing, documents | 5.1, 7.4, 8.7, 10. invoice, invoice_line, credit_note, issued_document |
| FR-PAY-01 to 06 | billing | 6.2, 7.5, 8.7. payment |
| FR-RPT-01 to 03 | reports | 8.8. Database views |
| FR-SGN-01 to 12 | signin | 4, 8.2. app_user, device, session, otp_request |
| Non-functional (section 6) | All | 3.2, 5, 11, 12. audit_log, request_key |

### 13.1 Additions to earlier documents

If this design is approved, add these to the SRS outline or HLD:

- **New calls:** /platform/plans, /settings/carats, /settings/categories, /settings/tax-rules, PATCH on an order item, PATCH /repairs/{id}, /repairs/{id}/materials, PATCH /sales/{id}, and /sales/{id}/deliver and /cancel. The SRS has the need but not the call.
- **New tables:** tax_rule, repair_material and platform_audit.
- **New module:** jobs.
- **New bill status:** CREDITED, for a corrected bill after the cancellation time is over.
- **Balance formula:** the advance kept by the shop is added (section 6.2).
- **AC-23:** change “marked ready” to “delivered”, to match SRS section 3.2 (section 7.2).

## 14. Questions for the owner

Development can start with the suggested answers. Each one can be changed later without redesign.

| **No.** | **Question** | **Built this way until you decide** |
|---|---|---|
| L1 | If the internet is down until the next day, may the owner enter a paper sale at the earlier day’s gold rate? | **Switched off.** The design is ready: owner only, with a reason, up to a set number of days. The bill carries the date it is entered and notes the sale date. The CA should confirm that date rule. |
| L2 | Old gold values can have paise, but bills are in whole rupees. May a job be closed when less than ₹1 is left? | **Yes.** A difference under ₹1 does not stop delivery. It is still shown, but is left out of the unpaid list. |
| L3 | May staff change the usual wastage or making charge for an item? | **Owner only,** with a reason. The owner can switch it on for staff. |
| L4 | If an order is cancelled, may the shop hand back the customer’s old gold itself, instead of money? | **Yes, by the owner.** The old gold payment is reversed with the reason “gold returned”. |
| L5 | Should the app ask “Are you sure?” when a new gold rate differs by more than 10% from the last one? | **Yes.** It catches typing mistakes such as 1,030 for 10,300. |

**For the CA, in addition to SRS section 11.2:** whether GST is due on an advance that the shop keeps after a cancellation. The app records the amount kept but does not make a bill for it.

The open questions in SRS section 11.1 and HLD section 13 also remain. None of them stops the build.

## 15. Next steps

1. The owner reviews the ADR choices and the questions in section 14.
2. The developers write the OpenAPI file from section 8, and check it against the prototype screens.
3. Set up the code repository, the automatic build and the Test system.
4. Build the three first proofs in HLD section 14: a Kannada name on a PDF bill, an OTP by SMS, and the shop separation test.
5. Start DLT registration for SMS now, because it can delay the launch.

## 16. Sources

Checked on 27 December 2026.

- Package versions: Maven Central (repo1.maven.org) and [pub.dev](https://pub.dev).
- [Spring Modulith 2.2 release](https://spring.io/blog/2026/11/19/spring-modulith-2-2-ga-2-1-3-and-2-0-10-released/)
- [Gotenberg settings](https://gotenberg.dev/docs/configuration), for the number of PDFs at once, waiting requests and switching off JavaScript
- [PostgreSQL 18: Row Security Policies](https://www.postgresql.org/docs/18/ddl-rowsecurity.html), as listed in the ADR
- [CGST Rule 46](https://taxinformation.cbic.gov.in/content/html/tax_repository/gst/rules/cgst_rules/active/chapter6/rule46_v1.00.html) and [Rule 53](https://taxinformation.cbic.gov.in/content/html/tax_repository/gst/rules/cgst_rules/active/chapter6/rule53_v1.00.html), for invoice and credit note numbers. The CA should confirm the number formats

## Appendix A. Table details

Generated from the tested database script. Shop tables also have `tenant_id`, which is part of the primary key and of every link. “Optional” means the value can be empty. Every other column must have a value.

| **Short type** | **Means** |
|---|---|
| money | NUMERIC(14,2), rupees |
| weight | NUMERIC(12,3), grams, not negative |
| rate | NUMERIC(14,2), rupees per gram, above 0 |
| percent | NUMERIC(5,2), 0 to 100 |

### A.1 Platform

#### plan

Subscription plans managed by the platform administrator. (No shop rule.)

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| id | uuid | Primary key. |
| name | text | Unique. |
| monthly_price | money |  |
| active | boolean | Default true. |

#### tenant

One row for each shop. (No shop rule.)

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| id | uuid | Primary key. |
| name | text |  |
| status | text | ACTIVE, BLOCKED. Default ACTIVE. |
| is_demo | boolean | Sample shop for app store reviewers (FR-SGN-12). Default false. |
| timezone | text | Decides the shop’s calendar day. Default Asia/Kolkata. |
| currency | char(3) | Default INR. |
| created_at | timestamptz |  |
| version | int | Default 0. |

#### subscription

One row for each start or renewal. The latest ends_on decides whether the shop has expired. (No shop rule.)

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| id | uuid | Primary key. |
| tenant_id | uuid | Link to tenant. |
| plan_id | uuid | Link to plan. |
| starts_on | date |  |
| ends_on | date | Last day on which new work is allowed. |
| recorded_by | uuid |  |
| recorded_at | timestamptz |  |

#### app_user

One person, known by one mobile number on the whole platform. (No shop rule.)

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| id | uuid | Primary key. |
| mobile | text | Unique. With country code, for example +919876543210. |
| is_platform_admin | boolean | Default false. |
| created_at | timestamptz |  |

#### device

A phone on which a person has set a PIN. (No shop rule.)

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| id | uuid | Primary key. |
| app_user_id | uuid | Link to app_user. |
| phone_key_hash | bytea | Unique. SHA-256 of the 32-byte random phone key. |
| pin_hash | text | Argon2id of HMAC(server secret, device id + PIN). |
| pin_fails | small int | Wrong PINs in a row. At 5 the device is revoked. Default 0. |
| otp_verified_at | timestamptz | Last OTP sign-in on this phone. |
| last_used_at | timestamptz | Over 30 days old means an OTP is needed. |
| revoked_at | timestamptz | Optional. |
| platform | text | ANDROID, IOS. |
| model | text | Optional. |

#### otp_request

Each OTP asked for. Rows are deleted after 24 hours. (No shop rule.)

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| id | uuid | Primary key. |
| mobile | text |  |
| app_user_id | uuid | Optional. Link to app_user. Empty when the number is not registered. No SMS is sent. |
| otp_hash | bytea | Optional. HMAC(server secret, request id + OTP). Empty when not registered. |
| install_id | text | Random ID of this app installation, for limits. |
| ip | inet | Optional. |
| tries | small int | Default 0. |
| created_at | timestamptz |  |
| expires_at | timestamptz |  |
| used_at | timestamptz | Optional. |
| setup_token_hash | bytea | Optional. Unique. Allows one PIN to be set in the 10 minutes after a correct OTP. |
| setup_used_at | timestamptz | Optional. |
| sms_status | text | NOT_SENT, SENT, FAILED. Default NOT_SENT. |

#### sign_in_log

Sign-ins, failures and sign-outs. Kept for one year. (No shop rule.)

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| id | bigint (auto) | Primary key. |
| at | timestamptz |  |
| app_user_id | uuid | Optional. |
| tenant_id | uuid | Optional. |
| device_id | uuid | Optional. |
| event | text | OTP_SENT, OTP_OK, OTP_WRONG, PIN_OK, PIN_WRONG, PIN_LOCKED, SIGN_OUT and similar. |
| ip | inet | Optional. |

#### platform_audit

What the platform administrator changed. (No shop rule.)

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| id | bigint (auto) | Primary key. |
| at | timestamptz |  |
| app_user_id | uuid | Link to app_user. |
| tenant_id | uuid | Optional. Link to tenant. |
| action | text |  |
| old_value | jsonb | Optional. |
| new_value | jsonb | Optional. |
| reason | text | Optional. |

### A.2 Shop setup

#### membership

A person’s name and role in one shop.

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| id | uuid | Primary key. |
| app_user_id | uuid | Unique in the shop. Link to app_user. Changing a user’s number points this at another person. |
| name | text |  |
| role | text | OWNER, STAFF, GOLDSMITH. |
| active | boolean | Default true. |
| signed_out_at | timestamptz | Optional. This shop refuses phones whose last OTP is older than this. |
| created_at | timestamptz |  |
| version | int | Default 0. |

#### session

Open sessions, checked on every request. (No shop rule.)

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| id | uuid | Primary key. |
| token_hash | bytea | Unique. SHA-256 of the random session token. |
| device_id | uuid | Link to device. |
| membership_id | uuid | Optional. Link to membership. The shop in use. Empty until one is chosen. |
| as_platform_admin | boolean | Default false. |
| created_at | timestamptz |  |
| token_issued_at | timestamptz |  |
| last_seen_at | timestamptz | Updated at most once a minute. Ends after 15 minutes without a request. |
| ended_at | timestamptz | Optional. |

#### shop_settings

One row of settings for each shop.

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| tenant_id | uuid | Primary key. Link to tenant. |
| legal_name | text |  |
| address | text |  |
| state_code | char(2) |  |
| phone | text |  |
| email | text | Optional. |
| gstin | char(15) | Optional. Empty means no GST is charged. |
| pan | char(10) | Optional. |
| upi_id | text | Optional. |
| bill_terms | text[] |  |
| bill_prefix | text | 1 to 3 letters or digits, so numbers stay within 16 characters. |
| due_days | small int | Default 0. |
| invoice_cancel_days | small int | After this many days, a credit note is needed. The CA confirms it. Default 1. |
| repair_sac | text | Optional. |
| staff_discount_limit | money | Largest total discount staff can give on one order, repair or sale. Default 0. |
| staff_can_enter_rates | boolean | Default false. |
| staff_can_view_reports | boolean | Default false. |
| staff_can_change_charges | boolean | Staff may change wastage or making from the category default (L3). Default false. |
| cash_limit | money | Cash from one customer in one day or for one job. The CA confirms it. Default 200000. |
| cash_limit_action | text | WARN, BLOCK. Default BLOCK. |
| pan_limit | money | Default 200000. |
| late_sale_days | small int | How far back the owner may date a paper sale. 0 switches it off (L1). Default 0. |
| version | int | Default 0. |

#### carat

Purities the shop uses, such as 22K gold.

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| id | uuid | Primary key. |
| metal | text | GOLD, SILVER, PLATINUM. Default GOLD. |
| code | text |  |
| fineness | numeric(4,1) | Printed on bills, for example 916.0. Never used in the price. |
| sort_order | small int | Default 0. |
| active | boolean | Default true. |

#### category

Kinds of ornament, with the usual charges for each.

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| id | uuid | Primary key. |
| name_en | text | Unique in the shop. |
| name_kn | text | Optional. |
| hsn | text | Optional. |
| wastage_type | text | PERCENT, GRAMS. Default PERCENT. |
| wastage_value | numeric(12,3) | Default 0. |
| making_rate | money | Per gram of net weight plus wastage. Default 0. |
| min_making | money | Default 0. |
| active | boolean | Default true. |
| version | int | Default 0. |

#### tax_rule

GST rate for each part of the price, by date. Rows are added, not changed.

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| id | uuid | Primary key. |
| work_type | text | JEWELLERY, REPAIR. |
| component | text | METAL, MAKING, STONE, HALLMARK, OTHER, LABOUR, PARTS. METAL includes wastage. |
| gst_rate | percent |  |
| effective_from | date | The latest row on or before the bill date applies. |

#### daily_rate

Every rate entered. The latest entry for a carat and day is that day’s rate.

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| id | uuid | Primary key. |
| carat_id | uuid | Link to carat. |
| business_date | date | The shop’s calendar day, set by the server. |
| rate | rate |  |
| entered_by | uuid | Link to membership. |
| entered_at | timestamptz |  |
| late_reason | text | Optional. Needed when the owner enters a rate for an earlier day (L1). |

#### number_series

Last number used for each kind of document.

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| doc_type | text | Part of the primary key. ORDER, REPAIR, SALE, INVOICE, CREDIT_NOTE, RECEIPT, REFUND. |
| period | text | Part of the primary key. Financial year such as 26-27, or ALL for order, repair and sale numbers. |
| last_no | int |  |

### A.3 Work

#### customer

The shop’s customers.

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| id | uuid | Primary key. |
| name | text |  |
| mobile | text | Optional. Not unique. The app warns about a duplicate. |
| address | text | Optional. |
| delivery_address | text | Optional. |
| state_code | char(2) | Optional. Place of supply. The shop’s state when empty. |
| email | text | Optional. |
| pan | char(10) | Optional. |
| gstin | char(15) | Optional. |
| message_consent_at | timestamptz | Optional. |
| merged_into_id | uuid | Optional. Link to customer. Set on a merged duplicate, which is then left out of search. |
| hidden_at | timestamptz | Optional. Personal details were removed. Name becomes “Hidden customer”. |
| created_by | uuid | Link to membership. |
| created_at | timestamptz |  |
| version | int | Default 0. |

#### job

The shared part of an order, repair or sale. Bills and payments link here.

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| id | uuid | Primary key. |
| type | text | ORDER, REPAIR, SALE. |
| number | text | Optional. Unique in the shop. ORD-1001, REP-1001 or SAL-1001. Empty for a draft order. |
| customer_id | uuid | Link to customer. |
| status | text |  |
| estimate_total | money | Latest total before a bill exists, rounded to the rupee. On cancellation it becomes 0, or the checking charge of a repair. Default 0. |
| retained_amount | money | Advance the shop keeps on cancellation. Default 0. |
| business_date | date | Booking, receiving or sale day in the shop. |
| booked_at | timestamptz | Optional. |
| closed_at | timestamptz | Optional. |
| status_reason | text | Optional. |
| late_reason | text | Optional. Set on a paper sale entered later (L1). |
| created_by | uuid | Link to membership. |
| created_at | timestamptz |  |
| version | int | Default 0. |

#### price_calculation

Every calculation with its inputs and result. Never changed.

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| id | uuid | Primary key. |
| job_id | uuid | Link to job. |
| purpose | text | ESTIMATE, FINAL, SALE, REPAIR, CHECKING_CHARGE. |
| engine_version | small int | Version of the pricing code that made it. |
| rate_id | uuid | Optional. Link to daily_rate. |
| rate | rate | Optional. Copy of the rate used, even if an owner repriced it. |
| gross_weight | weight | Optional. |
| stone_weight | weight | Default 0. |
| other_weight | weight | Default 0. |
| net_weight | weight | For a repair, the gold added. |
| wastage_type | text | Optional. PERCENT, GRAMS. |
| wastage_value | numeric(12,3) | Default 0. |
| wastage_weight | weight | Default 0. |
| making_rate | money | Default 0. |
| min_making | money | Default 0. |
| metal_value | money | Default 0. |
| wastage_amount | money | Default 0. |
| making_charge | money | Default 0. |
| labour_charge | money | Default 0. |
| stone_value | money | Default 0. |
| parts_value | money | Default 0. |
| hallmark_charge | money | Default 0. |
| other_charge | money | Default 0. |
| discount_type | text | Optional. AMOUNT, PERCENT. |
| discount_input | numeric(14,2) | Default 0. |
| discount | money | Default 0. |
| subtotal | money |  |
| tax_groups | jsonb | Taxable value, rate, CGST and SGST for each GST rate. |
| cgst | money | Default 0. |
| sgst | money | Default 0. |
| total | money |  |
| change_reason | text | Optional. Needed when charges differ from the category default. |
| created_by | uuid | Link to membership. |
| created_at | timestamptz |  |

#### stone_line

Optional list of stones behind a calculation’s stone value.

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| id | uuid | Primary key. |
| calculation_id | uuid | Link to price_calculation. |
| line_no | small int |  |
| name | text |  |
| pieces | int | Optional. |
| weight | numeric(12,3) | Optional. |
| weight_unit | text | GRAM, CARAT. CARAT here is the gem weight, 0.200 g. Default GRAM. |
| value | money |  |

#### order_item

Each ornament in a custom order.

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| id | uuid | Primary key. |
| job_id | uuid | Link to job. |
| line_no | small int |  |
| category_id | uuid | Link to category. |
| carat_id | uuid | Link to carat. |
| description | text |  |
| design_notes | text | Optional. |
| promised_on | date | Optional. |
| status | text | PENDING, IN_PROGRESS, QUALITY_CHECK, READY, CANCELLED. Default PENDING. |
| locked_rate | rate | Optional. Copied from daily_rate at booking. Only reprice changes it. |
| locked_rate_id | uuid | Optional. Link to daily_rate. The daily rate it came from. Kept when the owner reprices. |
| locked_at | timestamptz | Optional. |
| current_calculation_id | uuid | Optional. Link to price_calculation. Latest estimate. |
| final_calculation_id | uuid | Optional. Link to price_calculation. Price from the actual weight. Needed for READY. |
| huid | text | Optional. Hallmark ID, 6 letters or digits. |
| cancel_reason | text | Optional. |
| version | int | Default 0. |

#### estimate_version

History of an item’s estimates. Never changed.

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| id | uuid | Primary key. |
| order_item_id | uuid | Link to order_item. |
| version_no | small int |  |
| calculation_id | uuid | Link to price_calculation. |
| reason | text | Optional. |
| created_by | uuid | Link to membership. |
| created_at | timestamptz |  |

#### repair

Repair details. One item for each repair job.

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| job_id | uuid | Primary key. Link to job. |
| category_id | uuid | Link to category. |
| carat_id | uuid | Link to carat. |
| bill_name | text | Optional. |
| problem | text |  |
| marks | text | Optional. |
| accessories | text | Optional. |
| intake_weight | weight |  |
| promised_on | date | Optional. |
| current_calculation_id | uuid | Optional. Link to price_calculation. |
| agreed_calculation_id | uuid | Optional. Link to price_calculation. The price the customer accepted. Work and delivery need it to match the current price. |
| agreed_at | timestamptz | Optional. |
| agreed_by | uuid | Optional. Link to membership. |
| agreed_how | text | Optional. AT_COUNTER, PHONE, MESSAGE. |
| locked_rate | rate | Optional. Rate for added gold, from the day of first agreement (Q9). |
| locked_rate_id | uuid | Optional. Link to daily_rate. |
| first_agreed_on | date | Optional. |
| done_at | timestamptz | Optional. |
| final_weight | weight | Optional. |
| weight_reason | text | Optional. Required by the database when the two weights differ. |
| version | int | Default 0. |

#### repair_material

Gold, stones and parts actually added or removed (FR-REP-07).

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| id | uuid | Primary key. |
| job_id | uuid | Link to repair. |
| kind | text | GOLD, STONE, PART. |
| direction | text | ADDED, REMOVED. |
| weight | weight | Optional. |
| pieces | int | Optional. |
| reason | text |  |
| recorded_by | uuid | Link to membership. |
| recorded_at | timestamptz |  |

#### sale_item

Each ready-made item sold.

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| id | uuid | Primary key. |
| job_id | uuid | Link to job. |
| line_no | small int |  |
| category_id | uuid | Link to category. |
| carat_id | uuid | Link to carat. |
| description | text |  |
| tag_no | text | Optional. |
| huid | text | Optional. |
| rate | rate | Rate at the time of sale. A corrected bill keeps it. |
| rate_id | uuid | Link to daily_rate. |
| calculation_id | uuid | Link to price_calculation. |
| removed_at | timestamptz | Optional. Taken out while correcting a cancelled bill. |

#### assignment

Which goldsmith has which item or repair, with history.

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| id | uuid | Primary key. |
| job_id | uuid | Link to job. |
| order_item_id | uuid | Optional. Link to order_item. Empty for a repair. |
| goldsmith_id | uuid | Link to membership. |
| assigned_by | uuid | Link to membership. |
| assigned_at | timestamptz |  |
| ended_at | timestamptz | Optional. Set on reassignment. The old goldsmith loses access at once. |

#### progress_event

Every status change and note. Never changed.

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| id | uuid | Primary key. |
| job_id | uuid | Link to job. |
| order_item_id | uuid | Optional. Link to order_item. |
| old_status | text | Optional. Same as new_status for a note without a change. |
| new_status | text |  |
| note | text | Optional. |
| by_member | uuid | Link to membership. |
| at | timestamptz |  |

#### delivery

The handover. One for each job, so nothing is delivered twice.

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| job_id | uuid | Primary key. Link to job. |
| kind | text | DELIVERED, RETURNED. |
| recipient | text |  |
| return_weight | weight | Optional. |
| weight_reason | text | Optional. |
| credit_amount | money | Balance still due at handover, approved by the owner. Default 0. |
| credit_approved_by | uuid | Optional. Link to membership. |
| by_member | uuid | Link to membership. |
| at | timestamptz |  |

### A.4 Money

#### invoice

Issued bills. The server may change only the status and cancellation columns.

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| id | uuid | Primary key. |
| job_id | uuid | Link to job. |
| number | text | For example SLJ/26-27/0050. |
| financial_year | text |  |
| invoice_date | date |  |
| due_date | date |  |
| title | text | TAX_INVOICE, INVOICE. |
| shop_copy | jsonb | Name, address, GST number, PAN, UPI ID, terms and other shop details on that day. |
| customer_copy | jsonb | Name, addresses, mobile and GST number on that day. |
| customer_gstin | char(15) | Optional. |
| place_of_supply | char(2) |  |
| reverse_charge | boolean | Default false. |
| taxable_value | money |  |
| cgst | money |  |
| sgst | money |  |
| round_off | numeric(4,2) |  |
| total | money |  |
| replaces_id | uuid | Optional. Link to invoice. The cancelled or fully credited bill that this one replaces. |
| issued_by | uuid | Link to membership. |
| issued_at | timestamptz |  |
| status | text | ISSUED, CANCELLED, CREDITED. CREDITED means a correction credit note removed the whole bill, so a corrected bill can follow. Default ISSUED. |
| cancelled_at | timestamptz | Optional. |
| cancelled_by | uuid | Optional. Link to membership. |
| cancel_reason | text | Optional. |

#### invoice_line

Lines of a bill, copied at issue. Never changed.

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| id | uuid | Primary key. |
| invoice_id | uuid | Link to invoice. |
| line_no | small int |  |
| calculation_id | uuid | Link to price_calculation. |
| hsn_sac | text | Optional. |
| description | text |  |
| quantity | small int | Default 1. |
| details | jsonb | Everything printed under the item: weights, carat, fineness, rate, wastage, making, stones, hallmarking, HUID. |
| discount | money |  |
| gst_rate | percent | An item with parts at different GST rates gets one line for each rate. |
| taxable_value | money |  |
| cgst | money |  |
| sgst | money |  |
| total | money |  |

#### credit_note

Reduces an issued bill. Never changed.

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| id | uuid | Primary key. |
| invoice_id | uuid | Link to invoice. |
| number | text | For example SLJ/26-27/C0001. |
| financial_year | text |  |
| note_date | date |  |
| kind | text | RETURN, PRICE_REDUCTION, CORRECTION. |
| reason | text |  |
| taxable_value | money |  |
| cgst | money |  |
| sgst | money |  |
| round_off | numeric(4,2) | Default 0. |
| total | money |  |
| shop_copy | jsonb |  |
| customer_copy | jsonb |  |
| issued_by | uuid | Link to membership. |
| issued_at | timestamptz |  |

#### credit_note_line

How much of each bill line is reduced.

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| id | uuid | Primary key. |
| credit_note_id | uuid | Link to credit_note. |
| invoice_line_id | uuid | Link to invoice_line. |
| taxable_value | money |  |
| cgst | money |  |
| sgst | money |  |
| total | money |  |

#### payment

Money in and out. Never changed. Corrections are new rows.

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| id | uuid | Primary key. |
| job_id | uuid | Link to job. |
| number | text | Unique in the shop. |
| kind | text | RECEIPT, REFUND, REVERSAL. |
| method | text | CASH, UPI, CARD, BANK, OLD_GOLD. |
| amount | money |  |
| direction | small int | -1. +1 adds to money received, −1 reduces it. A reversal has the opposite sign of the original. |
| reference | text | Optional. |
| original_id | uuid | Optional. Link to payment. The payment being refunded or reversed. |
| reason | text | Optional. |
| business_date | date |  |
| payer_pan | char(10) | Optional. |
| approved_by | uuid | Optional. Link to membership. The owner, for a refund or reversal. |
| by_member | uuid | Link to membership. |
| at | timestamptz |  |

#### old_gold

Details of an old gold payment. Never changed.

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| payment_id | uuid | Primary key. Link to payment. |
| description | text |  |
| carat_id | uuid | Link to carat. |
| gross_weight | weight |  |
| deduction_weight | weight | Default 0. |
| net_weight | weight |  |
| loss_percent | percent | Default 0. |
| payable_weight | weight |  |
| daily_rate_id | uuid | Link to daily_rate. |
| day_rate | rate | Today’s rate for the tested carat, filled in by the server. |
| rate | rate | Rate used. Differs from day_rate only with an owner and a reason. |
| rate_reason | text | Optional. |
| rate_changed_by | uuid | Optional. Link to membership. |
| value | money |  |

### A.5 Support

#### attachment

Photos and signatures. The file itself is in S3.

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| id | uuid | Primary key. |
| purpose | text | DESIGN, INTAKE, PROGRESS, OLD_GOLD, HANDOVER, SIGNATURE. |
| status | text | WAITING, READY, REFUSED. Default WAITING. |
| s3_key | text | Unique. |
| content_type | text | image/jpeg, image/png. |
| size_bytes | int |  |
| job_id | uuid | Optional. Link to job. Empty until the record that uses the photo is saved. Unused files are deleted after 24 hours. |
| order_item_id | uuid | Optional. Link to order_item. |
| progress_event_id | uuid | Optional. Link to progress_event. |
| payment_id | uuid | Optional. Link to payment. |
| uploaded_by | uuid | Link to membership. |
| created_at | timestamptz |  |

#### issued_document

Every PDF given out.

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| id | uuid | Primary key. |
| doc_type | text | ESTIMATE, ADVANCE_RECEIPT, INTAKE_RECEIPT, OLD_GOLD_RECEIPT, INVOICE, CREDIT_NOTE, REFUND_RECEIPT, REPORT. |
| source_id | uuid | The invoice, payment, repair or other record. |
| template_version | text |  |
| content_hash | bytea | If nothing printed has changed, the same PDF is used again. |
| s3_key | text | Unique. |
| created_by | uuid | Link to membership. |
| created_at | timestamptz |  |

#### audit_log

Who changed what, when and why. Never changed.

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| id | bigint (auto) | Primary key. |
| at | timestamptz |  |
| by_member | uuid |  |
| action | text | For example RATE_ENTERED, REPRICED, INVOICE_CANCELLED. |
| entity | text |  |
| entity_id | uuid |  |
| job_id | uuid | Optional. |
| old_value | jsonb | Optional. |
| new_value | jsonb | Optional. |
| reason | text | Optional. |
| request_id | text | Same number as in the server logs. |

#### request_key

First result of each money or job request. Kept for 7 days.

| **Column** | **Type** | **Rules and meaning** |
|---|---|---|
| member_id | uuid | Part of the primary key. Link to membership. |
| key | uuid | Part of the primary key. |
| route | text |  |
| body_hash | bytea | The same key with other details is refused. |
| http_status | small int | Optional. |
| response | jsonb | Optional. |
| created_at | timestamptz |  |
