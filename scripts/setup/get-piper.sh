#!/bin/sh
set -e
OPT=/home/yelbi/.local/opt
VOICES=/home/yelbi/.local/share/miku-voices
mkdir -p "$OPT" "$VOICES"

cd "$OPT"
curl -sL -o piper.tar.gz "https://github.com/rhasspy/piper/releases/download/2023.11.14-2/piper_linux_x86_64.tar.gz"
tar xzf piper.tar.gz
rm -f piper.tar.gz

BASE="https://huggingface.co/rhasspy/piper-voices/resolve/main/es/es_ES/sharvard/medium"
curl -sL -o "$VOICES/es_ES-sharvard-medium.onnx" "$BASE/es_ES-sharvard-medium.onnx"
curl -sL -o "$VOICES/es_ES-sharvard-medium.onnx.json" "$BASE/es_ES-sharvard-medium.onnx.json"

echo "PIPER_LISTO"
ls -la "$OPT/piper/piper" "$VOICES"
