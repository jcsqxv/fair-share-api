# Running FairShare with Docker

The API ships as one image that runs on any host with environment variables.
It is built from source, runs on a Java 25 JRE as a non-root user
(uid 10001), and uses the `prod` profile. [Hosting](HOSTING.md) covers the one that
is online.

## Local stack

`compose.yaml` starts what the `dev` profile expects, reachable only from this
machine:

| Service  | Address                 | Notes                                                                   |
|----------|-------------------------|-------------------------------------------------------------------------|
| Postgres | `localhost:5432`        | database `fair_share_db`, user `postgres`, any password                 |
| Keycloak | `http://localhost:8080` | realm `fairshare-dev` from `docker/keycloak`; admin console `admin`/`admin` |
| S3       | `http://localhost:4566` | LocalStack 3, bucket `fair-share-dev`                                   |
| Mail     | `localhost:1025`        | Mailpit; read the mail at `http://localhost:8025`                       |

```bash
docker compose up -d
SPRING_PROFILES_ACTIVE=dev S3_ENDPOINT=http://localhost:4566 EMAIL_PROVIDER=smtp ./gradlew bootRun
```

Without `EMAIL_PROVIDER=smtp` the API only logs its emails instead of sending them to
Mailpit.

Keycloak is built with FairShare's sign-in pages, emails and limits from `keycloak-theme/`, so
the first start takes a few minutes. [Sign-in pages](../README.md#sign-in-pages) says how to install them on
another Keycloak.

The realm has the public client `fairshare-api` and three verified users,
`dev`, `alex` and `sam`, all with the password `dev-password`, for this stack
only. To get a token:

```bash
curl -s http://localhost:8080/realms/fairshare-dev/protocol/openid-connect/token \
  -d grant_type=password -d client_id=fairshare-api \
  -d username=dev -d password=dev-password | jq -r .access_token
```

[Testing by hand](MANUAL_TESTING.md) walks through the API as these three
people. Signing up in the realm sends the verification email to Mailpit; a password needs 15
characters. The realm
has no Google login; add an identity provider in the admin console if needed
([steps](HOSTING.md#signing-in-with-google)).

To run the image itself against the stack, in the `prod` profile on port 8186:

```bash
docker compose --profile app up -d --build
```

The API reaches S3 at `localstack:4566` inside the stack, and `S3_PUBLIC_ENDPOINT`
points image links at `127.0.0.1:4566`, so they open from this machine.
`docker compose down -v` removes the stack and its data.

## Production

Build the image with `docker build -t fair-share-api .`. It reads everything
from the environment. If a required variable is missing, it stops at once
with `Could not resolve placeholder '<NAME>'`.

### Required

| Variable                   | What it is                                                                 |
|----------------------------|----------------------------------------------------------------------------|
| `DB_URL`                   | JDBC URL, e.g. `jdbc:postgresql://db:5432/fair_share_db`                   |
| `DB_USERNAME`              | Database user                                                              |
| `DB_PASSWORD`              | Database password                                                          |
| `KEYCLOAK_ISSUER_URI`      | The realm's issuer, as tokens name it                                      |
| `S3_BUCKET`                | Bucket for avatars, expense photos and settlement proofs                   |
| `S3_REGION`                | The bucket's region                                                        |
| `SES_REGION`               | Region for sending email through SES                                       |
| `EMAIL_FROM`               | Sender, e.g. `FairShare <no-reply@example.com>`; verified in SES           |
| `EMAIL_UNSUBSCRIBE_SECRET` | 32+ random characters; signs the unsubscribe links in emails               |
| `FRONTEND_URL`             | The app's URL, used in email and invite links                              |
| `API_URL`                  | This API's public URL, used for one-click unsubscribe                      |

### Optional

| Variable                                          | Default            | What it is                                                                                                  |
|---------------------------------------------------|--------------------|-------------------------------------------------------------------------------------------------------------|
| `PORT`                                            | `8186`             | HTTP port                                                                                                   |
| `KEYCLOAK_AUDIENCE`                               | `fairshare-api`    | Audience a token's `aud` must include. The realm's client needs an audience mapper that adds it            |
| `S3_ACCESS_KEY`, `S3_SECRET_KEY`                  | empty              | Static keys. Leave both empty to use AWS's own credential chain: `AWS_*` env keys, or the host's role       |
| `AWS_S3_ENDPOINT`, `S3_PUBLIC_ENDPOINT`           | AWS                | S3-compatible endpoint the API uses, and where image links point if browsers reach it elsewhere            |
| `EMAIL_PROVIDER`                                  | `ses`              | `ses`, `smtp` or `log`                                                                                      |
| `MAIL_HOST`, `MAIL_PORT`, `MAIL_USERNAME`, `MAIL_PASSWORD` | —          | SMTP server, only for `EMAIL_PROVIDER=smtp`                                                                 |
| `CORS_ALLOWED_ORIGINS`                            | `FRONTEND_URL`     | Comma-separated origins a browser app may call the API from                                                 |
| `TRUSTED_PROXIES`                                 | private addresses  | Regular expression of the proxies whose `X-Forwarded-*` headers are believed; see below                     |
| `RATE_LIMIT_ENABLED`, `RATE_LIMIT_IP_PER_MINUTE`, `RATE_LIMIT_USER_PER_MINUTE`, `RATE_LIMIT_JOIN_PER_HOUR` | `true`, 300, 120, 10 | Request limits |
| `RATE_LIMIT_STORE`                                | `memory`           | Where the limits' counts are kept: `memory` for one instance, `postgres` to share them; see below           |
| `MAX_GROUP_MEMBERS`, `MAX_GROUPS_PER_PERSON`      | 30, 50             | The most people in a group, and the most groups that aren't archived for a person; `0` for no limit         |
| `KEYCLOAK_SIGN_IN_URL`, `KEYCLOAK_SIGN_IN_TIMEOUT` | the issuer, then `/fairshare-sign-in`; `PT4S` | Where FairShare's Keycloak deletes a sign-in with its account, and how long the API waits |
| `ACCOUNT_DELETION_MAX_SIGN_IN_AGE`                | `PT5M`             | How old a sign-in may be to delete an account. Keycloak's own limit, `SIGN_IN_DELETION_MAX_AGE_SECONDS`, should stay a minute longer |
| `AUDIT_IP_ADDRESS_DAYS`                           | 90                 | After how many days the audit log's entries lose their IP address                                           |
| `EXCHANGE_RATE_API_URL`                           | Frankfurter        | Exchange-rate source                                                                                        |
| `BALANCE_REMINDER_CRON`, `RECURRING_EXPENSES_CRON`, `EMAIL_OUTBOX_CRON`, `IDEMPOTENCY_CLEANUP_CRON`, `AUDIT_PARTITIONS_CRON`, `AUDIT_IP_ADDRESSES_CRON`, `RATE_LIMIT_CLEANUP_CRON` | see `application.properties` | Job schedules |

### Behind a proxy

The client's address, used for the per-address rate limit and the audit log,
comes from `X-Forwarded-For` only when the request arrives from a trusted
proxy. By default that is any private, loopback or carrier-grade NAT address
(10/8, 172.16/12, 192.168/16, 127/8, 169.254/16, 100.64/10), which covers most
load balancers in a private network. If your proxy has a public address, set
`TRUSTED_PROXIES` to a regular expression matching it. An empty value trusts
every client, so don't use one.

If the proxy keeps an access log, leave out or mask the path of
`/api/v1/invites/<code>`: the code lets anyone signed in join the group until the
link expires or is turned off. The API doesn't log it.

### More than one instance

The scheduled jobs take a ShedLock lock, so only one instance runs each. Set
`RATE_LIMIT_STORE=postgres` so the rate limits count across instances;
otherwise each instance has its own counts and the real limits are that many
times higher. Each request then takes up to two short row locks in the
database (its address and its user), and every ten minutes one instance
removes the buckets that have filled up again. If the database can't be
reached for a count, the request is let through and a warning is logged.

Each instance remembers for a minute whose token it has checked. A deleted
account's token stops working at once on the instance that deleted it, and
within that minute on the others.

### Health and shutdown

- `/actuator/health/liveness` and `/actuator/health/readiness` are public
  probes. `/actuator/health` shows only the status. No other Actuator
  endpoint is exposed.
- On `SIGTERM` the API stops taking requests and waits up to 30 seconds for
  those in flight. Give the host's stop timeout a little more than that.
- Logs are JSON lines on stdout, in Elastic Common Schema. Each has the
  `reference` of its request or job run, which answers carry in the
  `X-Request-Reference` header.
- Memory is sized from the container's limit (75% for the heap).
