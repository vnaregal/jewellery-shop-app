# Jewellery Shop App: Architecture Decision Records

*ADR version 1.0 \| 27 December 2026 \| Based on HLD version 1.1 and SRS version 2.6*

## 1. Summary

An architecture decision record (ADR) keeps one technical decision, the reason for it, and the options that were not chosen. A developer who joins later can then see why the app is built this way. This document has 14 records.

**One record is accepted and 13 are waiting for the owner’s approval.** ADR-01 to ADR-03 need the owner’s own judgement, because they affect the monthly cost and daily work in the shops. ADR-04 to ADR-14 are technical, and the owner can approve them together.

| **No.** | **Decision** | **Status** | **What it affects most** |
|---|---|---|---|
| ADR-01 | Host the app on Amazon Web Services (AWS) in Mumbai | Proposed | Monthly cost |
| ADR-02 | Run two server copies and a standby database | Proposed | Monthly cost |
| ADR-03 | The app needs an internet connection | Proposed | Daily work in shops |
| ADR-04 | All shops share one set of tables, protected by the database | Proposed | Data safety |
| ADR-05 | Build one server program, divided into modules | Proposed | Development cost |
| ADR-06 | Use Flutter, Spring Boot and PostgreSQL | Proposed | Development team |
| ADR-07 | Orders, repairs and sales share one job record | Proposed | Database |
| ADR-08 | Only the server calculates prices | Proposed | Correct bills |
| ADR-09 | Issued bills are frozen and payments are only added | Proposed | Correct bills |
| ADR-10 | Take bill numbers from a locked counter | Proposed | Correct bills |
| ADR-11 | Every money request carries a request key | Proposed | Correct bills |
| ADR-12 | Sign in with an OTP, then a PIN | Accepted | Daily work in shops |
| ADR-13 | Upload photos directly to private storage | Proposed | Data safety |
| ADR-14 | Make PDFs on the server from a web-page template | Proposed | Printed bills |

**How the status works**

- **Proposed:** Recommended, but not yet approved.
- **Accepted:** Approved by the owner. Developers follow it.
- **Replaced:** A newer record has taken its place. The old record stays in this document, so the history is not lost.

## 2. Decisions that need the owner’s judgement

### ADR-01: Host the app on AWS in Mumbai

**Status:** Proposed. This is question H1 in the HLD.

**Situation:** Shops need the app every working day, and it holds customers’ names, mobile numbers and bills. Nobody has been named yet to look after the live system, so routine work such as backups should be done by the hosting service.

**Decision:** Use AWS in its Mumbai region, with its managed database (Amazon RDS) and private file storage (Amazon S3). Keep a daily backup copy in the AWS Hyderabad region.

**Options compared**

| **Option** | **For** | **Against** |
|---|---|---|
| **AWS Mumbai** (chosen) | Data stays in India. Managed database, file storage and backups. Second Indian region for backup. | About ₹18,500 to ₹20,000 a month for the live system. Bills are based on US dollar prices. |
| Google Cloud or Microsoft Azure in India | Similar services, and both also have more than one Indian region. | Would also work. Their prices were not compared, and no clear benefit was found for this app. |
| One rented server | Lowest monthly price. | The team must handle updates, backups and failures itself. One failure stops every shop. |

**What follows from this**

- The test system adds about ₹7,700 a month. HLD section 11.4 has the full breakdown.
- The AWS account must be opened in the business’s own name, not a developer’s.
- The server and database are standard products, so they can be moved to another provider. File storage, alarms and secrets would need some rework.

**Look again if:** the monthly bill goes well above the estimate, or the business already has an agreement with another provider.

### ADR-02: Run two server copies and a standby database

**Status:** Proposed. Its cost is part of question H1 in the HLD.

**Situation:** If the live system stops, no shop can book, bill or take payment in the app. The SRS target is 99.5% availability, which allows about 3.6 hours of downtime a month.

**Decision:** Run two copies of the server in separate AWS buildings, and a standby copy of the database that takes over when the main one fails.

**Options compared**

| **Option** | **For** | **Against** |
|---|---|---|
| **Two servers and a standby database** (chosen) | One failure does not stop billing for long. Updates need no break. AWS says the database usually switches in 1 to 2 minutes. | Highest cost: about ₹18,500 to ₹20,000 a month. |
| Two servers, no standby database | Saves about ₹4,100 a month. | A database failure could stop all shops for an hour or more. |
| One server, no standby database | Saves about ₹6,600 a month in total. | A failed server or a bad update also stops all shops. |

**What follows from this**

- Nothing important may be kept only on one server copy, because the next request can go to the other copy.
- The standby does not replace backups. If a record is deleted by mistake, it is deleted on the standby too.
- Standby can be switched on later without redesigning the app, so a trial with one or two shops could start without it.

**Look again if:** the cost matters more than short stoppages during the trial. The standby should be on before paying shops join.

### ADR-03: The app needs an internet connection

**Status:** Proposed. This is question H2 in the HLD.

**Situation:** Several people in a shop use the app on their own phones at the same time. Today’s rate, the next bill number and each balance must be the same on all of them.

**Decision:** Nothing is booked, billed or paid until the server confirms it. When the signal drops, the typed details stay on the screen, and the person can safely tap Save again.

**Options compared**

| **Option** | **For** | **Against** |
|---|---|---|
| **Internet needed** (chosen) | One correct rate, bill number and balance. Customer data is not kept on phones. Simplest to build and test. | No booking or billing while there is no signal. |
| Save drafts without internet | Staff can type an order and send it later. | Customer data is stored on phones. The rate may change before the draft is sent. |
| Work fully without internet | Shops can bill at any time. | Two phones can give the same bill number, use old rates or show different balances. Much more work to build. |

**What follows from this**

- Each shop should have a second connection, such as a phone hotspot on another network.
- During a long break, the shop writes the details on paper and enters them later. The app uses the rate of the day they are entered. The SRS has no rule yet for entering an earlier day’s sale, so the owner should decide how shops handle this.
- Old bills cannot be opened without a connection, unless the PDF was already shared or saved.

**Look again if:** trial shops often lose their connection. Drafts without internet would be the first step to consider.

## 3. Structure of the system

### ADR-04: All shops share one set of tables, protected by the database

**Status:** Proposed. The owner has confirmed that the app is for many shops, about 50 to 100 in the first year.

**Situation:** Each shop must see only its own data. A programming mistake in one screen must not be enough to show another shop’s customers or bills.

**Decision:** Every shop-owned row carries the shop’s ID (tenant_id). The server takes the shop from the signed-in session, and PostgreSQL Row Level Security (RLS) also blocks rows from other shops.

**Options compared**

| **Option** | **For** | **Against** |
|---|---|---|
| **Shared tables with RLS** (chosen) | One upgrade and one backup for all shops. The database gives a second layer of protection. | The rules must be set up correctly on every table and tested. |
| A separate schema for each shop | Clearer separation inside one database. | Each table change must run once for every shop. Reports for the platform are harder. |
| A separate database for each shop | Strongest separation. One shop can be restored alone. | 100 upgrades and 100 backups for 100 shops, and a higher cost. |

**What follows from this**

- The server signs in to the database with an account that does not own the tables and cannot bypass RLS. PostgreSQL lets table owners and administrators skip these rules.
- The active shop is set again in every transaction. If it is missing, no rows are returned.
- PostgreSQL does not apply RLS when it checks links between tables. So every link must include tenant_id, or a record could point to another shop’s record.
- Restoring one shop’s data alone is slow, because backups hold all shops together.
- An automatic test tries every API with another shop’s IDs on each code change (AC-01).

**Look again if:** a large customer requires its own database, or one shop grows much bigger than the others.

### ADR-05: Build one server program, divided into modules

**Status:** Proposed. SRS section 7 already asks for this.

**Situation:** The expected load is small: about 50 requests a second at the busiest moment. Booking and billing must save several records together or not at all.

**Decision:** Build one Spring Boot program with separate modules, such as Orders, Repairs, Pricing and Billing. A module uses another only through its public functions, never through its tables.

**Options compared**

| **Option** | **For** | **Against** |
|---|---|---|
| **One program with modules** (chosen) | One thing to build, test and run. A bill, its payment and handover are saved in one transaction. | Without discipline, modules become mixed together. |
| Many small services | Parts can be scaled and released separately. | More servers, cost and failure points. Saving a bill across services is difficult. |
| One program without modules | Fastest start. | Hard to change safely after the first year. |

**What follows from this**

- An automatic test fails the build when one module uses another module’s tables.
- All modules are released together.
- A message queue such as Kafka is not needed. A few timed tasks do the cleaning work.

**Look again if:** one part needs much more capacity than the rest, or several teams must release separately.

### ADR-06: Use Flutter, Spring Boot and PostgreSQL

**Status:** Proposed. The owner’s original requirements document names these three. The versions are new proposals.

**Situation:** Shops use both Android phones and iPhones. The app needs secure storage for the phone key, the camera, printing, and Kannada and English text.

**Decision:** Use Flutter 3.50 for the app, Java 25 with Spring Boot 4.2 for the server, and PostgreSQL 18 for the database. Describe the APIs in one OpenAPI file, and use Flyway for database changes.

**Options compared**

| **Option** | **For** | **Against** |
|---|---|---|
| **Flutter app** (chosen) | One code base for Android and iOS. | The team must know Dart, the language Flutter uses. |
| Separate Android and iOS apps | Best fit with each phone. | Every screen is built and tested twice. |
| Website opened in a browser | No installation or store approval. | Weaker protection for the phone key, and less reliable photo uploads in the background. |

**What follows from this**

- Spring Boot 4.2 has free support until December 2027, so plan one upgrade a year.
- PostgreSQL gives exact decimal numbers, transactions and RLS, which ADR-04 and ADR-08 to ADR-10 depend on.
- The app’s network code is generated from the OpenAPI file, so the app and server cannot drift apart.

**Look again if:** the chosen development team has strong skills in a different server technology. Decide this before coding starts.

### ADR-07: Orders, repairs and sales share one job record

**Status:** Proposed.

**Situation:** Orders, repairs and ready-made sales have different steps. But all three have a customer, bills, payments and photos, and all three use the same balance formula.

**Decision:** Create one job table for the shared part. An order’s items, a repair and a sale’s items each have their own table linked to the job. Bills, payments and photos link only to the job.

**Options compared**

| **Option** | **For** | **Against** |
|---|---|---|
| **Shared job record** (chosen) | One balance formula and one way to bill and pay for all three types. | A developer must read two tables to see the whole order, repair or sale. |
| Three fully separate sets | Each type is simple on its own. | Billing and payment code is written three times, and the copies can start to differ. |
| One wide table for everything | Fewest tables. | Many empty columns, and the database cannot check which ones are required. |

**What follows from this**

- The job has a type and a status. Each type has its own allowed steps, checked in one place in the server.
- Reports on sales and unpaid balances can read all three types together.
- A new kind of work can be added later without changing bills and payments.

**Look again if:** a new type of work does not have one customer and one balance.

## 4. Correct money and bills

### ADR-08: Only the server calculates prices

**Status:** Proposed. The owner has confirmed the business rules it protects, including the booking rate.

**Situation:** The customer sees a preview, an estimate and a final bill. All of them must follow the same formula, to the last paisa.

**Decision:** One Pricing module on the server does every calculation. The app sends weights and choices, then shows the result. Money, weights and rates use exact decimal types, never floating-point numbers.

**Options compared**

| **Option** | **For** | **Against** |
|---|---|---|
| **Server only** (chosen) | One formula. A changed phone app cannot change a price. A rule can be corrected without a new app version. | Each preview needs a short request to the server. |
| App and server both calculate | Preview appears instantly. | Two copies of the formula can give different totals. |
| App only | Least server work. | Prices could be changed on the phone, and old app versions would keep old rules. |

**What follows from this**

- Booking copies the day’s rate onto each item. The final bill uses that copy.
- The app never sends a gold rate for an order or sale. For old gold, the server fills in today’s rate and accepts a different one only from the owner, with a reason.
- Money and weights travel as text, such as "123534.00", so that phones do not round them.
- Every example in SRS section 5 becomes an automatic test.

**Look again if:** previews feel slow in shops. First reduce how often they are requested.

### ADR-09: Issued bills are frozen and payments are only added

**Status:** Proposed. The SRS already requires that issued invoices are never edited.

**Situation:** A bill given to a customer must stay the same in the app, even if the shop later changes its address, tax rate or making charge. Money mistakes must be corrected without hiding what happened.

**Decision:** An issued bill keeps its own copy of all its details. Only its cancellation fields can change. Payments and audit records can be added, but not edited or deleted. The balance is calculated each time and is not stored.

**Options compared**

| **Option** | **For** | **Against** |
|---|---|---|
| **Frozen bills and add-only payments** (chosen) | The app always matches the printed bill. Every correction can be seen. | Staff must learn to correct a payment with an opposite entry. |
| Editable records with a change log | Corrections are quick. | The bill in the app can differ from the customer’s copy. |
| Store a running balance | Slightly faster lists. | The stored balance can become wrong when one update fails. |

**What follows from this**

- The server’s database account has no permission to edit or delete payments and audit records.
- A wrong bill is cancelled and replaced, or corrected with a credit note. The database allows only one active bill for each job.
- Hiding a customer’s personal details later does not change bills already issued. Check with the CA and lawyer how long bills must be kept.

**Look again if:** lists with balances become slow. A stored total could then be added as a copy only, never as the true figure.

### ADR-10: Take bill numbers from a locked counter

**Status:** Proposed. The SRS requires numbers in sequence for each shop.

**Situation:** GST Rule 46 asks for a consecutive serial number of at most 16 characters, unique within a financial year. Two people in a shop may issue bills at the same moment.

**Decision:** Keep one counter row for each shop, document type and financial year. Lock it while the bill is saved, in the same transaction. If saving fails, the number is not used up.

**Options compared**

| **Option** | **For** | **Against** |
|---|---|---|
| **Locked counter row** (chosen) | No duplicates and no gaps, even when saving fails. | Two bills in the same shop are saved one after the other. The wait is very short. |
| PostgreSQL’s built-in sequence | Fastest, with no waiting. | PostgreSQL warns that it leaves gaps when a save fails. |
| Highest number plus one | Easy to write. | Two bills at the same moment can get the same number. |

**What follows from this**

- Slow work, such as making the PDF, happens after the bill is saved. The counter is locked only for a moment.
- One shop never waits for another, because each has its own counter.
- A cancelled bill keeps its number, and the replacement gets a new one.
- An automatic test issues many bills at the same moment (AC-12).

**Look again if:** one shop needs more than one billing series, such as one for each branch.

### ADR-11: Every money request carries a request key

**Status:** Proposed. The SRS requires that a repeated request creates nothing twice.

**Situation:** On a weak signal, the server may save a payment while its reply is lost. The staff member sees an error and taps Save again.

**Decision:** The app gives each booking, bill, payment or refund a unique request key, and sends the same key when it tries again. The server stores the key with the result, and returns the first result for a repeated key.

**Options compared**

| **Option** | **For** | **Against** |
|---|---|---|
| **Request key** (chosen) | Safe to repeat. Works for every kind of request. | One more table, and every money screen must keep its key until the server answers. |
| Look for similar recent payments | No change in the app. | Two real payments of the same amount could be treated as one. |
| Disable the Save button after one tap | Very simple. | Does not help when the reply is lost or the app restarts. |

**What follows from this**

- The key is saved in the same transaction as the payment or bill, so both exist or neither does.
- If the same key arrives with different details, the server refuses it.
- Old keys are removed by a timed task. The LLD will set how long they are kept.
- An automatic test sends the same payment twice (AC-14).

**Look again if:** the app later allows work without internet (ADR-03).

## 5. Sign-in, photos and PDFs

### ADR-12: Sign in with an OTP, then a PIN

**Status:** Accepted by the owner on 27 December 2026. The time limits and number of tries below are still proposals.

**Situation:** Owners, staff and goldsmiths each use their own phone and open the app many times a day. Passwords are often forgotten or shared.

**Decision:** The first sign-in on a phone uses the mobile number and an OTP sent by SMS. The person then sets a 4-digit PIN for daily use on that phone.

**Options compared**

| **Option** | **For** | **Against** |
|---|---|---|
| **OTP first, then PIN** (chosen) | Quick every day, with nothing long to remember. The PIN is useless on another phone. | Depends on SMS for new phones and forgotten PINs. |
| OTP every time | No PIN to remember. | Slow at the counter, costs more, and stops when SMS is down. |
| Password | No SMS cost. | Often forgotten or shared, and harder to type. |
| OTP by WhatsApp | Published price is lower than SMS. | Not everyone may have WhatsApp on that phone. It could be added later. |

**What follows from this**

- The PIN is checked on the server, together with a long random key saved in the phone’s secure storage.
- An OTP lasts 5 minutes with 5 tries. The PIN is asked again after 5 minutes away, and 5 wrong PINs need a new OTP.
- OTPs and PINs are stored only as hashes made with a secret key kept outside the database.
- DLT registration for SMS in India must finish before launch. The provider sits behind a small interface, so it can be changed.

**Look again if:** OTP messages often arrive late, or shops ask for fingerprint or face unlock.

### ADR-13: Upload photos directly to private storage

**Status:** Proposed. The SRS already requires private storage and short-lived links.

**Situation:** Photos show customers’ jewellery and are part of the record for a repair. The plan allows for about 47 GB of photos a month with 100 shops.

**Decision:** The app reduces each photo to about 300 KB and uploads it directly to private Amazon S3 storage, using a link that works for 10 minutes. The database keeps only the photo’s details.

**Options compared**

| **Option** | **For** | **Against** |
|---|---|---|
| **Direct upload to private storage** (chosen) | The server is not busy with large files. Low storage cost. | An upload can stop halfway, so a second confirming call is needed. |
| Upload through the server | One simple call. | Slow phone connections keep the server busy. |
| Keep photos inside the database | Photos and records are backed up together. | The database and its backups become large and costly. |

**What follows from this**

- After the upload, the app calls the server, which checks the file’s type and size. Unfinished uploads are removed by a timed task.
- Files are stored under the shop’s ID. A viewing link is made only after the normal access checks.
- Anyone who receives a viewing link can open it until it expires, so links are short-lived and never logged.
- Photos waiting to upload stay on the phone until they are sent.

**Look again if:** storage cost becomes large. Older photos could then move to cheaper storage.

### ADR-14: Make PDFs on the server from a web-page template

**Status:** Proposed. The least certain part is printing Kannada correctly, so it is tested first.

**Situation:** The bill must follow the sample bill that the owner sent, and print names in Kannada or English. The same PDF is printed and shared.

**Decision:** The server fills a web-page template with the frozen bill, and a Chromium-based tool turns it into a PDF. Each PDF given to a customer is kept in private storage.

**Options compared**

| **Option** | **For** | **Against** |
|---|---|---|
| **Web-page template with Chromium** (chosen) | The layout is easy to change. Browsers join Kannada letters well. | Needs more server memory than a simple PDF library. |
| PDF library in Java | Light and fast. | Layout is written in code, and many libraries join Kannada letters wrongly. |
| Make the PDF on the phone | No server work. | Bills could look different on different phones and app versions. |

**What follows from this**

- The PDF is made after the bill is saved. If it fails, the bill is still valid and the PDF is made again.
- The Kannada font is included with the server, so every copy prints the same.
- Only a small number of PDFs are made at once, to protect the server’s memory. The load test must include them.
- The first week’s test prints a real Kannada name on the sample bill.

**Look again if:** the Kannada test fails, or PDFs use too much memory. The PDF maker could then run separately.

## 6. Decisions still to be made

These points do not have a record yet. The first four come from section 13 of the HLD.

| **Point** | **Who decides** | **What is needed** |
|---|---|---|
| SMS provider (H5) | Owner | Compare two Indian providers on price, delivery speed and DLT help. |
| Who looks after the live system (H6) | Owner | Name one person and one backup before the trial shops start. |
| Using a customer’s credit on another order (H3) | Owner | Proposed: not in the first release. |
| Blocking a shop (H4) | Owner | Proposed: nobody in that shop can sign in, and its data is kept. |
| Entering a sale from an earlier day | Owner | Needed after a long internet break (ADR-03). The SRS has no rule yet. |
| How the app manages screen data | Developers | Riverpod is proposed. The LLD will confirm it. |
| Oldest phones supported | Owner and developers | Android 8 and iOS 16 are proposed. Check a few shops’ phones first. |

## 7. Next step

After the owner approves the records, the low-level design (LLD) can start. It will set the exact tables, API fields, status steps and error codes, and it will follow these decisions. If ADR-01, ADR-02 or ADR-03 changes, the HLD must be updated before the LLD starts.

## 8. Sources

Checked on 27 December 2026. Costs, versions and support dates come from HLD version 1.1, which lists its own sources. The saving from running one server is calculated from the HLD’s figures.

- [PostgreSQL 18: Row Security Policies](https://www.postgresql.org/docs/18/ddl-rowsecurity.html), for who can bypass the rules and how links are checked
- [PostgreSQL 18: Sequence functions](https://www.postgresql.org/docs/18/functions-sequence.html), for gaps in built-in sequences
- [CGST Rule 46, tax invoice](https://taxinformation.cbic.gov.in/content/html/tax_repository/gst/rules/cgst_rules/active/chapter6/rule46_v1.00.html), for invoice numbers
- [Amazon RDS: Multi-AZ failover](https://docs.aws.amazon.com/en_en/AmazonRDS/latest/UserGuide/Concepts.MultiAZ.Failover.html), for the time a standby takes
- [Cloud regions in India](https://productgrowth.in/resources/guides/cloud-regions-india/), for AWS, Google Cloud and Azure
- [WhatsApp message prices in India](https://myoperator.com/blog/whatsapp-business-api-pricing-india-2026), a published price of ₹0.115 for an OTP and not a quotation
