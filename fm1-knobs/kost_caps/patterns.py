"""Procedural relief patterns.

Each pattern is f(theta, s) -> height in [0, 1], where theta is the angle around the cap
(radians) and s the arc length above the band (mm). All of them repeat an integer number of
times around the cap, so there is no seam at theta = 0 / 2*pi.
"""
import numpy as np

TAU = 2 * np.pi


def _tri(x):
    """Triangle wave, period 1, 0 at integers, 1 at half-integers."""
    return 1 - np.abs(1 - 2 * np.mod(x, 1.0))


def _smooth(x):
    x = np.clip(x, 0, 1)
    return x * x * (3 - 2 * x)


def waves(th, s):
    """Diagonal wavy ridges, like wind-blown sand."""
    ph = 10 * th + TAU * s / 3.2 + 0.9 * np.sin(TAU * s / 6.0 + 3 * th)
    return 0.5 + 0.5 * np.sin(ph)


def knurl(th, s, n=18):
    """Diamond knurl: two opposite helices make a grid of square pyramids."""
    pitch = TAU * 4.6 / n
    a = _tri(n * th / TAU + s / pitch)
    b = _tri(n * th / TAU - s / pitch)
    return 2 * np.minimum(np.minimum(a, b), 0.5)


def _maze(nx, ny, seed=7):
    """Perfect maze on an nx-by-ny grid that wraps in x. Returns open passages E[x,y] (to x+1) and N[x,y] (to y+1)."""
    rng = np.random.default_rng(seed)
    east = np.zeros((nx, ny), bool)
    north = np.zeros((nx, ny), bool)
    seen = np.zeros((nx, ny), bool)
    stack = [(0, 0)]
    seen[0, 0] = True
    while stack:
        x, y = stack[-1]
        nbrs = []
        for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1)):
            xx, yy = (x + dx) % nx, y + dy
            if 0 <= yy < ny and not seen[xx, yy]:
                nbrs.append((dx, dy, xx, yy))
        if not nbrs:
            stack.pop()
            continue
        dx, dy, xx, yy = nbrs[rng.integers(len(nbrs))]
        if dx == 1: east[x, y] = True
        elif dx == -1: east[xx, y] = True
        elif dy == 1: north[x, y] = True
        else: north[x, yy] = True
        seen[xx, yy] = True
        stack.append((xx, yy))
    return east, north


_NX, _CELL = 22, 1.3
_NY = 8
_EAST, _NORTH = _maze(_NX, _NY)


def labyrinth(th, s, wall=0.38):
    """Raised maze walls on a 22-cell grid around the cap."""
    gx = np.mod(th / TAU * _NX, _NX)
    gy = np.clip(s / _CELL, 0, _NY - 1e-9)
    cx, cy = np.floor(gx).astype(int) % _NX, np.floor(gy).astype(int)
    fx, fy = gx - np.floor(gx), gy - np.floor(gy)
    w = TAU * 4.6 / _NX  # cell width in mm, to measure distances in mm
    big = 1e9
    # walls of this cell: west = not east[cx-1], east = not east[cx], south = not north[cy-1], north = not north[cy]
    d_w = np.where(~_EAST[(cx - 1) % _NX, cy], fx * w, big)
    d_e = np.where(~_EAST[cx, cy], (1 - fx) * w, big)
    south_open = np.where(cy > 0, _NORTH[cx, np.maximum(cy - 1, 0)], False)
    d_s = np.where(~south_open, fy * _CELL, big)
    d_n = np.where(~_NORTH[cx, cy], (1 - fy) * _CELL, big)
    # corner posts so wall ends join cleanly
    dcx = np.minimum(fx, 1 - fx) * w
    dcy = np.minimum(fy, 1 - fy) * _CELL
    d_c = np.hypot(dcx, dcy)
    d = np.minimum.reduce([d_w, d_e, d_s, d_n, d_c])
    return 1 - _smooth(d / wall)


def _pnoise(th, s, seed, terms=6):
    """Smooth noise, periodic in theta (integer angular frequencies)."""
    rng = np.random.default_rng(seed)
    v = np.zeros(np.broadcast(th, s).shape)
    for _ in range(terms):
        k = rng.integers(1, 5)
        f = rng.uniform(0.15, 0.6)
        v += np.sin(k * th + TAU * f * s + rng.uniform(0, TAU)) / terms
    return v


def wood(th, s):
    """Wood grain: wavy vertical fibres with a couple of knots."""
    warp = 1.6 * _pnoise(th, s, seed=3)
    for kc, sc in ((1.3, 2.0), (4.2, 4.5)):
        dth = np.angle(np.exp(1j * (th - kc)))
        d2 = (dth * 4.6) ** 2 + (s - sc) ** 2
        warp += 1.2 * np.exp(-d2 / 1.2)
    v = 0.5 + 0.5 * np.cos(TAU * (22 * th / TAU + warp))
    return v ** 1.5


def herringbone(th, s, cols=12, pitch=1.1):
    """Columns of slanted ribs, alternating direction (a braid / fishbone look)."""
    g = th / TAU * cols
    col = np.floor(g)
    fx = g - col
    sign = np.where(np.mod(col, 2) == 0, 1.0, -1.0)
    ribs = 0.5 + 0.5 * np.cos(TAU * (s / pitch + sign * fx * 0.9))
    edge = _smooth(np.minimum(fx, 1 - fx) / 0.12)  # groove between columns
    return ribs * edge


def honeycomb(th, s, n=14):
    """Hexagonal tiles separated by grooves."""
    a = 1.0  # lattice units: n tiles around
    x = th / TAU * n
    y = s / (TAU * 4.6 / n)
    h = np.sqrt(3) / 2
    row = np.round(y / h)
    best = np.full(np.broadcast(x, y).shape, np.inf)
    for dr in (-1, 0, 1):
        rr = row + dr
        off = np.where(np.mod(rr, 2) == 0, 0.0, 0.5)
        cx = np.round(x - off) + off
        for dc in (-1, 0, 1):
            px, py = x - (cx + dc), y - rr * h
            # hexagon (pointy-top) distance
            ax, ay = np.abs(px), np.abs(py)
            dh = np.maximum(ax, ax * 0.5 + ay * np.sqrt(3) / 2)
            best = np.minimum(best, dh)
    return _smooth((0.5 - best) / 0.14)


def flutes(th, s, n=16):
    """Vertical fluting: rounded ribs with deep channels, like a classical column."""
    return np.abs(np.sin(n * th / 2)) ** 0.6


def dots(th, s, n=16, pitch=1.55, rb=0.62):
    """Staggered hemispherical bumps."""
    w = TAU * 4.6 / n
    x = th / TAU * n
    y = s / pitch
    row = np.round(y)
    best = np.full(np.broadcast(x, y).shape, np.inf)
    for dr in (-1, 0, 1):
        rr = row + dr
        off = np.where(np.mod(rr, 2) == 0, 0.0, 0.5)
        cx = np.round(x - off) + off
        d = np.hypot((x - cx) * w, (y - rr) * pitch)
        best = np.minimum(best, d)
    return np.sqrt(np.clip(1 - (best / rb) ** 2, 0, 1))


PATTERNS = {
    "waves": waves,
    "knurl": knurl,
    "labyrinth": labyrinth,
    "wood": wood,
    "herringbone": herringbone,
    "honeycomb": honeycomb,
    "flutes": flutes,
    "dots": dots,
}


# --- bud: Gray-Scott reaction-diffusion ("coral" regime) on a grid that wraps around the cap ---
_BUD_NT, _BUD_NS = 320, 180          # cells around / along; cell ~0.09 mm at r 4.6
_BUD_CELL = TAU * 4.6 / _BUD_NT
_BUD_FILE = __import__("pathlib").Path(__file__).resolve().parents[1] / "assets/bud_rd.npy"


def _gray_scott(nt=_BUD_NT, ns=_BUD_NS, steps=9000, seed=11):
    rng = np.random.default_rng(seed)
    u = np.ones((ns, nt))
    v = np.zeros((ns, nt))
    for _ in range(40):  # random seed patches
        i, j = rng.integers(ns), rng.integers(nt)
        u[np.ix_(np.arange(i - 2, i + 3) % ns, np.arange(j - 2, j + 3) % nt)] = 0.5
        v[np.ix_(np.arange(i - 2, i + 3) % ns, np.arange(j - 2, j + 3) % nt)] = 0.25
    du, dv, f, k = 0.16, 0.08, 0.0545, 0.062

    def lap(a):
        return np.roll(a, 1, 0) + np.roll(a, -1, 0) + np.roll(a, 1, 1) + np.roll(a, -1, 1) - 4 * a

    for _ in range(steps):
        uvv = u * v * v
        u += du * lap(u) - uvv + f * (1 - u)
        v += dv * lap(v) + uvv - (f + k) * v
    v = (v - v.min()) / (v.max() - v.min())
    return v.astype(np.float32)


def _bud_map():
    if not _BUD_FILE.exists():
        np.save(_BUD_FILE, _gray_scott())
    return np.load(_BUD_FILE)


_BUD = None


def bud(th, s):
    """Crinkly, coral-like bud surface: labyrinth of curled ridges from a reaction-diffusion simulation."""
    global _BUD
    if _BUD is None:
        _BUD = _bud_map()
    th, s = np.broadcast_arrays(th, s)
    x = np.mod(th / TAU * _BUD_NT, _BUD_NT)
    y = np.clip(s / _BUD_CELL, 0, _BUD_NS - 1.001)
    x0, y0 = np.floor(x).astype(int), np.floor(y).astype(int)
    fx, fy = x - x0, y - y0
    x1, y1 = (x0 + 1) % _BUD_NT, y0 + 1
    m = _BUD
    val = (m[y0, x0] * (1 - fx) * (1 - fy) + m[y0, x1] * fx * (1 - fy)
           + m[y1, x0] * (1 - fx) * fy + m[y1, x1] * fx * fy)
    return np.clip(val, 0.0, 1.0)


PATTERNS["bud"] = bud
