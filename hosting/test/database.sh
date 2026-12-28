# shellcheck shell=bash
# Sourced by the checks in this folder: a throwaway Postgres that, like the hosted one, only accepts encrypted
# connections, has its own certificate authority and an admin user who isn't a superuser.
# Everything is named after this run, and removed when the script ends.

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
run="fairshare-check-$$"
work="$(mktemp -d)"
password="$(openssl rand -hex 16)"
started=()

clean_up() {
  if [ "${#started[@]}" -gt 0 ]; then docker rm -fv "${started[@]}" > /dev/null 2>&1 || true; fi
  docker network rm "$run" > /dev/null 2>&1 || true
  rm -rf "$work"
}
trap clean_up EXIT

fail() {
  echo "FAILED: $*" >&2
  if [ -n "${app:-}" ]; then docker logs --tail 40 "$run-$app" >&2 || true; fi
  exit 1
}

# start NAME DOCKER-ARGUMENTS...: a container on this run's network
start() {
  local name="$run-$1"
  shift
  started+=("$name")
  docker run -d --name "$name" --network "$run" "$@" > /dev/null
}

psql_admin() {
  docker exec -i -e PGPASSWORD="$password" -e PGSSLMODE=verify-full -e PGSSLROOTCERT=/certs/ca.pem "$run-db" \
    psql -qtAX -v ON_ERROR_STOP=1 -h db -U hostadmin "$@"
}

start_database() {
  # Addresses in 172.16.0.0/12, where Fly's proxy connects from
  docker network create --subnet "172.${NETWORK:-29}.250.0/24" "$run" > /dev/null

  (
    cd "$work" || exit
    openssl req -x509 -newkey rsa:2048 -nodes -days 2 -subj "/CN=Check CA" -keyout ca.key -out ca.pem
    openssl req -newkey rsa:2048 -nodes -subj "/CN=db" -keyout server.key -out server.csr
    printf 'subjectAltName=DNS:db' > san
    openssl x509 -req -in server.csr -CA ca.pem -CAkey ca.key -CAcreateserial -days 2 -extfile san -out server.pem
  ) > /dev/null 2>&1
  chmod 755 "$work"
  chmod 644 "$work"/*
  printf 'local all all trust\nhostssl all all all scram-sha-256\n' > "$work/pg_hba.conf"

  # `elsewhere` is the same server under a name its certificate doesn't have
  start db --network-alias db --network-alias elsewhere -v "$work:/certs:ro" \
    -e POSTGRES_PASSWORD="$password" --entrypoint sh "${POSTGRES_IMAGE:-postgres:17-alpine}" -c '
      cp /certs/server.key /tmp/server.key && chown postgres /tmp/server.key && chmod 600 /tmp/server.key
      exec docker-entrypoint.sh postgres -c ssl=on -c ssl_cert_file=/certs/server.pem \
        -c ssl_key_file=/tmp/server.key -c hba_file=/certs/pg_hba.conf'
  for _ in $(seq 60); do
    # Over the network: the server that runs during setup only listens on its socket
    if docker exec "$run-db" pg_isready -q -h db; then break; fi
    sleep 0.5
  done
  docker exec "$run-db" psql -qU postgres -c "CREATE ROLE hostadmin LOGIN CREATEDB CREATEROLE PASSWORD '$password'"
  psql_admin -d postgres -v api=check_api -v keycloak=check_keycloak -f - < "$here/../create-databases.sql"
  psql_admin -d postgres -c "ALTER ROLE check_api PASSWORD '$password'" \
    -c "ALTER ROLE check_keycloak PASSWORD '$password'"
}

connections() {
  docker exec "$run-db" psql -qtAX -U postgres -c "SELECT count(*) FROM pg_stat_activity WHERE usename = '$1'"
}
