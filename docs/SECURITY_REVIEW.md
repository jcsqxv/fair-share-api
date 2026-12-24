# FairShare API: security review

December 2026. Covers the security hardening work merged into `develop` in
PRs #69, #73, #74, #75, #79 and #82, the API security testing in #83, and the
currency fix found by it in #84.

This document records only what was actually run and found. Where a check was
limited, the limitation is stated.

## Scope

- **In scope:** the FairShare API in this repository (Kotlin, Spring Boot 4.2,
  Spring Security 7.2 as an OAuth2 resource server for Keycloak), its
  database migrations, CI workflows and dependencies.
- **Environment:** a local instance only. Integration tests run against
  Postgres and LocalStack in Testcontainers; the ZAP scan ran against the API
  on `localhost:8086` with the local Keycloak realm `fairshare-dev`. No other
  system was scanned.
- **Out of scope:** Keycloak's own configuration and hardening, the frontend,
  hosting and network infrastructure, and production data.

## Method

| Method | What was run | Result |
|---|---|---|
| Code review and failing-test-first fixes | Account linking, file upload, audit log, token validation, access control, invite codes, sorting | 6 vulnerabilities fixed, each with a test that failed before the fix |
| API security integration tests | Requests through the real Spring Security filter chain with MockMvc (`src/test/kotlin/.../shared/security/`) | 210 tests in the suite, all passing |
| Real token validation | `JwtValidationSecurityTest`: the production decoder configuration (`issuer-uri` only) against a local stand-in for Keycloak's discovery document and key set | Missing, expired, wrong-issuer, wrongly signed and malformed tokens all get 401 |
| CodeQL (`java-kotlin`, manual build) | On every push and PR, plus a weekly schedule; production code only | 7 alerts, all `java/spring-disabled-csrf-protection`, all dismissed (see finding 7) |
| Gitleaks (CLI 8.30.1) | Full git history on every push and PR | 316 commits scanned on the first run, no leaks; one test-only placeholder allow-listed in `.gitleaksignore` |
| Dependabot | Gradle and GitHub Actions, weekly | Running; Spring Boot and Kotlin updates are handled by hand (see remaining risks) |
| OWASP ZAP 2.17.1 API scan | `zap-api-scan.py` against the OpenAPI description, authenticated as a test user (`docs/security/ZAP_SCAN.md`); two runs | No confirmed vulnerability; one functional defect fixed (#84); unhandled client errors confirmed (see "ZAP scan results") |
| Follow-up probing | Hand-written requests through the real filter chain, to explain ZAP's 500s on the expenses endpoint | Confirmed the 500s are malformed JSON (R1); found minor validation gaps (R14) |

## Findings

Severity reflects impact on this application: **High** means another user's
account or data can be taken over or changed; **Medium** means a weakness
that needs extra conditions or exposes less; **Low** means information
leakage or hardening.

### 1. Account takeover through unverified email linking (High): fixed

- **Attack:** on first login, the API linked a Keycloak identity to an
  existing local user with the same email, without checking that the email
  was verified. An attacker could register in Keycloak with a victim's email
  address, never verify it, log in, and be signed in as the victim with
  access to all of the victim's groups.
- **Evidence:** `IdentitySyncServiceTest` and
  `IdentityLinkingSecurityIntegrationTest` reproduced the link with
  `email_verified=false`.
- **Fix:** an identity with an unverified email is rejected with 401, both
  when it would link to an existing user and when it would create a new one.
  Only a JSON boolean `true` counts as verified. A known identity can't change
  its stored email with an unverified claim. The Keycloak realm requirements
  are documented in the README.
- **Commits:** `aa56df4`, `de7f542` (#69).

### 2. File type taken from the client's claim (Medium): fixed

- **Attack:** uploads were accepted based on the `Content-Type` the client
  sent. A file declared as `image/png` could be HTML or a PDF; stored and
  served with that type, it can be used for phishing or stored content
  attacks.
- **Evidence:** `StorageServiceIntegrationTest` uploaded HTML and a PDF
  declared as `image/png`, and both were accepted.
- **Fix:** the type is detected from the file's first bytes (JPEG, PNG and
  WebP signatures). The stored key's extension and S3 content type come from
  the detected type, never from the request. The size check runs first.
  Empty, truncated and mislabelled files are rejected.
- **Commit:** `a3950ea` (#73).

### 3. Invite codes written to the audit log (Medium): fixed

- **Attack:** each invite code change wrote the code itself into the audit
  log's before/after snapshots. Anyone with access to audit data (operators,
  backups, log pipelines) could read live invite codes and join private
  groups.
- **Evidence:** `GroupInviteServiceTest` captured the snapshot and found the
  `code` field.
- **Fix:** snapshots no longer contain the code. Migration
  `V11__remove_invite_codes_from_audit_logs.sql` removes it from existing
  rows, tested by `InviteCodeAuditMigrationTest`.
- **Commits:** `cc8b111`, `64d997f` (#74).

### 4. Token without a subject caused a server error (Low): fixed

- **Attack:** a validly signed token with no `sub` claim reached the identity
  lookup with a null subject and failed with a `NullPointerException` (500).
  No data was exposed, but a malformed token should be an authentication
  failure.
- **Evidence:** the new unit and integration tests failed with the NPE.
- **Fix:** rejected with 401 before any lookup.
- **Commit:** `f747107` (#82).

### 5. Non-members could add expenses to any group (High): fixed

- **Attack:** `createExpense` checked that the payer and every participant
  were active members, but not the caller. A signed-in user who knew a
  group's ID and two members' IDs could post expenses into that group,
  changing what its members owe each other.
- **Evidence:** `AccessControlSecurityTest` sent the request as an outsider
  and got 201.
- **Fix:** the caller's membership is checked first, as `getExpenses` already
  did. Outsiders get 403 and nothing is saved.
- **Commit:** `d14a26e` (#83).

### 6. Sort values reached native SQL (Medium): fixed

- **Attack:** the expenses list is a native query, and `PageableSanitizer`
  turned any unmapped `sort` value into a column name in its `ORDER BY`.
  Spring Data rejected values with spaces, brackets or semicolons, so
  injection payloads such as `id;drop table expenses` or `(select 1)` were
  blocked. This was **not** exploitable SQL injection. But identifier-like
  values reached Postgres: `?sort=1` caused a SQL syntax error and
  `?sort=unknownField` a missing-column error, each returned as 500.
- **Evidence:** `SortParameterSecurityTest` recorded 500 for all 7 bad
  values.
- **Fix:** sort fields must be in an allow-list; anything else gets 400
  `INVALID_SORT`, and the error doesn't echo the input. Every field that sorted
  correctly before still works.
- **Commit:** `cdd757a` (#83).

### 7. CSRF protection disabled (accepted, not a vulnerability)

- **Report:** CodeQL alert `java/spring-disabled-csrf-protection` on
  `SecurityConfig` and six test configurations.
- **Assessment:** the API is stateless and authenticates only with an
  `Authorization: Bearer` header, which browsers don't attach automatically,
  so cross-site requests carry no credentials. CSRF protection would add
  nothing. `SecurityConfig` documents this and the condition that would
  change it (moving authentication to cookies).
- **Action:** production alert dismissed as "won't fix", test alerts as "used
  in tests". CodeQL now analyzes production code only.
- **Commits:** `c08dcee`, `ed52fdc` (#79).

## ZAP scan results

OWASP ZAP 2.17.1's API scan ran twice on 17 December 2026 against the local
API, authenticated as a test user. All reports were checked and contain no
token.

### Run 1: placeholder IDs

The first run exercised authentication and the top-level endpoints, but not
the group endpoints:

- ZAP sent path placeholders as literal text (`/groups/groupId/...`), so every
  group request was rejected as an invalid ID before reaching any logic.
- Creating a group always failed, because currency lookup was broken (R2).

Its alerts were the same kinds as in run 2, plus a 500 on
`/api/v1/currencies/supported` from R2. Run 1 led to three changes:

- the currency fix (#84);
- a step in `docs/security/ZAP_SCAN.md` that fills a real group ID and user
  ID into the OpenAPI description;
- `@ParameterObject` on the expenses list, so that `sort`, `page`, `size` and
  the filters appear as separate parameters ZAP can fuzz.

### Run 2: real IDs (the results below)

After #84, with a real group the test user administers: 25 of the scanned
URLs used the real group ID, and none used a placeholder.

| Alert | ZAP risk | Instances | Assessment |
|---|---|---|---|
| SQL Injection [40018] | High | 2 | **False positive.** See below. |
| Buffer Overflow [30001] | Medium | 5 | **False positive.** A JVM API has no buffer overflow. ZAP sent long random strings as `endDate`, `role` and `duration`; JSON parsing failed, and the catch-all handler returned 500 (R1). |
| Server Error response [100000] | Low | 51 | **Confirmed, low.** Unknown paths and malformed request bodies return 500 instead of 404 or 400 (R1). On real endpoints this covered creating and updating a group, creating an expense, and activating and deactivating invites. |
| Application Error Disclosure [90022] | Low | 1 | **Not confirmed as disclosure.** It flagged the 500 status on `POST /groups/{id}/expenses`. The body is a generic error with no stack trace or internal detail. Follow-up probing confirmed this endpoint returns 500 for an invalid enum, an invalid date or an out-of-range number in the JSON (R1). |
| Cross-Origin-Resource-Policy header missing [90004] | Low | 5 | **Accepted.** The responses are JSON for API clients and need a bearer token; the header protects resources loaded by browsers. Can be added if the API is ever served to browsers directly. |
| Client Error response [100000] | Info | 12 | Expected: 4xx responses to invalid input. |
| Non-Storable Content [10049] | Info | 5 | Expected: authenticated API responses shouldn't be cached. |

No alert showed one user reaching another user's group. Both runs
authenticated as a single user, so ZAP doesn't test cross-user access control.
The integration tests cover that instead (`AccessControlSecurityTest`,
`InviteCodeSecurityTest`, `SortParameterSecurityTest`).

**SQL injection triage.** Both runs reported boolean-based injection on
`POST /api/v1/groups`: run 1 in `name` and `description`, run 2 in `name` and
`currency`. ZAP raised it because responses to pairs such as `ZAP AND 1=1` and
`ZAP OR 1=1` differed. Those differences are expected:

- the endpoint creates a group and echoes it back, so each payload gives a
  different response;
- an invalid `currency` is rejected with an error message that repeats it.

No SQL in the codebase is built from request values. Currencies are checked
against an in-memory list, and groups are saved through JPA. Every
hand-written query (native SQL in `BalanceService`, `ExpenseRepository` and
`ExpenseSplitRepository`, and the JPQL `@Query` methods) binds values as
parameters. As a regression check, `SqlInjectionRegressionTest` sends ZAP's
payloads and confirms they are stored as plain text and that the caller sees
only their own group.

## Remaining risks

Found during this work and deliberately left out of scope. None is a known
way to read or change another user's data.

| # | Risk | Severity | Notes |
|---|---|---|---|
| R1 | Unknown paths and malformed requests returned 500 instead of 404 or 400: **fixed (FS-063)** | Low | The catch-all handler also caught Spring's `NoResourceFoundException` and `HttpMessageNotReadableException`. No details leaked, but it hid client errors in monitoring and confused scanners. `GlobalExceptionHandler` now extends `ResponseEntityExceptionHandler`, so every error Spring raises itself keeps its 4xx status in the usual error format. An unreadable body is a 400 `VALIDATION_ERROR` naming the field, and client errors are logged as warnings without the body. |
| R2 | Currency lookup was broken: **fixed in #84** | Medium (availability) | The client expected the provider's v2 format, but the default URL was v1; even v2 failed on a null field. Listing currencies, creating a group, changing the account currency and converting amounts all returned 500. Fixed by `f8e3a9a`, `1d855fe`, `36abeb7` and `51a8150`: v2 by default, only currencies the money code can convert, provider failures as 503 and never cached, and a startup warning for a non-v2 URL. ZAP run 2 created a group successfully. |
| R3 | No audience (`aud`) check on tokens | Medium | Any client's token from the `fairshare-dev` realm is accepted. Fixing it needs an audience mapper in Keycloak plus `jwt.audiences` in the API. |
| R4 | Group status checked before access rights: **fixed (FS-028)** | Low | Archive, reactivate, role changes, removing members and leaving checked the group's status first, which revealed to anyone with a group's ID whether it was archived. Viewing or editing a group and activating an invite revealed whether it existed. Access is now checked first, so outsiders get the same 403 for an active, archived or missing group. |
| R5 | Accounts linked before the fix to finding 1 | Medium | Identities linked through an unverified email before `aa56df4` were not reviewed or unlinked. |
| R6 | Upload content beyond the type check: **fixed (FS-057, FS-064)**, small remainder | Low | Uploads were stored exactly as sent, so a phone photo's EXIF GPS position, device and time reached every member who could see it. `ImageSanitizer` now keeps only the sections that draw the image (copied byte for byte, never re-encoded) and drops EXIF, XMP, IPTC, comments, text chunks, unknown sections and anything after the image's end, which is where polyglot payloads and phones' extra images usually sit. A sideways photo keeps a new EXIF block with only its orientation. A file whose structure doesn't parse is refused with 415. The storage path is no longer a caller's string: `ImageKind` picks the folder and the owner's ID the subfolder, and the database stores keys, not client links. **Remaining:** data hidden inside a kept section, such as an ICC colour profile or the image data itself, would need re-encoding to remove. |
| R7 | Invite code echoed in join errors | Low | `join()` error messages include the code that was sent. |
| R8 | Concurrent invite activation | Low | Two simultaneous `activate` calls can collide on the unique constraint and return 500. |
| R9 | No CORS configuration: **fixed (FS-060)** | Low | No CORS configuration existed, so browsers blocked cross-origin calls by default. This was safe, but a browser frontend on another origin needed explicit CORS rules. The origins in `CORS_ALLOWED_ORIGINS` (comma-separated, `FRONTEND_URL` by default) may now call the API with the methods and headers it uses, without credentials; other origins are refused. |
| R10 | Missing `email` claim, or a verified email change colliding with another user | Low | Both return 500 instead of a 4xx. |
| R11 | Unused WebSocket starter | Low | `spring-boot-starter-websocket` is on the classpath with no endpoints; it's unnecessary attack surface and could be removed. |
| R12 | Invite codes in old backups | Low | V11 removes codes from the live audit log, not from backups taken before it. |
| R13 | Dependency holds | Low | Kotlin stays on 2.3.x because ktlint 1.8.0 crashes on 2.4 and CodeQL's support lags; Dependabot ignores Kotlin minor and major updates. Revisit when both support 2.4. |
| R14 | Expense input validation gaps: **fixed (FS-025)** | Low | Found by follow-up probing, not ZAP. An equal split accepted the same participant twice; `amount` had no upper limit (the maximum 64-bit value was accepted); `notes` had no length limit; and dates as old as `0001-01-01` were accepted. These affected only the caller's own group's data. Each participant is now allowed once (with a unique index behind it), amounts and shares are capped at 10^12 minor units, notes at 1,000 characters, and dates at 5 years back. |
