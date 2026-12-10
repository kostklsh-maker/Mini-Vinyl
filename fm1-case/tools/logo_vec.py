"""Red graffiti logo (photo/JPEG on white) -> shapely MultiPolygon in mm (y up, centred at 0,0)."""
import numpy as np
from PIL import Image
from scipy import ndimage as nd
from shapely.geometry import Polygon, MultiPolygon
from shapely.ops import unary_union
from skimage import measure


def logo_polygons(path, height_mm, smooth_px=0.8, simplify_mm=0.02, min_area_mm2=0.12):
    im = np.asarray(Image.open(path).convert("RGB")).astype(float)
    r, g, b = im[..., 0], im[..., 1], im[..., 2]
    red = np.clip((r - np.maximum(g, b) - 40) / 100.0, 0, 1)     # 0 on white/grey, 1 on the red ink
    red = nd.gaussian_filter(red, smooth_px)
    red = np.pad(red, 2)
    cs = measure.find_contours(red, 0.5)
    ys, xs = np.where(red > 0.5)
    scale = height_mm / (ys.max() - ys.min())
    cy, cx = (ys.max() + ys.min()) / 2, (xs.max() + xs.min()) / 2
    rings = []
    for c in cs:
        if len(c) < 4:
            continue
        pts = np.c_[(c[:, 1] - cx) * scale, -(c[:, 0] - cy) * scale]   # image row down -> y up
        p = Polygon(pts).buffer(0)
        if p.area > 0:
            rings.append(p)
    # even-odd nesting: a ring inside an odd number of others is a hole
    rings.sort(key=lambda p: -p.area)
    shape = Polygon()
    for p in rings:
        shape = shape.symmetric_difference(p)
    shape = shape.buffer(0).simplify(simplify_mm, preserve_topology=True)
    geoms = shape.geoms if hasattr(shape, "geoms") else [shape]
    geoms = [g for g in geoms if g.area >= min_area_mm2]
    return MultiPolygon(geoms), scale
