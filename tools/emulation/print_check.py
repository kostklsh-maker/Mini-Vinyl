#!/usr/bin/env python3
"""Проверка деталей на печать (Bambu A1, стол 256 × 256 × 256 мм, сопло 0,4, слой 0,2, без поддержек).

Для каждой детали в положении печати:
  * влезает ли в стол; одна ли это цельная деталь; лежит ли на столе плоскостью;
  * нависания: грани, смотрящие вниз круче 45° от вертикали и не лежащие на столе. Мелкие пятна
    (до 10 мм в поперечнике) — это мосты и кромки, A1 их печатает; крупные — нужна поддержка;
  * тонкие элементы < 0,9 мм (два периметра соплом 0,4) по списку известных мелочей.
Запуск: python3 print_check.py
"""
import os, sys
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "gramophone"))
import numpy as np
import gramophone as g

BED = 256.0
ANGLE_COS = np.cos(np.radians(46))   # нормаль вниз круче 45° (+1° на точность сетки)
BRIDGE_MAX = 10.0                    # наклонное нависание шире — плохо
BRIDGE_SPAN_MAX = 25.0               # ровный мост: пролёт до 25 мм A1 печатает без поддержек
MIN_AREA = 5.0                       # пятна меньше 5 мм² — шум сетки


def patches(v, f, mask, nz=None, area=None):
    """Связные пятна выделенных треугольников (по общим вершинам) → размеры."""
    idx = np.nonzero(mask)[0]
    parent = {i: i for i in idx}
    def find(a):
        while parent[a] != a:
            parent[a] = parent[parent[a]]; a = parent[a]
        return a
    by_vert = {}
    for i in idx:
        for vv in f[i]:
            by_vert.setdefault(int(vv), []).append(i)
    for tri in by_vert.values():
        for a in tri[1:]:
            ra, rb = find(a), find(tri[0])
            if ra != rb: parent[ra] = rb
    groups = {}
    for i in idx:
        groups.setdefault(find(i), []).append(i)
    out = []
    for tris in groups.values():
        pts = v[f[tris].reshape(-1)]
        size = pts.max(0) - pts.min(0)
        a = area[tris].sum()
        if a < MIN_AREA:
            continue
        flat = bool(np.all(nz[tris] < -0.98))
        # пролёт моста ≈ площадь / (полупериметр): у кольца это ширина, у полосы — её узкая сторона
        edges = {}
        for tr in f[tris]:
            for i in range(3):
                e = tuple(sorted((int(tr[i]), int(tr[(i + 1) % 3]))))
                edges[e] = edges.get(e, 0) + 1
        per = sum(np.linalg.norm(v[a_] - v[b_]) for (a_, b_), c in edges.items() if c == 1)
        span = a / max(per / 2, 1e-6)
        th = np.degrees(np.arccos(np.clip(-nz[tris], -1, 1)))     # наклон грани от горизонтали
        out.append((max(size[0], size[1]), pts[:, 2].min(), flat, span, 90 - th.min()))
    return out


def main():
    parts = g.build()
    seen, rows, problems, notes = set(), [], [], []
    for p in parts:
        if p["src"] in seen:
            continue
        seen.add(p["src"])
        m = g.print_mesh(p)
        v, f = g.tris_of(m)
        x0, y0, z0, x1, y1, z1 = m.bounding_box()
        fits = (x1 - x0) <= BED - 10 and (y1 - y0) <= BED - 10 and (z1 - z0) <= BED
        pieces = len(m.decompose())
        t = v[f]
        n = np.cross(t[:, 1] - t[:, 0], t[:, 2] - t[:, 0])
        area = np.linalg.norm(n, axis=1) / 2
        nz = n[:, 2] / np.maximum(np.linalg.norm(n, axis=1), 1e-12)
        on_bed = t[:, :, 2].max(1) < 0.05
        bed_area = area[on_bed & (nz < -0.99)].sum()
        down = (nz < -ANGLE_COS) & ~(t[:, :, 2].min(1) < 0.05)
        flat_m = down & (nz < -0.98)                  # ровные мосты
        steep_m = down & (nz >= -0.98)                # наклонные нависания 46°…89°
        pt = patches(v, f, flat_m, nz, area) + patches(v, f, steep_m, nz, area)
        big = [s for s, z, flat, span, ang in pt if not flat and s > BRIDGE_MAX and span > 1.2 and ang > 47.0]
        borderline = [ang for s, z, flat, span, ang in pt if not flat and s > BRIDGE_MAX and span > 1.2 and ang <= 47.0]
        long_bridges = [span for s, z, flat, span, *_ in pt if flat and span > BRIDGE_SPAN_MAX]
        bridges = [span for s, z, flat, span, *_ in pt if flat and s > BRIDGE_MAX]
        rows.append((p["src"], p["title"], x1 - x0, y1 - y0, z1 - z0, fits, pieces, bed_area, area[down].sum(), len(pt), big, bridges))
        if not fits: problems.append(f"{p['src']}: не влезает в стол")
        if pieces != 1: problems.append(f"{p['src']}: {pieces} кусков")
        if bed_area < 20: problems.append(f"{p['src']}: мало опоры на столе ({bed_area:.0f} мм²)")
        if big: problems.append(f"{p['src']}: наклонные нависания шире 10 мм: {', '.join(f'{s:.0f} мм' for s in big[:4])}")
        if borderline: notes.append(f"{p['src']}: нависания на границе {max(borderline):.1f}° от вертикали — печатаются")
        if long_bridges: problems.append(f"{p['src']}: мосты длиннее 25 мм: {', '.join(f'{s:.0f}' for s in long_bridges)}")
    print(f"{'деталь':<12}{'размер, мм':>22}{'опора, мм²':>12}{'нависаний, мм²':>16}  наклонные >10 мм | мосты (пролёт, мм)")
    for r in rows:
        print(f"{r[0]:<12}{r[2]:7.1f}×{r[3]:6.1f}×{r[4]:6.1f}{r[7]:12.0f}{r[8]:16.0f}  {', '.join(f'{s:.0f}' for s in r[10][:5]) or '—':>16} | {', '.join(f'{s:.1f}' for s in r[11][:4]) or '—'}")
    print("\nТонкие элементы (норма ≥ 0,9 мм, ниже — печатаются, но медленно и хрупко):")
    for name, val in (("штырёк столика", g.P["pin_d"]), ("рычажки тумблеров на панели", 1.7), ("заклёпки раструба", 1.4),
                      ("швы раструба", 1.1), ("потолок светового кольца", 0.8), ("лопасти спиральной решётки", 1.5)):
        print(f"  {name:<32} {val:.1f} мм {'ок' if val >= 0.9 else 'тонко — печатается одним проходом'}")
    print("\nИТОГ:", "замечаний нет" if not problems else "\n  " + "\n  ".join(problems))
    if notes: print("Пограничные (≤47°, A1 печатает без поддержек):\n  " + "\n  ".join(notes))
    # столы
    print("\nСтолы:")
    pm = {r[0]: g.print_mesh(next(p for p in parts if p["src"] == r[0])) for r in rows}
    for name, keys in g.PLATES:
        placed = g.pack([(k, pm[k]) for k in keys])
        xs = [x for _, mm, (x, y) in placed]; ys = [y for _, mm, (x, y) in placed]
        vol = sum(pm[k].volume() for k in keys) / 1000
        print(f"  {name:<22} деталей {len(keys):>2}, пластик ≈{vol * 1.24 * 0.45:5.0f} г (оценка: 45 % объёма при заполнении 15 %)")


if __name__ == "__main__":
    main()
