"""KOST logo outline as shapely geometry, scaled to a letter height in mm."""
import json, pathlib
from shapely.geometry import Polygon
from shapely.ops import unary_union
from shapely import affinity

LOGO_JSON = pathlib.Path(__file__).resolve().parents[1] / "assets/kost_logo.json"


def load_logo(height: float = 3.0):
    """Union of the glyphs; baseline at y=0, left edge at x=0, cap height == `height` mm."""
    rings = [Polygon(r) for r in json.loads(LOGO_JSON.read_text())["rings"]]
    rings = [r if r.is_valid else r.buffer(0) for r in rings]
    # rings nested inside another ring are counters (holes): even-odd fill
    shape = None
    for r in sorted(rings, key=lambda p: -p.area):
        shape = r if shape is None else (shape.difference(r) if shape.contains(r) else shape.union(r))
    x0, y0, x1, y1 = shape.bounds
    s = height / (y1 - y0)
    shape = affinity.translate(shape, -x0, -y0)
    return affinity.scale(shape, s, s, origin=(0, 0))
