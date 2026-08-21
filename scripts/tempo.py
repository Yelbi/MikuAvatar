#!/usr/bin/env python3
"""Reads a track's tempo and length, so her performance can follow the music.

Prints one JSON object: {"bpm": 128.0, "duration": 214.3}

The tempo comes from the onset envelope rather than from any tag: files are
tagged inconsistently or not at all, and what matters here is what the audio
actually does. Autocorrelating the envelope over the plausible beat range and
taking the strongest lag is enough to make an animation feel locked to a song,
which is a far lower bar than transcribing one.

    tempo.py <archivo>
"""

import json
import subprocess
import sys

import numpy as np

RATE = 22_050
HOP = 512                       # ~23 ms per analysis frame
MIN_BPM, MAX_BPM = 70, 200      # anything outside this is a counting error, not a song


def decode(path: str) -> np.ndarray:
    """The whole track as mono float samples, via ffmpeg."""
    process = subprocess.run(
        [
            "ffmpeg", "-v", "error", "-i", path,
            "-f", "s16le", "-ac", "1", "-ar", str(RATE), "-",
        ],
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
    )
    if process.returncode != 0 or not process.stdout:
        raise SystemExit(f"No pude leer el audio: {process.stderr.decode(errors='replace')[:200]}")

    return np.frombuffer(process.stdout, dtype=np.int16).astype(np.float32) / 32768.0


def onset_envelope(samples: np.ndarray) -> np.ndarray:
    """How much louder each frame is than the one before it — where beats show up."""
    frames = len(samples) // HOP
    if frames < 8:
        return np.array([], dtype=np.float32)

    energy = np.sqrt(
        (samples[: frames * HOP].reshape(frames, HOP) ** 2).mean(axis=1) + 1e-12
    )
    # Only rises count: a beat is an attack, and decay would smear the peaks
    rising = np.diff(energy, prepend=energy[0])
    rising[rising < 0] = 0
    return rising - rising.mean()


def estimate_bpm(envelope: np.ndarray) -> float | None:
    if envelope.size < 64:
        return None

    correlation = np.correlate(envelope, envelope, mode="full")[envelope.size - 1:]
    frames_per_second = RATE / HOP

    low = int(frames_per_second * 60 / MAX_BPM)
    high = min(int(frames_per_second * 60 / MIN_BPM), correlation.size - 1)
    if high <= low:
        return None

    lag = low + int(np.argmax(correlation[low:high]))
    if lag <= 0:
        return None

    bpm = 60.0 * frames_per_second / lag

    # Half and double time are the same rhythm; settle on the danceable octave
    while bpm < 90:
        bpm *= 2
    while bpm > 180:
        bpm /= 2
    return round(bpm, 1)


def duration(path: str) -> float | None:
    process = subprocess.run(
        [
            "ffprobe", "-v", "error",
            "-show_entries", "format=duration",
            "-of", "default=noprint_wrappers=1:nokey=1", path,
        ],
        capture_output=True, text=True,
    )
    try:
        return round(float(process.stdout.strip()), 2)
    except ValueError:
        return None


def main() -> None:
    if len(sys.argv) < 2:
        sys.exit(__doc__)

    path = sys.argv[1]
    try:
        bpm = estimate_bpm(onset_envelope(decode(path)))
    except SystemExit:
        raise
    except Exception:
        bpm = None

    print(json.dumps({"bpm": bpm, "duration": duration(path)}))


if __name__ == "__main__":
    main()
