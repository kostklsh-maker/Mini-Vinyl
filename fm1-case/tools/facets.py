"""Generative lid surface: orbital rings around the logo, crystalline facet plating on the wings.

Every feature is a narrow recess (the lid prints face down). Designed in outside-view
coordinates (u right, v up, origin = logo centre); the right wing is generated and mirrored.
design(face, logo, cx, cy, seed) -> {depth: polygon in print coordinates}
"""
import numpy as np
from scipy.spatial import Delaunay
from shapely.geometry import Point, Polygon, LineString, MultiLineString, box
from shapely import affinity
from shapely.ops import unary_union, polygonize

D1, D2, D3 = 0.32, 0.48, 0.64
LINE = 0.7
R_CORE, R_ORBIT, R_FIELD = 42.6, 46.3, 50.0


def band(geom, w):
    return geom.buffer(w / 2, cap_style="round", join_style="mitre", mitre_limit=2.5)


def arc(r, a0, a1, n=64):
    t = np.radians(np.linspace(a0, a1, n))
    return LineString(np.c_[r * np.cos(t), r * np.sin(t)])


def wing_region(face_out):
    right = face_out.intersection(box(0, -200, 200, 200))
    return right.difference(Point(0, 0).buffer(R_FIELD, 256))


def facets(region, rng, step=15.0, jit=3.0):
    """Irregular facet polygons covering `region`."""
    pts = []
    minx, miny, maxx, maxy = region.bounds
    inner = region.buffer(-4.5)
    for j, y in enumerate(np.arange(miny - step, maxy + step, step * np.sqrt(3) / 2)):
        for x in np.arange(minx - step, maxx + step, step):
            p = (x + (step / 2 if j % 2 else 0) + rng.uniform(-jit, jit), y + rng.uniform(-jit, jit))
            if inner.contains(Point(p)):
                pts.append(p)
    ring = region.exterior
    for t in np.arange(0, ring.length, step * 0.8):
        q = ring.interpolate(t)
        pts.append((q.x, q.y))
    pts = np.array(pts)
    tri = Delaunay(pts)
    edges = set()
    for s in tri.simplices:
        if not region.buffer(0.5).contains(Polygon(pts[s]).centroid):
            continue
        for a, b in ((s[0], s[1]), (s[1], s[2]), (s[2], s[0])):
            edges.add((min(a, b), max(a, b)))
    lines = [LineString([pts[a], pts[b]]) for a, b in edges]
    boundary = region.exterior.buffer(0.3)
    inner_lines = [l for l in lines if not boundary.contains(l)]
    rng.shuffle(inner_lines)
    keep = inner_lines[: int(len(inner_lines) * 0.55)]              # merge triangles into plates
    net = unary_union(keep + [region.exterior]).intersection(region.buffer(0.01))
    polys = [p for p in polygonize(net) if p.area > 4]
    return keep, polys


def fill_facet(poly, rng, f):
    k = rng.random()
    if poly.area < 28:
        return
    if k < 0.34:                                                    # fins along the longest edge
        c = np.array(poly.exterior.coords)
        e = np.diff(c, axis=0)
        d = e[np.argmax(np.hypot(*e.T))]
        d = d / np.hypot(*d)
        n = np.array([-d[1], d[0]])
        ins = poly.buffer(-1.6)
        if ins.is_empty:
            return
        ctr = np.array(ins.centroid.coords[0])
        for s in np.arange(-30, 30, 2.1):
            seg = LineString([ctr + n * s - d * 40, ctr + n * s + d * 40]).intersection(ins)
            for g in getattr(seg, "geoms", [seg]):
                if g.length > 2.5:
                    f[D3].append(band(g, 0.8))
    elif k < 0.64:                                                   # inset frame
        ins = poly.buffer(-1.7, join_style="mitre")
        for g in getattr(ins, "geoms", [ins]):
            if not g.is_empty and g.area > 8:
                f[D1].append(band(g.exterior, 0.6))
    elif k < 0.8:                                                   # node
        p = poly.buffer(-3.2).representative_point() if not poly.buffer(-3.2).is_empty else None
        if p is not None:
            f[D2].append(Point(p).buffer(2.4, 48).difference(Point(p).buffer(1.75, 48)))
            f[D3].append(Point(p).buffer(0.8, 24))


def orbits(rng, f):
    f[D2].append(band(Point(0, 0).buffer(R_CORE, 256).exterior, 0.8))
    # broken orbit with satellites (right half, mirrored later)
    a = -90.0
    while a < 90:
        L = rng.uniform(10, 34)
        b = min(a + L, 90)
        f[D1].append(band(arc(R_ORBIT, a, b), 0.7))
        end = np.radians(b)
        f[D3].append(Point(R_ORBIT * np.cos(end), R_ORBIT * np.sin(end)).buffer(1.0, 24))
        a = b + rng.uniform(5, 11)
    # short tangential dashes between the core ring and the orbit
    for ang in rng.uniform(-80, 80, 7):
        f[D1].append(band(arc((R_CORE + R_ORBIT) / 2, ang, ang + rng.uniform(3, 7), 12), 0.6))


def design(face, logo, cx, cy, seed=7):
    rng = np.random.default_rng(seed)
    flat = Polygon(face.exterior).buffer(-2.2)
    face_out = affinity.translate(affinity.scale(flat, xfact=-1, origin=(cx, cy)), -cx, -cy)
    face_out = Polygon(face_out.buffer(-1.4).exterior)
    f = {D1: [], D2: [], D3: []}
    region = wing_region(face_out)
    regions = list(getattr(region, "geoms", [region]))
    for reg in regions:
        lines, polys = facets(reg, rng)
        f[D2] += [band(l, LINE) for l in lines]
        f[D2].append(band(reg.exterior, 0.8))
        for p in polys:
            fill_facet(p, rng, f)
    orbits(rng, f)
    res = {}
    core = Point(0, 0).buffer(R_CORE - 0.5, 256)
    for d in (D1, D2, D3):
        g = unary_union(f[d])
        g = unary_union([g, affinity.scale(g, xfact=-1, origin=(0, 0))]).intersection(face_out.buffer(0.4))
        if d != D2:
            g = g.difference(core)
        res[d] = affinity.translate(affinity.scale(g, xfact=-1, origin=(0, 0)), cx, cy)
    lg = logo.buffer(0.8)
    for d in res:
        assert res[d].intersection(lg).area < 1e-6, d
    return res
