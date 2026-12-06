import numpy as np
import pytest
from kost_caps.params import CapParams, bud_params
from kost_caps.profile import meridian


@pytest.mark.parametrize("h", [9.5, 9.1])
def test_meridian_spans_cap(h):
    m = meridian(CapParams(height=h), 400)
    assert abs(m.z[0]) < 1e-9 and abs(m.r[0] - 4.5) < 1e-9
    assert abs(m.z[-1] - h) < 0.05 and m.r[-1] < 0.3
    assert m.r.max() <= 4.8 + 1e-9
    assert (m.r + 0.87 * m.mask).max() <= 5.25
    assert np.all(np.diff(m.u) > 0)


@pytest.mark.parametrize("h", [9.5, 9.1])
def test_band_is_smooth_and_untextured(h):
    m = meridian(CapParams(height=h), 400)
    band = (m.z >= 0.3) & (m.z <= 4.2)
    assert np.allclose(m.r[band], 4.8)
    assert np.all(m.mask[m.z <= 4.2] == 0)
    assert np.all(m.s[m.z <= 4.2] == 0)
    assert m.mask.max() == pytest.approx(1.0)


@pytest.mark.parametrize("h", [9.5, 9.1])
def test_pole_is_smooth(h):
    m = meridian(CapParams(height=h), 400)
    assert np.all(m.mask[m.r < 1.5] == 0)


def test_normals_point_outward():
    m = meridian(CapParams(height=9.5), 400)
    assert np.allclose(np.hypot(m.nr, m.nz), 1)
    straight = (m.z > 4.6) & (m.z < 6.0)
    assert np.allclose(m.nr[straight], 1, atol=1e-6)
    assert m.nz[-1] > 0.9


SHAPES = [(9.5, "barrel"), (9.1, "barrel"), (15.0, "bud"), (12.0, "bud")]


def make(h, shape):
    return bud_params(h) if shape == "bud" else CapParams(height=h)


@pytest.mark.parametrize("h,shape", SHAPES)
def test_wall_thickness(h, shape):
    # outer valley surface vs the bore (r 3.05 up to z 7.6, cone to r 2.65 at z 8.0)
    p = make(h, shape)
    m = meridian(p, 2000)
    bore_r = np.where(m.z < 7.6, 3.05, np.where(m.z < 8.0, 3.05 - (m.z - 7.6), 0.0))
    wall = np.where(m.z < 8.0, m.r - bore_r, np.inf)
    assert wall.min() >= 1.0
    assert h - p.bore_depth >= 1.1 - 1e-9


@pytest.mark.parametrize("h,shape", SHAPES)
def test_texture_never_exceeds_height(h, shape):
    p = make(h, shape)
    m = meridian(p, 2000)
    assert (m.z + p.amplitude * m.mask * m.nz).max() <= h + 1e-6


@pytest.mark.parametrize("h,shape", SHAPES)
def test_fits_diameter(h, shape):
    p = make(h, shape)
    m = meridian(p, 2000)
    assert (m.r + p.amplitude * m.mask).max() <= 5.25 + 1e-6
    assert abs(m.z[-1] - h) < 0.05


@pytest.mark.parametrize("h", [15.0, 12.0])
def test_bud_tiers_print_without_support(h):
    # going up, the profile may widen at most 45 deg (dr/dz <= 1): tier undersides are printable
    m = meridian(bud_params(h), 4000)
    up = np.diff(m.z) > 1e-6
    widen = np.diff(m.r)[up] / np.diff(m.z)[up]
    assert widen.max() <= 1.0 + 1e-3


@pytest.mark.parametrize("h", [15.0, 12.0])
def test_bud_has_tiers_and_tapers(h):
    m = meridian(bud_params(h), 4000)
    body = (m.z > 4.6) & (m.z < h - 1.5)
    r = m.r[body]
    peaks = np.sum((r[1:-1] > r[:-2]) & (r[1:-1] >= r[2:]))
    # three tier hems on the tall bud; on the short one the wall over the bore ceiling swallows the third
    assert peaks >= (3 if h >= 14 else 2)
    lo, hi = m.z[body].min(), m.z[body].max()
    # the bore (8 mm deep) keeps the upper part wide; the short bud has only ~3 mm to taper,
    # and rounding the hems takes a little more off its lowest one
    assert m.r[body][m.z[body] < lo + 2].max() > m.r[body][m.z[body] > hi - 2].max() + 0.4


@pytest.mark.parametrize("h", [15.0, 12.0])
def test_bud_top_is_rounded(h):
    # a blunt dome (radius ~2.5 mm), not a point: 1 mm below the top the bud is still >= 1.9 mm in radius
    m = meridian(bud_params(h), 4000)
    assert np.interp(h - 1.0, m.z[m.z > h - 3], m.r[m.z > h - 3]) >= 1.9
    assert np.interp(h - 0.3, m.z[m.z > h - 3], m.r[m.z > h - 3]) >= 1.0
