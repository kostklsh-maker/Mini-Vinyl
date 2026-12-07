"""The bud cap follows the owner's reference photo (assets/bud_silhouette.json)."""
import json
from pathlib import Path

import numpy as np
import pytest
from kost_caps.bud import bud_surface
from kost_caps.params import bud_params
from kost_caps.profile import bud_outline

SIL = json.loads((Path(__file__).resolve().parents[1] / "assets/bud_silhouette.json").read_text())
CACHE = {}


def surf(h):
    if h not in CACHE:
        CACHE[h] = bud_surface(bud_params(h), 240, 200)
    return CACHE[h]


@pytest.mark.parametrize("h", [20.5, 16.0])
def test_height_and_diameter(h):
    R, Z, m, _ = surf(h)
    assert abs(Z.max() - h) < 0.01
    assert R.max() <= 5.25


@pytest.mark.parametrize("h", [20.5, 16.0])
def test_outline_follows_photo(h):
    # widest radius of every slice vs the photo outline, above the part the bore keeps wide
    R, Z, m, _ = surf(h)
    z0 = 4.5
    z_tip = Z.max()
    zs = np.linspace(10.0 if h > 18 else 9.5, z_tip - 0.8, 40)
    r_slice = np.array([R[np.abs(Z - z) < 0.12].max() for z in zs])
    t = (zs - z0) / (z_tip - z0)
    r_photo = 5.22 * bud_outline(t)
    assert np.mean(np.abs(r_slice - r_photo)) < 0.45
    assert np.corrcoef(r_slice, r_photo)[0, 1] > 0.9


def test_tall_bud_keeps_photo_proportions():
    R, Z, m, _ = surf(20.5)
    aspect = (Z.max() - 4.5) / (2 * R.max())
    assert aspect == pytest.approx(SIL["aspect"], rel=0.05)


@pytest.mark.parametrize("h", [20.5, 16.0])
def test_relief_is_outward_and_never_folds(h):
    R, Z, m, _ = surf(h)
    d = (R - m.r) * m.nr + (Z - m.z) * m.nz
    # wall over the bore is untouched (the final height fit may stretch the bud by a few microns)
    assert d.min() >= -0.005
    step = np.diff(R, axis=1) * np.diff(m.r) + np.diff(Z, axis=1) * np.diff(m.z)
    assert (step > 0).all()                                     # no surface folded over itself


@pytest.mark.parametrize("h", [20.5, 16.0])
def test_relief_is_lumpy(h):
    # clusters with creases between them, not a smooth cone: the relief spans >= 0.7 mm
    # and at least 5 % of the bud surface lies in creases (< 0.15 mm)
    R, Z, m, _ = surf(h)
    d = ((R - m.r) * m.nr + (Z - m.z) * m.nz)[:, m.mask > 0.99]
    assert d.max() - d.min() >= 0.7
    assert (d < 0.15).mean() >= 0.05
