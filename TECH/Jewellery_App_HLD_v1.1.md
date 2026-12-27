# Jewellery Shop App: High-Level Design

*HLD version 1.1 \| 27 December 2026 \| Based on SRS version 2.6*

## 1. Summary

This document describes how the app in SRS 2.6 will be built. The SRS says what the app must do. This document is for the owner, who approves the main choices, and for the developers, who build from it. Section 13 lists the choices that need the owner’s approval.

| **Decision** | **Choice** | **Why** |
|---|---|---|
| Shape | One Flutter app, one Spring Boot server, one PostgreSQL database | 50 to 100 shops is a small load. One server program is cheaper to build and run than many small ones. |
| Keeping shops apart | All shops share the tables, each row carries its shop, and the database itself also blocks other shops’ rows | A mistake in the server code alone cannot show one shop’s data to another. |
| Money and gold | Only the server calculates. Issued bills are frozen, and payments are only added, never edited | The bill always matches the rules, and every change can be traced. |
| Hosting | Amazon Web Services (AWS), Mumbai, with two server copies and a standby database | Customer data stays in India, and one machine failing does not stop billing. |
| Running cost | About ₹18,500 to ₹20,000 a month for the live system, including 18% GST | Section 11.4 has the breakdown. A test system adds about ₹7,700. |
| Internet | The app needs a connection to work | Rates, bill numbers and balances must be the same on every phone. Section 9 explains what happens when the signal drops. |

## 2. What the design is based on

### 2.1 Expected size

The number of shops is confirmed. The other figures are planning estimates, chosen on the high side.

| **Item** | **First year** | **Basis** |
|---|---|---|
| Shops | 50 to 100 | Confirmed by the owner |
| People signed in | Up to 500 | 5 people in each shop |
| New orders, repairs and sales | Up to 52,000 a month | 20 a day in each of 100 shops, 26 days |
| Photos | About 47 GB a month | 3 photos for each job, 300 KB each after the app reduces them |
| Database growth | About 10 GB a year | About 15 KB for each job |
| Busiest moment | 50 requests a second | All 500 people active, one request every 10 seconds |

### 2.2 Business rules that shape the design

- **Rate lock:** Booking copies the day’s rate onto each item. The final bill uses that copy, including for extra weight. The SRS assumes no advance is needed (Q1).
- **Old gold:** A customer’s own gold is accepted only as payment, at today’s rate for its tested carat. The server fills in the rate. Only the owner can change it, with a reason.
- **Cancellation:** The owner decides how much of the advance is returned. Only the owner’s sign-in can complete a cancellation that has an advance.
- **Goldsmiths:** They see only their assigned jobs, without prices or customer contact details.
- **Sign-in:** Mobile number and OTP the first time, then a 4-digit PIN. Each person uses their own phone.

## 3. System overview

![Phones use the Flutter app. The app talks to a Spring Boot server in AWS Mumbai over HTTPS. The server uses PostgreSQL, private file storage and an SMS provider.](Jewellery_App_HLD_v1.1_images/figure-1-overview.png)

*Figure 1. The main parts and how they connect*

| **Part** | **Technology** | **Job** |
|---|---|---|
| Mobile app | Flutter 3.50 (current stable) | One code base for Android and iOS. Platform admin screens are in the same app and appear only for that role. |
| Server | Java 25, Spring Boot 4.2 | All rules, prices, access checks and documents. Free support for 4.2 ends in December 2027, so plan one upgrade a year. |
| Database | PostgreSQL 18 on Amazon RDS | All records. AWS support for version 18 runs to February 2031. |
| File storage | Amazon S3, private | Photos and PDFs. Nothing is public. |
| SMS | An Indian provider with DLT support | Sign-in OTP only, in the first release. |
| Database changes | Flyway | Every table change is a numbered script, tested before it reaches the live system. |
| API contract | OpenAPI | One file describes every API. The app’s network code is generated from it. |

## 4. Server design

The server is one program divided into modules. A module can use another only through its public functions, never through its tables. An automatic test fails the build when this rule is broken. If one part ever needs to run separately, it can be moved out later.

| **Module** | **Responsibility** | **SRS section** |
|---|---|---|
| Sign-in | OTP, PIN, phones, sessions, choosing a shop | 4.12 |
| Platform | Shops, plans, expiry, blocking and reactivating | 4.1 |
| Shop setup | Users, roles, carats, categories, charges, tax, bill details | 4.1 |
| Rates | Daily rates, history, “not entered” check | 4.2 |
| Customers | Search, duplicates, merge, hiding personal details | 4.3 |
| Orders | Items, estimates, booking, progress, delivery, cancellation | 4.4 |
| Repairs | Four-step repair, customer agreement, return | 4.7 |
| Sales | Ready-made items | 4.5 |
| Pricing | The formulas in SRS section 5. It has no screens or tables of its own, so it is easy to test | 4.8, 5 |
| Billing | Invoices, credit notes, payments, old gold, refunds, balance | 4.6, 4.9, 4.10 |
| Documents | Photos, PDFs and short-lived links | 4.9 |
| Reports | Dashboard, reports, PDF and CSV export | 4.11 |
| Audit | Who changed what, when and why | 6 |

- **Pricing is used by every other module that needs a price.** Preview, estimate and final bill all run the same code, so they cannot disagree.
- **Status changes are checked in one place for each job type.** A request to jump a step, such as delivering an item that is not READY, is refused.
- **No message queue is needed.** Work finishes inside the request. A few timed tasks remove expired OTPs and unused uploads.
- **Shop expiry is checked when new work is created.** An expired shop can still finish, bill, view and export.

## 5. Keeping each shop’s data separate

![A request is checked for a valid session, the shop from the session, the role, and finally by the database’s Row Level Security.](Jewellery_App_HLD_v1.1_images/figure-2-shop-separation.png)

*Figure 2. Four checks on every request*

- **One set of tables:** Every shop-owned table has tenant_id. Links between tables include it, so a record in shop A cannot point to a record in shop B.
- **Database protection:** The server tells the database which shop is active at the start of each transaction. If it is not set, no rows come back. The server’s database account cannot switch this protection off.
- **Platform admin:** Admin requests have no active shop, so business tables return nothing. Only the platform tables can be read.
- **Files:** Each file is stored under its shop’s ID. A link is created only after the same four checks.
- **Proof:** An automatic test signs in as shop A and tries every API with shop B’s IDs. It runs on each change to the code (AC-01).

Separate databases for each shop were considered. With 100 shops they would mean 100 upgrades and 100 backups for each change, with little extra safety, so they are not used.

## 6. Data design

![Platform tables are tenant, membership, app_user and device. Shop tables include customer, job, daily_rate, order_item, repair, sale_item, progress_event, price_calculation, invoice, credit_note and payment.](Jewellery_App_HLD_v1.1_images/figure-3-data-tables.png)

*Figure 3. Main tables and their links*

An order, a repair and a sale all start as a **job**. Bills, payments, photos and progress then link to one place, and the balance is worked out in the same way for all three.

### 6.1 Table list

| **Group** | **Tables** |
|---|---|
| Platform | tenant, plan, subscription, app_user, device, session, otp_request, sign_in_log |
| Shop setup | membership, shop_settings, carat, category, daily_rate, number_series |
| Work | customer, job, order_item, estimate_version, repair, sale_item, stone_line, price_calculation, assignment, progress_event, delivery |
| Money | invoice, invoice_line, credit_note, credit_note_line, payment, old_gold |
| Support | attachment, issued_document, audit_log, request_key |

### 6.2 Rules built into the database

- **Exact numbers:** Money is NUMERIC(14,2), weight is NUMERIC(12,3) in grams, and rates are NUMERIC(14,2) per gram.
- **Bill numbers:** One row in number_series for each shop, document type and financial year holds the last number. It is locked while a bill is saved, so two bills never share a number and none is skipped.
- **One active bill for each job:** The database refuses a second one. A replacement is possible only after the first is cancelled.
- **Frozen bills:** The invoice keeps its own copy of the shop, customer, item, rate and tax details. Only the cancellation fields can change after it is issued.
- **Add-only records:** The server’s database account cannot edit or delete payments, progress updates or audit records.
- **Rates:** Each entry in daily_rate is kept. The latest entry for that carat on the shop’s own calendar day is today’s rate.
- **Two people editing:** Each record has a version number. A save from an old copy is refused, and the app shows the newer one.
- **Balance:** It is calculated from invoice, credit notes and payments using SRS section 5.3. It is not stored separately, so it cannot drift.

### 6.3 One person in several shops

A mobile number belongs to one person (app_user), and each shop has its own membership for that person, with its own name and role. When an owner changes a user’s number, only that shop’s membership moves to the new number. The person’s access to other shops does not change. Signing a user out or deactivating them works in the same way: it ends access to that owner’s shop on every phone.

## 7. Main flows

### 7.1 Sign-in

![The app sends a mobile number, the server sends an OTP by SMS, the person sets a PIN, and later opens the app with the PIN and the phone’s saved key.](Jewellery_App_HLD_v1.1_images/figure-4-sign-in.png)

*Figure 4. First sign-in and daily use*

- The **phone key** is a long random value saved in the phone’s secure storage (Android Keystore or iOS Keychain). A PIN is useless without it.
- The session is held only in memory. The app drops it after 5 minutes away, and the server ends it after 15 minutes without a request.
- After an owner signs a user out, the server refuses that shop on every phone until a new OTP sign-in.

### 7.2 Booking an order

1.  The app sends the order and the total the customer was shown.
2.  The server finds today’s rate for each item’s carat. If one is missing, it stops and names the carat.
3.  It recalculates. If the total has changed since the draft, it returns the new estimate and does not book.
4.  In one transaction it gives the order number, copies the rate onto each item, saves the calculation and writes the audit record.

### 7.3 Issuing a bill

![The server checks the request key, then in one transaction locks the job, calculates the price, takes the next number and saves the frozen bill. The PDF is made afterwards.](Jewellery_App_HLD_v1.1_images/figure-5-billing.png)

*Figure 5. Issuing a bill and making the PDF*

If the signal drops and the app sends the same request again, the request key makes the server return the first result. No second bill, payment, booking or refund is created. Repair delivery uses the same pattern: payment, bill and handover are saved together or not at all.

### 7.4 Payments, old gold and cancellation

- **Old gold:** The app sends weights, tested carat and melting loss. The server adds today’s rate, fixes the value and saves it as a payment. It accepts a different rate only from the owner, with a reason, and keeps both rates in the audit record. If that carat has no rate today, it stops and asks for the rate.
- **Mistakes:** A wrong payment is corrected with an opposite entry linked to it.
- **Cancellation:** The owner enters the amount to return. The refund, the amount kept and the reason are saved together with the cancelled status.
- **Refund limit:** The server refuses a refund larger than the amount available to return.

## 8. APIs

SRS section 8 lists the endpoints. The OpenAPI file, written before coding starts, will hold every field. These rules apply to all of them:

- Paths start with /api/v1. Data is JSON over HTTPS.
- Money and weights are sent as text, such as "123534.00", so that phones do not round them.
- Every request that creates or changes money or a job carries an Idempotency-Key (the request key).
- Errors have a fixed code, such as RATE_MISSING or VERSION_CHANGED. The app shows the matching message in Kannada or English.
- Lists are returned in pages. The shop ID is never accepted from the app.
- Goldsmith responses are separate and do not contain price or customer contact fields at all.

| **API group** | **Main calls** | **Who** |
|---|---|---|
| Sign-in | /auth/otp, /auth/pin, /auth/refresh, /auth/select-shop, /auth/logout | Everyone |
| Platform | /platform/shops and its status, subscription and owner’s number | Platform admin |
| Setup | /settings, /users, /rates | Owner. Staff can enter rates if allowed |
| Customers | /customers, search, merge | Owner, staff |
| Orders | /orders: confirm, items, estimates, assign, complete, deliver | Owner, staff |
| Owner decisions | reprice, changed old gold rate, cancel with an advance, refund, invoice cancel, credit note | Owner |
| Goldsmith | /jobs/assigned, progress, done | Assigned goldsmith, owner, staff |
| Repairs, sales | /repairs, /sales | Owner, staff |
| Billing | /invoices, /payments, /old-gold | Owner, staff |
| Dashboard, reports | /dashboard, /reports/{type} | Owner. Staff if allowed |

**The design needs these calls, which the SRS outline does not list:**

| **New call** | **Purpose** |
|---|---|
| POST /attachments/{id}/complete | Confirm that an upload finished, then check its type and size |
| GET /attachments/{id}/link | Get a short-lived link to view a photo |
| GET /documents/{type}/{id}/pdf | PDF of an estimate, receipt, credit note or refund, not only an invoice |
| POST /customers/{id}/hide | Hide personal details when allowed (FR-CUS-04) |
| GET /me | The signed-in person, role and allowed actions |
| GET /app-info | Tell old app versions to update |

## 9. Mobile app

- **Screens:** They follow the prototype. Labels come from Kannada and English word lists, not from the code.
- **Structure:** Each feature has its screens, its state and its API calls in one folder. Riverpod is proposed for managing state.
- **Prices:** The app asks the server for a preview while staff type. It never works out a price itself.
- **Weak signal:** Typed details stay on the screen, and Save can be tapped again safely. Photos upload in the background and retry. Nothing is booked, billed or paid until the server confirms it.
- **Saved on the phone:** Only the phone key, language choice and photos waiting to upload. Customer and bill data is not kept after the app closes.
- **Printing and sharing:** The PDF opens in the phone’s own print and share screens, so any printer or app that phone supports can be used.
- **Phones supported:** Android 8 and iOS 16 or later are proposed. Check a few shops’ phones first.

## 10. Photos, PDFs and SMS

- **Photos:** The app reduces each photo to about 300 KB, then uploads it directly to private storage with a link that works for 10 minutes. Uploads over 5 MB or that are not images are refused.
- **PDFs:** The server makes them from the frozen bill using a web-page template that matches the bill layout in SRS section 4.9. A Chromium-based PDF maker runs beside the server. Every PDF is kept as it was given to the customer.
- **Payments on a bill:** The bill’s price never changes. Payments received and balance due are as of the time of printing.
- **Kannada names:** A customer’s name typed in Kannada must print correctly. This is tested in the first week, because many PDF tools join Kannada letters wrongly.
- **SMS:** The provider sits behind a small interface, so it can be changed without touching sign-in. If SMS is down, people who already have a PIN can still work.
- **SMS abuse:** Limits apply for each number, each phone and the whole platform each day, so that nobody can run up the SMS bill.

## 11. Hosting and operations

### 11.1 Layout

![A load balancer sends requests to two server copies in different zones. The main database has a standby copy in the second zone. Files, secrets, logs and backups are separate services.](Jewellery_App_HLD_v1.1_images/figure-6-hosting.png)

*Figure 6. Live system in AWS Mumbai*

- **Two copies of the server** run in separate AWS buildings (zones). Updates replace one at a time, so shops do not see a break.
- **The database has no internet address.** Only the server can reach it. If it fails, the standby copy takes over, usually within a few minutes.
- **Two separate systems:** Test and Live, in separate AWS accounts. Real customer data is never copied to Test.
- **Growth:** For more shops, add server copies and choose a larger database size. The design does not change.

### 11.2 Releases

Code is kept in GitHub. Each change is built and tested automatically and goes to Test. A person approves the step to Live. Database scripts are written so that the previous server version still works, which allows a quick step back.

### 11.3 Backup and monitoring

| **Need** | **SRS target** | **Design** |
|---|---|---|
| Data that could be lost | 24 hours at most | About 5 minutes, using point-in-time recovery for 35 days |
| Time to restore | 8 hours | Under 4 hours is expected. Prove it with a test before launch, then every 6 months |
| Whole Mumbai region lost | Not stated | A daily backup copy in AWS Hyderabad |
| Deleted or replaced photo | Not stated | Older copies of files are kept for 90 days |
| Availability | 99.5% a month | Two server copies and a standby database |

Alarms go to the support person’s phone and email when the site does not answer, errors rise, the database is nearly full, a backup fails or SMS sending fails. Logs carry a request number and shop ID, but no names, mobile numbers, OTPs or PINs.

### 11.4 Monthly cost

Calculated from AWS’s published Mumbai prices in December 2026, for 730 hours a month and ₹93 to a dollar. AWS prices and the exchange rate change.

| **Live system** | **US \$** | **₹** |
|---|---|---|
| Two server copies (each 1 processor, 3 GB) | 46 | 4,278 |
| Load balancer and internet addresses | 34 | 3,162 |
| Database with standby copy (2 GB memory, 50 GB disk) | 74 | 6,882 |
| Photos and PDFs (first month to end of year one) | 1 to 15 | 93 to 1,395 |
| Logs, alarms, secrets and second-region backup (estimate) | 13 | 1,209 |
| Total before GST | 168 to 182 | 15,624 to 16,926 |
| **Total with 18% GST, rounded** | | **18,500 to 20,000** |

- **Test system:** About US \$70, or ₹7,700 with GST. Switching it off at night and on Sundays reduces this.
- **OTP SMS:** About ₹250 a month for 500 people at two messages each and ₹0.25 a message.
- **For each shop:** Live, Test and SMS together come to about ₹280 a month with 100 shops, or up to ₹560 with 50. This is a floor for the plan price, before support and development.
- **App stores:** Google Play has a one-time fee of US \$25, and Apple charges US \$99 a year.
- **Possible saving:** Without the standby database, the live system costs about ₹4,100 a month less with GST. A database failure could then stop billing for an hour or more, so this is not recommended.

## 12. Security and privacy

| **Risk** | **Protection** |
|---|---|
| One shop sees another’s data | The four checks in section 5, tested on every change |
| Lost or stolen phone | PIN needed after 5 minutes. 5 wrong PINs cancel the phone key. Owner can sign the user out |
| OTP or PIN guessed | 5 tries, 5-minute OTP, limits on requests. Easy PINs are refused |
| Database copied by an attacker | Disk encryption. OTPs and PINs are hashed with a secret key kept outside the database, because a 4-digit PIN could otherwise be guessed quickly |
| Staff misuse | Owner-only actions, discount limit, add-only payments and audit records |
| Files leaked | Private storage and links that expire in 10 minutes |
| Server passwords leaked | Kept in AWS Secrets Manager, never in the code. Two-step sign-in for everyone with AWS or GitHub access |
| Weak outside libraries | Automatic check on every build, with monthly updates |

**Indian rules to check with a lawyer before launch:**

- **Digital Personal Data Protection Rules, 2025:** Most duties start in May 2027. They include security measures, keeping logs for at least one year, and telling the Data Protection Board and affected people about a breach, with details to the Board within 72 hours. The design keeps access logs for one year.
- **CERT-In directions, 2022:** Keep system logs in India for 180 days and report serious cyber incidents within 6 hours. The Mumbai logs and the alarms support this.
- **Role of each party:** The shop decides why customer data is collected, and the platform handles it for the shop. The agreement with each shop should say so.

## 13. Points for the owner to approve

Development can start with the recommended choices. H1 and H2 matter most, because they affect cost and daily use.

| **No.** | **Question** | **Recommended** |
|---|---|---|
| H1 | Is AWS Mumbai acceptable at about ₹18,500 to ₹20,000 a month, plus the test system? | Yes. Open the AWS account in the business’s own name, not a developer’s. |
| H2 | Is it acceptable that the app needs internet for every booking, bill and payment? | Yes, for the first release. Working offline risks duplicate bill numbers and wrong rates. |
| H3 | When a customer is owed money and leaves it as credit, can it be used on a different order? | Not in the first release. It stays on that order until it is refunded. Using it elsewhere needs a new step in the SRS. |
| H4 | What should happen when the platform admin blocks a shop? | Nobody in that shop can sign in, and its data is kept. The SRS explains expiry but not blocking. |
| H5 | Which SMS provider? | Compare two Indian providers on delivery speed and DLT help. Start registration now, because sign-in depends on it. |
| H6 | Who watches the alarms and looks after the live system? | Name one person and one backup before the trial shops start. |

Questions Q1 to Q5, Q7, Q9, Q11 and Q13 in SRS section 11 are still open. None of them stops the design. If Q1 changes to a minimum advance, it becomes one extra check at booking.

## 14. Build order and testing

| **Stage** | **What is built, in order** |
|---|---|
| First proofs | A Kannada name on a PDF bill, an OTP by SMS, and the shop separation test. These are the least certain parts |
| Prepare | OpenAPI file, database scripts, Test system, automatic build. Begin DLT registration and open the app store accounts |
| 1A: Core | Sign-in, shops, settings, customers, rates, pricing, orders, invoices, payments |
| 1B: Counter and repairs | Sales, old gold, repairs, credit notes, dashboard, reports |
| Launch | Load test, security test, restore test, trial with one or two shops, store release |

- **Pricing tests:** Every example in SRS section 5 is an automatic test, to the last paisa.
- **Acceptance tests:** AC-01 to AC-29 each have at least one test. Where possible it is automatic.
- **Same-moment tests:** Many bills are issued at the same moment, and the same payment is sent twice (AC-12, AC-14).
- **Load test:** 50 requests a second with 100 shops of sample data, within the SRS time limits.
- **Store rules:** New Android apps must target Android 16 (API level 36). Reviewers use the test account in FR-SGN-12.

## 15. Sources

Checked on 27 December 2026.

- AWS prices: AWS Price List files for Asia Pacific (Mumbai), published 10 to 18 December 2026.
- [AWS support dates for PostgreSQL](https://docs.aws.amazon.com/AmazonRDS/latest/PostgreSQLReleaseNotes/postgresql-release-calendar.html)
- [Spring Boot support dates](https://ecorpit.com/spring-boot-4-1-end-of-support-2027/) and [Java versions](https://docs.spring.io/spring-boot/4.1/system-requirements.html)
- [Flutter release notes](https://docs.flutter.dev/release/release-notes), and Maven Central for the Spring Boot 4.2 release
- [Google Play target Android version](https://support.google.com/googleplay/android-developer/answer/11926878?hl=en)
- [Digital Personal Data Protection Rules, dates and duties](https://www.taxmann.com/post/blog/analysis-indias-dpdp-act-and-rules/)
- [CERT-In directions, overview](https://www.mondaq.com/india/security/1191962/an-overview-on-the-cert-in-cyber-security-directions-2022)
- [OTP SMS prices in India](https://productgrowth.in/numbers/sms-otp-cost-india/), a published estimate and not a quotation
- [Rupee rate on 24 December 2026](https://www.etvbharat.com/en/business/rupee-vs-us-dollar-exchange-rate-on-december-24-2026-enn26122401004)
