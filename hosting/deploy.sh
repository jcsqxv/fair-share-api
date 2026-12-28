#!/usr/bin/env bash
# Puts the checked-out commit online at Fly, if the app changed since the version that runs now. Afterwards it
# checks the app's public address, and goes back to the version before if that doesn't answer.
#   FLY_APP=... FLY_API_TOKEN=... hosting/deploy.sh api|keycloak
# Images are tagged with their commit, so the running image says which version is online.
#
# On GitHub its log is public. What flyctl and the push to Fly say can hold names, machines and addresses, so it is
# left out; `fly logs` and `fly releases` show it on your own computer.
set -euo pipefail
cd "$(dirname "$0")/.."

app="${1:?api or keycloak}"
config="hosting/$app.fly.toml"
setting() { sed -n "s/^ *$1 = \"\(.*\)\"$/\1/p" "$config"; }
: "${FLY_APP:?}" "${FLY_API_TOKEN:?}"

# What each app is made of. Everything else, such as tests and documents, needs no deploy.
case "$app" in
  api)
    files=("$config" Dockerfile .dockerignore build.gradle.kts settings.gradle.kts gradle.properties gradlew gradle src/main)
    health="$(setting API_URL)/actuator/health/readiness"
    build=(.)
    ;;
  keycloak)
    files=("$config" keycloak-theme)
    health="$(setting KC_HOSTNAME)/realms/fairshare/.well-known/openid-configuration"
    build=(--target hosted keycloak-theme)
    ;;
  *)
    echo "Unknown app: $app" >&2
    exit 2
    ;;
esac

# healthy TRIES: whether the public address answers, 5 seconds between two tries
healthy() {
  local try
  for try in $(seq "$1"); do
    if curl -fsS --max-time 10 -o /dev/null "$health"; then return 0; fi
    if [ "$try" -lt "$1" ]; then sleep "${RETRY_SECONDS:-5}"; fi
  done
  return 1
}

deploy() { # IMAGE CONFIG
  flyctl deploy --app "$FLY_APP" --config "$2" --image "$1" --ha=false --yes > /dev/null 2>&1
}
stop() {
  echo "::error::$1"
  exit 1
}

commit="$(git rev-parse HEAD)"
machines="$(flyctl machine list --app "$FLY_APP" --json 2> /dev/null)" || stop "Fly doesn't say what runs now"
running_image="$(jq -r '.[0].config.image // ""' <<< "$machines")"
running_commit="$(jq -r '.[0].image_ref.tag // ""' <<< "$machines" | sed -n 's/^commit-\([0-9a-f]\{40\}\)$/\1/p')"
if [ -n "$running_commit" ] && ! git cat-file -e "$running_commit^{commit}" 2> /dev/null; then running_commit=""; fi

if [ -n "$running_commit" ]; then
  if [ "$running_commit" != "$commit" ] && git merge-base --is-ancestor "$commit" "$running_commit"; then
    echo "$app already runs a newer version, $running_commit"
    exit
  fi
  if git diff --quiet "$running_commit" "$commit" -- "${files[@]}"; then
    if healthy 3; then
      echo "$app hasn't changed since $running_commit, which is online"
      exit
    fi
    echo "$app hasn't changed since $running_commit, but doesn't answer: deploying it again"
  fi
fi

image="registry.fly.io/$FLY_APP:commit-$commit"
docker build --platform linux/amd64 --tag release "${build[@]}"
docker tag release "$image" > /dev/null 2>&1 || stop "The image can't be named"
flyctl auth docker > /dev/null 2>&1 || stop "Fly doesn't accept the token"
docker push "$image" > /dev/null 2>&1 || stop "The image can't be sent to Fly"

if deploy "$image" "$config" && healthy 24; then
  echo "$app now runs $commit"
  exit
fi

echo "::error::$app doesn't work with $commit"
if [ -z "$running_image" ]; then
  stop "There is no version before it to go back to"
fi
# The version before also gets its own settings back; the secrets stay as they are now
previous_config="$config"
if [ -n "$running_commit" ] && git cat-file -e "$running_commit:$config" 2> /dev/null; then
  previous_config="$(mktemp -d)/fly.toml"
  git show "$running_commit:$config" > "$previous_config"
fi
if deploy "$running_image" "$previous_config" && healthy 24; then
  stop "$app is back on the version before, ${running_commit:-which has no commit in its name}"
fi
stop "$app is down: going back to the version before failed too"
