# Sign-in: Design Spec

*Sub-project 2 of the Jewellery Shop App | 27 December 2026*
*Sources: SRS 2.6 (4.12, AC-24 to AC-28), ADR-12, LLD 1.0 (2.1, 4, 8.1, 8.2, 8.10, 11). Builds on the server foundation.*

## 1. Purpose

A person signs in on a phone with mobile number and OTP, sets a PIN, and afterwards opens the app with the PIN. Every
later request is checked for session, phone, membership and shop. This is also the server's first HTTP layer, so it
sets the request pipeline and error format that later sub-projects use.

## 2. Scope

**In**
- Endpoints: `/auth/otp/request`, `/auth/otp/verify`, `/auth/pin`, `/auth/pin/verify`, `/auth/refresh`,
  `/auth/select-shop`, `/auth/logout`, `/me`, `/app-info`, all under `/api/v1`; `/health/live` and `/health/ready`.
- Request pipeline, error format, role check, limits.
- SMS interface with a development sender; first platform administrator from a setting; app store review account.
- OpenAPI file for these paths, checked against the server.
- Timed cleaning of OTP rows, ended sessions and the sign-in log.

**Out**
- Real SMS provider and the OTP-by-SMS proof: they wait for H5 and DLT registration. Sign-in cannot go live before then.
- Creating shops and users, `/users/{id}/sign-out`, changing a mobile number (sub-project 3). This one only obeys
  `active` and `signed_out_at`; tests set them directly.
- Flutter screens, AWS Secrets Manager, alarms.

## 3. Decisions

| Decision | Choice |
|---|---|
| Request security | Spring Security, stateless, with one custom filter for opaque tokens. No JWT: AC-27 needs access to end on the next request |
| SMS | `SmsSender` interface. The development sender writes the OTP to the console and exists only in the `dev` profile. In any other profile the server refuses to start without a real sender |
| First administrator | Setting `jewel.platform-admin-mobile`. Created at startup only if no platform administrator exists |
| OpenAPI | `server/api/openapi.yaml`, started now, extended by each later sub-project |
| Database changes | New script `V2__sign_in.sql`. V1 is published and is not edited again |

## 4. Structure

| Unit | Does | Uses |
|---|---|---|
| `shared` (additions) | `ApiException(httpStatus, code, params)`; `UserTx`, a transaction that sets `app.user_id`; an injected `Clock` | |
| `signin` | Public: `resolve(token)`, `Principal`, `requestOtp`, `verifyOtp`, `setPin`, `changePin`, `verifyPin`, `chooseShop`, `refresh`, `logout`. Holds its controllers. SQL, hashing and limits are internal | `shared` |
| `web` | Request number, token filter, role check, error answers, `/app-info`, health | `signin`, `shared` |

`signin` never uses `web`, so there is no cycle.

### 4.1 Reading other modules' tables

`signin` may **read** `membership`, `tenant`, `subscription` and `shop_settings`, and write none of them. It needs them for:

1. the check on each request,
2. deciding whether a number may receive an OTP,
3. the list of shops to choose from,
4. the shop, plan end date and allowed actions in `/me`.

The ownership test gets a separate read-only list, so an INSERT or UPDATE on these tables from `signin` fails the build.

### 4.2 Two database steps for the request check

LLD 4.4 asks for one query. Row level security makes that impossible: `membership` rows are hidden until the database
knows the person or the shop. So `UserTx` does this in one transaction:

1. Read `session` and `device` by token hash. These have no shop rule.
2. Set `app.user_id`, then read the membership, shop, plan and settings flags.

`shop_settings` is only visible with the shop set, so its flags are read through `TenantTx`, for `/me` and
`/auth/select-shop` only. `app.user_id` and `app.tenant_id` are never set in the same transaction, because the
`own_memberships` rule would then also show the person's other shops.

## 5. Request pipeline

1. `X-Request-Id`: always made by the server, put in the log context and returned.
2. Token from `Authorization: Bearer`. No token is needed for the OTP calls, `/auth/pin` with a setup token,
   `/auth/pin/verify`, `/app-info` and health. Every other path is closed by default.
3. `resolve(token)` applies LLD 4.4. If a check fails the answer is `SESSION_ENDED`, or `SHOP_BLOCKED` for a blocked shop.
4. Limit of 120 requests a minute for each session.
5. Role check from an annotation on the controller method. A method without one fails a test.
6. The service opens its own transaction.

Errors are `application/problem+json` as in LLD 8.1. Unexpected errors return `UNEXPECTED` with the request number and
no detail.

## 6. Behaviour

### 6.1 OTP

- **Mobile number:** Indian numbers, stored as `+91` and 10 digits starting 6 to 9. Anything else gives `FIELD_INVALID`.
- **Request:** takes a lock on the number, checks limits, saves the row, commits and answers. The SMS is sent afterwards
  on a separate thread, and `sms_status` is updated. Registered or not, the answer has the same fields and the same work
  is done before it.
- **Who gets an SMS:** the platform administrator, or a person with an active membership in a shop that is not blocked.
- **Verify:** one statement adds 1 to `tries` if the row is unused, unexpired and under 5 tries, and commits before the
  code is compared. An unregistered number has no hash, so every code gives `OTP_WRONG`. When the statement matches no
  row the answer is `OTP_EXPIRED`.
- **Success:** marks the OTP used and returns a setup token that works once, for 10 minutes.

### 6.2 PIN

- **First PIN:** the setup token is used up in the same transaction that creates the `device` row and the session. The
  phone key is returned once and never again. The app replaces any older phone key with it.
- **Easy PINs refused:** four equal digits, runs up or down by one, and pairs such as 1212.
- **Daily PIN:** adds 1 to `pin_fails` and commits, then compares. Correct sets it to 0. The fifth wrong PIN sets
  `revoked_at` and answers `PIN_LOCKED`.
- **`OTP_NEEDED`:** for an unknown or revoked phone key, or one unused for 30 days.
- **Change PIN:** needs a session and the current PIN. A wrong current PIN counts in the same way.

### 6.3 Sessions and shops

- A token is replaced at refresh and must be under 60 minutes old. A session ends after 15 minutes without a request or
  12 hours in total.
- With exactly one choice (one shop, or administrator with no shop) it is chosen automatically. Until a shop is chosen,
  only `/me`, `/auth/select-shop`, `/auth/pin`, `/auth/refresh` and `/auth/logout` work.
- `signed_out_at` later than the phone's last OTP refuses that shop only. Other shops still work.
- Logout ends the session. With `removePhone: true` it also revokes the phone key.

### 6.4 Secrets

As LLD 4.3: OTP by HMAC-SHA-256, PIN by Argon2id over an HMAC, phone key and tokens by SHA-256. Comparisons take
constant time. OTP and PIN hashes carry a key number; settings hold a current key and older keys. The server refuses to
start if keys are missing or shorter than 32 bytes.

### 6.5 Limits

- OTP limits as LLD 4.5, counted from `otp_request` for each number, installation and address. Unregistered numbers count
  in the same way.
- The platform limit of 2,000 a day counts only messages actually handed to the sender, so that requests for invented
  numbers cannot shut sign-in for everyone.
- The session limit is counted in memory in each server copy. With two copies the real limit is up to 240 a minute.
- The internet address is taken from the load balancer's header only when a setting says there is one. Otherwise the
  header could be faked to avoid the limit.

### 6.6 Review account (FR-SGN-12)

Settings hold a mobile number and a fixed 6-digit code. No SMS is sent. The code works only if every shop of that person
has `is_demo` set and the person is not a platform administrator.

## 7. Running

- **Two database logins:** Flyway connects as `jewel_owner`, the server as `jewel_app`. At startup the server checks that
  its login owns no table and cannot bypass row level security, and stops if it can.
- **Time zone:** the program sets itself to UTC at start. This avoids PostgreSQL 18 refusing the Windows name
  `Asia/Calcutta`. Shop days still use the shop's own time zone.
- **Cleaning tasks (LLD 11.1):** OTP rows over 24 hours and sessions ended over 7 days ago, hourly; sign-in log over
  1 year, daily. Each takes an advisory lock so only one server copy runs it. A session that timed out without a logout
  counts as ended.
- **`V2__sign_in.sql`:** indexes for the limit counts, for sessions by phone and for memberships by person.
- **Sign-in log:** every OTP and PIN result, lockout and sign-out. Never a mobile number, OTP or PIN.

## 8. Tests

All run over HTTP against the real server and PostgreSQL 18, with a clock the test controls.

| Test | Proves |
|---|---|
| First sign-in, then PIN only | AC-24 |
| OTP wrong, used, 5 minutes old, 5 wrong tries; 5 wrong PINs | AC-25 |
| Unregistered number: same status, fields and headers; sender not called | AC-26 |
| Deactivated while signed in on two phones: both refused on the next request; the other shop still works | AC-27 |
| PIN of phone A with the key of phone B | AC-28 |
| 20 wrong PINs at the same moment, then the right one | Tries are counted before comparing |
| Same OTP or setup token used twice at the same moment | Works only once |
| Each limit in LLD 4.5, just under and just over | Limits |
| Idle 15 minutes, token over 60 minutes, session over 12 hours, phone unused 30 days | Time limits |
| Blocked shop; signed-out membership; membership from another person | LLD 4.4 |
| Review code for a shop that is not a demo | Refused |
| Logs of a full sign-in searched for the number, OTP, PIN, tokens and phone key | Nothing readable is logged. Run without the `dev` sender |
| Start without keys, without a sender, or connected as `jewel_owner` | Server refuses to start |
| OpenAPI paths and methods against the server's, and answers against its schemas | Contract |
| Every controller method has a role rule | Nothing is open by accident |

## 9. Risks

- **SMS is unproven.** Delivery, wording and DLT approval are untested until a provider is chosen. Start H5 now.
- **ADR-12** is accepted, but its time limits and number of tries are still proposals. They are settings.
- **Blocked shops (H4)** are refused at sign-in, as the HLD proposes. The owner has not confirmed this.

## 10. Done when

All tests in section 8 and all foundation tests pass with `./mvnw clean verify`, and the README explains how to start the
server locally and sign in with the development sender.
