#!/usr/bin/env bash
# SPDX-License-Identifier: MPL-2.0
# Copyright (c) Legitimate LLC.
# fetch-source.sh URL SHA256 DESTINATION
# Downloads one pinned file. A copy in PICTURESHOW_SOURCE_CACHE (named by its digest) is used first, and a
# source host that is briefly down is retried for up to ten minutes.
set -euo pipefail
url=$1 digest=$2 destination=$3
cache=${PICTURESHOW_SOURCE_CACHE:-}

matches() {
  local actual
  if command -v sha256sum >/dev/null; then actual=$(sha256sum < "$1"); else actual=$(shasum -a 256 < "$1"); fi
  [[ "${actual%% *}" == "$digest" ]]
}

if [[ -n "$cache" && -f "$cache/$digest" ]] && matches "$cache/$digest"; then
  cp "$cache/$digest" "$destination"
  exit 0
fi
curl --fail --location --silent --show-error --connect-timeout 30 \
  --retry 12 --retry-all-errors --retry-max-time 600 "$url" -o "$destination"
matches "$destination" || { echo "Pinned source digest mismatch: $url" >&2; exit 1; }
if [[ -n "$cache" ]]; then
  mkdir -p "$cache"
  cp "$destination" "$cache/$digest"
fi
