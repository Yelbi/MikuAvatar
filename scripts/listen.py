#!/usr/bin/env python3
"""Records one spoken turn from the microphone and prints what was said.

Runs under the virtualenv at ~/.local/opt/miku-stt, which holds faster-whisper.
The transcript goes to stdout; everything else goes to stderr, so the caller can
read one line and be done.

Recording is self-timing: it measures the room first, waits for something louder
than the room to start, and stops after a short silence. Measuring rather than
using a fixed threshold matters because laptop microphones vary enormously, and a
threshold that suits one is deaf on another.

    listen.py              graba una frase y la transcribe
    listen.py --diagnose   solo mide el micrófono y explica lo que ve
"""

import argparse
import collections
import json
import shutil
import subprocess
import sys

import numpy as np

RATE = 16_000
CHANNELS = 1
CHUNK_FRAMES = 1600          # 100 ms
CALIBRATION_CHUNKS = 5       # half a second of room tone
PREROLL_CHUNKS = 3           # kept so the first syllable is not clipped

# Never trust a calibration below this: a muted input measures as perfect silence,
# and a margin over nothing is still nothing.
MIN_MARGIN = 0.012

# No threshold above this, whatever the room measures. RMS cannot exceed 1.0, so a
# multiplied threshold on an already-hot input lands somewhere speech can never reach —
# which is exactly how a working microphone ends up looking deaf.
MAX_THRESHOLD = 0.60

# A room this loud is not a room. It is almost always a monitor (loopback) source
# recording what the speakers are playing, or an input with the gain wide open.
SUSPICIOUS_FLOOR = 0.10


class MicrophoneError(RuntimeError):
    """Raised when the recorder cannot give us audio at all."""


def recorder_command(device: str | None) -> list[str]:
    """The command that writes raw signed 16-bit mono audio to stdout."""
    if shutil.which("pw-record"):
        command = ["pw-record", "--rate", str(RATE), "--channels", str(CHANNELS),
                   "--format", "s16"]
        if device:
            command += ["--target", device]
        return command + ["-"]

    if shutil.which("arecord"):
        command = ["arecord", "-q", "-f", "S16_LE", "-r", str(RATE),
                   "-c", str(CHANNELS), "-t", "raw"]
        if device:
            command += ["-D", device]
        return command

    raise MicrophoneError("No hay pw-record ni arecord instalados")


def read_chunk(process: subprocess.Popen) -> np.ndarray | None:
    """One chunk of samples, or None once the recorder stops producing."""
    raw = process.stdout.read(CHUNK_FRAMES * 2)
    if not raw:
        return None
    if len(raw) % 2:                       # a short final read can leave a dangling byte
        raw = raw[:-1]
    if not raw:
        return None
    return np.frombuffer(raw, dtype=np.int16).astype(np.float32) / 32768.0


def level(samples: np.ndarray) -> float:
    return float(np.sqrt(np.mean(samples ** 2)))


def start_recorder(device: str | None) -> tuple[subprocess.Popen, np.ndarray]:
    process = subprocess.Popen(
        recorder_command(device),
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
    )

    # A recorder that cannot open the device dies immediately, and reading silence
    # from a corpse looks exactly like a quiet room unless we check.
    first = read_chunk(process)
    if first is None:
        complaint = process.stderr.read().decode(errors="replace").strip()
        process.wait(timeout=2)
        raise MicrophoneError(complaint.splitlines()[-1] if complaint
                              else "El micrófono no entregó audio")
    return process, first


def listen(device: str | None, silence_seconds: float, max_seconds: float,
           report: bool = False) -> tuple[np.ndarray, dict]:
    process, first = start_recorder(device)

    # Measure the room before deciding what counts as speech
    room = [level(first)]
    for _ in range(CALIBRATION_CHUNKS - 1):
        chunk = read_chunk(process)
        if chunk is None:
            break
        room.append(level(chunk))

    noise_floor = float(np.median(room))

    # Add a margin to the floor rather than multiplying it. Multiplying works fine on a
    # quiet input and is useless on a loud one: three times 0.28 is 0.84, and nothing a
    # human says will ever get there.
    margin = max(noise_floor * 0.6, MIN_MARGIN)
    threshold = min(noise_floor + margin, MAX_THRESHOLD)

    if report:
        print(f"ruido de fondo: {noise_floor:.5f}", file=sys.stderr)
        print(f"umbral de voz:  {threshold:.5f}", file=sys.stderr)
    if noise_floor > SUSPICIOUS_FLOOR:
        print(
            f"aviso: el nivel de reposo es altísimo ({noise_floor:.3f}). Casi seguro estás "
            "grabando un monitor de la salida en vez del micrófono, o la ganancia de entrada "
            "está al máximo. Mira 'listen.py --list-sources'.",
            file=sys.stderr,
        )

    preroll: collections.deque = collections.deque(maxlen=PREROLL_CHUNKS)
    collected: list[np.ndarray] = []
    speaking = False
    silent_chunks = 0
    peak = noise_floor

    silent_limit = max(1, int(silence_seconds * RATE / CHUNK_FRAMES))
    max_chunks = int(max_seconds * RATE / CHUNK_FRAMES)

    try:
        for _ in range(max_chunks):
            chunk = read_chunk(process)
            if chunk is None:
                break

            loudness = level(chunk)
            peak = max(peak, loudness)

            if loudness > threshold:
                if not speaking:
                    speaking = True
                    collected.extend(preroll)   # keep the run-up to the first word
                silent_chunks = 0
            elif speaking:
                silent_chunks += 1

            if speaking:
                collected.append(chunk)
                if silent_chunks >= silent_limit:
                    break
            else:
                preroll.append(chunk)
    finally:
        process.terminate()
        try:
            process.wait(timeout=2)
        except subprocess.TimeoutExpired:
            process.kill()

    audio = np.concatenate(collected) if collected else np.array([], dtype=np.float32)
    return audio, {"noise_floor": noise_floor, "threshold": threshold, "peak": peak}


def load_model(model_name: str):
    from faster_whisper import WhisperModel

    return WhisperModel(model_name, device="cpu", compute_type="int8")


def transcribe_with(model, audio: np.ndarray, language: str) -> str:
    segments, _ = model.transcribe(audio, language=language, vad_filter=True)
    return " ".join(segment.text.strip() for segment in segments).strip()


def transcribe(audio: np.ndarray, model_name: str, language: str) -> str:
    return transcribe_with(load_model(model_name), audio, language)


def serve(args) -> None:
    """Stays resident with the model loaded, one turn per line of stdin.

    Loading Whisper takes several seconds, which is most of the wait between finishing a
    sentence and hearing an answer. Paying it once at startup instead of once per turn is
    what makes talking to her feel like talking rather than like submitting a form.
    """
    model = load_model(args.model)
    print("listo", file=sys.stderr, flush=True)

    for command in sys.stdin:
        if command.strip() != "listen":
            break

        try:
            audio, measured = listen(args.device, args.silence, args.max_seconds)
        except MicrophoneError as problem:
            print(json.dumps({"text": "", "reason": f"micrófono: {problem}"}), flush=True)
            continue

        seconds = audio.size / RATE
        if seconds < 0.3:
            reason = (
                f"no se detectó voz (fondo {measured['noise_floor']:.4f}, "
                f"pico {measured['peak']:.4f}, umbral {measured['threshold']:.4f})"
            )
            print(json.dumps({"text": "", "reason": reason}), flush=True)
            continue

        said = transcribe_with(model, audio, args.language)
        payload = {"text": said} if said else {
            "text": "",
            "reason": f"se oyeron {seconds:.1f}s pero no se entendió nada",
        }
        print(json.dumps(payload), flush=True)


def list_sources() -> None:
    """Prints the capture devices, marking the ones that are really outputs."""
    if not shutil.which("pactl"):
        print("Hace falta pactl para enumerar fuentes", file=sys.stderr)
        return

    listing = subprocess.run(["pactl", "list", "short", "sources"],
                             capture_output=True, text=True).stdout
    if not listing.strip():
        print("No se encontró ninguna fuente de audio", file=sys.stderr)
        return

    print("Fuentes disponibles (pásalas con --device):", file=sys.stderr)
    for line in listing.strip().splitlines():
        parts = line.split()
        if len(parts) < 2:
            continue
        name = parts[1]
        kind = "SALIDA (monitor)" if name.endswith(".monitor") else "entrada"
        print(f"  {kind:17s} {name}", file=sys.stderr)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--model", default="small", help="tamaño del modelo whisper")
    parser.add_argument("--language", default="es")
    parser.add_argument("--device", default=None, help="fuente de audio concreta")
    parser.add_argument("--silence", type=float, default=0.7,
                        help="segundos de silencio que cierran la grabación")
    parser.add_argument("--max-seconds", type=float, default=14.0)
    parser.add_argument("--serve", action="store_true",
                        help="queda residente con el modelo cargado, una frase por línea")
    parser.add_argument("--diagnose", action="store_true",
                        help="mide el micrófono y explica lo que ve, sin transcribir")
    parser.add_argument("--list-sources", action="store_true",
                        help="enumera las fuentes de audio disponibles")
    args = parser.parse_args()

    if args.list_sources:
        list_sources()
        return

    if args.serve:
        serve(args)
        return

    try:
        print("escuchando...", file=sys.stderr)
        audio, measured = listen(args.device, args.silence, args.max_seconds,
                                 report=args.diagnose)
    except MicrophoneError as problem:
        print(f"micrófono: {problem}", file=sys.stderr)
        sys.exit(2)

    seconds = audio.size / RATE

    if args.diagnose:
        print(f"pico oído:      {measured['peak']:.5f}", file=sys.stderr)
        print(f"audio capturado: {seconds:.1f}s", file=sys.stderr)
        if seconds < 0.3:
            print("veredicto: no se detectó voz. El micrófono capta, pero nada superó el "
                  "umbral: acércate, sube el volumen de entrada, o comprueba que la fuente "
                  "por defecto sea el micrófono y no un monitor.", file=sys.stderr)
        else:
            print("veredicto: el micrófono funciona.", file=sys.stderr)
        return

    if seconds < 0.3:
        # Say what was measured, so "no te oí" can be told apart from "no hay micrófono"
        print(
            f"no se detectó voz (fondo {measured['noise_floor']:.4f}, "
            f"pico {measured['peak']:.4f}, umbral {measured['threshold']:.4f})",
            file=sys.stderr,
        )
        sys.exit(3)

    said = transcribe(audio, args.model, args.language)
    if said:
        print(said)
    else:
        print(f"se oyeron {seconds:.1f}s pero no se entendió nada", file=sys.stderr)
        sys.exit(4)


if __name__ == "__main__":
    main()
