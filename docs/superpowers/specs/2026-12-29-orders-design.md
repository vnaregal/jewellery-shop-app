# Orders: Design Spec

*Sub-project 4, step 1 of the Jewellery Shop App | 29 December 2026*
*Sources: SRS 2.6 (3.1, 4.4, 4.8, 5), LLD 1.0 (2, 5, 6, 7.1, 8.1, 8.5, 8.9, 8.10, 11, Appendix A.3). Builds on shop setup.*

## 1. Purpose

Staff make an estimate, book the order at today's gold rate, give the work to goldsmiths, and enter the final weights.
At the end of this step an order is READY with its final price. Step 2 bills it, takes the money and hands it over.

## 2. Scope

**In**
- Price preview; draft orders; booking; adding, changing, repricing and cancelling items; cancelling an order.
- Giving work to a goldsmith, progress with notes, final weights, the goldsmith's own list.
- Order lists with filters for status, overdue and goldsmith.
- Daily deletion of request keys older than 7 days (LLD 5.2, 11.1), left over from shop setup.

**Out**
- Step 2: payments, old gold, bills, handover, refunds on cancelling, merging and hiding customers, customer history,
  and search by order number.
- Part 5: photos and PDFs. Part 7: repairs and sales.

## 3. Decisions

Confirmed by the owner of this project:

| Point | Choice |
|---|---|
| Rate lock (SRS Q1) | Booking alone locks the rate. No advance is needed |
| Photos | Part 5. Notes are text only until then |

Settled in the approved design:

| Point | Choice |
|---|---|
| Registered shop without GST rates | Previews, estimates and final weights are refused with the new code `GST_RATES_MISSING` (409) |
| GST rate changes after booking | Only the gold rate is locked. Final weights use the GST rates of that day, and the bill those of the bill date |
| Cancelling an order in this step | Owner or staff, with a reason. Step 2 adds the owner's approval when money was received |
| Unwanted draft | Can be cancelled. It never takes an order number |
| Goldsmith who was switched off | Cannot be given work |

New in this spec. **Please check these:**

| Point | Choice | Why |
|---|---|---|
| Version | Item calls send the item's `version`, order calls the order's | Someone who acts on an old screen is told, and does not overwrite another person's work |
| `PATCH` on a draft | Needs no `Idempotency-Key`, though the LLD asks for one | The version already stops a second save |
| Repricing by more than 10% | `RATE_UNUSUAL`, and the owner confirms with `confirmBigChange` | The same protection from typing mistakes as daily rates (L5) |
| Item removed from a draft | Kept in the database as CANCELLED, and not shown | The server may not delete work records |
| Promised date in the past | Refused with `DATE_IN_PAST` when it is entered or changed | It would be overdue at once |
| Adding an item after the plan ended | Allowed, as in LLD 7.6 | The order is open work. Only new orders and booking are stopped |
| Customer's name | Not shown to goldsmiths | LLD 8.1 lists what they see, and the name is not in it |

## 4. Structure

| Module | Owns | Does | Uses |
|---|---|---|---|
| `jobs` | `job`, `price_calculation`, `stone_line`, `assignment`, `progress_event` | Locks a job, changes its status, keeps calculations, work given out and history. Repairs and sales will use it too | `shared`, `signin`, `setup`, `pricing`, `audit` |
| `orders` | `order_item`, `estimate_version` | All calls in section 9 | `jobs`, `billing` (numbers only), `customers`, `rates`, `platform` (plan check), `pricing`, `setup`, `audit`, `signin`, `shared` |

- `setup` gains read functions for other modules: ornament type with its usual charges, GST rates as the price code
  needs them, the staff discount limit, whether staff may change charges, and active goldsmiths.
- `customers` gains one: is there a customer with this ID who is not merged or hidden.
- `OncePerKey` stores the answer's status, since some calls here answer 200 and others 201.

## 5. Order and item steps

| Order | Next | When |
|---|---|---|
| DRAFT | BOOKED | Confirmed |
| BOOKED | IN_PROGRESS | Work starts on the first item |
| IN_PROGRESS | READY | Every item that is not cancelled is READY |
| READY | IN_PROGRESS | An item is added |
| Any of these | CANCELLED | Cancelled with a reason. All its items become CANCELLED and work given out ends |

| Item | Next | Who |
|---|---|---|
| PENDING | IN_PROGRESS | Owner, staff, the assigned goldsmith |
| IN_PROGRESS | QUALITY_CHECK | The same |
| QUALITY_CHECK | IN_PROGRESS | Owner, staff. Note needed: `NOTE_NEEDED` |
| QUALITY_CHECK, READY | READY | Owner, staff, by entering final weights. From READY this corrects them |
| Any but CANCELLED | CANCELLED | Owner, staff, with a reason. Not the last one: `LAST_ITEM` |

- Any other step gives `STEP_NOT_ALLOWED`. Items of a draft have no steps.
- When cancelling an item leaves only READY ones, the order becomes READY.
- Every step adds a `progress_event` with person, time, old and new status and note. A note without a step is allowed.
- Nothing can be changed on a cancelled order.

## 6. Price

- `pricing.priceItem` does every calculation. The server ignores a rate sent by the app.
- **Usual charges:** wastage, making rate and minimum come from the ornament type. A different value needs a reason
  (`REASON_NEEDED`) and is allowed to the owner, and to staff when the setting allows it, else `OWNER_ONLY`. The usual
  charges are those at the time the item is added. Later changes to the ornament type do not affect it.
- **Discount:** an amount or a percentage per item. For staff, the total discount on the order may not go above the shop's
  limit: `DISCOUNT_LIMIT`. An owner's discount stays when staff later change something else, but staff cannot raise it.
- **Stones:** one value, or a list whose values are added up. Sending both is refused.
- **GST:** none when the shop has no GST number. Otherwise every jewellery part must have a rate.
- **Order total:** item totals added and rounded to the rupee, saved as `estimate_total`. READY items count with their
  final price and the others with their latest estimate.
- **Every calculation is kept.** A new `estimate_version` is added only when something in the price changed.
- A total too large for its column gives `FIELD_INVALID`.

## 7. Main operations

Each one locks the job row first, then its items (LLD 5.1), in one transaction with its audit row.

| Operation | Checks | Saves |
|---|---|---|
| Create or change a draft | Plan not ended (create). Customer exists. Carats and types are active. Today's rate for each carat | Items, estimates at today's rate, total. Answers `rateLocked: false` |
| Book | DRAFT, plan not ended, today's rates. New total equals `expectedTotal` | Number, locked rate and time per item, new estimate version if the price changed, BOOKED |
| Add item | BOOKED, IN_PROGRESS or READY | Item with today's rate locked, new total |
| Change estimate | Booked, item not READY or CANCELLED | New version at the locked rate |
| Change notes, date or HUID | Item not CANCELLED | Fields only, never the price |
| Give work | Order booked, item not READY or CANCELLED, active goldsmith | The earlier one ends in the same moment |
| Final weights | Section 5 | Final calculation at the locked rate, HUID, READY |
| Reprice | Owner, reason, booked, item not CANCELLED | New locked rate and estimate version. A READY item also gets a new final price |

- **Booking after a rate change:** `TOTAL_CHANGED` with the new total and each item's new price. Nothing is saved. The app
  shows them, and sends the new total when the customer agrees.
- **Two people book the same draft:** the second gets `VERSION_CHANGED`, and no number is lost.
- **Missing rates** are reported together, with the code of every carat that needs one.

## 8. Goldsmiths

- They see only items given to them now, in orders that are not cancelled. Any other ID gives `NOT_FOUND`.
- Their answers are separate records: order number, ornament type, carat, description, design notes, expected and actual
  weights, promised date, status, and the item's steps and notes. No price, rate, charge, discount or customer detail.
- Reasons for repricing, changed charges and cancelling are never shown to them.
- When the item is given to someone else, their next request for it is refused.
- Notes are free text. The app will remind staff that goldsmiths can read them.

## 9. Calls

O owner, S staff, G goldsmith. **K** needs an `Idempotency-Key`.

| Call | Who | Sent | Special answers |
|---|---|---|---|
| POST /calculations/preview | O, S | items | Prices and total. Nothing is saved |
| GET /orders | O, S | status, overdue, goldsmithId, limit, cursor | Newest first |
| GET /orders/{id} | O, S | | Order, items, prices, estimate versions, steps |
| POST /orders | O, S **K** | customerId, items | PLAN_EXPIRED, RATE_MISSING |
| PATCH /orders/{id} | O, S | version, customerId, items | Draft only. Items with an `id` are changed, without one added, and left out ones removed |
| POST /orders/{id}/confirm | O, S **K** | version, expectedTotal | TOTAL_CHANGED, RATE_MISSING, PLAN_EXPIRED |
| POST /orders/{id}/cancel | O, S **K** | version, reason | |
| POST /orders/{id}/items | O, S **K** | version, one item | RATE_MISSING |
| PATCH /orders/{id}/items/{itemId} | O, S | version, description, designNotes, promisedOn, huid | |
| POST …/items/{itemId}/estimates | O, S **K** | version, weights, charges, reason | DISCOUNT_LIMIT, OWNER_ONLY |
| POST …/items/{itemId}/assign | O, S | version, goldsmithId or null | |
| POST …/items/{itemId}/progress | O, S, G **K** | version, newStatus, note | STEP_NOT_ALLOWED, NOTE_NEEDED |
| POST …/items/{itemId}/complete | O, S **K** | version, actual weights, stones, charges, huid, reason | As for estimates |
| POST …/items/{itemId}/reprice | O **K** | version, newRate, reason, confirmBigChange | RATE_UNUSUAL |
| POST …/items/{itemId}/cancel | O, S **K** | version, reason | LAST_ITEM |
| GET /jobs/assigned | G | status, limit, cursor | Items as in section 8, earliest promised date first |
| GET /jobs/assigned/{itemId} | G | | One item with its steps. Not in the LLD |

- An order has 1 to 30 items. Field rules, versions, warnings and lists follow shop setup, section 5.
- An order is overdue when it is BOOKED or IN_PROGRESS and an item that is not READY or CANCELLED has a promised date
  before today in the shop's time zone.

## 10. Audit and privacy

- Audited: booking, cancelling, changed estimates, changed usual charges, reprice with old and new rate, and work given
  out. Steps are kept in `progress_event`.
- Logs never hold customer names, notes, descriptions or reasons.

## 11. Database changes

`V4__orders.sql`:
- At most one goldsmith at a time for each item, as a unique index.
- A READY item must have a final calculation, and a locked rate must have its daily rate and time, as checks.
- An index for the overdue filter.

No new table and no wider permissions.

## 12. Tests

Over HTTP against the real server and PostgreSQL 18, with a clock the test controls.

| Test | Proves |
|---|---|
| Book 22K without a rate, then with one and no payment | AC-02 |
| New rate next day; heavier finished chain billed at the booking rate: 1,23,534.00 | AC-03, AC-05 (price) |
| 22K necklace and 18K earrings in one order | AC-04 |
| Small ring charged the 800.00 minimum | AC-06 |
| Goldsmith: assigned, reassigned, never assigned. Every answer searched for prices, customer name and number | AC-13 |
| Expired shop: create and book refused, all other calls work | AC-15 |
| Every step from every status, for every role | Section 5 |
| Rate changed between draft and booking | TOTAL_CHANGED, nothing saved |
| 20 orders booked at the same moment, some failing | Numbers without gap or repeat |
| Two people: book the same draft, book and cancel, complete two items at once, reassign during progress | One is told, and the order's status and total are right |
| Same key twice for each call that needs one | Done once |
| Discount split over items, and raised by staff after an owner's discount | DISCOUNT_LIMIT |
| Shop without a GST number, and one without GST rates | FR-PRICE-11, GST_RATES_MISSING |
| Overdue around midnight in India | Section 9 |
| Request keys at 6 and 8 days, in two shops | Only the old ones are deleted |
| Roles, other shop's IDs, logs, API file | Existing checks, extended to every new call |

## 13. Risks

- **GST rates** still wait for the CA. Tests use the SRS example rate of 3%.
- **Free text** can hold a phone number or price that a goldsmith then reads. The app can only remind staff.
- **`BILL_ACTIVE` checks** belong to every change of an order once bills exist. Step 2 must add them in one place.

## 14. Done when

All tests in section 12 and all earlier tests pass with `clean verify`, and the README shows an order from estimate to
READY with `curl`.
