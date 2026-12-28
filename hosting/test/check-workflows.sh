#!/usr/bin/env bash
# This repository is public, so anyone can open a pull request. No workflow that runs for one may use a secret or
# an environment, and none may use the trigger that gives a stranger's pull request the rights of this repository.
set -euo pipefail
cd "$(dirname "$0")/../../.github/workflows"

if grep -nE 'pull_request_target' ./*; then
  echo "FAILED: this trigger isn't allowed" >&2
  exit 1
fi
for file in ./*; do
  if grep -qE '^ +pull_request' "$file" && grep -nE 'secrets(\.|\[|:)|^ +environment:' "$file"; then
    echo "FAILED: $file runs for pull requests and uses a secret or an environment" >&2
    exit 1
  fi
done
echo "ok: no workflow that runs for a pull request uses a secret or an environment"
