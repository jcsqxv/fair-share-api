# OWASP ZAP scan of the local API

Scans a FairShare API running on your own machine with ZAP's API scan
(`zap-api-scan.py`), authenticated with a token from your local Keycloak.

**Only scan an instance you own.** Every URL below is `localhost`; the token
is sent only to the local API host (`ZAP_AUTH_HEADER_SITE`).

**The active scan changes data.** It sends POST, PATCH and DELETE requests
with attack payloads, so it will create groups and expenses and may archive
or rename them. Point the API at a disposable dev database and use a test
user, never real data.

## Prerequisites

- Docker running.
- Keycloak on `http://localhost:8080` with realm `fairshare-dev` and client
  `fairshare-api`.
- A test user in that realm with a password and **Email verified** on
  (unverified emails are rejected with 401).
- Your usual local setup for the dev profile: Postgres, the S3 endpoint
  (`S3_ENDPOINT`) and the other environment variables you normally use.

### Allow the test user to get a token from the command line

The commands use the password grant, which Keycloak calls *Direct access
grants*. Check whether it is on:

1. Keycloak admin console → realm **fairshare-dev** → **Clients** →
   **fairshare-api** → **Settings** → **Capability config**.
2. Turn on **Direct access grants**. If **Client authentication** is on, the
   client is confidential: copy its secret from the **Credentials** tab.
3. Turn it off again after the scan if you don't normally use it.

### Make the token outlast the scan

Keycloak access tokens last 5 minutes by default, and a full scan takes
longer. If the token expires mid-scan, the rest of the requests get 401 and
the results are meaningless. For the scan, raise it on the client only:
**fairshare-api** → **Advanced** → **Advanced settings** → **Access Token
Lifespan** → 60 minutes. Set it back afterwards.

## 1. Start the API with the dev profile

The dev profile listens on port **8086** and serves the OpenAPI description
at `/v3/api-docs`. It is off in every other profile; in dev it is served without a token.

```bash
RATE_LIMIT_ENABLED=false SPRING_PROFILES_ACTIVE=dev ./gradlew bootRun
```

Rate limits are off for the scan: at 120 requests a minute per user, most of
ZAP's requests would get 429 and never reach the endpoints. Check the limits
separately, with them on.

Wait for `Started FairShareApplication`, then in a second terminal:

## 2. Get a token for the test user

```bash
read -r "KC_USER?Keycloak test username: "
read -rs "KC_PASS?Password: "; echo
# Only if the client is confidential (Client authentication on):
read -rs "KC_SECRET?Client secret (Enter if none): "; echo

TOKEN=$(curl -s -X POST \
  http://localhost:8080/realms/fairshare-dev/protocol/openid-connect/token \
  -d grant_type=password \
  -d client_id=fairshare-api \
  ${KC_SECRET:+-d client_secret="$KC_SECRET"} \
  -d scope=openid \
  --data-urlencode username="$KC_USER" \
  --data-urlencode password="$KC_PASS" | jq -r .access_token)

unset KC_PASS KC_SECRET
echo "${TOKEN:0:20}..."
```

(These `read` prompts are zsh syntax. In bash use `read -rp "Prompt: " KC_USER`
and `read -rsp "Prompt: " KC_PASS`.)

If this prints `null...`, rerun the `curl` without `| jq -r .access_token` to
see the error: `unauthorized_client` means direct access grants are off,
`invalid_grant` means wrong credentials or the account isn't fully set up.

Check the token works against the API:

```bash
curl -s -o /dev/null -w "%{http_code}\n" \
  -H "Authorization: Bearer $TOKEN" http://localhost:8086/api/v1/account
```

This must print `200`. A `401` means the API rejected the token: check that
the user's email is verified and that `KEYCLOAK_ISSUER_URI` (default
`http://localhost:8080/realms/fairshare-dev`) matches the token's issuer.

## 3. Save the OpenAPI description

```bash
mkdir -p build/zap && chmod a+rwx build/zap
curl -sf -H "Authorization: Bearer $TOKEN" \
  http://localhost:8086/v3/api-docs -o build/zap/openapi.json \
  && jq -r '.paths | keys[]' build/zap/openapi.json
```

This lists the API's paths. `build/` is ignored by git.

### Fill in real IDs

The description has placeholders such as `{groupId}`, and ZAP would send them
as literal text, so group endpoints would reject every request as an invalid
ID and never reach their logic. Create a group for the test user and put its
ID, and the user's own ID, into a copy of the description:

```bash
GROUP_ID=$(curl -sf -X POST -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"name": "ZAP scan group", "currency": "USD"}' \
  http://localhost:8086/api/v1/groups | jq -r .id)
USER_ID=$(curl -sf -H "Authorization: Bearer $TOKEN" \
  http://localhost:8086/api/v1/account | jq -r .id)
echo "group=$GROUP_ID user=$USER_ID"

jq --arg g "$GROUP_ID" --arg u "$USER_ID" \
  '.paths |= with_entries(.key |= (gsub("\\{groupId\\}"; $g) | gsub("\\{targetUserId\\}"; $u)))' \
  build/zap/openapi.json > build/zap/openapi-ids.json
jq -r '.paths | keys[]' build/zap/openapi-ids.json | grep -q '{' \
  && echo "placeholders left: check the IDs" || echo "all placeholders filled"
```

The description has other placeholders too (`{expenseId}`, `{settlementId}`,
`{id}` for a recurring expense, `{requestId}`, `{notificationId}`,
`{userId}`). For a deeper scan, create one of each and add a `gsub` for it in
the same way; the check above lists any left.

Both IDs must print as UUIDs. If `GROUP_ID` is empty, creating the group
failed: check that `EXCHANGE_RATE_API_URL` is unset or points at the
Frankfurter v2 API (the API logs a warning at startup if it doesn't).

The test user is the group's only admin, so the scan exercises the admin
paths. It may rename or archive this group; that's expected.

## 4. Run the scan

```bash
docker run --rm \
  --add-host=host.docker.internal:host-gateway \
  -v "$PWD/build/zap:/zap/wrk:rw" \
  -e ZAP_AUTH_HEADER=Authorization \
  -e ZAP_AUTH_HEADER_VALUE="Bearer $TOKEN" \
  -e ZAP_AUTH_HEADER_SITE=host.docker.internal \
  zaproxy/zap-stable \
  zap-api-scan.py \
    -t openapi-ids.json -f openapi \
    -O http://host.docker.internal:8086 \
    -r zap-report.html -J zap-report.json -w zap-report.md
```

- `-O http://host.docker.internal:8086` replaces the description's
  `http://localhost:8086` server, because inside the container `localhost` is
  the container itself. Keep the `http://`: without it the active scan stops
  with `url does not have a scheme`.
- `ZAP_AUTH_HEADER_SITE` limits the token to the local API host.
- Exit code 0 means no warnings, 1 means at least one failure, 2 means
  warnings only. Any of these means the scan ran; check the report.

## 5. Results

The reports are in `build/zap/`: `zap-report.html` to read in a browser, and
`zap-report.json` and `zap-report.md` to share for
`docs/SECURITY_REVIEW.md`.

Before sharing, check the reports don't contain the token (they shouldn't, but
request headers can appear in evidence):

```bash
grep -l "${TOKEN:0:40}" build/zap/zap-report.* || echo "token not found in reports"
```

Afterwards: `unset TOKEN`, turn direct access grants off and restore the token
lifespan if you changed them.
