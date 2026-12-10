"""Sci-fi hull detailing for the lid's outer face, as recessed features.

Designed in outside-view coordinates (u right, v up, origin = logo centre) and
mirrored on the left/right axis, then mapped to print coordinates (x = cx - u).
design(face, logo) -> {depth_mm: polygon in print coordinates}
"""
import numpy as np
from shapely.geometry import Point, Polygon, LineString, MultiPolygon, box
from shapely import affinity
from shapely.ops import unary_union

D1, D2, D3 = 0.32, 0.48, 0.64          # 2, 3, 4 layers of 0.16 mm
GROOVE = 0.8                            # panel line width
SLOT = 1.0                              # vent slot width


def groove(coords, w=GROOVE, closed=False):
    if closed:
        coords = list(coords) + [coords[0]]
    return LineString(coords).buffer(w / 2, cap_style="round", join_style="mitre", mitre_limit=3)


def ring(r, w=GROOVE, c=(0, 0)):
    return Point(c).buffer(r + w / 2, 128).difference(Point(c).buffer(r - w / 2, 128))


def chamfer_rect(u0, v0, u1, v1, k):
    return [(u0 + k, v0), (u1 - k, v0), (u1, v0 + k), (u1, v1 - k), (u1 - k, v1), (u0 + k, v1), (u0, v1 - k), (u0, v0 + k)]


def slot(p, q, w=SLOT):
    return LineString([p, q]).buffer(w / 2, cap_style="round")


def wing():
    """Features for the right wing (u > 0); the left wing is its mirror."""
    f = {D1: [], D2: [], D3: []}
    # panel dividers from the medallion to the border, with a 45-degree kink
    for s in (1, -1):
        f[D2].append(groove([(43.5, s * 12.5), (66, s * 12.5), (69, s * 15.5), (90, s * 15.5)]))
    # mid pod: chamfered outline + horizontal vent grille (fuselage intake)
    f[D2].append(groove(chamfer_rect(49, -8.5, 74.5, 8.5, 3.5), closed=True))
    for v in (-5.2, -2.6, 0, 2.6, 5.2):
        f[D3].append(slot((53.5, v), (70, v)))
    f[D1] += [Point(51.8, s * 6.3).buffer(0.7, 24) for s in (1, -1)]
    f[D1] += [Point(71.8, s * 6.3).buffer(0.7, 24) for s in (1, -1)]
    # upper panel: turbine port
    c = (62.5, 28.5)
    f[D2] += [ring(10.0, c=c), ring(6.6, w=0.7, c=c)]
    f[D1].append(Point(c).buffer(2.4, 48))
    for a in np.radians(np.arange(0, 360, 20) + 10):
        d = np.array([np.cos(a), np.sin(a)])
        f[D1].append(slot(c + 7.5 * d, c + 9.0 * d, w=0.7))
    # conduit from the medallion to the turbine
    f[D2].append(groove([(41.5 * np.cos(np.radians(38)), 41.5 * np.sin(np.radians(38)) + 2.5),
                         (44.0, 33.5), (48.5, 33.5)], w=0.7))
    f[D1].append(ring(1.2, w=0.7, c=(50.0, 33.5)))
    # lower panel: hatch with warning stripes and an access port
    f[D2].append(groove(chamfer_rect(49, -39, 74, -19, 3.0), closed=True))
    for i in range(4):
        u = 52.0 + 3.0 * i
        f[D3].append(slot((u, -35.5), (u + 4.0, -22.5), w=1.2))
    f[D2].append(groove(chamfer_rect(66.5, -35.5, 71.5, -22.5, 1.2), w=0.7, closed=True))
    f[D1] += [Point(51.4, -21.4).buffer(0.7, 24), Point(71.6, -36.6).buffer(0.7, 24)]
    return f


def design(face, logo, cx, cy):
    flat = Polygon(face.exterior).buffer(-2.2)            # stay on the flat part of the face
    keep_out = Point(0, 0).buffer(41.6, 128)              # logo disc (logo max radius 40.2)
    out = {D1: [], D2: [], D3: []}
    # medallion: ring + dial ticks
    out[D2].append(ring(42.6))
    for a in np.radians(np.arange(0, 360, 6)):
        d = np.array([np.cos(a), np.sin(a)])
        t = slot(43.9 * d, 46.2 * d, w=0.7)
        out[D1].append(t)
    # border panel line + rivet rows, in outside coordinates
    border = affinity.translate(affinity.scale(flat, xfact=-1, origin=(cx, cy)), -cx, -cy)
    edge = Polygon(border.exterior).buffer(-1.4)
    out[D2].append(edge.exterior.buffer(GROOVE / 2))
    out[D1] = [t for t in out[D1] if edge.buffer(-1.4).contains(t)]
    inner = edge.buffer(-2.6).exterior
    for t in np.arange(0, inner.length, 9.0):
        p = inner.interpolate(t)
        if abs(p.y) > 40 or abs(p.x) > 76:
            out[D1].append(p.buffer(0.7, 24))
    w = wing()
    for d, polys in w.items():
        g = unary_union(polys)
        out[d] += [g, affinity.scale(g, xfact=-1, origin=(0, 0))]
    res = {}
    allowed = border.buffer(-0.0)
    for d in (D1, D2, D3):
        g = unary_union(out[d]).difference(keep_out) if d != D2 else unary_union(out[d])
        g = g.intersection(allowed)
        # outside coords -> print coords
        g = affinity.translate(affinity.scale(g, xfact=-1, origin=(0, 0)), cx, cy)
        res[d] = g
    # ring groove must not touch the logo
    lg = logo.buffer(0.8)
    for d in res:
        assert not res[d].intersects(lg) or res[d].intersection(lg).area < 1e-6, d
    return res
