"""Solid cap: displaced outer surface plus the raised wrapped logo, minus the bore."""
import numpy as np
import trimesh
import manifold3d as mf
from .params import CapParams
from .profile import meridian
from .patterns import PATTERNS
from .logo import load_logo
from .bud import bud_surface


def _to_manifold(m: trimesh.Trimesh) -> mf.Manifold:
    return mf.Manifold(mf.Mesh(vert_properties=np.asarray(m.vertices, np.float32),
                               tri_verts=np.asarray(m.faces, np.uint32)))


def _to_trimesh(m: mf.Manifold) -> trimesh.Trimesh:
    mesh = m.to_mesh()
    return trimesh.Trimesh(np.asarray(mesh.vert_properties)[:, :3], np.asarray(mesh.tri_verts), process=True)


def _outer(pattern: str, p: CapParams, n_theta: int, n_u: int) -> trimesh.Trimesh:
    if p.shape == "bud":
        R, Z, m, th = bud_surface(p, n_theta, n_u)
        T, _ = np.meshgrid(th, m.u, indexing="ij")
    else:
        m = meridian(p, n_u)
        th = np.linspace(0, 2 * np.pi, n_theta, endpoint=False)
        T, _ = np.meshgrid(th, m.u, indexing="ij")             # (n_theta, n_u)
        S = np.broadcast_to(m.s, T.shape)
        d = p.amplitude * m.mask * PATTERNS[pattern](T, S)
        R = m.r + d * m.nr
        Z = m.z + d * m.nz
    grid = np.stack([R * np.cos(T), R * np.sin(T), Z], axis=-1).reshape(-1, 3)
    nu = len(m.u)
    idx = np.arange(n_theta * nu).reshape(n_theta, nu)
    a = idx
    b = np.roll(idx, -1, axis=0)
    quads = np.stack([a[:, :-1], b[:, :-1], b[:, 1:], a[:, 1:]], axis=-1).reshape(-1, 4)
    faces = [quads[:, [0, 1, 2]], quads[:, [0, 2, 3]]]
    bottom = len(grid)
    top = bottom + 1
    verts = np.vstack([grid, [[0, 0, 0], [0, 0, Z[:, -1].mean()]]])
    ring0, ringN = idx[:, 0], idx[:, -1]
    faces.append(np.stack([np.full(n_theta, bottom), np.roll(ring0, -1), ring0], axis=-1))
    faces.append(np.stack([np.full(n_theta, top), ringN, np.roll(ringN, -1)], axis=-1))
    mesh = trimesh.Trimesh(verts, np.vstack(faces), process=False)
    if mesh.volume < 0:
        mesh.invert()
    return mesh


def _bore(p: CapParams, segments: int) -> mf.Manifold:
    r = p.bore_d / 2
    c = p.bore_chamfer
    z_tip = p.bore_depth - p.bore_tip
    poly = [(0, -1), (r + c + 1, -1), (r, c), (r, z_tip), (r - p.bore_tip, p.bore_depth), (0, p.bore_depth)]
    return mf.Manifold.revolve(mf.CrossSection([poly]), circular_segments=segments)


def _logo_solids(p: CapParams) -> mf.Manifold:
    logo = load_logo(p.logo_height)
    w = logo.bounds[2]
    # letters start 0.2 inside the band (solid overlap for a clean union) and stand logo_relief proud
    r_in, r_out = p.band_r - 0.2, p.band_r + p.logo_relief
    prism = trimesh.creation.extrude_polygon(logo, 1.0)
    v, f = trimesh.remesh.subdivide_to_size(prism.vertices, prism.faces, max_edge=0.12, max_iter=20)
    out = None
    for k in range(p.logo_repeats):
        th0 = 2 * np.pi * k / p.logo_repeats
        # seen from outside (opening down), the viewer's right is +theta: text reads left -> right
        th = th0 + (v[:, 0] - w / 2) / p.band_r
        rr = r_in + v[:, 2] * (r_out - r_in)
        verts = np.stack([rr * np.cos(th), rr * np.sin(th), v[:, 1] + p.logo_z0], axis=-1)
        cut = trimesh.Trimesh(verts, f, process=True)
        if cut.volume < 0:
            cut.invert()
        c = _to_manifold(cut)
        out = c if out is None else out + c
    return out


def build_cap(pattern: str, p: CapParams, n_theta: int = 720, n_u: int = 260, logo: bool = True) -> trimesh.Trimesh:
    body = _to_manifold(_outer(pattern, p, n_theta, n_u))
    if logo:
        body = body + _logo_solids(p)
    body = body - _bore(p, n_theta // 2)
    assert body.status() == mf.Error.NoError, body.status()
    return _to_trimesh(body)


def build_fit_ring(bore_d: float, marks: int, height: float | None = None, segments: int = 360) -> trimesh.Trimesh:
    """Fit-test sleeve: the cap's full bore (chamfer, 8 mm depth, cone) in a plain closed tube with the
    band's outer radius. Printed opening down like the caps, so the hole shrinks the same way.
    `marks` notches on the closed top edge tell the sizes apart."""
    p = CapParams(bore_d=bore_d)
    height = p.bore_depth + 1.1 if height is None else height
    R, e = p.band_r, p.edge_chamfer
    poly = [(0, 0), (R - e, 0), (R, e), (R, height - e), (R - e, height), (0, height)]
    tube = mf.Manifold.revolve(mf.CrossSection([poly]), circular_segments=segments) - _bore(p, segments)
    for k in range(marks):
        notch = mf.Manifold.cube([1.6, 0.8, 1.2], center=True).translate([R, 0, height])
        tube = tube - notch.rotate([0, 0, 25.0 * k])
    return _to_trimesh(tube)
