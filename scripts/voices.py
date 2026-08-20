#!/usr/bin/env python3
"""Browses and installs piper voices from the rhasspy/piper-voices catalogue.

The catalogue is laid out as language / locale / speaker / quality, so this walks
it one level at a time rather than downloading an index: the recursive listing is
paginated and truncates silently, which is worse than an extra request.

    voices.py list                      idiomas disponibles
    voices.py list es                   locales de ese idioma
    voices.py list es/es_MX             voces de ese locale
    voices.py list es/es_MX/claude      calidades de esa voz
    voices.py install es/es_MX/claude/high
"""

import json
import sys
import urllib.request
from pathlib import Path

TREE = "https://huggingface.co/api/models/rhasspy/piper-voices/tree/main"
FILES = "https://huggingface.co/rhasspy/piper-voices/resolve/main"
DESTINATION = Path.home() / ".local/share/miku-voices"


def fetch(url: str) -> list[dict]:
    with urllib.request.urlopen(url, timeout=30) as response:
        return json.load(response)


def entries(path: str = "") -> list[str]:
    url = f"{TREE}/{path}" if path else TREE
    try:
        listing = fetch(url)
    except Exception as problem:
        sys.exit(f"No pude leer el catálogo: {problem}")
    return sorted(
        item["path"].split("/")[-1]
        for item in listing
        if item.get("type") == "directory"
    )


def show(path: str) -> None:
    found = entries(path)
    if not found:
        sys.exit(f"No hay nada bajo '{path}'. ¿Ruta correcta?")

    depth = len([p for p in path.split("/") if p])
    what = ["idiomas", "locales", "voces", "calidades"][min(depth, 3)]
    singular = {"idiomas": "idioma", "locales": "locale", "voces": "voz", "calidades": "calidad"}[what]
    print(f"{what.capitalize()} en '{path or 'la raíz'}':")
    for name in found:
        print(f"  {path + '/' if path else ''}{name}")

    if depth == 3:
        print(f"\nInstala una con:  ./miku.sh --voice-install {path}/<calidad>")
    else:
        print(f"\nSigue bajando con:  ./miku.sh --voice-list {path or '<idioma>'}"
              f"{'/<' + singular + '>' if path else ''}")


def install(path: str) -> None:
    parts = [p for p in path.split("/") if p]
    if len(parts) != 4:
        sys.exit("Hace falta la ruta completa: idioma/locale/voz/calidad\n"
                 "Por ejemplo: es/es_MX/claude/high")

    _, locale, speaker, quality = parts
    name = f"{locale}-{speaker}-{quality}"
    DESTINATION.mkdir(parents=True, exist_ok=True)

    for suffix in (".onnx", ".onnx.json"):
        url = f"{FILES}/{path}/{name}{suffix}"
        target = DESTINATION / f"{name}{suffix}"
        print(f"Descargando {name}{suffix}...")
        try:
            urllib.request.urlretrieve(url, target)
        except Exception as problem:
            target.unlink(missing_ok=True)
            sys.exit(f"No se pudo descargar {url}: {problem}")

    print(f"\nInstalada en {DESTINATION / (name + '.onnx')}")
    print(f"Pruébala:  ./miku.sh --voice {name} 1.15")
    print("Y cuando te guste, ponla en ~/.config/miku-avatar/config.properties:")
    print(f"  voice.model={DESTINATION / (name + '.onnx')}")


def main() -> None:
    if len(sys.argv) < 2:
        sys.exit(__doc__)

    command = sys.argv[1]
    argument = sys.argv[2] if len(sys.argv) > 2 else ""

    if command == "list":
        show(argument.strip("/"))
    elif command == "install":
        install(argument.strip("/"))
    else:
        sys.exit(__doc__)


if __name__ == "__main__":
    main()
