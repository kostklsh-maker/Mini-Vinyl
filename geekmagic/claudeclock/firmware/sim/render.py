"""PPM из симулятора -> PNG и общая витрина screens.png (увеличение ×2, без сглаживания пикселей)."""
import sys
from pathlib import Path

try:
    from PIL import Image
except ImportError:
    sys.exit("для PNG нужен Pillow (pip install pillow); PPM-файлы уже лежат в sim/out")

out = Path(sys.argv[1] if len(sys.argv) > 1 else "sim/out")
files = sorted(out.glob("*.ppm"))
shots = []
for f in files:
    im = Image.open(f).convert("RGB")
    im.resize((480, 480), Image.NEAREST).save(f.with_suffix(".png"))
    shots.append(im)
main = [Image.open(out / n).convert("RGB") for n in ("1_clock.ppm", "2_forecast.ppm", "3_claude.ppm")
        if (out / n).exists()]
if main:
    sheet = Image.new("RGB", (30 + len(main) * 510, 540), (38, 38, 44))
    for i, im in enumerate(main):
        sheet.paste(im.resize((480, 480), Image.NEAREST), (30 + i * 510, 30))
    sheet.save(out / "screens.png")
print(f"PNG: {len(files)} шт. в {out}")
