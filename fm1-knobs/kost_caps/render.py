"""Tiny software renderer (z-buffer + Lambert shading) for preview PNGs."""
import numpy as np


def _rot(ax, deg):
    a = np.radians(deg)
    c, s = np.cos(a), np.sin(a)
    return {"x": np.array([[1, 0, 0], [0, c, -s], [0, s, c]]),
            "z": np.array([[c, -s, 0], [s, c, 0], [0, 0, 1]])}[ax]


def render(v, t, size=400, elev=-60, azim=30, flip=False, color=(0.75, 0.8, 0.55), scale=None,
           center=None):
    """RGB uint8 image of mesh (v, t), camera on +z after rotation. `scale` = pixels per mm."""
    v = np.asarray(v, float) - (np.asarray(center, float) if center is not None else v.mean(0))
    if flip:
        v = v * np.array([1, -1, -1])
    p = v @ (_rot("x", elev) @ _rot("z", azim)).T
    sc = scale if scale else size * 0.42 / np.abs(p[:, :2]).max()
    xy = p[:, :2] * sc + size / 2
    tri, tz = xy[t], p[:, 2][t]
    n = np.cross(p[t][:, 1] - p[t][:, 0], p[t][:, 2] - p[t][:, 0])
    n /= np.linalg.norm(n, axis=1, keepdims=True) + 1e-12
    L = np.array([-0.35, 0.55, 0.76])
    L /= np.linalg.norm(L)
    shade = np.clip(n @ L, 0, 1) * 0.7 + 0.3 * np.clip(n[:, 2], 0, 1)
    zb = np.full((size, size), -np.inf)
    img = np.full((size, size, 3), 0.95)
    col = np.asarray(color)
    for i in np.where(n[:, 2] > 0)[0]:
        a, b, c = tri[i]
        x0, x1 = int(max(min(a[0], b[0], c[0]), 0)), int(min(max(a[0], b[0], c[0]) + 1, size - 1))
        y0, y1 = int(max(min(a[1], b[1], c[1]), 0)), int(min(max(a[1], b[1], c[1]) + 1, size - 1))
        if x1 < x0 or y1 < y0:
            continue
        d = (b[1] - c[1]) * (a[0] - c[0]) + (c[0] - b[0]) * (a[1] - c[1])
        if abs(d) < 1e-12:
            continue
        X, Y = np.meshgrid(np.arange(x0, x1 + 1) + 0.5, np.arange(y0, y1 + 1) + 0.5)
        w1 = ((b[1] - c[1]) * (X - c[0]) + (c[0] - b[0]) * (Y - c[1])) / d
        w2 = ((c[1] - a[1]) * (X - c[0]) + (a[0] - c[0]) * (Y - c[1])) / d
        w3 = 1 - w1 - w2
        inside = (w1 >= -1e-6) & (w2 >= -1e-6) & (w3 >= -1e-6)
        z = w1 * tz[i, 0] + w2 * tz[i, 1] + w3 * tz[i, 2]
        sub = zb[y0:y1 + 1, x0:x1 + 1]
        m = inside & (z > sub)
        sub[m] = z[m]
        img[y0:y1 + 1, x0:x1 + 1][m] = col * shade[i]
    return (np.flipud(img) * 255).astype(np.uint8)
