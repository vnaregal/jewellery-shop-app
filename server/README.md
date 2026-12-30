# Jewellery Shop server

What works now: signing in, creating shops with their plans, a shop's settings, carats, ornament types, GST rates and
users, daily gold rates, customers, custom orders from the estimate to the handover with the goldsmiths' own list,
payments, old gold, bills and refunds, merging and hiding customers, what a customer owes, and one search for people and
document numbers. The calls are described in `api/openapi.yaml`.
Specs, in `docs/superpowers/specs/`: `2026-12-27-server-foundation-design.md`, `2026-12-27-sign-in-design.md`,
`2026-12-27-shop-setup-design.md`, `2026-12-29-orders-design.md`, `2026-12-29-billing-design.md` and
`2026-12-29-customers-search-design.md`.

## Run it on your computer

Needs **Docker running** and a **JDK 25** (see "Run the tests" about Windows certificates). From this folder:

```
docker compose up -d --wait
./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
```

The server listens on http://127.0.0.1:8090 and the database on port 5440, both for this computer only. The `dev`
profile (`application-dev.yaml`) prints each OTP on the console instead of sending an SMS. Its passwords and keys are
public, and the server refuses them in any other profile. `docker compose down -v` deletes the database.

Sign in as the platform administrator, whose number is set in the `dev` profile:

```
B=http://127.0.0.1:8090/api/v1; J="Content-Type: application/json"
curl -s -H "$J" $B/auth/otp/request -d '{"mobile":"9000000009","installId":"my-computer"}'
#   gives requestId. The server console shows: DEV SMS to +919000000009: 123456
curl -s -H "$J" $B/auth/otp/verify -d '{"requestId":"<requestId>","otp":"<OTP>"}'
#   gives setupToken
curl -s -H "$J" $B/auth/pin -d '{"setupToken":"<setupToken>","pin":"2580","platform":"ANDROID"}'
#   gives phoneKey and token
curl -s -H "Authorization: Bearer <token>" $B/me
curl -s -H "$J" $B/auth/pin/verify -d '{"phoneKey":"<phoneKey>","pin":"2580"}'
#   opens the app again with the PIN alone
```

Create a shop, with the administrator's token:

```
A="Authorization: Bearer <token>"
curl -s -H "$A" -H "$J" $B/platform/plans -d '{"name":"Standard","monthlyPrice":"999"}'
#   gives the plan's id
curl -s -H "$A" -H "$J" -H "Idempotency-Key: 5f0c2c1e-3f43-4c55-9d1c-2b8c6a0e7f10" $B/platform/shops -d '{
  "name":"Sri Lakshmi Jewellers","address":"Market Road, Hubballi","stateCode":"29","phone":"0836 555 0100",
  "ownerName":"Ramesh","ownerMobile":"9876543210","planId":"<plan id>","startsOn":"2026-12-01","endsOn":"2027-11-30"}'
#   the key becomes the shop's id; sending the same again gives the same shop
```

Sign in as the owner with the same three calls as above and the number 9876543210. Then enter a rate and a customer:

```
O="Authorization: Bearer <owner's token>"
curl -s -H "$O" $B/settings                # setupMissing lists what the shop still needs before its first bill
curl -s -H "$O" $B/rates/current           # gives the caratId of 22K
curl -s -H "$O" -H "$J" $B/rates -d '{"caratId":"<caratId>","rate":"10300"}'
curl -s -H "$O" -H "$J" -H "Idempotency-Key: 0d1f7a52-90c4-4c39-8a55-6f1f1e2d3c4b" $B/customers -d '{"name":"Kavitha","mobile":"9812345678"}'
curl -s -H "$O" "$B/customers?text=kav"
```

Make an estimate, book it, and take it to READY, still with the owner's token:

```
K() { echo "Idempotency-Key: $(openssl rand -hex 16 | sed -E 's/(.{8})(.{4})(.{4})(.{4})/\1-\2-\3-\4-/')"; }   # a new key for each save
curl -s -H "$O" $B/settings/categories     # gives the categoryId of an ornament type, whose usual charges start at zero
curl -s -H "$O" -H "$J" -H "$(K)" $B/orders -d '{"customerId":"<customer id>","items":[
  {"categoryId":"<categoryId>","caratId":"<caratId>","description":"Rope chain","grossWeight":"10.500"}]}'
#   gives the order's id, the item's id and balance.billTotal
curl -s -H "$O" -H "$J" -H "$(K)" $B/orders/<order id>/confirm -d '{"version":1,"expectedTotal":"<billTotal>"}'
#   ORD-1001, with today's rate locked
I=$B/orders/<order id>/items/<item id>
curl -s -H "$O" -H "$J" -H "$(K)" $I/progress -d '{"version":1,"newStatus":"IN_PROGRESS"}'
curl -s -H "$O" -H "$J" -H "$(K)" $I/progress -d '{"version":2,"newStatus":"QUALITY_CHECK","note":"Polished"}'
curl -s -H "$O" -H "$J" -H "$(K)" $I/complete -d '{"version":3,"grossWeight":"10.900"}'
#   the order is READY, with the final price at the locked rate
curl -s -H "$O" "$B/orders?status=READY"
```

Take money and old gold for it, bill it, and hand it over. An advance and old gold can also come earlier, from the booking on:

```
curl -s -H "$O" -H "$J" -H "$(K)" $B/payments -d '{"jobId":"<order id>","method":"CASH","amount":"20000"}'
curl -s -H "$O" -H "$J" -H "$(K)" $B/old-gold -d '{"jobId":"<order id>","caratId":"<caratId>","description":"Old bangle",
  "grossWeight":"5.200","deductionWeight":"0.200","lossPercent":"4"}'
curl -s -H "$O" $B/orders/<order id>       # gives the version and balance.billTotal
curl -s -H "$O" -H "$J" -H "$(K)" $B/invoices -d '{"jobId":"<order id>","expectedTotal":"<billTotal>"}'
#   gives the bill's number and balance.due; without a GST number the shop's bills are plain invoices without GST
curl -s -H "$O" -H "$J" -H "$(K)" $B/payments -d '{"jobId":"<order id>","method":"UPI","amount":"<due>"}'
curl -s -H "$O" -H "$J" -H "$(K)" $B/orders/<order id>/deliver -d '{"version":<version>,"recipient":"Kavitha"}'
#   DELIVERED
```

A second record of the same person, merged into the first one, and what the shop finds afterwards:

```
curl -s -H "$O" -H "$J" -H "$(K)" $B/customers -d '{"name":"Kavitha H","mobile":"9812345678","address":"Vidyanagar, Hubballi"}'
#   saved, with the warning MOBILE_EXISTS and the id of the first record
curl -s -H "$O" -H "$J" -H "$(K)" $B/customers/<customer id>/merge -d '{"version":0,"duplicateId":"<second id>","duplicateVersion":0}'
#   the first record now has the address too; this cannot be undone
curl -s -H "$O" $B/customers/<customer id>        # money: owes, dueLater, shopOwes
curl -s -H "$O" $B/customers/<customer id>/jobs   # the orders, newest first
curl -s -H "$O" "$B/search?text=0001"             # the bill 0001 and the receipt 0001 of ORD-1001
curl -s -H "$O" "$B/search?text=kavitha"
curl -s -H "$O" -H "$J" -H "$(K)" $B/customers/<customer id>/hide -d '{"version":1,"reason":"The customer asked for it"}'
#   erases the personal details; the issued bill keeps its copy for the years in jewel.records.keep-years
```

## Settings

Set these as environment variables (`SPRING_DATASOURCE_URL`) or any other way Spring Boot reads settings.

| Setting | Meaning |
|---|---|
| `spring.datasource.url`, `spring.datasource.password` | Database address, and the password of `jewel_app` |
| `spring.flyway.password` | The password of `jewel_owner`, used only to update the tables at start |
| `jewel.keys.otp.current`, `jewel.keys.otp.values.<n>` | The key number for new OTP hashes, and each key in base64, at least 32 bytes |
| `jewel.keys.pin.current`, `jewel.keys.pin.values.<n>` | The same for PINs. **Losing a PIN key makes every person who used it start again with an OTP** |
| `jewel.platform-admin-mobile` | Becomes the first platform administrator. No effect once there is one |
| `jewel.review.mobile`, `jewel.review.code` | App store reviewer: a number with a fixed 6-digit code, for demonstration shops only |
| `jewel.behind-load-balancer` | `true` only when a load balancer adds `X-Forwarded-For` |
| `jewel.min-app-version` | Older app versions show only an update page |
| `jewel.sign-in.*` | Times and counts, with the design's values as defaults: `otp-life` 5m, `otp-tries` 5, `setup-life` 10m, `sms-per-day` 2000, `pin-tries` 5, `phone-unused` 30d, `session-idle` 15m, `token-life` 60m, `session-longest` 12h |
| `jewel.records.keep-years` | Full financial years after which bills, payments and handovers of **hidden** customers lose the rest of the personal details. 7 to 30, usually 8; the server does not start with any other value. What is erased cannot come back |
| `jewel.cleaning.enabled` | `false` stops the hourly and daily deletion of old sign-in rows, and the erasing above |

Make a key with `openssl rand -base64 32`. To replace one, add it under the next number and set `current` to that number.
Keep the old key: an OTP key for a day, a PIN key until nobody uses it (`pin_hash` in `device` starts with `k<n>$`).

**No SMS provider is connected yet.** Outside the `dev` profile the server refuses to start until there is an
`SmsSender`. It also refuses to start without keys, or when its database login owns tables.

## Run the tests

```
./mvnw verify
```

`./test-fast.sh` runs the same tests in two processes on one in-memory database, which is quicker for daily work.

Needs **Docker running** (tests start PostgreSQL 18 with Testcontainers) and a **JDK 25** that Maven can find.

- Easiest: set `JAVA_HOME` to a JDK 25 and run `./mvnw verify`.
- The build also asks the Maven toolchains plugin for JDK 25. If Maven runs on an older Java, list the JDK 25 in
  `~/.m2/toolchains.xml` (type `jdk`, version `25`, `jdkHome`).
- On a Windows machine where Java rejects Maven Central's certificate, add
  `-Djavax.net.ssl.trustStoreType=WINDOWS-ROOT` to `MAVEN_OPTS`. `run-mvn.sh` does this and sets JAVA_HOME for the
  developer machine it was written on; edit the path before use elsewhere.

Versions in use: Java 25 (Temurin 25.0.5), Spring Boot 4.2.1, Spring Modulith 2.2.0, Flyway 13.15, PostgreSQL 18,
Testcontainers 2.0.5, Maven 3.9.16 (wrapper).

## Database roles

The migration grants to a role called `jewel_app` and expects tables to be owned by `jewel_owner`. Both roles must
exist before Flyway runs; the tests create them in `TestDb`, and in a real environment the infrastructure setup must:

- create `jewel_owner` (runs Flyway, owns the tables) and `jewel_app` (what the server connects as; no superuser,
  no BYPASSRLS),
- give `jewel_owner` the `public` schema.

The server must connect as `jewel_app` only. Row level security is enabled but not forced, so a connection as
`jewel_owner` sees every shop. Keep the two connections separate in configuration.

## What the tests prove

| Test class | Proves |
|---|---|
| `PricingItemTest`, `PricingInvoiceTest`, `PricingOtherTest`, `PricingValidationTest` | LLD cases P1 to P9, SRS 5.2 final bill (total 1,23,534.00, CGST and SGST 1,799.04, round-off -0.08), minimum making 800.00, no-GST shop, mixed GST groups, old gold, repair, half-up rounding, refused bad weights and oversized discounts |
| `SchemaStructureTest` | 38 tables, no floating point, exact money, weight and rate types, tenant first in every shop key, every shop link includes the tenant |
| `ShopSeparationTest` | Shop A sees nothing of shop B in any of the 29 shop tables and in `job_balance`; no shop set means no rows; cross-shop links and writes are refused (AC-01 at database level) |
| `GrantsTest` | The server's database account has exactly the privileges in LLD 3.3 (`expected-grants.csv`), owns nothing, cannot change or delete payments |
| `BillRulesTest` | One active bill per job, issued bills frozen, repair weight reason, unique numbers |
| `BalanceViewTest` | SRS 5.3 return example ends at 0.00; final bill balance 55,534.00; retained advance counts |
| `TenantTxTest` | The shop setting lasts one transaction only, even on a reused connection; nesting is refused |
| `NumberingTest` | 40 bills at the same moment, 10 failing: numbers 1 to 30, no gap or repeat (AC-12), first come, first served; new year restarts at 1; orders, repairs and sales start at 1001 and never restart |
| `RequestKeysTest` | A repeated key returns the first answer; other details give `KEY_REUSED`; a concurrent repeat waits; a key with no stored answer is refused, never re-run (AC-14 base) |
| `FirstSignInTest`, `PinTest` | First sign-in with OTP, then the PIN alone (AC-24); 5 wrong PINs lock the phone, also when 20 arrive at once (AC-25); a PIN works only on its own phone (AC-28) |
| `OtpRequestTest`, `OtpVerifyTest` | The answer does not show who is registered (AC-26); every limit of LLD 4.5; OTP wrong, used, too old or out of tries (AC-25) |
| `SessionTest` | Deactivated, signed out or blocked: refused on the next call on every phone (AC-27); time limits; refresh; sign-out |
| `PipelineTest`, `ContractTest` | Every call is closed unless listed as open, one form for all errors, and every answer matches `api/openapi.yaml` |
| `AbuseTest`, `SignInLimitsTest` | A caller without an account cannot use up memory, the log or the database connections; the limits can be set |
| `LogPrivacyTest`, `ShopLogPrivacyTest`, `OrderLogPrivacyTest` | No number, OTP, PIN, token, phone key, name, address, PAN, GST number, note or reason in the log |
| `RolesTest` | Who may use each call, for every role. A new call without a row fails the build |
| `OtherShopTest` | An ID of another shop gives `NOT_FOUND` on every call that takes one, and changes nothing (AC-01) |
| `NewShopTest`, `ShopChangeTest`, `PlanTest`, `StartWorkTest` | One shop for each key, also when sent twice at once; a wrong owner number or end date can be corrected; no new work after the plan ends |
| `SettingsTest`, `CaratTest`, `CategoryTest`, `TaxRuleTest`, `UserTest` | GST number checks, versions, dated GST rates, never a shop without an owner |
| `SameMomentTest` | Of two saves of one record at the same moment, one is saved and the other is told |
| `RateTest`, `CustomerTest` | A rate counts only on its own day; unusual rates need a second yes; finding customers in English and Kannada |
| `PreviewTest`, `CalculationsTest`, `DraftTest` | Prices of the SRS example; usual charges, reasons and the staff discount limit; estimates that are not booked follow today's rate |
| `BookingTest` | No booking without today's rate (AC-02); each carat's rate is locked (AC-03, AC-04); a changed total is shown first; 20 bookings at once leave no gap in the numbers |
| `ChangeTest`, `CancelTest`, `StepsTest`, `ProgressTest` | Changes keep the locked rate and every earlier estimate; the steps of items and orders |
| `GoldsmithTest` | A goldsmith sees only the work they have now, and never a price, a reason or the customer (AC-13) |
| `DiscountTest` | Discounts that staff gave stay within their limit, also when a weight or rate changes; those of the owner never block staff |
| `CompleteTest`, `RepriceTest` | Final price from the real weight at the locked rate, 1,23,534.00 (AC-05); only the owner changes a locked rate |
| `OrderListTest` | Filters, overdue from midnight in India, pages while orders are added |
| `TogetherTest`, `WholeOrderTest` | Two people on one order at the same moment; every save sent twice is done once (AC-14); booked orders can be finished after the plan ends (AC-15) |
| `PaymentTest`, `CashLimitTest`, `PanTest` | Receipts, more than is due, the cash limit for a customer's day and for one order, and the PAN limit |
| `OldGoldTest` | Old gold of the SRS example, 48,000.00; it counts as a payment |
| `BillTest`, `BillNumberTest` | Final bill of SRS 5.2 with GST, HSN and the amount in words; later changes of the shop do not reach it (AC-05, AC-16 to AC-18); 40 bills at once without gap or repeat; a new year starts at midnight in India |
| `ActiveBillTest`, `CancelBillTest` | Nothing on a billed order changes; the owner cancels a wrong bill in time and it is billed again (AC-11) |
| `HandoverTest`, `AfterHandoverTest` | Only billed and paid, or on credit that the owner allows; a wrong bill found afterwards |
| `RefundTest`, `ReversalTest`, `CancelWithMoneyTest` | Never more back than is owed; each entry is reversed once; money of a cancelled order is given back or kept |
| `BillingTogetherTest`, `WholeSaleTest`, `BillingPrivacyTest` | Money, bill and handover by two people at the same moment, every save sent twice, after the plan ended, and with nothing personal in the log |
| `MergeTest`, `HideTest` | Two records of one person become one, with all orders, money and one cash limit; hiding erases the details everywhere but in issued records, and not while anything is open |
| `CustomerPageTest`, `SearchTest`, `DocumentNumberTest` | What a customer ordered and owes; finding people, and orders by any number on their papers, also by a cancelled bill or an earlier prefix |
| `CustomerRulesTest`, `EraseRulesTest`, `OldDetailsTest` | Details in issued records are erased only for hidden customers, on the day the years are over, and by one database function that keeps at least 7 years |
| `DirectoryTogetherTest`, `DirectoryPrivacyTest` | A record merged or hidden while somebody else uses it; no name, number or search text in the log |
| `StartupTest`, `DevSecretsCheckTest` | The server refuses to start unsafely |
| `SetupAccountsTest`, `CleaningTest` | First administrator, review account, deletion of old rows |
| `ArchitectureTest` | Module boundaries (Spring Modulith), SQL names only its own module's tables, pricing has no database dependency |

## Decisions made while building

- Row level security is enabled, not forced, so the owner role (migrations, test fixtures) is not bound by it.
  The server's role owns no table and is always bound.
- `session` carries `tenant_id` so its shop link is a normal composite link.
- Document numbers queue for an advisory lock before the counter row. Waiting for the row alone has no order, and under
  load a bill could wait until many later ones had passed it.
- Hiding a customer leaves issued bills as they are. Later, only the database function `erase_old_details` can erase the copy
  in them: the server's role has no right to change it.
- No default privileges: a table added later is closed until its migration grants it.

## Not built yet

The SMS provider, photos, PDF documents and the Kannada check, the Flutter app, sales,
repairs, credit notes, reports, hosting and launch tests. Each is its own sub-project (spec section 1).
