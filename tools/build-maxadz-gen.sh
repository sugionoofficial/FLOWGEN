#!/usr/bin/env bash
# One-file deploy artifact for the connector; no remote imports or secrets.
set -euo pipefail
cd "$(dirname "$0")/.."
OUTPUT="${1:-.cache/maxadz-gen.mjs}"
mkdir -p "$(dirname "$OUTPUT")"
npx --yes esbuild@0.25.12 supabase/functions/maxadz-gen/index.ts \
  --bundle --format=esm --platform=neutral --target=es2022 --minify --outfile="$OUTPUT"
# The management connector has failed to boot oversized function bodies before.
BYTES="$(wc -c < "$OUTPUT")"
if [ "$BYTES" -gt 15000 ]; then
  echo "Deployment body too large: $BYTES bytes (limit 15000)" >&2
  exit 1
fi
printf 'Verified deploy bundle: %s (%s bytes)\n' "$OUTPUT" "$BYTES"
