#!/usr/bin/env bash
# Self-contained deployment artifacts for balance routing; no remote imports.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p .cache
for function in maxadz-balance maxadz-shim; do
  npx --yes esbuild@0.25.12 "supabase/functions/$function/index.ts" \
    --bundle --format=esm --platform=neutral --target=es2022 --minify \
    --outfile=".cache/$function.mjs"
  bytes="$(wc -c < ".cache/$function.mjs")"
  if [ "$bytes" -gt 15000 ]; then
    echo "Deployment body too large: $function ($bytes bytes)" >&2
    exit 1
  fi
  printf 'Verified %s bundle (%s bytes)\n' "$function" "$bytes"
done
