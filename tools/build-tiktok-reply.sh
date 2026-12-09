#!/usr/bin/env bash
# One-file edge deployment artifact; no network imports or embedded credentials.
set -euo pipefail
cd "$(dirname "$0")/.."
OUTPUT="${1:-.cache/tiktok-ai-reply.mjs}"
mkdir -p "$(dirname "$OUTPUT")"
npx --yes esbuild@0.25.12 supabase/functions/tiktok-ai-reply/index.ts \
  --bundle --format=esm --platform=neutral --target=es2022 --minify --outfile="$OUTPUT"
BYTES="$(wc -c < "$OUTPUT")"
if [ "$BYTES" -gt 15000 ]; then
  echo "Deployment body too large: $BYTES bytes (limit 15000)" >&2
  exit 1
fi
printf 'Verified deploy bundle: %s (%s bytes)\n' "$OUTPUT" "$BYTES"
