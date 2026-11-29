#!/usr/bin/env python3
"""Генерирует сглаженные шрифты для TFT_eSPI (формат .vlw) прямо в C-массивы.

    python tools/make_fonts.py            -> firmware/src/fonts.h

Шрифт Inter (лицензия SIL OFL 1.1, https://rsms.me/inter/). Кириллица включена.
Формат .vlw: заголовок 6×int32 (big-endian), затем 7×int32 на глиф, затем
по байту прозрачности на пиксель каждого глифа. Так его читает
TFT_eSPI::loadMetrics() из Extensions/Smooth_font.cpp.
"""

from __future__ import annotations

import argparse
import struct
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

FONT_DIRS = [Path("/usr/share/fonts/opentype/inter"), Path("C:/Windows/Fonts"),
             Path.home() / "Library/Fonts", Path("/Library/Fonts")]

CYR = "".join(chr(c) for c in range(0x410, 0x450)) + "Ёё"
FULL = "".join(chr(c) for c in range(0x21, 0x7F)) + "°−–—«»…·№" + CYR
DIGITS = "0123456789"

# имя в коде, файл, размер в пикселях, набор символов
FONTS = [
    ("F_TIME", "InterDisplay-SemiBold.otf", 76, DIGITS + ":"),
    ("F_BIG", "InterDisplay-SemiBold.otf", 40, DIGITS + "+-−°%.,:"),
    ("F_NUM", "InterDisplay-SemiBold.otf", 30, DIGITS + "+-−°%.,:—"),
    ("F_MID", "Inter-SemiBold.otf", 19, FULL),
    ("F_TXT", "Inter-Medium.otf", 15, FULL),
    ("F_SM", "Inter-Medium.otf", 12, FULL),
]


def find_font(name: str) -> Path:
    for d in FONT_DIRS:
        if (d / name).is_file():
            return d / name
    raise SystemExit(f"не найден шрифт {name}; положите файлы Inter в одну из папок: {FONT_DIRS}")


def vlw(font: ImageFont.FreeTypeFont, size: int, chars: str) -> bytes:
    glyphs = []
    for ch in sorted(set(chars), key=ord):
        left, top, right, bottom = font.getbbox(ch, anchor="ls")
        w, h = max(0, right - left), max(0, bottom - top)
        img = Image.new("L", (max(w, 1), max(h, 1)), 0)
        if w and h:
            ImageDraw.Draw(img).text((-left, -top), ch, font=font, fill=255, anchor="ls")
        advance = round(font.getlength(ch))
        glyphs.append((ord(ch), w, h, advance, -top, left, img.tobytes()[: w * h]))
    ascent = max(g[4] for g in glyphs)                     # выше всех (Й, Ё)
    descent = max(g[2] - g[4] for g in glyphs)             # ниже всех (у, р, д)
    out = struct.pack(">6i", len(glyphs), 11, size, 0, ascent, descent)
    for code, w, h, adv, dy, dx, _ in glyphs:
        out += struct.pack(">7i", code, h, w, adv, dy, dx, 0)
    for g in glyphs:
        out += g[6]
    return out


def c_array(name: str, data: bytes) -> str:
    rows = [", ".join(f"0x{b:02x}" for b in data[i:i + 24]) for i in range(0, len(data), 24)]
    return f"const uint8_t {name}[] PROGMEM = {{  // {len(data)} байт\n  " + ",\n  ".join(rows) + "\n};\n"


def main() -> None:
    here = Path(__file__).resolve().parent.parent
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", default=str(here / "firmware/src/fonts.h"))
    out = Path(ap.parse_args().out)
    parts = ["// Сгенерировано tools/make_fonts.py — не править руками.\n"
             "// Шрифт Inter, SIL Open Font License 1.1 (https://rsms.me/inter/).\n"
             "#pragma once\n#include <stdint.h>\n#ifndef PROGMEM\n#define PROGMEM\n#endif\n\n"]
    total = 0
    for name, file, size, chars in FONTS:
        data = vlw(ImageFont.truetype(str(find_font(file)), size), size, chars)
        total += len(data)
        parts.append(c_array(name, data))
    out.write_text("\n".join(parts), encoding="utf-8")
    print(f"{out}: {len(FONTS)} шрифтов, {total // 1024} КБ во флеше")


if __name__ == "__main__":
    main()
