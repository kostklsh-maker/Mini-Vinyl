import functools
import numpy as np
import pytest
from kost_caps.params import CapParams, bud_params
from kost_caps.patterns import PATTERNS
from kost_caps.logo import load_logo
from kost_caps.build import build_cap, build_fit_ring

FAST = dict(n_theta=360, n_u=140)


@functools.lru_cache(None)
def cap(pattern, h, logo=True):
    return build_cap(pattern, CapParams(height=h), logo=logo, **FAST)


@pytest.mark.parametrize("h", [20.5, 16.0])
def test_bud_cap_watertight(h):
    m = build_cap("bud", bud_params(h), **FAST)
    assert m.is_watertight and m.volume > 0
    assert abs(m.bounds[1, 2] - h) < 0.02
    assert np.hypot(m.vertices[:, 0], m.vertices[:, 1]).max() <= 5.25


def cyl(r, theta, z):
    return np.array([[r * np.cos(theta), r * np.sin(theta), z]])


@pytest.mark.parametrize("h", [9.5, 9.1])
@pytest.mark.parametrize("pattern", sorted(PATTERNS))
def test_cap_watertight(pattern, h):
    m = cap(pattern, h)
    assert m.is_watertight and m.is_winding_consistent and m.volume > 0
    zmin, zmax = m.bounds[:, 2]
    assert abs(zmin) < 0.02 and abs(zmax - h) < 0.02
    assert np.hypot(m.vertices[:, 0], m.vertices[:, 1]).max() <= 5.25


def test_bore():
    m = cap("flutes", 9.5)
    assert not m.contains(cyl(3.0, 0.3, 4.0))[0]       # inside the bore: empty
    assert m.contains(cyl(3.2, 0.3, 4.0))[0]           # wall
    assert not m.contains(cyl(2.0, 0.3, 7.9))[0]       # bore reaches 8.0
    assert m.contains(cyl(2.0, 0.3, 8.2))[0]           # roof above the ceiling


def _stroke_points():
    """One point deep inside a stroke of each letter, as cap coordinates (theta, z), repeat 0."""
    from shapely.geometry import box
    p = CapParams()
    logo = load_logo(p.logo_height)
    w = logo.bounds[2]
    core = logo.buffer(-0.2)
    pts = []
    for k in range(4):
        q = core.intersection(box(w * k / 4, 0, w * (k + 1) / 4, 3)).representative_point()
        pts.append(((q.x - w / 2) / p.band_r, q.y + p.logo_z0))
    return pts


def test_logo_is_embossed_on_band():
    m = cap("dots", 9.5)
    bare = cap("dots", 9.5, logo=False)
    for th, z in _stroke_points():
        for k in range(2):
            pt = cyl(5.0, th + k * np.pi, z)            # 0.2 mm above the band surface
            assert m.contains(pt)[0], (th, z, k)        # raised letter
            assert not bare.contains(pt)[0]
            assert not m.contains(cyl(5.25, th + k * np.pi, z))[0]   # relief is 0.4: top at 5.2
    # no relief above or below the logo
    for th in np.linspace(0, 2 * np.pi, 13):
        assert not m.contains(cyl(4.9, th, 0.7))[0]
        assert not m.contains(cyl(4.9, th, 4.05))[0]
        assert m.contains(cyl(4.7, th, 2.4))[0]         # band wall intact


def test_logo_volume():
    p = CapParams()
    added = cap("dots", 9.5).volume - cap("dots", 9.5, logo=False).volume
    expect = 2 * p.logo_relief * load_logo(p.logo_height).area * (p.band_r + p.logo_relief / 2) / p.band_r
    assert added == pytest.approx(expect, rel=0.15)


@pytest.mark.parametrize("bore_d", [6.20, 6.40, 6.70])
def test_fit_ring(bore_d):
    m = build_fit_ring(bore_d, marks=3)
    p = CapParams(bore_d=bore_d)
    assert m.is_watertight and m.volume > 0
    r = bore_d / 2
    for z in (2.0, 6.5):                              # same bore as the cap, all the way up
        assert not m.contains(cyl(r - 0.03, 0.2, z))[0]
        assert m.contains(cyl(r + 0.05, 0.2, z))[0]
    assert m.bounds[1][2] == pytest.approx(p.bore_depth + 1.1)
