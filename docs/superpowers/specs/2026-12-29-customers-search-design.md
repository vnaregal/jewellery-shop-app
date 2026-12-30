# Customers and Search: Design Spec

*Sub-project 4, step 2b of the Jewellery Shop App | 29 December 2026*
*Sources: SRS 2.6 (FR-CUS-01 to 04), LLD 1.0 (2, 8.4, 11.3, Appendix A), prototype. Builds on shop setup, orders and billing.*

## 1. Purpose

The shop keeps one record for each person, sees everything that person ordered and owes, and finds any order from the
number on a paper. The owner can remove a person's details when the shop no longer needs them. Four points from the last
review are fixed as well.

## 2. Scope

**In**
- Merging a duplicate customer into another one. Hiding a customer's personal details.
- Erasing what is left of a hidden customer once the records are old enough. The number of years is a setting.
- A customer's orders with what is owed. One search for customers and document numbers.
- Fixes: the amount in a credit approval, the PAN typed for a bill, changes after handover, the speed of order lists.

**Out**
- Undoing a merge or hiding. Merging more than two records at once.
- Part 5: photos, PDFs. Saved PDFs of a hidden customer's bills must then be erased by the same rule. Part 7: repairs, ready-made sales and credit notes in the history and the search.

## 3. Decisions

Approved in the design:

| Point | Choice |
|---|---|
| Who merges and hides | The owner. Neither can be undone |
| Details after a merge | The kept record's own details stay. Only its empty ones are filled from the duplicate |
| Same mobile number | Not needed for a merge |
| Issued bills and payments | Never change, by merging or hiding |
| Search | Owner and staff. Short numbers work. Cancelled bills are found and marked |
| Credit at handover | The owner approves the amount they saw |

New in this spec. **Please check these:**

| Point | Choice | Why |
|---|---|---|
| Address and state | Filled together, and only when the kept record has no address | An address with another record's state would be wrong |
| Merged twice | When B went into A and A goes into C, B then points to C | Opening any old record leads to the right one in one step |
| Hiding: "money owed" | ₹1 or more, either way. An order handed over without an active bill also stops it | Less than ₹1 counts as settled, as at handover. The next bill needs the customer's details |
| Hiding: estimates | An estimate that was never booked stops it too. Staff cancel it first | Otherwise it could be booked for "Hidden customer" |
| After hiding | No bill of this customer can be cancelled: `CUSTOMER_HIDDEN`. Payments can still be corrected | A new bill could not show who bought |
| Bills, payer PANs and the name of the person who collected | Once the customer is hidden, erased as well when the order is old enough: a set number of years after its last bill, payment or handover, not after the hiding. See section 6 | The shop needs them for tax first. The number of years is a setting, as asked |
| Where the years are set | One server setting for all shops, not a choice of each owner | The same law applies to every shop, and a wrong value would destroy records |
| Shortest time allowed | 7 years. The default is 8 | GST law asks for 72 months from the due date of the yearly return, which is almost 7 years after the financial year. **CA to confirm** |
| Merged and hidden records | Cannot be changed or get new orders | The kept record is the only one in use |

## 4. Structure

| Module | Owns | Does | Uses |
|---|---|---|---|
| `directory` (new) | no table | The calls for merging, hiding, a customer's orders, and search | `customers`, `jobs`, `billing`, `audit`, `signin`, `shared` |
| `customers` | as before | Fills and closes a merged record, erases a hidden one, finds by name or number | as before |
| `jobs` | as before | Moves jobs to another customer, gives the balances of several jobs at once, finds by number | as before |
| `billing` | as before | Finds bills and receipts by number. Says which jobs need a bill. Erases old details of hidden customers once a day | as before |

`customers` cannot do this itself: `billing` uses `customers`, so the reverse would form a circle.

## 5. Merging

`POST /customers/{id}/merge` keeps `{id}` and closes `duplicateId`. Both versions are sent, so the owner decides about what
they saw.

1. Lock the jobs of both customers in the order of their IDs, then both customers in the order of their IDs. Payments lock
   in the same order, job first.
2. Refuse with `FIELD_INVALID` when both IDs are the same, and with `CUSTOMER_CLOSED` when one is merged or hidden.
   `VERSION_CHANGED` when a record changed, or when a new order for one of them appeared before the lock.
3. Fill the kept record's empty mobile, address with state, delivery address, email, PAN and GST number.
4. Message consent belongs to a number. It moves when the number moves, or when both records have the same number and only the
   duplicate has consent. It keeps its date.
5. Move all jobs, and raise their version, so that an open screen gets `VERSION_CHANGED`.
6. Close the duplicate: `merged_into_id` points to the kept record, also for records that were merged into the duplicate.

The cash limits then count the orders of both. If today's cash is already above the limit, nothing is refused afterwards;
the next cash payment is.

Choosing a customer for an order now locks that record lightly, so an order cannot be saved for a customer who is being
merged or hidden at that moment.

## 6. Hiding

`POST /customers/{id}/hide` with `reason` and `version`.

- **Refused with `JOBS_OPEN`** while the customer has an order that is not DELIVERED or CANCELLED, ₹1 or more owed either
  way, or an order handed over without an active bill. The answer names up to 10 of these orders, with ID and number.
- The name becomes "Hidden customer". Mobile, addresses, state, email, PAN, GST number and consent are erased, also in all
  records merged into this one. `hidden_at` is set.
- The locks are the same as for merging.
- Bills keep their copy of the customer, payments their payer's PAN, and handovers the recipient, until the records are old
  enough. The reason is audited, never the erased details.
- Saved answers of repeated requests may hold the name for up to 7 days, until they are deleted as today.

**When the records are old enough**

- The setting `jewel.records.keep-years` is a whole number from 7 to 30, by default 8. The server does not start with any other
  value.
- The time runs from the end of the financial year (31 March) of the newest bill, payment or handover of the order. With 8
  years, an order last touched in 2026-27 is due on 1 April 2035.
- The day of hiding does not count. When a customer is hidden whose orders are already that old, their details are erased at
  the next daily run. The app says so before the owner confirms.
- Once a day the server looks for orders of **hidden** customers that are due, and erases there: in the bill's copy the name
  ("Hidden customer"), addresses, state, mobile, GST number and PAN; the payer's PAN; and the recipient ("Hidden").
- Numbers, dates, items, tax and totals stay, so the accounts and the number series remain complete.
- Customers who are not hidden are never touched, however old their records are.
- A longer time counts from the next day on. What is erased cannot come back.
- Each order is audited once, without the erased details.

## 7. The customer page

- `GET /customers/{id}` gains `mergedIntoId`, `hidden` and `money`:
  - `owes`: due on orders that were handed over
  - `dueLater`: due on orders that are booked and not handed over yet
  - `shopOwes`: what the shop owes the customer, also on a cancelled order whose refund was reversed
  - Estimates count in none of them, and cancelled orders only in `shopOwes`. A merged record shows 0 and leads to the kept one.
- `GET /customers/{id}/jobs`, newest first, in pages: `id`, `type`, `number`, `status`, `businessDate`, `total`, `due`,
  `estimated`. The amounts come from the view `job_balance`, as everywhere. For an estimate `due` is null.
- Changing a merged or hidden record gives `CUSTOMER_CLOSED`.

## 8. Search

`GET /search?text=` answers with `customers`, as in the customer list, and `jobs`, up to 10 of each. A job has `id`,
`type`, `number`, `status`, customer ID and name, and `foundBy` with `kind` (ORDER, BILL, RECEIPT, REFUND), `number` and
`cancelled`.

| Typed | Finds |
|---|---|
| Name, or part of a mobile number | Customers, exactly as the customer list does |
| `1001`, `ORD-1001`, `ord 1001` | The order ORD-1001 |
| `12`, `0012` | Bills, receipts and refunds with the number 0012 in any year, newest first |
| `26-27/12`, `INV/26-27/0012`, `inv 26-27 12` | Only that year, and with letters only that kind |
| `A1/12`, `a1 12` | Bills with the prefix A1 |

- Digits are looked up both ways: `9812` finds mobile numbers and documents. Letter case, spaces and leading zeros do not
  matter. Numbers must match as a whole: `12` does not find 0112.
- The shop's bill prefix may have changed. The letters are compared with the number on the bill.
- An order that is found twice, such as by its bill and its receipt, comes once for each document.
- An exact order number comes first, then bills, then receipts and refunds.
- For estimates there is no number to search. They are in the customer's orders.

## 9. Fixes from the review

- **Credit at handover:** `approveCredit` is replaced by `approvedCredit`, an amount. The owner sends the due amount from the
  screen. When it differs from the amount due, the answer is `BALANCE_DUE` with the new amount, and nothing is handed over.
  With less than ₹1 due it is not needed and is ignored. No app uses the old field yet.
- **PAN on a bill:** a sent `customerPan` is kept with the bill, also when the customer has another one saved.
- **After handover:** new design notes or another promised date give `STEP_NOT_ALLOWED`. The owner can still correct
  the description, HUID, weights and charges once the bill is cancelled.
- **Order lists:** `billNeeded` is looked up only for the orders on the page, and the filter is part of the query.

## 10. Calls

O owner, S staff. **K** needs an `Idempotency-Key`. Goldsmiths can use none of these.

| Call | Who | Sent | Special answers |
|---|---|---|---|
| POST /customers/{id}/merge | O **K** | version, duplicateId, duplicateVersion | CUSTOMER_CLOSED. Answers with the kept customer |
| POST /customers/{id}/hide | O **K** | version, reason | JOBS_OPEN, CUSTOMER_CLOSED, REASON_NEEDED |
| GET /customers/{id} | O, S | | Section 7 |
| GET /customers/{id}/jobs | O, S | limit, cursor | Section 7 |
| GET /search | O, S | text | Section 8 |
| PATCH /customers/{id} | O, S | as before | CUSTOMER_CLOSED |
| POST /invoices/{id}/cancel | O **K** | as before | CUSTOMER_HIDDEN |
| POST /orders/{id}/deliver | O, S **K** | version, recipient, approvedCredit | BALANCE_DUE |

- **New codes, not in the LLD:** `CUSTOMER_CLOSED` (409) and `CUSTOMER_HIDDEN` (409).
- The LLD puts document numbers into `GET /customers`. A search of its own is clearer, because it finds orders too.
- All calls work after the shop's plan ended.

## 11. Audit and privacy

- Audited: merging, with both IDs and how many orders moved, hiding, with the reason, and erasing old records. Never a name, number or address.
- The typed search text is never logged, since it can be a name or a mobile number.

## 12. Database changes

`V6__customers.sql`:
- Checks: a customer is not merged into itself, and a hidden customer has no personal details left.
- Indexes for the last part of bill and payment numbers, and for records merged into a customer.

- An issued bill stays frozen, and the server's own account still may not change a bill's text, a payment or a handover.
  The erasing is one database function that belongs to the owner role. It works only for the shop of the call, takes a date, and itself checks that
  the customer is hidden and the records are older than 7 years. It can change nothing else.

No new table. The only new permission is to call that function. That a merged record always points to one still in use is kept by the code, under
the locks of section 5, and tested.

## 13. Tests

Over HTTP against the real server and PostgreSQL 18, with a clock the test controls.

| Test | Proves |
|---|---|
| Merge with each detail empty and filled, on either side; consent with the same, another and no number | Section 5 |
| Orders, payments and bill of both records before and after; the bill reads the same | FR-CUS-03 |
| Cash limit over two records, before and after merging | Section 5 |
| Merge B into A, then A into C; open, change and use each of them | Sections 3, 7 |
| Two people at once: merge and new order, merge and payment, merge both ways, merge and hide, hide and new order | One is told, no order is left with a closed record, no deadlock |
| Hide with an estimate, open work, ₹0.99 and ₹1 owed either way, a missing bill, and with nothing open | JOBS_OPEN, FR-CUS-04 |
| The whole database is searched for the hidden name, number, address, email, PAN and GST number | Only the places named in section 6 hold them |
| Records one day before and on the day they are due; a newer payment on an old order; not hidden; another shop; a second run | Only the due order of a hidden customer is erased, and only the details in section 6 |
| The function called with a date that is too new; a direct change of a bill, payment or handover | Refused, section 12 |
| Server start with 6, 31 and no value | Section 6 |
| Cancel a bill and reverse a payment after hiding | CUSTOMER_HIDDEN, section 3 |
| Customer page with estimate, booked, handed over on credit, overpaid and cancelled orders; pages | Section 7 |
| Every row of the search table; two years; a changed prefix; `%`, `_`, `/` and Kannada text | Section 8 |
| Credit approved, and a payment reversed or received before the handover | Section 9 |
| Two PANs on one bill; notes and date after handover; `billNeeded` filter with pages | Section 9 |
| Every save sent twice, roles, other shop's IDs, logs, API file | Existing checks, extended to every new call |

## 14. Risks

- **Merging the wrong records cannot be undone.** The app shows both records with their orders before the owner confirms.
- **For the CA or a lawyer:** the number of years, and whether the 7-year minimum is right. A longer time is only a setting.
- **Backups** still hold erased details until they expire. Part 8 sets how long backups are kept.
- Typed texts, such as an item's description or a reason, can name a person. Hiding cannot find them. The app will remind
  people not to write names there.

## 15. Done when

- Every row of section 13 passes, together with all earlier tests, in `./mvnw verify`.
- Independent review of the whole step has no open critical or important finding.
- The README shows a search and a merge that work as written.
