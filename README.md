# FairShare API

[![CI](https://github.com/jcsqxv/fair-share-api/actions/workflows/ci.yml/badge.svg?branch=develop)](https://github.com/jcsqxv/fair-share-api/actions/workflows/ci.yml)
[![Security](https://github.com/jcsqxv/fair-share-api/actions/workflows/security.yml/badge.svg?branch=develop)](https://github.com/jcsqxv/fair-share-api/actions/workflows/security.yml)
![Kotlin 2.3](https://img.shields.io/badge/Kotlin-2.3-7F52FF?logo=kotlin&logoColor=white)
![Spring Boot 4.2](https://img.shields.io/badge/Spring%20Boot-4.2-6DB33F?logo=springboot&logoColor=white)
![Java 25](https://img.shields.io/badge/Java-25-ED8B00)

> Kotlin / Spring Boot backend for sharing expenses in small groups: multi-currency expenses, balances, debt simplification, settlements with proof, and notifications by app and email.

**Status:** the API is complete for a first client and has not been released yet. The `develop` branch holds the current work.

## Table of contents

- [Overview](#overview)
- [Features](#features)
- [Getting started](#getting-started)
- [API overview](#api-overview)
- [Configuration](#configuration)
- [Architecture](#architecture)
- [Tech stack](#tech-stack)
- [Project structure](#project-structure)
- [Database migrations](#database-migrations)
- [Testing](#testing)
- [Security](#security)
- [Contributing](#contributing)
- [Roadmap](#roadmap)
- [License](#license)

## Overview

**FairShare API** is for small, trusted groups (households, trips, dinner circles) to split expenses, track who owes whom, and confirm when debts are paid. The money itself changes hands outside the app; the API keeps the balances, suggests the fewest payments to settle a group, and keeps an audit trail.

## Features

- **Sign-in through Keycloak**: OIDC tokens; the local account is created or linked by verified email on the first call.
- **Groups**: `ADMIN` and `MEMBER` roles, archive and reactivate, invite links with four expiry presets, and optional admin approval of joins. The list of groups can be searched, filtered and sorted.
- **Expenses**: `EQUAL` and `EXACT` splits, one or several payers (or "everyone paid their own share"), any supported currency converted at the expense date's market rate, up to 5 optional photos, and safe retries with `Idempotency-Key`. A deleted expense stays readable, says who deleted it, and can be restored.
- **Recurring expenses**: weekly or monthly; a daily job adds each one when due, and pauses it with a reason if a person in it leaves, naming them by their current name.
- **Balances & debt simplification**: pairwise balances, how each person's balance came about, and a payment plan of at most n − 1 payments.
- **Settlements**: a payer records a payment with proof (a payment reference or a photo, required); the recipient confirms or disputes it, and the payer can cancel it while it's pending.
- **Notifications**: stored in-app notifications with read state, and emails (SES or SMTP) with one-click unsubscribe, sent through an outbox with retries. The person a notification names is shown by their current name, filled in when it is listed or the email sent. A weekly reminder tells people with a balance what they owe or are owed.
- **Search**: expenses, settlements, notifications and the activity, by title, name, note or reference.
- **To do**: the payments to check, disputed payments and join requests waiting for a person, across their groups.
- **Audit log**: every change to a group is recorded; admins can read the group's log.
- **Account deletion**: once the person has settled up everywhere, the account is anonymised and its old tokens stop working. Expenses, settlements and the notifications others received then show them as "Deleted user".
- **Protection**: per-address and per-user rate limits, CORS for the web client, upload checks, and an OpenAPI description in development.

## Getting started

### Prerequisites

- **Java 25**
- **Docker**, for the local stack and the tests
- `curl` and `jq`, for the manual walkthrough

### Run from source

```bash
# Postgres, Keycloak, LocalStack S3 and Mailpit, on 127.0.0.1 only
docker compose up -d --wait

# The API on http://localhost:8086
SPRING_PROFILES_ACTIVE=dev S3_ENDPOINT=http://localhost:4566 EMAIL_PROVIDER=smtp ./gradlew bootRun
```

- Swagger UI: <http://localhost:8086/swagger-ui/index.html>
- Emails: Mailpit at <http://localhost:8025>
- Keycloak admin console: <http://localhost:8080> (`admin` / `admin`)
- The first start builds Keycloak with FairShare's sign-in pages, which takes a few minutes. After a change to them, add `--build`.
- To see each SQL statement or security check in the log, add `SQL_LOG_LEVEL=debug` or `SECURITY_LOG_LEVEL=debug` to the command.

### Run with Docker

```bash
# The whole stack, with the API built from the Dockerfile and run with the prod profile
docker compose --profile app up -d --build --wait
```

The API is then on <http://localhost:8186/api/v1>. [Running FairShare with Docker](docs/DEPLOYMENT.md) covers the image, its settings and production use.

### Test users

The imported Keycloak realm has three verified users, `dev`, `alex` and `sam`, all with the password `dev-password`. An account is created on a person's first API call. A token for local use:

```bash
curl -s http://localhost:8080/realms/fairshare-dev/protocol/openid-connect/token \
  -d grant_type=password -d client_id=fairshare-api -d username=dev -d password=dev-password | jq -r .access_token
```

## API overview

All paths start with `/api/v1`. Money is always an integer in the currency's minor units: GHS 2375.79 is `237579`, JPY 1500 is `1500`. `GET /currencies/supported` gives each currency's `decimals`. Lists are paged (`page`, `size`) with a fixed or allow-listed order. The full request and response shapes are in [`docs/api/openapi.json`](docs/api/openapi.json), or in Swagger UI when running with the `dev` profile.

| Module | Endpoints | What they do |
| --- | --- | --- |
| **Account** | `GET`, `PATCH`, `DELETE /account`; `POST`, `DELETE /account/avatar`; `GET /account/to-do`; `GET /account/join-requests`; `POST /account/join-requests/{requestId}/cancel` | Read and change the signed-in user's name, default currency and email preferences (`activityEmails`, `reminderEmails`). Upload or remove a profile picture (JPEG, PNG or WebP, up to 5 MB); without one, the sign-in provider's picture is shown. `/account/to-do` lists what is waiting for you across your active groups, newest first: payments to check, your disputed payments, and join requests to groups you are an admin of. List your own requests to join groups, of every status, and withdraw one still pending. `DELETE` deletes the account (`204`), or answers `400 ACCOUNT_DELETION_BLOCKED` listing each group where money is still owed, a settlement is pending, or the person is the only admin. |
| **Groups** | `GET`, `POST /groups`; `GET`, `PATCH /groups/{id}`; `POST /groups/{id}/archive`, `/reactivate`, `/leave`; `GET /groups/{id}/members`; `PATCH /groups/{id}/members/{userId}/role`; `DELETE /groups/{id}/members/{userId}` | Create groups, list your groups with your balance in each and who created it (search with `q`, filter by `balance` and `status`, sort by `lastActivityAt` or `name`), rename them or turn join approval on, archive and reactivate them, change roles and remove members (admins), and leave. The member list also has the people who left or were removed, each with a `status`, so old expenses can show their names. Leaving or being removed is refused while the person has a balance (`UNSETTLED_BALANCE`) or a pending settlement (`PENDING_SETTLEMENTS`). |
| **Invites & joining** | `GET /groups/{id}/invites`; `POST /groups/{id}/invites/activate`, `/deactivate`; `GET /invites/{code}`; `POST /groups/join`; `GET /groups/{id}/join-requests`; `POST /groups/{id}/join-requests/{requestId}/approve`, `/reject` | See [Invite links](#8-invite-links). Joining answers `200` with the group, or `202` with a pending request. |
| **Expenses** | `GET`, `POST /groups/{id}/expenses`; `GET /groups/{id}/expenses/categories`; `GET`, `PUT`, `DELETE /groups/{id}/expenses/{expenseId}`; `POST …/{expenseId}/restore`; `POST …/{expenseId}/photos`; `DELETE …/{expenseId}/photos/{photoId}` | Add, list (search with `q`, filter by category, payer and date), view, replace, delete and restore expenses. A deleted one has `deletedAt` and `deletedBy`; restoring it brings back the same balances, with the rate it had. A category is free text; the filter matches it in any case, and `/categories` lists the ones the group uses. Each needs `payers` (amounts must add up) or `eachPaidOwnShare: true`. An expense in another currency is converted once at the market rate for its date, and both amounts are kept. The list gives the caller's share in the group's currency (`yourGroupShare`) and in their own (`yourShare`); `yourShareCurrency` is null when they aren't part of the expense. `createdBy` is the person who added it, with their name and avatar. `POST` accepts an `Idempotency-Key` header (UUID): a retry returns the first `201` with `Idempotent-Replayed: true`; the same key with another body gets `422 IDEMPOTENCY_KEY_REUSED`. An expense can have up to 5 photos, sent one at a time as the multipart part `file`; a sixth gets `400 PHOTO_LIMIT_REACHED`, and a file that is already on the expense `409 PHOTO_ALREADY_ADDED`. Whoever added the expense, anyone who paid it or an admin can add one, and whoever added a photo or an admin can remove it. Adding one accepts an `Idempotency-Key` too, and answers with the expense as it is now. `photos`, in the detail but not the list, says who added each and when. Editing or deleting is refused if it would change the balance of someone who has left; so is restoring (`400 FORMER_MEMBER_BALANCE`). Limits: 10^12 minor units per amount, notes up to 1,000 characters, dates from 5 years ago to tomorrow (UTC). |
| **Recurring expenses** | `GET`, `POST /groups/{id}/recurring-expenses`; `GET`, `PUT …/{recurringId}`; `POST …/{recurringId}/pause`, `/resume`, `/end` | `WEEKLY` (on the start date's weekday) or `MONTHLY` (day 1–28). Its creator or an admin manages it. A daily job adds each due expense as the creator, at that date's rate. |
| **Balances** | `GET /groups/{id}/balances`; `GET /groups/{id}/balances/totals`; `GET /groups/{id}/balances/{userId}` | The group summary: your totals owed and owing, the raw pairwise balances, and the simplified payment plan. `/totals` shows how each member's balance came about: what they paid, their share, and what they sent and received in confirmed settlements. The last gives the balance between you and one other person: positive means you owe them. |
| **Settlements** | `GET`, `POST /groups/{id}/settlements`; `GET …/{settlementId}`; `POST …/{settlementId}/confirm`, `/dispute`, `/cancel` | Record a payment as JSON with a `proofReference`, or as multipart with a `settlement` JSON part and a `proof` photo. Proof is required. The amount can't exceed what the payer owes or the recipient is owed (`400 SETTLEMENT_EXCEEDS_BALANCE` gives the maximum), and two people can have only one pending settlement at a time (`409 PENDING_SETTLEMENT`). The recipient confirms or disputes it (with a reason); the payer can cancel it. Only confirmed settlements change balances. The list filters by status and person, and `q` searches both people's names, the note and the reference. |
| **Notifications** | `GET /notifications`; `GET /notifications/unread-count`; `PATCH /notifications/{id}/read`; `PATCH /notifications/read-all` | Your notifications, newest first, filtered by read state or group, and searched with `q`. Nobody is told about their own action. Each type goes in-app, by email, or both. |
| **Email** | `POST /email/unsubscribe?token=…` | The one-click unsubscribe link in each email (RFC 8058), signed with HMAC. No token needed. |
| **Audit** | `GET /groups/{id}/audit-logs` | The group's change history for its admins, filtered by resource type or by who did it (`actorId`), and searched with `q` by name or expense title. IP addresses are never returned. |
| **Currencies** | `GET /currencies/supported` | The currencies an expense or group can use, each with the number of `decimals` its amounts are counted in. Use that figure rather than a browser's: they differ for some currencies, such as HUF and IQD. |

More ways in:

- [`docs/api/openapi.json`](docs/api/openapi.json): the committed API description, kept current by a test.
- [Postman collection](postman/README.md): every endpoint, documented, with example responses; it runs as one story against the Docker stack.
- [Testing by hand](docs/MANUAL_TESTING.md): three test users through a shared flat, with the expected result of each step.

## Configuration

Settings come from environment variables or `application.properties`. The `prod` profile has no defaults for the [required values](docs/DEPLOYMENT.md#required) and stops at startup if one is missing; the defaults below are for local development.

| Variable | Property Name | Default Value | Description |
| --- | --- | --- | --- |
| `PORT` | `server.port` | `8086` with `dev`, `8186` with `prod` | Web server port |
| `DB_URL` | `spring.datasource.url` | `jdbc:postgresql://localhost:5432/fair_share_db` | PostgreSQL JDBC connection URL |
| `DB_USERNAME` | `spring.datasource.username` | `postgres` | Database username |
| `DB_PASSWORD` | `spring.datasource.password` | `postgres` | Database password |
| `KEYCLOAK_ISSUER_URI` | `spring.security.oauth2.resourceserver.jwt.issuer-uri` | `http://localhost:8080/realms/fairshare-dev` | OIDC issuer; must match the tokens' `iss` exactly |
| `KEYCLOAK_AUDIENCE` | `spring.security.oauth2.resourceserver.jwt.audiences` | `fairshare-api` | A token's `aud` must include it, so tokens issued to other clients of the realm are refused |
| `S3_BUCKET` | `aws.s3.bucket` | `fair-share-dev` | S3 bucket for images |
| `S3_REGION` | `aws.s3.region` | `us-east-1` | The bucket's region |
| `S3_ACCESS_KEY`, `S3_SECRET_KEY` | `aws.s3.access-key`, `aws.s3.secret-key` | `test` (empty in `prod`) | Static keys; leave both empty in production to use AWS's own credential chain |
| `S3_ENDPOINT` | `aws.s3.endpoint` | none | S3 endpoint override, such as LocalStack's `http://localhost:4566`; the bucket then goes in the path, not the host name. `dev` profile only; in `prod`, set `AWS_S3_ENDPOINT` |
| `S3_PUBLIC_ENDPOINT` | `aws.s3.public-endpoint` | the S3 endpoint | Where image links point, when browsers reach S3 at another address than the API does. Compose sets `http://127.0.0.1:4566` |
| `EMAIL_PROVIDER` | `app.email.provider` | `log` (`ses` in `prod`) | `ses`, `smtp`, or `log` to only write emails to the log |
| `EMAIL_FROM` | `app.email.from` | `FairShare <no-reply@fairshare.local>` | Sender address |
| `SES_REGION` | `aws.ses.region` | `us-east-1` | Region for SES |
| `MAIL_HOST`, `MAIL_PORT` | `spring.mail.host`, `spring.mail.port` | `localhost`, `1025` | SMTP server, for `EMAIL_PROVIDER=smtp` |
| `MAIL_USERNAME`, `MAIL_PASSWORD` | `spring.mail.username`, `spring.mail.password` | empty | SMTP login, `prod` profile only, where SMTP also uses STARTTLS |
| `EMAIL_UNSUBSCRIBE_SECRET` | `app.email.unsubscribe-secret` | a local-only value | Signs unsubscribe links; 32+ random characters in production |
| `FRONTEND_URL` | `app.frontend.url` | `http://localhost:3000` (`4000` with `dev`) | Web client URL, used in invite and email links |
| `API_URL` | `app.api.url` | `http://localhost:` and the server port; required with `prod` | This API's public URL, used for one-click unsubscribe |
| `CORS_ALLOWED_ORIGINS` | `app.cors.allowed-origins` | `FRONTEND_URL` | Comma-separated origins a browser app may call the API from |
| `TRUSTED_PROXIES` | `server.tomcat.remoteip.internal-proxies` | private and loopback addresses | Proxies whose `X-Forwarded-*` headers are believed; see [Behind a proxy](docs/DEPLOYMENT.md#behind-a-proxy) |
| `RATE_LIMIT_ENABLED` | `app.rate-limit.enabled` | `true` | Turns the rate limits on or off |
| `RATE_LIMIT_IP_PER_MINUTE` | `app.rate-limit.ip-per-minute` | `300` | Requests per minute per client address |
| `RATE_LIMIT_USER_PER_MINUTE` | `app.rate-limit.user-per-minute` | `120` | Requests per minute per signed-in user |
| `RATE_LIMIT_JOIN_PER_HOUR` | `app.rate-limit.join-per-hour` | `10` | Join attempts per hour per user |
| `RATE_LIMIT_STORE` | `app.rate-limit.store` | `memory` | `memory` for one instance; `postgres` to share the counts between instances |
| `EXCHANGE_RATE_API_URL` | `app.exchange-rates.provider-url` | `https://api.frankfurter.dev/v2` | Exchange-rate source (Frankfurter v2; v1 is not compatible) |
| `EXCHANGE_RATE_CACHE_TTL_MIN` | `app.exchange-rates.cache-ttl-minutes` | `60` | How long today's and recent rates are kept (minutes); rates for older dates are kept 30 days |
| `EXCHANGE_RATE_WARM_UP` | `app.exchange-rates.warm-up` | `true` | Load the supported-currency list in the background at startup |
| `IDEMPOTENCY_TTL` | `app.idempotency.ttl` | `PT24H` | How long an `Idempotency-Key` is remembered (ISO-8601 duration) |
| `RECURRING_EXPENSES_CRON` | `app.scheduler.recurring-expenses.cron` | `0 0 2 * * *` | Adds due recurring expenses (daily, 02:00 UTC) |
| `EMAIL_OUTBOX_CRON` | `app.scheduler.email-outbox.cron` | `0 * * * * *` | Sends queued emails (every minute) |
| `BALANCE_REMINDER_CRON` | `app.scheduler.balance-reminder.cron` | `0 0 0 * * 0` | Weekly balance reminders (Sunday, 00:00 UTC) |
| `IDEMPOTENCY_CLEANUP_CRON` | `app.scheduler.idempotency-cleanup.cron` | `0 0 * * * *` | Deletes expired idempotency keys (hourly) |
| `AUDIT_PARTITIONS_CRON` | `app.scheduler.audit-partitions.cron` | `0 0 3 1 * *` | Creates audit log partitions three years ahead (monthly, and at startup) |
| `RATE_LIMIT_CLEANUP_CRON` | `app.scheduler.rate-limit-cleanup.cron` | `0 */10 * * * *` | Removes shared rate limit buckets that are full again (every 10 minutes; only with `RATE_LIMIT_STORE=postgres`) |
| `SQL_LOG_LEVEL` | `logging.level.org.hibernate.SQL` | `info` (`dev` profile) | `debug` logs every SQL statement |
| `SECURITY_LOG_LEVEL` | `logging.level.org.springframework.security` | `info` (`dev` profile) | `debug` logs each security check, such as why a request got `401` |

### Keycloak realm requirements

The API links a Keycloak identity to an existing account by email, or creates
a new account, only when the access token carries `email_verified: true`. A
token for an unknown identity with a missing or false `email_verified` claim
gets `401`. An already-linked identity can still sign in with an unverified
email, but the stored email is not changed. A token without a usable `email`
claim gets `401`. A verified email change to an address another account
already has is skipped, and the account keeps its email.

For local development the API expects the realm `fairshare-dev` at
`http://localhost:8080/realms/fairshare-dev`; set `KEYCLOAK_ISSUER_URI` to use
another one. It must match the token's `iss` claim exactly. `compose.yaml`
imports a ready-made realm with the client `fairshare-api` and three test
users (see [Testing by hand](docs/MANUAL_TESTING.md)).

- Give the client an **audience** mapper (Clients > `fairshare-api` > Client
  scopes > dedicated scope > Add mapper > By configuration > Audience) with
  "Included Client Audience" `fairshare-api` and "Add to access token" on.
  Without it a token has no `aud: fairshare-api` and the API answers 401. The
  imported realm already has it.
- Keep the built-in `email` client scope as a **default** scope on the API's
  client. Its "email verified" mapper adds `email_verified` to the access
  token by default; do not turn off "Add to access token".
- Turn on **Verify email** (Realm settings > Login) so users who register
  with a password confirm their address before they can use the API.
- The name shown to others is the token's `name`: Keycloak joins the first and
  last name. The local realm asks people for the first name only, labelled
  "Your name", and hides the last name from them. An account that has a last
  name keeps it.
- For the Google identity provider, Keycloak uses Google's own
  `email_verified` claim. **Trust Email** only sets the default when that
  claim is missing, and it applies on later logins only with sync mode
  `FORCE`. Brokered Google accounts with a verified Gmail or Workspace
  address arrive verified without extra settings.
- Keep **Direct access grants** off on a real realm's client. The local
  realm turns it on so test tokens can be fetched with `curl`.
- Deleting a FairShare account leaves the Keycloak account in place; the API
  refuses that identity's older tokens and creates a fresh, empty account if
  the person signs in again later.

### Sign-in pages

People sign in, register and reset their password on Keycloak's own pages.
[`keycloak-theme/`](keycloak-theme) gives those pages the FairShare look. It is
a small React project built with [Keycloakify](https://www.keycloakify.dev),
and `compose.yaml` builds it into the local Keycloak. The theme covers only the
pages: Keycloak's emails and settings are not part of it.

To use it on another Keycloak (26 or later):

1. Build the JAR. This needs only Docker, and writes `keycloak-theme/dist_keycloak/fairshare-theme.jar`:

   ```bash
   docker build --target jar --output keycloak-theme/dist_keycloak keycloak-theme
   ```

2. Copy the JAR into Keycloak's `providers/` folder. Restart Keycloak, running
   `kc.sh build` first if it starts with `--optimized`.
3. In Realm settings > Themes, set **Login theme** to `fairshare`.
4. In Realm settings > General, set **Display name** to "FairShare".
5. In Realm settings > Login, turn on **User registration**, **Email as
   username**, **Forgot password**, **Remember me** and **Verify email**.
6. In Authentication > Policies > Password policy, add **Minimum length** 8.
7. In Realm settings > User profile, set the display name of `firstName` to
   "Your name". For `lastName`, turn off **Required field** and leave only
   **Admin** under who can edit and view.
8. On the web app's client, set **Home URL** to the web app's address, which is
   where "Back to sign in" leads.

The pages are in English. If a realm asks for more when registering, such as
another field or accepting terms, Keycloak's own form appears in the same
colours and font.

Importing a realm doesn't change one that already exists. The local Keycloak
keeps its data inside its container, so recreating the container (`docker
compose up -d --build` after an update) imports the new realm. The three test
users are back, but anyone who registered by hand has to register again; the
API then links them to their old account by email. On a Keycloak with a database
of its own, change the settings by hand as above.

To work on the theme, with Node 26 in `keycloak-theme/`: `npm ci`, then `npm run
check` for the formatting, lint, types and tests. To see the pages, rebuild the
local Keycloak with `docker compose up -d --build keycloak`.

## Architecture

### 1. Feature-based modular monolith
The code is organised by feature (`users`, `groups`, `expenses`, `settlements`, `notifications`, `currencies`, `audit`, `shared`) rather than by layer. Each feature keeps its own controllers, services, repositories and DTOs.

### 2. Primary keys (UUID v7)
Entities use time-ordered **UUID v7** (`UUIDv7.kt`) primary keys, which keep PostgreSQL's B-tree indexes compact compared with random UUID v4 while staying globally unique.

### 3. Security and token sync
- Built on **Spring Security OAuth2 Resource Server**.
- `InternalJwtAuthenticationConverter` syncs the token's claims into the local `User` and `ExternalIdentity` on every request.
- Every endpoint needs a bearer token except the health probes, the email unsubscribe link, and the API description where it is switched on. The signature, expiry, issuer and audience (`aud` must include `fairshare-api`) are checked against the configured Keycloak realm, and a token without a subject (`sub`) or a usable email is rejected.
- Unknown identities are linked to an existing account by email, or provisioned, only when the token carries `email_verified: true`; otherwise the request gets `401`. See [Keycloak realm requirements](#keycloak-realm-requirements).
- `401` means the token is missing or was rejected. `403` means the user is signed in but not allowed to do this, for example because they aren't a member of the group.
- Sessions are stateless and the token is read only from the `Authorization` header, so CSRF protection is off. It must be turned back on if authentication ever moves to cookies.

See [Security](#security) for the full list.

### 4. Storage
`StorageService` stores images through **AWS SDK v2 (S3)** and works with LocalStack locally and in tests. The database keeps each image's storage key, never a link, under a folder chosen by the kind of image: `avatars/`, `expense-photos/` and `settlement-proofs/`. Older expense photos are still under `receipts/` and `payment-proofs/`. Responses carry a presigned link made fresh for each response, valid for an hour. `ImageUploads` uploads before the database transaction and deletes the old file only after the new key is saved, or the new file if the save fails.

### 5. Input checks and SQL safety
Paging and sorting go through `PageableSanitizer`, which caps the page size and accepts only an allow-list of sort fields per endpoint. Any other field, or a sort value holding a `%`, gets `400` with code `INVALID_SORT`. Query values are always bound as parameters.

Text people type is shown to others, in the app and in emails. One-line values (titles, categories, group and display names, payment references) refuse every control character, line breaks included (`@SingleLine`); notes, descriptions and dispute reasons keep line breaks and tabs but refuse other control characters (`@NoControlCharacters`). A name from the sign-in token has its control characters turned into spaces.

### 6. Scheduled jobs, locking and caching
- **ShedLock** makes each job run on one instance at a time, using a JDBC lock table. The jobs: recurring expenses (daily), the email outbox (every minute), balance reminders (weekly), expired idempotency keys (hourly), audit log partitions (at startup and monthly), and shared rate limit buckets (every 10 minutes, with `RATE_LIMIT_STORE=postgres`).
- **Outbox**: emails are written to `email_outbox` in the same transaction as the change, then sent by the job with retries (1, 2, 4, 8 and 16 minutes). A failed send never undoes the change.
- **Caffeine** caches exchange rates and the supported currency list. Today's and recent rates are kept for `EXCHANGE_RATE_CACHE_TTL_MIN`; a rate for a date more than two days ago never changes, so it's kept 30 days. The currency list is kept 24 hours and loaded at startup.

### 7. Error handling
`GlobalExceptionHandler` turns every error into the same JSON shape, `{"error": {"code", "message", "details"}}`, with field-level `details` for validation errors. Errors Spring raises before a controller runs keep their 4xx status: a body that can't be read is a 400 `VALIDATION_ERROR` naming the field (for example `splits[1].amount`), and an unknown path, wrong method or wrong content type is a 404 `NOT_FOUND`, 405 `METHOD_NOT_ALLOWED` or 415 `UNSUPPORTED_MEDIA_TYPE`. Responses never include parser messages, and client errors are logged as warnings.

### 8. Invite links
Group invites follow a Discord-style model:
- **Four duration presets** (`InviteCodeDuration`): `SIX_HOURS`, `ONE_DAY`, `SEVEN_DAYS`, `THIRTY_DAYS`.
- **At most one active invite per `(groupId, duration)`**, enforced by a partial unique index (`WHERE active = true`). Each preset is switched on or off independently.
- **Codes** are 22-character base64url strings (16 random bytes from `SecureRandom`), stored in plaintext so they can be displayed and shared. The shareable URL is `{FRONTEND_URL}/join/{code}`.
- **Activating** a preset returns the existing live invite if there is one; otherwise it creates a new invite with a new code. **Deactivating** permanently revokes the invite (`active = false`); re-activating always issues a new code. Revoked and expired records are kept for the audit trail.
- **Listing** returns only live invites (active and unexpired), at most one per preset, shortest first. A preset missing from the list has no working link.
- **No usage cap.** `useCount` is tracked for display only. `effectivelyActive` in responses is `active && expiresAt > now`.
- Only group `ADMIN`s can list, activate or deactivate invites. Joining requires an active, unexpired invite and an `ACTIVE` group.
- **Looking before joining**: `GET /invites/{code}` tells anyone signed in who has the link the group's name, how many active members it has and whether an admin must approve them (`approvalRequired`); a member also gets the `groupId`. It refuses the links joining refuses, doesn't use the link, and doesn't count towards the join limit. The code is part of this address, so the API keeps unknown addresses out of its log.
- **Join approval**: with the group's `joinApprovalRequired` on, joining answers `202` with a pending request for an admin to approve or reject. Someone an admin removed always needs approval to come back; someone who left can rejoin like anyone else. The person who asked sees their requests under `GET /account/join-requests` and can withdraw a pending one (`CANCELLED`), then ask again.

## Tech stack

| Layer | Technology | Version / Details |
| --- | --- | --- |
| **Language** | Kotlin | `2.3.21` |
| **Framework** | Spring Boot | `4.2.1` |
| **Java Toolchain** | OpenJDK / Java | `25` |
| **Database** | PostgreSQL | 16 (15+ works) |
| **Migrations** | Flyway | Versioned SQL scripts (`db/migration`) |
| **Security** | Spring Security OAuth2 | Keycloak / OIDC Resource Server |
| **Storage & Email** | AWS SDK v2 | `2.61.6`: S3 (LocalStack compatible) and SES v2 |
| **Rate Limiting** | Bucket4j | `8.23.0`, in memory or in Postgres |
| **API Description** | springdoc-openapi | `3.3.0`, with Swagger UI in development |
| **Caching** | Caffeine | Managed by Spring Boot |
| **Distributed Lock** | ShedLock | `6.6.1` (JDBC template provider) |
| **Exchange Rates** | Frankfurter API | v2 |
| **Linting & Format** | Ktlint | `1.8.0` (`org.jlleitschuh.gradle.ktlint` `15.0.1`) |
| **Testing** | JUnit 6, Mockito Kotlin `6.4.0`, Testcontainers, GreenMail | PostgreSQL & LocalStack containers |
| **Container** | Docker | Eclipse Temurin 25 JRE image, pinned by digest, with Ubuntu's security fixes applied at build time; runs as a non-root user |

## Project structure

```
fair-share-api/
├── build.gradle.kts
├── Dockerfile                      # Production image
├── compose.yaml                    # Local stack: Postgres, Keycloak, LocalStack, Mailpit
├── docker/                         # Keycloak dev realm, LocalStack bucket script
├── keycloak-theme/                 # FairShare look for Keycloak's sign-in pages
├── docs/
│   ├── api/openapi.json            # Committed API description, checked by a test
│   ├── DEPLOYMENT.md               # Running the stack and the image
│   ├── MANUAL_TESTING.md           # Walkthrough of the API by hand
│   ├── SECURITY_REVIEW.md
│   └── security/ZAP_SCAN.md
├── postman/                        # Postman collection and environment for the Docker stack
├── SECURITY.md                     # How to report a vulnerability
└── src/
    ├── main/
    │   ├── kotlin/com/devspace/fairshareapi/
    │   │   ├── audit/              # Audit log, group audit endpoint, partition job
    │   │   ├── currencies/         # Supported currencies, exchange rates and cache
    │   │   ├── expenses/           # Expenses and their photos
    │   │   │   ├── balances/       # Balances, debt simplification, reminder job
    │   │   │   └── recurring/      # Recurring expenses and their daily job
    │   │   ├── groups/             # Groups, members, invites, join requests
    │   │   ├── notifications/      # In-app notifications, email outbox, senders, unsubscribe
    │   │   ├── settlements/        # Settlements and their proof
    │   │   ├── shared/             # Config, errors, idempotency, OpenAPI, rate limits, search, security, storage
    │   │   ├── todo/               # What is waiting for a person, across their groups
    │   │   └── users/              # Account, identity sync, account deletion
    │   └── resources/
    │       ├── application.properties
    │       ├── application-dev.properties
    │       ├── application-prod.properties
    │       └── db/migration/       # Flyway SQL migrations
    └── test/                       # Unit and containerised integration tests
```

## Database migrations

The schema is versioned with Flyway (`src/main/resources/db/migration/`), and Hibernate only validates it. There are 38 migrations, `V1` to `V38`.

<details>
<summary>Every migration</summary>

| Version | Migration Script | Scope / Target Schema |
| --- | --- | --- |
| `V1` | `V1__init_identity_schema.sql` | Users & External Identities table creation |
| `V2` | `V2__init_group_schema.sql` | Groups, Group Members & Group Invites tables |
| `V3` | `V3__init_expense_schema.sql` | Expenses & Expense Splits schema |
| `V4` | `V4__init_system_schema.sql` | Notifications, Audit Logs & ShedLock table |
| `V5` | `V5__remediate_financial_integrity.sql` | Financial precision & constraints |
| `V6` | `V6__remediate_schema_constraints.sql` | FK relationship indices & cascade updates |
| `V7` | `V7__redesign_authentication_layer.sql` | OAuth2 identity sync enhancements |
| `V8` | `V8__optimize_audit_logs.sql` | Audit logs partitioned by year |
| `V9` | `V9__add_audit_logs_id_index.sql` | Indexing audit logs by `resource_id` / timestamp |
| `V10` | `V10__update_expense_split_schema.sql` | Target currency and exchange rate on expense splits; amounts stored in minor units |
| `V11` | `V11__remove_invite_codes_from_audit_logs.sql` | Remove invite codes from existing audit log entries |
| `V12` | `V12__add_expense_original_currency.sql` | Original amount, currency, market rate and rate date on expenses; original share on splits |
| `V13` | `V13__unique_split_per_person.sql` | At most one live share per person per expense |
| `V14` | `V14__store_image_keys.sql` | Storage keys instead of links for avatars and receipts |
| `V15` | `V15__create_idempotency_keys.sql` | Idempotency keys |
| `V16` | `V16__add_expense_payers.sql` | Several payers per expense |
| `V17` | `V17__add_payer_proof.sql` | Proof photo per payer |
| `V18` | `V18__settlement_proof_rules.sql` | Settlement proof required; one pending settlement per pair |
| `V19` | `V19__settlement_resolution_rules.sql` | Resolution time and dispute reason rules |
| `V20` | `V20__recurring_expenses.sql` | Recurring expenses with their payers and shares |
| `V21` | `V21__recurring_expense_occurrences.sql` | Links each generated expense to its recurring expense and date |
| `V22` | `V22__email_outbox.sql` | Email outbox |
| `V23` | `V23__email_preferences.sql` | Per-user email preferences |
| `V24` | `V24__balance_reminders.sql` | When each member was last reminded |
| `V25` | `V25__join_requests.sql` | Join requests and the group's approval setting |
| `V26` | `V26__account_deletion.sql` | Deleted accounts and refused identities |
| `V27` | `V27__audit_partition_maintenance.sql` | Function that creates missing audit log partitions |
| `V28` | `V28__notification_actors.sql` | The person each notification and queued email names |
| `V29` | `V29__recurring_expense_paused_members.sql` | The people a recurring expense was paused for |
| `V30` | `V30__member_joined_audit_resource.sql` | Files earlier join audit entries under members |
| `V31` | `V31__join_request_cancelled.sql` | Lets a join request be withdrawn (`CANCELLED`) |
| `V32` | `V32__rate_limit_buckets.sql` | Rate limit counts shared between instances |
| `V33` | `V33__expense_replay_creator.sql` | Expense responses kept for retries name the creator |
| `V34` | `V34__blank_expense_categories.sql` | Empty expense categories become null |
| `V35` | `V35__expense_deleted_by.sql` | Who deleted an expense, filled for older ones from the activity |
| `V36` | `V36__expense_photos.sql` | An expense's photos, with who added each and when |
| `V37` | `V37__move_receipts_and_proofs_to_photos.sql` | Moves receipts and payer proofs into the photos |
| `V38` | `V38__expense_photo_fingerprint.sql` | A SHA-256 per photo, so the same file isn't on an expense twice |

</details>

## Testing

```bash
# Unit and integration tests against real Postgres and LocalStack containers (Docker must be running)
./gradlew ktlintCheck test

# Coverage report: build/reports/jacoco/test/html/index.html
./gradlew jacocoTestReport

# After changing an endpoint, refresh the committed API description
UPDATE_OPENAPI=true ./gradlew test --tests '*ApiDocsIntegrationTest'
```

To run the Postman collection against the Docker stack from the command line (sign-in is automatic):

```bash
npx newman run postman/FairShare.postman_collection.json \
  -e postman/FairShare-Docker.postman_environment.json --working-dir postman
```

### Code formatting and linting

```bash
./gradlew ktlintCheck   # check
./gradlew ktlintFormat  # fix
```

## Security

| Control | What it does | Where |
| --- | --- | --- |
| Token validation | Checks signature, expiry, issuer, audience, subject and email; failures get `401` | `SecurityConfig`, `IdentitySyncService` |
| Verified email linking | Stops someone from taking over an account by registering its email address | `IdentitySyncService` |
| Deleted accounts | Tokens issued before an account was deleted are refused; only a hash of the identity is kept | `DeletedIdentities` |
| Group access | Group data is limited to active members, and managing the group, its members, invites and audit log to admins; other requests are refused, normally with `403` | `GroupService`, `GroupInviteService`, `ExpenseService`, `SettlementService` |
| Upload checks | 5 MB limit; JPEG, PNG or WebP, detected from the file's content rather than the client's claim; metadata such as the GPS position removed without re-encoding, and damaged files refused; stored under a folder the server picks, and shown only through short-lived presigned links | `StorageService`, `ImageSanitizer`, `ImageUrls` |
| Invite codes | Random 128-bit codes that expire and can be revoked, and are kept out of the audit log | `GroupInviteService` |
| Rate limits | 300 requests a minute per address, 120 per user, 10 join attempts an hour; then `429 RATE_LIMITED` with `Retry-After`. Counts are kept in memory, or in Postgres to share them between instances (`RATE_LIMIT_STORE=postgres`) | `RateLimiter`, `RateLimitFilters` |
| Client address | `X-Forwarded-For` is believed only from trusted proxies, so the rate limit and the audit log can't be fooled | `TRUSTED_PROXIES` |
| CORS | Only the configured web origins may call the API from a browser, without cookies | `SecurityConfig` |
| Sort allow-list | Rejects unknown sort fields, and any sort value holding a `%`, with `400 INVALID_SORT` | `PageableSanitizer`, `SortParameterGuard` |
| Email links | Unsubscribe tokens are signed with HMAC-SHA256 and say which kind of email they turn off | `UnsubscribeTokens` |
| API description | `/v3/api-docs` and Swagger UI exist only with the `dev` profile, without a token there; in other profiles they don't exist (`401` without a token, `404` with one) | `application-dev.properties` |
| Actuator | Only health is exposed, with no details; liveness and readiness probes are public | `application.properties` |

Automated checks on GitHub:

- **CodeQL** analyzes the production Kotlin code, and **Gitleaks** and
  **GitGuardian** scan for secrets, on every pull request; CodeQL and
  Gitleaks also run weekly.
- The **image** job builds the Docker image and checks that it runs as a
  non-root user and stops at once when a required setting is missing.
- The **container scan** builds the image without cache and runs **Trivy** on
  its OS packages, on every pull request and weekly. It lists every known
  vulnerability and fails on high or critical ones that already have a fix.
- **Dependabot** proposes Gradle, GitHub Actions and Docker base image updates
  weekly. Kotlin minor and major versions are upgraded by hand.
- `develop` and `main` accept changes only through pull requests with signed
  commits and passing build, CodeQL, Gitleaks and GitGuardian checks.

The [security review](docs/SECURITY_REVIEW.md) lists what was tested, what was
found and fixed, and the remaining risks. To report a vulnerability, see
[SECURITY.md](SECURITY.md). To scan a local instance with OWASP
ZAP, follow the [ZAP guide](docs/security/ZAP_SCAN.md).

## Contributing

Work is tracked as GitHub issues, and every change goes through a pull request into `develop`.

- `main`: Production release branch.
- `develop`: Primary integration branch. All feature branches cut from and merged back to `develop`.
- Branch naming convention:
  - Feature: `feature/FS-xxx-short-description`
  - Bugfix: `bugfix/FS-xxx-short-description`
  - Refactor: `refactor/FS-xxx-short-description`
  - Housekeeping: `chore/short-description`
- Commit messages follow [`.github/git-commit-instructions.md`](.github/git-commit-instructions.md).
- One branch and pull request per issue; the pull request closes it.
- Before pushing, run `./gradlew ktlintCheck test`. Fixes start with a test that fails without them.
- Pull requests need signed commits and passing checks; see [Security](#security).

## Roadmap

Everything planned for the first release is built. Still open:

| Issue | Scope | Status |
| --- | --- | --- |
| [#57](https://github.com/jcsqxv/fair-share-api/issues/57) | WebSocket (STOMP) push for notifications; clients poll until then | Waiting for a client |
| — | `PERCENTAGE` and `SHARES` split types | Not planned yet |
| — | Data export for an account | Open question |

## License

Copyright © 2026 Jacobs Agyei. All rights reserved. No license is granted to use, copy, modify or distribute this code.
