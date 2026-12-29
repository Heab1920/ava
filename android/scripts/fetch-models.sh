#!/usr/bin/env bash
# Downloads the TinyASR models into app/src/main/assets/models (they are not kept in git).
set -euo pipefail
cd "$(dirname "$0")/../app/src/main/assets/models"
BASE=https://huggingface.co/TelegramMessenger/TinyASR/resolve/main/models
for f in en-fa.tzf silero_vad.onnx tinypar.tpar; do
  if [ -s "$f" ]; then echo "✓ $f"; continue; fi
  echo "↓ $f"
  curl -fL --retry 3 -o "$f.gz.part" "$BASE/$f.gz"
  gunzip -c "$f.gz.part" > "$f.part" && mv "$f.part" "$f" && rm -f "$f.gz.part"
done
ls -lh
