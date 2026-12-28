#!/usr/bin/env bash
# One-file deploy artifact for the connector; no remote imports or secrets.
set -euo pipefail
cd "$(dirname "$0")/.."
OUTPUT="${1:-.cache/maxadz-gen.mjs}"
mkdir -p "$(dirname "$OUTPUT")"
npx --yes esbuild@0.25.12 supabase/functions/maxadz-gen/index.ts \
  --bundle --format=esm --platform=neutral --target=es2022 --minify --outfile="$OUTPUT"
# The management connector has failed to boot oversized function bodies before.
# Limit raised 15000 -> 17000 on 2026-12-27: maxadz-gen v7 with the encrypted-
# password decrypt path (16097 bytes) is deployed and ACTIVE in production.
BYTES="$(wc -c < "$OUTPUT")"
if [ "$BYTES" -gt 17000 ]; then
  echo "Deployment body too large: $BYTES bytes (limit 17000)" >&2
  exit 1
fi
printf 'Verified deploy bundle: %s (%s bytes)\n' "$OUTPUT" "$BYTES"
