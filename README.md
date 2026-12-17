# FairShare

A group expense splitter for small, trusted groups. Add shared expenses, track who owes whom, and record settlements with proof of payment — no money moves through the platform.

## Highlights

- Create groups for any occasion — a household, a trip, a dinner circle
- Add expenses and split them equally or by exact amounts
- View balances as raw bilateral amounts or as a simplified settlement plan that minimises the number of payments needed
- Record a settlement with proof (image or reference number), which the recipient must confirm
- Get notified in real-time when expenses are added or settlements need your attention

## Tech stack

| Layer        | Technology                              |
|--------------|-----------------------------------------|
| Language     | Kotlin 2.x                              |
| Framework    | Spring Boot 4.x                         |
| Database     | PostgreSQL                              |
| Security     | Spring Security + JWT + OAuth2 (Google) |
| Real-time    | WebSocket (STOMP)                       |
| File storage | S3-compatible object storage            |
| Migrations   | Flyway                                  |

## Quick start

### Prerequisites

- Java 25 (project toolchain)
- PostgreSQL
- An S3-compatible storage bucket
- Google OAuth2 credentials (client ID + secret)

### Configuration

Create or update `src/main/resources/application.properties` with the required values. The repo currently contains a minimal file and does not include an `application.yml.example`.

```properties
spring.datasource.url=jdbc:postgresql://localhost:5432/fairshare
spring.datasource.username=your_db_user
spring.datasource.password=your_db_password

jwt.access-token-expiry=900
jwt.refresh-token-expiry=2592000

oauth2.google.client-id=your_google_client_id
oauth2.google.client-secret=your_google_client_secret

storage.bucket=your_bucket_name
storage.region=your_region

exchange-rates.api-key=your_exchange_rate_api_key
```

### Keycloak realm requirements

The API links a Keycloak identity to an existing account by email, or creates
a new account, only when the access token carries `email_verified: true`. A
token for an unknown identity with a missing or false `email_verified` claim
gets `401`. An already-linked identity can still sign in with an unverified
email, but the stored email is not changed.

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

### Running locally

```bash
./gradlew bootRun
```

### Running tests

```bash
./gradlew test
```

## Project structure

```
src/main/kotlin/com/devspace/fairshareapi/
├── core/
│   ├── config/
│   ├── exception/
│   ├── security/
│   ├── utils/
│   ├── validation/
│   └── Constants.kt
└── features/
    ├── auth/
    ├── account/
    ├── groups/
    ├── expenses/
    ├── balances/
    ├── settlements/
    └── notifications/
```

## Development phases

| Phase | Scope                         | Tickets         |
|-------|-------------------------------|-----------------|
| 1     | Foundation & Infrastructure   | FS-001 – FS-008 |
| 2     | Authentication & Account      | FS-009 – FS-013 |
| 3     | Group Management              | FS-014 – FS-021 |
| 4     | Expense Management            | FS-022 – FS-028 |
| 5     | Balance & Debt Simplification | FS-029 – FS-032 |
| 6     | Settlement System             | FS-033 – FS-038 |
| 7     | Notifications & Real-Time     | FS-039 – FS-043 |

## Contributing

- Branch naming:

```
feature/FS-001-short-description
bugfix/FS-042-short-description
refactor/FS-007-short-description
```

- All branches cut from `develop`.
- PRs merge back to `develop`.
- `develop` merges to `main` on release.

## License

Private — all rights reserved.
