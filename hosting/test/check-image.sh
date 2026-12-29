#!/usr/bin/env bash
# Starts a hosted image the way Fly does, with the settings and the memory from its Fly file, against a
# throwaway Postgres, and checks what the hosting relies on. Needs Docker, curl, jq, openssl and Python 3.11+.
#   hosting/test/check-image.sh api|keycloak IMAGE
set -euo pipefail

app="${1:?api or keycloak}"
image="${2:?the image to check}"
source "$(dirname "$0")/database.sh"

# The [env] part of the Fly file
settings="$work/settings"
python3 -c '
import sys, tomllib
for name, value in tomllib.load(open(sys.argv[1], "rb"))["env"].items(): print(f"{name}={value}")
' "$here/../$app.fly.toml" > "$settings"
memory="$(sed -n 's/^ *memory = "\(.*\)b"$/\1/p' "$here/../$app.fly.toml")"
setting() { sed -n "s/^$1=//p" "$settings"; }

start_database

run_app() { # NAME DATABASE-HOST DOCKER-ARGUMENTS...
  local name="$1" host="$2"
  shift 2
  start "$name" --memory "$memory" --memory-swap "$memory" --env-file "$settings" \
    -v "$work/ca.pem:/etc/fairshare/db-ca.pem:ro" \
    -e DB_HOST="$host" -e DB_PORT=5432 -e DB_USERNAME=check_api -e DB_PASSWORD="$password" \
    -e KC_DB_URL_HOST="$host" -e KC_DB_URL_PORT=5432 -e KC_DB_PASSWORD="$password" \
    -e KC_DB_URL_DATABASE=check_keycloak -e KC_DB_USERNAME=check_keycloak "$@" "$image"
}
# The address of a container's port on this computer
address() { echo "http://$(docker port "$run-$1" "$2" | head -n 1)"; }
wait_for() { # NAME URL
  for _ in $(seq 180); do
    if curl -fsS -o /dev/null "$2" 2> /dev/null; then return; fi
    [ "$(docker inspect -f '{{.State.Running}}' "$run-$1")" = true ] || fail "$1 stopped"
    sleep 1
  done
  fail "$1 isn't ready"
}
status() { curl -s -o /dev/null -w '%{http_code}' "$@"; }
refuses_other_host() { # What the log must say
  for _ in $(seq 90); do
    if grep -qiE "$1" <<< "$(docker logs "$run-elsewhere" 2>&1)"; then return; fi
    sleep 1
  done
  fail "it connected to a database whose certificate is for another host"
}
memory_used() { docker stats --no-stream --format '{{.MemUsage}}' "$run-$app"; }

if [ "$app" = api ]; then
  secrets=(-e AWS_S3_ENDPOINT=https://photos.invalid -e S3_BUCKET=photos -e S3_ACCESS_KEY=check -e S3_SECRET_KEY=check
    -e MAIL_PASSWORD=check -e EMAIL_UNSUBSCRIBE_SECRET="$password$password")
  run_app api db "${secrets[@]}" -e RATE_LIMIT_IP_PER_MINUTE=60 -p 127.0.0.1::8186
  run_app elsewhere elsewhere "${secrets[@]}"
  url="$(address api 8186)"
  wait_for api "$url/actuator/health/readiness"
  echo "ok: it starts, without Keycloak, and has created its tables"

  refuses_other_host 'hostname.*(could not be|not) verified'
  echo "ok: it refuses a database whose certificate is for another host"

  # 60 requests a minute for each address: made-up addresses must share the count, real ones must not
  limited=0
  for i in $(seq 70); do
    code="$(status -H "X-Forwarded-For: 203.0.113.$i" -H 'Fly-Client-IP: 198.51.100.1' "$url/api/v1/users/me")"
    if [ "$code" = 429 ]; then limited=$((limited + 1)); fi
  done
  [ "$limited" -ge 5 ] || fail "a made-up X-Forwarded-For was believed ($limited of 70 requests limited)"
  [ "$(status -H 'Fly-Client-IP: 198.51.100.2' "$url/api/v1/users/me")" = 401 ] || fail "visitors share one address"
  echo "ok: the visitor's address comes from Fly-Client-IP, and a made-up X-Forwarded-For is ignored"

  seq 200 | xargs -P 40 -I{} curl -s -o /dev/null -H 'Fly-Client-IP: 198.51.100.{}' "$url/actuator/health"
  used="$(connections check_api)"
  [ "$used" -ge 1 ] && [ "$used" -le 8 ] || fail "$used database connections"
  encrypted="$(docker exec "$run-db" psql -qtAX -U postgres \
    -c "SELECT bool_and(ssl) FROM pg_stat_ssl JOIN pg_stat_activity USING (pid) WHERE usename = 'check_api'")"
  [ "$encrypted" = t ] || fail "a connection isn't encrypted"
  echo "ok: $used encrypted database connections; memory $(memory_used)"
  exit
fi

admin_password="$(openssl rand -hex 16)"
secrets=(-e SMTP_PASSWORD="$password" -e KC_BOOTSTRAP_ADMIN_USERNAME=setup
  -e KC_BOOTSTRAP_ADMIN_PASSWORD="$admin_password")
run_app keycloak db "${secrets[@]}" -e SIGN_UPS_PER_HOUR=3 -e SIGN_UPS_PER_DAY=18 -e PASSWORD_LINKS_PER_HOUR=3 \
  -e SIGN_IN_DELETION_MAX_AGE_SECONDS=15 -p 127.0.0.1::8080 -p 127.0.0.1::9000 -p 127.0.0.1::8081
run_app elsewhere elsewhere "${secrets[@]}"
wait_for keycloak "$(address keycloak 9000)/health/ready"
url="$(address keycloak 8080)"
https=(-H 'X-Forwarded-Proto: https')
echo "ok: it starts and has created its tables"

refuses_other_host 'hostname.*(could not be|not) verified'
echo "ok: it refuses a database whose certificate is for another host"

issuer="$(curl -fsS "${https[@]}" "$url/realms/fairshare/.well-known/openid-configuration" | jq -r .issuer)"
[ "$issuer" = "$(setting KC_HOSTNAME)/realms/fairshare" ] || fail "the issuer is $issuer"
app_url="$(setting FRONTEND_URL)"
sign_in() { echo "$url/realms/fairshare/protocol/openid-connect/auth?client_id=fairshare-api&response_type=code&scope=openid&code_challenge_method=S256&code_challenge=E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM&redirect_uri=$1"; }
page="$(curl -fsS "${https[@]}" "$(sign_in "$app_url/")")"
[[ "$page" = */login/fairshare/* ]] || fail "no FairShare sign-in page"
[ "$(status "${https[@]}" "$(sign_in http://localhost:3000/)")" = 400 ] || fail "it sends people to localhost"
grant="$(curl -s "${https[@]}" -d grant_type=password -d client_id=fairshare-api -d username=a -d password=b \
  "$url/realms/fairshare/protocol/openid-connect/token" | jq -r .error)"
[ "$grant" = unauthorized_client ] || fail "the password grant answers $grant"
echo "ok: sign-in shows the FairShare theme and returns only to $app_url"

admin() { # PATH CURL-ARGUMENTS...
  local path="$1" token
  shift
  token="$(curl -fsS "${https[@]}" -d grant_type=password -d client_id=admin-cli -d username=setup \
    -d password="$admin_password" "$url/realms/master/protocol/openid-connect/token" | jq -r .access_token)"
  curl -fsS "${https[@]}" -H "Authorization: Bearer $token" "$url/admin/realms/$path" "$@"
}
realm="$(admin fairshare)"
expected="$(setting SMTP_HOST) $(setting EMAIL_FROM_ADDRESS)"
[ "$(jq -r '.smtpServer | "\(.host) \(.from)"' <<< "$realm")" = "$expected" ] || fail "the email settings are wrong"
# The admin API hides the password, so it is read where Keycloak keeps it
stored="$(docker exec "$run-db" psql -qtAX -U postgres -d check_keycloak \
  -c "SELECT value FROM realm_smtp_config WHERE name = 'password'")"
[ "$stored" = "$password" ] || fail "no SMTP password"
[ "$(admin fairshare/users/count)" = 0 ] || fail "the realm has users"
[ "$(jq -r .sslRequired <<< "$realm")" = all ] || fail "the realm doesn't require HTTPS"
echo "ok: the realm has its email settings from the environment, requires HTTPS and has no users"

seq 200 | xargs -P 40 -I{} curl -s -o /dev/null "${https[@]}" "$(sign_in "$app_url/")"
used="$(connections check_keycloak)"
[ "$used" -ge 1 ] && [ "$used" -le 6 ] || fail "$used database connections"
echo "ok: $used database connections; memory $(memory_used)"

admin fairshare -X PUT -H 'Content-Type: application/json' -d '{"displayName": "Changed by hand"}'
docker restart "$run-keycloak" > /dev/null
wait_for keycloak "$(address keycloak 9000)/health/ready"
url="$(address keycloak 8080)"
[ "$(admin fairshare | jq -r .displayName)" = "Changed by hand" ] || fail "a restart imported the realm again"
echo "ok: a restart keeps the realm as it is"

# From here on its emails go to a mailbox that belongs to this run
start mail -p 127.0.0.1::8025 axllent/mailpit:v1.35.1
admin fairshare -X PUT -H 'Content-Type: application/json' \
  -d "{\"smtpServer\": {\"host\": \"$run-mail\", \"port\": \"1025\", \"from\": \"check@example.com\"}}"
# Passes connections on from inside Keycloak's container, so that they don't come from where the proxy is
started+=("$run-direct")
docker run -d --name "$run-direct" --network "container:$run-keycloak" --entrypoint nc \
  "${POSTGRES_IMAGE:-postgres:17-alpine}" -lk -p 8081 -e nc 127.0.0.1 8080 > /dev/null
KEYCLOAK_URL="$url" DIRECT_URL="$(address keycloak 8081)" MAIL_URL="$(address mail 8025)" \
  VISITOR_ADDRESS_HEADER="$(setting VISITOR_ADDRESS_HEADER)" REALM=fairshare APP_URL="$app_url" \
  ADMIN=setup ADMIN_PASSWORD="$admin_password" python3 "$here/sign_ups.py"
