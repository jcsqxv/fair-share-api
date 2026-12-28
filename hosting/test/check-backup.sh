#!/usr/bin/env bash
# Runs the backup against a throwaway Postgres and a throwaway S3, restores it the way docs/HOSTING.md says, and
# compares. Needs Docker, age, the AWS CLI, jq and openssl.
set -euo pipefail
source "$(dirname "$0")/database.sh"
root="$here/../.."

start_database
start s3 -p 127.0.0.1::4566 -e SERVICES=s3 localstack/localstack:3
sql() { docker exec -i "$run-db" psql -qtAX -v ON_ERROR_STOP=1 -U postgres "$@"; }

# The API's real tables, and rows with text that is easy to break
find "$root/src/main/resources/db/migration" -name 'V*.sql' | sed 's/.*\/V\([0-9_.]*\)__.*/\1 &/' | sort -V | cut -d' ' -f2- \
  | while read -r migration; do
    echo 'BEGIN;'
    cat "$migration"
    printf '\n;COMMIT;\n'
  done > "$work/tables.sql"
sql -d check_api -c 'SET ROLE check_api' -f - < "$work/tables.sql" > /dev/null
for database in check_api check_keycloak; do
  sql -d "$database" -c "SET ROLE $database" -c "
    CREATE TABLE check_rows (id serial PRIMARY KEY, note text, amount numeric(12, 2), at timestamptz DEFAULT now());
    INSERT INTO check_rows (note, amount) SELECT 'Kɔfi''s \"₵\" ' || n, n / 100.0 FROM generate_series(1, 5000) n;"
done

age-keygen -o "$work/key.txt" 2> /dev/null
age-keygen -o "$work/other.txt" 2> /dev/null
export DB_HOST=db DB_PORT=5432 API_DB_NAME=check_api KEYCLOAK_DB_NAME=check_keycloak
export API_DB_PASSWORD="$password" KEYCLOAK_DB_PASSWORD="$password"
export AWS_ACCESS_KEY_ID=check AWS_SECRET_ACCESS_KEY=check BACKUP_BUCKET=backups DOCKER_ARGUMENTS="--network $run"
DB_CA="$(base64 < "$work/ca.pem")" BACKUP_PUBLIC_KEY="$(age-keygen -y "$work/key.txt")"
R2_ENDPOINT="http://$(docker port "$run-s3" 4566 | head -n 1)"
export DB_CA BACKUP_PUBLIC_KEY R2_ENDPOINT
s3() { AWS_DEFAULT_REGION=us-east-1 aws --endpoint-url "$R2_ENDPOINT" "$@"; }
for _ in $(seq 60); do
  if s3 s3 mb s3://backups > /dev/null 2>&1; then break; fi
  sleep 1
done
days_ago() { jq -rn --argjson ago "$1" 'now - $ago * 86400 | strftime("%Y-%m-%dT%H-%M-%SZ")'; }
old="api/$(days_ago 15).dump.age"
recent="api/$(days_ago 13).dump.age"
for key in "$old" "$recent"; do echo old | s3 s3 cp --quiet - "s3://backups/$key"; done
keys() { s3 s3api list-objects-v2 --bucket backups --query 'Contents[].Key' --output text | tr '\t' '\n'; }

if API_DB_PASSWORD=wrong "$here/../backup.sh" > "$work/log" 2>&1; then fail "a wrong password isn't an error"; fi
if DB_HOST=elsewhere "$here/../backup.sh" >> "$work/log" 2>&1; then fail "it accepts another host's certificate"; fi
grep -qx "$old" <<< "$(keys)" || fail "a failed backup removed an old copy"
[ "$(keys | wc -l)" -eq 2 ] || fail "a failed backup saved something"
echo "ok: a wrong password or certificate makes it fail, and removes nothing"

"$here/../backup.sh" >> "$work/log" 2>&1
if grep -qx "$old" <<< "$(keys)"; then fail "a copy of 15 days ago is still there"; fi
grep -qx "$recent" <<< "$(keys)" || fail "a copy of 13 days ago is gone"
# The log is public
if grep -E "check|elsewhere|172\.|backups|$password|[0-9]{3,}" "$work/log"; then fail "the log says too much"; fi
echo "ok: its log has no names, addresses or sizes"
echo "ok: it removes copies older than 14 days, and no others"

for database in check_api check_keycloak; do
  key="$(keys | grep "^${database#check_}/" | sort | tail -n 1)"
  s3 s3 cp --quiet "s3://backups/$key" "$work/copy.age"
  [ "$(head -c 21 "$work/copy.age")" = age-encryption.org/v1 ] || fail "$key isn't encrypted"
  if age --decrypt -i "$work/other.txt" "$work/copy.age" > /dev/null 2>&1; then fail "another key opens it"; fi

  # The restore as the guide has it: an empty database, then the copy, as the app's own user
  psql_admin -d postgres -c "CREATE DATABASE ${database}_restored OWNER $database"
  age --decrypt -i "$work/key.txt" "$work/copy.age" \
    | docker run --rm -i --network "$run" -v "$work/ca.pem:/ca.pem:ro" -e PGPASSWORD="$password" \
      -e PGSSLMODE=verify-full -e PGSSLROOTCERT=/ca.pem postgres:19-alpine \
      pg_restore --no-owner --no-privileges --exit-on-error --single-transaction \
      --host db --username "$database" --dbname "${database}_restored"
  for name in "$database" "${database}_restored"; do
    # Without the random key that pg_dump puts around its output. Postgres writes the casts and brackets of a
    # check constraint differently once it has been restored, though it means the same, so those are left out.
    docker exec "$run-db" pg_dump -U postgres "$name" | grep -vE '^\\(un)?restrict ' \
      | sed -E '/ CONSTRAINT .* CHECK /s/::(character varying|text)(\[\])?|[()]//g' > "$work/$name.sql"
  done
  diff "$work/$database.sql" "$work/${database}_restored.sql" || fail "$database came back different"
  echo "ok: $database is encrypted and comes back the same"

  # The app is still connected when the restored database takes its place
  docker exec -d "$run-db" psql -U "$database" -d "$database" -c "SELECT pg_sleep(60)"
  for _ in $(seq 20); do
    if [ "$(connections "$database")" = 1 ]; then break; fi
    sleep 0.2
  done
  psql_admin -d postgres -v database="$database" -f - < "$here/../use-restored-database.sql" > /dev/null
  [ "$(sql -d "$database" -c 'SELECT count(*) FROM check_rows')" = 5000 ] || fail "$database isn't in use again"
  sql -d "${database}_before_restore" -c 'SELECT 1' > /dev/null
  echo "ok: the restored $database takes the place of the old one, which is kept"
done
