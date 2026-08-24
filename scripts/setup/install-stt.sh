#!/bin/sh
set -e
VENV=/home/yelbi/.local/opt/miku-stt
python3 -m venv "$VENV"
"$VENV/bin/pip" install --quiet --upgrade pip
"$VENV/bin/pip" install --quiet faster-whisper
echo "STT_INSTALADO"
"$VENV/bin/python" -c "import faster_whisper; print('faster-whisper', faster_whisper.__version__ if hasattr(faster_whisper,'__version__') else 'ok')"
