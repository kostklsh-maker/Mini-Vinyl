"""Relief of the bud cap, modelled on the reference photo of a cannabis bud.

Layers, all measured on the undisplaced surface and pushed out along its normal:
  nuggets  - big rounded clusters (~2.5 mm) with deep creases between them, teardrop-shaped (point up);
  calyxes  - small pods (~0.8 mm) packed on the nuggets;
  leaves   - a few pointed, serrated sugar leaves lying on the clusters, with a midrib;
  pistils  - curly hairs as thin raised ridges on top of everything.
The relief is never negative (the core keeps the wall over the bore) and the outside is softly
capped at bud_outer, so the cap stays within the FM-1 knob spacing. Frost (trichomes) is left to the
slicer's Fuzzy Skin.
"""
from dataclasses import dataclass, replace

import numpy as np
from scipy.spatial import cKDTree

from .params import CapParams
from .profile import Meridian, bud_outline, bud_scale, bud_top, meridian


@dataclass
class _Grid:
    P: np.ndarray       # (N, 3) undisplaced surface points
    n: np.ndarray       # (N, 3) outward normals
    tm: np.ndarray      # (N, 3) meridian tangents (pointing up the profile)
    tc: np.ndarray      # (N, 3) circumferential tangents
    sc: np.ndarray      # (N,) relief scale 0.3..1 (smaller towards the tip)
    mask: np.ndarray    # (N,)
    area: np.ndarray    # (N,)


def _grid(p: CapParams, m: Meridian, th: np.ndarray) -> _Grid:
    T, I = np.meshgrid(th, np.arange(len(m.u)), indexing="ij")
    c, s = np.cos(T), np.sin(T)
    r, z, nr, nz = m.r[I], m.z[I], m.nr[I], m.nz[I]
    P = np.stack([r * c, r * s, z], -1).reshape(-1, 3)
    n = np.stack([nr * c, nr * s, nz], -1).reshape(-1, 3)
    tm = np.stack([-nz * c, -nz * s, nr], -1).reshape(-1, 3)
    tc = np.stack([-s, c, np.zeros_like(s)], -1).reshape(-1, 3)
    z0 = p.band_top + 0.3
    zt = bud_top(p)
    R_ph = p.bud_outer * bud_outline(np.clip((z - z0) / (zt - z0), 0, 1))
    du = np.gradient(m.u)[I]
    area = r * du * (th[1] - th[0])
    sc = bud_scale(p, R_ph)
    # where the bore pushed the core out past the photo outline (the base), the relief gets smaller,
    # so the outside still narrows towards the band as in the photo
    room = (R_ph - r) / (p.bud_gap * p.bud_relief * sc)
    sc = sc * np.clip(room, 0.35, 1.0)
    # sc depends only on the height: ease it along the profile (~1 mm), else the switch from the
    # small pods at the base to the big clusters shows as a ledge
    from scipy.ndimage import gaussian_filter1d
    sc = np.repeat(gaussian_filter1d(sc[0], 1.0 / np.mean(np.diff(m.u)), mode="nearest")[None, :], len(th), 0)
    return _Grid(P, n, tm, tc, sc.ravel(), m.mask[I].ravel(), area.ravel())


def _poisson(g: _Grid, spacing: float, rng, min_mask=0.3) -> np.ndarray:
    """Greedy dart throwing over grid vertices (area-weighted); spacing scales with g.sc."""
    cand = np.where(g.mask > min_mask)[0]
    w = g.area[cand] / g.area[cand].sum()
    k = min(len(cand), int(6 * g.area[cand].sum() / spacing ** 2))
    order = rng.choice(cand, size=k, replace=False, p=w)
    cell = spacing * 0.3
    grid: dict = {}
    keep = []
    for i in order:
        q = g.P[i]
        sp = spacing * g.sc[i]
        key = tuple(np.floor(q / cell).astype(int))
        rr = int(np.ceil(spacing / cell))
        ok = True
        for dx in range(-rr, rr + 1):
            for dy in range(-rr, rr + 1):
                for dz in range(-rr, rr + 1):
                    for j in grid.get((key[0] + dx, key[1] + dy, key[2] + dz), ()):
                        if np.sum((g.P[j] - q) ** 2) < (0.5 * (sp + spacing * g.sc[j])) ** 2:
                            ok = False
                            break
                    if not ok:
                        break
                if not ok:
                    break
            if not ok:
                break
        if ok:
            keep.append(i)
            grid.setdefault(key, []).append(i)
    return np.array(keep)


def _blobs(g: _Grid, idx: np.ndarray, radius: np.ndarray, height: np.ndarray, up: float, down: float,
           power: float, tilt: np.ndarray, k: int = 8, pointed: bool = False) -> np.ndarray:
    """max over anchors of a dome (1 - t^2)^power, or a pointed pod (1 - t^1.4)^power;
    t = anisotropic distance / radius in the anchor's frame turned by `tilt` (teardrop: up > down)."""
    A = g.P[idx]
    tree = cKDTree(A)
    act = np.where(g.mask > 0)[0]
    _, nb = tree.query(g.P[act], k=min(k, len(idx)))
    o = g.P[act][:, None, :] - A[nb]
    a0 = np.einsum("mkj,mkj->mk", o, g.tm[idx][nb])
    b0 = np.einsum("mkj,mkj->mk", o, g.tc[idx][nb])
    ca, sa = np.cos(tilt[nb]), np.sin(tilt[nb])
    a, b = ca * a0 + sa * b0, -sa * a0 + ca * b0
    R = radius[nb]
    t2 = (a / (R * np.where(a > 0, up, down))) ** 2 + (b / R) ** 2
    if pointed:
        v = height[nb] * np.clip(1 - np.sqrt(t2) ** 1.4, 0, None) ** power
    else:
        v = height[nb] * np.clip(1 - t2, 0, None) ** power
    out = np.zeros(len(g.P))
    out[act] = v.max(axis=1)
    return out


def _leaves(g: _Grid, rng, count: int, base: np.ndarray) -> np.ndarray:
    """Pointed, serrated sugar leaves: flat plates laid over the clusters (so they stand out of the
    creases), the tip lifting away from the bud, a midrib groove down the middle."""
    out = np.zeros(len(g.P))
    cand = np.where((g.mask > 0.9) & (g.sc > 0.45))[0]
    tree = cKDTree(g.P)
    for i in rng.choice(cand, size=count, replace=False, p=g.area[cand] / g.area[cand].sum()):
        L = rng.uniform(1.6, 2.8) * g.sc[i]
        W = rng.uniform(0.6, 1.0) * g.sc[i]
        ang = rng.uniform(-1.1, 1.1)                     # from straight up the meridian
        d = np.cos(ang) * g.tm[i] + np.sin(ang) * g.tc[i]
        e = np.cross(g.n[i], d)
        near = np.array(tree.query_ball_point(g.P[i], L * 1.05))
        o = g.P[near] - g.P[i]
        a, b = o @ d, o @ e
        f = np.clip(a / L, 0, 1)
        hw = 0.5 * W * np.sin(np.pi * np.clip(f + 0.08, 0, 1)) ** 0.8 * (1 - 0.35 * f)
        hw *= 1 + 0.14 * np.sin(2 * np.pi * a / (0.38 * g.sc[i]))      # serrated edge
        # soft rim (~0.07 mm): a hard edge shows as stair steps on the grid
        edge = (np.clip((hw - np.abs(b)) / 0.07, 0, 1) * np.clip((a + 0.05) / 0.07, 0, 1)
                * np.clip((L - a) / 0.07, 0, 1))
        edge = edge * edge * (3 - 2 * edge)
        lift = np.median(base[near]) * 0.8 + 0.12 + 0.22 * f ** 1.5      # plate, tip curls outward
        dome = 0.1 * np.sqrt(np.clip(1 - (b / np.maximum(hw, 1e-6)) ** 2, 0, 1))
        h = (lift + dome - 0.09 * np.exp(-(b / 0.06) ** 2)) * g.sc[i]    # midrib groove
        out[near] = np.maximum(out[near], h * edge)
    return out


def _pistils(p: CapParams, g: _Grid, m: Meridian, th: np.ndarray, rng, count: int) -> np.ndarray:
    """Curly hairs: random walks with drifting curvature, drawn as ridges ~0.38 mm wide, 0.3 high."""
    pts, hts = [], []
    cand = np.where((g.mask > 0.9) & (g.sc > 0.45))[0]
    starts = rng.choice(cand, size=count, replace=False, p=g.area[cand] / g.area[cand].sum())
    nu = len(m.u)
    for i in starts:
        ti, ui = divmod(i, nu)
        t, u = th[ti], m.u[ui]
        phi = rng.uniform(0, 2 * np.pi)
        kap = rng.choice([-1, 1]) * rng.uniform(1.0, 3.0)
        L = rng.uniform(2.0, 4.5)
        h = rng.uniform(0.26, 0.34)
        for _ in range(int(L / 0.04)):
            r = np.interp(u, m.u, m.r)
            if r < 1.0 or np.interp(u, m.u, m.mask) < 0.9:
                break
            pts.append((r * np.cos(t), r * np.sin(t), np.interp(u, m.u, m.z)))
            hts.append(h)
            kap += rng.normal(0, 0.6)
            kap = np.clip(kap, -4.5, 4.5)
            phi += kap * 0.04
            t += 0.04 * np.cos(phi) / r
            u += 0.04 * np.sin(phi)
    pts, hts = np.array(pts), np.array(hts)
    out = np.zeros(len(g.P))
    if len(pts) == 0:
        return out
    dist, j = cKDTree(pts).query(g.P, distance_upper_bound=0.19)
    hit = np.isfinite(dist)
    out[hit] = hts[j[hit]] * np.sqrt(np.clip(1 - (dist[hit] / 0.19) ** 2, 0, 1))
    return out


def _relief(p: CapParams, m: Meridian, th: np.ndarray) -> np.ndarray:
    g = _grid(p, m, th)
    rng = np.random.default_rng(p.bud_seed)
    area = g.area[g.mask > 0.3].sum()
    # nuggets
    nug = _poisson(g, 1.7, rng)
    Rn = rng.uniform(1.05, 1.6, len(nug)) * g.sc[nug]
    hn = rng.uniform(0.6, 1.0, len(nug)) * p.bud_relief * g.sc[nug]
    N = _blobs(g, nug, Rn, hn, up=1.35, down=0.9, power=0.6, tilt=rng.uniform(-0.6, 0.6, len(nug)))
    # calyxes: pointed pods riding on the nuggets
    cal = _poisson(g, 0.6, rng)
    Rc = rng.uniform(0.36, 0.5, len(cal)) * g.sc[cal]
    hc = rng.uniform(0.14, 0.24, len(cal)) * g.sc[cal]
    C = _blobs(g, cal, Rc, hc, up=1.8, down=0.85, power=0.8, tilt=rng.uniform(-0.7, 0.7, len(cal)),
               pointed=True)
    d = np.maximum(N + C, _leaves(g, rng, max(4, int(area / 7)), N))
    d += _pistils(p, g, m, th, rng, max(6, int(area / 3.5)))
    d = d.reshape(len(th), len(m.u)) * m.mask[None, :]
    # inside a concave bend of the profile the normals converge: relief deeper than ~85 % of the
    # bend radius would fold the surface over itself, so it is eased below that depth
    ang = np.unwrap(np.arctan2(np.gradient(m.z), np.gradient(m.r)))
    k = np.gradient(ang) / np.gradient(m.u)          # < 0: bending towards the outside normal
    dmax = np.where(k < -1e-6, 0.85 / np.maximum(-k, 1e-6), 1e3)[None, :]
    d = dmax * np.tanh(d / dmax)
    # soft outer limit: the bud never gets wider than bud_outer
    r_out = m.r[None, :] + d * m.nr[None, :]
    knee = p.bud_outer - 0.3
    capped = np.where(r_out > knee, knee + 0.3 * np.tanh((r_out - knee) / 0.3), r_out)
    fix = m.nr[None, :] > 0.2
    d = np.where(fix, (capped - m.r[None, :]) / np.where(fix, m.nr[None, :], 1), d)
    return np.clip(d, 0, None)


def bud_surface(p: CapParams, n_theta: int, n_u: int):
    """Displaced bud surface (R, Z grids, meridian), with the core's top moved so that the relief
    tops out exactly at p.height."""
    th = np.linspace(0, 2 * np.pi, n_theta, endpoint=False)
    q = replace(p, bud_top=bud_top(p))
    for _ in range(8):
        m = meridian(q, n_u)
        d = _relief(q, m, th)
        Z = m.z[None, :] + d * m.nz[None, :]
        top = max(Z.max(), Z[:, -1].mean())
        err = top - p.height
        if abs(err) < 0.004:
            break
        q = replace(q, bud_top=q.bud_top - err)
    R = m.r[None, :] + d * m.nr[None, :]
    if abs(err) >= 0.004:                       # finish exactly: stretch the bud part above the band
        bt = p.band_top
        Z = np.where(Z > bt, bt + (Z - bt) * (p.height - bt) / (top - bt), Z)
    return R, Z, m, th
