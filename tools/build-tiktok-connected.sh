#!/usr/bin/env bash
# Small, standalone artifacts: internal AI, scheduler, user control, and send.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p .cache
for name in tiktok-oauth tiktok-admin tiktok-connect tiktok-worker tiktok-dispatch tiktok-reply-ai; do
  npx --yes esbuild@0.25.12 "supabase/functions/$name/index.ts" \
    --bundle --format=esm --platform=neutral --target=es2022 --minify --outfile=".cache/$name.mjs"
  bytes="$(wc -c < ".cache/$name.mjs")"
  if [ "$bytes" -gt 15000 ]; then
    echo "Deployment body too large: $name $bytes bytes (limit 15000)" >&2; exit 1
  fi
  printf 'Verified deploy bundle: %s (%s bytes)\n' "$name" "$bytes"
done
