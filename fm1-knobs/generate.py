"""Generate the KOST FM-1 cap set: STL per cap, a 3MF plate, fit rings, renders, preview models.

    python generate.py            # full resolution
    python generate.py --fast     # coarse, for tests
"""
import argparse, base64, json, pathlib, struct, sys
import numpy as np
import trimesh
import fast_simplification
from PIL import Image, ImageDraw

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from kost_caps.params import CapParams, bud_params
from kost_caps.build import build_cap, build_fit_ring
from kost_caps.threemf import write_3mf
from kost_caps.render import render

HERE = pathlib.Path(__file__).resolve().parent
NAMES = {
    "waves": ("Волны", "Waves"), "knurl": ("Накатка", "Knurl"), "labyrinth": ("Лабиринт", "Labyrinth"),
    "wood": ("Дерево", "Wood"), "herringbone": ("Ёлочка", "Herringbone"), "honeycomb": ("Соты", "Honeycomb"),
    "flutes": ("Каннелюры", "Flutes"), "dots": ("Пупырышки", "Dots"),
    "bud": ("Шишка", "Bud"),
}
BARREL = {"H95": ("9,5 мм", CapParams(height=9.5)), "H91": ("9,1 мм", CapParams(height=9.1))}
# the bud: 20.5 mm keeps the photo's proportions (Ø10.4); 16 mm is the same bud, squatter
SIZES = {"bud": {"H205": ("20,5 мм", bud_params(20.5)), "H160": ("16 мм", bud_params(16.0))}}
FIT_BORES = (6.20, 6.30, 6.40, 6.50, 6.60, 6.70)   # printed holes come out smaller than drawn


def decimate(m: trimesh.Trimesh, max_faces: int) -> trimesh.Trimesh:
    if len(m.faces) <= max_faces:
        return m
    v, f = fast_simplification.simplify(m.vertices, m.faces, 1 - max_faces / len(m.faces))
    return trimesh.Trimesh(v, f)


def write_bin(m: trimesh.Trimesh, path: pathlib.Path):
    """Preview model, JSON {"b64": ...} (the artifact host serves no .bin) of the bytes:
    uint32 nV, uint32 nF, float32 V[nV*3], float32 N[nV*3], uint32 F[nF*3].
    Normals are smoothed only across edges under 35 deg, so engraved letters keep crisp edges."""
    s = trimesh.graph.smooth_shade(m, angle=np.radians(35))
    v = np.asarray(s.vertices, np.float32)
    n = np.asarray(s.vertex_normals, np.float32)
    f = np.asarray(s.faces, np.uint32)
    raw = struct.pack("<II", len(v), len(f)) + v.tobytes() + n.tobytes() + f.tobytes()
    path.write_text(json.dumps({"b64": base64.b64encode(raw).decode()}))


def side_view(m: trimesh.Trimesh, size: int) -> np.ndarray:
    r = decimate(m, 90_000)
    # opening down, seen slightly from above, logo (theta = 0) facing the camera
    return render(np.asarray(r.vertices), np.asarray(r.faces), size=size, elev=-72, azim=-90,
                  color=(0.78, 0.78, 0.80), scale=size / max(19.0, m.bounds[1, 2] + 4.0))


def label(img: np.ndarray, text: str) -> np.ndarray:
    im = Image.fromarray(img)
    ImageDraw.Draw(im).text((10, 8), text, fill=(40, 40, 40))
    return np.asarray(im)


def main(argv=None):
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", default=str(HERE / "out"))
    ap.add_argument("--preview", default=str(HERE / "preview"))
    ap.add_argument("--fast", action="store_true")
    ap.add_argument("--patterns", default=",".join(NAMES))   # every cap type, the bud included
    a = ap.parse_args(argv)
    out, prev = pathlib.Path(a.out), pathlib.Path(a.preview)
    (out / "renders").mkdir(parents=True, exist_ok=True)
    (prev / "models").mkdir(parents=True, exist_ok=True)
    res = dict(n_theta=240, n_u=100) if a.fast else dict(n_theta=540, n_u=200)
    keys = a.patterns.split(",")
    plate, sheet, manifest = [], [], []
    for key in keys:
        tiles = []
        sizes = SIZES.get(key, BARREL)
        for tag, (_, params) in sizes.items():
            # the bud is twice as tall along its profile and has finer detail
            m = build_cap(key, params, **(dict(res, n_u=2 * res["n_u"]) if params.shape == "bud" else res))
            assert m.is_watertight, (key, tag)
            m.export(out / f"{key}_{tag}.stl")
            # the bud has much finer relief (pods, pistils): it keeps more of its faces in the preview
            write_bin(decimate(m, 160_000 if params.shape == "bud" else 60_000), prev / "models" / f"{key}_{tag}.json")
            plate.append((f"{NAMES[key][0]} {sizes[tag][0]}", m))
            tiles.append(label(side_view(m, 360), f"{NAMES[key][1]} {tag}"))
            print(f"{key:12s} {tag}: {len(m.faces):7d} faces, volume {m.volume:6.1f} mm3", flush=True)
        row = np.hstack(tiles)
        Image.fromarray(row).save(out / "renders" / f"{key}.png")
        sheet.append(row)
        manifest.append({"key": key, "ru": NAMES[key][0], "en": NAMES[key][1],
                         "sizes": [{"tag": t, "label": lab} for t, (lab, _) in sizes.items()]})
    # plate: 6 columns, 14 mm pitch, opening down (as built); objects named "Волны 9,5 мм" etc.
    write_3mf(out / "plate_caps.3mf",
              [(name, m, (14.0 * (i % 6), -14.0 * (i // 6))) for i, (name, m) in enumerate(plate)])
    rings = [build_fit_ring(d, marks=k + 1) for k, d in enumerate(FIT_BORES)]
    trimesh.util.concatenate([r.copy().apply_translation([12.0 * k, 0, 0]) for k, r in enumerate(rings)]).export(
        out / "fit_rings.stl")
    write_3mf(out / "fit_rings.3mf",
              [(f"Тест Ø{d:.2f}".replace(".", ",") + f" ({k + 1} насеч.)", r, (12.0 * k, 0.0))
               for k, (d, r) in enumerate(zip(FIT_BORES, rings))])
    # contact sheet: two patterns per row
    pad = [np.full_like(sheet[0], 255)] if len(sheet) % 2 else []
    rows = sheet + pad
    Image.fromarray(np.vstack([np.hstack(rows[i:i + 2]) for i in range(0, len(rows), 2)])).save(
        out / "renders" / "contact_sheet.png")
    (prev / "models" / "index.json").write_text(json.dumps(manifest, ensure_ascii=False, indent=1))


if __name__ == "__main__":
    main()
