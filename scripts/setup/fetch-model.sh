#!/bin/sh
/home/yelbi/.local/opt/miku-stt/bin/python - <<'PY'
from faster_whisper import WhisperModel
m = WhisperModel("small", device="cpu", compute_type="int8")
print("MODELO_LISTO")
PY
