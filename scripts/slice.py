#!/usr/bin/env python3
"""Cuts her sprites out of the character sheets.

Every frame she has was once cropped by hand, and the coordinates were not written down
anywhere — so adding one animation meant working out the grid again from scratch. This is that
knowledge, written down: the sheet, the row, the columns, and what the frames are called.

Adding an animation is three lines in CUTS below and one run of this script.

    slice.py                recorta todo lo que hay en CUTS
    slice.py --grid miku4   enseña la rejilla de una hoja, con números de fila
    slice.py --check        avisa de sprites que el código pide y no existen

The cell is fixed at 32x36 and frames are never trimmed. That matters more than it looks: her
anchor is the bottom centre of the cell, so two frames of the same animation only line up if
both keep the full cell, empty space included. Trim them and she bobs.
"""

import argparse
import re
import shutil
import sys
from collections import namedtuple
from pathlib import Path

from PIL import Image

# Las hojas viven dentro del proyecto: estaban en ~/Descargas, que no viaja con él, así que
# un clon en otra máquina no podía recortar un solo sprite.
SHEETS = Path(__file__).resolve().parent.parent / "sprites-src" / "hojas"
OUT = Path(__file__).resolve().parent.parent / "sprites-src"
SPRITE_KT = (Path(__file__).resolve().parent.parent
             / "shared/src/main/kotlin/com/yelbi/miku/core/Sprite.kt")

# Where the apps actually read them from. Both platforms carry their own copy, and keeping
# them in step by hand is how a new animation gets sliced, declared, and then crashes on
# startup because nobody remembered the second folder.
DESTINATIONS = [
    Path(__file__).resolve().parent.parent / "desktop/src/main/resources/sprites",
    Path(__file__).resolve().parent.parent / "androidApp/src/main/assets/sprites",
]

CELL_WIDTH = 32
CELL_HEIGHT = 36

Cut = namedtuple("Cut", "sheet row cols name numbered mirror")


def cut(sheet, row, first, last, name, numbered=True, mirror=None):
    """One row of a sheet.

    [mirror] names a flipped copy to write alongside it. Her art is drawn per direction rather
    than mirrored, which is better — but several of these rows exist facing one way only, and a
    left-facing sprite shown while she walks right is worse than a flipped one.
    """
    return Cut(sheet, row, (first, last), name, numbered, mirror)


# Where every frame she has actually comes from.
#
# This was recovered rather than remembered: the originals were cropped by hand and the
# coordinates went with them, so each existing sprite was matched back against every position
# of every sheet to find out where it had been cut from. The ones marked "en uso" reproduce
# the current files byte for byte, which is the only way to know the map is right.
#
# Rows are numbered from 1, the way the eye counts them looking at the sheet.
CUTS = [
    # --- miku.png (4 x 8): andar y correr -------------------------------------- en uso ---
    cut("miku.png", 1, 1, 4, "walk_front"),
    cut("miku.png", 2, 1, 1, "stand_left", numbered=False),
    cut("miku.png", 3, 1, 1, "stand_right", numbered=False),
    cut("miku.png", 4, 1, 4, "walk_back"),

    # --- miku6.png (8 x 6): sustos, ánimos, sentarse, hablar ------------------- en uso ---
    cut("miku6.png", 1, 1, 3, "surprise_front"),
    cut("miku6.png", 2, 1, 3, "surprise_left"),
    cut("miku6.png", 3, 1, 4, "cheer_front"),
    cut("miku6.png", 5, 1, 4, "sit"),
    cut("miku6.png", 5, 6, 7, "talk"),

    # --- miku6.png: lo que quedaba libre ------------------------------------------------
    # Fila 4: de pie de lado con el pelo moviéndose. No es un saludo — se llamó así al
    # principio mirando la hoja de lejos, y es una pose de estar quieta, que resulta ser
    # bastante más útil: el sprite de estar de pie era un único frame congelado.
    # Fila 4: un SEGUNDO ciclo de andar, no una pose de estar quieta. Se llamó "sway" y se
    # usó como pose de reposo, y el resultado fue justo lo que parece: mueve las piernas sin
    # avanzar. Ahora es lo que es, un andar alternativo.
    cut("miku6.png", 4, 1, 4, "stroll_left"),
    cut("miku6.png", 4, 5, 8, "stroll_right"),
    cut("miku6.png", 6, 1, 4, "idle_front"),

    # --- miku4.png (4 x 10): una hoja entera sin tocar ----------------------------------
    # Mismo estilo y misma escala que miku.png, comprobado poniendo una fila al lado de otra
    cut("miku4.png", 2, 1, 3, "worry_front"),
    cut("miku4.png", 3, 1, 3, "fluster_front"),
    cut("miku4.png", 6, 1, 4, "downcast_left", mirror="downcast_right"),
    # Ojo con el sentido: estas dos filas están dibujadas mirando a la DERECHA, al revés que
    # las de andar. Nombrarlas al revés hizo que caminara de espaldas con el puerro en la mano.
    cut("miku4.png", 7, 1, 4, "idle_right", mirror="idle_left"),
    cut("miku4.png", 8, 1, 3, "hold_sit"),
    cut("miku4.png", 9, 1, 3, "startle_left", mirror="startle_right"),
    cut("miku4.png", 10, 1, 4, "carry_right", mirror="carry_left"),
]

# Frames that are not in any sheet: they were edited by hand at some point and the source is
# gone. Listed so --check does not keep reporting them as missing from the map.
HAND_MADE = (
    "eat", "perch", "run_left", "run_right", "sing", "walk_left", "walk_right",
)


def cell(sheet, column, row):
    """One cell of [sheet], counting from 1 as the eye does."""
    left = (column - 1) * CELL_WIDTH
    top = (row - 1) * CELL_HEIGHT
    return sheet.crop((left, top, left + CELL_WIDTH, top + CELL_HEIGHT))


def empty(image):
    """True when nothing is drawn — a short row padded out to the full grid."""
    alpha = image.getchannel("A") if image.mode == "RGBA" else None
    return alpha is not None and alpha.getbbox() is None


def slice_all(only=None):
    OUT.mkdir(parents=True, exist_ok=True)
    opened = {}
    written = skipped = 0

    for name_of_sheet, row, (first, last), name, numbered, mirror in CUTS:
        if only and only not in name:
            continue

        path = SHEETS / name_of_sheet
        if not path.is_file():
            print(f"falta la hoja {path}", file=sys.stderr)
            continue

        sheet = opened.setdefault(name_of_sheet, Image.open(path).convert("RGBA"))
        columns, rows = sheet.width // CELL_WIDTH, sheet.height // CELL_HEIGHT
        if row > rows or last > columns:
            print(f"{name}: la hoja solo tiene {columns}x{rows} celdas", file=sys.stderr)
            continue

        index = 0
        for column in range(first, last + 1):
            frame = cell(sheet, column, row)
            if empty(frame):
                skipped += 1
                continue
            frame.save(OUT / (f"{name}_{index}.png" if numbered else f"{name}.png"))
            if mirror:
                flipped = frame.transpose(Image.FLIP_LEFT_RIGHT)
                flipped.save(OUT / (f"{mirror}_{index}.png" if numbered else f"{mirror}.png"))
                written += 1
            index += 1
            written += 1
        espejo = f" + {mirror}" if mirror else ""
        print(f"  {name:16s}{espejo:17s} {index} frames  ({name_of_sheet} fila {row})")

    print(f"\n{written} frames escritos en {OUT}"
          + (f", {skipped} celdas vacías saltadas" if skipped else ""))


def show_grid(stem):
    matches = sorted(SHEETS.glob(f"{stem}*.png"))
    if not matches:
        sys.exit(f"No encuentro ninguna hoja que empiece por '{stem}' en {SHEETS}")

    for path in matches:
        sheet = Image.open(path).convert("RGBA")
        columns, rows = sheet.width // CELL_WIDTH, sheet.height // CELL_HEIGHT
        spare_w = sheet.width % CELL_WIDTH
        spare_h = sheet.height % CELL_HEIGHT
        print(f"{path.name}: {sheet.width}x{sheet.height} -> {columns} col x {rows} filas"
              + (f"  (sobran {spare_w}x{spare_h} px: ¿otra celda?)" if spare_w or spare_h else ""))

        for row in range(1, rows + 1):
            marks = "".join(
                "." if empty(cell(sheet, column, row)) else "#"
                for column in range(1, columns + 1)
            )
            taken = [c.name for c in CUTS if c.sheet == path.name and c.row == row]
            print(f"  fila {row:2d}  {marks}   {', '.join(taken) if taken else '— sin usar'}")


def wanted_files():
    """The sprite files the code names, in Sprite.kt order."""
    if not SPRITE_KT.is_file():
        sys.exit(f"No encuentro {SPRITE_KT}")
    return re.findall(r'"([a-z0-9_]+\.png)"', SPRITE_KT.read_text())


def deploy():
    """Copies what the code asks for into both apps."""
    wanted = wanted_files()
    missing = [n for n in wanted if not (OUT / n).is_file()]
    if missing:
        print(f"\nno copio nada: faltan {len(missing)} sprites que Sprite.kt nombra",
              file=sys.stderr)
        for name in missing[:8]:
            print(f"  {name}", file=sys.stderr)
        return 1

    for destination in DESTINATIONS:
        destination.mkdir(parents=True, exist_ok=True)
        for name in wanted:
            shutil.copyfile(OUT / name, destination / name)
        # Anything the code no longer names would just be dead weight in the package
        for stale in destination.glob("*.png"):
            if stale.name not in set(wanted):
                stale.unlink()
        print(f"  {len(wanted)} sprites -> {destination.relative_to(Path.cwd())}"
              if destination.is_relative_to(Path.cwd()) else
              f"  {len(wanted)} sprites -> {destination}")
    return 0


def check():
    """Every sprite the code names, and whether the file is there."""
    if not SPRITE_KT.is_file():
        sys.exit(f"No encuentro {SPRITE_KT}")

    wanted = wanted_files()
    missing = [name for name in wanted if not (OUT / name).is_file()]
    spare = sorted({p.name for p in OUT.glob("*.png")} - set(wanted))

    print(f"{len(wanted)} sprites nombrados en Sprite.kt")
    if missing:
        print(f"\nFALTAN {len(missing)}:")
        for name in missing:
            print(f"  {name}")
    else:
        print("  todos existen")
    if spare:
        print(f"\n{len(spare)} recortados y todavía sin usar en el código:")
        for name in spare:
            print(f"  {name}")
    return 1 if missing else 0


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--grid", metavar="HOJA",
                        help="enseña la rejilla de una hoja y qué filas están cogidas")
    parser.add_argument("--check", action="store_true",
                        help="comprueba que existe todo lo que el código nombra")
    parser.add_argument("--only", metavar="NOMBRE",
                        help="recorta solo los cortes cuyo nombre contenga esto")
    parser.add_argument("--no-deploy", action="store_true",
                        help="no copiar a las carpetas de recursos de las apps")
    args = parser.parse_args()

    if args.grid:
        show_grid(args.grid)
    elif args.check:
        sys.exit(check())
    else:
        slice_all(args.only)
        if not args.no_deploy:
            print()
            sys.exit(deploy())


if __name__ == "__main__":
    main()
