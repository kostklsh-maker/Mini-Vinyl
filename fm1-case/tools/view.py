"""view.py mesh.stl out.png dx dy dz [upx upy upz] [size] [crop: cx cy cz radius]"""
import sys, numpy as np, trimesh
from PIL import Image
a = sys.argv
m = trimesh.load(a[1]); d = np.array(list(map(float, a[3:6]))); d /= np.linalg.norm(d)
up = np.array(list(map(float, a[6:9]))) if len(a) > 8 else np.array([0, 0, 1.0])
size = int(a[9]) if len(a) > 9 else 1200
cx = np.array(list(map(float, a[10:13]))) if len(a) > 12 else m.vertices.mean(0)
rad = float(a[13]) if len(a) > 13 else np.abs(m.vertices - cx).max()
r = np.cross(up, d); r /= np.linalg.norm(r); u = np.cross(d, r)
R = np.stack([r, u, d])                    # camera at +d looking toward -d
p = (m.vertices - cx) @ R.T
t = m.faces
sc = size / 2 / rad
xy = p[:, :2] * sc + size / 2
tri, tz = xy[t], p[:, 2][t]
n = np.cross(p[t][:, 1] - p[t][:, 0], p[t][:, 2] - p[t][:, 0]); n /= np.linalg.norm(n, axis=1, keepdims=True) + 1e-12
L = np.array([-0.4, 0.5, 0.77]); L /= np.linalg.norm(L)
shade = np.clip(n @ L, 0, 1) * 0.7 + 0.3 * np.clip(n[:, 2], 0, 1)
zb = np.full((size, size), -np.inf); img = np.full((size, size), 0.96)
for i in np.where(n[:, 2] > 0)[0]:
    A, B, C = tri[i]
    x0, x1 = int(max(min(A[0], B[0], C[0]), 0)), int(min(max(A[0], B[0], C[0]) + 1, size - 1))
    y0, y1 = int(max(min(A[1], B[1], C[1]), 0)), int(min(max(A[1], B[1], C[1]) + 1, size - 1))
    if x1 < x0 or y1 < y0: continue
    D = (B[1] - C[1]) * (A[0] - C[0]) + (C[0] - B[0]) * (A[1] - C[1])
    if abs(D) < 1e-12: continue
    X, Y = np.meshgrid(np.arange(x0, x1 + 1) + 0.5, np.arange(y0, y1 + 1) + 0.5)
    w1 = ((B[1] - C[1]) * (X - C[0]) + (C[0] - B[0]) * (Y - C[1])) / D
    w2 = ((C[1] - A[1]) * (X - C[0]) + (A[0] - C[0]) * (Y - C[1])) / D
    w3 = 1 - w1 - w2
    ins = (w1 >= -1e-6) & (w2 >= -1e-6) & (w3 >= -1e-6)
    z = w1 * tz[i, 0] + w2 * tz[i, 1] + w3 * tz[i, 2]
    sub = zb[y0:y1 + 1, x0:x1 + 1]; mm = ins & (z > sub); sub[mm] = z[mm]
    img[y0:y1 + 1, x0:x1 + 1][mm] = shade[i]
Image.fromarray((np.flipud(img) * 255).astype(np.uint8)).save(a[2])
