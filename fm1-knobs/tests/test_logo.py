from kost_caps.logo import load_logo


def test_logo_height_and_aspect():
    poly = load_logo(3.0)
    x0, y0, x1, y1 = poly.bounds
    assert abs((y1 - y0) - 3.0) < 0.01
    assert abs(y0) < 1e-6 and abs(x0) < 1e-6
    assert 3.5 < (x1 - x0) / (y1 - y0) < 3.9
    assert poly.is_valid


def test_logo_keeps_counters():
    poly = load_logo(3.0)
    geoms = getattr(poly, "geoms", [poly])
    assert sum(len(g.interiors) for g in geoms) >= 1


def test_logo_min_stroke():
    # strokes must be >= 0.6 mm wide at 3 mm letter height: a 0.29 mm opening
    # (erode then dilate) removes almost nothing; a thinner stroke would vanish
    poly = load_logo(3.0)
    opened = poly.buffer(-0.29, join_style=2).buffer(0.29, join_style=2)
    assert opened.area > 0.93 * poly.area
    # all four letters survive the erosion as material
    eroded = poly.buffer(-0.29, join_style=2)
    x0, _, x1, _ = poly.bounds
    for k in range(4):
        cell = (x0 + (x1 - x0) * (k + 0.25) / 4, x0 + (x1 - x0) * (k + 0.75) / 4)
        from shapely.geometry import box
        assert eroded.intersection(box(cell[0], 0, cell[1], 3)).area > 0.2
