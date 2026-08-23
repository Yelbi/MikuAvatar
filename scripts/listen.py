#!/usr/bin/env python3
"""Records spoken turns from the microphone and prints what was said.

Runs under the virtualenv at ~/.local/opt/miku-stt, which holds faster-whisper.
Transcripts go to stdout as JSON lines; everything else goes to stderr, so the
caller can read one line and be done.

Recording is self-timing: it measures the room first, waits for something louder
than the room to start, and stops after a short silence. Measuring rather than
using a fixed threshold matters because laptop microphones vary enormously, and a
threshold that suits one is deaf on another.

    listen.py              graba una frase y la transcribe
    listen.py --serve      queda residente, una frase por cada línea 'listen'
    listen.py --serve --wake
                           además escucha siempre y avisa al oír "hey Miku"
    listen.py --diagnose   solo mide el micrófono y explica lo que ve
"""

import argparse
import collections
import json
import queue
import shutil
import os
import subprocess
import sys
import threading
import time
import unicodedata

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

# Whisper is told who it is listening to. Without this it writes her name as "Enlico",
# "Ejmico" or "En Mico" — it has never heard of her, and a wake word it cannot spell is a
# wake word that never fires. Measured: "Enlico" becomes "Hey Miku" with nothing else changed.
NAME_PROMPT = "Hey Miku. Oye Miku. Hatsune Miku."

# How her name survives being misheard. Whisper is consistent about the vowels and loose
# about the consonants, so this covers the spellings it actually produces rather than the
# ones a dictionary would suggest.
WAKE_TOKENS = ("miku", "mico", "miko", "micu", "mikku", "mik", "miqu")

# Words that may lead the wake phrase and are not part of the request that follows it.
WAKE_LEADS = ("hey", "ey", "oye", "eh", "hola", "escucha", "oiga", "he", "y", "en", "el")


class MicrophoneError(RuntimeError):
    """Raised when the recorder cannot give us audio at all."""


# ---------------------------------------------------------------- the microphone


def recorder_command(device):
    """The command that writes raw signed 16-bit mono audio to stdout."""
    if shutil.which("pw-record"):
        # Ask for a relaxed latency. The audio graph may be running at a 64-sample quantum
        # for something else's benefit, and there is no reason for her ears to run that hot.
        command = ["pw-record", "--rate", str(RATE), "--channels", str(CHANNELS),
                   "--format", "s16", "--latency", "100ms"]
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


def read_chunk(process):
    """One chunk of samples, or None once the recorder stops producing.

    The sleep is the point. A blocked reader is woken by every write, and PipeWire hands over
    whatever the audio graph's quantum is — 64 samples on a machine tuned for low latency,
    which is 750 wakeups a second and, measured here, 10% of a core to do nothing but copy
    audio nobody was listening to yet. Sleeping for as long as the outstanding audio will take
    to arrive lets the pipe fill and collects it in one or two reads instead of hundreds.

    The pipe holds 64 KB by default — two full seconds at this rate — so there is plenty of
    room to let it accumulate.
    """
    want = CHUNK_FRAMES * 2
    buffer = getattr(process, "_pending", None)
    if buffer is None:
        buffer = bytearray()
        process._pending = buffer

    handle = process.stdout.fileno()
    while len(buffer) < want:
        missing = want - len(buffer)
        time.sleep(min(missing / (RATE * 2), CHUNK_FRAMES / RATE))
        try:
            more = os.read(handle, 1 << 16)
        except OSError:
            more = b""
        if not more:
            return None
        buffer += more

    raw = bytes(buffer[:want])
    del buffer[:want]
    return np.frombuffer(raw, dtype=np.int16).astype(np.float32) / 32768.0


def level(samples):
    return float(np.sqrt(np.mean(samples ** 2)))


def start_recorder(device):
    # Unbuffered on purpose: read_chunk does its own accumulating, and a BufferedReader
    # sitting in front of the same descriptor would quietly swallow part of it.
    process = subprocess.Popen(
        recorder_command(device), stdout=subprocess.PIPE, stderr=subprocess.PIPE, bufsize=0,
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


class Microphone:
    """A recorder kept open, handing out one utterance at a time.

    Opening the device per sentence was fine while every turn began with a button press. It
    is not fine for a microphone that has to be listening already when you say her name: the
    half-second of calibration would land in the middle of the wake word.

    So the device stays open, and the noise floor is re-measured continuously from the quiet
    between sentences. That also fixes something the old code could not: a room whose noise
    changes — a fan starting, music going on — used to keep whatever threshold it happened to
    measure at the start of the turn.
    """

    def __init__(self, device=None, silence=0.7, max_seconds=14.0):
        self.process, first = start_recorder(device)
        self.silent_limit = max(1, int(silence * RATE / CHUNK_FRAMES))
        self.max_chunks = int(max_seconds * RATE / CHUNK_FRAMES)

        room = [level(first)]
        for _ in range(CALIBRATION_CHUNKS - 1):
            chunk = self.read()
            if chunk is None:
                break
            room.append(level(chunk))
        self.floor = float(np.median(room))
        self.peak = self.floor

    def read(self):
        return read_chunk(self.process)

    @property
    def threshold(self):
        # Add a margin to the floor rather than multiplying it. Multiplying works fine on a
        # quiet input and is useless on a loud one: three times 0.28 is 0.84, and nothing a
        # human says will ever get there.
        return min(self.floor + max(self.floor * 0.6, MIN_MARGIN), MAX_THRESHOLD)

    def utterance(self, paused=None, stopped=None):
        """Waits for someone to speak and returns what they said, as samples.

        [paused] is asked before each chunk is considered; while it answers true the audio is
        read and thrown away, which is how she avoids hearing herself through the speakers.

        [stopped] is asked just as often, and is the only way out of a room that stays quiet.
        Without it a helper told to quit would sit here until something made a noise, which is
        how she ended up leaving a gigabyte of loaded models behind every time she closed.
        """
        preroll = collections.deque(maxlen=PREROLL_CHUNKS)
        collected = []
        speaking = False
        silent_chunks = 0
        self.peak = self.floor
        waited = 0

        while True:
            chunk = self.read()
            if chunk is None:
                raise MicrophoneError("El micrófono dejó de entregar audio")

            if stopped is not None and stopped():
                return None

            if paused is not None and paused():
                preroll.clear()
                collected.clear()
                speaking = False
                continue

            loudness = level(chunk)
            self.peak = max(self.peak, loudness)

            if loudness > self.threshold:
                if not speaking:
                    speaking = True
                    collected.extend(preroll)   # keep the run-up to the first word
                silent_chunks = 0
            elif speaking:
                silent_chunks += 1
            else:
                # Quiet: let the floor drift towards the room as it is now, slowly enough
                # that a pause inside a sentence cannot drag it up onto the speech itself
                self.floor = 0.95 * self.floor + 0.05 * loudness
                preroll.append(chunk)
                waited += 1
                if waited > self.max_chunks * 10:
                    return None            # nothing for a very long time; let the caller breathe

            if speaking:
                collected.append(chunk)
                if silent_chunks >= self.silent_limit or len(collected) >= self.max_chunks:
                    return np.concatenate(collected)

    def close(self):
        self.process.terminate()
        try:
            self.process.wait(timeout=2)
        except subprocess.TimeoutExpired:
            self.process.kill()


# ---------------------------------------------------------------- hearing her name


def fold(word):
    """Lowercase and unaccented — how two spellings of the same word get compared."""
    stripped = unicodedata.normalize("NFD", word.lower())
    return "".join(c for c in stripped if unicodedata.category(c) != "Mn")


def tokenise(text):
    """The words of [text], each paired with the plain form used for matching.

    The original is kept because it is what she ends up hearing: folding the whole sentence
    would hand her brain "cantame una cancion alegre", stripped of every accent, and file that
    in her memory as the thing that was said.
    """
    tokens = []
    word = ""
    for character in text:
        if character.isalnum():
            word += character
        elif word:
            tokens.append((fold(word), word))
            word = ""
    if word:
        tokens.append((fold(word), word))
    return tokens


def wake_split(text):
    """Splits [text] into (woken, rest).

    Whisper writes her name half a dozen ways, so the match is on the shape of the word and
    not its spelling. Everything up to and including her name is the summons; whatever
    follows is the request, which is what makes "hey Miku, canta algo" one breath instead of
    two.
    """
    tokens = tokenise(text)
    for index, (plain, _) in enumerate(tokens):
        if not any(plain.startswith(token) or (token.startswith(plain) and len(plain) >= 4)
                   for token in WAKE_TOKENS):
            continue

        # Only count it near the start: her name in the middle of a sentence is her being
        # talked about, not being called
        if index > 2 and not all(p in WAKE_LEADS for p, _ in tokens[:index]):
            continue

        return True, " ".join(original for _, original in tokens[index + 1:]).strip()
    return False, ""


# ---------------------------------------------------------------- transcription


def load_model(model_name):
    from faster_whisper import WhisperModel

    return WhisperModel(model_name, device="cpu", compute_type="int8")


def transcribe_with(model, audio, language):
    segments, _ = model.transcribe(
        audio, language=language, vad_filter=True, initial_prompt=NAME_PROMPT,
    )
    return " ".join(segment.text.strip() for segment in segments).strip()


def transcribe(audio, model_name, language):
    return transcribe_with(load_model(model_name), audio, language)


# ---------------------------------------------------------------- resident modes


def say(payload):
    print(json.dumps(payload), flush=True)


def note(message):
    """Anything worth reading later.

    Goes to stderr, which the app now keeps in a file. An always-on microphone that reports
    nothing is a black box: when it burns CPU or wakes up at the wrong moment there is no way
    to find out why except to guess.
    """
    print(message, file=sys.stderr, flush=True)


def serve(args):
    """Stays resident with the model loaded, one turn per line of stdin.

    Loading Whisper takes several seconds, which is most of the wait between finishing a
    sentence and hearing an answer. Paying it once at startup instead of once per turn is
    what makes talking to her feel like talking rather than like submitting a form.

    With --wake it also listens on its own and says when it hears her name. The gate model is
    a small one because it runs on every sentence spoken anywhere near the machine, while the
    good model only runs on the sentences that turn out to be for her.
    """
    model = load_model(args.model)
    gate = load_model(args.wake_model) if args.wake and args.wake_model != args.model else model
    print("listo", file=sys.stderr, flush=True)

    orders = queue.Queue()

    def read_stdin():
        for line in sys.stdin:
            orders.put(line.strip())
        orders.put("quit")

    threading.Thread(target=read_stdin, daemon=True).start()

    state = {"paused": False, "wanted": False, "running": True}

    def drain_orders(block):
        # Blocking for a good while when there is nothing to do, rather than waking twenty
        # times a second to find the queue still empty
        try:
            while True:
                order = orders.get(timeout=1.0) if block else orders.get_nowait()
                if order == "quit":
                    state["running"] = False
                elif order == "pause":
                    state["paused"] = True
                elif order == "resume":
                    state["paused"] = False
                elif order == "listen":
                    state["wanted"] = True
                    state["paused"] = False
                block = False
        except queue.Empty:
            pass

    microphone = None
    try:
        while state["running"]:
            drain_orders(block=not (args.wake or state["wanted"]))
            if not state["running"]:
                break
            if not args.wake and not state["wanted"]:
                continue

            if microphone is None:
                try:
                    microphone = Microphone(args.device, args.silence, args.max_seconds)
                except MicrophoneError as problem:
                    say({"event": "heard", "text": "", "reason": f"micrófono: {problem}"})
                    state["wanted"] = False
                    continue

            def paused():
                # Orders keep arriving while a sentence is being recorded, and this runs
                # every hundred milliseconds, so it doubles as the place to read them
                drain_orders(False)
                return state["paused"]

            try:
                audio = microphone.utterance(paused=paused,
                                             stopped=lambda: not state["running"])
            except MicrophoneError as problem:
                microphone.close()
                microphone = None
                if state["wanted"]:
                    say({"event": "heard", "text": "", "reason": f"micrófono: {problem}"})
                    state["wanted"] = False
                continue

            if not state["running"]:
                break

            if audio is None or audio.size / RATE < 0.3:
                if state["wanted"]:
                    say({"event": "heard", "text": "",
                         "reason": (f"no se detectó voz (fondo {microphone.floor:.4f}, "
                                    f"pico {microphone.peak:.4f}, "
                                    f"umbral {microphone.threshold:.4f})")})
                    state["wanted"] = False
                continue

            if state["wanted"]:
                state["wanted"] = False
                said = transcribe_with(model, audio, args.language)
                say({"event": "heard", "text": said,
                     "reason": "" if said else
                     f"se oyeron {audio.size / RATE:.1f}s pero no se entendió nada"})
                continue

            # Nobody asked for this one: it is only interesting if she was called
            started = time.monotonic()
            heard = transcribe_with(gate, audio, args.language)
            woken, rest = wake_split(heard)
            note(f"oído ({audio.size / RATE:.1f}s, {(time.monotonic() - started) * 1000:.0f} ms, "
                 f"fondo {microphone.floor:.4f}): {heard[:80]!r}"
                 f"{' -> LA LLAMAN' if woken else ''}")
            if not woken:
                continue

            if not rest:
                say({"event": "wake"})
                continue

            # Called and asked in the same breath. Re-read it with the good model, since the
            # gate only had to be sure of her name and this has to be sure of everything else.
            said = transcribe_with(model, audio, args.language) if gate is not model else heard
            _, command = wake_split(said)
            say({"event": "command", "text": command or rest})
    finally:
        if microphone is not None:
            microphone.close()


def listen_once(device, silence_seconds, max_seconds, report=False):
    microphone = Microphone(device, silence_seconds, max_seconds)
    try:
        if report:
            print(f"ruido de fondo: {microphone.floor:.5f}", file=sys.stderr)
            print(f"umbral de voz:  {microphone.threshold:.5f}", file=sys.stderr)
        if microphone.floor > SUSPICIOUS_FLOOR:
            print(
                f"aviso: el nivel de reposo es altísimo ({microphone.floor:.3f}). Casi seguro "
                "estás grabando un monitor de la salida en vez del micrófono, o la ganancia de "
                "entrada está al máximo. Mira 'listen.py --list-sources'.",
                file=sys.stderr,
            )
        audio = microphone.utterance()
        measured = {"noise_floor": microphone.floor, "threshold": microphone.threshold,
                    "peak": microphone.peak}
        return (audio if audio is not None else np.array([], dtype=np.float32)), measured
    finally:
        microphone.close()


def list_sources():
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


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--model", default="small", help="tamaño del modelo whisper")
    parser.add_argument("--language", default="es")
    parser.add_argument("--device", default=None, help="fuente de audio concreta")
    parser.add_argument("--silence", type=float, default=0.7,
                        help="segundos de silencio que cierran la grabación")
    parser.add_argument("--max-seconds", type=float, default=14.0)
    parser.add_argument("--serve", action="store_true",
                        help="queda residente con el modelo cargado, una frase por línea")
    parser.add_argument("--wake", action="store_true",
                        help="escucha siempre y avisa al oír su nombre")
    parser.add_argument("--wake-model", default="tiny",
                        help="modelo con el que vigila su nombre (barato, corre siempre)")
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
        audio, measured = listen_once(args.device, args.silence, args.max_seconds,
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
