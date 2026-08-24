#!/bin/sh
V=/home/yelbi/.local/share/miku-voices
mkdir -p "$V"
B=https://huggingface.co/rhasspy/piper-voices/resolve/main/es
for spec in "es_AR/daniela/high:es_AR-daniela-high" "es_MX/claude/high:es_MX-claude-high"; do
    path="${spec%%:*}"; name="${spec##*:}"
    curl -sL -o "$V/$name.onnx"      "$B/$path/$name.onnx"
    curl -sL -o "$V/$name.onnx.json" "$B/$path/$name.onnx.json"
done
echo VOCES_LISTAS
ls -la "$V" | grep onnx$
