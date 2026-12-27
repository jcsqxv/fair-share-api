# Testing FairShare by hand

The automated suite (`./gradlew ktlintCheck test`) checks each rule on its
own. This guide is for seeing the API work as a client would use it: three
people share a flat, spend money, settle up and get told about it. Each step
says what you should see, so a wrong answer stands out.

It needs Docker, Java 25, `curl` and `jq`.

## 1. Start the stack

```bash
docker compose up -d --wait
SPRING_PROFILES_ACTIVE=dev \
  S3_ENDPOINT=http://localhost:4566 \
  EMAIL_PROVIDER=smtp \
  ./gradlew bootRun
```

Wait for `Started FairShareApplicationKt`. The API is then on
`http://localhost:8086`.

- `EMAIL_PROVIDER=smtp` sends the emails to Mailpit. Without it they are only
  written to the log.
- The stack takes ports 5432, 8080, 4566, 1025 and 8025. Stop anything else
  using them first.

The realm has three verified users, all with the password `dev-password`:
`dev`, `alex` and `sam`. Their accounts are created the first time each one
calls the API.

## 2. Set up the shell

Paste these into the terminal you'll test from. `as <user> <method> <path>`
calls the API as that person and prints the response; the status code is
printed after it.

```bash
API=http://localhost:8086/api/v1
tok() {
  curl -s http://localhost:8080/realms/fairshare-dev/protocol/openid-connect/token \
    -d grant_type=password -d client_id=fairshare-api \
    -d username="$1" -d password=dev-password | jq -r .access_token
}
as() {
  local who=$1 verb=$2 route=$3; shift 3
  curl -s -X "$verb" "$API$route" -H "Authorization: Bearer $(tok "$who")" \
    -w '%{stderr} -> %{http_code}\n' "$@"
  echo
}
asj() { as "$@" -H 'Content-Type: application/json'; }

DEV=$(as dev GET /account | jq -r .id)
ALEX=$(as alex GET /account | jq -r .id)
SAM=$(as sam GET /account | jq -r .id)
echo "$DEV $ALEX $SAM"
echo iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGP4z8AAAAMBAQDJ/pLvAAAAAElFTkSuQmCC \
  | base64 -d > receipt.png
```

You should see three ids. `receipt.png` is a one-pixel image; any JPEG, PNG
or WebP photo works as well.

A fresh token is fetched for every call, because the realm's tokens last
five minutes.

## 3. Group, invite and join

```bash
GROUP=$(asj dev POST /groups -d '{"name":"Flat 4B","currency":"GHS"}' | jq -r .id)
G=/groups/$GROUP
CODE=$(asj dev POST $G/invites/activate -d '{"duration":"SEVEN_DAYS"}' | jq -r '.url | split("/") | last')
asj alex POST /groups/join -d "{\"code\":\"$CODE\"}" | jq '{name, status}'
```

`dev` is the group's admin. Alex joins at once (`200`).

```bash
asj dev PATCH $G -d '{"joinApprovalRequired":true}' | jq .joinApprovalRequired
REQ=$(asj sam POST /groups/join -d "{\"code\":\"$CODE\"}" | jq -r .id)
as dev GET $G/join-requests | jq '.[] | {user: .user.displayName, status}'
as dev POST $G/join-requests/$REQ/approve | jq .status
as dev GET $G/members | jq '.[] | {displayName, role}'
```

With approval on, Sam's join answers `202` with a `PENDING` request. Dev sees
it, approves it (`APPROVED`), and the group has three members: Dev as
`ADMIN`, Alex and Sam as `MEMBER`. Sam gets an email saying the request was
approved.

## 4. Expenses

Money is always in minor units: GHS 300.00 is `30000`.

```bash
KEY=$(uuidgen)
GROCERIES="{\"title\":\"Groceries\",\"amount\":30000,\"expenseDate\":\"$(date +%F)\",
  \"splitType\":\"EQUAL\",\"payers\":[{\"userId\":\"$DEV\"}],
  \"splits\":[{\"userId\":\"$DEV\"},{\"userId\":\"$ALEX\"},{\"userId\":\"$SAM\"}]}"
EXP=$(asj dev POST $G/expenses -H "Idempotency-Key: $KEY" -d "$GROCERIES" | jq -r .id)
asj dev POST $G/expenses -H "Idempotency-Key: $KEY" -d "$GROCERIES" -D - -o /dev/null | grep -i replayed
asj dev POST $G/expenses -H "Idempotency-Key: $KEY" -d "${GROCERIES/30000/1}" | jq .error.code
```

- The first call saves the expense (`201`).
- The retry with the same key returns the same `201` with
  `Idempotent-Replayed: true` and saves nothing new.
- The same key with a different body is refused: `IDEMPOTENCY_KEY_REUSED`
  (`422`).

Two people paying, with exact shares:

```bash
asj alex POST $G/expenses -d "{\"title\":\"Electricity\",\"amount\":12000,
  \"expenseDate\":\"$(date +%F)\",\"splitType\":\"EXACT\",
  \"payers\":[{\"userId\":\"$ALEX\",\"amount\":8000},{\"userId\":\"$SAM\",\"amount\":4000}],
  \"splits\":[{\"userId\":\"$DEV\",\"amount\":6000},{\"userId\":\"$ALEX\",\"amount\":3000},
  {\"userId\":\"$SAM\",\"amount\":3000}]}" | jq '{groupAmount, payers: [.payers[].displayName]}'
```

Another currency. Sam pays a subscription only for themselves, so it doesn't
change anyone's balance:

```bash
asj sam POST $G/expenses -d "{\"title\":\"Streaming\",\"amount\":1500,\"currency\":\"USD\",
  \"expenseDate\":\"$(date +%F)\",\"splitType\":\"EQUAL\",
  \"payers\":[{\"userId\":\"$SAM\"}],\"splits\":[{\"userId\":\"$SAM\"}]}" \
  | jq '{originalAmount, originalCurrency, groupAmount, groupCurrency, exchangeRate, rateDate}'
```

The expense keeps USD 15.00 and its value in GHS at today's market rate.

A photo, sent twice with one key and once without, then the list:

```bash
KEY=$(uuidgen)
as dev POST $G/expenses/$EXP/photos -H "Idempotency-Key: $KEY" -F file=@receipt.png \
  | jq '.photos[] | {url, addedBy: .addedBy.displayName, addedAt}'
as dev POST $G/expenses/$EXP/photos -H "Idempotency-Key: $KEY" -F file=@receipt.png | jq '.photos | length'
as dev POST $G/expenses/$EXP/photos -F file=@receipt.png | jq .error.code
as dev GET "$G/expenses?size=5" | jq '.content[] | .title'
```

The photo has a link that works for an hour; opening it in a browser shows the
image. Sending it again with the same key still gives 1 photo. Without the key it
is a copy, and is refused: `PHOTO_ALREADY_ADDED` (`409`). The list shows the
three expenses, newest first.

Search, then delete an expense and bring it back:

```bash
as dev GET "$G/expenses?q=ELECTR" | jq '[.content[].title]'
as dev DELETE $G/expenses/$EXP
as alex GET $G/expenses/$EXP | jq '{deleted, deletedAt, deletedBy: .deletedBy.displayName}'
as alex POST $G/expenses/$EXP/restore | jq .error.code
as dev POST $G/expenses/$EXP/restore | jq '{title, deleted, deletedBy}'
```

- The search finds Electricity only. It looks in the title, category, notes
  and the names of whoever paid, in any case.
- The deleted expense can still be read, and names Dev as who deleted it.
- Alex neither added it nor is an admin, so restoring it is refused:
  `ACCESS_DENIED`. Dev restores it, and it counts again.

## 5. Balances

```bash
as dev GET $G/balances | jq '{totalOwed, totalOwing,
  simplified: [.simplified[] | "\(.payerDisplayName) pays \(.recipientDisplayName) \(.amount)"]}'
as alex GET $G/balances/$DEV | jq .
as sam GET $G/balances/totals | jq '.members[] | {displayName, paid, share, sent, received, balance}'
```

- Dev is owed 14000 in all (`totalOwed`), and owes nothing.
- The simplified plan is two payments: Alex pays Dev 5000, and Sam pays Dev
  9000.
- Between Alex and Dev, the answer names Alex as `fromUserId` and Dev as
  `toUserId`, with a positive amount: Alex owes Dev.
- The totals show how each balance came about, and the balances add up to 0:
  Dev paid 30000 with a share of 16000, so 14000.

Alex can't leave while owing money:

```bash
as alex POST $G/leave | jq .error.code
```

`UNSETTLED_BALANCE` (`400`).

## 6. Settlements

Every settlement needs proof: a payment reference, or a photo.

```bash
asj alex POST $G/settlements -d "{\"recipientId\":\"$DEV\",\"amount\":999999,\"proofReference\":\"MOMO-1\"}" | jq .error.message
asj alex POST $G/settlements -d "{\"recipientId\":\"$DEV\",\"amount\":1000}" | jq .error.message
```

The first is refused because it's more than Alex owes: the message gives the
most Alex can settle now (5000). The second is refused for lack of proof.

Pay part of it with a photo:

```bash
S1=$(as alex POST $G/settlements \
  -F "settlement={\"recipientId\":\"$DEV\",\"amount\":2000,\"note\":\"MoMo\"};type=application/json" \
  -F proof=@receipt.png | jq -r .id)
asj alex POST $G/settlements -d "{\"recipientId\":\"$DEV\",\"amount\":100,\"proofReference\":\"X\"}" | jq .error.code
as dev GET /account/to-do | jq '.[] | {type, groupName, person: .person.displayName, amount}'
as alex POST $G/settlements/$S1/confirm | jq .error.code
as dev POST $G/settlements/$S1/confirm | jq .status
```

- The settlement is `PENDING` until Dev answers, and is on Dev's to-do list as
  `SETTLEMENT_TO_CONFIRM`.
- A second one between the same two people waits for the first:
  `PENDING_SETTLEMENT` (`409`).
- Only the recipient can confirm (`ACCESS_DENIED` for Alex), and Dev's
  confirmation makes it `CONFIRMED`.

A disputed one and a cancelled one:

```bash
S2=$(asj alex POST $G/settlements -d "{\"recipientId\":\"$DEV\",\"amount\":1000,\"proofReference\":\"MOMO-778\"}" | jq -r .id)
asj dev POST $G/settlements/$S2/dispute -d '{"reason":"No transfer arrived"}' | jq '{status, disputeReason}'
S3=$(asj alex POST $G/settlements -d "{\"recipientId\":\"$DEV\",\"amount\":500,\"proofReference\":\"MOMO-779\"}" | jq -r .id)
as alex POST $G/settlements/$S3/cancel | jq .status
as sam GET "$G/settlements?status=CONFIRMED" | jq '.content[] | {amount, proofType, proofImageUrl}'
as dev GET $G/balances | jq '[.simplified[] | "\(.payerDisplayName) pays \(.recipientDisplayName) \(.amount)"]'
```

- The dispute is `DISPUTED` with the reason; the cancelled one is
  `CANCELLED`. Neither changes the balance.
- Sam, who isn't part of it, can still see the confirmed settlement and its
  photo.
- Only the confirmed 2000 counts: Alex now pays Dev 3000, and Sam still pays
  Dev 9000.

## 7. Notifications, email and the audit log

```bash
as alex GET /notifications/unread-count
as alex GET "/notifications?size=50" | jq '[.content[].type]'
as alex PATCH /notifications/read-all
as dev GET "$G/audit-logs?size=100" | jq '[.content[].action] | unique'
as dev GET "$G/audit-logs?q=groceries&actorId=$DEV" | jq '[.content[].action]'
as alex GET $G/audit-logs | jq .error.code
```

- Alex has notifications for the expenses others added, Sam joining, and the
  confirmed and disputed settlements. The `read-all` call marks them read and
  says how many it changed.
- Nobody is told about something they did themselves.
- The search finds what Dev did to Groceries, newest first: `EXPENSE_RESTORED`,
  `EXPENSE_DELETED`, `EXPENSE_CREATED`.
- Only the admin can read the audit log: Alex gets `ACCESS_DENIED`.

Open Mailpit at <http://localhost:8025>. Within a minute of each action
there's an email for it, such as "Alex User paid you GHS 20.00" for Dev, or
"Dev User disputed your payment of GHS 10.00" for Alex. Each email has an
unsubscribe link in the footer and in its `List-Unsubscribe` header. Sending
that link with `POST` turns that kind of email off for the person:

```bash
curl -s -X POST 'http://localhost:8086/api/v1/email/unsubscribe?token=<token from the link>'
```

The answer is `{"unsubscribed":"ACTIVITY"}`. A changed token gets
`INVALID_UNSUBSCRIBE_TOKEN`.

## 8. Account deletion

```bash
as alex DELETE /account | jq .error
```

Alex still owes money, so deletion is refused: `ACCOUNT_DELETION_BLOCKED`,
with one line per group saying what to sort out first. A person who has
settled up in every group can delete their account, which answers `204`.

## 9. Rate limit

```bash
T=$(tok sam)
for i in $(seq 200); do
  curl -s -o /dev/null -w '%{http_code}\n' -H "Authorization: Bearer $T" $API/notifications/unread-count
done | sort | uniq -c
```

Each person may make 120 calls a minute, and the allowance refills at two a
second. So roughly the first 130 calls answer `200` and the rest `429`, each
with a `Retry-After` header saying how many seconds to wait.

## 10. Scheduled jobs

The jobs run on their own schedule: reminders weekly, recurring expenses
daily. To see one at once, restart the API with its schedule set to every
minute, for example:

```bash
BALANCE_REMINDER_CRON='0 * * * * *' SPRING_PROFILES_ACTIVE=dev \
  S3_ENDPOINT=http://localhost:4566 EMAIL_PROVIDER=smtp ./gradlew bootRun
```

Within two minutes everyone with a balance has a reminder in Mailpit, such as
"You owe GHS 30.00 in Flat 4B". The same works for recurring expenses with
`RECURRING_EXPENSES_CRON`: a weekly or monthly expense created with today's
start date turns into an expense on the next run.

## Postman

The [Postman collection](../postman/README.md) runs this same story against the
Docker image (`docker compose --profile app up -d --build --wait`), with every
endpoint documented and sign-in done for you.

## Swagger UI

In the `dev` profile, <http://localhost:8086/swagger-ui/index.html> lists
every endpoint with its request and response shapes, and can call them. Get a
token with `tok dev`, click **Authorize**, and paste it in. The token lasts
five minutes, so get a new one when calls start answering `401`.

## Clean up

```bash
docker compose down -v
rm receipt.png
```

`-v` also removes the data, so the next run starts empty.
