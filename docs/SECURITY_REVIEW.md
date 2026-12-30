# FairShare API: security review

December 2026. Covers the security hardening work merged into `develop` in
PRs #69, #73, #74, #75, #79 and #82, the API security testing in #83, and the
currency fix found by it in #84.

A second review on 26 December 2026 covers the work merged since (#176); see
"Second review" below.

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
- **Accounts linked before the fix:** no database with real users ran the
  code from before `aa56df4` (17 December 2026): the API was
  first deployed later, and only development databases with test users existed. A
  database that did run it can be checked with this query. It lists every
  account with more than one identity, or with an identity linked more than
  a minute after the account was made, among identities linked before the
  fix reached that database (adjust the date to its deployment):

  ```sql
  SELECT u.id AS user_id, u.email, u.created_at, i.id AS identity_id,
         i.provider_name, i.external_subject, i.linked_at
  FROM users u
  JOIN external_identities i ON i.user_id = u.id
  WHERE i.linked_at < TIMESTAMPTZ '2026-12-18'
    AND (u.id IN (SELECT user_id FROM external_identities GROUP BY user_id HAVING COUNT(*) > 1)
         OR i.linked_at > u.created_at + INTERVAL '1 minute')
  ORDER BY u.id, i.linked_at;
  ```

  For each row, check in Keycloak whether the identity's subject belongs to
  the account's owner. To unlink one that doesn't, delete its row:
  `DELETE FROM external_identities WHERE id = '<identity_id>';`. The account
  and its data stay, and the next sign-in with that subject is checked under
  the fixed rules, so an unverified email can't link it again.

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

## Second review

26 December 2026, on `develop` at `0b2ed60`. It covers what was merged after
the first review: join requests and approval, account deletion, recurring
expenses and their daily job, the email outbox, notification emails and
unsubscribe links, image cleaning, S3 storage, idempotency keys and rate
limits. Local instance only; no other system was scanned.

### Method

| Method | What was run | Result |
|---|---|---|
| Gitleaks 8.30.1 | Full git history (Docker image `zricethezav/gitleaks`) | 430 commits, no leaks |
| Dependencies | Trivy was started on the locally built image but stopped: its Java database (975 MB) would have taken over two hours to download. OSV-Scanner 2.8.1 ran instead, on the same image's OS packages and on the 172 jars it ships | Jars: all 172 identified, no known vulnerability. OS: 32 Ubuntu binary packages (from 16 source packages) with known vulnerabilities, all from the base image (R17) |
| Code review | Access checks on every endpoint added since the first review; unsubscribe tokens; email rendering and headers; uploads and storage keys; account deletion and token revocation; idempotency replays; the recurring job acting as a member; rate-limit keys | No access-control problem found; details below |
| Probes through the real filter chain | A temporary MockMvc test with three users in two groups and a real SMTP server (GreenMail), not committed | All cross-group requests refused; R10 confirmed again; no header injection (R18) |
| OWASP ZAP 2.17.1 API scan (run 3) | `zap-api-scan.py` against the API on `localhost:8086`, as the realm's `dev` user | No confirmed vulnerability; two kinds of unhandled client error (R15, R16) |
| Rate limits by hand | `curl` against the running API with limits on and the per-address limit lowered to 5 | Behaves as documented |

**Run 3 set-up**, which differs from `docs/security/ZAP_SCAN.md`:

- A throwaway Keycloak 26.8.4 on port 8081 with the repository's
  `fairshare-dev` realm (token lifespan raised to 60 minutes), and a throwaway
  Postgres on port 5433, so the scan's data went nowhere real. The API ran with
  `KEYCLOAK_ISSUER_URI` and `DB_URL` pointing at them.
- `RATE_LIMIT_ENABLED=false` for the scan, since 120 requests a minute per user
  would have answered most of ZAP's requests with 429. The limits were checked
  separately, switched on.
- Real IDs for every path placeholder: a group administered by `dev` with a
  second member, an expense, a recurring expense, a pending settlement and a
  notification. 40 paths, none with a placeholder left.
- The Docker engine restarted on its own at 11:26:35 UTC, after ZAP had written
  its reports (11:26:19). Errors the API logged after that point came from the
  lost database connection and are left out.
- The reports were checked and contain no token.

### Code review results

- **Cross-group access.** Every new endpoint checks the caller's membership,
  and where needed their role, before reading anything. Resources are looked up
  by their ID together with the group's (`findByIdAndGroupId`), so a resource
  from another group is a 404 even to that group's admin.
- **Unsubscribe links.** `<userId>.<category>.<HMAC-SHA256>`, compared in
  constant time, with a secret of at least 32 characters that production must
  set. A link turns off one kind of email for one person. It never expires and
  sits in a URL by design (RFC 8058 one-click unsubscribe).
- **Email.** Every typed value is HTML-escaped. Links are built from IDs, not
  from typed text.
- **Uploads.** Only the person who added the expense, a payer or an admin can add
  a photo to it, and only whoever added a photo or an admin can remove it. (The
  review saw their predecessors, receipts and payer proofs.) Deleted expenses
  are filtered out at the entity level. Storage keys come from the server, not
  the client.
- **Account deletion.** Tokens issued at or before the deletion are refused
  (`deleted_identities`, keyed by a hash of provider and subject). The account
  is anonymised and its avatar deleted after commit.
- **Idempotency keys** are scoped to the user, and membership is checked before
  a stored result is replayed.
- **Recurring job.** It creates expenses as the creator only while the creator
  and everyone on the template are still active members and the group is open.
- **Audit log.** Admins only at the time; members can now read it too, without
  invite links and requests to join. It never shows IP addresses, and the recorded
  states hold IDs and amounts, not emails.
- **Production exposure.** Only `/actuator/health` (no details), and the API
  docs are off.
- **Rate limits.** The join limit matches `/api/v1/groups/join` exactly, ignoring
  a trailing slash. Spring Security's default firewall is not overridden; by
  default it rejects the encoded slashes, semicolons and double slashes that
  could dodge an exact match. That was read from the configuration, not tested.

### Probe results

| Probe | Result |
|---|---|
| A member of another group reads, pauses or approves this group's recurring expense or join request, through their own group's path | 404; nothing changed |
| The same requests through this group's path | 403 |
| A member who isn't an admin approves a join request or reads the audit log | 403 |
| An outsider reads a member's balance or the member list, or marks someone else's notification read | 403, 403, 404 |
| An outsider uploads proof on this group's expense, or a member on another payer's line | 404, 403 |
| An expense title `Rent\r\nBcc: probe@evil.test\r\nX-Probe: injected`, through a real SMTP send | The subject arrived folded onto one line; no `Bcc` or `X-Probe` header, nothing delivered to `evil.test` (R18) |
| A token with no `email` claim | `IllegalStateException` thrown out of the security filter: a 500 (R10, still open) |
| Unsubscribe tokens with the category swapped, another user's ID, garbage or empty | 400 each; nothing changed |

### ZAP results (run 3)

| Alert | ZAP risk | Instances | Assessment |
|---|---|---|---|
| SQL Injection [40018] | High | 2 | **False positive.** On `POST /groups`, `currency` and `description`. Repeated by hand: every `AND 1=1` / `AND 1=2` currency gets the same 400, and descriptions are stored exactly as typed. The triage from run 2 still holds. |
| Buffer Overflow [30001] | Medium | 3 | **Not a buffer overflow; confirmed as R16.** On the avatar, receipt and payer-proof uploads, a body that can't be parsed as multipart returns 500 and Tomcat closes the connection, which is ZAP's evidence. |
| Format String Error [30002] | Medium | 3 | **Not a format string bug; confirmed as R15.** On `/groups`, `/audit-logs` and `/recurring-expenses`, a `sort` value with a stray `%` returns 500. |
| Server Error response [100000] | Low | 6 | **Confirmed, low.** The same 500s as R15 and R16. No body showed internal detail. |
| Cross-Origin-Resource-Policy header missing [90004] | Low | 5 | **Accepted**, as in run 2. |
| Client Error response [100000] | Info | 148 | Expected: 4xx responses to invalid input. |
| Sensitive Information in URL [10024] | Info | 2 | `userId` in a settlements filter (an ID, not a secret), and the unsubscribe `token`, which is in the URL by design. |
| Non-Storable Content [10049] | Info | 5 | Expected. |

### Rate limits

With a limit of 5 a minute per address, a sixth request got 429, including
requests that failed to log in. Behind a proxy that appends the real address
(`X-Forwarded-For: <made up>, 203.0.113.9`), the made-up values were ignored
and the limit counted against `203.0.113.9`. From a trusted peer (here
loopback), a single forwarded address is believed, so each made-up address
got a fresh count. That is the documented behaviour: set `TRUSTED_PROXIES` to
exactly the proxies in front of the API.

## Remaining risks

Found during this work and deliberately left out of scope. None is a known
way to read or change another user's data.

| # | Risk | Severity | Notes |
|---|---|---|---|
| R1 | Unknown paths and malformed requests returned 500 instead of 404 or 400: **fixed** | Low | The catch-all handler also caught Spring's `NoResourceFoundException` and `HttpMessageNotReadableException`. No details leaked, but it hid client errors in monitoring and confused scanners. `GlobalExceptionHandler` now extends `ResponseEntityExceptionHandler`, so every error Spring raises itself keeps its 4xx status in the usual error format. An unreadable body is a 400 `VALIDATION_ERROR` naming the field, and client errors are logged as warnings without the body. |
| R2 | Currency lookup was broken: **fixed in #84** | Medium (availability) | The client expected the provider's v2 format, but the default URL was v1; even v2 failed on a null field. Listing currencies, creating a group, changing the account currency and converting amounts all returned 500. Fixed by `f8e3a9a`, `1d855fe`, `36abeb7` and `51a8150`: v2 by default, only currencies the money code can convert, provider failures as 503 and never cached, and a startup warning for a non-v2 URL. ZAP run 2 created a group successfully. |
| R3 | No audience (`aud`) check on tokens: **fixed in #191** | Medium | Tokens must name `fairshare-api` (`KEYCLOAK_AUDIENCE`) in `aud`; the dev realm's client has an audience mapper that adds it, checked against Keycloak 26.8.4. Any other realm in use needs the same mapper. |
| R4 | Group status checked before access rights: **fixed** | Low | Archive, reactivate, role changes, removing members and leaving checked the group's status first, which revealed to anyone with a group's ID whether it was archived. Viewing or editing a group and activating an invite revealed whether it existed. Access is now checked first, so outsiders get the same 403 for an active, archived or missing group. |
| R5 | Accounts linked before the fix to finding 1: **closed in #192** | Medium | No database with real users ran the old code, so nothing was linked that way. Finding 1 gives a query and the steps for reviewing a database that did. |
| R6 | Upload content beyond the type check: **fixed**, small remainder | Low | Uploads were stored exactly as sent, so a phone photo's EXIF GPS position, device and time reached every member who could see it. `ImageSanitizer` now keeps only the sections that draw the image (copied byte for byte, never re-encoded) and drops EXIF, XMP, IPTC, comments, text chunks, unknown sections and anything after the image's end, which is where polyglot payloads and phones' extra images usually sit. A sideways photo keeps a new EXIF block with only its orientation. A file whose structure doesn't parse is refused with 415. The storage path is no longer a caller's string: `ImageKind` picks the folder and the owner's ID the subfolder, and the database stores keys, not client links. **Remaining:** data hidden inside a kept section, such as an ICC colour profile or the image data itself, would need re-encoding to remove. |
| R7 | Invite code echoed in join errors: **fixed in #187** | Low | An unknown or expired code no longer appears in the error. |
| R8 | Concurrent invite activation: **fixed in #188** | Low | Activation locks the group before reading its active invite, so simultaneous calls return the same link. |
| R9 | No CORS configuration: **fixed** | Low | No CORS configuration existed, so browsers blocked cross-origin calls by default. This was safe, but a browser frontend on another origin needed explicit CORS rules. The origins in `CORS_ALLOWED_ORIGINS` (comma-separated, `FRONTEND_URL` by default) may now call the API with the methods and headers it uses, without credentials; other origins are refused. |
| R10 | Missing `email` claim, or a verified email change colliding with another user: **fixed in #190** | Low | Both returned 500. A token without a usable email (missing, blank or with control characters) is now refused with 401 like any other bad token; an email change to an address another account has is skipped with a warning, so the person can still sign in. |
| R11 | Unused WebSocket starter: **fixed in #193** | Low | Removed; live push (#57) adds it back together with its endpoints and their security. |
| R12 | Invite codes in old backups | Low | V11 removes codes from the live audit log, not from backups taken before it. |
| R13 | Dependency holds | Low | Kotlin stays on 2.3.x because ktlint 1.8.0 crashes on 2.4 and CodeQL's support lags; Dependabot ignores Kotlin minor and major updates. Revisit when both support 2.4. |
| R14 | Expense input validation gaps: **fixed** | Low | Found by follow-up probing, not ZAP. An equal split accepted the same participant twice; `amount` had no upper limit (the maximum 64-bit value was accepted); `notes` had no length limit; and dates as old as `0001-01-01` were accepted. These affected only the caller's own group's data. Each participant is now allowed once (with a unique index behind it), amounts and shares are capped at 10^12 minor units, notes at 1,000 characters, and dates at 5 years back. |
| R15 | A `sort` value with a stray `%` returned 500: **fixed in #177** | Low | Second review. Spring Data URL-decodes `sort` a second time and threw on an invalid escape, on every paged endpoint; the second decoding also let an encoded value such as `%61mount` through as `amount`. A `sort` value holding a `%` is now refused with 400 `INVALID_SORT` before any list reads it. |
| R16 | A malformed multipart upload returned 500: **fixed in #178** | Low | Second review. A body cut short, or with no boundary, on the avatar, receipt and payer-proof uploads. It is now a 400 `INVALID_UPLOAD`, logged as a client error; an upload over the size limit is still a 413. |
| R17 | Base image packages not kept up to date: **fixed in #179** | Medium | Second review. OSV-Scanner found 32 vulnerable Ubuntu binary packages (16 source packages) in `eclipse-temurin:25-jre-noble`, six with fixes already released (glibc, expat, perl, shadow, dpkg), and Dependabot didn't watch the Dockerfile. The base images are now pinned by digest and Dependabot proposes new ones; the runtime stage applies Ubuntu's released fixes at build time; and a container scan (Trivy, OS packages, every pull request and weekly) fails on high or critical vulnerabilities that have a fix. Its first run, on the image as it was, failed on CVE-2026-150246 in shadow; with the fix it passes. Vulnerabilities Ubuntu hasn't fixed yet are listed but don't fail it. No vulnerability in the application's libraries. |
| R18 | One-line fields accepted control characters: **fixed in #180** | Low | Second review. Titles and names could hold line breaks; not exploitable for email headers, since the mail library folds them, but a NUL from the sign-in token's name made account creation fail with 500, as Postgres can't store it. One-line values now refuse every control character (`@SingleLine`), text meant to span lines keeps only line breaks and tabs (`@NoControlCharacters`), and a token's name has its control characters turned into spaces. |
