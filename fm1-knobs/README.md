# Колпачки KOST для M-Vave FM-1

Генератор набора колпачков на ручки FM-1: 8 собственных узоров × 2 высоты (9,5 и 9,1 мм)
и «Шишка» по фото владельца (20,5 и 16 мм, `kost_caps/bud.py`, контур — `assets/bud_silhouette.json`
из `tools/extract_bud.py`), выпуклый логотип KOST (2 раза по кругу) на гладком пояске, тестовые кольца для подбора посадки.
Посадка снята с оригинальных колпачков: отверстие Ø6,10 × 8,0 мм. Дизайн:
`docs/superpowers/specs/2026-12-05-fm1-knob-caps-design.md`.

## Запуск

    pip install numpy scipy shapely trimesh manifold3d mapbox_earcut fast_simplification networkx rtree pillow pytest
    python generate.py           # ~3 мин: out/*.stl, out/plate_caps.3mf, out/fit_rings.{stl,3mf}, renders, preview/models
    python tools/make_print_pack.py DIR   # архивы на печать: KOST_FM1_print_Bambu.zip (3MF) и ..._STL.zip
    python -m pytest -q tests/   # 70 тестов

Параметры (диаметр отверстия, высота и выступ логотипа, глубина узора) — в `kost_caps/params.py`.
Новый узор — функция `f(theta, s) -> [0..1]` в `kost_caps/patterns.py` + запись в `PATTERNS` и в `NAMES` (`generate.py`).

## Печать

1. Сначала `fit_rings.stl`: 6 гильз с отверстием как у колпачка (на всю глубину 8 мм) —
   Ø 6,20 / 6,30 / 6,40 / 6,50 / 6,60 / 6,70 мм (по числу насечек 1–6). Напечатанные отверстия выходят
   на 0,1–0,25 мм уже нарисованных, поэтому размеры больше, чем у оригинала (6,08–6,27).
   Выбери ту, что садится на ручку до конца и плотно, и поставь её размер в `bore_d` в `params.py`.
2. Колпачки печатаются отверстием вниз (как в файлах), слой 0,08 мм, 2 стенки, 100 % заполнения.
   «Шишка» печатается так же, без поддержек. Для «инея» (трихом) включи Fuzzy Skin только на шишке:
   модификатор диапазона высот от 4,5 мм и выше, чтобы поясок с логотипом остался гладким.
