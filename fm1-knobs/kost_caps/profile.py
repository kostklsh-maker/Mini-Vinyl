"""Meridian (side profile) of the cap from the opening edge (z=0) to the top pole."""
from typing import NamedTuple
import numpy as np
from .params import CapParams


class Meridian(NamedTuple):
    r: np.ndarray     # radius of the undisplaced surface
    z: np.ndarray
    nr: np.ndarray    # outward unit normal of the profile
    nz: np.ndarray
    u: np.ndarray     # arc length from the opening edge
    s: np.ndarray     # arc length above the band top (0 on the band) -> pattern coordinate
    mask: np.ndarray  # texture weight 0..1


def _smoothstep(x):
    x = np.clip(x, 0.0, 1.0)
    return x * x * (3 - 2 * x)


def _min_wall_r(p: CapParams, z):
    """Smallest outer radius that keeps >= 1.0 mm of wall around / above the bore."""
    r_bore = p.bore_d / 2
    # steps down at 45 deg above the bore ceiling (no jump: a jump leaves a ridge in the bud profile)
    ramp = np.clip(r_bore + 1.0 - (z - p.bore_depth), r_bore - p.bore_tip + 1.0, r_bore + 1.0)
    return np.where(z <= p.bore_depth + 1.0, ramp, 0.0)


def _bud_profile(p: CapParams, z0: float):
    """Tiered cone from z0 to the tip: each tier widens fast (<= 45 deg) at its hem, then narrows slowly."""
    H = p.height
    z_tip = H - p.bud_tip
    z = np.linspace(z0, z_tip, 3000)
    env = p.bud_r_max + (p.bud_r_top - p.bud_r_max) * (z - z0) / (z_tip - z0)
    floor = _min_wall_r(p, z)
    narrow = np.maximum(0.7 * env, floor)
    wide = np.maximum(env, narrow + 0.35)
    n = max(3, int(round((z_tip - z0) / p.bud_tier)))
    t = np.minimum((z - z0) / (z_tip - z0) * n, n - 1e-9)
    f = t - np.floor(t)                         # position inside the tier, 0 at its bottom
    hem = p.bud_hem / ((z_tip - z0) / n)       # hem as a fraction of the tier
    w = np.where(f < hem, _smoothstep(f / hem), 1 - (f - hem) / (1 - hem))
    w[(t >= n - 1) & (f >= hem)] = 1.0          # the last tier stays full and rolls into the dome
    r = narrow + (wide - narrow) * w
    # limit widening to 45 deg going up (printable tier undersides)
    for i in range(1, len(r)):
        r[i] = min(r[i], r[i - 1] + (z[i] - z[i - 1]))
    # round the hem corners: a sharp corner fans the relief out into a smooth fin
    sig = 0.2 / (z[1] - z[0])
    kz = np.arange(-int(3 * sig), int(3 * sig) + 1)
    ker = np.exp(-0.5 * (kz / sig) ** 2)
    ker /= ker.sum()
    r = np.convolve(np.pad(r, len(kz) // 2, mode="edge"), ker, mode="valid")
    r = np.maximum(r, floor)
    # rounded top: quarter ellipse from the last radius to the pole
    phi = np.linspace(0, np.pi / 2, 400)[1:]
    rt = r[-1] * np.cos(phi)
    zt = z_tip + p.bud_tip * np.sin(phi)
    keep = rt >= p.pole_r
    return list(zip(r, z)) + list(zip(rt[keep], zt[keep]))


def _dense_profile(p: CapParams):
    if p.shape == "bud":
        pts = [(p.band_r - p.edge_chamfer, 0.0), (p.band_r, p.edge_chamfer), (p.band_r, p.band_top)]
        z0 = p.band_top + p.blend
        r0 = max(p.base_r, float(_min_wall_r(p, np.array(z0))))
        t = np.linspace(0, 1, 60)[1:]
        pts += list(zip(p.band_r + (r0 - p.band_r) * _smoothstep(t), p.band_top + p.blend * t))
        body = _bud_profile(p, z0)
        # join: the first tier starts from r0 and may widen at most 45 deg
        return np.array(pts + body[1:])
    zs = p.height - p.dome_h
    pts = [(p.band_r - p.edge_chamfer, 0.0), (p.band_r, p.edge_chamfer), (p.band_r, p.band_top)]
    t = np.linspace(0, 1, 60)[1:]
    zb = p.band_top + p.blend * t
    pts += list(zip(p.band_r + (p.base_r - p.band_r) * _smoothstep(t), zb))
    pts.append((p.base_r, zs))
    phi = np.linspace(0, np.pi / 2, 4000)[1:]
    rd = p.base_r * np.cos(phi) ** (2 / 3)
    zd = zs + p.dome_h * np.sin(phi) ** (2 / 3)
    keep = rd >= p.pole_r
    pts += list(zip(rd[keep], zd[keep]))
    return np.array(pts)


def meridian(p: CapParams, n: int) -> Meridian:
    """Resample the profile to n points evenly spaced in arc length (corners kept exact)."""
    d = _dense_profile(p)
    seg = np.hypot(*np.diff(d, axis=0).T)
    ud = np.concatenate([[0], np.cumsum(seg)])
    u = np.linspace(0, ud[-1], n)
    # keep the band corners exactly on the grid so the band is a clean cylinder
    for zc in (p.edge_chamfer, p.band_top):
        k = int(np.argmin(np.abs(d[:, 1] - zc) + (d[:, 0] != p.band_r) * 1e9))
        u[np.argmin(np.abs(u - ud[k]))] = ud[k]
    u = np.unique(u)
    r = np.interp(u, ud, d[:, 0])
    z = np.interp(u, ud, d[:, 1])
    # normals: tangent of the dense segment each sample lies on (vertex-averaged at joints)
    tseg = np.diff(d, axis=0) / seg[:, None]
    tv = np.vstack([tseg[:1], tseg[:-1] + tseg[1:], tseg[-1:]])
    k = np.clip(np.searchsorted(ud, u, side="right") - 1, 0, len(seg) - 1)
    at_vertex = np.isclose(u, ud[k])
    t = np.where(at_vertex[:, None], tv[k], tseg[k])
    nr, nz = t[:, 1].copy(), -t[:, 0].copy()
    band = (z > p.edge_chamfer + 1e-6) & (z <= p.band_top + 1e-9)
    nr[band], nz[band] = 1.0, 0.0
    nn = np.hypot(nr, nz)
    nr, nz = nr / nn, nz / nn
    u_top = ud[np.argmin(np.abs(d[:, 1] - p.band_top) + (d[:, 0] != p.band_r) * 1e9)]
    s = np.clip(u - u_top, 0, None)
    mask = _smoothstep((z - p.band_top) / p.blend) * _smoothstep((r - p.mask_r0) / (p.mask_r1 - p.mask_r0))
    # fade the relief where the dome turns upward: keeps the cap at its nominal height and
    # leaves a smooth crown on top
    mask *= _smoothstep((nr - p.crown_nr0) / (p.crown_nr1 - p.crown_nr0))
    mask[z <= p.band_top] = 0.0
    # trim any relief that would still stick out above the nominal height (round bud top):
    # x = room left / relief; x >= 1 keeps the mask, below 1 it shrinks to x*smoothstep(x) <= x
    lift = p.amplitude * mask * np.clip(nz, 0, None)
    x = np.where(lift > 1e-12, (p.height - z) / np.maximum(lift, 1e-12), 2.0)
    x = np.clip(x, 0.0, 1.0)
    mask *= x * _smoothstep(x)
    return Meridian(r, z, nr, nz, u, s, mask)
