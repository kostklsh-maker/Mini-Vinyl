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


_SIL = None


def bud_outline(t):
    """Outline of the reference photo: half-width (1 = widest) at t (0 = bottom of the bud, 1 = tip)."""
    global _SIL
    if _SIL is None:
        import json
        from pathlib import Path
        _SIL = json.loads((Path(__file__).resolve().parents[1] / "assets/bud_silhouette.json").read_text())
    return np.interp(t, _SIL["t"], _SIL["w"])


def bud_scale(p: CapParams, R_ph):
    """Relief scale 0.3..1: the narrow tip gets smaller, shallower clusters."""
    return np.clip(R_ph / 3.0, 0.3, 1.0)


def bud_top(p: CapParams) -> float:
    return p.bud_top if p.bud_top > 0 else p.height - 0.6


def _bud_profile(p: CapParams, z0: float):
    """Core of the bud: photo outline (outer, widest = bud_outer) minus the typical relief,
    never thinner than the wall over the bore. Returns (r, z) up to the tip (r = pole_r)."""
    z_top = bud_top(p)
    z = np.linspace(z0, z_top, 3000)
    R_ph = p.bud_outer * bud_outline((z - z0) / (z_top - z0))
    floor = _min_wall_r(p, z)
    r = np.maximum(R_ph - p.bud_gap * p.bud_relief * bud_scale(p, R_ph), floor + 0.1)
    sig = 0.3 / (z[1] - z[0])                  # no corners: relief along normals would fan out there
    kz = np.arange(-int(3 * sig), int(3 * sig) + 1)
    ker = np.exp(-0.5 * (kz / sig) ** 2)
    ker /= ker.sum()
    r = np.convolve(np.pad(r, len(kz) // 2, mode="edge"), ker, mode="valid")
    r = np.maximum(r, floor)
    end = np.argmax(r < p.pole_r) if (r < p.pole_r).any() else len(r)
    return list(zip(r[:end], z[:end]))


def _dense_profile(p: CapParams):
    if p.shape == "bud":
        pts = [(p.band_r - p.edge_chamfer, 0.0), (p.band_r, p.edge_chamfer), (p.band_r, p.band_top)]
        z0 = p.band_top + 0.3
        body = _bud_profile(p, z0)
        t = np.linspace(0, 1, 60)[1:-1]
        pts += list(zip(p.band_r + (body[0][0] - p.band_r) * _smoothstep(t), p.band_top + 0.3 * t))
        return np.array(pts + body)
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
    if p.shape == "bud":                       # the bud's relief is 3D (kost_caps.bud)
        return Meridian(r, z, nr, nz, u, s, mask)
    # trim any relief that would still stick out above the nominal height (round bud top):
    # x = room left / relief; x >= 1 keeps the mask, below 1 it shrinks to x*smoothstep(x) <= x
    lift = p.amplitude * mask * np.clip(nz, 0, None)
    x = np.where(lift > 1e-12, (p.height - z) / np.maximum(lift, 1e-12), 2.0)
    x = np.clip(x, 0.0, 1.0)
    mask *= x * _smoothstep(x)
    return Meridian(r, z, nr, nz, u, s, mask)
