import numpy as np
import pytest
from kost_caps.patterns import PATTERNS

S = np.linspace(0, 14, 281)
TH = np.linspace(0, 2 * np.pi, 721)


def test_eight_patterns():
    assert set(PATTERNS) == {"waves", "knurl", "labyrinth", "wood", "herringbone",
                             "honeycomb", "flutes", "dots", "bud"}


@pytest.mark.parametrize("name", sorted(PATTERNS))
def test_pattern_periodic(name):
    f = PATTERNS[name]
    a = f(np.zeros_like(S), S)
    b = f(np.full_like(S, 2 * np.pi), S)
    assert np.abs(a - b).max() < 1e-6


@pytest.mark.parametrize("name", sorted(PATTERNS))
def test_pattern_range(name):
    th, s = np.meshgrid(TH, S)
    v = PATTERNS[name](th, s)
    assert v.shape == th.shape
    assert v.min() >= 0 and v.max() <= 1
    assert v.max() - v.min() >= 0.8
