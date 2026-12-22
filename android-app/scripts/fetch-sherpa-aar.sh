#!/usr/bin/env bash
set -euo pipefail
DEST="$(dirname "$0")/../android/app/libs/sherpa-onnx-2.0.4.aar"
mkdir -p "$(dirname "$DEST")"
if [[ -f "$DEST" ]]; then
  echo "sherpa-onnx AAR déjà présent : $DEST"
  exit 0
fi
curl -fL --retry 3 -o "$DEST" \
  "https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-2.0.4.aar"
echo "Téléchargé : $DEST"