#!/usr/bin/env bash
# Saves both databases to R2, encrypted, and removes copies older than 14 days.
# Each dump is encrypted with a public key while it is read, so an unencrypted one never touches the disk, and
# only the owner's private key opens it. Any failure ends the script with an error, before old copies are removed.
#
# On GitHub its log is public, so it only says what worked and what didn't. SHOW_ERRORS=true, on your own computer,
# also shows the messages of the programs it runs.
# Needs Docker, age, the AWS CLI and jq. The settings are in .github/workflows/backup.yml.
set -euo pipefail

: "${DB_HOST:?}" "${DB_PORT:?}" "${DB_CA:?}" "${API_DB_NAME:?}" "${API_DB_PASSWORD:?}"
: "${KEYCLOAK_DB_NAME:?}" "${KEYCLOAK_DB_PASSWORD:?}" "${BACKUP_PUBLIC_KEY:?}" "${BACKUP_BUCKET:?}"
: "${R2_ENDPOINT:?}" "${AWS_ACCESS_KEY_ID:?}" "${AWS_SECRET_ACCESS_KEY:?}"
export AWS_DEFAULT_REGION=auto
# R2 doesn't know all of the checksums the AWS CLI adds by itself
export AWS_REQUEST_CHECKSUM_CALCULATION=when_required AWS_RESPONSE_CHECKSUM_VALIDATION=when_required

# pg_dump reads servers of its own version and older, so this one must not be older than the server
postgres_image="postgres:19-alpine@sha256:6b82e2d3451fb17269ec8993e3aaad8e02f8d729c8c207a0a3cb83a3e938b6b8"
days=14

work="$(mktemp -d)"
step="preparing"
finish() {
  local status=$?
  rm -rf "$work"
  if [ "$status" != 0 ]; then echo "::error::The backup failed while $step"; fi
}
trap finish EXIT
if [ "${SHOW_ERRORS:-}" != true ]; then exec 2> /dev/null; fi

chmod 755 "$work"
base64 -d <<< "$DB_CA" > "$work/ca.pem"

# A key that age can't use would otherwise look like a problem with the first database
step="checking the encryption key"
echo test | age --encrypt --recipient "$BACKUP_PUBLIC_KEY" > /dev/null

r2() { aws --endpoint-url "$R2_ENDPOINT" "$@"; }
time_name() { jq -rn --argjson ago "$1" 'now - $ago * 86400 | strftime("%Y-%m-%dT%H-%M-%SZ")'; }

now="$(time_name 0)"
save() { # FOLDER DATABASE PASSWORD; the user has the database's name
  local file="$work/$1.dump.age" key="$1/$now.dump.age" size stored
  step="reading the database of $1"
  # shellcheck disable=SC2086 # DOCKER_ARGUMENTS is a list
  PGPASSWORD="$3" docker run --rm ${DOCKER_ARGUMENTS:-} -v "$work/ca.pem:/ca.pem:ro" \
    -e PGPASSWORD -e PGHOST="$DB_HOST" -e PGPORT="$DB_PORT" -e PGUSER="$2" -e PGDATABASE="$2" \
    -e PGSSLMODE=verify-full -e PGSSLROOTCERT=/ca.pem -e PGCONNECT_TIMEOUT=30 \
    "$postgres_image" pg_dump --format=custom --no-owner --no-privileges \
    | age --encrypt --recipient "$BACKUP_PUBLIC_KEY" > "$file"

  step="storing the copy of $1"
  r2 s3 cp --only-show-errors "$file" "s3://$BACKUP_BUCKET/$key" > /dev/null
  size="$(wc -c < "$file" | tr -d ' ')"
  stored="$(r2 s3api head-object --bucket "$BACKUP_BUCKET" --key "$key" --query ContentLength --output text)"
  [ "$size" = "$stored" ]
  echo "Saved a copy of $1"
}

save api "$API_DB_NAME" "$API_DB_PASSWORD"
save keycloak "$KEYCLOAK_DB_NAME" "$KEYCLOAK_DB_PASSWORD"

# Names are times, so they sort by age
step="removing old copies"
oldest="$(time_name "$days")"
for folder in api keycloak; do
  r2 s3api list-objects-v2 --bucket "$BACKUP_BUCKET" --prefix "$folder/" --output json \
    | jq -r --arg oldest "$folder/$oldest" '.Contents[]?.Key | select(endswith(".dump.age") and . < $oldest)' \
    > "$work/old"
  while read -r key; do
    r2 s3 rm --only-show-errors "s3://$BACKUP_BUCKET/$key" > /dev/null
  done < "$work/old"
done
echo "Removed copies older than $days days"
