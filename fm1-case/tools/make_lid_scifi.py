"""Cut the sci-fi hull detailing into the engraved-logo lid. usage: make_lid_scifi.py lid_body.stl lid_body.stl.pkl out.stl"""
import os, pickle, sys
import numpy as np, trimesh, manifold3d as mf
sys.path.insert(0, os.path.dirname(__file__))
import scifi

def to_mf(m):
    return mf.Manifold(mf.Mesh(vert_properties=np.asarray(m.vertices, np.float32), tri_verts=np.asarray(m.faces, np.uint32)))

def prism(poly, z0, z1):
    parts = poly.geoms if hasattr(poly, 'geoms') else [poly]
    cs = mf.CrossSection([np.asarray(r.coords)[:-1] for g in parts for r in [g.exterior] + list(g.interiors)], mf.FillRule.EvenOdd)
    return mf.Manifold.extrude(cs, z1 - z0).translate([0, 0, z0])

lid = trimesh.load(sys.argv[1], process=True)
logo, face = pickle.load(open(sys.argv[2], 'rb'))
minx, miny, maxx, maxy = face.bounds
res = scifi.design(face, logo, (minx + maxx) / 2, (miny + maxy) / 2)
body = to_mf(lid)
v0 = body.volume()
cut = 0.0
for depth, g in res.items():
    body = body - prism(g.buffer(0), -1.0, depth)
out = body.to_mesh()
B = trimesh.Trimesh(np.asarray(out.vert_properties)[:, :3], np.asarray(out.tri_verts), process=True)
print('watertight', B.is_watertight, 'volume', round(v0, 1), '->', round(B.volume, 1), 'faces', len(B.faces), 'zmin', B.bounds[0][2])
B.export(sys.argv[3])
