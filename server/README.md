# Jewellery Shop server: foundation

The database, the price calculation and the safe-saving plumbing that every later feature builds on.
No HTTP endpoints yet. Spec: `docs/superpowers/specs/2026-12-27-server-foundation-design.md`.

## Run the tests

```
./mvnw verify
```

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
| `NumberingTest` | 40 bills at the same moment, 10 failing: numbers 1 to 30, no gap or repeat (AC-12); new year restarts at 1; orders, repairs and sales start at 1001 and never restart |
| `RequestKeysTest` | A repeated key returns the first answer; other details give `KEY_REUSED`; a concurrent repeat waits; a key with no stored answer is refused, never re-run (AC-14 base) |
| `ArchitectureTest` | Module boundaries (Spring Modulith), SQL names only its own module's tables, pricing has no database dependency |

## Decisions made while building

- Row level security is enabled, not forced, so the owner role (migrations, test fixtures) is not bound by it.
  The server's role owns no table and is always bound.
- `session` carries `tenant_id` so its shop link is a normal composite link.
- No default privileges: a table added later is closed until its migration grants it.

## Not built yet

Sign-in and SMS, HTTP APIs and the OpenAPI file, PDF documents and the Kannada check, the Flutter app, sales,
repairs, reports, hosting and launch tests. Each is its own sub-project (spec section 1).
