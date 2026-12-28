#!/usr/bin/env bash
# Waits until CI has finished for a commit pushed to main, and fails unless it passed.
#   GH_TOKEN=... hosting/wait-for-ci.sh OWNER/REPOSITORY COMMIT
set -euo pipefail

for try in $(seq "${CI_TRIES:-180}"); do
  if [ "$try" -gt 1 ]; then sleep "${RETRY_SECONDS:-20}"; fi
  state="$(gh api "repos/$1/actions/workflows/ci.yml/runs?head_sha=$2&branch=main&event=push" \
    --jq '.workflow_runs[0] | "\(.status) \(.conclusion)"')" || state=unknown
  case "$state" in
    "completed success")
      echo "CI passed for $2"
      exit
      ;;
    completed*)
      echo "::error::CI didn't pass for $2, so nothing is deployed"
      exit 1
      ;;
  esac
done
echo "::error::CI didn't finish in time for $2, so nothing is deployed"
exit 1
