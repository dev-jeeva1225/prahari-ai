#!/usr/bin/env bash
# Downloads the all-MiniLM-L6-v2 ONNX model (about 90 MB) and its tokenizer used by the
# semantic cache, and verifies the model checksum. Used locally and in the Docker build.
set -euo pipefail

DEST="${1:-$(dirname "$0")/../backend/models/all-MiniLM-L6-v2}"
BASE="https://media.githubusercontent.com/media/spring-projects/spring-ai/refs/heads/main/models/spring-ai-transformers/src/main/resources/onnx/all-MiniLM-L6-v2"
TOKENIZER="https://raw.githubusercontent.com/spring-projects/spring-ai/main/models/spring-ai-transformers/src/main/resources/onnx/all-MiniLM-L6-v2/tokenizer.json"
MODEL_SHA256="e3dde332c13808c718680e7bf74a574e7e5d06f55bd6e1527e51509dcb8206f3"

mkdir -p "$DEST"
if [ ! -f "$DEST/model.onnx" ] || ! echo "$MODEL_SHA256  $DEST/model.onnx" | shasum -a 256 -c - >/dev/null 2>&1; then
  curl -fsSL --retry 3 --retry-all-errors -o "$DEST/model.onnx" "$BASE/model.onnx"
fi
echo "$MODEL_SHA256  $DEST/model.onnx" | shasum -a 256 -c -
[ -f "$DEST/tokenizer.json" ] || curl -fsSL --retry 3 --retry-all-errors -o "$DEST/tokenizer.json" "$TOKENIZER"
echo "Embedding model ready in $DEST"
