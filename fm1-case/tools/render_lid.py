"""Render the lid (body black, logo red) from outside. usage: render_lid.py body.stl logo.stl out.png"""
import sys, numpy as np, trimesh
from PIL import Image
sys.path.insert(0, __import__("os").path.join(__import__("os").path.dirname(__file__), "..", "..", "fm1-knobs"))
import kost_caps.render as R

def render2(v, t, cols, size, elev, azim):
    v = np.asarray(v, float) - v.mean(0)
    v = v * np.array([1, -1, -1])               # look at the face (print-pose z=0 side)
    p = v @ (R._rot("x", elev) @ R._rot("z", azim)).T
    sc = size * 0.46 / np.abs(p[:, :2]).max()
    xy = p[:, :2] * sc + size / 2
    tri, tz = xy[t], p[:, 2][t]
    n = np.cross(p[t][:, 1] - p[t][:, 0], p[t][:, 2] - p[t][:, 0]); n /= np.linalg.norm(n, axis=1, keepdims=True) + 1e-12
    L = np.array([-0.35, 0.55, 0.76]); L /= np.linalg.norm(L)
    shade = np.clip(n @ L, 0, 1) * 0.65 + 0.35 * np.clip(n[:, 2], 0, 1)
    zb = np.full((size, size), -np.inf); img = np.full((size, size, 3), 0.96)
    for i in np.where(n[:, 2] > 0)[0]:
        a, b, c = tri[i]
        x0, x1 = int(max(min(a[0], b[0], c[0]), 0)), int(min(max(a[0], b[0], c[0]) + 1, size - 1))
        y0, y1 = int(max(min(a[1], b[1], c[1]), 0)), int(min(max(a[1], b[1], c[1]) + 1, size - 1))
        if x1 < x0 or y1 < y0: continue
        d = (b[1] - c[1]) * (a[0] - c[0]) + (c[0] - b[0]) * (a[1] - c[1])
        if abs(d) < 1e-12: continue
        X, Y = np.meshgrid(np.arange(x0, x1 + 1) + 0.5, np.arange(y0, y1 + 1) + 0.5)
        w1 = ((b[1] - c[1]) * (X - c[0]) + (c[0] - b[0]) * (Y - c[1])) / d
        w2 = ((c[1] - a[1]) * (X - c[0]) + (a[0] - c[0]) * (Y - c[1])) / d
        w3 = 1 - w1 - w2
        ins = (w1 >= -1e-6) & (w2 >= -1e-6) & (w3 >= -1e-6)
        z = w1 * tz[i, 0] + w2 * tz[i, 1] + w3 * tz[i, 2]
        sub = zb[y0:y1 + 1, x0:x1 + 1]; m = ins & (z > sub); sub[m] = z[m]
        img[y0:y1 + 1, x0:x1 + 1][m] = cols[i] * shade[i]
    return Image.fromarray((np.flipud(img) * 255).astype(np.uint8))

b = trimesh.load(sys.argv[1]); l = trimesh.load(sys.argv[2])
v = np.vstack([b.vertices, l.vertices]); t = np.vstack([b.faces, l.faces + len(b.vertices)])
cols = np.vstack([np.tile([0.22, 0.22, 0.24], (len(b.faces), 1)), np.tile([0.95, 0.05, 0.2], (len(l.faces), 1))])
size = 1100
ims = [render2(v, t, cols, size, e, a) for e, a in ((0, 180), (-35, 200))]
w = Image.new("RGB", (size * 2, size), "white"); w.paste(ims[0], (0, 0)); w.paste(ims[1], (size, 0))
w.save(sys.argv[3])
