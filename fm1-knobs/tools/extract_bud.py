"""One-off: outline of the bud photo (black background) -> assets/bud_silhouette.json.

Usage: python3 tools/extract_bud.py photo.jpg [stem_row]
The photo is the owner's reference picture; only the outline is kept. Loose hairs are removed by a
morphological opening, the stem is cut off where the outline narrows below 35 % of the widest row
near the bottom, and the half-width (left/right average) is smoothed.
"""
import json
import sys
from pathlib import Path

import numpy as np
from PIL import Image
from scipy import ndimage as nd

src = Path(sys.argv[1])
img = np.asarray(Image.open(src).convert("L")).astype(float)
h_img = img.shape[0]
mask = img > 40
mask[int(h_img * 0.72):] = False                      # below this: holder, never bud
mask = nd.binary_closing(mask, structure=np.ones((5, 5)))
r = 22
y, x = np.ogrid[-r:r + 1, -r:r + 1]
mask = nd.binary_opening(mask, structure=(x * x + y * y) <= r * r)   # drops hairs thinner than ~44 px
lab, n = nd.label(mask)
mask = lab == (np.argmax(nd.sum(mask, lab, range(1, n + 1))) + 1)
mask = nd.binary_fill_holes(mask)

rows = np.where(mask.any(1))[0]
top = rows.min()
half = np.array([(np.ptp(np.where(mask[i])[0]) + 1) / 2 if mask[i].any() else 0.0 for i in range(h_img)])
wmax = half.max()
i_max = int(np.argmax(half))
below = np.where((np.arange(h_img) > i_max) & (half < 0.35 * wmax))[0]
bottom = int(sys.argv[2]) if len(sys.argv) > 2 else int(below.min())   # where the stem starts

prof = nd.gaussian_filter1d(half[top:bottom + 1], 75, mode="nearest")  # macro outline only: a dent
# revolved would ring the whole bud; the lumps come from the relief
prof[0] = 0.0
n_out = 161
t = np.linspace(0, 1, n_out)                           # 0 = bottom of the bud, 1 = tip
rows_t = bottom - t * (bottom - top)
w = np.interp(rows_t, np.arange(top, bottom + 1), prof)
w /= w.max()
# proportions from the unsmoothed outline: its widest row is the tips of the clusters, like bud_outer
out = {"source": src.name, "aspect": (bottom - top) / (2 * wmax),
       "t": np.round(t, 4).tolist(), "w": np.round(w, 4).tolist()}
dst = Path(__file__).resolve().parents[1] / "assets/bud_silhouette.json"
dst.write_text(json.dumps(out))
print(f"rows {top}..{bottom}, widest at {i_max}, aspect {out['aspect']:.3f} -> {dst}")
