# Payments and Bills: Design Spec

*Sub-project 4, step 2a of the Jewellery Shop App | 29 December 2026*
*Sources: SRS 2.6 (4.5, 4.8, 4.9, 4.10, 5.3), LLD 1.0 (3.3, 5, 6.2, 6.4, 7.1, 7.4, 7.5, 8.7, 8.9, 8.10, 14, Appendix A.3 and A.4). Builds on orders.*

## 1. Purpose

Staff take money and old gold for an order, issue its bill, and hand it over. The owner corrects mistakes: refunds,
reversed payments, cancelled bills. At the end of this step an order can go from estimate to DELIVERED with its money
accounted for.

## 2. Scope

**In**
- Payments by cash, UPI, card and bank; old gold as a payment; refunds and reversals.
- Issuing and cancelling bills, and billing again after a correction, also after handover.
- Handover, with credit approved by the owner. Cancelling an order that has received money.
- Lists of bills, payments and old gold.

**Out**
- Step 2b: merging and hiding customers, customer history, search by document number.
- Part 5: printed bills and receipts, the UPI QR code, photos and signatures.
- Part 7: credit notes, repairs, ready-made sales, reports. Until credit notes exist, a wrong bill cannot be corrected
  after the time limit, so **no shop should go live before part 7**.

## 3. Decisions

Confirmed by the owner of this project:

| Point | Choice |
|---|---|
| Old gold worth more than the order | The extra stays on that order as money owed to the customer. The owner refunds it. It cannot be moved to another order |
| Wrong bill found after handover | Correct and bill again. The order stays DELIVERED, the owner corrects weights and charges, and a new bill takes the next number |

Settled in the approved design:

| Point | Choice |
|---|---|
| Advance above the estimate | Allowed, but staff must confirm it. The LLD allows it without a question |
| Shop owes the customer at handover | Handover is allowed |
| Less than ₹1 left | Counts as settled (LLD question L2) |
| Giving back old gold itself | The owner reverses the old gold payment, with a reason such as "gold returned" (L4) |
| Active bill | No price, weight or item can change until the bill is cancelled |

New in this spec. **Please check these:**

| Point | Choice | Why |
|---|---|---|
| Registered shop, ornament type without HSN | No bill: `HSN_MISSING`, with the types to fix | A tax invoice must show it, and an issued bill cannot be changed |
| Registered shop, customer without an address | `ADDRESS_NEEDED`. Staff add the address, or confirm billing without it | The SRS puts the address on a tax invoice, but customers may be saved without one |
| Cash limits | Reversed payments do not count. Refunds do not lower the total | The limit is about cash received, even if some of it is later returned |
| PAN sent with a payment or bill | Kept with that payment or bill only, not in the customer's details. Answers never show it | The payer can be another person |
| Paper Form 97 | The audit log records who confirmed it | There is no other place for it |
| While a bill is active | Nothing on the order or its items can be changed, including notes and HUID | One simple rule, and the bill always matches the order |
| After handover, no active bill | The owner can also correct the description and HUID. The gold rate and the list of items stay | Both are printed on the bill |
| Order handed over but without an active bill | Marked `billNeeded`, and the order list can filter on it | A cancelled bill must not be forgotten |
| Order cancelled with money | A receipt can no longer be reversed. A refund can, if it was entered wrongly | Otherwise a cancelled order would show the customer owing money |
| Refund larger than the chosen payment | The rest comes from the order's other payments, newest first | The owner enters one amount, and each refund stays linked to its payment |
| Old gold rate changed by more than 10% | `RATE_UNUSUAL`, and the owner confirms with `confirmBigChange` | The same protection as daily rates and repricing |
| Place of supply | Always the shop's state, with equal CGST and SGST | The goods are handed over in the shop. **CA to confirm** for customers from other states |

## 4. Structure

| Module | Owns | Does | Uses |
|---|---|---|---|
| `billing` | `invoice`, `invoice_line`, `payment`, `old_gold`, `number_series` | Calls for bills, payments and old gold. Tells other modules whether a bill is active, and refunds money when an order is cancelled | `jobs`, `customers`, `setup`, `rates`, `pricing`, `audit`, `signin`, `shared` |
| `jobs` | also `delivery` | Saves the handover. The balance still comes only from the view `job_balance` | as before |
| `orders` | as before | Gives billing the lines of an order. Handover, cancelling with money, and corrections after handover | as before |

- **Lines for a bill:** `billing` defines a small interface: check that this job can be billed, and give its lines for a
  date. `orders` implements it, so `billing` never depends on `orders`. Repairs and sales will implement it in part 7.
- **One check for active bills:** every change of an order asks `billing` once, straight after locking the job.
- `setup` gains read functions for the shop details on a bill, the cash and PAN limits, the cancel days, the due days and
  the HSN of an ornament type. `customers` gains one for the details on a bill, and one that locks a customer.

## 5. Payments

`POST /payments` takes cash, UPI, card or bank. Order of checks:

1. The order is BOOKED, IN_PROGRESS, READY or DELIVERED, else `STEP_NOT_ALLOWED`.
2. **More than the balance due:** `MORE_THAN_DUE`. Without an active bill staff can confirm it. With one they cannot.
3. **Cash only:** the new cash is added to the customer's cash of that day over all their orders and, separately, to this
   order's cash. When either total reaches the limit: `CASH_LIMIT`. Staff can confirm it only when the shop chose WARN.
4. **Cash only:** when either total reaches the PAN limit and the customer has no saved PAN: `PAN_NEEDED`. Staff send
   `payerPan`, or confirm that Form 97 was completed on paper.

- **Confirming:** the app sends the same request again with the codes in `acknowledge`. These three answers carry
  `canAcknowledge`, so the app knows whether to offer it. A confirmation is written to the audit log.
- "Reaches" means equal or more. An amount is above 0 with at most 2 decimals. A reference number is optional.
- The day is today in the shop's time zone. The receipt number is `RCP/26-27/0001`.
- The answer has the receipt and the new balance, marked `estimated` while there is no active bill.
- For cash, the customer is locked after the job, so two payments on two orders cannot both slip under the limit.

**Old gold,** `POST /old-gold`: allowed in the same statuses.

- Net = gross − deduction. Payable weight = net × (100 − loss %) ÷ 100, to 3 decimals. Value = payable weight × rate, to
  2 decimals. A value of 0 or a deduction that leaves nothing gives `WEIGHT_INVALID`.
- The rate is today's rate for the tested carat, else `RATE_MISSING`. If staff send a rate: `OWNER_ONLY`. The owner needs a
  reason: `REASON_NEEDED`. Today's rate, the rate used, the reason and the person are kept.
- It is a payment with a receipt number. The bill total and its GST do not change. It is not cash, so the limits in steps 3
  and 4 do not apply, and it may be worth more than the balance due without a question.

**Refund,** `POST /payments/{id}/refund`: owner, with a reason, by cash, UPI, card or bank.

- Not more than the shop owes the customer, and not more than was received and not yet returned: `REFUND_TOO_HIGH`.
- The chosen payment is used first, then the others, newest first. Each one used gets its own row and `RFD` number.
- The chosen payment must be a receipt that is not reversed, else `STEP_NOT_ALLOWED`.

**Reversal,** `POST /payments/{id}/reverse`: owner, with a reason, for something entered wrongly or old gold given back.

- Cancels a receipt or a refund in full, once: `ALREADY_REVERSED`. A reversal itself cannot be reversed: `STEP_NOT_ALLOWED`.
- A receipt with a refund needs that refund reversed first: `HAS_REFUND`. It takes the next `RFD` number.
- Allowed after billing and handover. The balance due then rises again.

## 6. Bills

`POST /invoices` with `jobId` and `expectedTotal`, by owner or staff:

1. Lock the order. It is READY, or DELIVERED without a bill, else `NOT_READY`. No active bill, else `BILL_ACTIVE`.
2. Price every item that is not cancelled again, with its final weights, its locked gold rate and the GST rates of today.
   If this differs from the saved final price, the new calculation is kept and becomes the item's final price.
3. A total different from `expectedTotal`: `TOTAL_CHANGED` with the new total and item prices. Nothing is saved.
4. Registered shop: `GST_RATES_MISSING`, `HSN_MISSING`, `ADDRESS_NEEDED` (can be confirmed).
5. Bill total reaches the PAN limit and the customer has no saved PAN: `PAN_NEEDED`. Staff send `customerPan` or confirm
   Form 97.
6. Copy the shop, customer and item details, take the next number, and save the bill with its lines.

| On the bill | Rule |
|---|---|
| Title | `TAX_INVOICE` when the shop has a GST number, else `INVOICE` without GST number, HSN and GST amounts |
| Number | `SLJ/26-27/0001`: the shop's prefix, financial year, and next number. No gaps and no repeats |
| Dates | Bill date is today in the shop. Due date adds the shop's due days |
| Lines | One for each GST rate of an item, each with taxable value, CGST, SGST and total. Weights, carat, fineness, rate, wastage, making, stones, hallmarking, HUID and discount are copied with the item |
| Total | Lines added and rounded to the rupee, with the round-off shown |
| In words | Indian system: "One lakh twenty three thousand five hundred thirty four only" |
| Reverse charge | Always "no" |

- Earlier payments count at once, because they belong to the order.
- **Cancelling,** `POST /invoices/{id}/cancel`: owner, with a reason, up to `invoice_cancel_days` after the bill date in the
  shop's time zone, else `CANCEL_TIME_OVER`. With 0 days, only on the bill date. A bill that is not active gives
  `STEP_NOT_ALLOWED`. The order keeps its status and payments. The number is never used again.
- The next bill of the order points to the cancelled one in `replacesId`.

## 7. Handover, corrections and cancelling an order

**Handover,** `POST /orders/{id}/deliver`, by owner or staff:

- The order is READY (`STEP_NOT_ALLOWED`) and has an active bill (`BILL_NEEDED`).
- ₹1 or more still due: `BALANCE_DUE` with the amount. The owner can send `approveCredit`; from staff it gives `OWNER_ONLY`.
  The amount and the owner are saved.
- `recipient` is required. The order becomes DELIVERED, a step is saved, and any work still given out ends, so the item
  leaves the goldsmith's list.

**After handover:** when the bill was cancelled, only the owner (`OWNER_ONLY` for staff) can enter final weights and charges
again, and correct the description and HUID. The order stays DELIVERED. Repricing, and adding, giving out or cancelling
items, give `STEP_NOT_ALLOWED`. Owner or staff issue the new bill. Any difference shows in the balance: staff take a payment,
or the owner refunds.

**Cancelling an order:** not after handover (`STEP_NOT_ALLOWED`), and not with an active bill (`BILL_ACTIVE`).

- Payments minus refunds are 0: owner or staff, as today.
- Otherwise owner only (`OWNER_ONLY`). `refundAmount` + `keepAmount` must equal that money, else `FIELD_INVALID`.
  `refundMethod` is needed when something is refunded. Refunds are linked to payments, newest first. The kept part is saved in
  `retained_amount`, the estimate becomes 0, and so the balance is 0.
- To give back old gold itself, the owner reverses that payment first and then cancels.

## 8. Balance

Balance due = bill total, or the latest estimate − credit notes + advance kept − (payments − refunds). A negative balance is
money owed to the customer. Only the view `job_balance` works it out. `GET /orders/{id}` also shows the active bill, the
handover, the advance kept and `billNeeded`.

## 9. Calls

O owner, S staff. **K** needs an `Idempotency-Key`. Goldsmiths can use none of these.

| Call | Who | Sent | Special answers |
|---|---|---|---|
| POST /payments | O, S **K** | jobId, method, amount, reference, payerPan, acknowledge | MORE_THAN_DUE, CASH_LIMIT, PAN_NEEDED |
| GET /payments | O, S | jobId, from, to, method, limit, cursor | Newest first, with refunds and reversals |
| POST /old-gold | O, S **K** | jobId, caratId, description, grossWeight, deductionWeight, lossPercent. Owner: rate, rateReason, confirmBigChange | RATE_MISSING, OWNER_ONLY, REASON_NEEDED, RATE_UNUSUAL |
| GET /old-gold | O, S | from, to, caratId, limit, cursor | Date, customer, weights, carat, value, and whether it was given back |
| POST /payments/{id}/refund | O **K** | amount, method, reason | REFUND_TOO_HIGH |
| POST /payments/{id}/reverse | O **K** | reason | ALREADY_REVERSED, HAS_REFUND |
| POST /invoices | O, S **K** | jobId, expectedTotal, customerPan, acknowledge | Section 6 |
| GET /invoices | O, S | jobId, from, to, status, limit, cursor | Newest first |
| GET /invoices/{id} | O, S | | The frozen bill with lines, total in words, payments and balance |
| POST /invoices/{id}/cancel | O **K** | reason | CANCEL_TIME_OVER |
| POST /orders/{id}/deliver | O, S **K** | version, recipient, approveCredit | BILL_NEEDED, BALANCE_DUE, OWNER_ONLY |
| POST /orders/{id}/cancel | O, S **K** | also refundAmount, keepAmount, refundMethod | OWNER_ONLY, BILL_ACTIVE |
| GET /orders | O, S | also status DELIVERED, billNeeded | |

- **New codes, not in the LLD:** `HSN_MISSING` (409) and `ADDRESS_NEEDED` (422, can be confirmed).
- All calls work after the shop's plan ended (AC-15).
- Payment and bill calls take no `version`: `expectedTotal`, the balance check and the lock on the order protect them.

## 10. Audit and privacy

- Audited: payments, old gold with a changed rate, refunds, reversals, bills issued and cancelled, credit approved at
  handover, handovers, orders cancelled with money, and every confirmation in `acknowledge`.
- The PAN of a customer or payer, the recipient, names and addresses never reach a log or the audit log. The audit log only
  says that a PAN was given.
- The bill's copy of the customer holds name, addresses, mobile, GST number and PAN. The answers leave out the PAN.

## 11. Database changes

`V5__billing.sql`:
- **A cancelled bill stays cancelled.** Today a cancelled bill could be set back to ISSUED (deferred finding M3). The status may
  only go from ISSUED to CANCELLED or CREDITED, and a cancelled bill has its time, person and reason.
- One reversal for each payment, as a unique index.
- Payment checks: the direction fits the kind, and a refund or reversal has its original, its reason and the owner who
  approved it. Refunds are never by old gold.
- Indexes for the bill and payment lists and for a customer's cash of the day.

No new table and no wider permissions.

## 12. Tests

Over HTTP against the real server and PostgreSQL 18, with a clock the test controls.

| Test | Proves |
|---|---|
| SRS 5.2: ₹20,000 cash, 5.200 g old gold, bill of ₹1,23,534.00, balance ₹55,534.00 | AC-05, AC-08 |
| Bill fields, CGST and SGST of 1,799.04 each, total in words | AC-16, AC-19 (words) |
| Customer with a GST number; shop without one; shop number changed after billing | AC-17, AC-18 |
| Cancel and bill again, before and after handover. On the last allowed day and one day later | AC-11 |
| 40 bills at the same moment, 10 made to fail | AC-12 |
| Same payment twice at once, and again later. The same for every call that needs a key | AC-14 |
| Expired shop bills, takes money and hands over | AC-15 |
| Old gold rate from staff, from the owner without and with a reason, and with no rate that day | AC-29 |
| Cash just under and exactly at the limit; over two orders and two days; WARN and BLOCK; after a reversal and a refund; two orders at the same moment | Section 5 |
| PAN sent, confirmed on paper, already saved. Every log and audit row searched for it | Sections 5, 10 |
| Refund over several payments, too high, and after a reversal | REFUND_TOO_HIGH |
| Reversal twice at once, and with a refund | ALREADY_REVERSED, HAS_REFUND |
| GST rate changed between final weights and bill | TOTAL_CHANGED, then the new price is kept |
| Every change of an order with an active bill, and after handover, for each role | BILL_ACTIVE, section 7 |
| Handover with ₹0.99 and ₹1.00 due, and with money owed to the customer | BALANCE_DUE |
| Two people at once: bill and correct weights, bill twice, pay and cancel the order, hand over and cancel the bill | One is told, and the balance is right |
| Cancel an order with money: refund all, keep all, some of each, amounts that do not add up | Balance ends at 0 |
| Total in words: 0, 1, 19, 100, 1,00,000, 1,00,00,000 and the largest total | Section 6 |
| Bill changed, or reopened after cancelling, directly in the database | Section 11 |
| Roles, other shop's IDs, logs, API file | Existing checks, extended to every new call |

## 13. Risks

- **For the CA:** cash and PAN limits, and what counts towards them; days to cancel a bill; bill number format; GST on an
  advance the shop keeps; place of supply for customers from other states; one HSN for all lines of an ornament.
- **A bill can be cancelled after the goods left the shop.** Only the owner can do it, within the time limit, and
  `billNeeded` shows it until a new bill is issued.
- **Old gold is valued by hand.** The server checks the rate, not the tested carat or the melting loss.

## 14. Done when

All tests in section 12 and all earlier tests pass with `clean verify`, and the README shows an order from booking to
DELIVERED with an advance, old gold, a bill and the last payment, using `curl`.
