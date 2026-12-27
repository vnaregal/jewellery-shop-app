# Server Foundation: Design Spec

*Sub-project 1 of the Jewellery Shop App | 27 December 2026*
*Sources: SRS 2.6, HLD 1.1, ADR 1.0, LLD 1.0 (the LLD wins on detail; the SRS wins where they conflict)*

## 1. Purpose

Build the part of the server that every later feature depends on and that carries the most risk: the database with shop separation, the price calculation, and the safe-saving plumbing. It has no HTTP endpoints. Success means the proof tests in section 6 pass on a real PostgreSQL 18.

This is sub-project 1. Later sub-projects, each with its own spec, plan and build:

1. **Server foundation (this spec)**
2. Sign-in (OTP, PIN, sessions) and the OTP-by-SMS proof
3. OpenAPI file, shop setup, customers, rates
4. Orders, billing, payments (release 1A)
5. PDF documents and the Kannada proof
6. Flutter app, from the prototype
7. Sales, old gold, repairs, credit notes, reports (release 1B)
8. Hosting, release pipeline, launch tests

## 2. Scope

**In**
- Maven project in `server/`, Java 25, Spring Boot 4.2.x, Spring Modulith, Flyway, Testcontainers with PostgreSQL 18.
- `V1__schema.sql`: all 38 tables (LLD Appendix A), RLS on the 29 shop tables, roles `jewel_owner` and `jewel_app`, grants (LLD 3.3), constraints and the frozen-invoice guard.
- `pricing` module: pure `BigDecimal` code (LLD 6).
- Plumbing: tenant-setting transaction wrapper, `number_series` allocator, `request_key` helper, module-boundary tests.

**Out**: sign-in, any HTTP API, OpenAPI, PDF, SMS, Flutter, hosting. Spring Boot is on the classpath only to supply transactions and `JdbcClient`.

## 3. Decisions

- **Build tool: Maven** (owner's choice, 27 Dec 2026). Maven Wrapper (`mvnw`) is committed. Java 25 is selected with the Maven toolchains plugin; a JDK 25 must be available (see 7).
- **Package root** `app.jewel`; one package per module, code in `internal` is private (LLD 2).
- **SQL by hand** with `JdbcClient` and records; no ORM (LLD 2).
- **Repo layout:** monorepo. `server/` now, `app/` (Flutter) later. `FSD/`, `TECH/` and `docs/` stay as they are.
- **The LLD's files `V1__schema.sql`, `schema_test.sql` and `Pricing.java` were not in the folder.** They are rebuilt here from LLD Appendix A and section 6. If the originals turn up, they are compared against the rebuilt ones, and any difference is resolved in favour of the LLD text.

## 4. Components

| Unit | Does | Depends on |
|---|---|---|
| `db/migration/V1__schema.sql` | Tables, RLS, roles, grants, constraints, triggers | Nothing |
| `app.jewel.pricing` | `priceItem`, `priceRepair`, `priceOldGold`, `splitInclusive`, invoice rounding. No tables, no database | Nothing |
| `app.jewel.shared.tenant` | Wrapper that starts a transaction and runs `set_config('app.tenant_id', id, true)`. Unset gives zero rows | Spring JDBC |
| `app.jewel.billing` (numbering only) | `nextNumber(tenant, docType, period)` using the locked-counter upsert (LLD 5.1) | tenant wrapper |
| `app.jewel.shared.idempotency` | `request_key` insert, replay, `KEY_REUSED` check (LLD 5.2) | tenant wrapper |
| Architecture tests | Modulith boundary check; SQL-text check that a module names only its own tables | All modules |

Each unit can be tested alone. `pricing` has no dependency on the others.

## 5. Data rules to implement (from LLD 3 and HLD 6.2)

- UUID v7 IDs made by the server; primary key `(tenant_id, id)`; every link includes `tenant_id`.
- NUMERIC(14,2) money, NUMERIC(12,3) weight, NUMERIC(14,2) rate, NUMERIC(5,2) percent. No floating point anywhere.
- Text choices as CHECK constraints. `version` column on changeable rows.
- RLS policy `shop_only` using `current_tenant()` on all 29 shop tables; none on the 9 platform tables.
- `jewel_app` owns no table and cannot bypass RLS. Grants exactly as LLD 3.3: add-only, invoice limited to status and cancellation columns, delete only on the five cleaning tables.
- One active invoice per job (partial unique index). Frozen invoice enforced by column-level grants plus a guard trigger.
- Repair `weight_reason` required by the database when final and intake weights differ.

## 6. Proof tests (all on real PostgreSQL 18)

| Test | Proves |
|---|---|
| Shop separation, every shop table | Shop A reads and writes nothing of shop B's. With no tenant set, zero rows. A cross-shop foreign key is refused (AC-01 at database level) |
| Permissions | A test compares the real grants with the LLD 3.3 table. `jewel_app` cannot update or delete payments, audit rows, invoice lines |
| Frozen bill | Update of an issued invoice's amounts fails; cancellation columns succeed |
| Numbering (AC-12) | 40 parallel requests on one counter, 10 forced to fail: the 30 saved get 1 to 30, no gap or repeat |
| Request key (AC-14 base) | Same key and body returns the first result; same key, different body gives `KEY_REUSED` |
| Pricing | P1 to P9 (LLD 6.4); SRS 5.2 final bill total 1,23,534.00 with CGST and SGST 1,799.04 each and round-off −0.08; balance 55,534.00; ring minimum making 800.00; SRS 5.3 return example ends at 0.00; no-GST shop; mixed GST groups |
| Boundaries | Build fails if a module uses another's `internal` code or tables |

## 7. Environment

- This machine has Java 17, Docker, Node, Flutter. Maven is not installed.
- Plan: commit the Maven Wrapper, and use the toolchains plugin with a JDK 25. If a JDK 25 is not present, install it once (for example by Adoptium zip into a user folder, no admin rights); this is a setup step in the plan, not a code change.
- Docker must be running for Testcontainers.
- Exact versions are taken from Maven Central at build time. If Spring Boot 4.2.1 is unavailable, use the newest 4.x release and record it.

## 8. Risks

- ADR-01 to ADR-11, 13 and 14 are still "Proposed". This sub-project depends only on ADR-04 to ADR-06 and ADR-08 to ADR-11. Changing ADR-03 (offline) would force a redesign of the request-key and numbering parts.
- The GST-on-keep-advance, rounding, cash limit and cancel-days values are awaiting the CA. They are settings in the schema, not code, so they can change later.
- The rebuilt schema could drift from the lost original. Mitigation: the tests above are derived from the LLD text, not from the SQL.

## 9. Done when

All tests in section 6 pass from a clean checkout with one command (`./mvnw verify`), and a short README in `server/` says how to run them.
