#!/usr/bin/env python3
"""Records one spoken turn from the microphone and prints what was said.

Runs under the virtualenv at ~/.local/opt/miku-stt, which holds faster-whisper.
The transcript goes to stdout; everything else goes to stderr so the caller can
just read one line.

Recording stops on its own: it waits for speech to begin, then ends after a
short silence, with a hard cap so a noisy room cannot record forever.
"""

import argparse
import shutil
import subprocess
import sys

import numpy as np

RATE = 16_000
CHANNELS = 1
CHUNK_FRAMES = 1600  # 100 ms


def recorder(rate: int) -> list[str]:
    """The command that writes raw signed 16-bit mono audio to stdout."""
    if shutil.which("pw-record"):
        return ["pw-record", "--rate", str(rate), "--channels", str(CHANNELS),
                "--format", "s16", "-"]
    if shutil.which("arecord"):
        return ["arecord", "-q", "-f", "S16_LE", "-r", str(rate),
                "-c", str(CHANNELS), "-t", "raw"]
    sys.exit("Ni pw-record ni arecord están disponibles")


def capture(threshold: float, silence_seconds: float, max_seconds: float) -> np.ndarray:
    process = subprocess.Popen(recorder(RATE), stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
    chunks: list[np.ndarray] = []
    speaking = False
    silent_chunks = 0
    silent_limit = int(silence_seconds * RATE / CHUNK_FRAMES)
    max_chunks = int(max_seconds * RATE / CHUNK_FRAMES)

    try:
        while len(chunks) < max_chunks:
            raw = process.stdout.read(CHUNK_FRAMES * 2)
            if not raw:
                break
            # A final short read at EOF can leave a dangling byte, which frombuffer rejects
            if len(raw) % 2:
                raw = raw[:-1]
            if not raw:
                break
            samples = np.frombuffer(raw, dtype=np.int16).astype(np.float32) / 32768.0
            level = float(np.sqrt(np.mean(samples ** 2)))

            if level > threshold:
                speaking = True
                silent_chunks = 0
            elif speaking:
                silent_chunks += 1

            if speaking:
                chunks.append(samples)
                if silent_chunks >= silent_limit:
                    break
    finally:
        process.terminate()
        process.wait(timeout=2)

    return np.concatenate(chunks) if chunks else np.array([], dtype=np.float32)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--model", default="small", help="tamaño del modelo whisper")
    parser.add_argument("--language", default="es")
    parser.add_argument("--threshold", type=float, default=0.012,
                        help="nivel RMS por encima del cual se considera voz")
    parser.add_argument("--silence", type=float, default=1.2,
                        help="segundos de silencio que cierran la grabación")
    parser.add_argument("--max-seconds", type=float, default=20.0)
    args = parser.parse_args()

    print("escuchando...", file=sys.stderr)
    audio = capture(args.threshold, args.silence, args.max_seconds)
    if audio.size < RATE // 2:
        print("no se oyó nada", file=sys.stderr)
        return

    from faster_whisper import WhisperModel

    model = WhisperModel(args.model, device="cpu", compute_type="int8")
    segments, _ = model.transcribe(audio, language=args.language, vad_filter=True)
    said = " ".join(segment.text.strip() for segment in segments).strip()

    if said:
        print(said)
    else:
        print("no se entendió nada", file=sys.stderr)


if __name__ == "__main__":
    main()
