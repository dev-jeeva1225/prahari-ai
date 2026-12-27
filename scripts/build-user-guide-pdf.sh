#!/usr/bin/env bash
# Prints the /guide page to frontend/public/prahari-ai-user-guide.pdf.
# Run it after changing frontend/src/content/user-guide.md or its screenshots, and commit the PDF.
# Needs Google Chrome; set CHROME to use another Chromium-based browser.
set -euo pipefail
cd "$(dirname "$0")/../frontend"

CHROME="${CHROME:-/Applications/Google Chrome.app/Contents/MacOS/Google Chrome}"
PORT="${PORT:-4179}"
OUT="$PWD/public/prahari-ai-user-guide.pdf"
PROFILE="$(mktemp -d)"

npm run -s build
npx vite preview --port "$PORT" --strictPort >/dev/null 2>&1 &
SERVER=$!
trap 'kill "$SERVER" 2>/dev/null || true; rm -rf "$PROFILE"' EXIT
for _ in $(seq 30); do curl -sf "http://localhost:$PORT/" >/dev/null && break; sleep 0.5; done

# ?pdf makes links to the site absolute and loads every image at once.
"$CHROME" --headless=new --disable-gpu --user-data-dir="$PROFILE" --no-first-run \
  --no-pdf-header-footer --generate-pdf-document-outline --virtual-time-budget=15000 \
  --print-to-pdf="$OUT" "http://localhost:$PORT/guide?pdf" 2>/dev/null
ls -lh "$OUT"
