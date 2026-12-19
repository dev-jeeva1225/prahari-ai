#!/usr/bin/env bash
# Downloads distilbert-NER (int8 ONNX, about 66 MB), its tokenizer and its label config, used for
# opt-in person-name detection (ADR-0015), and verifies every file's checksum. The files come from
# a pinned revision of onnx-community/distilbert-NER-ONNX (Apache-2.0, from dslim/distilbert-NER).
# Used locally, in CI and in the Docker build.
set -euo pipefail

DEST="${1:-$(dirname "$0")/../backend/models/distilbert-NER}"
REVISION="3a19fe9404a4469d91aa3d551558a97f68872f67"
BASE="https://huggingface.co/onnx-community/distilbert-NER-ONNX/resolve/$REVISION"

# file name in DEST, path in the repository, SHA-256
FILES=(
  "model_int8.onnx onnx/model_int8.onnx 9419a876387ff2bbe5f21ab7429c7bef93eac86c50353390d4d8fca6e4a210d8"
  "tokenizer.json tokenizer.json cb26b43c98e8266ae3e99c2a583cf8315d73b33a17e6b20b4df7ff1f22392d34"
  "config.json config.json f109facddb205dac712adf5877e4315fae62041bc0916fe808d92abdb594d1fe"
)

if command -v sha256sum >/dev/null 2>&1; then SHA="sha256sum"; else SHA="shasum -a 256"; fi

mkdir -p "$DEST"
for entry in "${FILES[@]}"; do
  read -r name path sum <<<"$entry"
  if [ ! -f "$DEST/$name" ] || ! echo "$sum  $DEST/$name" | $SHA -c - >/dev/null 2>&1; then
    curl -fsSL --retry 3 --retry-all-errors -o "$DEST/$name" "$BASE/$path"
  fi
  echo "$sum  $DEST/$name" | $SHA -c -
done
echo "Name model ready in $DEST"
