# FairShare API

> Production-grade Kotlin / Spring Boot backend service for multi-currency group expense sharing, balance calculations, debt simplification, settlement management, and real-time notifications.

---

## Table of Contents

- [Overview](#overview)
- [Key Features](#key-features)
- [Architecture & Design Patterns](#architecture--design-patterns)
- [Tech Stack](#tech-stack)
- [Project Structure](#project-structure)
- [Domain Modules & API Overview](#domain-modules--api-overview)
- [Configuration & Environment Variables](#configuration--environment-variables)
- [Security Controls](#security-controls)
- [Database Migrations](#database-migrations)
- [Development Workflow](#development-workflow)
- [Quick Start & Verification](#quick-start--verification)
- [License](#license)

---

## Overview

**FairShare API** is designed for small, trusted groups (e.g., households, trips, dinner circles) to split expenses, track who owes whom, and confirm debt settlements. Money transactions happen out-of-band, while the API tracks balances, simplifies group debts, and maintains financial audit trails.

---

## Key Features

Items marked **Planned** are not available through the API yet.

- **OAuth2 Identity Sync**: OIDC / Keycloak JWT integration with automatic local user profile synchronization.
- **Group Management**: Role-based access control (`ADMIN`, `MEMBER`), status management (`ACTIVE`, `ARCHIVED`), and shareable invite links with four expiry presets that admins switch on and off independently.
- **Flexible Expense Splitting**: Multi-currency expense logging with `EQUAL` and `EXACT` splits. **Planned:** `PERCENTAGE` and `SHARES` splits.
- **Balance & Debt Simplification** (**Planned**): Real-time pairwise debt tracking + greedy minimum-cash-flow graph simplification algorithm to minimize transaction count.
- **Settlement Verification** (**Planned**): Track settlements (`PENDING`, `CONFIRMED`, `REJECTED`) with support for image proof (S3 presigned URLs) or transaction reference numbers.
- **Multi-Currency Engine**: Live dynamic currency conversion powered by Frankfurter API with local Caffeine caching.
- **Distributed Scheduled Reminders** (**Planned**; the job is scheduled and locked but sends nothing yet): Periodic debt summaries sent via email/notification using ShedLock distributed locking over JDBC.
- **Audit Log & Notifications**: Immutable audit history (`CREATE`, `UPDATE`, `DELETE`, `JOIN`, `LEAVE`) and stored in-app notifications. **Planned:** endpoints to read notifications, real-time delivery, and email.

---

## Architecture & Design Patterns

### 1. Feature-Based Modular Monolith
The codebase is organized by domain features (`users`, `groups`, `expenses`, `settlements`, `notifications`, `currencies`, `audit`, `shared`) rather than traditional layered packages. This improves domain cohesion, reduces cross-domain pollution, and facilitates future microservice extraction if needed.

```
com.devspace.fairshareapi
├── audit
├── currencies
├── expenses
├── groups
├── notifications
├── settlements
├── shared
└── users
```

### 2. Primary Key Strategy (UUID v7)
Entities utilize time-ordered **UUID v7** (`UUIDv7.kt`) primary keys. This preserves standard B-Tree index performance in PostgreSQL by eliminating random insertion fragments associated with traditional UUID v4, while preserving global uniqueness.

### 3. Security & OAuth2 JWT Synchronization
- Built on **Spring Security OAuth2 Resource Server**.
- Custom `InternalJwtAuthenticationConverter` interceptor automatically synchronizes external JWT claims (Keycloak / OIDC provider) into local `User` and `ExternalIdentity` aggregate roots on every request.
- Every endpoint except `/actuator/health` needs a bearer token. The signature, expiry and issuer are checked against the configured Keycloak realm, and a token without a subject (`sub`) is rejected.
- Unknown identities are linked to an existing account by email, or provisioned, only when the token carries `email_verified: true`; otherwise the request gets `401`. See [Keycloak Realm Requirements](#keycloak-realm-requirements).
- `401` means the token is missing or was rejected. `403` means the user is signed in but not allowed to do this, for example because they aren't a member of the group.
- Sessions are stateless and the token is read only from the `Authorization` header, so CSRF protection is off. It must be turned back on if authentication ever moves to cookies.
- Known gap: the token's audience (`aud`) is not checked, so a token issued to another client in the same realm is accepted.
- Centralized security contexts via `CurrentUserProvider`.

See [Security Controls](#security-controls) for the full list.

### 4. Storage Abstraction
`StorageService` stores images through **AWS SDK v2 (S3)** and works with LocalStack for local development and integration testing. The database keeps each image's storage key, never a link: `avatars/{userId}/…` for avatars and `receipts/{groupId}/…` for receipts, with the folder chosen by the kind of image, not by the caller. Responses (`avatarUrl`, `receiptUrl`) carry a presigned link made fresh for each response, so stored links never expire and clients can't point them elsewhere. Avatar and receipt uploads are live; **Planned:** settlement proof attachments. `ImageUploads` uploads before the database transaction and deletes the old file only after the new key is saved, or the new file if the save fails.

### 5. Input Sanitization & SQL Defense
Dynamic pagination and sorting parameters use `PageableSanitizer`, which caps the page size at 100 and accepts only an allow-list of sort fields. Any other field gets `400` with code `INVALID_SORT` and never reaches the native query. Query values are always bound as parameters.

### 6. Distributed Task Execution & Caching
- **ShedLock**: Ensures background cron tasks (such as `BalanceReminderJob`) execute on exactly one node in a clustered deployment using JDBC lock table records.
- **Caffeine**: In-memory caching layer for external exchange rate responses (`ExchangeRateCacheService`), reducing external HTTP dependencies.

### 7. Unified Error Handling
Centralized `@RestControllerAdvice` (`GlobalExceptionHandler`) turns every error into the same JSON shape, `{"error": {"code", "message", "details"}}`, with field-level `details` for validation errors. Errors Spring raises before a controller runs keep their 4xx status: a body that can't be read is a 400 `VALIDATION_ERROR` naming the field (for example `splits[1].amount`), and an unknown path, wrong method or wrong content type is a 404 `NOT_FOUND`, 405 `METHOD_NOT_ALLOWED` or 415 `UNSUPPORTED_MEDIA_TYPE`. Responses never include parser messages, and client errors are logged as warnings.

### 8. Invite Links
Group invites follow a Discord-style model:
- **Four duration presets** (`InviteCodeDuration`): `SIX_HOURS`, `ONE_DAY`, `SEVEN_DAYS`, `THIRTY_DAYS`.
- **At most one active invite per `(groupId, duration)`**, enforced by a partial unique index (`WHERE active = true`). Each preset is switched on or off independently.
- **Codes** are 22-character base64url strings (16 random bytes from `SecureRandom`), stored in plaintext so they can be displayed and shared. The shareable URL is `{FRONTEND_URL}/join/{code}`.
- **Activating** a preset returns the existing live invite if there is one; otherwise it creates a new invite with a new code. **Deactivating** permanently revokes the invite (`active = false`); re-activating always issues a new code. Revoked and expired records are kept for the audit trail.
- **Listing** returns only live invites (active and unexpired), at most one per preset, shortest first. A preset missing from the list has no working link.
- **No usage cap.** `useCount` is tracked for display only. `effectivelyActive` in responses is `active && expiresAt > now`.
- Only group `ADMIN`s can list, activate or deactivate invites. Joining requires an active, unexpired invite and an `ACTIVE` group. Someone who left can rejoin; someone an admin removed cannot.

| Method | Path | Purpose |
| --- | --- | --- |
| `GET` | `/api/v1/groups/{groupId}/invites` | List the group's invite links |
| `POST` | `/api/v1/groups/{groupId}/invites/activate` | Body `{ "duration": "ONE_DAY" }`: activate the link for that preset |
| `POST` | `/api/v1/groups/{groupId}/invites/deactivate` | Body `{ "duration": "ONE_DAY" }`: deactivate the link for that preset |
| `POST` | `/api/v1/groups/join` | Body `{ "code": "..." }`: join the group |

---

## Tech Stack

| Layer | Technology | Version / Details |
| --- | --- | --- |
| **Language** | Kotlin | `2.3.21` |
| **Framework** | Spring Boot | `4.2.0` |
| **Java Toolchain** | OpenJDK / Java | `25` |
| **Database** | PostgreSQL | 15+ |
| **Migrations** | Flyway | Versioned SQL scripts (`db/migration`) |
| **Security** | Spring Security OAuth2 | Keycloak / OIDC Resource Server |
| **Storage** | AWS SDK S3 | `2.60.4` (LocalStack compatible) |
| **Caching** | Caffeine | `3.3.1` (managed by Spring Boot) |
| **Distributed Lock** | ShedLock | `6.6.1` (JDBC template provider) |
| **Exchange Rates** | Frankfurter API | Live dynamic conversion API |
| **Linting & Format** | Ktlint | `1.8.0` (`org.jlleitschuh.gradle.ktlint` `15.0.1`) |
| **Testing** | JUnit 5, Mockito Kotlin `6.4.0`, Testcontainers | PostgreSQL & LocalStack containers |

---

## Project Structure

```
fair-share-api/
├── build.gradle.kts
├── settings.gradle.kts
├── gradle.properties
├── .env
├── src/
│   ├── main/
│   │   ├── kotlin/com/devspace/fairshareapi/
│   │   │   ├── FairShareApplication.kt
│   │   │   ├── audit/                  # Activity audit log domain & services
│   │   │   │   ├── domain/             # AuditLog, AuditAction, AuditResourceType
│   │   │   │   ├── repository/         # AuditLogRepository
│   │   │   │   └── service/            # AuditLogService
│   │   │   ├── currencies/             # Multi-currency & exchange rate services
│   │   │   │   ├── controller/         # CurrencyController
│   │   │   │   ├── dto/                # Currency, ExchangeRateResponse
│   │   │   │   └── service/            # ExchangeRateService, ExchangeRateCacheService
│   │   │   ├── expenses/               # Expense management & balance engine
│   │   │   │   ├── balances/           # Balance calculation, DTOs & balance reminder job
│   │   │   │   ├── controller/         # ExpenseController
│   │   │   │   ├── domain/             # Expense, ExpenseSplit, SplitType
│   │   │   │   ├── dto/                # ExpenseDTOs
│   │   │   │   ├── repository/         # ExpenseRepository, ExpenseSplitRepository
│   │   │   │   └── service/            # ExpenseService, BalanceService
│   │   │   ├── groups/                 # Group management & membership
│   │   │   │   ├── controller/         # GroupController, GroupInviteController
│   │   │   │   ├── domain/             # Group, GroupMember, GroupInvite, MemberRole, MemberStatus
│   │   │   │   ├── dto/                # GroupDTOs, GroupInviteDTOs
│   │   │   │   ├── repository/         # GroupRepository, GroupMemberRepository, GroupInviteRepository
│   │   │   │   └── service/            # GroupService, GroupInviteService
│   │   │   ├── notifications/          # In-app user notifications
│   │   │   │   ├── domain/             # Notification, NotificationType, ResourceType
│   │   │   │   ├── repository/         # NotificationRepository
│   │   │   │   └── service/            # NotificationService
│   │   │   ├── settlements/            # Debt settlement management
│   │   │   │   ├── domain/             # Settlement, SettlementStatus, ProofType
│   │   │   │   └── repository/         # SettlementRepository
│   │   │   ├── shared/                 # Core infrastructure, configs & security
│   │   │   │   ├── config/             # AppConfig, JpaConfig, StorageConfig
│   │   │   │   ├── exception/          # GlobalExceptionHandler & custom exceptions
│   │   │   │   ├── security/           # CurrentUserProvider, JwtAccessDeniedHandler
│   │   │   │   ├── storage/            # StorageService, S3StorageService
│   │   │   │   ├── PageableSanitizer.kt# Input sanitization helper
│   │   │   │   └── UUIDv7.kt           # Time-ordered UUID generator
│   │   │   └── users/                  # User management & identity sync
│   │   │       ├── controller/         # UserController
│   │   │       ├── domain/             # User, ExternalIdentity
│   │   │       ├── dto/                # UserDTOs
│   │   │       ├── repository/         # UserRepository, ExternalIdentityRepository
│   │   │       ├── security/           # InternalJwtAuthenticationConverter
│   │   │       └── service/            # UserService, IdentitySyncService
│   │   └── resources/
│   │       ├── application.properties
│   │       ├── application-dev.properties
│   │       ├── application-prod.properties
│   │       └── db/migration/           # Flyway SQL schema migrations
│   └── test/
│       └── kotlin/com/devspace/fairshareapi/
│           ├── BaseIntegrationTest.kt  # Containerized integration test base
│           └── ...                     # Feature unit & integration tests
```

---

## Domain Modules & API Overview

| Module | Base Path | Core Responsibilities |
| --- | --- | --- |
| **Account** | `/api/v1/account` | `GET` and `PATCH` the signed-in user's account (display name, default currency); the profile is synced from the token's OIDC claims. `POST /avatar` uploads a profile picture (multipart part `file`: JPEG, PNG or WebP, up to 5 MB) and returns the account; `DELETE /avatar` removes it. Without an upload, the sign-in provider's picture is shown (https links only). |
| **Groups** | `/api/v1/groups` | CRUD operations for groups, member management (`ADMIN`, `MEMBER`), member status updates (`ACTIVE`, `LEFT`, `REMOVED`). |
| **Invites** | `/api/v1/groups/{groupId}/invites`, `/api/v1/groups/join` | List the group's invite links; activate or deactivate a link per duration preset (`SIX_HOURS`, `ONE_DAY`, `SEVEN_DAYS`, `THIRTY_DAYS`); join a group via invite code. See [Invite Links](#8-invite-links). |
| **Expenses** | `/api/v1/groups/{groupId}/expenses` | Create, list and view group expenses with `EQUAL` or `EXACT` splits. Creating accepts an optional `Idempotency-Key` header (a UUID): a retry with the same key and body returns the first `201` with `Idempotent-Replayed: true` instead of saving again, the same key with a different body gets `422 IDEMPOTENCY_KEY_REUSED`, and keys are kept per user for 24 hours. An expense can be entered in any supported `currency`; it is converted once into the group's currency at the market rate for the expense date (today's for an expense dated tomorrow), and both amounts are kept. Amounts are in minor units of their currency: GHS 2375.79 is `237579`, JPY 1500 is `1500`. `GET /{expenseId}` returns everyone's share in the group's currency and their own, including for deleted expenses. `PUT /{expenseId}` replaces an expense (its creator or an admin), converting again if the currency or date changes; if the money is unchanged, the shares are kept. `DELETE /{expenseId}` soft-deletes an expense (its creator or an admin); balances stop counting it. An edit or delete is refused if it would change the balance of someone who has left. `POST /{expenseId}/receipt` attaches a receipt image (multipart part `file`: JPEG, PNG or WebP, up to 5 MB), replacing any earlier one, and returns the expense; `DELETE /{expenseId}/receipt` removes it. Only the person who added the expense, its payer or an admin can change a receipt, and not in an archived group. Limits: at most 10^12 minor units per amount or share (also once converted), notes up to 1,000 characters, dates from 5 years ago to tomorrow (UTC), each participant once. **Planned:** `PERCENTAGE` and `SHARES` splits. |
| **Balances** | **Planned** | Today a member's balance is only checked internally before they leave or are removed. Planned: calculate pairwise group member balances and debt simplification transaction graph. |
| **Currencies** | `/api/v1/currencies` | Retrieve supported currency codes (`/supported`). Conversion rates are fetched and cached internally when an expense is created. |
| **Settlements** | **Planned** | Only the database schema and entities exist. Planned: submit debt payment settlement with proof (S3 presigned URL or ref number); confirm or reject settlements. |
| **Notifications**| Internal (no endpoints) | Store in-app notifications when an expense is added or deleted, or a member leaves. **Planned:** endpoints to read them, and settlement notifications. |
| **Audit** | Infrastructure level | Automatically record system mutations (`CREATE`, `UPDATE`, `DELETE`, `JOIN`, `LEAVE`) with resource indexing. |

---

## Configuration & Environment Variables

The application can be configured via environment variables or standard `application.properties`.

| Variable | Property Name | Default Value | Description |
| --- | --- | --- | --- |
| `PORT` | `server.port` | `8080` | Web server port |
| `DB_URL` | `spring.datasource.url` | `jdbc:postgresql://localhost:5432/fair_share_db` | PostgreSQL JDBC connection URL |
| `DB_USERNAME` | `spring.datasource.username` | `postgres` | Database username |
| `DB_PASSWORD` | `spring.datasource.password` | `postgres` | Database password |
| `KEYCLOAK_ISSUER_URI` | `spring.security.oauth2.resourceserver.jwt.issuer-uri` | `http://localhost:8080/realms/fairshare-dev` | OAuth2 / OIDC issuer URI for JWT validation |
| `S3_BUCKET` | `aws.s3.bucket` | `fair-share-dev` | Target S3 bucket name |
| `S3_REGION` | `aws.s3.region` | `us-east-1` | AWS region for S3 client |
| `S3_ACCESS_KEY` | `aws.s3.access-key` | `test` | S3 access key ID |
| `S3_SECRET_KEY` | `aws.s3.secret-key` | `test` | S3 secret access key |
| `MAIL_HOST` | `spring.mail.host` | `localhost` | SMTP mail host |
| `MAIL_PORT` | `spring.mail.port` | `1025` | SMTP mail port |
| `EXCHANGE_RATE_API_URL`| `app.exchange-rates.provider-url` | `https://api.frankfurter.dev/v2` | Exchange rate API provider URL (Frankfurter v2; v1 is not compatible) |
| `EXCHANGE_RATE_CACHE_TTL_MIN` | `app.exchange-rates.cache-ttl-minutes` | `60` | Dynamic exchange rate cache TTL (minutes) |
| `BALANCE_REMINDER_CRON` | `app.scheduler.balance-reminder.cron` | `0 0 0 * * 0` | ShedLock cron expression for weekly balance summary job |
| `IDEMPOTENCY_CLEANUP_CRON` | `app.scheduler.idempotency-cleanup.cron` | `0 0 * * * *` | ShedLock cron expression for deleting expired idempotency keys (hourly) |
| `IDEMPOTENCY_TTL` | `app.idempotency.ttl` | `PT24H` | How long an `Idempotency-Key` is remembered (ISO-8601 duration) |
| `FRONTEND_URL` | `app.frontend.url` | `http://localhost:3000` | Web client URL used to build invite links. It does not configure CORS; the API has no CORS configuration. |

### Keycloak Realm Requirements

The API links a Keycloak identity to an existing account by email, or creates
a new account, only when the access token carries `email_verified: true`. A
token for an unknown identity with a missing or false `email_verified` claim
gets `401`. An already-linked identity can still sign in with an unverified
email, but the stored email is not changed. The token must also contain an
`email` claim.

For local development the API expects the realm `fairshare-dev` at
`http://localhost:8080/realms/fairshare-dev`; set `KEYCLOAK_ISSUER_URI` to use
another one. It must match the token's `iss` claim exactly. The examples in
this repository use a client named `fairshare-api`.

- Keep the built-in `email` client scope as a **default** scope on the API's
  client. Its "email verified" mapper adds `email_verified` to the access
  token by default; do not turn off "Add to access token".
- Turn on **Verify email** (Realm settings > Login) so users who register
  with a password confirm their address before they can use the API.
- For the Google identity provider, Keycloak uses Google's own
  `email_verified` claim. **Trust Email** only sets the default when that
  claim is missing, and it applies on later logins only with sync mode
  `FORCE`. Brokered Google accounts with a verified Gmail or Workspace
  address arrive verified without extra settings.
- Keep **Direct access grants** off on the client. Turn it on only while
  running a local [ZAP scan](docs/security/ZAP_SCAN.md), then turn it off.
- Recommended hardening, not enforced yet: add an audience mapper for the API
  in Keycloak, then set
  `spring.security.oauth2.resourceserver.jwt.audiences`. Add the mapper first,
  or the API will reject every token.

---

## Security Controls

| Control | What it does | Where |
| --- | --- | --- |
| Token validation | Checks signature, expiry, issuer and subject; failures get `401` | `SecurityConfig`, `IdentitySyncService` |
| Verified email linking | Stops someone from taking over an account by registering its email address | `IdentitySyncService` |
| Group access | Group data is limited to active members, and managing the group, its members and its invites to admins; other requests are refused, normally with `403` | `GroupService`, `GroupInviteService`, `ExpenseService` |
| Upload checks | 5 MB limit; JPEG, PNG or WebP, detected from the file's content rather than the client's claim; metadata such as the GPS position removed without re-encoding, and damaged files refused; stored under a folder the server picks, and shown only through short-lived presigned links | `StorageService`, `ImageSanitizer`, `ImageUrls` |
| Invite codes | Random 128-bit codes that expire and can be revoked, and are kept out of the audit log | `GroupInviteService` |
| Sort allow-list | Rejects unknown sort fields with `400` | `PageableSanitizer` |
| API description | `/v3/api-docs` is served only with the `dev` profile, and still needs a token | `application-dev.properties` |

Automated checks on GitHub:

- **CodeQL** analyzes the production Kotlin code, and **Gitleaks** scans the
  full git history for secrets, on every pull request and weekly.
- **Dependabot** proposes Gradle and GitHub Actions updates weekly. Kotlin
  minor and major versions are upgraded by hand.
- `main` and `develop` accept changes only through pull requests with signed
  commits and passing build, CodeQL, Gitleaks and GitGuardian checks.

The [security review](docs/SECURITY_REVIEW.md) lists what was tested, what was
found and fixed, and the remaining risks. To scan a local instance with OWASP
ZAP, follow the [ZAP guide](docs/security/ZAP_SCAN.md).

---

## Database Migrations

Database schema versioning is managed via Flyway (`src/main/resources/db/migration/`).

| Version | Migration Script | Scope / Target Schema |
| --- | --- | --- |
| `V1` | `V1__init_identity_schema.sql` | Users & External Identities table creation |
| `V2` | `V2__init_group_schema.sql` | Groups, Group Members & Group Invites tables |
| `V3` | `V3__init_expense_schema.sql` | Expenses & Expense Splits schema |
| `V4` | `V4__init_system_schema.sql` | Notifications, Audit Logs & ShedLock table |
| `V5` | `V5__remediate_financial_integrity.sql` | Financial precision & constraint constraints |
| `V6` | `V6__remediate_schema_constraints.sql` | FK relationship indices & cascade updates |
| `V7` | `V7__redesign_authentication_layer.sql` | OAuth2 identity sync enhancements |
| `V8` | `V8__optimize_audit_logs.sql` | Audit log schema optimizations |
| `V9` | `V9__add_audit_logs_id_index.sql` | Indexing audit logs by `resource_id` / timestamp |
| `V10` | `V10__update_expense_split_schema.sql` | Target currency and exchange rate on expense splits; amounts stored in minor units |
| `V11` | `V11__remove_invite_codes_from_audit_logs.sql` | Remove invite codes from existing audit log entries |
| `V12` | `V12__add_expense_original_currency.sql` | Original amount, currency, market rate and rate date on expenses; original share on splits; more precise split rates |
| `V13` | `V13__unique_split_per_person.sql` | At most one live share per person per expense |

---

## Development Workflow

### Git Branching Model
- `main`: Production release branch.
- `develop`: Primary integration branch. All feature branches cut from and merged back to `develop`.
- Branch naming convention:
  - Feature: `feature/FS-xxx-short-description`
  - Bugfix: `bugfix/FS-xxx-short-description`
  - Refactor: `refactor/FS-xxx-short-description`

### Development Roadmap & Tickets

| Phase | Scope | Tickets |
| --- | --- | --- |
| **Phase 1** | Foundation & Infrastructure | `FS-001` – `FS-008` |
| **Phase 2** | Authentication & Identity Sync | `FS-009` – `FS-013` |
| **Phase 3** | Group & Membership Management | `FS-014` – `FS-021` |
| **Phase 4** | Expense Engine & Multi-Splits | `FS-022` – `FS-028` |
| **Phase 5** | Balance & Debt Simplification | `FS-029` – `FS-032` |
| **Phase 6** | Settlement System & Proof Handling | `FS-033` – `FS-038` |
| **Phase 7** | Notifications & Real-Time Engine | `FS-039` – `FS-042`, `FS-048`, `FS-049` |

---

## Quick Start & Verification

### Prerequisites
- **Java 25** (Project JDK Toolchain)
- **PostgreSQL 15+**
- **Keycloak / OIDC Server** (for JWT authentication)
- **S3-compatible Object Store** (AWS S3 or LocalStack)

### Local Build & Run

```bash
# Run application locally
./gradlew bootRun
```

### Code Formatting & Linting

```bash
# Run Ktlint check
./gradlew ktlintCheck

# Auto-format Kotlin code
./gradlew ktlintFormat
```

### Running Tests & Code Coverage

```bash
# Execute unit & containerized integration tests
./gradlew test

# Generate JaCoCo coverage report (build/reports/jacoco/test/html/index.html)
./gradlew jacocoTestReport
```

---

## License

Private — All Rights Reserved.
