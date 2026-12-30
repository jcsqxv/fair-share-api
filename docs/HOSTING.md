# Hosting FairShare for testers

This sets up the API and Keycloak on the internet, and says how to run them.

| What              | Where                                             |
|-------------------|---------------------------------------------------|
| API               | Fly, `https://fairshare-api.palmcircuit.com`      |
| Keycloak          | Fly, `https://fairshare-auth.palmcircuit.com`     |
| Web app           | `https://fairshare.palmcircuit.com`               |
| Databases         | Aiven for PostgreSQL, one for each app            |
| Photos, backups   | Cloudflare R2, a private bucket for each          |
| Emails            | Resend                                            |

`main` is what testers use. Merging into `main` puts online what changed; merging into `develop`
puts nothing online.

The settings that aren't secret, with every public address, are in `hosting/api.fly.toml` and
`hosting/keycloak.fly.toml`.

This repository is public, and so are the logs of its workflows. The names of apps, databases, users and
buckets, and the hosts of the services, are therefore only in the services themselves and in
[one file on your computer](#your-own-names). Keep them out of commits, issues and pull requests.

- [Your own names](#your-own-names)
- [First setup](#first-setup)
- [Secrets](#secrets)
- [Releases](#releases)
- [An urgent fix](#an-urgent-fix)
- [Going back to an older version](#going-back-to-an-older-version)
- [Restoring a backup](#restoring-a-backup)
- [Changing the realm](#changing-the-realm)
- [Limits on sign-ups](#limits-on-sign-ups)
- [Moving to another domain](#moving-to-another-domain)
- [Looking after it](#looking-after-it)

## Your own names

The commands in this guide use names that you choose. Save them outside the repository, as `~/.fairshare-hosting`,
and fill in the hosts during the setup:

```bash
API_APP=         # the API's app at Fly; app names are unique across all of Fly
KEYCLOAK_APP=    # Keycloak's app at Fly
API_DB=          # the API's database, and its user: small letters, digits and _
KEYCLOAK_DB=     # Keycloak's database, and its user
PHOTO_BUCKET=
BACKUP_BUCKET=
DB_HOST=         # step 2
DB_PORT=         # step 2
DB_ADMIN=        # step 2, the admin user
DB_FIRST=        # step 2, the database that exists already
DB_CA_FILE=~/.fairshare-ca.pem
R2_ENDPOINT=     # step 3
# From the values above; takes the user and the database
db() { echo "host=$DB_HOST port=$DB_PORT user=$1 dbname=$2 sslmode=verify-full sslrootcert=$DB_CA_FILE"; }
```

Run `chmod 600 ~/.fairshare-hosting`, and `source ~/.fairshare-hosting` in every terminal in which you follow this
guide, and again after changing it. It holds no password; those belong in your password manager.

## First setup

Do the steps in this order, in one terminal, from the root of this repository on an up-to-date
`develop`. Nothing goes online before step 8. Start with [your own names](#your-own-names).

Where a command waits for a secret, paste it there. That keeps it out of the shell history. Keep
every password in your password manager.

### 1. Accounts and tools

1. Buy `palmcircuit.com` and add it to [Cloudflare](https://dash.cloudflare.com).
2. Create accounts at [Fly](https://fly.io), [Aiven](https://console.aiven.io) and
   [Resend](https://resend.com). Fly needs a payment method.
3. Turn on two-factor sign-in for all four, and for GitHub.
4. Install the tools and sign in:

```bash
brew install flyctl gh age jq awscli libpq
export PATH="$(brew --prefix libpq)/bin:$PATH"
fly auth login
gh auth login
gh repo set-default jcsqxv/fair-share-api
```

**Check:** `fly auth whoami` and `gh auth status` show your accounts, and `pg_restore --version` shows
a version.

### 2. The databases

1. In the [Aiven console](https://console.aiven.io), create a PostgreSQL service. If your plan lets you
   choose a region, take Frankfurt. Otherwise look at the region you got: far from Frankfurt, every request
   gets slower, because each one asks the database several times.
2. On the service's **Overview** page, copy the host, the port, the user and the database name into
   `~/.fairshare-hosting`, and download the **CA certificate** to the place that file names.
3. Create a database and a user for each app. `psql` asks for the password of the admin user, which is on the
   same page.

```bash
source ~/.fairshare-hosting
psql "$(db "$DB_ADMIN" "$DB_FIRST")" -v ON_ERROR_STOP=1 -v api="$API_DB" -v keycloak="$KEYCLOAK_DB" \
  -f hosting/create-databases.sql
```

4. Make two passwords by running `openssl rand -hex 24` twice, and save them. Then give each user its own.
   Each command asks for the admin's password, and then twice for the new one:

```bash
psql "$(db "$DB_ADMIN" "$DB_FIRST")" -c "\\password $API_DB"
psql "$(db "$DB_ADMIN" "$DB_FIRST")" -c "\\password $KEYCLOAK_DB"
```

**Check:** both commands ask for the new password and then answer with the user's name.

```bash
for name in "$API_DB" "$KEYCLOAK_DB"; do
  psql "$(db "$name" "$name")" -tAc 'SELECT current_user'
done
```

### 3. The buckets

In the Cloudflare dashboard, open **R2 object storage**.

1. Create the two buckets. Leave public access off.
2. Open **Manage API tokens** and create three tokens, each for **one bucket only**. Save the access key ID and the
   secret access key of each in your password manager: they are shown once.
   - The photos: **Object Read & Write**, for the API.
   - The backups: **Object Read & Write**, for the nightly backup.
   - The backups again: **Object Read only**, for your computer, to look at the copies and restore one.
3. Save the S3 endpoint shown there, `https://<account id>.r2.cloudflarestorage.com`, without a bucket
   name at the end, in `~/.fairshare-hosting`. A bucket with a jurisdiction, such as the EU, has its own endpoint.

**Check:** `aws configure --profile r2-backups` asks for the keys of the token that only reads; use `auto` as the
region. The first command below then works, and the second is refused, because the token is only for the
backups:

```bash
source ~/.fairshare-hosting
aws --profile r2-backups --endpoint-url "$R2_ENDPOINT" s3 ls "s3://$BACKUP_BUCKET"
aws --profile r2-backups --endpoint-url "$R2_ENDPOINT" s3 ls "s3://$PHOTO_BUCKET"
```

### 4. Emails

1. In Resend, open [Domains](https://resend.com/domains), add `palmcircuit.com`, and add the DNS records it
   shows at Cloudflare.
2. Open [API keys](https://resend.com/api-keys) and create two keys with **Sending access** for this
   domain: one for the API and one for Keycloak.
3. Add a DMARC record at Cloudflare, which Gmail and Outlook look for: type `TXT`, name `_dmarc`,
   content `v=DMARC1; p=none`.

**Check:** the domain says **Verified** in Resend.

### 5. The apps and their addresses

If an app name is taken, choose another in `~/.fairshare-hosting`.

```bash
for app in "$API_APP" "$KEYCLOAK_APP"; do
  fly apps create "$app"
  fly ips allocate-v4 --shared --app "$app"
  fly ips allocate-v6 --app "$app"
done
fly certs add fairshare-api.palmcircuit.com --app "$API_APP"
fly certs add fairshare-auth.palmcircuit.com --app "$KEYCLOAK_APP"
```

Each `fly certs add` shows an `A` and an `AAAA` record. Add all four at Cloudflare under **DNS**, with the
proxy **off** (a grey cloud, "DNS only"). With the proxy on, the API would see Cloudflare's address
instead of the visitor's, and the limit on requests would hit everyone at once. The same goes for the sign-in address
and its limit on sign-ups: it must stay "DNS only" too.

**Check:** after a few minutes both say that the certificate is issued.

```bash
fly certs check fairshare-api.palmcircuit.com --app "$API_APP"
fly certs check fairshare-auth.palmcircuit.com --app "$KEYCLOAK_APP"
```

### 6. The secrets at Fly

Make two more random values with `openssl rand -hex 32` and save them: one for
`EMAIL_UNSUBSCRIBE_SECRET` and one for `KC_BOOTSTRAP_ADMIN_PASSWORD`.

First the certificate, which both apps need as a file:

```bash
for app in "$API_APP" "$KEYCLOAK_APP"; do
  printf 'DB_CA=%s\n' "$(base64 < "$DB_CA_FILE" | tr -d '\n')" | fly secrets import --app "$app"
done
```

Then the rest. Run the command, paste the lines with your values filled in, press Enter, and then Ctrl-D.

```bash
fly secrets import --app "$API_APP"
```

```
DB_HOST=
DB_PORT=
DB_USERNAME=
DB_PASSWORD=
AWS_S3_ENDPOINT=
S3_BUCKET=
S3_ACCESS_KEY=
S3_SECRET_KEY=
MAIL_PASSWORD=
EMAIL_UNSUBSCRIBE_SECRET=
```

```bash
fly secrets import --app "$KEYCLOAK_APP"
```

```
KC_DB_URL_HOST=
KC_DB_URL_PORT=
KC_DB_URL_DATABASE=
KC_DB_USERNAME=
KC_DB_PASSWORD=
SMTP_PASSWORD=
KC_BOOTSTRAP_ADMIN_USERNAME=
KC_BOOTSTRAP_ADMIN_PASSWORD=
```

`KC_DB_URL_DATABASE` and `KC_DB_USERNAME` are the same name. Choose any name for the first admin; it is removed in
step 9.

Clear the terminal afterwards, with its scrollback: Cmd-K.

**Check:** the names, without their values, match the [table](#secrets): 11 for the API and 9 for Keycloak.

```bash
fly secrets list --app "$API_APP"
fly secrets list --app "$KEYCLOAK_APP"
```

### 7. The secrets at GitHub

They go into two environments, not into the repository's own secrets. Only `main` can use `production`, which holds
the deploy secrets, and only `develop` can use `backup`. A pull request can use neither.

Create both **before** anything else in this step. GitHub makes a missing environment by itself when a workflow
names it, and then without this limit.

```bash
environment() { # NAME BRANCH
  echo '{"deployment_branch_policy": {"protected_branches": false, "custom_branch_policies": true}}' \
    | gh api -X PUT "repos/{owner}/{repo}/environments/$1" --input - --silent
  gh api -X POST "repos/{owner}/{repo}/environments/$1/deployment-branch-policies" -f name="$2" -f type=branch --silent
}
environment production main
environment backup develop
```

**Check:** this shows `production main` and `backup develop`, and nothing else for them:

```bash
for name in production backup; do
  gh api "repos/{owner}/{repo}/environments/$name/deployment-branch-policies" \
    --jq ".branch_policies[] | \"$name \" + .name"
done
```

Next, the key for the backups. GitHub only gets the public half, which can encrypt and not decrypt.
Make it with age 1.3.0 or newer (`age --version`). From 1.4.0, `age-keygen` makes a post-quantum key
(`age1pq1...`) by default, which older versions of age can't use.

```bash
age-keygen -o ~/fairshare-backup-key.txt
age-keygen -y ~/fairshare-backup-key.txt | gh secret set BACKUP_PUBLIC_KEY --env backup
```

Save the content of `~/fairshare-backup-key.txt` in your password manager, and a second copy somewhere
else. **Without it no backup can be opened, by anyone.** Then delete the file.

These go straight to GitHub, without being shown:

```bash
printf %s "$API_APP" | gh secret set FLY_API_APP --env production
printf %s "$KEYCLOAK_APP" | gh secret set FLY_KEYCLOAK_APP --env production
fly tokens create deploy --app "$API_APP" --name github | gh secret set FLY_API_TOKEN --env production
fly tokens create deploy --app "$KEYCLOAK_APP" --name github | gh secret set FLY_KEYCLOAK_TOKEN --env production

base64 < "$DB_CA_FILE" | tr -d '\n' | gh secret set DB_CA --env backup
printf %s "$DB_HOST" | gh secret set DB_HOST --env backup
printf %s "$DB_PORT" | gh secret set DB_PORT --env backup
printf %s "$API_DB" | gh secret set API_DB_NAME --env backup
printf %s "$KEYCLOAK_DB" | gh secret set KEYCLOAK_DB_NAME --env backup
printf %s "$R2_ENDPOINT" | gh secret set R2_ENDPOINT --env backup
printf %s "$BACKUP_BUCKET" | gh secret set BACKUP_BUCKET --env backup
```

Each of these asks for its value:

```bash
gh secret set API_DB_PASSWORD --env backup
gh secret set KEYCLOAK_DB_PASSWORD --env backup
gh secret set BACKUP_ACCESS_KEY --env backup
gh secret set BACKUP_SECRET_KEY --env backup
```

**Check:** the first command shows 4 names, the second 12, and the third none of them:

```bash
gh secret list --env production
gh secret list --env backup
gh secret list
```

### 8. The first release

```bash
gh variable set HOSTING_ENABLED --body true
```

From now on the nightly backup runs, and a merge into `main` goes online. Make the first
[release](#releases). Keycloak's first start creates its tables, so give it some minutes.

**Check:** the runs **CI** and **Deploy** on `main` are green. Then:

```bash
curl -fsS https://fairshare-api.palmcircuit.com/actuator/health/readiness
curl -fsS https://fairshare-auth.palmcircuit.com/realms/fairshare/.well-known/openid-configuration | jq .issuer
```

The first answers `{"status":"UP"}`, and the second
`"https://fairshare-auth.palmcircuit.com/realms/fairshare"`. If not, look at `fly logs --app "$API_APP"`
or `fly logs --app "$KEYCLOAK_APP"`.

### 9. Keycloak's admin

The first admin, from step 6, is only for this step.

1. Sign in with it at <https://fairshare-auth.palmcircuit.com/admin/master/console/>. Stay in the realm
   `master`.
2. **Users** > **Add user**: choose a user name that isn't `admin`, and create it.
3. **Credentials** > **Set password**: a long one from your password manager, with **Temporary** off.
4. **Role mapping** > **Assign role** > **Realm roles**: assign `admin`.
5. **Details** > **Required user actions**: choose **Configure OTP**, and save.
6. Sign out, and sign in with the new account. Keycloak now shows a code to scan with an authenticator app.
   Sign out and in once more: it must ask for a code.
7. As the new account, open **Users** in the realm `master` and delete the first admin.
8. Remove its password from Fly. This restarts Keycloak:

```bash
fly secrets unset KC_BOOTSTRAP_ADMIN_USERNAME KC_BOOTSTRAP_ADMIN_PASSWORD --app "$KEYCLOAK_APP"
```

**Check:** the first admin can't sign in any more, and the only user in `master` is yours, with a one-time password
under **Credentials**.

If you ever lose the second factor, follow
[Keycloak's guide for a lost admin account](https://www.keycloak.org/server/bootstrap-admin-recovery).

### 10. Try it

1. **Emails.** In the admin console, open the realm `fairshare` > **Realm settings** > **Email** >
   **Test connection**. Your own admin account needs an email address for this.
2. **The whole way.** In the web app, sign up with a real address, confirm it, sign in, and add an expense
   with a photo. Try one address at Gmail and one at Outlook, and look in the spam folder.
3. **The visitor's address.** After that, compare your own address with the one the API saved. They must
   be the same; an address that starts with `172.` means that Fly's proxy isn't recognized.

```bash
curl -s https://api.ipify.org; echo
psql "$(db "$API_DB" "$API_DB")" \
  -c 'SELECT ip_address, created_at FROM audit_logs WHERE ip_address IS NOT NULL ORDER BY created_at DESC LIMIT 3'
```

4. **A made-up address.** This sends 600 requests that each claim another address. Some must answer `429`,
   because the API still sees one visitor. If all answer `401`, it believes them: set `HOSTING_ENABLED`
   to `false` and look into it first.

```bash
seq 600 | xargs -P 30 -I{} curl -s -o /dev/null -w '%{http_code}\n' \
  -H 'X-Forwarded-For: 203.0.113.{}' -H 'Fly-Client-IP: 203.0.113.{}' \
  https://fairshare-api.palmcircuit.com/api/v1/users/me | sort | uniq -c
```

### 11. The first backup

```bash
gh workflow run Backup
gh run watch "$(gh run list --workflow Backup --limit 1 --json databaseId --jq '.[0].databaseId')" --exit-status
```

**Check:** `aws --profile r2-backups --endpoint-url "$R2_ENDPOINT" s3 ls --recursive "s3://$BACKUP_BUCKET"`
shows two files. Then [restore](#restoring-a-backup) one, up to its check: a backup counts only once it has
been restored.

## Secrets

| Name                          | Where                | Where you get it                                 |
|-------------------------------|----------------------|--------------------------------------------------|
| `DB_CA`                       | Fly API              | Aiven: Overview > CA certificate, in base64      |
| `DB_HOST`                     | Fly API              | Aiven: Overview                                  |
| `DB_PORT`                     | Fly API              | Aiven: Overview                                  |
| `DB_USERNAME`                 | Fly API              | You chose it: `~/.fairshare-hosting`             |
| `DB_PASSWORD`                 | Fly API              | You made it in step 2                            |
| `AWS_S3_ENDPOINT`             | Fly API              | Cloudflare: R2 > Manage API tokens               |
| `S3_BUCKET`                   | Fly API              | You chose it: `~/.fairshare-hosting`             |
| `S3_ACCESS_KEY`               | Fly API              | The R2 token for the photos                      |
| `S3_SECRET_KEY`               | Fly API              | The R2 token for the photos                      |
| `MAIL_PASSWORD`               | Fly API              | Resend: the API key for the API                  |
| `EMAIL_UNSUBSCRIBE_SECRET`    | Fly API              | `openssl rand -hex 32`                           |
| `DB_CA`                       | Fly Keycloak         | As above                                         |
| `KC_DB_URL_HOST`              | Fly Keycloak         | Aiven: Overview                                  |
| `KC_DB_URL_PORT`              | Fly Keycloak         | Aiven: Overview                                  |
| `KC_DB_URL_DATABASE`          | Fly Keycloak         | You chose it: `~/.fairshare-hosting`             |
| `KC_DB_USERNAME`              | Fly Keycloak         | You chose it: `~/.fairshare-hosting`             |
| `KC_DB_PASSWORD`              | Fly Keycloak         | You made it in step 2                            |
| `SMTP_PASSWORD`               | Fly Keycloak         | Resend: the API key for Keycloak                 |
| `KC_BOOTSTRAP_ADMIN_USERNAME` | Fly Keycloak         | You choose it; removed after the setup           |
| `KC_BOOTSTRAP_ADMIN_PASSWORD` | Fly Keycloak         | `openssl rand -hex 32`; removed after the setup  |
| `FLY_API_APP`                 | GitHub, `production` | You chose it: `~/.fairshare-hosting`             |
| `FLY_KEYCLOAK_APP`            | GitHub, `production` | You chose it: `~/.fairshare-hosting`             |
| `FLY_API_TOKEN`               | GitHub, `production` | `fly tokens create deploy --app "$API_APP"`      |
| `FLY_KEYCLOAK_TOKEN`          | GitHub, `production` | `fly tokens create deploy --app "$KEYCLOAK_APP"` |
| `DB_CA`                       | GitHub, `backup`     | As above                                         |
| `DB_HOST`                     | GitHub, `backup`     | Aiven: Overview                                  |
| `DB_PORT`                     | GitHub, `backup`     | Aiven: Overview                                  |
| `API_DB_NAME`                 | GitHub, `backup`     | You chose it: `~/.fairshare-hosting`             |
| `KEYCLOAK_DB_NAME`            | GitHub, `backup`     | You chose it: `~/.fairshare-hosting`             |
| `API_DB_PASSWORD`             | GitHub, `backup`     | The same as `DB_PASSWORD` at Fly                 |
| `KEYCLOAK_DB_PASSWORD`        | GitHub, `backup`     | The same as `KC_DB_PASSWORD` at Fly              |
| `R2_ENDPOINT`                 | GitHub, `backup`     | The same as `AWS_S3_ENDPOINT` at Fly             |
| `BACKUP_BUCKET`               | GitHub, `backup`     | You chose it: `~/.fairshare-hosting`             |
| `BACKUP_ACCESS_KEY`           | GitHub, `backup`     | The R2 token that writes the backups             |
| `BACKUP_SECRET_KEY`           | GitHub, `backup`     | The R2 token that writes the backups             |
| `BACKUP_PUBLIC_KEY`           | GitHub, `backup`     | `age-keygen -y`, from your backup key            |

GitHub also has the variable `HOSTING_ENABLED`, which isn't secret. The private half of the backup key is only in
your password manager.

To change a secret later, use the same command as in the setup: `fly secrets import` restarts the app with
the new value. `SMTP_PASSWORD` is different: Keycloak only reads it when it creates the realm, so also
change it in the admin console, under **Realm settings** > **Email**.

## Releases

A release is a pull request from `develop` into `main`:

```bash
gh pr create --base main --head develop --title "Release $(date +%F)" --body "What changed for testers"
gh pr checks --watch develop
gh pr merge develop --merge
```

Always merge it with a merge commit (`--merge`), never squashed or rebased. Otherwise the branches no longer
share their history, and the next release shows old changes again.

After the merge, CI runs for that commit on `main`. Once all of it has passed, the workflow **Deploy** compares the
commit with the version that is online, and deploys the API, Keycloak, both or neither. Documents and tests need no deploy.
Each app is away for a minute or two while its machine is replaced. If the new version doesn't answer
afterwards, the one before comes back, and the run fails.
If only CI failed and passes when you run it again, run **Deploy** again too.

**Check:** `gh run list --branch main --workflow Deploy --limit 1` says success, and
`fly releases --app "$API_APP" --image` shows an image named after the commit.

**When the web app changed too, release the API first.** Wait until its deploy is green, then release the
web app. The other way round, the new web app would call things that the API doesn't have yet.

## An urgent fix

Only `develop` may be merged into `main`, so an urgent fix takes the same way, and is released at once:

```bash
git fetch origin
git switch -c bugfix/short-name origin/develop
# make the fix and commit it
git push -u origin bugfix/short-name
gh pr create --base develop --title "fix: what it fixes" --body "Why it can't wait"
gh pr checks --watch
gh pr merge --merge
```

Then make a [release](#releases). It puts everything online that is on `develop`. If something there isn't ready,
revert its pull request on `develop` first. Until the fix is ready, you can
[go back to an older version](#going-back-to-an-older-version).

## Going back to an older version

A deploy that doesn't work goes back by itself. To go back later by hand, find the image to return to:

```bash
fly releases --app "$API_APP" --image
```

The name after `commit-` is the commit. Use that commit's settings with its image:

```bash
COMMIT=the-commit
git fetch origin
git show "$COMMIT:hosting/api.fly.toml" > /tmp/api.fly.toml
fly deploy --app "$API_APP" --config /tmp/api.fly.toml --ha=false \
  --image "registry.fly.io/$API_APP:commit-$COMMIT"
```

For Keycloak use `$KEYCLOAK_APP` and `keycloak.fly.toml`.

- **The next release puts the newest version online again.** Fix or revert the problem before it.
- **The database stays as it is.** The older API works with tables that a newer one added to. If the newer
  one removed or renamed something, restore a backup or fix it with a new version instead.
- **Going back across a Keycloak upgrade doesn't work**, because Keycloak changes its tables. Restore its
  database from before the upgrade.
- Fly may remove images that haven't been used for a long time. Then revert the change on `main` instead.

## Restoring a backup

Every night at 01:40 UTC encrypted copies of both databases go to R2, where they are kept for
14 days. A restore goes into a new, empty database, so nothing is lost if it goes wrong.

Restoring needs age 1.3.0 or newer (`age --version`): older versions can't open a copy made for a
post-quantum key.

Run `source ~/.fairshare-hosting`. Then put the backup key from your password manager into a file. First make the
file, which only you can read, and open it:

```bash
touch ~/fairshare-backup-key.txt && chmod 600 ~/fairshare-backup-key.txt && open -e ~/fairshare-backup-key.txt
```

Copy the key only now, because copying the command replaces what is on the clipboard. Paste it into the editor and
save. Never make the key part of a command: the shell keeps those in its history.

**Check:** `grep -c '^AGE-SECRET-KEY-' ~/fairshare-backup-key.txt` says `1`. It doesn't show the key.

The commands below use the profile `r2-backups` from [step 3](#3-the-buckets), whose token can only read the copies.

1. Choose the database, look at its copies, and download one:

```bash
FOLDER=api NAME="$API_DB"   # or: FOLDER=keycloak NAME="$KEYCLOAK_DB"
aws --profile r2-backups --endpoint-url "$R2_ENDPOINT" s3 ls "s3://$BACKUP_BUCKET/$FOLDER/"
aws --profile r2-backups --endpoint-url "$R2_ENDPOINT" s3 cp "s3://$BACKUP_BUCKET/$FOLDER/THE-FILE" ~/copy.dump.age
```

2. Restore it into a new database. `psql` asks for the password of the admin user, and `pg_restore` for the one of the
   app's user:

```bash
psql "$(db "$DB_ADMIN" "$DB_FIRST")" -c "CREATE DATABASE ${NAME}_restored OWNER $NAME"
age --decrypt -i ~/fairshare-backup-key.txt ~/copy.dump.age \
  | pg_restore --no-owner --no-privileges --exit-on-error --single-transaction \
    --dbname "$(db "$NAME" "${NAME}_restored")"
```

   `pg_restore` must be version 19 or newer, because that made the copy.

3. **Check** the data before using it, for example the newest entries:

```bash
psql "$(db "$NAME" "${NAME}_restored")"
```

   For the API, `SELECT count(*), max(timestamp) FROM audit_logs;` says how far the copy goes. If this was only a
   test, stop here: `psql "$(db "$DB_ADMIN" "$DB_FIRST")" -c "DROP DATABASE ${NAME}_restored"`, and delete both files.

4. Put it in place of the one in use. What was saved after the copy is no longer in the app. The old database is
   kept as `..._before_restore`:

```bash
psql "$(db "$DB_ADMIN" "$DB_FIRST")" -v ON_ERROR_STOP=1 -v database="$NAME" -f hosting/use-restored-database.sql
fly apps restart "$API_APP"   # or "$KEYCLOAK_APP"
```

   If it says that the database is being accessed by other users, someone else has it open, such as a `psql` of
   yours. Close that and run the same command again; until then the app can't reach its database.

5. **Check** the app. Then drop the old database, because it takes up space, and delete the files:

```bash
psql "$(db "$DB_ADMIN" "$DB_FIRST")" -c "DROP DATABASE ${NAME}_before_restore"
rm ~/copy.dump.age ~/fairshare-backup-key.txt
```

The API knows people by their Keycloak account. After restoring only one of the two databases, someone who signed
up since the copy can be missing in one of them.

## Changing the realm

`keycloak-theme/production/fairshare-realm.json` creates the realm `fairshare` at Keycloak's very first start.
**An import never changes a realm that exists.** Changing the file and releasing it does nothing to the realm that
is online.

So make each change in both places: in the admin console, and in the realm files, which a test keeps the same as
the local realm. Otherwise a new setup would bring back the old settings.

### Letting people change their email

A realm made from the current file has this already. In one that is older, do this once, after the release that has
the page **Change your email**. In the admin console, choose the realm `fairshare`, then:

1. **Realm settings** → **Login**: check that **Verify email** is **On**. Without it, a new email would count before
   it is confirmed.
2. **Realm settings** → **Tokens**, under **Action tokens**. The console has no field for this link alone, so it gets
   the general lifetime, and the other links keep their own:
   - **Email Verification**: check that it says `1` **Days**.
   - **Forgot password**: check that it says `1` **Hours**.
   - **IdP account email verification**: if it is empty, enter `30` and choose **Minutes**.
   - **User-Initiated Action Lifespan**: enter `1` and choose **Days**.
   - Press **Save**.
3. **Authentication** → **Required actions**: in the row **Update Email**, turn **Enabled** on. Leave **Set as default
   action** off, or every new account would have to change its email.

**Check:** in the app, choose to change your email and enter another address of yours. The email says that the link
works for 1 day. After opening it, you sign in with the new address.

### Letting people delete their sign-in

Deleting an account in the app deletes it in the API. The app then sends the person to Keycloak, to delete their
sign-in with its email and password. A realm made from the current file allows this already. In one that is older, do
this once, after the release that has the page **Delete your sign-in**, and before the web app uses it. In the admin
console, choose the realm `fairshare`, then:

1. **Realm settings** → **User registration** → **Default roles**: press **Assign role**, choose **Client roles**, tick
   `delete-account` of the client `account`, and press **Assign**. Everyone has the default roles, also people who signed
   up before.
2. **Authentication** → **Required actions**: in the row **Delete Account**, turn **Enabled** on. Leave **Set as default
   action** off, or every new account would be asked to delete itself.

**Check:** with a test account, delete the account in the app. Keycloak asks for the password again, then shows
**Delete your sign-in**. After that, signing in with it no longer works, and its email can sign up again.

### Signing in with Google

Do this after the release that has the page **You already have an account**. Nobody sees anything of it before step 8.

At Google, in the [Google Cloud console](https://console.cloud.google.com):

1. Create a project, open **Google Auth Platform**, press **Get started** and choose the audience **External**.
2. **Branding**: enter the web app's address as the home page, its `/privacy` and `/terms`, and your domain under
   **Authorized domains**.
3. **Data Access**: add only `openid`, `userinfo.email` and `userinfo.profile`.
4. **Clients** → **Create client**: choose **Web application**. The redirect URI is Keycloak's address followed by
   `/realms/fairshare/broker/google/endpoint`. Google shows the secret only once: keep it in your password manager.
5. **Audience**: press **Publish app**. Until then, people see a warning.

In Keycloak's admin console, realm `fairshare`. A realm made from the current file has steps 6 and 7 already:

6. **Clients** → `fairshare-api` → **Client scopes** → `fairshare-api-dedicated` → **Add mapper** → **By
   configuration** → **User Session Note**. Enter the name `how they signed in`, and `identity_provider` both as
   **User Session Note** and as **Token Claim Name**. Leave **Add to access token** on, and press **Save**.
7. **Authentication** → `first broker login`: in the row **Confirm link existing account**, choose **Disabled**. The
   page that asks for the password says the same.
8. **Identity providers** → **Google**. Leave the alias `google`, enter the client ID and the secret, enter
   `select_account` as **Prompt**, and press **Add**. Without the prompt, Google may refuse when someone creates an
   account or confirms that it's them.
9. In the settings that open now, under **Advanced settings**, turn **Trust Email** on and press **Save**. With it off,
   people from Google have to confirm their email first.

**Check:** sign in with a Google account that is new to the app, and with one whose email has an account already: it asks
for that account's password once. Then start to delete the new account, and confirm with Google.

To switch it off, turn **Enabled** off in the provider's settings. People who only have Google can then choose a
password with **Forgot your password?**

## Limits on sign-ups

Keycloak limits how many accounts are created from one network in an hour and by everyone in a day, and how many password
links are asked for from one network in an hour. The numbers are in `hosting/keycloak.fly.toml`, and a change goes online
with the next release. `0` means no limit. Choose the one for a day so that its emails fit what the email service allows.

Keycloak counts in memory, so a restart starts over. The day is a day in UTC. These limits need no change to the realm.

## Moving to another domain

1. At Resend, add and verify the new domain. The API keys from step 4 may be limited to the old one.
2. Add certificates and DNS records for the new names, as in [step 5](#5-the-apps-and-their-addresses). Leave the old
   ones in place.
3. In the admin console, realm `fairshare`:
   - **Clients** > `fairshare-api`: add the new address of the web app to the redirect URIs and web origins, and
     change the home URL.
   - **Realm settings** > **Email**: change the sender.
4. Change the addresses in `hosting/api.fly.toml` and `hosting/keycloak.fly.toml`, and in `HostedRealmTest`, which has
   the web app's address. The realm file takes them from there. Then make a release.
5. Change the address of the API and of Keycloak in the web app, and release it.
6. **Check** as in [step 10](#10-try-it). Everyone has to sign in again, and links in old emails lead to the old names.
7. Later, remove the old addresses from the client in Keycloak, at Cloudflare, and with
   `fly certs remove OLD-NAME --app ...`.

## Looking after it

- **Memory:** `fly ssh console --app "$API_APP" -C "cat /proc/meminfo"`; `MemAvailable` should stay above about
  100 MB. The same for `$KEYCLOAK_APP`.
- **Connections:** the API and Keycloak each stay within the limit in their Fly file. Together they must leave
  some of what the database allows for the backup and for you:

```bash
psql "$(db "$DB_ADMIN" "$DB_FIRST")" -c 'SELECT usename, count(*) FROM pg_stat_activity GROUP BY usename'
```

- **A failed backup** fails its run. The public log only names the step; to see the messages, run `hosting/backup.sh`
  on your computer with the same settings and `SHOW_ERRORS=true`. For a deploy, use `fly logs` and `fly releases`.
- **Emails about failures:** GitHub emails the person who last changed the schedule in
  `.github/workflows/backup.yml`. Check that email is on for Actions in your
  [notification settings](https://github.com/settings/notifications).
- **After 60 days without activity in the repository, GitHub turns scheduled workflows off**, and with them the
  backup. It sends an email first. Turn it on again with `gh workflow enable Backup`.
- **A newer Postgres at Aiven** than version 19 needs a newer image in `hosting/backup.sh`. Until then the backup
  fails.
- **Aiven changes its CA certificate** from time to time, and says so beforehand. Set `DB_CA` again in all three
  places, as in steps 6 and 7.
- **To pause deploys and backups:** `gh variable set HOSTING_ENABLED --body false`. What is online stays online.
