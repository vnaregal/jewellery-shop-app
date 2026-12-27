# Shop Setup, Rates and Customers: Design Spec

*Sub-project 3 of the Jewellery Shop App | 27 December 2026*
*Sources: SRS 2.6 (4.1, 4.2, 4.3), LLD 1.0 (3, 5.2, 7.6, 8.1, 8.3, 8.4, 8.10, 11.3, Appendix A). Builds on the server
foundation and sign-in.*

## 1. Purpose

The platform administrator creates a shop and its owner. The owner sets it up, adds users and enters the day's gold
rate. Staff record customers. After this part a shop has everything that taking an order needs.

## 2. Scope

**In**
- All calls of LLD 8.3: plans, shops, renewal, blocking, changing an owner's number.
- From LLD 8.4: settings, carats, categories, tax rules, users, sign-out of a user, rates, and customers (list, read,
  create, change).
- Audit records for these changes.
- `requireCanStartWork`, for the next part to call.
- The same paths in `server/api/openapi.yaml`.

**Out**
- Merging and hiding customers, customer history, and search by document number: next part, with orders.
- The daily "check plans" task, app screens, and the ideas in `docs/Future_Enhancements.md`.
- Entering a rate for an earlier day (L1 is switched off).

## 3. Decisions

| Decision | Choice |
|---|---|
| GST rates of a new shop | None. The owner enters them after the CA confirms them |
| Charges of a new shop | Ornament types exist, with wastage, making rate and minimum at zero |
| Reading carats and ornament types | Owner and staff. The LLD says owner only, but staff need them to take orders. Only the owner changes them |
| Blocked shop | Its people may still sign out, remove their phone and switch to another shop |
| Database changes | New script `V3__shop_setup.sql`. V1 and V2 are published and are not edited |

These were settled while writing this spec and differ from the LLD, or add to it:

| Point | Choice | Why |
|---|---|---|
| Which plan row counts | The one recorded last, not the one with the latest end date | Rows cannot be changed. With the LLD rule, an end date typed as 2036 could never be corrected |
| Owner's own number | An owner cannot change their own number. The platform administrator does it | A typing mistake would hand the shop to a stranger and lock the owner out. FR-SHP-01 gives this to the administrator, "after checking who is asking" |
| Shop with several owners | Changing an owner's number needs `ownerId` when there is more than one active owner. Without it: `OWNER_NEEDED`, with each owner's ID and name | The LLD call does not say which owner |
| New customer | Needs an `Idempotency-Key` | On a weak connection the app sends again, which would save the customer twice |
| Carats and plans | Get a `version` column. A carat's metal and code cannot be changed after adding | LLD 3.1 asks for a version on rows that change. Renaming 22K to 18K would change the meaning of every rate already entered |
| Names already in use | New code `NAME_IN_USE` (409) for plans, carats and ornament types | The LLD has no code for it |

## 4. Structure

| Module | Owns | Does | Uses |
|---|---|---|---|
| `audit` | `audit_log` | `record(…)`, called inside the caller's transaction | `shared` |
| `setup` | `membership`, `shop_settings`, `carat`, `category`, `tax_rule` | Settings, lists, tax rules, users; starting data for a new shop; moving a membership to another number | `shared`, `signin`, `audit` |
| `platform` | `plan`, `tenant`, `subscription`, `platform_audit` | Plans and shops; `requireCanStartWork` | `shared`, `signin`, `setup` |
| `rates` | `daily_rate` | Enter and read rates | `shared`, `signin`, `setup`, `audit` |
| `customers` | `customer` | Customers | `shared`, `signin`, `setup`, `audit` |

- Each module holds its own controllers. `web` needs none of them.
- **`shared` additions:** the mobile number rule (moved from `signin`); GSTIN, PAN and state code checks; money and
  weight text; `ShopDay`, which gives a shop's calendar day in its own time zone and may read `tenant`.
- **`signin` additions:** `personFor(tx, mobile)` returns the person with that number, adding them if new. `app_user`
  stays with `signin`.
- Only `platform` sets a shop that is not the caller's own, through one function, `runForShop`. A test lists its callers:
  creating a shop and changing an owner's number.

## 5. Rules for every call

- **Shop:** from the session, never from the request. Another shop's ID gives `NOT_FOUND`.
- **Numbers** are text. More decimals than the column holds, or a value outside its range, gives `FIELD_INVALID`.
- **PATCH:** a field that is not sent stays as it is. `null` clears an optional field and is refused for a required one.
- **Version:** every PATCH sends `version`; a mismatch gives `VERSION_CHANGED`. The check is part of the UPDATE, so of
  two saves at the same moment only one succeeds.
- **Text** is trimmed, has a length limit in the OpenAPI file, and may not hold control characters. Line breaks are
  allowed in addresses only.
- **Lists** use `limit` and `cursor` as in LLD 8.1. Carats, categories, tax rules, plans and users are short, and are
  returned whole.
- **Warnings** do not stop a save. They come back in `warnings`.

## 6. Platform administrator

- **Plans:** list, add and change. A plan that is switched off cannot be given to a shop, but shops that have it keep it.
- **Shop list:** name, status, plan and end date, sorted by name; filters `status` and `text` (part of the shop name).
  No business data.
- **New shop:** one transaction saves the shop, plan dates, settings, starting data, owner and `platform_audit` row.
  - The `Idempotency-Key` becomes the shop's ID, because `request_key` needs a member and the administrator has none.
    The audit row keeps a hash of the request. The same key and details return the shop already made; other details
    give `KEY_REUSED`. Two at the same moment: the second waits, then returns the first one's shop.
  - An owner's number that is already known is linked to that person, who then sees both shops.
  - Starting data:

| Item | Values |
|---|---|
| Carats (gold) | 24K 999.0, 22K 916.0, 18K 750.0 |
| Ornament types | Chain ಸರ, Ring ಉಂಗುರ, Necklace ಹಾರ, Earrings ಕಿವಿಯೋಲೆ, Bangle ಬಳೆ, Pendant ಪದಕ. HSN 7113, all charges 0 |
| Settings | Legal name = shop name, bill prefix `INV`, repair SAC `998722`, the rest as the database defaults |

- **Changing a shop:** one of these in each call. Sending both gives `FIELD_INVALID`.
  - *Status:* block or reactivate, with a reason (`REASON_NEEDED`). Blocking stops its people on their next request.
  - *Plan:* `planId`, `startsOn`, `endsOn` add a new row. The end date cannot be before the start date.
- **Owner's number:** needs a reason. Works as in 7.4, and is recorded in `platform_audit`.
- **`requireCanStartWork`:** `PLAN_EXPIRED` when the shop's day is after the end date. The end date itself is allowed.
  `signin` shows the same date, so its query changes to the same rule.

## 7. Shop setup

### 7.1 Settings

- Owner only. All fields of `shop_settings` except `late_sale_days`, which stays 0 while L1 is switched off.
- **GSTIN:** made upper case. Wrong format: `GSTIN_FORMAT`. Wrong check character, or a state other than the shop's:
  saved with the warning `GSTIN_CHECK`. Blank means the shop is not registered.
- **PAN:** when blank, it is filled from the GSTIN. When the GSTIN changes, a PAN that came from the old one changes too.
- **State code:** 01 to 38, or 97.
- **Bill prefix:** 1 to 3 letters or digits, made upper case.
- The answer has `setupMissing`, so the app can guide the owner:

| Value | When |
|---|---|
| `GST_RATES` | The shop has a GSTIN, and a rate for one of the parts in 7.3 is not in force today |
| `MAKING_CHARGES` | An active ornament type has making rate and minimum both 0 |
| `HSN` | The shop has a GSTIN, and an active ornament type has no HSN |
| `REPAIR_SAC` | The shop has a GSTIN and no SAC |

### 7.2 Carats and ornament types

- Used ones are switched off, never deleted. A switched-off carat or type cannot be chosen for new work.
- Carat: fineness, order in the list and active can be changed.
- Type: HSN is 4, 6 or 8 digits. Percent wastage is at most 100.

### 7.3 Tax rules

- A rule has work type, part of the price, GST percent and start date. The start date is today or later
  (`DATE_IN_PAST`), so a bill already made is never affected.
- Parts: `JEWELLERY` has METAL, MAKING, STONE, HALLMARK and OTHER; `REPAIR` has LABOUR, METAL, PARTS and OTHER. Any other
  pair gives `FIELD_INVALID`.
- The rule in force is the latest one started. For two with the same date, the one added last. A mistake is therefore
  corrected by adding a rule with the same date.

### 7.4 Users

- **Add:** name, number and role. A number already in this shop gives `MOBILE_IN_USE`, also when that user is
  deactivated. `params` then has their ID and `active`, so the app can offer to reactivate them.
- **Change number:** only this shop's membership moves to the person with the new number. The old number loses this
  shop on its next request. That person's other shops do not change.
- **Deactivate, change role:** apply on the user's next request.
- **`LAST_OWNER`:** a change that leaves no active owner is refused. The rows of all active owners are locked in a fixed
  order first, so two owners who remove each other at the same moment cannot both succeed.
- **Sign out:** sets `signed_out_at`. The user needs a new OTP for this shop on every phone.

### 7.5 Blocked shops

With a session in a blocked shop, only `/auth/logout` and `/auth/select-shop` work. All other calls still give
`SHOP_BLOCKED`.

## 8. Rates

- **Enter:** the server sets the day, time and member. Every entry is kept. Staff may enter rates only when the setting
  allows it (`NOT_ALLOWED`); it is read in the same transaction. A switched-off carat gives `FIELD_INVALID`.
- **Over 10% different** from the last entry for that carat, whatever its day: `RATE_UNUSUAL` with that rate, unless
  `confirmBigChange` is true. Exactly 10% is allowed. A first entry has nothing to compare with.
- **Current:** one line for each active carat, with today's latest entry, or `entered: false`. Yesterday's rate is never
  returned as current.
- **History:** newest first, by carat and dates.
- `rates` offers the next part a function that returns today's rate and its ID, or `RATE_MISSING`.

## 9. Customers

- Name is required; everything else in `customer` is optional. Mobile numbers follow the Indian rule used at sign-in.
- `messageConsent` is sent as true or false. The server records when it was given, and clears that when it is withdrawn.
- **GSTIN** as in 7.1, compared with the customer's state, or the shop's when that is blank. A wrong **PAN** format gives
  `FIELD_INVALID`.
- **Repeated mobile:** saved, with the warning `MOBILE_EXISTS` and up to 5 matching customers (ID and name). A change
  gives the warning only when the number itself changes.
- **Search:** text of digits finds mobile numbers containing it; other text finds names containing it, in any letter
  case. `%` and `_` are ordinary characters. Merged and hidden customers are left out.
- Lists show name, mobile and address. PAN and GSTIN are only in the single-customer answer.

## 10. Audit and privacy

- `audit_log` rows are written for rates, settings, carats, types, tax rules, and users with their numbers, in the same
  transaction as the change. They hold only the changed fields, without PAN. As in LLD 11.3, customer edits are not
  audited.
- A GSTIN contains the PAN, so its audit value shows only the state code and the last 3 characters.
- `platform_audit` rows are written for every change in section 6.
- Logs never hold names, numbers, addresses, PAN or GSTIN.

## 11. Database changes

`V3__shop_setup.sql` adds `carat.version` and `plan.version`. No new table, and no change to permissions.

## 12. Tests

Over HTTP against the real server and PostgreSQL 18, with a clock the test controls.

| Test | Proves |
|---|---|
| Every path with an ID, called with another shop's ID: `NOT_FOUND` and nothing changed. A new path without this test fails the build | AC-01 |
| Every call with each role that may not use it | Roles |
| Create a shop; its owner signs in with OTP, sets it up and enters a rate | The whole path |
| Create twice, one after the other and at the same moment; same key with other details | One shop |
| New shop fails half-way | Nothing is left behind |
| Two saves at the same moment on each kind of record with a version | Nothing is overwritten |
| Two owners deactivate each other at the same moment, 20 times | `LAST_OWNER` |
| Number moved: old phone refused, new number signs in, other shop still works | FR-SHP-05 |
| GSTIN: known good numbers, each kind of mistake, another state | FR-SHP-08 |
| Plan ending yesterday, today and tomorrow, around midnight in India; wrong end date corrected | FR-SHP-04 |
| Rate entered at 23:59 is not current at 00:00; second entry the same day wins | FR-RATE-02, 03 |
| Rate 10% and just over 10% different, up and down | L5 |
| Tax rule yesterday, today, tomorrow; two for the same date | 7.3 |
| Search with `%`, `_`, part of a number, Kannada text | 9 |
| Blocked shop: sign out, remove phone and switch work, others do not | 7.5 |
| Logs and audit rows searched for names, numbers, PAN and GSTIN | 10 |
| OpenAPI paths and answers; table ownership; module order | Existing checks, extended |

The audit rows must hold a user's number when it is changed, so that test searches them only for PAN and GSTIN.

## 13. Risks

- **GST rates** wait for the CA. Until they are entered, a registered shop cannot make a correct bill. `GST_RATES` in
  `setupMissing` shows this, and the billing part must refuse to bill without them.
- **Kannada names** of the ornament types need checking by a Kannada reader. The owner can change them.

## 14. Done when

All tests in section 12 and all earlier tests pass with `clean verify`, and the README shows how to create a shop and
enter a rate with `curl`.
