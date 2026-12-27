# Shop Setup, Rates and Customers Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The platform administrator creates a shop and its owner; the owner sets it up, adds users and enters rates; staff record customers.

**Architecture:** Five new modules (`audit`, `setup`, `platform`, `rates`, `customers`), each owning its tables and controllers. Each call runs in one `TenantTx` for the caller's shop, or `PlainTx` for platform tables. Request bodies are read by one shared reader, `Fields`, so that create and change use the same rules, and a field that is not sent keeps its value.

**Tech Stack:** The existing server stack. No new dependency.

**Spec:** `docs/superpowers/specs/2026-12-27-shop-setup-design.md`. Detail: `TECH/Jewellery_App_LLD_v1.0.md` sections 5.2, 7.6, 8.1, 8.3, 8.4, 8.10, 11.3, Appendix A.1 to A.3. Where they differ, the spec wins (its section 3 lists the differences).

## Global Constraints

- Work on branch `feature/shop-setup`. V1 and V2 are published and are not edited; changes go in `V3__shop_setup.sql`.
- Tests: `./server/test-fast.sh` for everything, `./server/test-fast.sh -Dtest=Name` for one class. Docker must be running.
- The shop comes from `Principal.tenantId()`, never from the request. Another shop's ID gives 404 `NOT_FOUND`.
- Money, weight and percent are JSON text. Dates are `2026-12-27`.
- Time comes only from the injected `Clock`, never from SQL `now()` or a column default. "Today" comes only from `ShopDay`.
- No nested transactions. `app.user_id` and `app.tenant_id` are never set in the same one.
- A PATCH checks `version` inside its UPDATE. No row updated means `VERSION_CHANGED` (409), or `NOT_FOUND` when the ID is not there.
- A PATCH that changes nothing answers 200, keeps the version and writes no audit row.
- A module's SQL names only its own tables and its entries in `module-reads.properties`.
- Every new call is added to `server/api/openapi.yaml` in the same task, with an example for each body and every status it can give.
- Never log a name, mobile number, address, PAN, GSTIN or request body. PAN is never in an audit row.
- Commit messages end with `Co-Authored-By: Claude Opus 5.6 <noreply@anthropic.com>`.

## Review Focus

1. A price typed as `10,300`, `1e5`, `೧೦೩೦೦` or sent as a JSON number: refused as `FIELD_INVALID`, never saved as another value (Task 1).
2. A GSTIN or PAN typed in small letters or with spaces around it is accepted and stored in capitals (Task 3).
3. A user saved with the number they already have, typed differently, is not a number change (Task 6).
4. Customers are added while someone scrolls the list: no customer is shown twice or left out (Task 10).
5. The answer to "create shop" is lost, and the administrator tries again the next day with the same key: the same shop comes back (Task 7).

---

### Task 1: Shared tools and a contract check that knows path parameters

**Files:**
- Create: `db/migration/V3__shop_setup.sql`; in `shared/`: `input/Fields.java`, `input/Cursor.java`, `input/GstNumber.java`, `input/IndianStates.java`, `time/ShopDay.java`, `request/RequestId.java`, `idempotency/OncePerKey.java`
- Move: `signin/internal/Mobile.java` to `shared/input/Mobile.java`
- Modify: `web/RequestIdFilter.java`, `web/ErrorAnswers.java`, `testsupport/Contract.java`, `testsupport/HttpTest.java`, `module-reads.properties` (`shared=tenant`)
- Test: `shared/input/{FieldsTest,CursorTest,GstNumberTest}.java`, `shared/time/ShopDayTest.java`, `shared/idempotency/OncePerKeyTest.java`, `web/ContractTest.java`

**Interfaces (produces):**
- `Fields.of(JsonNode body)`: refuses anything but an object. Each reader takes the field name and the present value (`null` when creating), and returns the present value if the field was not sent:
  - `String text(String name, String now, int max, Need need)`, `address(…)` (also allows line breaks), `matching(String name, String now, Pattern p, Need need)`, `mobile(…, Need)`
  - `BigDecimal decimal(String name, BigDecimal now, int whole, int decimals, Need need)`: 0 or more, ASCII digits with an optional point
  - `Integer integer(String name, Integer now, int min, int max)`, `Boolean flag(String name, Boolean now)`, `LocalDate date(…)`, `UUID id(…)`, `<E extends Enum<E>> E choice(String name, E now, Class<E> type)`, `List<String> lines(String name, List<String> now, int maxLines, int maxLength)`. These are all required.
  - `boolean sent(String name)`, `int version()`, `void refuse(String name)`, `void check()`, which throws one `FIELD_INVALID` naming every bad field: `REQUIRED` if missing or null, else `INVALID`.
  - `enum Need { REQUIRED, OPTIONAL }`. Blank text counts as null.
- `Cursor.write(String... parts) -> String`, `Cursor.read(String cursor, int parts) -> List<String>`; a bad one gives `FIELD_INVALID` on `cursor`. `Cursor.limit(Integer asked) -> int`: 30 by default, 1 to 100.
- `GstNumber.parse(String typed) -> GstNumber`, throwing 400 `GSTIN_FORMAT`; `value()`, `stateCode()`, `pan()`, `boolean checkCharacterRight()`, `String masked()` (state code, `…`, last 3 characters).
- `IndianStates.isValid(String code)`: 01 to 38 and 97.
- Bean `ShopDay`: `LocalDate today(JdbcClient tx, UUID tenantId)`.
- `RequestId.current() -> String`, the number in the log context.
- `OncePerKey.run(JdbcClient tx, UUID tenantId, UUID memberId, String keyHeader, String route, JsonNode body, Supplier<Object> work) -> String` JSON answer, using `RequestKeys`. A missing or wrong header gives `FIELD_INVALID` on `Idempotency-Key`. `KeyReusedException` answers 409 `KEY_REUSED`.
- `ApiException.notFound()` and `ApiException.versionChanged()`.
- Tests: `Contract.check` matches `/customers/{id}` to a real path and ignores the query string. `HttpTest.save(String path, String token, UUID key, Object body)` sends an `Idempotency-Key`.

- [ ] **Step 1: Failing tests.**
  - `FieldsTest`: absent keeps the present value; null clears OPTIONAL and is `REQUIRED` for REQUIRED; two bad fields are both named; Review Focus 1: `"10,300"`, `"1e5"`, `"೧೦೩೦೦"`, `"-1"`, `"1.234"` with 2 decimals, and the number `10300` are `INVALID`, while `"10300"` and `"10300.50"` are accepted; text over the limit, or with a zero character or a line break, is `INVALID`; an array as the body is `FIELD_INVALID`; Kannada text and the joiner character U+200D are kept unchanged.
  - `GstNumberTest`: `27AAPFU0939F1ZV` is right, has state 27 and PAN `AAPFU0939F`; `27AAPFU0939F1ZA` parses with a wrong check character; 14 characters, `27AAPFU0939F1YV` and `AAAAPFU0939F1ZV` give `GSTIN_FORMAT`; `masked()` does not contain the PAN.
  - `CursorTest`: round trip with Kannada text; garbage and the wrong number of parts are refused; limits 0 and 101 are refused.
  - `ShopDayTest`: at 18:29 UTC it is the same day in India, at 18:30 the next.
  - `OncePerKeyTest`: the second run returns the first answer without doing the work; other details throw `KeyReusedException`; work that throws leaves the key free.
  - `ContractTest.pathParametersAreChecked`: an answer to `/api/v1/things/<uuid>?limit=1` is checked against a small in-memory document with `/things/{id}`. Give `Contract` a package-private constructor that takes the document.
- [ ] **Step 2:** `./server/test-fast.sh -Dtest='FieldsTest,GstNumberTest,CursorTest,ShopDayTest,OncePerKeyTest,ContractTest'`. Expected: compile failure on the missing classes.
- [ ] **Step 3: Implement.** V3: `ALTER TABLE carat ADD version int NOT NULL DEFAULT 0;` and the same for `plan`. GSTIN pattern: `[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]`. Check character: for each of the first 14 characters take its value in `0-9A-Z`, times 1 and 2 in turn starting with 1; add the quotient and remainder by 36; the check value is `(36 - sum % 36) % 36`.
- [ ] **Step 4:** `./server/test-fast.sh`. Expected: PASS, all earlier tests included.
- [ ] **Step 5: Commit** `feat(shared): request fields, GST number, shop day and once-only saves`.

---

### Task 2: Sign-in changes: blocked shops, plan date, people

**Files:**
- Modify: `signin/SignIn.java`, `signin/internal/PeopleReader.java`, `web/TokenFilter.java`, `web/SecurityConfig.java`, `api/openapi.yaml`
- Create: `signin/People.java`
- Test: `signin/BlockedShopTest.java`, `signin/PeopleTest.java`, `signin/SessionTest.java`

**Interfaces:**
- Produces: bean `People.personFor(JdbcClient tx, String mobile) -> UUID` (finds or adds, inside the caller's transaction) and `People.mobiles(JdbcClient tx, Collection<UUID> userIds) -> Map<UUID, String>`.
- Changes: `SignIn.resolve(String token, boolean alsoBlocked)`.

- [ ] **Step 1: Failing tests.**
  - `BlockedShopTest`, with a person in shops A and B and a session in A, then A blocked: `/me` and `/auth/refresh` give 403 `SHOP_BLOCKED`; `/auth/select-shop` to B is 200 and `/me` then shows B; to A it is still `SHOP_BLOCKED`; `/auth/logout` with `removePhone` true and false is 204, and with true the PIN then gives `OTP_NEEDED`.
  - `BlockedShopTest.deactivatedPersonStillRefused`: a deactivated membership in a blocked shop gives `SESSION_ENDED` for all of these.
  - `SessionTest.planEndIsTheOneRecordedLast`: rows ending 2036-01-01 and then, recorded later, 2027-12-31: `/me` shows 2027-12-31.
  - `PeopleTest`: a new number adds one person; a known one returns the same ID; 10 calls for one new number at the same moment return one ID.
- [ ] **Step 2:** Run these classes. Expected: FAIL.
- [ ] **Step 3: Implement.** The plan date is the row with the latest `recorded_at`, then `id`. `personFor` inserts with `ON CONFLICT (mobile) DO NOTHING`, then selects.
- [ ] **Step 4:** `./server/test-fast.sh`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(signin): leave a blocked shop, and look up or add a person`.

---

### Task 3: Audit and shop settings

**Files:**
- Create: `audit/{package-info,Audit}.java`; `setup/{package-info,SettingsController,ShopSettings}.java`, `setup/internal/SettingsStore.java`
- Modify: `module-tables.properties`, `api/openapi.yaml`, `testsupport/Fixtures.java`, `testsupport/HttpTest.java`
- Test: `setup/SettingsTest.java`

**Interfaces:**
- Consumes: `Fields`, `GstNumber`, `IndianStates`, `RequestId`, `Principal`.
- Produces:
  - `Audit.record(JdbcClient tx, UUID tenantId, UUID memberId, String action, String entity, UUID entityId, Map<String,?> before, Map<String,?> after, String reason)`. It keeps only entries that differ, drops the key `pan`, and masks `gstin`.
  - `ShopSettings.stateCode(JdbcClient tx) -> String` and `ShopSettings.staffCanEnterRates(JdbcClient tx) -> boolean`, for other modules.
  - `Warning(String code, String field, List<Match> matches)` with `Match(UUID id, String name)` in `shared/input`; `matches` is empty except for `MOBILE_EXISTS`.
  - Tests: `HttpTest.newShop() -> Shop(UUID id, String ownerMobile, String owner)`, where `owner` is a token; it has settings (state 29, no GSTIN), carats 24K, 22K, 18K and type Chain. `HttpTest.addMember(UUID shop, String role) -> String` token.
- Calls: `GET /settings`, `PATCH /settings` (OWNER). Answer: all fields except `lateSaleDays`, plus `version`, `setupMissing` and, after a PATCH, `warnings`.

- [ ] **Step 1: Failing tests** in `SettingsTest`:
  - `readAndChange`: change phone and terms only; the rest stays; the version goes up by 1; one audit row `SETTINGS_CHANGED` holds only those two fields and the answer's `X-Request-Id`.
  - `nothingChanged`: only `version` sent: 200, same version, no audit row.
  - `oldVersion` is 409 `VERSION_CHANGED`; `twoAtOnce`: two saves with one version give one 200 and one 409.
  - `gstin` (Review Focus 2): ` 27aapfu0939f1zv ` is stored in capitals and PAN becomes `AAPFU0939F`; wrong format 400 `GSTIN_FORMAT`; wrong check character saves with `GSTIN_CHECK`; state 27 in a state 29 shop saves with `GSTIN_CHECK`; null clears it.
  - `panFollowsTheGstin`: a PAN taken from the old GSTIN changes with it; a PAN the owner typed stays; null clears both.
  - `refused`: prefix `ABCD` and `A-`; 6 terms; state `39`; `cashLimitAction` `MAYBE`; `lateSaleDays` sent: each is `FIELD_INVALID` naming the field. Prefix `slj` is stored as `SLJ`.
  - `auditHidesPan`: after changing GSTIN and PAN, no audit row of this shop contains the PAN.
  - `setupMissing`: without a GSTIN only `MAKING_CHARGES`; with one, also `GST_RATES` and `REPAIR_SAC` when they are empty, and `HSN` when a type has none.
- [ ] **Step 2:** Run. Expected: FAIL.
- [ ] **Step 3: Implement.** `Fields.refuse` handles `lateSaleDays`. The audit action names used in this plan: `SETTINGS_CHANGED`, `CARAT_ADDED`, `CARAT_CHANGED`, `CATEGORY_ADDED`, `CATEGORY_CHANGED`, `TAX_RULE_ADDED`, `USER_ADDED`, `USER_CHANGED`, `USER_SIGNED_OUT`, `RATE_ENTERED`.
- [ ] **Step 4:** `./server/test-fast.sh`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(setup): shop settings with GST checks and an audit trail`.

---

### Task 4: Carats and ornament types

**Files:** Create `setup/{CaratController,CategoryController,Carats}.java`, `setup/internal/{CaratStore,CategoryStore}.java`. Modify `api/openapi.yaml`. Test: `setup/CaratTest.java`, `setup/CategoryTest.java`

**Interfaces:**
- Produces: `Carats.all(JdbcClient tx) -> List<Carat>` in list order, `Carats.find(JdbcClient tx, UUID id) -> Optional<Carat>`; `Carat(UUID id, String metal, String code, BigDecimal fineness, int sortOrder, boolean active, int version)`.
- Calls: `GET` (OWNER, STAFF), `POST` and `PATCH /{id}` (OWNER) on `/settings/carats` and `/settings/categories`. Lists include switched-off entries, with `active`.

- [ ] **Step 1: Failing tests.**
  - `CaratTest`: add 14K 585.0; the same metal and code again is 409 `NAME_IN_USE`; the same code for SILVER is allowed; fineness 0, `1000` and `916.55` are refused; sending `code` or `metal` in a PATCH is `FIELD_INVALID`; switching off keeps it in the list; old version 409; staff read but get 403 `NOT_ALLOWED` for POST; a goldsmith cannot read; each change has its audit row.
  - `CategoryTest`: add with a Kannada name; duplicate English name 409 `NAME_IN_USE`, by POST and by PATCH; HSN `7113`, `711319`, `71131910` accepted, `711` and `71131` refused; `PERCENT` 100 accepted, `100.001` refused, also when only `wastageType` changes from GRAMS while the value is above 100; `GRAMS` 150 accepted; old version 409; roles as for carats; audit rows.
- [ ] **Step 2:** Run. Expected: FAIL.
- [ ] **Step 3: Implement.** Turn `DuplicateKeyException` into `NAME_IN_USE` outside the transaction.
- [ ] **Step 4:** `./server/test-fast.sh`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(setup): carats and ornament types`.

---

### Task 5: Tax rules

**Files:** Create `setup/{TaxRuleController,TaxRules}.java`, `setup/internal/TaxRuleStore.java`. Modify `setup/internal/SettingsStore.java`, `api/openapi.yaml`. Test: `setup/TaxRuleTest.java`

**Interfaces:**
- Consumes: `ShopDay`.
- Produces: `TaxRules.inForce(JdbcClient tx, LocalDate day) -> Map<Part, BigDecimal>`, without the parts that have no rate; `enum Part` with `workType()` and `component()`: JEWELLERY with METAL, MAKING, STONE, HALLMARK, OTHER; REPAIR with LABOUR, METAL, PARTS, OTHER.
- Calls: `GET /settings/tax-rules` returns every rule, newest start first, each with `inForce`; `POST` adds one (both OWNER).

- [ ] **Step 1: Failing tests** in `TaxRuleTest`:
  - `startDate`: yesterday 400 `DATE_IN_PAST`; today and tomorrow accepted; "today" is the Indian day at 20:00 UTC.
  - `latestStartedWins`: rules from today and tomorrow: today's is in force, and the other after the clock moves on a day.
  - `sameDateLastAddedWins`.
  - `refused`: JEWELLERY with LABOUR; REPAIR with MAKING; percent `100.01`, `-1`, `3.005`.
  - `setupComplete`: a shop with a GSTIN has `GST_RATES` in `setupMissing` with 8 of the 9 parts, and not with all 9; a rule that starts tomorrow does not count today.
  - `auditRow` is `TAX_RULE_ADDED`.
- [ ] **Step 2:** Run. Expected: FAIL.
- [ ] **Step 3: Implement.** Order by `effective_from DESC, id DESC`.
- [ ] **Step 4:** `./server/test-fast.sh`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(setup): GST rates by date`.

---

### Task 6: Users

**Files:** Create `setup/{UserController,Members}.java`, `setup/internal/MemberStore.java`. Modify `api/openapi.yaml`. Test: `setup/UserTest.java`

**Interfaces:**
- Consumes: `People`, `Audit`.
- Produces: `Members.addOwner(JdbcClient tx, UUID tenantId, String name, String mobile) -> UUID`; `Members.moveToNumber(JdbcClient tx, UUID memberId, String mobile)`, which throws `MOBILE_IN_USE`; `Members.activeOwners(JdbcClient tx) -> List<Owner(UUID id, String name)>`, by ID.
- Calls (OWNER): `GET /users`, `POST /users`, `PATCH /users/{id}` with name, mobile, role, active, version; `POST /users/{id}/sign-out` answers 204. A user has `id, name, mobile, role, active, version`.

- [ ] **Step 1: Failing tests** in `UserTest`:
  - `addedUserSignsIn`; `personInTwoShops`: a number known from shop B is added to A, and the person can choose either.
  - `numberInUse`: 409 `MOBILE_IN_USE`; for a deactivated user `params` has `userId` and `active` false.
  - `numberMoved` (FR-SHP-05): the old phone gives `SESSION_ENDED` in this shop and still opens its other shop; the new number signs in with the same membership ID; the audit row has both numbers.
  - `sameNumberIsNoChange` (Review Focus 3): the present number typed as `0…` with spaces, sent with a new name, changes only the name.
  - `ownNumberRefused`: an owner's own number is 403 `NOT_ALLOWED`; another owner's is allowed.
  - `deactivated` and `roleChanged` apply on the user's next request; reactivated works again.
  - `lastOwner`: deactivating or changing the role of the only active owner is 409 `LAST_OWNER`; a deactivated second owner does not count.
  - `ownersRemoveEachOther`: 20 rounds of two owners deactivating each other at the same moment; each round leaves exactly one active owner.
  - `signOut`: the user's phones give `SESSION_ENDED` here, and their PIN no longer offers this shop until a new OTP; other shops still work.
  - Old version 409; role `PLATFORM_ADMIN` refused as `FIELD_INVALID`; staff get 403.
- [ ] **Step 2:** Run. Expected: FAIL.
- [ ] **Step 3: Implement.** Before a change that takes an owner away: `SELECT id FROM membership WHERE role = 'OWNER' AND active ORDER BY id FOR UPDATE`, then count the others. `signed_out_at` is the clock's time.
- [ ] **Step 4:** `./server/test-fast.sh`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(setup): users, number changes and sign-out`.

---

### Task 7: Plans and creating a shop

**Files:**
- Create: `platform/{package-info,PlanController,ShopController,Shops}.java`, `platform/internal/{PlanStore,ShopStore,ForShop,PlatformAudit}.java`, `setup/NewShop.java`
- Modify: `module-tables.properties`, `api/openapi.yaml`, `ArchitectureTest.java`
- Test: `platform/PlanTest.java`, `platform/NewShopTest.java`

**Interfaces:**
- Consumes: `Members.addOwner`, `Fields`, `GstNumber`, `TenantTx`, `PlainTx`.
- Produces: `NewShop.start(JdbcClient tx, UUID tenantId, Details details)` in `setup`, writing settings, carats and types; `Details(String name, String address, String stateCode, String phone, String gstin)`. `ForShop.runForShop(UUID tenantId, Function<JdbcClient,T> work)`, the only use of `TenantTx` in `platform`. `PlatformAudit.record(JdbcClient tx, UUID appUserId, UUID tenantId, String action, Map<String,?> before, Map<String,?> after, String reason)`. Actions: `PLAN_ADDED`, `PLAN_CHANGED`, `SHOP_CREATED`, `SHOP_BLOCKED`, `SHOP_REACTIVATED`, `PLAN_RECORDED`, `OWNER_NUMBER_CHANGED`.
- Calls (PLATFORM_ADMIN): `GET, POST /platform/plans`, `PATCH /platform/plans/{id}`, `GET, POST /platform/shops`. A shop in the list has `id, name, status, planId, planName, planEndsOn, version`; the answer to POST adds `warnings`.

- [ ] **Step 1: Failing tests.**
  - `PlanTest`: add, change, switch off; duplicate name 409 `NAME_IN_USE`; old version 409; owner gets 403; audit rows.
  - `NewShopTest`:
    - `ownerCanStart`: after POST the owner signs in with OTP; settings have the shop's name, prefix `INV` and SAC `998722`; the carats are 24K 999.0, 22K 916.0, 18K 750.0; the six types have the Kannada names and HSN 7113 from spec section 6 and charges `0.00`; there are no tax rules.
    - `knownOwner`: a person who owns another shop is offered both.
    - `sameKeyAgain` (Review Focus 5): sent again 25 hours later, it returns the same shop ID, and there is still one shop, one plan row and one owner.
    - `sameKeyOtherDetails` is 409 `KEY_REUSED`; so is the ID of a shop made in another way. `noKey` is `FIELD_INVALID`.
    - `twoAtOnce`: 5 requests with one key at the same moment all return one shop ID.
    - `failsHalfWay`: another connection holds an uncommitted insert of the owner's mobile number for longer than the 3-second lock limit, so adding the owner fails after the shop and settings are written. The answer is 500, and no `tenant`, `subscription`, `shop_settings` or `platform_audit` row has that ID.
    - `refused`: end before start; switched-off or unknown plan (`FIELD_INVALID` on `planId`); wrong GSTIN format. A GSTIN with a wrong check character saves with `GSTIN_CHECK`.
    - `list`: filters by `status` and by part of the name in any letter case, `%` taken as itself; 5 shops with `limit=2` come in 3 pages with none repeated; no address, phone or owner is in the answer.
  - `ArchitectureTest.onlyForShopSetsAShop`: in the `platform` sources only `ForShop.java` names `TenantTx`, and `runForShop(` is called only in `Shops.java`, twice at most.
- [ ] **Step 2:** Run. Expected: FAIL.
- [ ] **Step 3: Implement.** The key is the shop's ID. In one transaction: `INSERT INTO tenant … ON CONFLICT (id) DO NOTHING`; if nothing was added, compare the SHA-256 of the body with `requestHash` in the `SHOP_CREATED` audit row and return the shop, or `KEY_REUSED`. Otherwise add plan row, `NewShop.start`, owner, audit row, in that order, with the owner second to last. The audit row has no owner number.
- [ ] **Step 4:** `./server/test-fast.sh`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(platform): plans and new shops`.

---

### Task 8: Blocking, renewal, owner's number, and the plan check

**Files:** Modify `platform/{ShopController,Shops}.java`, `platform/internal/ShopStore.java`, `api/openapi.yaml`. Create `platform/StartWork.java`. Test: `platform/ShopChangeTest.java`, `platform/StartWorkTest.java`

**Interfaces:**
- Consumes: `Members.moveToNumber`, `Members.activeOwners`, `ForShop`, `ShopDay`.
- Produces: `StartWork.requireCanStartWork(JdbcClient tx, UUID tenantId)`, throwing 403 `PLAN_EXPIRED`.
- Calls (PLATFORM_ADMIN): `PATCH /platform/shops/{id}` with `version` and either `status` and `reason`, or `planId`, `startsOn` and `endsOn`; `PATCH /platform/shops/{id}/owner` with `mobile`, `reason` and optional `ownerId`, answering 204.

- [ ] **Step 1: Failing tests.**
  - `ShopChangeTest`:
    - `blockAndReactivate`: the owner's next request is `SHOP_BLOCKED`, and works after reactivating; no reason is 422 `REASON_NEEDED`; both changes are in `platform_audit` with the reason.
    - `renew`: `/me` shows the new end date; `wrongEndDateCorrected`: 2036 and then 2027 leaves 2027; a switched-off plan is refused for renewal, and a shop that already has it keeps working.
    - `eitherOr`: status and plan together, or neither, is `FIELD_INVALID`; old version 409; unknown shop 404.
    - `ownerNumber`: the old phone gives `SESSION_ENDED`, the new number signs in; the shop's `platform_audit` row has the reason; no reason is 422; a number of another member of the shop is 409 `MOBILE_IN_USE`.
    - `twoOwners`: without `ownerId` 409 `OWNER_NEEDED` with both IDs and names in `params.owners`; with it, only that one changes; an `ownerId` of a staff member or another shop is 404.
  - `StartWorkTest`: plan ending on 20 January in India: allowed at 23:59 that day, `PLAN_EXPIRED` at 00:00; a shop without a plan row is `PLAN_EXPIRED`; every call built so far still works for an expired shop (settings, users and `/me` in this test; rates and customers join in Tasks 9 and 10).
- [ ] **Step 2:** Run. Expected: FAIL.
- [ ] **Step 3: Implement.** Both kinds of change raise `tenant.version`.
- [ ] **Step 4:** `./server/test-fast.sh`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(platform): block, renew and change an owner's number`.

---

### Task 9: Daily rates

**Files:** Create `rates/{package-info,RateController,Rates}.java`, `rates/internal/RateStore.java`. Modify `module-tables.properties`, `api/openapi.yaml`. Test: `rates/RateTest.java`

**Interfaces:**
- Consumes: `Carats`, `ShopSettings.staffCanEnterRates`, `ShopDay`, `Audit`.
- Produces: `Rates.today(JdbcClient tx, UUID tenantId, UUID caratId) -> TodayRate(UUID id, BigDecimal rate)`, throwing 409 `RATE_MISSING` with `params` `carats` (codes) and `date`.
- Calls: `POST /rates` (OWNER, STAFF) with `caratId`, `rate`, `confirmBigChange`; `GET /rates/current` and `GET /rates?carat=&from=&to=&limit=&cursor=` (OWNER, STAFF). An entry has `id, caratId, businessDate, rate, enteredAt, enteredBy`, the last being the member's ID. A line of `/rates/current` has `caratId, metal, code, entered`, and `rate, enteredAt` when entered.

- [ ] **Step 1: Failing tests** in `RateTest`:
  - `enterAndRead`; `secondEntryWins`, with both in the history.
  - `midnight` (FR-RATE-02): entered at 23:59 in India, `entered` is false at 00:00, and `Rates.today` gives `RATE_MISSING` with the code.
  - `bigChange` (L5): last rate 10000.00: 11000.00 and 9000.00 are accepted; 11000.01 and 8999.99 are 422 `RATE_UNUSUAL` with `params.lastRate` `"10000.00"`, and are saved with `confirmBigChange`; the last rate counts also when it is from last week; the first entry needs no confirming.
  - `staffNeedPermission`: 403 `NOT_ALLOWED`, then allowed on the next request after the owner switches it on. A goldsmith cannot read.
  - `refused`: rate `0`, `10,300`; a switched-off carat (`FIELD_INVALID` on `caratId`); another shop's or an unknown carat 404.
  - `switchedOffCaratNotListed` in current, still in the history.
  - `history`: filter by carat and dates, both ends included; pages without repeats.
  - `auditRow` is `RATE_ENTERED` with old and new rate.
- [ ] **Step 2:** Run. Expected: FAIL.
- [ ] **Step 3: Implement.** Unusual when `|new − last| × 10 > last`. Latest is `entered_at DESC, id DESC`. Add rates to the expired-shop test.
- [ ] **Step 4:** `./server/test-fast.sh`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(rates): daily rates`.

---

### Task 10: Customers

**Files:** Create `customers/{package-info,CustomerController}.java`, `customers/internal/CustomerStore.java`. Modify `module-tables.properties`, `api/openapi.yaml`. Test: `customers/CustomerTest.java`

**Interfaces:**
- Consumes: `OncePerKey`, `Fields`, `Cursor`, `Warning`, `ShopSettings.stateCode`.
- Calls (OWNER, STAFF): `GET /customers?text=&limit=&cursor=`, `GET /customers/{id}`, `POST /customers` (needs a key), `PATCH /customers/{id}`. A list entry has `id, name, mobile, address`. One customer has also `deliveryAddress, stateCode, email, pan, gstin, messageConsent, messageConsentAt, version`.

- [ ] **Step 1: Failing tests** in `CustomerTest`:
  - `onlyNameNeeded`; `changeKeepsTheRest`; old version 409.
  - `sameKeyTwice`: one customer and the same answer, one after the other and at the same moment; other details 409 `KEY_REUSED`; no key `FIELD_INVALID`.
  - `repeatedMobile`: saved, with `MOBILE_EXISTS` and the other customer's ID and name; 7 matches show 5; the same number in another shop gives no warning; a PATCH of the address alone gives none.
  - `consent`: true records the time; true again keeps the first time; false clears it.
  - `gstinAndPan`: wrong format `GSTIN_FORMAT`; state compared with the customer's, else the shop's: `GSTIN_CHECK`; PAN `ABCDE1234` is `FIELD_INVALID`.
  - `search`: `98765` finds part of a number, and so does `98765 43210`; `kav` finds `Kavitha`; `ಕವಿ` finds `ಕವಿತಾ`; `%` and `_` find only names that contain them; merged and hidden customers are left out.
  - `pagesWhileAdding` (Review Focus 4): 5 customers, `limit=2`; two more are added after the first page; the next pages show the other 3 once each.
  - `listHasNoPan`: neither PAN nor GSTIN is in a list answer. A goldsmith gets 403.
- [ ] **Step 2:** Run. Expected: FAIL.
- [ ] **Step 3: Implement.** Newest first by `created_at, id`. Text of only digits, spaces, hyphens and `+` is a number: drop the rest, and a leading `0`, or `91` when 12 digits, then look for it inside `mobile`. Escape `\`, `%` and `_`. Add customers to the expired-shop test.
- [ ] **Step 4:** `./server/test-fast.sh`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(customers): add, change and find customers`.

---

### Task 11: Checks across all calls, README, and a real run

**Files:**
- Create: `web/RolesTest.java`, `web/OtherShopTest.java`, `web/ShopLogPrivacyTest.java`
- Modify: `server/README.md` (or the README that holds the sign-in steps)

- [ ] **Step 1: Write the tests.**
  - `RolesTest`: a table in the test gives the roles allowed for each call, written from the spec and not from the code. Its calls must equal `Contract.calls` without the open ones. Every call with every role left out of its row gives 403 `NOT_ALLOWED`.
  - `OtherShopTest` (AC-01): for each documented call outside `/platform` with an ID in its path, and `POST /rates` with its `caratId`, the owner of shop A sends shop B's ID with an otherwise good body. Expect 404 `NOT_FOUND`, and B's row unchanged as text. The covered calls must equal the documented calls with `{`, so a new path without a test fails. `/platform` calls give 404 for an unknown ID.
  - `ShopLogPrivacyTest`: set up a shop and a customer with known name, number, address, PAN and GSTIN, including one refused save of each kind. The captured log contains none of them.
- [ ] **Step 2:** Run them. Expected: PASS, because the earlier tasks built this. Prove that each can fail: allow STAFF on `POST /users`, drop the ID from one UPDATE's `WHERE`, and log one customer name; see the matching test fail each time, and undo it.
- [ ] **Step 3:** README: `curl` steps to create a plan and a shop as administrator, sign in as the owner, and enter a rate. Run them exactly as written against a fresh development database, then remove that database.
- [ ] **Step 4:** From `server/`: `./run-mvn.sh clean verify`. Expected: BUILD SUCCESS.
- [ ] **Step 5: Commit** `test: roles, shop separation and log privacy for every call`.
