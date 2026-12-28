#!/usr/bin/env bash
# Runs hosting/deploy.sh in a throwaway repository, with stand-ins for flyctl, docker and curl, and checks what it
# would have done. Nothing is built or put online.
set -euo pipefail
script="$(cd "$(dirname "$0")/.." && pwd)/deploy.sh"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
mkdir "$work/bin" "$work/repo"
export FLY_APP=check-app FLY_API_TOKEN=check
export WORK="$work" PATH="$work/bin:$PATH" RETRY_SECONDS=0

# The running image is in $WORK/running. An image whose name is in $WORK/broken deploys, but doesn't answer.
cat > "$work/bin/flyctl" <<'FAKE'
#!/usr/bin/env bash
case "$1" in
  machine)
    if [ -e "$WORK/unreachable" ]; then exit 1; fi
    image="$(cat "$WORK/running")"
    if [ -z "$image" ]; then echo '[]'; else
      jq -n --arg image "$image" '[{config: {image: $image}, image_ref: {tag: ($image | sub(".*:"; ""))}}]'
    fi ;;
  deploy)
    while [ $# -gt 0 ]; do
      if [ "$1" = --image ]; then image="$2"; fi
      if [ "$1" = --config ]; then config="$2"; fi
      shift
    done
    echo "$image" > "$WORK/running"
    echo "Deploying check-app"
    echo "deploy ${image##*:commit-} $(sed -n 's/^version = //p' "$config")" >> "$WORK/did" ;;
esac
FAKE
# shellcheck disable=SC2016 # The stand-ins expand these themselves
printf '#!/usr/bin/env bash\nif [ "$1" = build ]; then echo build >> "$WORK/did"; fi\n' > "$work/bin/docker"
# shellcheck disable=SC2016
printf '#!/usr/bin/env bash\necho "$(cat "$WORK/ci")"\n' > "$work/bin/gh"
# shellcheck disable=SC2016
printf '#!/usr/bin/env bash\n! grep -qxF "$(cat "$WORK/running")" "$WORK/broken"\n' > "$work/bin/curl"
chmod +x "$work/bin/"*

cd "$work/repo"
git init -q
git config user.name check
git config user.email check@example.invalid
git config commit.gpgsign false
mkdir -p hosting src/main keycloak-theme docs
cp "$script" hosting/
commit() { # FILE
  echo "$RANDOM $RANDOM" >> "$1"
  git add -A
  git commit -qm "$1"
  git rev-parse HEAD
}
settings() { # VERSION; the version stands for any setting
  printf 'version = %s\n  API_URL = "https://api.invalid"\n' "$1" > hosting/api.fly.toml
  printf 'version = %s\n  KC_HOSTNAME = "https://auth.invalid"\n' "$1" > hosting/keycloak.fly.toml
}

# expect STATUS WHAT-IT-DID MESSAGE: runs the deploy of the API
expect() {
  local status=0
  : > "$work/did"
  hosting/deploy.sh "${app:-api}" > "$work/log" 2>&1 || status=$?
  if [ "$status" != "$1" ] || [ "$(paste -sd, "$work/did")" != "$2" ]; then
    echo "FAILED: $3: exit $status, did $(paste -sd, "$work/did")" >&2
    cat "$work/log" >&2
    exit 1
  fi
  # The log is public
  if grep -q check-app "$work/log"; then
    echo "FAILED: $3: the log has the app's name" >&2
    exit 1
  fi
  echo "ok: $3"
}

: > "$work/running"
: > "$work/broken"
settings 1
first="$(commit src/main/a)"
expect 0 "build,deploy $first 1" "the first deploy"
expect 0 "" "the same commit again does nothing"

second="$(commit src/main/a)"
commit docs/a > /dev/null
last="$(commit docs/a)"
expect 0 "build,deploy $last 1" "a change that isn't in the last commit of the release is found"
app=keycloak
echo "registry.fly.io/check-app:commit-$first" > "$work/running"
expect 0 "" "Keycloak stays as it is when only the API changed"
app=api

echo "registry.fly.io/check-app:commit-$last" > "$work/running"
git checkout -q "$second"
expect 0 "" "an older commit doesn't replace a newer version"
git checkout -q "$last"

settings 2
bad="$(commit src/main/a)"
echo "registry.fly.io/check-app:commit-$bad" > "$work/broken"
expect 1 "build,deploy $bad 2,deploy $last 1" "a version that doesn't answer is replaced by the one before, with its settings"
expect 1 "build,deploy $bad 2,deploy $last 1" "and is tried again the next time"

echo "registry.fly.io/check-app:commit-$bad" > "$work/running"
: > "$work/broken"
echo "registry.fly.io/check-app:deployment-by-hand" > "$work/running"
expect 0 "build,deploy $bad 2" "an unknown running version is replaced"

touch "$work/unreachable"
expect 1 "" "nothing is deployed when Fly doesn't say what runs"

# Only CI that passed lets a deploy begin
wait_for_ci() { CI_TRIES=2 "$(dirname "$script")/wait-for-ci.sh" owner/repository "$first" > /dev/null 2>&1; }
echo 'completed success' > "$work/ci"
wait_for_ci || { echo "FAILED: CI passed, but nothing is deployed" >&2; exit 1; }
for state in 'completed failure' 'completed cancelled' 'in_progress null' ''; do
  echo "$state" > "$work/ci"
  if wait_for_ci; then
    echo "FAILED: it deploys although CI says '$state'" >&2
    exit 1
  fi
done
echo "ok: it deploys only after CI has passed"
