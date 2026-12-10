"""New lid: engravings on the outer face filled, red KOST logo inlaid (separate part), in print pose."""
import pickle, sys
import numpy as np, trimesh, manifold3d as mf
from shapely.geometry import MultiPolygon, Polygon, box
from shapely import affinity
from shapely.ops import unary_union
sys.path.insert(0, __import__('os').path.dirname(__file__))
from logo_vec import logo_polygons

DEPTH = 0.64            # 4 layers of 0.16 mm
LOGO_H = 72.0

def to_mf(m):
    return mf.Manifold(mf.Mesh(vert_properties=np.asarray(m.vertices, np.float32),
                               tri_verts=np.asarray(m.faces, np.uint32)))

def to_tm(x):
    g = x.to_mesh()
    return trimesh.Trimesh(np.asarray(g.vert_properties)[:, :3], np.asarray(g.tri_verts), process=True)

def prism(poly, z0, z1):
    parts = poly.geoms if hasattr(poly, 'geoms') else [poly]
    cs = mf.CrossSection([np.asarray(r.coords)[:-1] for g in parts
                          for r in [g.exterior] + list(g.interiors)], mf.FillRule.EvenOdd)
    return mf.Manifold.extrude(cs, z1 - z0).translate([0, 0, z0])

lid = trimesh.load(sys.argv[1])                         # print pose: outer face on z = 0
sec = lid.section(plane_origin=[0, 0, 0.1], plane_normal=[0, 0, 1])
rings = sorted((Polygon(e[:, :2]).buffer(0) for e in sec.discrete), key=lambda p: -p.area)
region = Polygon()
for r in rings:                               # even-odd: the engravings are holes in the face
    region = region.symmetric_difference(r)
face = max(region.geoms if hasattr(region, 'geoms') else [region], key=lambda p: p.area)
print('face', round(face.area, 1), [round(b, 1) for b in face.bounds], 'engravings', len(face.interiors))

# 1) fill the engravings: their outlines grown 0.5 mm, from below the plate to 0.35 mm, then cut at z = 0
holes = unary_union([Polygon(h).buffer(0.5) for h in face.interiors]).intersection(Polygon(face.exterior).buffer(-0.6))
assert holes.area > 0
body = to_mf(lid) + prism(holes, -1.0, 0.35)
body = body ^ mf.Manifold.cube([400, 400, 200]).translate([-100, -100, 0])

# 2) logo: centred on the face, upright and readable from outside (seen from below: mirror x)
logo, scale = logo_polygons(sys.argv[2], LOGO_H)
minx, miny, maxx, maxy = face.bounds          # centre of the face's bounding box
cx, cy = (minx + maxx) / 2, (miny + maxy) / 2
logo = affinity.scale(logo, xfact=-1, yfact=1, origin=(0, 0))
logo = affinity.translate(logo, cx, cy)
logo = MultiPolygon([g for g in (logo.geoms if hasattr(logo, 'geoms') else [logo])])
margin = Polygon(face.exterior).buffer(-3.0)
assert margin.contains(logo), 'logo does not fit'
print('logo', [round(b, 1) for b in logo.bounds], 'parts', len(logo.geoms), 'area', round(logo.area, 1))

body = body - prism(logo, -1.0, DEPTH)
ink = prism(logo, 0.0, DEPTH)
B, L = to_tm(body), to_tm(ink)
print('body', B.is_watertight, round(B.volume, 1), 'logo', L.is_watertight, round(L.volume, 1),
      'expected', round(logo.area * DEPTH, 1))
B.export(sys.argv[3]); L.export(sys.argv[4])
pickle.dump((logo, face), open(sys.argv[3] + '.pkl', 'wb'))
