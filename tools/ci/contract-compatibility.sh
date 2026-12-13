#!/usr/bin/env bash
# Compares each module's staff API contract with an earlier version of the repository, and fails
# on a change that would break a client that already uses it (implementation guide §7.1).
#
#   tools/ci/contract-compatibility.sh <earlier checkout> <this checkout>
#
# ALLOW_BREAKING=true reports breaking changes without failing, for a pull request labelled
# `breaking-change`, which must also carry a deprecation note. A module the earlier version did
# not have has nothing to break.
set -euo pipefail

if [[ $# -ne 2 ]]; then
  echo "usage: $0 <earlier checkout> <this checkout>" >&2
  exit 64
fi
earlier=$(cd "$1" && pwd)
current=$(cd "$2" && pwd)
oasdiff=tufin/oasdiff:v1.44.0@sha256:7e3e566705f9076de86bd02928d24bedeafd09194aece0ff36a9e29385bbe456
fail_on=ERR
[[ "${ALLOW_BREAKING:-false}" == true ]] && fail_on=

status=0
for folder in "$current"/contracts/openapi/*/; do
  module=$(basename "$folder")
  contract="contracts/openapi/$module/$module.yaml"
  [[ -f "$current/$contract" ]] || continue
  if [[ ! -f "$earlier/$contract" ]]; then
    echo "$module: new module, nothing to compare"
    continue
  fi
  echo "$module: comparing with the earlier contract"
  docker run --rm \
    --volume "$earlier:/earlier:ro" --volume "$current:/current:ro" \
    "$oasdiff" breaking "/earlier/$contract" "/current/$contract" ${fail_on:+--fail-on "$fail_on"} || status=1
done
exit "$status"
